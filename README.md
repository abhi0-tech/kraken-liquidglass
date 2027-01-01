# Kraken Liquid Glass

A standalone [Morphe](https://morphe.software) patch source that replaces YouTube's
bottom navigation bar with a floating liquid-glass capsule — real backdrop refraction,
an elastic selection lens you can drag across tabs, and matching glass menus and
bottom sheets. Not affiliated with the Morphe project.

Current release: **v0.4.71**

<p align="center">
  <a href="https://morphe.software/add-source?github=abhi0-tech/kraken-liquidglass&amp;name=Kraken%20Liquid%20Glass">
    <img src="design/button-add-to-morphe.svg" alt="Add Kraken Liquid Glass to Morphe" width="460">
  </a>
  <br>
  <a href="https://github.com/abhi0-tech/kraken-liquidglass">
    <img src="design/button-github.svg" alt="View Kraken Liquid Glass on GitHub" width="460">
  </a>
</p>

## Requirements

- YouTube **21.35.448** (`com.google.android.youtube`), original APK. This is the
  only declared target; other versions are not supported.
- **Android 13+** for the effect (it uses `RuntimeShader`/AGSL). On older Android the
  patch installs but navigation stays stock.
- Morphe Manager with the official patch source kept alongside Kraken.
- The official Morphe **Glass navigation bar** option must be **disabled** — Kraken
  replaces it, and the two fight over the same bar.
- Content needs to extend behind the bar for refraction to be meaningful; an opaque
  navigation bar layout will just look frosted.

## Install

Tap **Add Kraken to Morphe** at the top of this page, or add this repository
manually as a **Remote** patch source in Morphe Manager using this URL:

```
https://github.com/abhi0-tech/kraken-liquidglass
```

Then, in Expert mode, enable experimental app versions if prompted, select the
official patches and **Kraken Liquid Glass navigation** from their separate tabs,
and patch. The patch is off by default in the patch list, and the runtime master
switch is also off by default — after installing, turn it on in
**Morphe settings → Kraken Liquid Glass**.

Updates arrive through the same remote source when a new release is published;
applying one still requires re-patching and reinstalling the app.

## What you get

### Navigation bar
- Floating glass capsule composited over the live feed: backdrop refraction,
  chromatic dispersion at the curved edges, rim light, and an adaptive tint that
  reacts to what's behind the bar, in both light and dark themes (including the
  always-dark Shorts UI).
- Elastic selection lens that lifts and expands on press, slides between tabs, and
  refracts the icons underneath it. Tap a tab, or drag the lens across tabs
  (slide-to-select, with haptic ticks) — either way the real native tab listener
  fires, so navigation behavior, hidden/reordered tabs, and accessibility stay
  native.
- Only touches that start inside the glass capsule (or the lifted lens) are claimed;
  gestures starting outside it scroll the feed normally.
- Shorts footer/progress and the docked mini-player are kept clear of the floating
  bar using YouTube's own layout mechanisms.
- Android power saver degrades gracefully: frosted bar, no refraction, dispersion,
  lift, or expansion; the pill just slides.
- Any renderer failure restores the stock bar instead of breaking navigation.

### Glass menus and popups
- Recognized in-app surfaces — player settings, advanced quality list, playback
  speed picker, share sheet, Shorts description/engagement panels, and supported
  dialogs/popups — get a glass background sampled from what's actually behind them,
  including live video where the surface allows it.
- Native layout, content, hit targets, and dismissal are untouched; only the
  neutral background plate is replaced. Comments are deliberately excluded and keep
  their native rendering, as do the Android system chooser and other apps.
- Subscriptions overflow menus retain their native feed theme and fixed glass\n  viewport while their list scrolls, including upcoming/live video menus.\n- Menus have their own blur, opacity, and refraction controls, independent of the
  navbar.

