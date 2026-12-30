package blbl.cat3399.feature.live

import blbl.cat3399.core.model.LiveRoomCard
import blbl.cat3399.core.prefs.AppPrefs
import blbl.cat3399.feature.live.LiveFragment.LiveTabs
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveGridTest {
    private fun room(id: Long) = LiveRoomCard(
        roomId = id, uid = id, title = "Room $id", uname = "Host", coverUrl = "poster", faceUrl = null,
        online = id, isLive = true, parentAreaId = null, parentAreaName = null, areaId = null, areaName = null,
        keyframe = "frame",
    )

    @Test
    fun popularityFollowsRecommendForGuestsAndExistingCustomSelections() {
        val defaults = LiveTabs.visibleTabs(AppPrefs.upgradeLiveTabs(emptyList()), isLoggedIn = false)
        assertEquals(listOf("推荐", "人气榜"), defaults.take(2).map { it.title })
        assertEquals(false, defaults.any { it.key == "following" })

        val custom = listOf("recommend", "following", "area:2")
        val upgraded = AppPrefs.upgradeLiveTabs(custom)
        assertEquals(upgraded, AppPrefs.upgradeLiveTabs(upgraded))
        assertEquals(listOf("推荐", "人气榜", "关注", "网游"), LiveTabs.visibleTabs(upgraded, true).map { it.title })
        assertEquals(custom, LiveTabs.visibleTabs(custom, true).map { it.key })
        assertEquals(listOf("人气榜"), LiveTabs.visibleTabs(listOf(AppPrefs.LIVE_TAB_POPULARITY), false).map { it.title })
    }

    @Test
    fun rankingKeepsServiceOrderAndFirstOccurrenceAcrossPages() {
        val first = listOf(room(4), room(2), room(4)).newRooms(emptySet(), liveOnly = true)
        val seen = first.map { it.roomId }.toSet()
        val next = listOf(room(2), room(1), room(8).copy(isLive = false), room(7), room(1)).newRooms(seen, liveOnly = true)
        assertEquals(listOf(4L, 2L, 1L, 7L), (first + next).map { it.roomId })
        assertEquals(emptyList<LiveRoomCard>(), first.newRooms(seen, liveOnly = true))
        assertEquals(1, listOf(room(8).copy(isLive = false)).newRooms(seen, liveOnly = false).size)
    }

    @Test
    fun restorePrefersRoomIdentityOverAStalePosition() {
        val cards = listOf(room(4), room(9), room(1))
        assertEquals(1, cards.positionOfRoom(9, hint = 1))
        assertEquals(1, cards.positionOfRoom(9, hint = 2))
        assertEquals(2, cards.positionOfRoom(1, hint = 10))
        assertEquals(-1, cards.positionOfRoom(8, hint = 1))
    }

    @Test
    fun keyframeIsOnlyUsedForLiveRoomsAndRetainsPosterForFailedLoads() {
        val card = room(7)
        assertEquals(LivePreview("frame", "poster"), card.preview(true))
        assertEquals(LivePreview("poster"), card.preview(false))
        assertEquals(LivePreview("poster"), card.copy(isLive = false).preview(true))
        for (frame in listOf(null, " ", "poster")) {
            assertEquals(LivePreview("poster"), card.copy(keyframe = frame).preview(true))
        }
        assertEquals(LivePreview("frame"), card.copy(coverUrl = "").preview(true))
    }
}
