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
import app.morphe.patcher.string
import app.morphe.patcher.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction

private const val BRIDGE = "Ldev/kraken/glass/GlassBridge;"
private const val PIVOT = "Lcom/google/android/libraries/youtube/rendering/ui/pivotbar/PivotBar;"

private object PivotConstructor : Fingerprint(
    definingClass = PIVOT,
    accessFlags = listOf(AccessFlags.PUBLIC, AccessFlags.CONSTRUCTOR),
    filters = listOf(string("com.google.android.apps.youtube.app.endpoint.flags"))
)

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
    name = "Kraken Liquid Glass navigation (prototype)",
    description = "Refractive floating navigation, spring indicator and battery-saver fallback. Android 13+; disable the existing Glass navigation bar setting.",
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
        val ctor = PivotConstructor.method
        val returns = ctor.instructions.mapIndexedNotNull { i, instruction ->
            if (instruction.opcode == Opcode.RETURN_VOID) i else null
        }
        check(returns.isNotEmpty()) { "PivotBar constructor has no return" }
        returns.asReversed().forEach { index ->
            ctor.addInstructionsAtControlFlowLabel(
                index,
                "invoke-static/range {p0 .. p0}, $BRIDGE->attach(Landroid/view/View;)V"
            )
        }

        PivotSelection.let { fp ->
            val index = fp.instructionMatches.first().index
            val insn = fp.method.getInstruction<FiveRegisterInstruction>(index)
            fp.method.addInstruction(
                index + 1,
                "invoke-static {v${insn.registerC}, v${insn.registerD}}, $BRIDGE->selected(Landroid/view/View;Z)V"
            )
        }

        PivotTouch.method.addInstruction(
            0,
            "invoke-static/range {p0 .. p1}, $BRIDGE->touch(Landroid/view/View;Landroid/view/MotionEvent;)V"
        )
    }
}