### Settings
**Morphe settings → Kraken Liquid Glass**, with a five-tab live preview using the navbar’s real glass layers and native artwork when available. Everything is stored
in Kraken's own preferences; turning the master switch off restores stock appearance
without re-patching.

| Setting | Default | Range |
| --- | --- | --- |
| Enable Liquid Glass | off | — |
| Navigation size | 88% | 75–100% |
| Bar width | 92% | 80–100% |
| Icon size | 110% | 80–150% |
| Bottom clearance | 10 dp | 0–40 dp |
| Corner roundness | 100% | 30–100% |
| Slide to change tabs | on | — |
| Refraction strength | 100% | 0–100% |
| Chromatic aberration | on | — |
| Icon contrast glow | on | — |
| Adaptive navbar tint | 18% | 0–35% |
| Background blur | Off (0 px) | 0–20 px |
| Enable glass menus | on | — |
| Menu blur | 3 px | 0–32 px |
| Menu surface opacity | 30% | 20–85% |
| Menu refraction | 100% | 0–100% |

Sliders snap with a light haptic tick at their default and the value saved when the
page opened; tap either anchor to restore it. Each setting has its own reset
button. Shape, spacing and detailed optical controls are grouped under Advanced
appearance. The navbar preview pans across a high-contrast test card and uses
the current native account avatar when available. Tab hover uses actual native
selected and unselected artwork when exposed by the app or previously observed;
navigation still occurs only on release, after the lens crosses 65% of the\ndistance to the next tab's centre. Reset all restores defaults without
disabling Liquid Glass.

## How it works

One Kotlin patch (`LiquidGlassPatch.kt`) plus a Java extension in its own namespace
(`dev.kraken.glass`) with no dependency on Morphe runtime classes:

- The patch hooks `PivotBar` constructors, selection, and touch dispatch, the Shorts
  fragment root/viewport, the advanced-quality fragment, the native bottom-sheet
  window layout, and `Dialog.show` / `PopupWindow.show*` call sites, routing them
  all into `GlassBridge`. Secondary hooks are optional: if a fingerprint doesn't
  match, that feature degrades instead of blocking the patch.
- `GlassController` suppresses the native bar (near-zero alpha, still interactive
  and accessible) and composites a decor overlay in window coordinates: lower-z
  siblings recorded as the backdrop, the capsule and moving lens as separate
  RenderNodes with AGSL shaders (`GlassShader`), and native tab icons re-recorded
  on top. Video surfaces (`SurfaceView`/`TextureView`) are never re-recorded.
- `PanelGlass` identifies menu surfaces by resource ID, heading text, and content
  patterns, captures a pre-modal snapshot of the host window (plus the video surface
  separately via `PixelCopy`), blurs it off the UI thread, and color-keys the
  sheet's neutral background to the refracted backdrop.
- `PlayerClearance` reserves room above the capsule for Shorts controls and the
  mini-player, and restores native layout when leaving.
- `KrakenSettings` injects the settings screen into Morphe's preference UI.

