package blbl.cat3399.core.prefs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetiredCalendarTabTest {
    @Test fun oldCalendarIsIgnoredWithoutLosingPlatformTabs() {
        val config = CustomPageConfigStore.parse(
            """{"enabled":true,"tabs":[{"type":"home_bangumi"},{"type":"bgm_calendar"},{"type":"my_bangumi"},{"type":"search_bangumi","key":"动画"}]}""",
        )
        assertEquals(listOf("home_bangumi", "my_bangumi", "search_bangumi:动画"), config.tabs.map { it.stableKey() })
        assertEquals(config, CustomPageConfigStore.parse(CustomPageConfigStore.serialize(config)))
    }

    @Test fun retiredOnlyConfigHasNoOrphanTab() {
        val config = CustomPageConfigStore.parse("""{"enabled":true,"tabs":[{"type":" BGM_CALENDAR "}]}""")
        assertTrue(config.tabs.isEmpty())
    }
}
