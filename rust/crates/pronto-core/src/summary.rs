//! 单条记忆的结构化总结：提示词、AI 输出解析、离线提取兜底。
//! 1:1 对齐 Kotlin `MemorySummary.kt`（MemorySummaryKit），UI 只消费 [`MemorySummary`]。

use serde::Deserialize;

/// 四段固定结构，详情页「智能总结」卡片直接渲染。
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MemorySummary {
    pub one_liner: String,
    pub key_points: Vec<String>,
    pub mood: String,
    pub next_steps: Vec<String>,
}

pub const SYSTEM_PROMPT: &str = concat!(
    "你是拾光，擅长把生活记录浓缩成清晰的结构化摘要。",
    "只输出一个 JSON 对象，不要 Markdown 代码块、不要任何解释文字。",
    "字段：oneLiner（一句话概括，不超过 40 字）、",
    "keyPoints（2-4 条关键要点，每条不超过 40 字）、",
    "mood（一个主题或情绪标签，如 开心 / 疲惫 / 旅行 / 思考）、",
    "nextSteps（1-3 条具体可执行的下一步）。用中文。"
);

/// 构造要求结构化输出的提示词；图片由调用方按需附加。
pub fn user_prompt(title: &str, content: &str, tags: &[String]) -> String {
    let tags_line = if tags.is_empty() {
        "（无）".to_string()
    } else {
        tags.join("、")
    };
    let title = if title.trim().is_empty() {
        "（无标题）"
    } else {
        title
    };
    let content = if content.trim().is_empty() {
        "（无正文，请依据标题与标签总结）"
    } else {
        content
    };
    format!(
        "请总结下面这条记忆，严格按系统要求的 JSON 字段输出。\n\n标题：{title}\n标签：{tags_line}\n正文：\n{content}"
    )
}

/// 容错解析 AI 输出：支持 ```json 围栏、前后说明、字段缺失。
pub fn parse(raw: &str, title: &str, content: &str, tags: &[String]) -> MemorySummary {
    let fallback = local(title, content, tags);
    let Some(json_text) = extract_json_object(raw) else {
        return fallback;
    };
    #[derive(Deserialize)]
    #[serde(rename_all = "camelCase")]
    struct Ai {
        #[serde(default)]
        one_liner: String,
        #[serde(default)]
        key_points: Vec<String>,
        #[serde(default)]
        mood: String,
        #[serde(default)]
        next_steps: Vec<String>,
    }
    let Ok(obj) = serde_json::from_str::<Ai>(&json_text) else {
        return fallback;
    };
    MemorySummary {
        one_liner: if obj.one_liner.trim().is_empty() {
            fallback.one_liner
        } else {
            truncate(&obj.one_liner, 80)
        },
        key_points: clean_list(obj.key_points, 4).unwrap_or(fallback.key_points),
        mood: if obj.mood.trim().is_empty() {
            fallback.mood
        } else {
            truncate(&obj.mood, 24)
        },
        next_steps: clean_list(obj.next_steps, 3).unwrap_or(fallback.next_steps),
    }
}

fn clean_list(items: Vec<String>, max: usize) -> Option<Vec<String>> {
    let out: Vec<String> = items
        .into_iter()
        .map(|s| normalize(&s))
        .filter(|s| !s.is_empty())
        .take(max)
        .collect();
    if out.is_empty() {
        None
    } else {
        Some(out)
    }
}

/// 从可能带围栏/前后说明的文本里截出第一个完整 JSON 对象。
fn extract_json_object(raw: &str) -> Option<String> {
    let start = raw.find('{')?;
    let bytes = raw.as_bytes();
    let mut depth = 0i32;
    let mut in_string = false;
    let mut escaped = false;
    for (i, &c) in bytes.iter().enumerate().skip(start) {
        if in_string {
            match c {
                b'\\' if !escaped => escaped = true,
                b'"' if !escaped => in_string = false,
                _ => escaped = false,
            }
            continue;
        }
        match c {
            b'"' => in_string = true,
            b'{' => depth += 1,
            b'}' => {
                depth -= 1;
                if depth == 0 {
                    return raw.get(start..=i).map(str::to_string);
                }
            }
            _ => {}
        }
    }
    None
}

/// 离线提取式兜底摘要（不联网、不配置 AI 也能用）。
pub fn local(title: &str, content: &str, tags: &[String]) -> MemorySummary {
    let clean_title = normalize(title);
    let clean_content = normalize(content);
    let sentences = split_sentences(&clean_content);

    let one_liner = if !clean_title.is_empty() {
        truncate(&clean_title, 40)
    } else if let Some(first) = sentences.first() {
        truncate(first, 40)
    } else {
        "这条记忆暂时没有文字内容".into()
    };

    let mut key_points: Vec<String> = Vec::new();
    let mut seen = std::collections::HashSet::new();
    for s in &sentences {
        let t = truncate(s, 40);
        if seen.insert(t.clone()) {
            key_points.push(t);
            if key_points.len() >= 3 {
                break;
            }
        }
    }
    if key_points.is_empty() {
        key_points = tags
            .iter()
            .take(3)
            .map(|t| truncate(&normalize(t), 40))
            .filter(|s| !s.is_empty())
            .collect();
    }
    if key_points.is_empty() {
        key_points = vec!["内容较短，建议补充当时的时间、地点与感受".into()];
    }

    let mood = detect_mood(tags, &clean_content);

    let mut next_steps: Vec<String> = Vec::new();
    if contains_any(
        &clean_content,
        &["明天", "下周", "计划", "要做", "待办", "会议", "截止"],
    ) {
        next_steps.push("把提到的时间安排进日历或提醒".into());
    }
    if contains_any(
        &clean_content,
        &["朋友", "同学", "同事", "家人", "约", "见面"],
    ) || tags.iter().any(|t| t.starts_with("人物:"))
    {
        next_steps.push("找机会和记录里的人联系一下".into());
    }
    if contains_any(&clean_content, &["旅行", "去", "景点", "城市", "出差"])
        || tags.iter().any(|t| t.starts_with("地点:"))
    {
        next_steps.push("把这次经历的照片整理进一条回顾".into());
    }
    if next_steps.is_empty() {
        next_steps.push("过段时间回看这条记忆，补充新的感受".into());
    }
    if next_steps.len() < 2 {
        next_steps.push("把最想记住的一点转述给身边的人".into());
    }
    next_steps.truncate(3);

    MemorySummary {
        one_liner,
        key_points,
        mood,
        next_steps,
    }
}

