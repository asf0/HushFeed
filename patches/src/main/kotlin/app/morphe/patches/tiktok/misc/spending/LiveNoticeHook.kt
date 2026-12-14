/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.util.addInstructionsWithLabels
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.iface.Method

/** Throws unless the LIVE message dispatch has a local for the answer. */
internal fun requireNoticeHook(method: Method) {
    val implementation = method.implementation
        ?: throw PatchException("The LIVE message dispatch has no body.")
    // this and the message.
    if (AccessFlags.STATIC.isSet(method.accessFlags) || implementation.registerCount - 2 < 1) {
        throw PatchException("The LIVE message dispatch changed its shape.")
    }
}

/**
 * Returns from the dispatch for one of TikTok's own chat notices, such as "LIVE Match has
 * started! ... send Gifts", before any listener gets it.
 */
internal fun MutableMethod.dropLiveNotices() {
    requireNoticeHook(this)
    addInstructionsWithLabels(
        0,
        """
            invoke-static/range { p1 .. p1 }, $SPENDING_BLOCK->isSystemNotice(Ljava/lang/Object;)Z
            move-result v0
            if-eqz v0, :spending_block_dispatch
            return-void
        """,
        ExternalLabel("spending_block_dispatch", getInstruction(0)),
    )
}
