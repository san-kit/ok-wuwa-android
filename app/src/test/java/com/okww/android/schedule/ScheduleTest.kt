package com.okww.android.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class ScheduleTest {
    init {
        // a zone without daylight saving, so the expected times are fixed
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"))
    }

    private fun ms(s: String): Long = LocalDateTime.parse(s).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private fun fmt(v: Long?): String? = v?.let { Schedule.format(it) }

    private fun make(trigger: TriggerType, h: Int, m: Int, now: String, days: Int = 0, hours: Int = 0) =
        Schedule.create("DailyTask", "Daily", trigger, h, m, days, hours, 0, true, now = ms(now))

    @Test
    fun daily() {
        val s = make(TriggerType.Daily, 9, 0, "2026-12-24T10:00:00")
        // today's 09:00 is before creation: not run, next is tomorrow
        assertFalse(s.isDue(ms("2026-12-24T10:00:01")))
        assertEquals("2026-12-25 09:00", fmt(s.nextRun(ms("2026-12-24T10:00:00"))))
        assertTrue(s.isDue(ms("2026-12-25T09:00:00")))
        val ran = s.copy(handledUntil = ms("2026-12-25T09:00:02"))
        assertFalse(ran.isDue(ms("2026-12-25T12:00:00")))
        assertEquals("2026-12-26 09:00", fmt(ran.nextRun(ms("2026-12-25T09:00:02"))))
        // created before the time: runs today
        val early = make(TriggerType.Daily, 9, 0, "2026-12-24T08:00:00")
        assertEquals("2026-12-24 09:00", fmt(early.nextRun(ms("2026-12-24T08:00:00"))))
        // missed while off (StartWhenAvailable): due once
        assertTrue(early.isDue(ms("2026-12-26T20:00:00")))
    }

    @Test
    fun weeklyMondays() {
        // 2026-12-24 is a Thursday
        val s = make(TriggerType.Weekly, 5, 30, "2026-12-24T10:00:00")
        assertEquals("2026-12-28 05:30", fmt(s.nextRun(ms("2026-12-24T10:00:00"))))
        assertFalse(s.isDue(ms("2026-12-27T23:00:00")))
        assertTrue(s.isDue(ms("2026-12-28T05:30:00")))
        val ran = s.copy(handledUntil = ms("2026-12-28T05:30:01"))
        assertEquals("2027-01-04 05:30", fmt(ran.nextRun(ms("2026-12-28T05:30:01"))))
    }

    @Test
    fun monthlyFirst() {
        val s = make(TriggerType.Monthly, 4, 0, "2026-12-24T10:00:00")
        assertEquals("2027-01-01 04:00", fmt(s.nextRun(ms("2026-12-24T10:00:00"))))
        val ran = s.copy(handledUntil = ms("2027-01-01T04:00:01"))
        assertEquals("2027-02-01 04:00", fmt(ran.nextRun(ms("2027-01-01T04:00:01"))))
    }

    @Test
    fun once() {
        val past = make(TriggerType.Once, 9, 0, "2026-12-24T10:00:00")
        assertEquals("2026-12-25 09:00", fmt(past.nextRun(ms("2026-12-24T10:00:00"))))
        val future = make(TriggerType.Once, 11, 0, "2026-12-24T10:00:00")
        assertEquals("2026-12-24 11:00", fmt(future.nextRun(ms("2026-12-24T10:00:00"))))
        assertTrue(future.isDue(ms("2026-12-24T11:00:00")))
        val ran = future.copy(handledUntil = ms("2026-12-24T11:00:01"))
        assertNull(ran.nextRun(ms("2026-12-24T11:00:01")))
        assertFalse(ran.isDue(ms("2026-12-30T11:00:00")))
    }

    @Test
    fun customDaysAndHours() {
        val d = make(TriggerType.Custom, 9, 0, "2026-12-24T08:00:00", days = 3)
        assertEquals("2026-12-24 09:00", fmt(d.nextRun(ms("2026-12-24T08:00:00"))))
        val d1 = d.copy(handledUntil = ms("2026-12-24T09:00:01"))
        assertEquals("2026-12-27 09:00", fmt(d1.nextRun(ms("2026-12-24T09:00:01"))))
        assertFalse(d1.isDue(ms("2026-12-26T09:00:00")))
        assertTrue(d1.isDue(ms("2026-12-27T09:00:00")))

        val h = make(TriggerType.Custom, 9, 0, "2026-12-24T10:30:00", hours = 4)
        // start boundary 09:00 today, every 4 h: 13:00, 17:00, ...
        assertEquals("2026-12-24 13:00", fmt(h.nextRun(ms("2026-12-24T10:30:00"))))
        assertTrue(h.isDue(ms("2026-12-24T13:00:00")))
        val h1 = h.copy(handledUntil = ms("2026-12-24T13:00:01"))
        assertEquals("2026-12-24 17:00", fmt(h1.nextRun(ms("2026-12-24T13:00:01"))))

        // no interval: daily
        val none = make(TriggerType.Custom, 9, 0, "2026-12-24T10:00:00")
        assertEquals(TriggerType.Daily, none.effectiveTrigger())
        assertEquals("2026-12-25 09:00", fmt(none.nextRun(ms("2026-12-24T10:00:00"))))
    }

    @Test
    fun disabledNeverRuns() {
        val s = make(TriggerType.Daily, 9, 0, "2026-12-24T08:00:00").copy(enabled = false)
        assertNull(s.nextRun(ms("2026-12-24T08:00:00")))
        assertFalse(s.isDue(ms("2026-12-24T09:00:00")))
    }
}