fn normalize(s: &str) -> String {
    let spaces = s
        .chars()
        .map(|c| match c {
            '\r' | '\n' | '\t' => ' ',
            c => c,
        })
        .collect::<String>();
    spaces.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn split_sentences(text: &str) -> Vec<String> {
    let mut out = Vec::new();
    let mut cur = String::new();
    for ch in text.chars() {
        cur.push(ch);
        if matches!(ch, '。' | '！' | '？' | '!' | '?' | '；' | ';') {
            push_sentence(&mut out, &cur);
            cur.clear();
        }
    }
    if !cur.trim().is_empty() {
        push_sentence(&mut out, &cur);
    }
    out
}

fn push_sentence(out: &mut Vec<String>, raw: &str) {
    let s = raw
        .trim()
        .trim_matches(|c| matches!(c, '、' | ',' | '，' | '.'))
        .trim();
    if s.chars().count() >= 4 {
        out.push(s.to_string());
    }
}

fn truncate(s: &str, max: usize) -> String {
    if s.chars().count() <= max {
        s.to_string()
    } else {
        let cut: String = s.chars().take(max.saturating_sub(1)).collect();
        format!("{cut}…")
    }
}

fn contains_any(text: &str, words: &[&str]) -> bool {
    let lower = text.to_lowercase();
    words.iter().any(|w| lower.contains(&w.to_lowercase()))
}

fn detect_mood(tags: &[String], content: &str) -> String {
    let dictionary: &[(&str, &[&str])] = &[
        ("开心", &["开心", "高兴", "快乐", "笑", "愉快", "惊喜"]),
        ("难过", &["难过", "伤心", "哭", "失落", "沮丧"]),
        ("疲惫", &["累", "疲惫", "困", "加班", "熬夜"]),
        ("旅行", &["旅行", "出游", "景点", "爬山", "海边"]),
        ("思考", &["思考", "反思", "想到", "意识到", "感悟"]),
        ("工作", &["工作", "会议", "项目", "客户", "上线"]),
        ("家人", &["家人", "爸妈", "孩子", "父母", "聚餐"]),
    ];
    for (label, words) in dictionary {
        if contains_any(content, words) {
            return (*label).to_string();
        }
    }
    tags.iter()
        .find(|t| !t.starts_with("人物:") && !t.starts_with("地点:") && !t.trim().is_empty())
        .map(|t| truncate(&normalize(t), 12))
        .filter(|s| !s.is_empty())
        .unwrap_or_else(|| "日常记录".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn tags(v: &[&str]) -> Vec<String> {
        v.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn local_uses_title_as_one_liner() {
        let s = local("咖啡店的下午", "靠窗的位置，光从玻璃上斜下来。", &[]);
        assert_eq!(s.one_liner, "咖啡店的下午");
        assert!(!s.key_points.is_empty());
        assert!(!s.next_steps.is_empty());
        assert!(s.next_steps.len() <= 3);
    }

    #[test]
    fn local_detects_mood_from_content() {
        let s = local("", "今天加班到很累，项目终于上线了", &[]);
        assert_eq!(s.mood, "疲惫");
    }

    #[test]
    fn local_mood_falls_back_to_tag() {
        let s = local("", "嗯", &tags(&["旅行:海边"]));
        // 「旅行:海边」不是 人物:/地点: 前缀，会作为 mood
        assert!(!s.mood.is_empty());
    }

    #[test]
    fn parse_handles_fenced_json() {
        let raw = "```json\n{\"oneLiner\":\"海边的一天\",\"keyPoints\":[\"风很大\",\"浪很高\"],\"mood\":\"旅行\",\"nextSteps\":[\"整理照片\"]}\n```";
        let s = parse(raw, "t", "c", &[]);
        assert_eq!(s.one_liner, "海边的一天");
        assert_eq!(s.key_points.len(), 2);
        assert_eq!(s.mood, "旅行");
        assert_eq!(s.next_steps, vec!["整理照片".to_string()]);
    }

    #[test]
    fn parse_falls_back_on_garbage() {
        let s = parse("不是 json", "标题甲", "正文内容足够长可以切句。", &[]);
        assert_eq!(s.one_liner, "标题甲");
    }

    #[test]
    fn parse_fills_missing_fields_from_local() {
        let raw = r#"{"oneLiner":"只有概括"}"#;
        let s = parse(raw, "标题乙", "这是一段足够长的正文，用来生成要点。", &[]);
        assert_eq!(s.one_liner, "只有概括");
        assert!(!s.key_points.is_empty());
        assert!(!s.mood.is_empty());
    }

    #[test]
    fn user_prompt_includes_blanks() {
        let p = user_prompt("", "", &[]);
        assert!(p.contains("（无标题）"));
        assert!(p.contains("（无正文"));
        assert!(p.contains("（无）"));
    }
}
