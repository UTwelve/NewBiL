package blbl.cat3399.feature.bgm

import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BgmCalendarTest {
    private val assets = listOf(File("src/main/assets/bgm"), File("app/src/main/assets/bgm")).first { it.isDirectory }
    private val backup by lazy { File(assets, "calendar.json").readText() }

    @Test fun coldStartHasAWholeWeekAndBundledWebpPostersWithoutNetwork() {
        val seed = BgmSource.parseWeek(backup, BgmSource.Origin.BUNDLED, 0)
        val first = requireNotNull(BgmSource.initial(null, seed))
        assertTrue(!first.isFresh())
        assertEquals((1..7).toSet(), first.entries.map { it.day }.toSet())
        val images = first.entries.mapNotNull { it.cover }
        assertTrue(images.isNotEmpty())
        for (url in images) {
            val data = File(assets, "covers/${url.substringAfterLast('/')}.webp").readBytes()
            assertEquals("RIFF", String(data, 0, 4, Charsets.US_ASCII))
            assertEquals("WEBP", String(data, 8, 4, Charsets.US_ASCII))
        }
    }

    @Test fun timeoutUsesValidatedBackupAndAValidDirectResultNeedsNoMirror() = runBlocking {
        val calls = mutableListOf<String>()
        val (fallback, _) = BgmSource.fetchWeek("", null) { url ->
            calls.add(url)
            if (calls.size == 1) throw IOException("timeout")
            backup
        }
        assertEquals(2, calls.size)
        assertEquals("https://api.github.com/repos/UTwelve/NewBiL/contents/calendar.json?ref=bgm-data", calls.last())
        assertEquals(BgmSource.Origin.BACKUP, fallback.origin)
        assertTrue(fallback.isFresh())
        calls.clear()
        val (direct, _) = BgmSource.fetchWeek("https://mirror.example/", null) { url ->
            calls.add(url)
            JSONObject(backup).getJSONArray("days").toString()
        }
        assertEquals(listOf("https://api.bgm.tv/calendar"), calls)
        assertEquals(fallback.entries, direct.entries)
        assertEquals(BgmSource.Origin.OFFICIAL, direct.origin)
    }

    @Test fun malformedDataUsesConfiguredMirrorAndCannotRollBackCache() = runBlocking {
        val calls = mutableListOf<String>()
        val (fallback, _) = BgmSource.fetchWeek("https://mirror.example/", null) { url ->
            calls.add(url)
            when (calls.size) {
                1 -> "<html>error</html>"
                2 -> """{"updated":1,"days":[]}"""
                3 -> throw IOException("raw timeout")
                else -> backup
            }
        }
        assertEquals(4, calls.size)
        assertEquals("https://raw.githubusercontent.com/UTwelve/NewBiL/bgm-data/calendar.json", calls[2])
        assertEquals("https://mirror.example/" + calls[2], calls[3])
        val newer = fallback.copy(updated = fallback.updated + 1)
        val failed = runCatching { BgmSource.fetchWeek("", newer) { backup } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(newer, BgmSource.initial(newer, fallback))
    }

    @Test fun cancellationNeverStartsBackup() = runBlocking {
        var calls = 0
        val result = runCatching { BgmSource.fetchWeek("", null) { calls++; throw CancellationException() } }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals(1, calls)
    }

    @Test fun rawWorksAfterBothApisTimeOutAndCompleteOutageKeepsLocalData() = runBlocking {
        val seed = BgmSource.parseWeek(backup, BgmSource.Origin.BUNDLED, 0)
        val (raw, _) = BgmSource.fetchWeek("", seed) { url ->
            if (!url.startsWith("https://raw.githubusercontent.com/")) throw IOException("offline")
            backup
        }
        assertEquals(seed.entries, raw.entries)
        val failed = runCatching { BgmSource.fetchWeek("", seed) { throw IOException("offline") } }
        assertTrue(failed.exceptionOrNull() is IOException)
        assertEquals(seed, BgmSource.initial(null, seed))
    }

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
