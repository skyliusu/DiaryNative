//! 纯 Rust 提醒规则：校验、展示文案与下一次提醒时刻计算。
//!
//! 本模块不读系统时间、不读全局时区、也不访问数据库。调用方传入目标时刻、
//! 当前时刻和一个**固定时区偏移**，重复规则按该偏移下的本地日期/时间推进。
//! API 只有一个偏移参数，因此不内置 IANA 时区或夏令时 Transition 表；跨越
//! DST 时，调用方应传入本次计算采用的偏移（测试覆盖 -05:00、+01:00 等偏移）。

use std::fmt;

use crate::timefmt;

/// Kotlin 选择器与详情页使用的常用提前量；其他 `1..=9999` 也是合法自定义值。
pub const LEAD_PRESET_MINUTES: &[i32] = &[0, 5, 10, 15, 30, 60, 1440];
/// 自定义提前量上限，与 Kotlin 输入框的 `coerceIn(1, 9999)` 对齐。
pub const MAX_LEAD_MINUTES: i32 = 9999;

pub const REPEAT_NONE: i32 = 0;
pub const REPEAT_DAILY: i32 = 1;
pub const REPEAT_WEEKLY: i32 = 2;
pub const REPEAT_MONTHLY: i32 = 3;
pub const REPEAT_YEARLY: i32 = 4;
/// 生日提醒：当前逻辑按公历每年重复，闰日规则与 [`REPEAT_YEARLY`] 相同。
pub const REPEAT_BIRTHDAY_YEARLY: i32 = 5;
/// 自定义重复编码：`repeat = CUSTOM_REPEAT_BASE + N`，表示每 N 天。
pub const CUSTOM_REPEAT_BASE: i32 = 10;
pub const MAX_CUSTOM_REPEAT_DAYS: i32 = 365;

// 与 timefmt::set_tz_offset_minutes 采用相同的实用时区范围。
const MIN_TZ_OFFSET_MINUTES: i64 = -12 * 60;
const MAX_TZ_OFFSET_MINUTES: i64 = 14 * 60;
const DAY_MS: i64 = 86_400_000;
const MINUTE_MS: i64 = 60_000;

/// 提醒规则校验错误。
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ReminderRuleError {
    InvalidLeadMinutes(i32),
    InvalidRepeat(i32),
}

impl fmt::Display for ReminderRuleError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidLeadMinutes(value) => {
                write!(f, "提前分钟数必须在 0..={MAX_LEAD_MINUTES}，实际为 {value}")
            }
            Self::InvalidRepeat(value) => write!(
                f,
                "重复规则必须为 0..=5 或 {a}..={b}（每 N 天），实际为 {value}",
                a = CUSTOM_REPEAT_BASE + 1,
                b = CUSTOM_REPEAT_BASE + MAX_CUSTOM_REPEAT_DAYS,
            ),
        }
    }
}

impl std::error::Error for ReminderRuleError {}

/// 校验提前分钟数。
///
/// `0` 表示准时；`1..=9999` 均可用作自定义提前量，因此常用预设与自定义值
/// 共用同一合法区间，不会把 Kotlin 允许输入的自定义值误判为非法。
pub fn validate_lead_minutes(minutes: i32) -> Result<(), ReminderRuleError> {
    if is_valid_lead_minutes(minutes) {
        Ok(())
    } else {
        Err(ReminderRuleError::InvalidLeadMinutes(minutes))
    }
}

/// 提前分钟数是否合法。
pub fn is_valid_lead_minutes(minutes: i32) -> bool {
    (0..=MAX_LEAD_MINUTES).contains(&minutes)
}

/// 校验持久化到 Room 的重复值。
///
/// 合法值为 `0..=5`，或 `11..=375`（`N = value - 10`，`N` 为 1..=365）。
/// `6..=10` 与大于 375 的值非法，避免把未知协议版本悄悄当成重复规则。
pub fn validate_repeat(repeat: i32) -> Result<(), ReminderRuleError> {
    if is_valid_repeat(repeat) {
        Ok(())
    } else {
        Err(ReminderRuleError::InvalidRepeat(repeat))
    }
}

/// 重复值是否合法。
pub fn is_valid_repeat(repeat: i32) -> bool {
    matches!(repeat, REPEAT_NONE..=REPEAT_BIRTHDAY_YEARLY)
        || custom_repeat_days(repeat).is_some()
}

