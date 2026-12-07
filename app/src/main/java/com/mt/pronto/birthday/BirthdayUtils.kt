package com.mt.pronto.birthday

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 生日工具：阳历 / 农历互换、编码、倒计时与每年提醒时刻。
 *
 * 纯 Kotlin（仅依赖 java.time，minSdk 26 原生可用），不碰 Android framework，
 * 因此可直接跑 JVM 单元测试。农历换算基于 1900–2100 的 lunarInfo 表，
 * 基准 `BASE` = 农历 1900 年正月初一 = 公历 1900-01-31。
 *
 * 存储用单列 `birthday: String`，编码 `"v|calendar|year|month|day|leap|name"`：
 * - calendar: 0 阳历 / 1 农历
 * - year: 出生年（农历为农历年），0 = 未知
 * - month/day: 月 / 日（农历月 1..12、日 1..30）
 * - leap: 农历闰月标记（仅农历有效）
 * - name: 名字（编码时过滤 `|` 与换行）
 */
object BirthdayUtils {

    const val CAL_SOLAR = 0
    const val CAL_LUNAR = 1

    /** 与 ReminderScheduler.reminderRepeat 对齐：阳历每年沿用 4，农历每年新增 5。 */
    const val REPEAT_SOLAR_YEARLY = 4
    const val REPEAT_LUNAR_YEARLY = 5

    private const val VERSION = 1

    data class Birthday(
        val calendar: Int = CAL_SOLAR,
        val year: Int = 0,
        val month: Int,
        val day: Int,
        val leap: Boolean = false,
        val name: String = ""
    )

    data class LunarDate(val year: Int, val month: Int, val day: Int, val leap: Boolean)

    // ────────────────────────── 编解码 ──────────────────────────

    fun encode(b: Birthday): String {
        val cleanName = b.name
            .replace("|", "")
            .replace("\n", "")
            .replace("\r", "")
            .trim()
        return buildList {
            add(VERSION.toString())
            add(b.calendar.coerceIn(0, 1).toString())
            add(b.year.coerceIn(0, 2100).toString())
            add(b.month.coerceIn(1, 12).toString())
            add(b.day.coerceIn(1, 31).toString())
            add(if (b.leap) "1" else "0")
            add(cleanName)
        }.joinToString("|")
    }

    fun decode(s: String): Birthday? {
        if (s.isBlank()) return null
        val parts = s.split("|", limit = 7)
        if (parts.size != 7) return null
        return try {
            if (parts[0].toInt() != VERSION) return null
            Birthday(
                calendar = parts[1].toInt().coerceIn(0, 1),
                year = parts[2].toInt().coerceIn(0, 2100),
                month = parts[3].toInt().coerceIn(1, 12),
                day = parts[4].toInt().coerceIn(1, 31),
                leap = parts[5] == "1",
                name = parts[6]
            )
        } catch (e: NumberFormatException) {
            null
        }
    }

    // ────────────────────────── 农历表 ──────────────────────────

    /** 1900..2100，共 201 项；低位含闰月信息，含 2033 修正。 */
    private val LUNAR_INFO = intArrayOf(
        0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
        0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
        0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
        0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
        0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
        0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
        0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
        0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
        0x0d520
    )

    private val BASE: LocalDate = LocalDate.of(1900, 1, 31)

    private fun info(y: Int): Int = LUNAR_INFO.getOrElse(y - 1900) { 0 }

    private fun leapMonth(y: Int): Int = info(y) and 0xf

    private fun leapDays(y: Int): Int =
        if (leapMonth(y) > 0) (if ((info(y) and 0x10000) != 0) 30 else 29) else 0

    private fun monthDays(y: Int, m: Int): Int =
        if ((info(y) and (0x10000 shr m)) != 0) 30 else 29

    private fun yearDays(y: Int): Int {
        var s = 348
        var i = 0x8000
        while (i > 0x8) {
            if ((info(y) and i) != 0) s += 1
            i = i shr 1
        }
        return s + leapDays(y)
    }

