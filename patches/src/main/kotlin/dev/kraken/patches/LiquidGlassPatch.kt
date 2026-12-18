package dev.kraken.patches

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.methodCall
import app.morphe.patcher.patch.ApkFileType
import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val BRIDGE = "Ldev/kraken/glass/GlassBridge;"
private const val PIVOT = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;"

private object PivotSelection : Fingerprint(
    definingClass = PIVOT,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.FINAL),
    returnType = "V",
    parameters = listOf("I", "Z"),
    filters = listOf(methodCall(name = "setSelected"))
)

private object PivotTouch : Fingerprint(
    definingClass = PIVOT,
    name = "dispatchTouchEvent",
    returnType = "Z",
    parameters = listOf("Landroid/view/MotionEvent;")
)

@Suppress("unused")
val liquidGlassPatch = patch(
    name = "Kraken Liquid Glass navigation",
    description = "Messages V19.5 optics, spring lift and icon refraction. Runtime settings are off by default. Android 13+; disable the existing Glass navigation bar setting.",
    default = false
) {
    compatibleWith(
        Compatibility(
            name = "YouTube",
            packageName = "com.google.android.youtube",
            apkFileType = ApkFileType.APK_REQUIRED,
            appIconColor = 0xFF0033,
            targets = listOf(AppTarget(version = "21.35.448", minSdk = 29, isExperimental = true))
        )
    )
    extendWith("extensions/kraken-glass.mpe")
    execute {
        // Morphe's own navigation patch uses this exact class on YouTube 21.35.448.
        // Do not require a string literal in a constructor: the literal can live in a helper.
        val pivotClass = mutableClassDefBy(PIVOT)
        val constructors = pivotClass.methods.filter { it.name == "<init>" && it.implementation != null }
        var attached = 0
        constructors.forEach { ctor ->
            val returns = ctor.instructions.mapIndexedNotNull { i, instruction ->
                if (instruction.opcode == Opcode.RETURN_VOID) i else null
            }
            returns.asReversed().forEach { index ->
                ctor.addInstructionsAtControlFlowLabel(
                    index,
                    "invoke-static/range {p0 .. p0}, $BRIDGE->attach(Landroid/view/View;)V"
                )
                attached++
            }
        }
        if (attached == 0) throw PatchException("Kraken: PivotBar has no usable constructor return")

        // If an official patch rewrites these methods, retain backdrop rendering and fall back to
        // native selected-state discovery. These secondary hooks must not block installation.
        if (PivotSelection.matchOrNull() != null) PivotSelection.let { fp ->
            val index = fp.instructionMatches.first().index
            val insn = fp.method.getInstruction<com.android.tools.smali.dexlib2.iface.instruction.Instruction>(index)
            if (insn is FiveRegisterInstruction) fp.method.addInstruction(
                index + 1,
                "invoke-static {v${insn.registerC}, v${insn.registerD}}, $BRIDGE->selected(Landroid/view/View;Z)V"
            )
        }

        if (PivotTouch.matchOrNull() != null) PivotTouch.method.addInstructionsAtControlFlowLabel(
            0,
            """
                invoke-static/range {p0 .. p1}, $BRIDGE->touch(Landroid/view/View;Landroid/view/MotionEvent;)Z
                move-result v0
                if-eqz v0, :kraken_native_touch
                const/4 v0, 0x1
                return v0
                :kraken_native_touch
                nop
            """
        )

        // Native Shorts view creation confirmed in the clean and patched 21.35.448 APKs.
        val shortsViewCreated = mutableClassDefBy("Lmfc;").methods.firstOrNull {
            it.name == "jh" && it.parameterTypes.map { p -> p.toString() } ==
                listOf("Landroid/view/View;", "Landroid/os/Bundle;") && it.returnType == "V" && it.implementation != null
        }
        shortsViewCreated?.addInstructionsAtControlFlowLabel(
            0,
            "invoke-static/range {p1 .. p1}, $BRIDGE->shortsRoot(Landroid/view/View;)V"
        )

        // Native bottom UI height publisher verified in the supplied original APK.
        // Reserve room only for PIVOT_BAR, never for the mini-player's own height.
        val publisher = mutableClassDefBy("Latej;").methods.firstOrNull {
            it.name == "f" && it.parameterTypes.map { p -> p.toString() } == listOf("Latei;", "I") &&
                it.returnType == "V" && it.implementation != null
        }
        publisher?.addInstructionsAtControlFlowLabel(
            0,
            """
                invoke-static/range {p0 .. p2}, $BRIDGE->bottomHeight(Ljava/lang/Object;Ljava/lang/Enum;I)I
                move-result p2
            """
        )
    }
}
