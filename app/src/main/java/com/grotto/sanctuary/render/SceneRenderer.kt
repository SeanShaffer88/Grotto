package com.grotto.sanctuary.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.view.Choreographer
import android.view.SurfaceHolder
import com.grotto.sanctuary.scene.GrottoScene
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.settings.SleepTimer
import java.util.Calendar
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Drives a [GrottoScene] on its own thread, paced by Choreographer, and blits the low-res
 * pixel buffer to a surface with nearest-neighbour integer scaling so pixels stay crisp.
 * Used by both the activity's SurfaceView and the live wallpaper engine.
 */
class SceneRenderer(private val wallpaper: Boolean) : Choreographer.FrameCallback {
    private val thread = HandlerThread("grotto-render", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)
    private var choreographer: Choreographer? = null

    private var holder: SurfaceHolder? = null
    private var surfW = 0
    private var surfH = 0
    private var scene: GrottoScene? = null
    private var bitmap: Bitmap? = null
    private var scale = 1
    private var resumed = false
    private var scheduled = false
    private var sleeping = false
    private var lastFrameNs = 0L
    private var carriedTime = 0f
    private var lastBrightness = -1f
    private var clockNight = 0.6f
    private var clockCheckedAt = 0L

    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false; isDither = false }
    private val src = Rect()
    private val dst = Rect()

    @Volatile
    var onDrip: ((Float) -> Unit)? = null

    init {
        handler.post { choreographer = Choreographer.getInstance() }
    }

    fun setSurface(h: SurfaceHolder, width: Int, height: Int) = runSync {
        holder = h; surfW = width; surfH = height
        ensureScene()
        lastFrameNs = 0L
        schedule()
    }

    fun clearSurface() = runSync { holder = null }

    fun resume() {
        handler.post { resumed = true; lastFrameNs = 0L; schedule() }
    }

    fun pause() {
        handler.post { resumed = false }
    }

    fun tap(x: Float, y: Float) {
        handler.post {
            scene?.tap(x / scale, y / scale)
            schedule()
        }
    }

    fun release() {
        handler.post {
            holder = null; resumed = false
            scene = null
            bitmap?.recycle(); bitmap = null
        }
        thread.quitSafely()
    }

    private fun runSync(block: () -> Unit) {
        if (Looper.myLooper() == thread.looper) { block(); return }
        val latch = CountDownLatch(1)
        val posted = handler.post { try { block() } finally { latch.countDown() } }
        if (posted) latch.await(2, TimeUnit.SECONDS)
    }

    private fun schedule() {
        val c = choreographer ?: return
        if (!scheduled && resumed && holder != null) {
            scheduled = true
            c.postFrameCallback(this)
        }
    }

    private fun ensureScene() {
        if (surfW <= 0 || surfH <= 0) return
        val s = max(2, (min(surfW, surfH) / 210f).roundToInt())
        val bw = ceil(surfW / s.toFloat()).toInt()
        val bh = ceil(surfH / s.toFloat()).toInt()
        val cur = scene
        if (cur == null || cur.w != bw || cur.h != bh) {
            carriedTime = cur?.time ?: carriedTime
            scene = GrottoScene(bw, bh).also { sc ->
                sc.time = carriedTime
                sc.onDrip = { pan -> onDrip?.invoke(pan) }
            }
            bitmap?.recycle()
            bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        }
        scale = s
        src.set(0, 0, bw, bh)
        val ox = (surfW - bw * s) / 2
        val oy = (surfH - bh * s) / 2
        dst.set(ox, oy, ox + bw * s, oy + bh * s)
    }

    override fun doFrame(frameTimeNanos: Long) {
        scheduled = false
        val h = holder ?: return
        if (!resumed) return

        val s = SettingsStore.state.value
        val fade = SleepTimer.fade()
        val brightness = if (wallpaper) 1f else (1f - s.dim * 0.75f) * (if (s.sleepDims) fade else 1f)
        if (brightness <= 0.003f) {
            // Asleep: paint black once, then check back occasionally instead of every vsync.
            if (!sleeping) { drawBlack(h); sleeping = true }
            handler.postDelayed({ schedule() }, 500)
            return
        }
        if (sleeping) { sleeping = false; lastFrameNs = 0L }
        schedule()

        var fps = s.frameCap.fps
        if (wallpaper) fps = if (fps == 0) 30 else min(fps, 30)
        if (lastFrameNs != 0L && fps > 0) {
            val interval = 1_000_000_000L / fps
            if (frameTimeNanos - lastFrameNs < interval - 3_000_000L) return
        }
        val dt = if (lastFrameNs == 0L) 1f / 60f else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0f, 0.1f)
        lastFrameNs = frameTimeNanos

        val sc = scene ?: return
        val bmp = bitmap ?: return
        sc.applySettings(s, clockNight())
        sc.update(dt)
        sc.render()
        bmp.setPixels(sc.buf.px, 0, sc.w, 0, 0, sc.w, sc.h)

        if (brightness != lastBrightness) {
            lastBrightness = brightness
            paint.colorFilter = if (brightness >= 0.999f) null else {
                val g = (brightness * 255).roundToInt().coerceIn(0, 255)
                LightingColorFilter(Color.rgb(g, g, g), 0)
            }
        }
        val canvas = lock(h) ?: return
        try {
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(bmp, src, dst, paint)
        } finally {
            runCatching { h.unlockCanvasAndPost(canvas) }
        }
    }

    private fun drawBlack(h: SurfaceHolder) {
        val c = lock(h) ?: return
        try { c.drawColor(Color.BLACK) } finally { runCatching { h.unlockCanvasAndPost(c) } }
    }

    private fun lock(h: SurfaceHolder): Canvas? =
        try { h.lockHardwareCanvas() } catch (e: Exception) { runCatching { h.lockCanvas() }.getOrNull() }

    /** Deepest around 1am, lightest (twilight) early afternoon. Re-read once a minute. */
    private fun clockNight(): Float {
        val now = System.currentTimeMillis()
        if (now - clockCheckedAt > 60_000L) {
            clockCheckedAt = now
            val c = Calendar.getInstance()
            val hr = c.get(Calendar.HOUR_OF_DAY) + c.get(Calendar.MINUTE) / 60f
            clockNight = (0.5f + 0.5f * cos(((hr - 1f) / 24f) * 2f * PI.toFloat())).coerceIn(0f, 1f)
        }
        return clockNight
    }
}
