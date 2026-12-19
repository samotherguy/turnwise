package com.rollingrecorder

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The labels were java.time patterns on Android; these pin the same output from kotlinx-datetime. */
class FormatTest {
    @Test fun timeLabels() {
        assertEquals("21:58", timeLabel("2026-10-27T21:58:26"))
        assertEquals("27 Oct, 21:58", dateTimeLabel("2026-10-27T21:58:26"))
        assertEquals("7 Mar, 09:05", dateTimeLabel("2026-03-07T09:05:00.123456"))
        assertEquals("", timeLabel("not a date"))
        assertEquals("Earlier", dayLabel(""))
    }

    @Test fun olderDaysNameTheWeekday() {
        assertEquals("Thu, 1 Jan 2015", dayLabel("2015-01-01T10:00:00"))
    }

    @Test fun durations() {
        assertEquals("03:07", tsLabel(187.9))
        assertEquals("1:03:07", tsLabel(3787.0))
        assertEquals("1:05", fmtClock(65_000))
        assertEquals("1:01:05", fmtClock(3_665_000))
        assertEquals("5 min", durLabel(287.4))
        assertEquals("1 min", durLabel(10.0))
        assertEquals("", durLabel(null))
    }

    @Test fun parseIsLenientLikeOrgJson() {
        val n = Parse.summary(Json.parseToJsonElement("""{"id":"a","title":null,"duration":"61.5","speakers":["Asha",null],"status":{"state":"transcribe"}}""").jsonObject)
        assertEquals("", n.title)
        assertEquals(61.5, n.duration)
        assertEquals(listOf("Asha", ""), n.speakers)
        assertTrue(n.status.busy)
        assertEquals("", n.folder)
    }
}
