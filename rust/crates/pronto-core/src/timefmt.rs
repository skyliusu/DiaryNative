//! 时间格式化：把 epoch 毫秒显示成「今天看过的那只猫」这种感觉的短标签。
//!
//! 不引 `chrono`：P1 只需要「今天 / 昨天 / 周几 / 几月几号」四档，
//! 用 Howard Hinnant 的 civil-from-days 算法手算日期即可（20 行、无依赖，
//! 也方便以后搬到 `pronto-core` 给通知/小组件复用）。
//!
//! 时区：Kotlin 版按设备时区显示；这里先用固定 +08:00（见 [`tz_offset_ms`]），
//! 接真实数据前要改成读系统时区（Android 侧可通过 JNI 取 `TimeZone.getDefault().getOffset(now)`）。

use std::time::{SystemTime, UNIX_EPOCH};

/// 当前 epoch 毫秒。
pub fn now_ms() -> i64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// 设备时区偏移（毫秒），默认 +08:00。
///
/// Android 启动时由 `NativePaths.ensure` 经 JNI 注入 `TimeZone.getDefault().getOffset(now)`；
/// 没注入时保持 +8，与 P1/P2 的展示一致（单元测试也在 +8 下写期望值）。
static TZ_OFFSET_MS: std::sync::atomic::AtomicI64 =
    std::sync::atomic::AtomicI64::new(8 * 3_600_000);

/// 设置时区偏移（分钟）。超出 UTC-12…UTC+14 返回 false 并保持原值。
pub fn set_tz_offset_minutes(minutes: i64) -> bool {
    if !(-12 * 60..=14 * 60).contains(&minutes) {
        return false;
    }
    TZ_OFFSET_MS.store(
        minutes * 60_000,
        std::sync::atomic::Ordering::Relaxed,
    );
    true
}

/// 当前时区偏移（分钟）。
pub fn tz_offset_minutes() -> i64 {
    TZ_OFFSET_MS.load(std::sync::atomic::Ordering::Relaxed) / 60_000
}

/// 本地时区偏移（毫秒）。
fn tz_offset_ms() -> i64 {
    TZ_OFFSET_MS.load(std::sync::atomic::Ordering::Relaxed)
}

/// 指定偏移下的年月（纯函数；`local_year_month` 内部用它）。
pub fn year_month_at(ts_ms: i64, offset_minutes: i64) -> (i32, u32) {
    let (y, m, _, _, _) = civil_at(ts_ms, offset_minutes * 60_000);
    (y, m)
}

/// 本地年月（时间轴分组用）。
pub fn local_year_month(ts_ms: i64) -> (i32, u32) {
    let (y, m, _, _, _) = civil(ts_ms);
    (y, m)
}

/// 本地年月日（「那年今日」用）。
pub fn local_date(ts_ms: i64) -> (i32, u32, u32) {
    let (y, m, d, _, _) = civil(ts_ms);
    (y, m, d)
}

/// 本地时分（Kotlin `TimelineScreen` 右侧时间戳 `HH:mm`）。
pub fn local_hour_minute(ts_ms: i64) -> (u32, u32) {
    let (_, _, _, h, mi) = civil(ts_ms);
    (h, mi)
}

/// 本地星期几：1=周一 … 7=周日（1970-01-01 是周四）。
pub fn local_weekday(ts_ms: i64) -> u8 {
    weekday_at(ts_ms, tz_offset_ms())
}

fn weekday_at(ts_ms: i64, offset_ms: i64) -> u8 {
    let days = (ts_ms + offset_ms).div_euclid(86_400_000) as i64;
    (((days + 3).rem_euclid(7)) + 1) as u8
}

/// 把 epoch 毫秒按指定偏移拆成年月日时分（纯函数，便于跨时区测试）。
pub(crate) fn civil_at(ts_ms: i64, offset_ms: i64) -> (i32, u32, u32, u32, u32) {
    let secs = (ts_ms + offset_ms).div_euclid(1000);
    let days = secs.div_euclid(86_400);
    let rem = secs.rem_euclid(86_400);
    let (y, m, d) = civil_from_days(days);
    (y, m, d, (rem / 3600) as u32, ((rem % 3600) / 60) as u32)
}

/// 把 epoch 毫秒拆成（本地）年月日时分。
fn civil(ts_ms: i64) -> (i32, u32, u32, u32, u32) {
    civil_at(ts_ms, tz_offset_ms())
}

/// 自 1970-01-01 起的天数 → 公历年月日（Howard Hinnant, `civil_from_days`）。
fn civil_from_days(z: i64) -> (i32, u32, u32) {
    let z = z + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as i64; // [0, 146096]
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365; // [0, 399]
    let y = yoe + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100); // [0, 365]
    let mp = (5 * doy + 2) / 153; // [0, 11]
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32; // [1, 31]
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32; // [1, 12]
    let y = if m <= 2 { y + 1 } else { y };
    (y as i32, m, d)
}

