/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val SPENDING_BLOCK = "Lapp/morphe/extension/tiktok/spending/SpendingBlock;"

/**
 * The Google Play billing library's screen that every purchase sheet is launched from. It's in
 * TikTok's manifest, so it keeps its real name.
 */
internal object ProxyBillingActivityOnCreateFingerprint : Fingerprint(
    definingClass = "Lcom/android/billingclient/api/ProxyBillingActivity;",
    name = "onCreate",
    returnType = "V",
    parameters = listOf("Landroid/os/Bundle;"),
)

/** The one launch of Play's sheet: where it is and the first of its eight registers. */
internal class PlaySheetLaunch(val index: Int, val firstRegister: Int)

/** Throws unless the screen launches Play exactly once, with the arguments the extension takes. */
internal fun planPlaySheetHook(method: Method): PlaySheetLaunch {
    val code = method.implementation?.instructions?.toList()
        ?: throw PatchException("Google Play's billing screen has no body.")
    val launches = code.indices.filter {
        code[it].getReference<MethodReference>()?.name == "startIntentSenderForResult"
    }
    val index = launches.singleOrNull()
        ?: throw PatchException("Expected one launch of Google Play's sheet, found ${launches.size}.")
    val launch = code[index]
    val parameters = launch.getReference<MethodReference>()!!.parameterTypes.map(CharSequence::toString)
    val expected = listOf(
        "Landroid/content/IntentSender;", "I", "Landroid/content/Intent;", "I", "I", "I", "Landroid/os/Bundle;",
    )
    if (launch.opcode != Opcode.INVOKE_VIRTUAL_RANGE || parameters != expected) {
        throw PatchException("Google Play's sheet is no longer launched the way this reads.")
    }
    return PlaySheetLaunch(index, (launch as Instruction3rc).startRegister)
}

/** Replaces the launch with a call that takes the same registers, so nothing else moves. */
internal fun MutableMethod.holdPlaySheet(launch: PlaySheetLaunch) {
    replaceInstruction(
        launch.index,
        "invoke-static/range {v${launch.firstRegister} .. v${launch.firstRegister + 7}}, " +
            "$SPENDING_BLOCK->launchPlaySheet(Landroid/app/Activity;Landroid/content/IntentSender;I" +
            "Landroid/content/Intent;IIILandroid/os/Bundle;)V",
    )
}
