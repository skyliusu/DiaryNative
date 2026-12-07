package com.mt.pronto.birthday

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 生日工具纯 JVM 单元测试（不依赖 Android framework）。
 * 农历 ground truth 来自 1900–2100 lunarInfo 表的公开校验值（春节 / 闰月）。
 */
class BirthdayUtilsTest {

    // ── 编解码 ──

    @Test
    fun `encode decode round trip`() {
        val b = BirthdayUtils.Birthday(
            calendar = BirthdayUtils.CAL_LUNAR,
            year = 1990,
            month = 8,
            day = 15,
            leap = false,
            name = "妈妈"
        )
        val encoded = BirthdayUtils.encode(b)
        assertEquals("1|1|1990|8|15|0|妈妈", encoded)
        assertEquals(b, BirthdayUtils.decode(encoded))
    }

    @Test
    fun `encode filters pipe and newlines from name`() {
        val b = BirthdayUtils.Birthday(month = 10, day = 3, name = "爸|爸\n妈")
        val encoded = BirthdayUtils.encode(b)
        assertEquals("1|0|0|10|3|0|爸爸妈", encoded)
    }

    @Test
    fun `decode rejects malformed`() {
        assertNull(BirthdayUtils.decode(""))
        assertNull(BirthdayUtils.decode("garbage"))
        assertNull(BirthdayUtils.decode("2|0|1990|8|15|0|妈妈"))
        assertNull(BirthdayUtils.decode("1|x|1990|8|15|0|妈妈"))
        assertNull(BirthdayUtils.decode("1|0|1990|8|15|0"))
    }

    // ── 公历 → 农历（春节 / 闰月基准） ──

    @Test
    fun `solar to lunar base`() {
        val l = BirthdayUtils.solarToLunar(LocalDate.of(1900, 1, 31))
        assertEquals(1900, l.year)
        assertEquals(1, l.month)
        assertEquals(1, l.day)
        assertEquals(false, l.leap)
    }

    @Test
    fun `solar to lunar spring festivals`() {
        val cases = listOf(
            LocalDate.of(2020, 1, 25) to BirthdayUtils.LunarDate(2020, 1, 1, false),
            LocalDate.of(2021, 2, 12) to BirthdayUtils.LunarDate(2021, 1, 1, false),
            LocalDate.of(2024, 2, 10) to BirthdayUtils.LunarDate(2024, 1, 1, false),
            LocalDate.of(2025, 1, 29) to BirthdayUtils.LunarDate(2025, 1, 1, false)
        )
        cases.forEach { (solar, expected) ->
            assertEquals("春节 $solar", expected, BirthdayUtils.solarToLunar(solar))
        }
    }

    @Test
    fun `solar to lunar leap months`() {
        assertEquals(
            BirthdayUtils.LunarDate(2023, 2, 1, true),
            BirthdayUtils.solarToLunar(LocalDate.of(2023, 3, 22))
        )
        assertEquals(
            BirthdayUtils.LunarDate(2020, 4, 1, true),
            BirthdayUtils.solarToLunar(LocalDate.of(2020, 5, 23))
        )
        assertEquals(
            BirthdayUtils.LunarDate(2020, 12, 26, false),
            BirthdayUtils.solarToLunar(LocalDate.of(2021, 2, 7))
        )
    }

    // ── 农历 → 公历 ──

    @Test
    fun `lunar to solar ground truths`() {
        assertEquals(LocalDate.of(1900, 1, 31), BirthdayUtils.lunarToSolar(1900, 1, 1, false))
        assertEquals(LocalDate.of(2020, 1, 25), BirthdayUtils.lunarToSolar(2020, 1, 1, false))
        assertEquals(LocalDate.of(2025, 1, 29), BirthdayUtils.lunarToSolar(2025, 1, 1, false))
        assertEquals(LocalDate.of(2024, 9, 17), BirthdayUtils.lunarToSolar(2024, 8, 15, false))
        assertEquals(LocalDate.of(1990, 5, 28), BirthdayUtils.lunarToSolar(1990, 5, 5, false))
        assertEquals(LocalDate.of(2023, 3, 22), BirthdayUtils.lunarToSolar(2023, 2, 1, true))
        assertEquals(LocalDate.of(2020, 5, 23), BirthdayUtils.lunarToSolar(2020, 4, 1, true))
    }