    /** 公历 → 农历。 */
    fun solarToLunar(d: LocalDate): LunarDate {
        val query = if (d.isBefore(BASE)) BASE else d
        var offset = ChronoUnit.DAYS.between(BASE, query).toInt()
        var y = 1900
        var temp = 0
        while (y < 2101 && offset > 0) {
            temp = yearDays(y)
            offset -= temp
            y += 1
        }
        if (offset < 0) {
            offset += temp
            y -= 1
        }
        val ly = y
        val leap = leapMonth(ly)
        var isLeap = false
        var m = 1
        while (m < 13 && offset > 0) {
            if (leap > 0 && m == leap + 1 && !isLeap) {
                m -= 1
                isLeap = true
                temp = leapDays(ly)
            } else {
                temp = monthDays(ly, m)
            }
            if (isLeap && m == leap + 1) isLeap = false
            offset -= temp
            m += 1
        }
        if (offset == 0 && leap > 0 && m == leap + 1) {
            if (isLeap) isLeap = false
            else {
                isLeap = true
                m -= 1
            }
        }
        if (offset < 0) {
            offset += temp
            m -= 1
        }
        return LunarDate(ly, m.coerceIn(1, 12), offset + 1, isLeap)
    }

    /** 农历 → 公历；该年无此闰月或越界返回 null。 */
    fun lunarToSolar(ly: Int, lm: Int, ld: Int, isLeap: Boolean): LocalDate? {
        if (ly < 1900 || ly > 2100 || lm !in 1..12) return null
        val leap = leapMonth(ly)
        if (isLeap && leap != lm) return null
        val useLeap = isLeap && leap == lm
        var off = 0L
        for (y in 1900 until ly) off += yearDays(y)
        off += (1 until lm).sumOf { monthDays(ly, it) }
        if (leap in 1 until lm) off += leapDays(ly)
        if (useLeap) off += monthDays(ly, lm)
        val mlen = if (useLeap) leapDays(ly) else monthDays(ly, lm)
        val day = minOf(ld, mlen)
        off += day - 1
        return BASE.plusDays(off)
    }

    // ────────────────────────── 下一次生日 ──────────────────────────

    /** 给定「周期年份」返回该年的公历生日：阳历 year=公历年，农历 year=农历年。 */
    private fun occurrenceInYear(b: Birthday, year: Int): LocalDate? {
        if (year !in 1900..2100) return null
        return if (b.calendar == CAL_SOLAR) {
            val maxDay = LocalDate.of(year, b.month, 1).lengthOfMonth()
            LocalDate.of(year, b.month, minOf(b.day, maxDay))
        } else {
            var d = lunarToSolar(year, b.month, b.day, b.leap)
            // 闰月生日遇到该年无此闰月 → 过普通月
            if (d == null && b.leap) d = lunarToSolar(year, b.month, b.day, false)
            d
        }
    }

    /** 下一次生日的公历日期（含今天），返回 (年, 月, 日)。 */
    fun nextSolarDate(b: Birthday, today: LocalDate = LocalDate.now()): Triple<Int, Int, Int> {
        val startYear = if (b.calendar == CAL_SOLAR) today.year else solarToLunar(today).year
        for (y in (startYear - 1)..(startYear + 6)) {
            val d = occurrenceInYear(b, y) ?: continue
            if (!d.isBefore(today)) return Triple(d.year, d.monthValue, d.dayOfMonth)
        }
        return Triple(today.year, b.month, b.day)
    }

    /** 严格晚于 after 的下一次生日公历日期（年, 月, 日）。 */
    private fun nextSolarDateAfter(b: Birthday, after: LocalDate): Triple<Int, Int, Int> {
        val startYear = if (b.calendar == CAL_SOLAR) after.year else solarToLunar(after).year
        for (y in (startYear - 1)..(startYear + 6)) {
            val d = occurrenceInYear(b, y) ?: continue
            if (d.isAfter(after)) return Triple(d.year, d.monthValue, d.dayOfMonth)
        }
        return Triple(after.year, after.monthValue, after.dayOfMonth)
    }

    fun daysUntil(b: Birthday, today: LocalDate = LocalDate.now()): Int {
        val (y, m, d) = nextSolarDate(b, today)
        return ChronoUnit.DAYS.between(today, LocalDate.of(y, m, d)).toInt()
    }

    /** 下一次生日将满的周岁；出生年未知返回 null。 */
    fun ageOnNext(b: Birthday, today: LocalDate = LocalDate.now()): Int? {
        if (b.year <= 0) return null
        val (ny, nm, nd) = nextSolarDate(b, today)
        val next = LocalDate.of(ny, nm, nd)
        val age = if (b.calendar == CAL_SOLAR) ny - b.year
        else solarToLunar(next).year - b.year
        return if (age >= 0) age else null
    }

    // ────────────────────────── 提醒时刻 ──────────────────────────

