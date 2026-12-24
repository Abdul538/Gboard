package dev.jason.gboardpatches.patches.gboard.features.honorhaptics

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import dev.jason.gboardpatches.patches.gboard.shared.findMutableMethodOrThrow
import dev.jason.gboardpatches.patches.gboard.shared.gboardPatchesExtensionCarrierPatch
import dev.jason.gboardpatches.patches.gboard.shared.invokeRegisters
import dev.jason.gboardpatches.patches.gboard.shared.isMethodReference
import dev.jason.gboardpatches.patches.gboard.shared.isOpcode
import dev.jason.gboardpatches.patches.gboard.shared.mutableClass
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeAbiCatalog
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallEmitter
import dev.jason.gboardpatches.patches.gboard.shared.runtimeabi.RuntimeCallId
import dev.jason.gboardpatches.patches.shared.Constants.COMPATIBILITY_GBOARD

/**
 * Honor Haptics hooks, adapted from LiquidGboard's patcher (GPL-3.0).
 *
 * PressEffectPlayerImpl is obfuscated, so it is found by the stable class-name string
 * Gboard keeps for it and then validated by shape: a View.performHapticFeedback call
 * (or our already-installed replacement), the (View, int) entry that plays the basic
 * tap effect, and the (int) entry that builds a VibrationEffect. Anything else fails
 * the patch loudly instead of guessing.
 */
internal val gboardHonorHapticsBytecodePatch = bytecodePatch(
    description = "將按鍵觸覺回饋改由 Honor Magic Haptics 引擎播放，並加入放開、滑動與長按刪除刻度。",
) {
    compatibleWith(COMPATIBILITY_GBOARD)
    dependsOn(gboardPatchesExtensionCarrierPatch)

    execute {
        installHonorHaptics()
    }
}

internal fun BytecodePatchContext.installHonorHaptics() {
    val pressPlayer = findPressEffectPlayer()
    pressPlayer.applyHonorHapticsPressHooks()

    findMutableMethodOrThrow(
        classType = INPUT_VIEW_CLASS,
        name = DISPATCH_TOUCH_EVENT_NAME,
        returnType = "Z",
        parameterTypes = listOf(MOTION_EVENT_TYPE),
    ).applyHonorHapticsTouchObserver()

    findMutableMethodOrThrow(
        classType = INPUT_SERVICE_CLASS,
        name = ON_UPDATE_SELECTION_NAME,
        returnType = "V",
        parameterTypes = listOf("I", "I", "I", "I", "I", "I"),
    ).applyHonorHapticsSelectionObserver()
}

private fun BytecodePatchContext.findPressEffectPlayer(): MutableClass {
    val fingerprintTypes = mutableListOf<String>()
    classDefForEach { classDef ->
        if (classDef.hasFingerprintString()) {
            fingerprintTypes.add(classDef.type)
        }
    }
    check(fingerprintTypes.isNotEmpty()) {
        "Honor Haptics: no class carries the $PRESS_EFFECT_PLAYER_FINGERPRINT fingerprint"
    }
    val candidates = fingerprintTypes.map { type -> mutableClass(type) }
        .filter { candidate -> candidate.isPressEffectPlayerShape() }
    check(candidates.size == 1) {
        "Honor Haptics: expected exactly one PressEffectPlayerImpl shape, found " +
            "${candidates.map { it.type }} among fingerprint classes $fingerprintTypes"
    }
    return candidates.single()
}

private fun ClassDef.hasFingerprintString(): Boolean = methods.any { method ->
    method.implementation?.instructions?.any { instruction ->
        ((instruction as? ReferenceInstruction)?.reference as? StringReference)?.string ==
            PRESS_EFFECT_PLAYER_FINGERPRINT
    } == true
}

private fun MutableClass.isPressEffectPlayerShape(): Boolean {
    val performReference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_PERFORM)
        .reference
    val hasPerformCall = methods.any { method ->
        method.instructions().any { instruction ->
            instruction.isMethodReference(VIEW_PERFORM_HAPTIC_FEEDBACK) ||
                instruction.isMethodReference(performReference)
        }
    }
    return hasPerformCall &&
        noteTargets().size == 1 &&
        vibrateTargets().size == 1
}