    @Test
    fun `lunar to solar clamps out of range day`() {
        // 农历 2000 年腊月仅 29 天，三十被裁剪到廿九
        assertEquals(LocalDate.of(2001, 1, 23), BirthdayUtils.lunarToSolar(2000, 12, 30, false))
        assertEquals(
            BirthdayUtils.LunarDate(2000, 12, 29, false),
            BirthdayUtils.solarToLunar(LocalDate.of(2001, 1, 23))
        )
    }

    @Test
    fun `lunar to solar rejects invalid leap`() {
        // 2023 年闰二月，闰三月不存在
        assertNull(BirthdayUtils.lunarToSolar(2023, 3, 1, true))
        // 越界年份
        assertNull(BirthdayUtils.lunarToSolar(1899, 1, 1, false))
        assertNull(BirthdayUtils.lunarToSolar(2101, 1, 1, false))
    }

    @Test
    fun `lunar solar round trip`() {
        val dates = listOf(
            LocalDate.of(1990, 3, 15),
            LocalDate.of(2000, 8, 8),
            LocalDate.of(2017, 6, 20),
            LocalDate.of(2024, 10, 1),
            LocalDate.of(2033, 12, 25)
        )
        dates.forEach { d ->
            val l = BirthdayUtils.solarToLunar(d)
            val back = BirthdayUtils.lunarToSolar(l.year, l.month, l.day, l.leap)
            assertNotNull("round trip $d", back)
            assertEquals(d, back)
        }
    }

    // ── 展示文案 ──

    @Test
    fun `display solar and lunar`() {
        val solar = BirthdayUtils.Birthday(month = 10, day = 3, name = "爸爸")
        assertEquals("爸爸 · 10月3日", BirthdayUtils.display(solar))

        val lunar = BirthdayUtils.Birthday(
            calendar = BirthdayUtils.CAL_LUNAR, month = 8, day = 15, name = "妈妈"
        )
        assertEquals("妈妈 · 农历八月十五", BirthdayUtils.display(lunar))

        val leap = BirthdayUtils.Birthday(
            calendar = BirthdayUtils.CAL_LUNAR, month = 2, day = 1, leap = true
        )
        assertEquals("农历闰二月初一", BirthdayUtils.display(leap))
    }

    @Test
    fun `notification title`() {
        val b = BirthdayUtils.Birthday(month = 8, day = 15, name = "小满")
        assertEquals("🎂 今天是 小满 的生日", BirthdayUtils.notificationTitle(BirthdayUtils.encode(b)))
        assertEquals("记忆提醒", BirthdayUtils.notificationTitle(""))
        assertEquals("记忆提醒", BirthdayUtils.notificationTitle("broken"))
    }

    // ── 下一次生日 / 倒计时 ──

    @Test
    fun `next solar date for solar birthday`() {
        val b = BirthdayUtils.Birthday(month = 10, day = 3)
        val today = LocalDate.of(2026, 9, 25)
        assertEquals(Triple(2026, 10, 3), BirthdayUtils.nextSolarDate(b, today))
        assertEquals(8, BirthdayUtils.daysUntil(b, today))
    }

    @Test
    fun `solar birthday today returns today`() {
        val b = BirthdayUtils.Birthday(month = 10, day = 3)
        val today = LocalDate.of(2026, 10, 3)
        assertEquals(Triple(2026, 10, 3), BirthdayUtils.nextSolarDate(b, today))
        assertEquals(0, BirthdayUtils.daysUntil(b, today))
        assertEquals("就是今天 🎂", BirthdayUtils.countdownText(BirthdayUtils.encode(b), today))
    }

    @Test
    fun `solar birthday rolls to next year`() {
        val b = BirthdayUtils.Birthday(month = 1, day = 5)
        val today = LocalDate.of(2026, 1, 6)
        assertEquals(Triple(2027, 1, 5), BirthdayUtils.nextSolarDate(b, today))
    }

    @Test
    fun `leap day birthday clamps in non leap year`() {
        val b = BirthdayUtils.Birthday(month = 2, day = 29)
        val today = LocalDate.of(2026, 1, 1)
        assertEquals(Triple(2026, 2, 28), BirthdayUtils.nextSolarDate(b, today))
    }

