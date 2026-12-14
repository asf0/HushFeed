/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.util.addInstructionsWithLabels
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method

private const val ACTION_HANDLER = "Lcom/bytedance/android/livesdk/actionhandler/ActionHandlerService;"

/**
 * Where a LIVE opens a tapped link, such as the "tiktok.com/coin" notice in its chat. Both of the
 * public ways to open a text or an address end here.
 */
internal object LiveLinkOpenFingerprint : Fingerprint(
    definingClass = ACTION_HANDLER,
    returnType = "Z",
    parameters = listOf("Landroid/content/Context;", "Landroid/net/Uri;", "Z"),
)

/** The one opener that goes to the handlers itself, past [LiveLinkOpenFingerprint]. */
internal object LiveLinkOpenWithoutHostFingerprint : Fingerprint(
    definingClass = ACTION_HANDLER,
    name = "handleWithoutHost",
    returnType = "Z",
    parameters = listOf("Landroid/content/Context;", "Landroid/net/Uri;", "Ljava/util/Map;"),
)

/** Throws unless the opener has a local for the answer. */
internal fun requireCoinLinkHook(method: Method) {
    val implementation = method.implementation
        ?: throw PatchException("A LIVE link opener has no body.")
    // this, the context, the address and the third argument.
    if (AccessFlags.STATIC.isSet(method.accessFlags) || implementation.registerCount - 4 < 1) {
        throw PatchException("A LIVE link opener changed its shape.")
    }
}

/** Answers "handled" without opening anything for an address of the coin website. */
internal fun MutableMethod.holdCoinLinks() {
    requireCoinLinkHook(this)
    addInstructionsWithLabels(
        0,
        """
            invoke-static/range { p2 .. p2 }, $SPENDING_BLOCK->holdLink(Landroid/net/Uri;)Z
            move-result v0
            if-eqz v0, :spending_block_open
            return v0
        """,
        ExternalLabel("spending_block_open", getInstruction(0)),
    )
}