/// 同时校验一条提醒的提前量与重复规则。
pub fn validate_reminder_rule(lead_minutes: i32, repeat: i32) -> Result<(), ReminderRuleError> {
    validate_lead_minutes(lead_minutes)?;
    validate_repeat(repeat)
}

/// 从持久化重复值解析「每 N 天」的 N；非自定义规则返回 `None`。
pub fn custom_repeat_days(repeat: i32) -> Option<i32> {
    let days = repeat
        .checked_sub(CUSTOM_REPEAT_BASE)
        .filter(|days| (1..=MAX_CUSTOM_REPEAT_DAYS).contains(days))?;
    Some(days)
}

/// 把 1..=365 天编码成 Room 的重复值；越界返回 `None`。
pub fn encode_custom_repeat(days: i32) -> Option<i32> {
    if (1..=MAX_CUSTOM_REPEAT_DAYS).contains(&days) {
        days.checked_add(CUSTOM_REPEAT_BASE)
    } else {
        None
    }
}

/// 提前量的人类可读文案，与 Kotlin 的「X分钟前 / 1小时前 / 1天前」一致。
pub fn lead_minutes_label(minutes: i32) -> String {
    match minutes {
        0 => "准时".to_string(),
        5 => "5分钟前".to_string(),
        10 => "10分钟前".to_string(),
        15 => "15分钟前".to_string(),
        30 => "30分钟前".to_string(),
        60 => "1小时前".to_string(),
        1440 => "1天前".to_string(),
        value if is_valid_lead_minutes(value) => format!("自定义（提前{value}分钟）"),
        _ => "无效提前时间".to_string(),
    }
}

/// 重复规则的人类可读文案。
pub fn repeat_label(repeat: i32) -> String {
    match repeat {
        REPEAT_NONE => "不重复".to_string(),
        REPEAT_DAILY => "每天".to_string(),
        REPEAT_WEEKLY => "每周".to_string(),
        REPEAT_MONTHLY => "每月".to_string(),
        REPEAT_YEARLY => "每年".to_string(),
        REPEAT_BIRTHDAY_YEARLY => "生日（每年）".to_string(),
        value => match custom_repeat_days(value) {
            Some(days) => format!("每{days}天"),
            None => "无效重复规则".to_string(),
        },
    }
}

/// 计算下一次提醒的**目标时刻**（不是扣除提前量后的通知时刻）。
///
/// # 过期策略
///
/// - `repeat = 0`：`at_ms > now_ms` 时返回 `Some(at_ms)`；已到点或过期返回
///   `None`，不补发历史提醒。
/// - 重复规则：`at_ms > now_ms` 时仍返回原始时刻；否则跳过所有已到点/过期的
///   周期，返回**严格晚于 `now_ms`** 的下一次。`candidate == now_ms` 也算已到点。
/// - `at_ms <= 0`（Room 的「无提醒」）、非法 `repeat`、非法固定偏移，或下一周期
///   超出 `i64` 可表示范围时返回 `None`。
///
/// # 本地日历规则
///
/// - 每 N 天/每周按本地日期推进，保留最初的时、分、秒和毫秒。
/// - 每月保留原始 anchor 日：1 月 31 日在短月钳制到月末（如 2 月 28/29 日），
///   下个月仍回到 31 日，不会从 2 月 28 日永久漂移。
/// - 每年/生日保留原始月日；2 月 29 日只落在闰年，非闰年直接跳到下一个闰年
///   （包括跨 2100 这样的非闰世纪年）。生日当前同样按公历处理。
/// - `tz_offset_minutes` 是固定偏移，不模拟一次调用期间偏移发生变化；这保持函数
///   纯净并让周/月/年周期由本地日历而非 UTC elapsed hours 决定。
///
/// 该函数不应用 `lead_minutes`；调度通知时应由调用方另行减去提前量。
pub fn next_occurrence(
    at_ms: i64,
    repeat: i32,
    now_ms: i64,
    tz_offset_minutes: i64,
) -> Option<i64> {
    if at_ms <= 0 || !is_valid_repeat(repeat) || !is_valid_tz_offset(tz_offset_minutes) {
        return None;
    }
    if at_ms > now_ms {
        return Some(at_ms);
    }
    if repeat == REPEAT_NONE {
        return None;
    }

    let anchor = LocalDateTime::at(at_ms, tz_offset_minutes)?;
    match repeat {
        REPEAT_DAILY => next_by_days(at_ms, now_ms, tz_offset_minutes, 1),
        REPEAT_WEEKLY => next_by_days(at_ms, now_ms, tz_offset_minutes, 7),
        REPEAT_MONTHLY => next_monthly(&anchor, now_ms, tz_offset_minutes),
        REPEAT_YEARLY | REPEAT_BIRTHDAY_YEARLY => next_yearly(&anchor, now_ms, tz_offset_minutes),
        value if custom_repeat_days(value).is_some() => {
            next_by_days(at_ms, now_ms, tz_offset_minutes, custom_repeat_days(value)?)
        }
        _ => None,
    }
}

