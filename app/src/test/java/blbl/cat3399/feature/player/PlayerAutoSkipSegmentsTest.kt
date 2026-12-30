package blbl.cat3399.feature.player

import blbl.cat3399.core.api.SponsorBlockApi
import blbl.cat3399.core.api.SponsorBlockCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAutoSkipSegmentsTest {
    @Test
    fun communityResponse_reaches_skip_logic_only_for_matching_part() {
        // bsb.prts.cc: BV1xx411c7mD, CID 62131. Keep timings fixed and tests offline.
        val parsed = SponsorBlockApi.parseSkipSegments(
            """[
                {"cid":"62131","actionType":"skip","category":"sponsor","segment":[1,2],"UUID":"a"},
                {"cid":"62131","actionType":"skip","category":"sponsor","segment":[15,16],"UUID":"b"}
            ]""",
        )
        assertTrue(SponsorBlockApi.pickSegmentsForCid(parsed, 62132L).isEmpty())
        val matching = SponsorBlockApi.pickSegmentsForCid(parsed, 62131L)
        val merged = mergeAutoSkipSegments(emptyList(), matching)
        val eligible = filterAutoSkipSegments(merged, listOf(SponsorBlockCategories.SPONSOR))
        assertEquals(2, eligible.size)
        assertEquals(2_000L, findAutoSkipCandidate(eligible, emptySet(), 1_200L, 1_500L)?.endMs)
        assertNull(findAutoSkipCandidate(eligible, emptySet(), 3_000L, 3_500L))
        assertEquals(16_000L, findAutoSkipCandidate(eligible, emptySet(), 15_100L, 15_400L)?.endMs)
    }

    @Test
    fun keep_highlights_and_legacy_skips_but_ignore_non_seek_actions() {
        val parsed = SponsorBlockApi.parseSkipSegments(
            """[
                {"category":"intro","segment":[0,9]},
                {"category":"poi_highlight","actionType":"poi","segment":[14,14]},
                {"category":"sponsor","actionType":"mute","segment":[10,12]},
                {"category":"chapter","actionType":"chapter","segment":[10,30]},
                {"category":"exclusive_access","actionType":"full","segment":[0,90]}
            ]""",
        )
        val merged = mergeAutoSkipSegments(emptyList(), SponsorBlockApi.pickSegmentsForCid(parsed, 88))
        assertEquals(listOf("intro", "poi_highlight"), merged.map { it.category })
        assertTrue(merged.last().isPoi())
        assertNull(findAutoSkipCandidate(merged, emptySet(), 10_500L, 15_000L))
    }

    @Test
    fun filterAutoSkipSegments_should_keep_only_selected_auto_skip_categories() {
        val segments =
            listOf(
                segment(id = "sponsor", category = "sponsor"),
                segment(id = "intro", category = "intro"),
                segment(id = "legacy_filler", category = "padding"),
            )

        val filtered =
            filterAutoSkipSegments(
                segments,
                listOf(SponsorBlockCategories.INTRO, SponsorBlockCategories.FILLER),
            )

        assertEquals(listOf("intro", "legacy_filler"), filtered.map { it.id })
    }

    @Test
    fun filterAutoSkipSegments_should_keep_poi_markers_even_when_not_selectable() {
        val poi = segment(id = "poi", category = "poi_highlight", actionType = "poi")

        val filtered = filterAutoSkipSegments(listOf(poi), listOf(SponsorBlockCategories.SPONSOR))

        assertEquals(listOf(poi), filtered)
    }

    private fun segment(
        id: String,
        category: String,
        actionType: String = "skip",
    ) =
        SkipSegment(
            id = id,
            startMs = 1_000L,
            endMs = 2_000L,
            category = category,
            source = "test",
            actionType = actionType,
        )
}
