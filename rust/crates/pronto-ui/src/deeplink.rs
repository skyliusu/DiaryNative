//! 深链解析与路由注入（`shiguang://…`）。
//!
//! Kotlin `MainActivity` 在 onCreate / onNewIntent 调 JNI [`deliver`]，把目标塞进进程级
//! 收件箱并自增代数；UI 侧 [`take_target`] 取走。
//!
//! 为什么不是直接写 `Signal`：JNI 调用来自 Kotlin 线程，Dioxus 的 `Signal` 绑定在
//! 渲染线程的运行时上，跨线程写会 panic 或静默丢帧（真机实测 `ok=false`：thread_local
//! 的 sink 在另一个线程，永远读不到）。改成「原子收件箱 + 代数」后与线程无关。

use std::collections::VecDeque;
use std::sync::Mutex;
use std::sync::atomic::{AtomicU64, Ordering};

/// UI 路由目标（与 `lib::Route` 对齐）。
#[derive(Debug, Clone, PartialEq)]
pub enum DeepTarget {
    Home,
    Detail(i64),
    Chat,
    Groups,
    Timeline,
    Trash,
    Settings,
    PrivacySpace,
    Reminders,
    NewMemory,
}

static INBOX: Mutex<VecDeque<DeepTarget>> = Mutex::new(VecDeque::new());
static GEN: AtomicU64 = AtomicU64::new(0);
const MAX_PENDING: usize = 64;

/// 解析 `shiguang://host/path`。只接受显式 `shiguang` scheme，避免外部 HTTP/恶意 scheme 直达详情。
pub fn parse(uri: &str) -> Option<DeepTarget> {
    let u = uri.trim();
    let rest = u.strip_prefix("shiguang://")?;
    if rest.is_empty() {
        return None;
    }
    let rest = rest.trim_start_matches('/');
    let (host_raw, path) = match rest.split_once('/') {
        Some((h, p)) => (h.to_lowercase(), p),
        None => (rest.to_lowercase(), ""),
    };
    let (host, query) = match host_raw.split_once('?') {
        Some((h, q)) => (h.to_string(), q.to_string()),
        None => (host_raw, String::new()),
    };

    match host.as_str() {
        "memory" | "m" => {
            let id_str = if path.is_empty() {
                query
                    .split('&')
                    .find_map(|kv| kv.strip_prefix("id=").map(|s| s.to_string()))
            } else if !path.contains('/') {
                Some(path.to_string())
            } else {
                None
            }?;
            let id = id_str.parse::<i64>().ok()?;
            if id <= 0 {
                return None;
            }
            Some(DeepTarget::Detail(id))
        }
        "chat" | "assistant" => Some(DeepTarget::Chat),
        "groups" | "group" => Some(DeepTarget::Groups),
        "timeline" => Some(DeepTarget::Timeline),
        "trash" => Some(DeepTarget::Trash),
        "settings" | "setting" => Some(DeepTarget::Settings),
        "privacy" => Some(DeepTarget::PrivacySpace),
        "reminders" | "reminder" => Some(DeepTarget::Reminders),
        "new" | "compose" => Some(DeepTarget::NewMemory),
        "" | "home" => Some(DeepTarget::Home),
        _ => None,
    }
}

/// JNI：投递深链。解析失败返回 false，其余情况一律入收件箱并返回 true。
pub fn deliver(uri: &str) -> bool {
    let Some(target) = parse(uri) else {
        return false;
    };
    if let Ok(mut slot) = INBOX.lock() {
        if slot.len() >= MAX_PENDING {
            slot.pop_front();
        }
        slot.push_back(target);
    }
    GEN.fetch_add(1, Ordering::SeqCst);
    true
}

/// UI 侧取走待处理目标（没有则 None）。取走时也推进代数，避免批量投递只剩队首。
pub fn take_target() -> Option<DeepTarget> {
    let target = INBOX.lock().ok().and_then(|mut slot| slot.pop_front());
    if target.is_some() {
        GEN.fetch_add(1, Ordering::SeqCst);
    }
    target
}

/// Kotlin 写入的磁盘兜底；读取成功即删除，避免下次冷启动重复跳转。
pub fn take_disk_target() -> Option<DeepTarget> {
    let path = pronto_core::paths::file("deeplink.txt");
    let text = std::fs::read_to_string(&path).ok()?;
    let target = parse(&text);
    let _ = std::fs::remove_file(path);
    target
}

/// 代数：UI 轮询用，变了才去取收件箱。
pub fn generation() -> u64 {
    GEN.load(Ordering::SeqCst)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parse_memory_id() {
        assert_eq!(parse("shiguang://memory/42"), Some(DeepTarget::Detail(42)));
        assert_eq!(parse("shiguang://memory?id=7"), Some(DeepTarget::Detail(7)));
        assert_eq!(parse("shiguang://memory/0"), None);
        assert_eq!(parse("shiguang://memory/9/extra"), None);
        assert_eq!(parse("memory/9"), None);
        assert_eq!(parse("http://memory/9"), None);
    }

    #[test]
    fn deliver_roundtrip_through_inbox() {
        // 收件箱是进程级的：先清干净，避免与其它用例互相影响。
        while take_target().is_some() {}
        let before = generation();
        assert!(deliver("shiguang://trash"));
        assert_eq!(generation(), before + 1);
        assert_eq!(take_target(), Some(DeepTarget::Trash));
        assert_eq!(take_target(), None);
        assert!(!deliver("http://evil"));
    }

    #[test]
    fn rapid_links_are_queued_in_order() {
        while take_target().is_some() {}
        assert!(deliver("shiguang://chat"));
        assert!(deliver("shiguang://groups"));
        assert_eq!(take_target(), Some(DeepTarget::Chat));
        assert_eq!(take_target(), Some(DeepTarget::Groups));
        assert_eq!(take_target(), None);
    }

    #[test]
    fn parse_roots() {
        assert_eq!(parse("shiguang://chat"), Some(DeepTarget::Chat));
        assert_eq!(parse("shiguang://groups"), Some(DeepTarget::Groups));
        assert_eq!(parse("shiguang://settings"), Some(DeepTarget::Settings));
        assert_eq!(parse("shiguang://privacy"), Some(DeepTarget::PrivacySpace));
        assert_eq!(parse("shiguang://reminders"), Some(DeepTarget::Reminders));
        assert_eq!(parse("shiguang://new"), Some(DeepTarget::NewMemory));
        assert_eq!(parse("shiguang://trash"), Some(DeepTarget::Trash));
        assert_eq!(parse("shiguang://timeline"), Some(DeepTarget::Timeline));
        assert_eq!(parse(""), None);
        assert_eq!(parse("http://evil"), None);
    }
}