#[derive(Clone, Copy)]
struct LocalDateTime {
    year: i32,
    month: u32,
    day: u32,
    hour: u32,
    minute: u32,
    /// 秒 + 毫秒；civil helper 只精确到分钟，这部分必须原样保留。
    sub_minute_ms: i64,
}

impl LocalDateTime {
    fn at(ts_ms: i64, offset_minutes: i64) -> Option<Self> {
        let offset_ms = offset_minutes.checked_mul(MINUTE_MS)?;
        // civil_at 内部会做加法；先 checked_add，避免极端 i64 输入溢出。
        ts_ms.checked_add(offset_ms)?;
        let (year, month, day, hour, minute) = timefmt::civil_at(ts_ms, offset_ms);
        Some(Self {
            year,
            month,
            day,
            hour,
            minute,
            sub_minute_ms: ts_ms.rem_euclid(MINUTE_MS),
        })
    }

    fn timestamp_in_month(self, year: i32, month: u32, offset_minutes: i64) -> Option<i64> {
        let day = self.day.min(days_in_month(year, month));
        self.timestamp_on(year, month, day, offset_minutes)
    }

    fn timestamp_in_year(self, year: i32, offset_minutes: i64) -> Option<i64> {
        if self.day > days_in_month(year, self.month) {
            return None;
        }
        self.timestamp_on(year, self.month, self.day, offset_minutes)
    }

    fn timestamp_on(
        self,
        year: i32,
        month: u32,
        day: u32,
        offset_minutes: i64,
    ) -> Option<i64> {
        timefmt::from_civil_at(
            year,
            month,
            day,
            self.hour,
            self.minute,
            offset_minutes,
        )?
        .checked_add(self.sub_minute_ms)
    }
}

fn next_by_days(
    at_ms: i64,
    now_ms: i64,
    offset_minutes: i64,
    days_per_step: i32,
) -> Option<i64> {
    let anchor_day = local_day_index(at_ms, offset_minutes)?;
    let now_day = local_day_index(now_ms, offset_minutes)?;
    // 先定位 now 所在日期周期内的候选：now 可能还没到当天的提醒时分。
    // at_ms <= now_ms，所以 elapsed_days 非负；用 i128 先算，避免极端时间戳溢出。
    let elapsed_days = now_day as i128 - anchor_day as i128;
    let step_days = i128::from(days_per_step);
    let steps = elapsed_days / step_days;
    if let Some(candidate) = add_days(at_ms, steps * step_days) {
        if candidate > now_ms {
            return Some(candidate);
        }
    }
    add_days(at_ms, (steps + 1) * step_days)
}

fn next_monthly(
    anchor: &LocalDateTime,
    now_ms: i64,
    offset_minutes: i64,
) -> Option<i64> {
    let now = LocalDateTime::at(now_ms, offset_minutes)?;
    let current = anchor.timestamp_in_month(now.year, now.month, offset_minutes)?;
    if current > now_ms {
        return Some(current);
    }

    // 当前月已到点；下个月的任何时刻都晚于 now，无需逐月循环过期历史。
    let (year, month) = next_month(now.year, now.month)?;
    anchor
        .timestamp_in_month(year, month, offset_minutes)
        .filter(|candidate| *candidate > now_ms)
}

fn next_yearly(
    anchor: &LocalDateTime,
    now_ms: i64,
    offset_minutes: i64,
) -> Option<i64> {
    let now = LocalDateTime::at(now_ms, offset_minutes)?;
    let mut year = now.year;
    // 普通日期最多推进 1 年；2 月 29 日跨非闰世纪年最多推进 8 年（2096 → 2104）。
    for _ in 0..=8 {
        if let Some(candidate) = anchor.timestamp_in_year(year, offset_minutes) {
            if candidate > now_ms {
                return Some(candidate);
            }
        }
        year = year.checked_add(1)?;
    }
    None
}

