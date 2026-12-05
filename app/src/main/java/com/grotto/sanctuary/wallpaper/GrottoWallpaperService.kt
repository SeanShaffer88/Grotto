package com.grotto.sanctuary.wallpaper

import android.app.WallpaperManager
import android.os.Bundle
import android.service.wallpaper.WallpaperService
import android.view.SurfaceHolder
import com.grotto.sanctuary.render.SceneRenderer
import com.grotto.sanctuary.settings.SettingsStore

/** Live wallpaper: same scene, capped at 30fps, paused whenever it isn't visible. */
class GrottoWallpaperService : WallpaperService() {
    override fun onCreateEngine(): Engine = GrottoEngine()

    private inner class GrottoEngine : Engine() {
        private val renderer = SceneRenderer(wallpaper = true)

        override fun onCreate(surfaceHolder: SurfaceHolder) {
            super.onCreate(surfaceHolder)
            SettingsStore.init(applicationContext)
            setOffsetNotificationsEnabled(false)
        }

        override fun onSurfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
            super.onSurfaceChanged(holder, format, width, height)
            renderer.setSurface(holder, width, height)
        }

        override fun onSurfaceDestroyed(holder: SurfaceHolder) {
            renderer.clearSurface()
            super.onSurfaceDestroyed(holder)
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (visible) renderer.resume() else renderer.pause()
        }

        override fun onCommand(action: String?, x: Int, y: Int, z: Int, extras: Bundle?, resultRequested: Boolean): Bundle? {
            if (action == WallpaperManager.COMMAND_TAP) renderer.tap(x.toFloat(), y.toFloat())
            return super.onCommand(action, x, y, z, extras, resultRequested)
        }

        override fun onDestroy() {
            renderer.release()
            super.onDestroy()
        }
    }
}
