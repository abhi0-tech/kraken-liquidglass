# Kraken Liquid Glass — v0.4.3 source

Standalone design patch for use alongside the official patch source in Morphe Manager.
Not affiliated with the Morphe project.

## Target (2026-12-18)
- Original YouTube **21.35.448** (com.google.android.youtube), current recommended stable target.
- Official patches **2.6.0** / patcher 2.9.0.
- Experimental latest target 21.49.128 is intentionally NOT declared by Kraken.
- Android 13+ for RuntimeShader and actual effect; older Android keeps stock navigation.

## Implementation
- Own unique extension namespace, no dependency on Morphe runtime classes.
- Hooks all native PivotBar constructor returns by exact class, with selection and touch-dispatch hooks. The optional drag gesture consumes its own motion sequence; taps and drags invoke native tab click listeners. Native bottom-UI publisher reserves extra room for the floating bar. A transparent decor input view claims only gestures beginning within the actual rounded glass capsule or animated pill; outside touches continue normally. The vertical padding is 6 dp per side before scaling and the selection uses a wider aspect ratio than its tab slot without moving native hit targets.
- APK inspection confirmed PivotBar extends HorizontalScrollView and hosts a LinearLayout of native buttons. v0.2.1 records intersecting lower-z native siblings in absolute window coordinates, with a padded RenderNode and zero-offset shader coordinates. A decor overlay composites the Messages V19.5 lens and independently recorded native tab foreground to avoid scroll-view clipping.
- Full mode: optional configurable blur, optional channel dispersion, rim illumination, spring slide and press lift/expansion.
- Android system power saver: 5 physical-pixel blur, no refraction, dispersion, lift or expansion; fixed resting-size pill slides horizontally.
- Does not intentionally sample protected video surfaces; SurfaceView pixels and layers that are not behind the bar are not available.
- Older Android, unsupported nav rails and renderer errors fall back to stock.
- Morphe settings → Kraken Liquid Glass opens a dedicated preference screen with master switch (off by default), slide-to-select, icon contrast glow, chromatic aberration, size, width, bottom clearance, corner rounding, refraction strength and optional blur (off by default).

- v0.3.2 directly registers the Shorts fragment root and adds bottom clearance, shifts the docked mini-player above the capsule and lifted selector, replays native touch for slide selection, and insets the settings dialog below system bars. Contrast glow is composited before the icon refraction pass.

- v0.3.3 replaces synthetic tap replay with direct native tab listeners, uses the same window-space matrix for each icon and hit target, centers the selected capsule over its glyph, and uses reference 17/27 slide and 20 lift rates with independently damped leading/trailing edges and elastic stretch. A touch starting outside the glass is not claimed.

- v0.3.4 replaces the mini-player translation with Morphe’s coordinated miniplayer bounds setter, and adjusts Shorts through its native margin callbacks instead of padding the root. The navbar is slimmer, the pill still covers the tab, and light mode uses a restrained contrast halo with a brighter lens. The settings entry uses a theme-tinted 24 dp stencil from design/kraken-settings.svg.

## Install and receive updates through Morphe Manager

Add the repository as a **Remote** patch source:

