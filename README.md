# Kraken Liquid Glass — v0.1.1 source prototype

Standalone design patch for use alongside the official patch source in Morphe Manager.
Not affiliated with the Morphe project.

## Target (2026-12-18)
- Original YouTube **21.35.448** (com.google.android.youtube), current recommended stable target.
- Official patches **2.6.0** / patcher 2.9.0.
- Experimental latest target 21.49.128 is intentionally NOT declared by Kraken.
- Android 13+ for RuntimeShader and actual effect; older Android keeps stock navigation.

## Implementation
- Own unique extension namespace, no dependency on Morphe runtime classes.
- Hooks all native PivotBar constructor returns by exact class, with optional selection and touch dispatcher hooks. No changes to touch return values, actions, account or playback code.
- Records intersecting, lower-z native view siblings into a RenderNode and applies an original AGSL rounded refraction lens. Selected pill has a second lens. Native icons and labels remain on top.
- Full mode: 2 physical-pixel sample offsets, channel dispersion, rim illumination, spring slide and press lift/expansion.
- Android system power saver: 5 physical-pixel sample offsets, no refraction, dispersion, lift or expansion; fixed resting-size pill slides horizontally.
- Does not intentionally sample protected video surfaces; SurfaceView pixels and layers that are not behind the bar are not available.
- Older Android, unsupported nav rails and renderer errors fall back to stock.
- No runtime toggle in this prototype. Turn the patch off and repatch to restore stock. App-internal toggle, exact original Messages tint and drag-to-switch semantics remain future work.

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
9. Repatch with Kraken disabled for stock appearance.

## Known risks before first device test
- A/B UI variants can present different hierarchy, clipping or opaque container backgrounds. It is not yet verified that the native feed extends behind PivotBar in every state.
- The native drawable can be replaced at runtime by the app or an official patch. Existing Morphe Glass navigation must be off; its internal layout cooperation is not yet implemented.
- Capture order approximates native drawing order from child order and Z; custom child order, transformations and clipping may need adaptation.
- The renderer attempts region-constrained hardware drawing but does not guarantee video content, perfect frame synchronization or zero jank. RenderEffect wrappers are recreated when uniforms update, and need profiling.
- Drag moves the visual selector only while native scrolling/taps are left intact. Releasing a drag does not inject synthetic tab clicks.
- Full runtime setting, exact V19.5 shader port and tested compatibility are not completed.

## Upstream references
- https://github.com/MorpheApp/morphe-patches/tree/v2.6.0
- https://github.com/MorpheApp/morphe-patches-template
- https://github.com/MorpheApp/morphe-manager/blob/main/docs/patching-expert-mode.md

The Gradle build scaffold derives from the GPLv3 Morphe patches template. The included LICENSE and NOTICE apply; original Kraken rendering code is authored for this project.