private fun MutableClass.noteTargets(): List<MutableMethod> {
    val noteReference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_NOTE)
        .reference
    return methods.filter { method ->
        method.isInstanceMethod() &&
            method.parameterTypes == listOf(VIEW_TYPE, "I") &&
            method.returnType == "V" &&
            method.instructions().any { instruction ->
                instruction.isMethodReference(noteReference) ||
                    instruction.referencesName(PERFORM_BASIC_TAP_EFFECT) ||
                    instruction.referencesString(BASIC_TAP_TRACE_SECTION)
            }
    }
}

private fun MutableClass.vibrateTargets(): List<MutableMethod> {
    val vibrateReference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_VIBRATE)
        .reference
    return methods.filter { method ->
        method.isInstanceMethod() &&
            method.parameterTypes == listOf("I") &&
            method.returnType == "V" &&
            method.instructions().any { instruction ->
                instruction.isMethodReference(vibrateReference) ||
                    instruction.referencesType(VIBRATION_EFFECT_TYPE)
            }
    }
}

private fun MutableClass.applyHonorHapticsPressHooks() {
    // Replace every stock performHapticFeedback call, preserving its registers and the
    // boolean result the following move-result reads.
    var replaced = 0
    var alreadyInstalled = 0
    val performReference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_PERFORM)
        .reference
    methods.forEach { method ->
        val instructions = method.implementation?.instructions ?: return@forEach
        instructions.indices.forEach { index ->
            val instruction = instructions[index]
            when {
                instruction.isMethodReference(performReference) -> alreadyInstalled++
                instruction.isMethodReference(VIEW_PERFORM_HAPTIC_FEEDBACK) -> {
                    val registers = instruction.invokeRegisters(VIEW_PERFORM_HAPTIC_FEEDBACK)
                    check(registers != null && registers.size == 2) {
                        "Honor Haptics: unexpected performHapticFeedback registers in " +
                            "$type->${method.name}: $registers"
                    }
                    method.replaceInstruction(
                        index,
                        RuntimeCallEmitter.invoke(
                            RuntimeCallId.HONOR_HAPTICS_RUNTIME_PERFORM,
                            registers.joinToString(", ") { register -> "v$register" },
                        ),
                    )
                    replaced++
                }
            }
        }
    }
    check(replaced + alreadyInstalled > 0) {
        "Honor Haptics: no performHapticFeedback call in $type"
    }

    noteTargets().single().applyHonorHapticsNoteHook()
    vibrateTargets().single().applyHonorHapticsVibrateHook()
}

private fun MutableMethod.applyHonorHapticsNoteHook() {
    val reference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_NOTE).reference
    val instructions = instructions()
    val existing = instructions.count { it.isMethodReference(reference) }
    if (existing > 0) {
        check(existing == 1 && instructions.first().isMethodReference(reference)) {
            "Malformed Honor Haptics note hook in $definingClass->$name"
        }
        return
    }
    addInstructions(
        0,
        RuntimeCallEmitter.invoke(RuntimeCallId.HONOR_HAPTICS_RUNTIME_NOTE, "p1"),
    )
}

