package blbl.cat3399.feature.player.engine

import blbl.cat3399.feature.player.Playable

private const val MIB = 1024 * 1024

// Keep the existing profile on normal devices. The allocator target is not a hard cap
// on the player process; decoded frames, images, and the UI also need memory.
internal fun compactBufferTargetBytes(lowRam: Boolean, heapBytes: Long): Int? {
    if (!lowRam && (heapBytes <= 0L || heapBytes > 192L * MIB)) return null
    val heapMiB = if (heapBytes > 0L) heapBytes / MIB else 128L
    return (heapMiB / 4).coerceIn(8L, 48L).toInt() * MIB
}

// The ordinary path must keep the selected video and audio URLs, even when the
// manifest also contains lower-resolution representations for seamless playback.
internal fun PlaybackSource.Vod.seamlessDashOrNull(): Playable.Dash? =
    if (seamlessQualitySwitchEnabled) playable as? Playable.Dash else null
