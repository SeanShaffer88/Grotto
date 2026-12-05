package com.grotto.sanctuary

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.grotto.sanctuary.audio.AudioService
import com.grotto.sanctuary.audio.Soundscape
import com.grotto.sanctuary.render.GrottoSurfaceView
import com.grotto.sanctuary.settings.SettingsStore
import com.grotto.sanctuary.ui.GrottoApp
import com.grotto.sanctuary.wallpaper.GrottoWallpaperService

class MainActivity : ComponentActivity() {
    private lateinit var sceneView: GrottoSurfaceView
    private val foreground = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SettingsStore.init(this)

        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        hideSystemBars()

        sceneView = GrottoSurfaceView(this)
        sceneView.renderer.onDrip = { pan -> Soundscape.drip(pan) }

        setContent {
            GrottoApp(
                sceneView = sceneView,
                foreground = foreground.value,
                onSetWallpaper = ::openWallpaperPicker,
                onNeedNotifications = ::askForNotificationsOnce,
            )
        }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onStart() {
        super.onStart()
        foreground.value = true
    }

    override fun onResume() {
        super.onResume()
        sceneView.renderer.resume()
    }

    override fun onPause() {
        sceneView.renderer.pause()
        super.onPause()
    }

    override fun onStop() {
        foreground.value = false
        // With background play on, AudioService owns the sound; otherwise it ends with the screen.
        if (!SettingsStore.state.value.backgroundAudio || !AudioService.isRunning) Soundscape.stop()
        super.onStop()
    }

    override fun onDestroy() {
        sceneView.renderer.release()
        super.onDestroy()
    }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* optional either way */ }
    private var askedForNotifications = false

    /** The background-audio notification is optional; ask once, never nag. */
    private fun askForNotificationsOnce() {
        if (askedForNotifications || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        askedForNotifications = true
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openWallpaperPicker() {
        val direct = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(this, GrottoWallpaperService::class.java),
        )
        val started = runCatching { startActivity(direct) }.isSuccess ||
            runCatching { startActivity(Intent(WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER)) }.isSuccess
        if (!started) Toast.makeText(this, "Live wallpapers aren't supported on this device", Toast.LENGTH_SHORT).show()
    }
}