private fun MutableMethod.applyHonorHapticsVibrateHook() {
    val reference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_VIBRATE)
        .reference
    val instructions = instructions()
    val existing = instructions.indices.filter { instructions[it].isMethodReference(reference) }
    if (existing.isNotEmpty()) {
        val index = existing.singleOrNull()
        check(
            index != null && index + 3 < instructions.size &&
                instructions[index + 1].isOpcode("MOVE_RESULT") &&
                instructions[index + 2].isOpcode("IF_EQZ") &&
                instructions[index + 3].isOpcode("RETURN_VOID"),
        ) {
            "Malformed Honor Haptics vibrate hook in $definingClass->$name"
        }
        return
    }
    // v0 must be a local, not a parameter register: this + strength already take two.
    val registerCount = implementation?.registerCount
        ?: error("No implementation in $definingClass->$name")
    check(registerCount >= 3) {
        "Honor Haptics: custom vibration method $definingClass->$name has no local " +
            "register for the hook result (registerCount=$registerCount)"
    }
    addInstructions(0, "nop")
    val continuation = implementation!!.instructions[0]
    addInstructionsWithLabels(
        0,
        """
            ${RuntimeCallEmitter.invoke(RuntimeCallId.HONOR_HAPTICS_RUNTIME_VIBRATE, "p1")}

            move-result v0

            if-eqz v0, :honor_haptics_continue

            return-void
        """.trimIndent(),
        ExternalLabel("honor_haptics_continue", continuation),
    )
}

internal fun MutableMethod.applyHonorHapticsTouchObserver() {
    val reference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_TOUCH).reference
    val existing = instructions().count { it.isMethodReference(reference) }
    if (existing > 0) {
        check(existing == 1) {
            "Malformed Honor Haptics touch observer in $definingClass->$name"
        }
        return
    }
    addInstructions(
        0,
        RuntimeCallEmitter.invoke(RuntimeCallId.HONOR_HAPTICS_RUNTIME_TOUCH, "p0, p1"),
    )
}

internal fun MutableMethod.applyHonorHapticsSelectionObserver() {
    val reference = RuntimeAbiCatalog.abi(RuntimeCallId.HONOR_HAPTICS_RUNTIME_SELECTION)
        .reference
    val existing = instructions().count { it.isMethodReference(reference) }
    if (existing > 0) {
        check(existing == 1) {
            "Malformed Honor Haptics selection observer in $definingClass->$name"
        }
        return
    }
    addInstructions(
        0,
        RuntimeCallEmitter.invoke(
            RuntimeCallId.HONOR_HAPTICS_RUNTIME_SELECTION,
            "p1, p2, p3",
        ),
    )
}

private fun MutableMethod.isInstanceMethod(): Boolean =
    accessFlags and AccessFlags.STATIC.value == 0 &&
        accessFlags and AccessFlags.ABSTRACT.value == 0 &&
        implementation != null

private fun MutableMethod.instructions(): List<Instruction> =
    implementation?.instructions?.toList() ?: emptyList()

private fun Instruction.referencesName(name: String): Boolean =
    ((this as? ReferenceInstruction)?.reference as? MethodReference)?.name == name

// Newer Gboard inlines performBasicTapEffect; only its trace section name remains.
private fun Instruction.referencesString(value: String): Boolean =
    ((this as? ReferenceInstruction)?.reference as? StringReference)?.string == value

private fun Instruction.referencesType(type: String): Boolean {
    val reference = (this as? ReferenceInstruction)?.reference ?: return false
    return reference.toString().contains(type)
}

private const val PRESS_EFFECT_PLAYER_FINGERPRINT =
    "com/google/android/libraries/inputmethod/keypresseffect/module/PressEffectPlayerImpl"
private const val PERFORM_BASIC_TAP_EFFECT = "performBasicTapEffect"
private const val BASIC_TAP_TRACE_SECTION = "PressEffectPlayerImpl.performBasicTapEffect"
private const val VIEW_TYPE = "Landroid/view/View;"
private const val VIEW_PERFORM_HAPTIC_FEEDBACK = "$VIEW_TYPE->performHapticFeedback(I)Z"
private const val VIBRATION_EFFECT_TYPE = "Landroid/os/VibrationEffect;"
private const val INPUT_VIEW_CLASS =
    "Lcom/google/android/libraries/inputmethod/inputview/InputView;"
private const val INPUT_SERVICE_CLASS = "Lpki;"
private const val DISPATCH_TOUCH_EVENT_NAME = "dispatchTouchEvent"
private const val ON_UPDATE_SELECTION_NAME = "onUpdateSelection"
private const val MOTION_EVENT_TYPE = "Landroid/view/MotionEvent;"
