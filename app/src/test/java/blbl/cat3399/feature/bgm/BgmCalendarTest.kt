package blbl.cat3399.feature.bgm

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BgmCalendarTest {
    @Test
    fun parsesWeekdayBucketsAndUsesChineseNameBeforeOriginal() {
        val entries = parseBgmCalendar(
            """[
              {"weekday":{"id":7},"items":[
                {"id":21,"name":"Original","name_cn":"  中文名  ","air_weekday":3,
                 "images":{"common":"//lain.bgm.tv/pic/cover/c/ab/cd/21.jpg"},"rating":{"score":8.2}}
              ]},
              {"weekday":{"id":1},"items":[
                {"id":"37","name":" 原名 ","name_cn":null,"images":null,"rating":{"score":0}},
                {"id":42,"name_cn":"  ","name":"Title"}
              ]}
            ]""",
        )
        assertEquals(BgmSubject(21, 7, "中文名", "https://lain.bgm.tv/pic/cover/c/ab/cd/21.jpg", 8.2), entries[0])
        assertEquals(BgmSubject(37, 1, "原名", null, null), entries[1])
        assertEquals("Title", entries[2].title)
        for (item in entries) assertEquals(item, BgmSubject.parse(JSONObject(item.snapshot())))
    }

    @Test
    fun skipsBadItemsAndDuplicateIdsAndRestrictsCoverHosts() {
        val entries = parseBgmCalendar(
            """[
              {"weekday":{"id":0},"items":[{"id":2,"name":"bad day"}]},
              {"weekday":{"id":2},"items":[null,{}, {"id":-1,"name":"bad id"}, {"id":3,"name":" "},
                {"id":1,"name":"One","images":{"large":"https://lain.bgm.tv.example.org/pic/cover/foo.jpg"}},
                {"id":4,"name":"Two","images":{"common":"http://lain.bgm.tv/r/400/pic/cover/c/4.jpg"}}
              ]},
              {"weekday":{"id":5},"items":[{"id":1,"name":"duplicate"}]}
            ]""",
        )
        assertEquals(listOf(1L, 4L), entries.map { it.id })
        assertEquals(2, entries[0].day)
        assertNull(entries[0].cover)
        assertEquals("https://lain.bgm.tv/r/400/pic/cover/c/4.jpg", entries[1].cover)
    }

    @Test
    fun distinguishesEmptyDayFromInvalidResponses() {
        assertTrue(parseBgmCalendar("""[{"weekday":{"id":6},"items":[]}]""").isEmpty())
        for (invalid in listOf("[]", "{}", "[null]", "[{\"weekday\":{\"id\":1}}]", "not json")) {
            assertTrue(invalid, runCatching { parseBgmCalendar(invalid) }.isFailure)
        }
    }
}
