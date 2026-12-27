package com.nocturne.snow

import com.nocturne.snow.ui.TimeText
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class TimeTextTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `today shows clock`() {
        val now = at(2026, 12, 25, 20, 0)
        assertEquals("09:05", TimeText.listLabel(at(2026, 12, 25, 9, 5), now, zone))
    }

    @Test
    fun `yesterday shows label`() {
        val now = at(2026, 12, 25, 20, 0)
        assertEquals("昨天", TimeText.listLabel(at(2026, 12, 24, 23, 59), now, zone))
    }

    @Test
    fun `within a week shows weekday`() {
        val now = at(2026, 12, 25, 20, 0) // 周五
        assertEquals("星期三", TimeText.listLabel(at(2026, 12, 23, 8, 0), now, zone))
        assertEquals("星期六", TimeText.listLabel(at(2026, 12, 19, 8, 0), now, zone))
    }

    @Test
    fun `older shows date`() {
        val now = at(2026, 12, 25, 20, 0)
        assertEquals("12月11日", TimeText.listLabel(at(2026, 12, 11, 8, 0), now, zone))
        assertEquals("2025年12月31日", TimeText.listLabel(at(2025, 12, 31, 8, 0), now, zone))
    }

    @Test
    fun `moment label shows relative time`() {
        val now = at(2026, 12, 25, 20, 0)
        assertEquals("刚刚", TimeText.momentLabel(at(2026, 12, 25, 20, 0), now, zone))
        assertEquals("5 分钟前", TimeText.momentLabel(at(2026, 12, 25, 19, 55), now, zone))
        assertEquals("3 小时前", TimeText.momentLabel(at(2026, 12, 25, 17, 0), now, zone))
        assertEquals("昨天 22:00", TimeText.momentLabel(at(2026, 12, 24, 22, 0), now, zone))
        assertEquals("星期三 08:00", TimeText.momentLabel(at(2026, 12, 23, 8, 0), now, zone))
        assertEquals("2025年12月31日 08:00", TimeText.momentLabel(at(2025, 12, 31, 8, 0), now, zone))
    }

    @Test
    fun `day separator follows calendar day`() {
        val now = at(2026, 12, 25, 20, 0)
        assertEquals("今天", TimeText.dayLabel(at(2026, 12, 25, 0, 1), now, zone))
        assertEquals("昨天", TimeText.dayLabel(at(2026, 12, 24, 23, 59), now, zone))
        assertEquals("12月1日", TimeText.dayLabel(at(2026, 12, 1, 12, 0), now, zone))
        assertEquals(true, TimeText.sameDay(at(2026, 12, 25, 0, 1), at(2026, 12, 25, 23, 59), zone))
        assertEquals(false, TimeText.sameDay(at(2026, 12, 25, 0, 1), at(2026, 12, 26, 0, 0), zone))
    }
}