fn next_month(year: i32, month: u32) -> Option<(i32, u32)> {
    if month == 12 {
        Some((year.checked_add(1)?, 1))
    } else {
        Some((year, month + 1))
    }
}

fn days_in_month(year: i32, month: u32) -> u32 {
    match month {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 if is_leap_year(year) => 29,
        2 => 28,
        _ => 0,
    }
}

fn is_leap_year(year: i32) -> bool {
    year.rem_euclid(4) == 0 && (year.rem_euclid(100) != 0 || year.rem_euclid(400) == 0)
}

fn local_day_index(ts_ms: i64, offset_minutes: i64) -> Option<i64> {
    let offset_ms = offset_minutes.checked_mul(MINUTE_MS)?;
    Some(ts_ms.checked_add(offset_ms)?.div_euclid(DAY_MS))
}

fn add_days(at_ms: i64, days: i128) -> Option<i64> {
    let candidate = at_ms as i128 + days * i128::from(DAY_MS);
    i64::try_from(candidate).ok()
}

fn is_valid_tz_offset(offset_minutes: i64) -> bool {
    (MIN_TZ_OFFSET_MINUTES..=MAX_TZ_OFFSET_MINUTES).contains(&offset_minutes)
}

#[cfg(test)]
mod tests {
    use super::*;

    const DAY: i64 = 86_400_000;

    fn local(y: i32, m: u32, d: u32, h: u32, min: u32, offset: i64) -> i64 {
        timefmt::from_civil_at(y, m, d, h, min, offset).expect("valid test date")
    }

    fn assert_next(at: i64, repeat: i32, now: i64, offset: i64, expected: Option<i64>) {
        assert_eq!(
            next_occurrence(at, repeat, now, offset),
            expected,
            "at={at}, repeat={repeat}, now={now}, offset={offset}"
        );
    }

    #[test]
    fn validates_kotlin_lead_range_including_custom_values() {
        for minutes in [0, 1, 5, 10, 15, 30, 60, 1440, 9999] {
            assert_eq!(validate_lead_minutes(minutes), Ok(()), "{minutes}");
        }
        for minutes in [-1, 10_000, i32::MIN, i32::MAX] {
            assert_eq!(
                validate_lead_minutes(minutes),
                Err(ReminderRuleError::InvalidLeadMinutes(minutes))
            );
        }
        assert_eq!(LEAD_PRESET_MINUTES, &[0, 5, 10, 15, 30, 60, 1440]);
    }

    #[test]
    fn validates_repeat_values_and_custom_day_encoding() {
        for repeat in 0..=5 {
            assert_eq!(validate_repeat(repeat), Ok(()), "repeat={repeat}");
        }
        for repeat in [11, 12, 374, 375] {
            assert_eq!(validate_repeat(repeat), Ok(()), "repeat={repeat}");
        }
        for repeat in [-1, 6, 7, 8, 9, 10, 376, i32::MIN, i32::MAX] {
            assert_eq!(
                validate_repeat(repeat),
                Err(ReminderRuleError::InvalidRepeat(repeat))
            );
        }
        assert_eq!(custom_repeat_days(11), Some(1));
        assert_eq!(custom_repeat_days(375), Some(365));
        assert_eq!(custom_repeat_days(10), None);
        assert_eq!(custom_repeat_days(REPEAT_DAILY), None);
        assert_eq!(encode_custom_repeat(1), Some(11));
        assert_eq!(encode_custom_repeat(365), Some(375));
        assert_eq!(encode_custom_repeat(0), None);
        assert_eq!(encode_custom_repeat(366), None);
        assert_eq!(validate_reminder_rule(15, REPEAT_MONTHLY), Ok(()));
        assert_eq!(
            validate_reminder_rule(-1, REPEAT_MONTHLY),
            Err(ReminderRuleError::InvalidLeadMinutes(-1))
        );
    }

