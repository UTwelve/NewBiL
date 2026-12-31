package blbl.cat3399.feature.player.engine

/** A DASH representation may exist in the manifest but not in the active adaptive selection. */
internal data class VideoOption(
    val qn: Int,
    val codec: Int,
    val selected: Boolean,
    val supported: Boolean,
    val exceeds: Boolean,
)

internal data class VideoSelectionPlan(val index: Int, val rollbackIndex: Int? = null)

/** A previous frame or a different codec at the same quality cannot confirm a trial. */
internal class TrialTarget(val qn: Int, val codec: Int) {
    private var inputMatched = false

    fun onInput(track: Pair<Int, Int>?) {
        inputMatched = matches(track)
    }

    fun matches(track: Pair<Int, Int>?): Boolean = track?.first == qn && track.second == codec
    fun confirms(track: Pair<Int, Int>?): Boolean = inputMatched && matches(track)
}

internal fun planVideoSelection(
    options: List<VideoOption>,
    target: Int,
    preferredCodec: Int?,
    manualFrom: Pair<Int, Int>? = null,
): VideoSelectionPlan? {
    val matches = options.indices.filter { options[it].qn == target }
    fun best(indices: List<Int>): Int? = indices.minByOrNull {
        val option = options[it]
        (if (option.codec == preferredCodec) 0 else 2) + (if (option.selected) 0 else 1)
    }
    best(matches.filter { options[it].supported })?.let { return VideoSelectionPlan(it) }

    // Never force an unsupported format, DRM or missing decoder. Exceeding a reported
    // limit is distinct: allow one manual attempt only with a known working way back.
    if (manualFrom == null || manualFrom.first == target) return null
    val rollback = options.indexOfFirst {
        it.supported && it.selected && it.qn == manualFrom.first && it.codec == manualFrom.second
    }
    if (rollback < 0) return null
    val attempt = best(matches.filter { options[it].exceeds }) ?: return null
    return VideoSelectionPlan(attempt, rollback)
}
