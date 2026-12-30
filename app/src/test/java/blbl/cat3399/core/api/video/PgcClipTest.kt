package blbl.cat3399.core.api.video

import bilibili.pgc.gateway.player.v2.ClipInfo
import bilibili.pgc.gateway.player.v2.ClipType
import bilibili.pgc.gateway.player.v2.PlayViewBusinessInfo
import bilibili.pgc.gateway.player.v2.PlayViewReply
import blbl.cat3399.core.api.BiliApiSource
import blbl.cat3399.core.api.video.app.AppVideoMapper
import blbl.cat3399.core.api.video.web.WebVideoMapper
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PgcClipTest {
    private val request = VideoPlayRequest(kind = VideoPlayKind.PGC, epId = 1L, cid = 123L)

    @Test fun web_and_app_agree_and_duplicate_encodings_are_merged() {
        val web = WebVideoMapper(BiliApiSource.WEB).parsePlayStream(
            JSONObject("""{"result":{"timelength":120000,"clip_info_list":[{"clipType":"CLIP_TYPE_OP","start":0,"end":10},{"clip_type":2,"start":100,"end":120},{"clipType":"CLIP_TYPE_AD","start":30,"end":90}]}}"""),
            request,
        )
        val app = AppVideoMapper(BiliApiSource.APP)
        val reply = PlayViewReply.newBuilder().setBusiness(PlayViewBusinessInfo.newBuilder()
            .addClipInfo(ClipInfo.newBuilder().setClipType(ClipType.CLIP_TYPE_OP).setStart(0).setEnd(10))
            .addClipInfo(ClipInfo.newBuilder().setClipType(ClipType.CLIP_TYPE_ED).setStart(100).setEnd(120))).build()
        val stream = app.parsePgcPlayStream(reply, request)
        val expected = listOf(VideoPlayClipSegment("intro", 0, 10000), VideoPlayClipSegment("outro", 100000, 120000))
        assertEquals(expected, web.clipSegments)
        assertEquals(expected, stream.clipSegments)
        assertEquals(expected, app.mergeStreams(listOf(stream.copy(clipSegments = emptyList()), stream, stream)).clipSegments)
    }

    @Test fun clip_time_units_are_consistent_and_invalid_ranges_are_dropped() {
        assertEquals(VideoPlayClipSegment("intro", 5000, 90000), pgcClipSegment("1", 5000.0, 90000.0, 120000))
        assertEquals(10001000L, pgcClipSegment("2", 9999.0, 10001.0, 12000000)?.endMs)
        assertNull(pgcClipSegment("2", 5.0, 4.0, 10000))
        assertNull(pgcClipSegment("2", 0.0, 40.0, 10000))
        assertNull(pgcClipSegment("1", Double.NaN, 4.0, null))
    }
}