    #[test]
    fn human_labels_cover_presets_custom_and_invalid_values() {
        assert_eq!(lead_minutes_label(0), "准时");
        assert_eq!(lead_minutes_label(5), "5分钟前");
        assert_eq!(lead_minutes_label(10), "10分钟前");
        assert_eq!(lead_minutes_label(15), "15分钟前");
        assert_eq!(lead_minutes_label(30), "30分钟前");
        assert_eq!(lead_minutes_label(60), "1小时前");
        assert_eq!(lead_minutes_label(1440), "1天前");
        assert_eq!(lead_minutes_label(20), "自定义（提前20分钟）");
        assert_eq!(lead_minutes_label(-1), "无效提前时间");

        assert_eq!(repeat_label(0), "不重复");
        assert_eq!(repeat_label(1), "每天");
        assert_eq!(repeat_label(2), "每周");
        assert_eq!(repeat_label(3), "每月");
        assert_eq!(repeat_label(4), "每年");
        assert_eq!(repeat_label(5), "生日（每年）");
        assert_eq!(repeat_label(12), "每2天");
        assert_eq!(repeat_label(375), "每365天");
        assert_eq!(repeat_label(10), "无效重复规则");
    }

    #[test]
    fn non_repeating_reminder_is_future_or_none_never_replayed() {
        let at = local(2026, 11, 30, 9, 0, 480);
        assert_next(at, REPEAT_NONE, at - 1, 480, Some(at));
        assert_next(at, REPEAT_NONE, at, 480, None);
        assert_next(at, REPEAT_NONE, at + 1, 480, None);
        assert_next(at, REPEAT_NONE, at + 400 * DAY, 480, None);
    }

    #[test]
    fn known_epoch_vectors_match_utc_and_local_calendar_math() {
        // 2024-01-31 09:00 UTC，独立于测试里的 civil helper 写死。
        let at = 1_706_691_600_000;
        assert_next(at, REPEAT_NONE, at - 1, 0, Some(at));
        assert_next(at, REPEAT_DAILY, at, 0, Some(at + DAY));
        assert_next(at, REPEAT_WEEKLY, at, 0, Some(at + 7 * DAY));
        // 2024-02-01 00:00 UTC 时，1 月 31 日的月周期下一次是 2 月 29 日 09:00。
        assert_next(
            at,
            REPEAT_MONTHLY,
            1_706_777_600_000,
            0,
            Some(1_709_197_200_000),
        );
    }

    #[test]
    fn daily_skips_overdue_periods_and_preserves_wall_clock() {
        let at = local(2026, 11, 30, 9, 30, 480);
        assert_next(at, REPEAT_DAILY, at - 1, 480, Some(at));
        assert_next(
            at,
            REPEAT_DAILY,
            at,
            480,
            Some(local(2026, 12, 1, 9, 30, 480)),
        );
        assert_next(
            at,
            REPEAT_DAILY,
            local(2026, 12, 3, 8, 0, 480),
            480,
            Some(local(2026, 12, 3, 9, 30, 480)),
        );
        assert_next(
            at,
            REPEAT_DAILY,
            local(2026, 12, 3, 9, 30, 480),
            480,
            Some(local(2026, 12, 4, 9, 30, 480)),
        );
    }

    #[test]
    fn weekly_skips_missed_weeks_and_keeps_weekday() {
        // 2026-11-30 是周一。
        let at = local(2026, 11, 30, 9, 0, 480);
        assert_next(
            at,
            REPEAT_WEEKLY,
            local(2026, 12, 6, 23, 59, 480),
            480,
            Some(local(2026, 12, 7, 9, 0, 480)),
        );
        assert_next(
            at,
            REPEAT_WEEKLY,
            local(2026, 12, 14, 9, 0, 480),
            480,
            Some(local(2026, 12, 21, 9, 0, 480)),
        );
    }