- [Add Kraken Liquid Glass to Morphe](https://morphe.software/add-source?github=abhi0-tech/kraken-liquidglass&name=Kraken%20Liquid%20Glass)
- Repository URL: `https://github.com/abhi0-tech/kraken-liquidglass`

The repository must be public for unauthenticated Manager downloads. In Expert mode enable experimental app versions if prompted. Keep the official Morphe source and select Kraken alongside it; disable the competing official Glass navigation patch.

GitHub Actions verifies each build on main and publishes the `.mpp` as a versioned release when `gradle.properties` contains a new version. Existing published releases are immutable. Manager can fetch newer releases from the same source; applying changes still requires patching and installing the updated app.

## Build locally
Install JDK 21 (as used by the template), Android SDK using the currently required compile platform from the Morphe Gradle plugin, and set ANDROID_HOME. Internet access to Gradle, Gradle Plugin Portal, Google and Maven Central is required.

Windows PowerShell:
    .\gradlew.bat buildAndroid

Linux/macOS:
    ./gradlew buildAndroid

The upstream template documents output at patches/build/libs/patches-*.mpp.
GitHub Actions compiles the MPP and uploads a test artifact. v0.1.0 compiled but failed on the constructor fingerprint; v0.1.1 removes that fingerprint. Device testing remains required.

## Test steps after successful build
1. Use a clean, original 21.35.448 APK. Keep a backup of existing settings and APK.
2. Import the MPP in Manager > Patch sources > + > Local, and enable Expert mode.
3. Enable experimental versions on this local source so the untested Kraken patch is offered. Select official patches and Kraken from their separate tabs.
4. Disable Morphe's existing Glass navigation bar option and avoid an opaque navigation bar; a translucent layout with content extending behind the bar is required for meaningful refraction.
5. Patch once. Check fingerprint and verifier errors before attempting installation.
6. Install on a spare/test profile if possible. Test home, Shorts, subscriptions, create, You, hiding bar, mini-player, full-screen, gesture nav, 3-button nav, light/dark, rotation, power saver, scrolling, touch cancel, and existing hide/reorder options.
7. Confirm actual scrolling feed details refract through the glass; a uniform fill is not proof of backdrop sampling. Confirm no duplicate or ghosted labels. Capture logs via adb logcat -s KrakenGlass.
8. Flip Android battery saver while animating: no lift/expansion or chromatic shift may remain. Check frame pacing and restore stock on errors.
9. Turn off Kraken in Morphe settings to restore stock appearance without repatching.

## Known risks before first device test
- A/B UI variants can present different hierarchy, clipping or opaque container backgrounds. It is not yet verified that the native feed extends behind PivotBar in every state.
- The native drawable can be replaced at runtime by the app or an official patch. Existing Morphe Glass navigation must be off; its internal layout cooperation is not yet implemented.
- Capture order approximates native drawing order from child order and Z; custom child order, transformations and clipping may need adaptation.
- The renderer attempts region-constrained hardware drawing but does not guarantee video content, perfect frame synchronization or zero jank. RenderEffect wrappers are recreated when uniforms update, and need profiling.
- Slide-to-select cancels the original touch after horizontal slop, tracks the nearest real native tab, and invokes the real native tab listener on release. Verify no duplicate or accidental navigation, including create and hidden/reordered tabs.
- Runtime settings and the Messages V19.5 shader port are implemented but require on-device verification. The native five-tab geometry is scaled rather than identical to the Messages tab layout. The rendering overlay leaves the original bar nearly transparent but interactive; verify accessibility, overlay ordering, rotation, mini-player, and keyboard behavior on-device.

## Upstream references
- https://github.com/MorpheApp/morphe-patches/tree/v2.6.0
- https://github.com/MorpheApp/morphe-patches-template
- https://github.com/MorpheApp/morphe-manager/blob/main/docs/patching-expert-mode.md

The Gradle build scaffold derives from the GPLv3 Morphe patches template. The included LICENSE and NOTICE apply; original Kraken rendering code is authored for this project.


### 0.4.0 preview
- Native AGSL optical model adapted from [Glisse](https://github.com/0kzh/glisse) (MIT); see `design/GLISSE-LICENSE.txt`.
- Bounded elastic selection, explicit tap/release pulse, stock Shorts layout reservation, dark Shorts glass, and native miniplayer outline.
- Experimental **Glass menus and popups** option: Android Dialog/PopupWindow and recognized YouTube in-app bottom sheets use a sampled glass backdrop. Android system chooser and separate apps are outside this patch; protected/SurfaceView video pixels may not be available to the renderer.
- Video/menu compatibility and visual performance require device testing.

### 0.4.1 regression fix
- Restore 0.3.4 optical model and lifted expanding selector; independent center/width spring targets avoid crossing/oscillating edge clamps.
- Avoid globally inflating the bottom UI publisher; target actual Shorts progress/footer/byline controls only when overlapping the available viewport.
- Menu backdrop recording runs before drawing, not during Drawable.draw. Independent default menu blur of 12 dp; preserve native window background/geometry; suspend navbar composition beneath a visible in-app sheet.
- Settings organized into Navigation bar, Navbar glass and Menus and popups pages.
- Device validation remains necessary; separate video surfaces and unrecognized menu layouts can retain native rendering.

### 0.4.2 recording follow-up
- Menu glass uses an asynchronously acquired pre-modal window snapshot, never recursively draws the player or host view tree. Frozen during menu display, native fallback when capture is unavailable. Menus retain the independent blur and refraction controls.
- Verified original Shorts binary XML identifies the full native controls overlay (not the video). Apply layout clearance to that overlay and independently correct the progress presenter only if it still overlaps.
- Contrast-adaptive navbar tint and stronger subtle icon halo; wider elastic selector with reduced vertical overshoot. Device validation remains necessary.

### 0.4.3 surface correction
- Native menu compositor runs on the actual sheet's RenderNode and remaps near-neutral background pixels to the frozen, blurred and refracted backdrop. It no longer draws an extra outer rounded panel. Foreground colors and native hit targets are retained; rare near-background-color artwork may be affected.
- Shorts uses the native fragment viewport inset and restores it when leaving Shorts; release clipping only on known footer groups, not the video surface.
- Unknown layouts and missing captures retain native rendering. Device validation is required.
