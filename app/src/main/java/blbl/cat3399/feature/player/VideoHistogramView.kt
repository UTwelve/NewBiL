package blbl.cat3399.feature.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 8-bit code values from the copied video layer, not scene luminance or panel nits. */
internal class FrameHistogram {
    val luma = IntArray(64)
    val red = IntArray(64)
    val green = IntArray(64)
    val blue = IntArray(64)
    var mean = 0
        private set
    var darkPercent = 0
        private set
    var brightPercent = 0
        private set

    fun update(pixels: IntArray) {
        luma.fill(0)
        red.fill(0)
        green.fill(0)
        blue.fill(0)
        var sum = 0L
        for (pixel in pixels) {
            val r = (pixel ushr 16) and 255
            val g = (pixel ushr 8) and 255
            val b = pixel and 255
            val y = (2126 * r + 7152 * g + 722 * b + 5000) / 10000
            red[r ushr 2]++
            green[g ushr 2]++
            blue[b ushr 2]++
            luma[y ushr 2]++
            sum += y
        }
        val count = pixels.size.coerceAtLeast(1)
        mean = (sum / count).toInt()
        darkPercent = luma.first() * 100 / count
        brightPercent = luma.last() * 100 / count
    }
}

class VideoHistogramView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val main = Handler(Looper.getMainLooper())
    private val graph = FrameHistogram()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val density = resources.displayMetrics.density
    private val pixels = IntArray(96 * 54)
    private var bitmap: Bitmap? = null
    private var generation = 0
    private var pending = false
    private var status: String? = "等待视频帧"
    private var peakDb: Float? = null

    // The preceding text gets first use of the space left by the side panel and seek hint.
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = resolveSize((224 * density).roundToInt(), widthMeasureSpec)
        val h = resolveSize((154 * density).roundToInt(), heightMeasureSpec)
        if (w < 180 * density || h < 132 * density) setMeasuredDimension(0, 0) else setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w == 0 || h == 0) reset()
    }

    internal val canSample: Boolean get() = isShown && width > 0 && height > 0

    fun setAudioPeak(peak: Float?) {
        peakDb = peak?.let { if (it > 0f) 20f * log10(it) else Float.NEGATIVE_INFINITY }
        invalidate()
    }

    fun reset() {
        generation++
        bitmap = null
        peakDb = null
        pixels.fill(0)
        status = "等待视频帧"
        invalidate()
    }

    override fun onDetachedFromWindow() {
        reset()
        super.onDetachedFromWindow()
    }

    // Only sample the app's video layer. Never copy the window, UI, or subtitles.
    fun sample(video: View?) {
        if (pending || !canSample) return
        if (video == null || !video.isShown || video.width <= 0 || video.height <= 0) {
            status = "等待视频画面"
            invalidate()
            return
        }
        val token = generation
        val target = bitmap ?: Bitmap.createBitmap(96, 54, Bitmap.Config.ARGB_8888).also { bitmap = it }
        fun finish(success: Boolean) {
            pending = false
            if (token != generation || !canSample) return
            status = if (success) {
                target.getPixels(pixels, 0, target.width, 0, 0, target.width, target.height)
                if (pixels.all { it ushr 24 == 0 }) "当前视频层无法采样" else {
                    graph.update(pixels)
                    null
                }
            } else "当前视频层无法采样"
            invalidate()
        }
        pending = true
        try {
            when {
                video is SurfaceView && Build.VERSION.SDK_INT >= 24 && video.holder.surface.isValid ->
                    PixelCopy.request(video, target, { finish(it == PixelCopy.SUCCESS) }, main)
                video is TextureView && video.isAvailable -> {
                    target.eraseColor(0)
                    video.getBitmap(target)
                    finish(true)
                }
                else -> finish(false)
            }
        } catch (_: RuntimeException) {
            finish(false)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 9f * density
        val w = width - 2 * pad
        val h = height - 2 * pad - 20f * density
        if (w <= 0 || h <= 0) return
        canvas.translate(pad, pad)
        paint.textSize = minOf(12f * density, w / 17f, h / 10f)
        val line = paint.textSize * 1.25f
        paint.style = Paint.Style.FILL
        paint.color = 0xfff1f4fb.toInt()
        val db = peakDb
        val meter = when {
            db == null -> "PCM 峰值：未采样"
            !db.isFinite() -> "PCM 峰值：0"
            else -> "PCM ${db.roundToInt()} dBFS"
        }
        canvas.drawText(meter, 0f, h + 16 * density, paint)
        if (db != null) {
            val left = w * 0.52f
            paint.color = 0x40ffffff
            canvas.drawRect(left, h + 9 * density, w, h + 15 * density, paint)
            paint.color = if (db >= -1f) 0xffffac64.toInt() else 0xff64ebba.toInt()
            val fill = ((db + 60f) / 60f).coerceIn(0f, 1f)
            canvas.drawRect(left, h + 9 * density, left + fill * (w - left), h + 15 * density, paint)
        }
        paint.color = 0xfff1f4fb.toInt()
        canvas.drawText("画面采样 · 亮度 / RGB", 0f, paint.textSize, paint)
        status?.let {
            paint.color = 0xffaab3c0.toInt()
            canvas.drawText(it, 0f, h * 0.55f, paint)
            return
        }
        val mid = h / 2f
        val row = (h - 3 * line) / 2f
        val top = line + 2f * density
        val bottom = mid + line / 2
        paint.strokeWidth = density.coerceAtLeast(1f)
        paint.color = 0x38ffffff
        for (i in 0..4) {
            val x = i * w / 4f
            canvas.drawLine(x, top, x, top + row, paint)
            canvas.drawLine(x, bottom, x, bottom + row, paint)
        }
        // Square-root scaling keeps sparse highlights readable in dark scenes.
        val maxY = sqrt(graph.luma.max().coerceAtLeast(1).toFloat())
        val step = w / graph.luma.size
        paint.color = 0xffdde5f2.toInt()
        for (i in graph.luma.indices) {
            val bar = row * sqrt(graph.luma[i].toFloat()) / maxY
            canvas.drawRect(i * step, top + row - bar, (i + 1) * step, top + row, paint)
        }
        val rgbMax = sqrt(maxOf(graph.red.max(), graph.green.max(), graph.blue.max(), 1).toFloat())
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.4f * density
        fun channel(bins: IntArray, color: Int) {
            path.reset()
            for (i in bins.indices) {
                val x = w * i / bins.lastIndex
                val y = bottom + row * (1f - sqrt(bins[i].toFloat()) / rgbMax)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.color = color
            canvas.drawPath(path, paint)
        }
        channel(graph.red, 0xeaff6565.toInt())
        channel(graph.green, 0xea65ed97.toInt())
        channel(graph.blue, 0xea69abff.toInt())
        paint.style = Paint.Style.FILL
        paint.color = 0xffe3e9f1.toInt()
        paint.textSize = minOf(paint.textSize, w / 20f)
        canvas.drawText("Y均 ${graph.mean}/255   暗 ${graph.darkPercent}%   亮 ${graph.brightPercent}%", 0f, h - density, paint)
    }
}