    #[test]
    fn monthly_january_31_clamps_without_drifting_the_anchor() {
        let at = local(2024, 1, 31, 9, 0, 480); // 闰年
        assert_next(
            at,
            REPEAT_MONTHLY,
            local(2024, 2, 1, 0, 0, 480),
            480,
            Some(local(2024, 2, 29, 9, 0, 480)),
        );
        assert_next(
            at,
            REPEAT_MONTHLY,
            local(2024, 2, 29, 8, 59, 480),
            480,
            Some(local(2024, 2, 29, 9, 0, 480)),
        );
        // 2 月 29 日到点后回到 anchor 31 日，而不是继续用 29 日。
        assert_next(
            at,
            REPEAT_MONTHLY,
            local(2024, 2, 29, 9, 0, 480),
            480,
            Some(local(2024, 3, 31, 9, 0, 480)),
        );
        assert_next(
            at,
            REPEAT_MONTHLY,
            local(2024, 3, 31, 9, 0, 480),
            480,
            Some(local(2024, 4, 30, 9, 0, 480)),
        );
        assert_next(
            at,
            REPEAT_MONTHLY,
            local(2024, 4, 30, 9, 0, 480),
            480,
            Some(local(2024, 5, 31, 9, 0, 480)),
        );

        let non_leap = local(2023, 1, 31, 9, 0, 480);
        assert_next(
            non_leap,
            REPEAT_MONTHLY,
            local(2023, 2, 1, 0, 0, 480),
            480,
            Some(local(2023, 2, 28, 9, 0, 480)),
        );
    }

    #[test]
    fn monthly_preserves_non_end_anchor_and_handles_year_wrap() {
        let jan30 = local(2024, 1, 30, 9, 0, 480);
        assert_next(
            jan30,
            REPEAT_MONTHLY,
            local(2024, 2, 29, 9, 0, 480),
            480,
            Some(local(2024, 3, 30, 9, 0, 480)),
        );

        let leap_day = local(2024, 2, 29, 9, 0, 480);
        assert_next(
            leap_day,
            REPEAT_MONTHLY,
            local(2024, 3, 1, 0, 0, 480),
            480,
            Some(local(2024, 3, 29, 9, 0, 480)),
        );

        let dec31 = local(2024, 12, 31, 23, 59, 480);
        assert_next(
            dec31,
            REPEAT_MONTHLY,
            dec31,
            480,
            Some(local(2025, 1, 31, 23, 59, 480)),
        );
    }

    #[test]
    fn yearly_leap_day_skips_non_leap_years() {
        let at = local(2024, 2, 29, 10, 15, 540);
        assert_next(
            at,
            REPEAT_YEARLY,
            local(2025, 2, 28, 23, 59, 540),
            540,
            Some(local(2028, 2, 29, 10, 15, 540)),
        );
        assert_next(
            at,
            REPEAT_YEARLY,
            local(2028, 2, 29, 10, 14, 540),
            540,
            Some(local(2028, 2, 29, 10, 15, 540)),
        );
        assert_next(
            at,
            REPEAT_YEARLY,
            local(2028, 2, 29, 10, 15, 540),
            540,
            Some(local(2032, 2, 29, 10, 15, 540)),
        );
    }

    #[test]
    fn yearly_handles_non_leap_century_and_ordinary_dates() {
        let century = local(2096, 2, 29, 8, 0, 0);
        assert_next(
            century,
            REPEAT_YEARLY,
            local(2097, 1, 1, 0, 0, 0),
            0,
            Some(local(2104, 2, 29, 8, 0, 0)),
        );

        let new_years_eve = local(2024, 12, 31, 23, 59, 480);
        assert_next(
            new_years_eve,
            REPEAT_YEARLY,
            new_years_eve,
            480,
            Some(local(2025, 12, 31, 23, 59, 480)),
        );
    }

    #[test]
    fn birthday_yearly_uses_the_same_gregorian_leap_policy() {
        let at = local(2024, 2, 29, 0, 0, 480);
        for repeat in [REPEAT_YEARLY, REPEAT_BIRTHDAY_YEARLY] {
            assert_next(
                at,
                repeat,
                local(2025, 2, 28, 0, 0, 480),
                480,
                Some(local(2028, 2, 29, 0, 0, 480)),
            );
        }
    }

    #[test]
    fn custom_every_n_days_skips_overdue_intervals() {
        let at = local(2024, 3, 1, 8, 0, 480);
        let repeat = encode_custom_repeat(2).unwrap();
        assert_next(at, repeat, at - 1, 480, Some(at));
        assert_next(at, repeat, at, 480, Some(local(2024, 3, 3, 8, 0, 480)));
        assert_next(
            at,
            repeat,
            local(2024, 3, 2, 7, 0, 480),
            480,
            Some(local(2024, 3, 3, 8, 0, 480)),
        );
        assert_next(
            at,
            repeat,
            local(2024, 3, 3, 8, 0, 480),
            480,
            Some(local(2024, 3, 5, 8, 0, 480)),
        );
        assert_next(
            at,
            repeat,
            local(2024, 3, 10, 7, 0, 480),
            480,
            Some(local(2024, 3, 11, 8, 0, 480)),
        );
    }