/// 两个时刻相差的自然天数（同一个本地时区下）。
fn days_between(from_ms: i64, to_ms: i64) -> i64 {
    let a = (from_ms + tz_offset_ms()).div_euclid(86_400_000);
    let b = (to_ms + tz_offset_ms()).div_euclid(86_400_000);
    b - a
}

/// 列表里的时间标签：
/// - 今天：`14:46`
/// - 昨天：`昨天 14:46`
/// - 一周内：`周一 14:46`
/// - 更早：`11月21日`（跨年补年份 `2025年11月21日`）
pub fn format_time(ts_ms: i64, now: i64) -> String {
    if ts_ms <= 0 {
        return String::new();
    }
    let (year, month, day, hour, minute) = civil(ts_ms);
    let (now_year, _, _, _, _) = civil(now);
    let clock = format!("{hour:02}:{minute:02}");
    match days_between(ts_ms, now) {
        0 => clock,
        1 => format!("昨天 {clock}"),
        d if (2..=6).contains(&d) => {
            let weekday = weekday_of(ts_ms);
            format!("{weekday} {clock}")
        }
        _ => {
            if year != now_year {
                format!("{year}年{month}月{day}日")
            } else {
                format!("{month}月{day}日")
            }
        }
    }
}

/// 星期几的中文写法。
fn weekday_of(ts_ms: i64) -> &'static str {
    // 1970-01-01 是周四：0=周日 的映射直接算出来。
    let days = (ts_ms + tz_offset_ms()).div_euclid(86_400_000);
    let dow = (days + 4).rem_euclid(7); // 0 = 周日
    match dow {
        1 => "周一",
        2 => "周二",
        3 => "周三",
        4 => "周四",
        5 => "周五",
        6 => "周六",
        _ => "周日",
    }
}

/// 瀑布流窄卡的绝对时间：`11/29`（对应 Kotlin `SimpleDateFormat("M/d")`）。
pub fn format_month_day(ts_ms: i64) -> String {
    if ts_ms <= 0 {
        return String::new();
    }
    let (_, month, day, _, _) = civil(ts_ms);
    format!("{month}/{day}")
}

/// 列表卡片的绝对时间：`11月29日 14:46`（对应 Kotlin `SimpleDateFormat("M月d日 HH:mm")`）。
pub fn format_month_day_time(ts_ms: i64) -> String {
    if ts_ms <= 0 {
        return String::new();
    }
    let (_, month, day, hour, minute) = civil(ts_ms);
    format!("{month}月{day}日 {hour:02}:{minute:02}")
}

/// 详情页完整时间：`2026年11月28日 14:46`（对应 Kotlin `yyyy年M月d日 HH:mm`）。
pub fn format_full(ts_ms: i64) -> String {
    if ts_ms <= 0 {
        return String::new();
    }
    let (y, m, d, hour, minute) = civil(ts_ms);
    format!("{y}年{m}月{d}日 {hour:02}:{minute:02}")
}

/// 本地年月日时分 → epoch 毫秒（提醒选择器用）。非法日期返回 None。
pub fn from_civil(y: i32, m: u32, d: u32, hour: u32, minute: u32) -> Option<i64> {
    from_civil_at(y, m, d, hour, minute, tz_offset_minutes())
}

/// 指定固定时区偏移下的本地年月日时分 → epoch 毫秒。
///
/// 供提醒规则复用，避免读取 [`tz_offset_minutes`] 的全局状态；非法日期或
/// 超出 `i64` 可表示范围时返回 `None`。
pub(crate) fn from_civil_at(
    y: i32,
    m: u32,
    d: u32,
    hour: u32,
    minute: u32,
    offset_minutes: i64,
) -> Option<i64> {
    let offset_ms = offset_minutes.checked_mul(60_000)?;
    if !(1..=12).contains(&m) || d < 1 || d > 31 || hour > 23 || minute > 59 {
        return None;
    }
    let z = days_from_civil(y, m, d);
    // 校验回环：civil_from_days 应还原
    let (yy, mm, dd) = civil_from_days(z);
    if yy != y || mm != m || dd != d {
        return None;
    }
    let local_secs = z
        .checked_mul(86_400)?
        .checked_add(hour as i64 * 3600 + minute as i64 * 60)?;
    local_secs.checked_mul(1000)?.checked_sub(offset_ms)
}

