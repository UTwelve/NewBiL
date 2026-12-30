package blbl.cat3399.feature.player.engine

import java.nio.ByteBuffer
import kotlin.math.abs

/** Absolute reads leave the audio processor's output intact. Never retain the audio. */
internal fun pcmPeak(buffer: ByteBuffer, floating: Boolean): Int {
    var peak = -1
    var offset = buffer.position()
    val size = if (floating) 4 else 2
    while (offset <= buffer.limit() - size) {
        val magnitude = if (floating) {
            (abs(buffer.getFloat(offset)).coerceAtMost(1f) * 32768).toInt()
        } else {
            abs(buffer.getShort(offset).toInt())
        }
        if (magnitude > peak) peak = magnitude
        offset += size
    }
    return peak
}