    #[test]
    fn custom_days_are_civil_days_not_calendar_years() {
        let at = local(2024, 2, 29, 9, 0, 0);
        let repeat = encode_custom_repeat(365).unwrap();
        let first = local(2025, 2, 28, 9, 0, 0); // leap day + 365 civil days
        assert_next(at, repeat, first - 1, 0, Some(first));
        assert_next(at, repeat, first, 0, Some(local(2026, 2, 28, 9, 0, 0)));

        let one_day = encode_custom_repeat(1).unwrap();
        assert_next(
            local(2024, 12, 31, 9, 0, 0),
            one_day,
            local(2025, 1, 1, 8, 0, 0),
            0,
            Some(local(2025, 1, 1, 9, 0, 0)),
        );
    }

    #[test]
    fn fixed_offsets_change_local_date_at_the_same_epoch() {
        let utc = local(2026, 1, 1, 0, 30, 0);
        let plus_one = local(2026, 1, 1, 1, 30, 60);
        let minus_five = local(2025, 12, 31, 19, 30, -300);
        assert_eq!(plus_one, utc);
        assert_eq!(minus_five, utc);

        assert_next(
            plus_one,
            REPEAT_DAILY,
            plus_one,
            60,
            Some(local(2026, 1, 2, 1, 30, 60)),
        );
        assert_next(
            minus_five,
            REPEAT_DAILY,
            minus_five,
            -300,
            Some(local(2026, 1, 1, 19, 30, -300)),
        );
    }

    #[test]
    fn dst_like_offsets_keep_local_recurrence_times() {
        // 使用 -05:00 模拟春季跳时前后的固定偏移输入；不引入真实 DST 数据库。
        let at = local(2024, 3, 9, 2, 30, -300);
        assert_next(
            at,
            REPEAT_DAILY,
            local(2024, 3, 10, 1, 59, -300),
            -300,
            Some(local(2024, 3, 10, 2, 30, -300)),
        );
        assert_next(
            at,
            REPEAT_DAILY,
            local(2024, 3, 10, 3, 0, -300),
            -300,
            Some(local(2024, 3, 11, 2, 30, -300)),
        );

        for offset in [-720, -300, 60, 120, 840] {
            let at = local(2026, 1, 31, 23, 45, offset);
            assert_next(
                at,
                REPEAT_MONTHLY,
                local(2026, 2, 1, 0, 0, offset),
                offset,
                Some(local(2026, 2, 28, 23, 45, offset)),
            );
        }
    }

    #[test]
    fn recurrence_preserves_seconds_and_milliseconds() {
        let minute_start = local(2026, 11, 30, 9, 30, 480);
        let at = minute_start + 45_123; // 09:30:45.123
        assert_next(
            at,
            REPEAT_DAILY,
            at,
            480,
            Some(local(2026, 12, 1, 9, 30, 480) + 45_123),
        );
        assert_next(
            at,
            REPEAT_MONTHLY,
            at,
            480,
            Some(local(2026, 12, 30, 9, 30, 480) + 45_123),
        );
    }

    #[test]
    fn invalid_inputs_and_unrepresentable_future_return_none() {
        let future = local(2026, 11, 30, 9, 0, 480);
        assert_next(0, REPEAT_DAILY, 0, 480, None);
        assert_next(-1, REPEAT_DAILY, -2, 480, None);
        assert_next(future, 6, future - 1, 480, None);
        assert_next(future, 10, future - 1, 480, None);
        assert_next(future, REPEAT_NONE, future - 1, -721, None);
        assert_next(future, REPEAT_NONE, future - 1, 841, None);
        assert_next(future, REPEAT_NONE, future - 1, i64::MAX, None);

        // 固定偏移的上下限仍可用。
        for offset in [-720, 840] {
            let at = local(2026, 1, 1, 9, 0, offset);
            assert_next(at, REPEAT_NONE, at - 1, offset, Some(at));
        }

        assert_next(i64::MAX, REPEAT_NONE, i64::MAX - 1, 0, Some(i64::MAX));
        assert_next(i64::MAX, REPEAT_DAILY, i64::MAX, 0, None);
    }
}
