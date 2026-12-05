package com.grotto.sanctuary.render

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView

/** Full-screen SurfaceView hosting the grotto. Taps make ripples or stir up spores. */
@SuppressLint("ViewConstructor")
class GrottoSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    val renderer = SceneRenderer(wallpaper = false)
    var onTap: (() -> Unit)? = null

    init {
        holder.addCallback(this)
        contentDescription = "Animated glowing mushroom grotto"
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        renderer.setSurface(holder, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        renderer.clearSurface()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_UP -> {
                renderer.tap(event.x, event.y)
                onTap?.invoke()
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}