/// civil_from_days 的逆运算（Howard Hinnant）。
fn days_from_civil(y: i32, m: u32, d: u32) -> i64 {
    let y = y as i64 - if m <= 2 { 1 } else { 0 };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = if m > 2 { m - 3 } else { m + 9 } as i64;
    let doy = (153 * mp + 2) / 5 + d as i64 - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// 解析 `YYYY-MM-DDTHH:MM`（datetime-local）→ epoch ms。
pub fn parse_datetime_local(s: &str) -> Option<i64> {
    let s = s.trim();
    let (date, time) = s.split_once('T').or_else(|| s.split_once(' '))?;
    let mut dp = date.split('-');
    let y: i32 = dp.next()?.parse().ok()?;
    let m: u32 = dp.next()?.parse().ok()?;
    let d: u32 = dp.next()?.parse().ok()?;
    let mut tp = time.split(':');
    let h: u32 = tp.next()?.parse().ok()?;
    let min: u32 = tp.next()?.parse().ok()?;
    from_civil(y, m, d, h, min)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// 由「本地年月日时分」反推 epoch 毫秒（`civil_from_days` 的逆运算）。
    /// 测试里用它构造时间点，避免写死魔术数字后被时区/月份长度坑到。
    fn days_from_civil(y: i32, m: u32, d: u32) -> i64 {
        let y = if m <= 2 { y - 1 } else { y } as i64;
        let era = if y >= 0 { y } else { y - 399 } / 400;
        let yoe = y - era * 400; // [0, 399]
        let mp = if m > 2 { m - 3 } else { m + 9 } as i64; // [0, 11]
        let doy = (153 * mp + 2) / 5 + d as i64 - 1; // [0, 365]
        let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        era * 146_097 + doe - 719_468
    }

    fn ts(y: i32, m: u32, d: u32, h: u32, min: u32) -> i64 {
        let days = days_from_civil(y, m, d);
        (days * 86_400 + (h * 3600 + min * 60) as i64) * 1000 - tz_offset_ms()
    }

    #[test]
    fn formats_today_as_clock() {
        // 2026-11-28 是周六
        let base = ts(2026, 11, 28, 14, 46);
        assert_eq!(format_time(base, base + 60_000), "14:46");
    }

    #[test]
    fn formats_yesterday() {
        let base = ts(2026, 11, 28, 14, 46);
        assert_eq!(format_time(base, base + 86_400_000), "昨天 14:46");
    }

    #[test]
    fn formats_weekday_within_a_week() {
        // 11-30 是周一：从周一看周五（2 天前）应该显示「周五」
        let base = ts(2026, 11, 28, 14, 46);
        assert_eq!(format_time(base, base + 2 * 86_400_000), "周六 14:46");
        let monday = ts(2026, 11, 30, 9, 0);
        assert_eq!(format_time(base, monday), "周六 14:46");
    }

    #[test]
    fn formats_old_date_without_year() {
        let base = ts(2026, 11, 28, 14, 46);
        assert_eq!(format_time(base, base + 30 * 86_400_000), "11月28日");
    }

    #[test]
    fn formats_previous_year_with_year() {
        let base = ts(2026, 11, 28, 14, 46);
        assert_eq!(format_time(base, base + 400 * 86_400_000), "2026年11月28日");
    }

    #[test]
    fn zero_timestamp_is_empty() {
        assert_eq!(format_time(0, now_ms()), "");
    }

    #[test]
    fn default_tz_is_utc_plus_8() {
        assert_eq!(tz_offset_minutes(), 8 * 60);
    }

    #[test]
    fn rejects_out_of_range_tz() {
        assert!(!set_tz_offset_minutes(15 * 60));
        assert!(!set_tz_offset_minutes(-13 * 60));
        // 非法值不改变当前值
        assert_eq!(tz_offset_minutes(), 8 * 60);
    }

    #[test]
    fn local_year_month_uses_timezone() {
        // 2026-11-28 14:46（+8）
        let stamp = ts(2026, 11, 28, 14, 46);
        assert_eq!(local_year_month(stamp), (2026, 11));
        assert_eq!(local_date(stamp), (2026, 11, 28));
        // 同一时刻：+8 是 2026-01-01 02:00，UTC-5 还是 2025-12-31
        let new_year = ts(2026, 1, 1, 2, 0);
        assert_eq!(year_month_at(new_year, 8 * 60), (2026, 1));
        assert_eq!(year_month_at(new_year, -5 * 60), (2025, 12));
    }
}

#[cfg(test)]
mod month_day_tests {
    use super::*;

    #[test]
    fn format_month_day_time_matches_card() {
        // 2026-11-29 14:46 (+08:00) = 1795934760000
        let ts = 1_795_934_760_000i64;
        assert_eq!(format_month_day_time(ts), "11月29日 14:46");
        assert_eq!(format_month_day_time(0), "");
    }
}

#[cfg(test)]
mod month_day_short_tests {
    use super::*;

    #[test]
    fn format_month_day_matches_compact_card() {
        let ts = 1_795_934_760_000i64;
        assert_eq!(format_month_day(ts), "11/29");
        assert_eq!(format_month_day(0), "");
    }
}