The optical model is adapted from [Glisse](https://github.com/0kzh/glisse) (MIT);
see `design/GLISSE-LICENSE.txt`.

## Build locally

Requires JDK 21, the Android SDK (compile platform 36), `ANDROID_HOME` set, and
network access to Gradle, Google, and Maven Central.

```sh
./gradlew :patches:buildAndroid   # Linux/macOS
.\gradlew.bat :patches:buildAndroid  # Windows PowerShell
```

Output lands in `patches/build/libs/patches-<version>.mpp`, which can be imported
in Manager via **Patch sources → + → Local** (Expert mode, experimental versions
enabled for the local source).

## Releases

GitHub Actions builds every push to `main`. When `gradle.properties` contains a new
version, the workflow publishes `patches-<version>.mpp` as an immutable versioned
release and regenerates `patches-list.json` / `patches-bundle.json` so Morphe
Manager's remote source picks it up. To ship a release: bump `version` in
`gradle.properties` (and the version shown in `KrakenSettings`) and push to `main`.

## Testing checklist

Use a clean original 21.35.448 APK and keep a backup of your settings/APK.

1. Patch with official patches + Kraken; official Glass navigation off. Check for
   fingerprint/verifier errors before installing.
2. Enable Kraken in Morphe settings. Verify home, Shorts, subscriptions, create,
   and You tabs; tap and drag selection; edge tabs (Home/You) at full lift.
3. Confirm scrolling feed content actually refracts through the bar (a uniform
   fill is not proof), with no duplicate or ghosted labels.
4. Open player settings, quality list, speed picker, share sheet, Shorts
   description and comments (comments must stay native), in light and dark,
   portrait and landscape.
5. Check mini-player clearance, fullscreen, gesture vs 3-button nav, rotation,
   keyboard, and hidden/reordered tab options.
6. Flip battery saver mid-animation: no lift, expansion, or color split may remain.
7. Turn Kraken off in settings: stock bar returns without re-patching.
8. Logs: `adb logcat -s KrakenGlass`.

## Known limitations

- **Single target.** Several hooks reference obfuscated classes from 21.35.448
  specifically. A YouTube update will break them until they're re-verified against
  the new APK; secondary hooks fail soft, the PivotBar hook does not.
- **A/B UI variants** can present different hierarchies or opaque containers behind
  the bar; unrecognized layouts fall back to native rendering.
- **Menu detection** partly relies on English heading text and label patterns, so
  some locales/surfaces may keep native menus.
- **Video pixels** behind the navbar aren't sampled (protected surfaces); menus
  capture video separately where possible, but some surfaces can't be captured and
  fall back to a frozen or solid backdrop.
- Backdrop capture approximates native draw order from child order and Z;
  transformations and clipping in exotic layouts may not composite perfectly.
- This is experimental software iterated quickly on-device; expect visual edge
  cases, and report them with the surface, theme, and orientation involved.

## Changelog highlights

- **0.4.21–0.4.26** — Split moving-lens compositor, native handoff stabilization,
  complete native submenu compositing (quality/speed), tall Shorts menu and native
  speed-dialog recognition, icon-only tab centering, smooth Profile-tab handoff and
  edge dragging.
- **0.4.16–0.4.20** — Pixel-blurred live video behind menus, tab loading separated
  from lens movement, immediate click dispatch with reused filtered layers, lens
  refracting the composed navbar, last haptic tab committed on release.
- **0.4.11–0.4.15** — Follows YouTube theme, glass preserved behind popup windows,
  Shorts input released correctly, 60 Hz live-glass pacing, settings redesign with
  live previews and About section, Morphe restart flow.
- **0.4.7–0.4.10** — Live video capture for menus, Shorts navigation recovery after
  comments, watch page/video surfaces excluded from glass, comments excluded,
  Shorts descriptions themed.
- **0.4.4–0.4.6** — Centered end lenses, Gaussian menu blur, adaptive tint,
  subtler dispersion, robust panel compositing with rim light.
- **0.4.0–0.4.3** — Glisse-based AGSL optics, bounded elastic selection, experimental
  glass menus/popups with sampled backdrops, native menu-surface compositing,
  Shorts viewport reflow.
- **0.3.x** — Native drag selection via real tab listeners, decor touch shield,
  mini-player/Shorts clearance, runtime settings screen.
- **0.2.x** — Window-space compositing fixing clipped optics; lifted bar and
  runtime settings.
- **0.1.x** — Initial prototype and CI.

## License

GPLv3 (see `LICENSE` and `NOTICE`). The Gradle scaffold derives from the Morphe
patches template; original Kraken rendering code is authored for this project.
Glisse optical model © 2026 Kelvin Zhang, MIT.

## Upstream references

- https://github.com/MorpheApp/morphe-patches
- https://github.com/MorpheApp/morphe-patches-template
- https://github.com/MorpheApp/morphe-manager/blob/main/docs/patching-expert-mode.md
