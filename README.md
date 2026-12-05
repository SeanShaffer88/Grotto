# Grotto

An ambient pixel-art sanctuary for Android: a glowing mushroom grotto to watch while winding down. No points, timers or goals.

## What's in it

- **Scene**: procedural pixel art rendered on its own thread into a small buffer and scaled up with nearest-neighbour sampling. Glowing mushrooms, ragged foliage, hanging roots, a dark reflective pool with lily pads, a lantern boat with two spirits, a drifting axolotl, air jellyfish, minnows, spores and fireflies. Tap the water for a ripple, the air to stir the spores.
- **Settings sheet**: a dim lantern in the bottom-right corner opens it.
  - Creatures: toggle each one; Solo / Calm / Gathering presence.
  - Light: five palettes (Moonpool is the default), glow, spores, water stillness, night depth or follow the clock.
  - Sound: synthesised water lapping with cave drips, cavern resonance, soft rain and warm pads, each with its own volume; fade-out timer that can dim the screen too.
  - Display: keep screen on, hide the lantern, dimming, 30 / 60 / max fps, set as live wallpaper.
- **Background audio**: a media-playback foreground service keeps the soundscape going with the screen off. It respects audio focus (calls, other apps, unplugged headphones).
- **Live wallpaper**: the same scene, capped at 30 fps and paused when hidden.

## Build

Requires the Android SDK (compileSdk 36) and JDK 17+.

```
./gradlew assembleDebug
```

The APK lands in `app/build/outputs/apk/debug/`.

## Layout

| Path | Contents |
|---|---|
| `scene/` | `GrottoScene` (everything drawn), palettes, pixel/noise/dither helpers |
| `render/` | `SceneRenderer` (Choreographer-paced render thread) and the SurfaceView |
| `audio/` | `Soundscape` (real-time synth) and `AudioService` (background playback) |
| `settings/` | Persisted settings and the sleep timer |
| `ui/` | Compose UI: lantern button and settings sheet |
| `wallpaper/` | Live wallpaper service |
