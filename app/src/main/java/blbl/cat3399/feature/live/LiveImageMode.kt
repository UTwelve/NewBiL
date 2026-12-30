package blbl.cat3399.feature.live

import android.view.KeyEvent
import blbl.cat3399.core.net.BiliClient
import blbl.cat3399.databinding.IncludeLiveImageModeBinding

internal fun IncludeLiveImageModeBinding.renderImageMode() {
    val useKeyframe = BiliClient.prefs.liveUseKeyframe
    btnCover.isSelected = !useKeyframe
    btnKeyframe.isSelected = useKeyframe
    // The white focus pill follows the remote; the check always indicates the saved choice.
    btnCover.text = if (useKeyframe) "封面图" else "✓ 封面图"
    btnKeyframe.text = if (useKeyframe) "✓ 关键帧" else "关键帧"
}

internal fun IncludeLiveImageModeBinding.bindImageMode(
    onLeft: () -> Boolean,
    onDown: () -> Boolean,
    onChanged: (Boolean) -> Unit,
) {
    renderImageMode()
    for (button in listOf(btnCover, btnKeyframe)) {
        button.setOnClickListener {
            val useKeyframe = it === btnKeyframe
            if (useKeyframe == BiliClient.prefs.liveUseKeyframe) return@setOnClickListener
            BiliClient.prefs.liveUseKeyframe = useKeyframe
            renderImageMode()
            onChanged(useKeyframe)
        }
        button.setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (button === btnCover) onLeft() else btnCover.requestFocus()
                KeyEvent.KEYCODE_DPAD_RIGHT -> button === btnKeyframe || btnKeyframe.requestFocus()
                KeyEvent.KEYCODE_DPAD_DOWN -> onDown()
                else -> false
            }
        }
    }
}