    /**
     * 生日「每年提醒」的首次目标时刻：下一次生日当天 09:00；
     * 若今天就是生日且已过 09:00，则顺延到下一年。
     */
    fun nextBirthdayAt9(encoded: String, nowMillis: Long = System.currentTimeMillis()): Long {
        val b = decode(encoded) ?: return 0L
        val zone = ZoneId.systemDefault()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        val (y, m, d) = nextSolarDate(b, today)
        var millis = LocalDate.of(y, m, d).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        if (millis <= nowMillis) {
            val (y2, m2, d2) = nextSolarDateAfter(b, today)
            millis = LocalDate.of(y2, m2, d2).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        }
        return millis
    }

    /**
     * 农历每年提醒（reminderRepeat=5）触发后，计算下一次目标时刻：
     * 沿用 prevTarget 的时分，推进到下一次农历/阳历生日，返回 0 表示停止。
     */
    fun nextBirthdayMillis(
        encoded: String,
        prevTargetMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): Long {
        val b = decode(encoded) ?: return 0L
        val zone = ZoneId.systemDefault()
        val prev = Instant.ofEpochMilli(prevTargetMillis).atZone(zone)
        val after = prev.toLocalDate()
        val (y, m, d) = nextSolarDateAfter(b, after)
        val target = LocalDate.of(y, m, d)
            .atTime(prev.hour, prev.minute)
            .atZone(zone)
            .toInstant()
            .toEpochMilli()
        return if (target > nowMillis) target else 0L
    }

    // ────────────────────────── 展示文案 ──────────────────────────

    private val LUNAR_MONTHS = arrayOf("", "正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
    private val CN = arrayOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九", "十")

    fun lunarMonthName(m: Int): String = (LUNAR_MONTHS.getOrNull(m) ?: m.toString()) + "月"

    fun lunarDayName(d: Int): String = when {
        d == 10 -> "初十"
        d == 20 -> "二十"
        d == 30 -> "三十"
        d < 10 -> "初${CN[d]}"
        d < 20 -> "十${CN[d - 10]}"
        d < 30 -> "廿${CN[d - 20]}"
        else -> d.toString()
    }

    /** 短标签：如「妈妈 · 农历八月十五」「爸爸 · 10月3日」。 */
    fun display(b: Birthday): String {
        val dateStr = if (b.calendar == CAL_SOLAR) {
            "${b.month}月${b.day}日"
        } else {
            "${if (b.leap) "闰" else ""}${lunarMonthName(b.month)}${lunarDayName(b.day)}"
        }
        val prefix = if (b.name.isNotBlank()) "${b.name} · " else ""
        val calTag = if (b.calendar == CAL_LUNAR) "农历" else ""
        return prefix + calTag + dateStr
    }

    fun display(encoded: String): String = decode(encoded)?.let { display(it) } ?: ""

    /** 倒计时：今天=「就是今天」。 */
    fun countdownText(encoded: String, today: LocalDate = LocalDate.now()): String {
        val b = decode(encoded) ?: return ""
        return when (val days = daysUntil(b, today)) {
            0 -> "就是今天 🎂"
            1 -> "还有 1 天"
            else -> "还有 $days 天"
        }
    }

    /** 下一次生日的公历日期文案，如「下次：2026年9月25日」。 */
    fun nextDateText(encoded: String, today: LocalDate = LocalDate.now()): String {
        val b = decode(encoded) ?: return ""
        val (y, m, d) = nextSolarDate(b, today)
        return "下次：${y}年${m}月${d}日"
    }

    /** 年龄文案，如「将满 30 岁」；未知出生年返回 null。 */
    fun ageText(encoded: String, today: LocalDate = LocalDate.now()): String? {
        val b = decode(encoded) ?: return null
        return ageOnNext(b, today)?.let { "将满 $it 岁" }
    }

    /** 生日记忆的通知标题（生日化），普通提醒/解码失败返回「记忆提醒」。 */
    fun notificationTitle(encoded: String): String {
        if (encoded.isBlank()) return "记忆提醒"
        val b = decode(encoded) ?: return "记忆提醒"
        val who = b.name.ifBlank { null }
        return if (who != null) "🎂 今天是 $who 的生日" else "🎂 生日提醒"
    }

    /** 指定月份的最大天数（供滚轮使用）：阳历按闰年 2 月 29，农历恒 30（换算内部会裁剪）。 */
    fun maxDayFor(calendar: Int, month: Int): Int =
        if (calendar == CAL_SOLAR) LocalDate.of(2000, month.coerceIn(1, 12), 1).lengthOfMonth() else 30
}
