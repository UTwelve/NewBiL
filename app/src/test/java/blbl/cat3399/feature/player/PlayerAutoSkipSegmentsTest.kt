package blbl.cat3399.feature.player

import blbl.cat3399.core.api.SponsorBlockApi
import blbl.cat3399.core.api.SponsorBlockCategories
import blbl.cat3399.core.prefs.AutoSkipMode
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
        val eligible = filterAutoSkipSegments(merged, mapOf(SponsorBlockCategories.SPONSOR to AutoSkipMode.ONCE))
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
                mapOf(SponsorBlockCategories.INTRO to AutoSkipMode.ONCE, SponsorBlockCategories.FILLER to AutoSkipMode.ONCE),
            )

        assertEquals(listOf("intro", "legacy_filler"), filtered.map { it.id })
    }

    @Test
    fun filterAutoSkipSegments_should_keep_poi_markers_even_when_not_selectable() {
        val poi = segment(id = "poi", category = "poi_highlight", actionType = "poi")

        val filtered = filterAutoSkipSegments(listOf(poi), emptyMap())

        assertEquals(listOf(poi), filtered)
    }

    @Test
    fun storedModes_fall_back_to_legacy_selection_without_overriding_explicit_choices() {
        assertEquals(AutoSkipMode.ONCE, AutoSkipMode.fromStored(null, true))
        assertEquals(AutoSkipMode.DISABLED, AutoSkipMode.fromStored(null, false))
        assertEquals(AutoSkipMode.DISABLED, AutoSkipMode.fromStored("unknown", false))
        for (mode in AutoSkipMode.entries) {
            assertEquals(mode, AutoSkipMode.fromStored(mode.name, true))
            assertEquals(mode, AutoSkipMode.fromStored(mode.name, false))
        }
    }

    @Test
    fun official_intro_and_outro_do_not_depend_on_community_or_share_its_modes() {
        val intro = segment("pgc-intro", "intro").copy(source = "pgc_clip")
        val outro = segment("pgc-outro", "outro").copy(source = "pgc_clip")
        val community = segment("sb-intro", "intro")
        val all = listOf(intro, outro, community, segment("poi", "poi_highlight", "poi"))
        assertTrue(filterAutoSkipSegments(all, null).isEmpty())
        assertEquals(listOf(intro), filterAutoSkipSegments(all, null, skipPgcIntro = true))
        assertEquals(listOf(outro), filterAutoSkipSegments(all, null, skipPgcOutro = true))
        val modes = mapOf("intro" to AutoSkipMode.MANUAL, "outro" to AutoSkipMode.DISABLED)
        val visible = filterAutoSkipSegments(all, modes, skipPgcOutro = true)
        assertEquals(listOf(outro, community.copy(mode = AutoSkipMode.MANUAL), all.last()), visible)
    }

    @Test
    fun manual_only_prompts_inside_the_segment_while_markers_never_prompt() {
        val segments = listOf(segment("a", "sponsor"), segment("b", "interaction"), segment("c", "preview"))
        val modes = mapOf("sponsor" to AutoSkipMode.MARK_ONLY, "interaction" to AutoSkipMode.MANUAL, "preview" to AutoSkipMode.DISABLED)
        val visible = filterAutoSkipSegments(segments, modes)
        assertEquals(listOf("a", "b"), visible.map { it.id })
        assertEquals(2, buildAutoSkipSegmentMarks(visible, 4_000L).map { it.color }.distinct().size)
        assertNull(findAutoSkipCandidate(visible, emptySet(), 900L, 3_900L))
        assertEquals(AutoSkipMode.MANUAL, findAutoSkipCandidate(visible, emptySet(), 1_000L, 4_000L)?.mode)
        assertNull(findAutoSkipCandidate(visible, setOf("b"), 1_500L, 4_500L))
        assertNull(findAutoSkipCandidate(visible, emptySet(), 2_000L, 5_000L))
    }

    @Test
    fun cancel_or_undo_suppresses_retrigger_until_exit_and_once_stays_handled() {
        val segments = listOf(
            segment("once", "sponsor"),
            segment("repeat", "intro").copy(mode = AutoSkipMode.ALWAYS),
            segment("manual", "outro").copy(mode = AutoSkipMode.MANUAL),
        )
        val handled = segments.mapTo(mutableSetOf()) { it.id }
        rearmRepeatableSegments(segments, handled, 1_200L, 4_200L)
        assertNull(findAutoSkipCandidate(segments, handled, 1_200L, 4_200L))
        rearmRepeatableSegments(segments, handled, 2_000L, 5_000L)
        assertEquals(setOf("once"), handled)
        assertEquals("repeat", findAutoSkipCandidate(segments, handled, 500L, 3_500L)?.id)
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