    @Test
    fun `next solar date for lunar birthday`() {
        // 农历八月十五，2026 年对应公历 2026-09-25
        val b = BirthdayUtils.Birthday(calendar = BirthdayUtils.CAL_LUNAR, month = 8, day = 15)
        val today = LocalDate.of(2026, 9, 20)
        val (y, m, d) = BirthdayUtils.nextSolarDate(b, today)
        val solar = LocalDate.of(y, m, d)
        assertTrue("lunar next should be after today: $solar", solar.isAfter(today) || solar == today)
        val l = BirthdayUtils.solarToLunar(solar)
        assertEquals(8, l.month)
        assertEquals(15, l.day)
    }

    @Test
    fun `age on next birthday`() {
        val b = BirthdayUtils.Birthday(year = 1990, month = 10, day = 3)
        val today = LocalDate.of(2026, 9, 25)
        assertEquals(36, BirthdayUtils.ageOnNext(b, today))
        assertEquals(null, BirthdayUtils.ageOnNext(BirthdayUtils.Birthday(month = 10, day = 3), today))
    }

    @Test
    fun `countdown and next date text`() {
        val b = BirthdayUtils.Birthday(month = 10, day = 3)
        val encoded = BirthdayUtils.encode(b)
        val today = LocalDate.of(2026, 9, 25)
        assertEquals("还有 8 天", BirthdayUtils.countdownText(encoded, today))
        assertEquals("下次：2026年10月3日", BirthdayUtils.nextDateText(encoded, today))
    }

    // ── 提醒时刻 ──

    @Test
    fun `next birthday at nine`() {
        val zone = ZoneId.systemDefault()
        fun at(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
            LocalDate.of(y, m, d).atTime(h, min).atZone(zone).toInstant().toEpochMilli()

        val b = BirthdayUtils.Birthday(month = 10, day = 3)
        val encoded = BirthdayUtils.encode(b)

        // 生日前：目标为 10-03 09:00
        val before = at(2026, 9, 25, 8, 0)
        val expected = at(2026, 10, 3, 9, 0)
        assertEquals(expected, BirthdayUtils.nextBirthdayAt9(encoded, before))

        // 生日当天 08:00（未到 09:00）：仍是今天 09:00
        val morning = at(2026, 10, 3, 8, 0)
        assertEquals(at(2026, 10, 3, 9, 0), BirthdayUtils.nextBirthdayAt9(encoded, morning))

        // 生日当天 10:00（已过 09:00）：顺延到明年
        val after = at(2026, 10, 3, 10, 0)
        assertEquals(at(2027, 10, 3, 9, 0), BirthdayUtils.nextBirthdayAt9(encoded, after))
    }

    @Test
    fun `next birthday millis advances lunar yearly`() {
        val zone = ZoneId.systemDefault()
        val b = BirthdayUtils.Birthday(calendar = BirthdayUtils.CAL_LUNAR, month = 8, day = 15)
        val encoded = BirthdayUtils.encode(b)
        // 以农历 2026 年八月十五的公历日期作为 prev target，验证 next 严格晚于它
        val first = BirthdayUtils.nextBirthdayAt9(encoded, Instant.parse("2026-01-01T00:00:00Z").toEpochMilli())
        assertTrue(first > 0L)
        val now = first + 1000L
        val next = BirthdayUtils.nextBirthdayMillis(encoded, first, now)
        assertTrue("lunar yearly next should advance: $next > $first", next > first)
        // next 对应的农历仍是八月十五
        val l = BirthdayUtils.solarToLunar(Instant.ofEpochMilli(next).atZone(zone).toLocalDate())
        assertEquals(8, l.month)
        assertEquals(15, l.day)
        val gap = ChronoUnit.DAYS.between(
            Instant.ofEpochMilli(first).atZone(zone).toLocalDate(),
            Instant.ofEpochMilli(next).atZone(zone).toLocalDate()
        )
        assertTrue("gap should be roughly a lunar year: $gap", gap in 340..390)
    }

    @Test
    fun `next birthday millis returns zero for broken encoded`() {
        assertEquals(0L, BirthdayUtils.nextBirthdayMillis("broken", 1L, 2L))
    }

    @Test
    fun `max day for solar february`() {
        assertEquals(29, BirthdayUtils.maxDayFor(BirthdayUtils.CAL_SOLAR, 2))
        assertEquals(31, BirthdayUtils.maxDayFor(BirthdayUtils.CAL_SOLAR, 1))
        assertEquals(30, BirthdayUtils.maxDayFor(BirthdayUtils.CAL_LUNAR, 2))
    }
}
