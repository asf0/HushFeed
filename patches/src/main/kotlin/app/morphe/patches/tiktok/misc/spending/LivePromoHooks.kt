/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructionsAtControlFlowLabel
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.StringReference

private const val LIVE_PROMOS = "Lapp/morphe/extension/tiktok/live/LivePromos;"
private const val SDK = "Lcom/bytedance/android/livesdk"

/** A LIVE widget that is only a gift prompt, and the one method that finishes setting it up. */
internal class PromoWidget(val definingClass: String, val name: String, val label: String)

internal val PROMO_WIDGETS = listOf(
    PromoWidget("$SDK/chatroom/viewmodule/LiveGoalsWidget;", "onLoad", "gift goal"),
    PromoWidget("$SDK/livegoal/LiveGoalPinCardWidget;", "onCreate", "gift goal card"),
    PromoWidget("Lcom/bytedance/android/live/effect/livegoal/LiveGoalEffectWidget;", "onCreate", "gift goal effect"),
    PromoWidget("$SDK/gift/base/platform/business/tray/LiveGiftTrayWidgetV2;", "onLoad", "gift pop-ups"),
    PromoWidget("$SDK/gift/base/platform/business/tray/ExtendScreenGiftTrayWidget;", "onLoad", "gift pop-ups wide"),
)

internal object PromoWidgetFingerprints {
    fun of(widget: PromoWidget) = Fingerprint(
        definingClass = widget.definingClass,
        name = widget.name,
        returnType = "V",
    )
}

/** The match's bonus task bar: the ×2 and ×3 prompts and the timed gift targets. */
internal object MatchTaskBarFingerprint : Fingerprint(
    name = "<init>",
    returnType = "V",
    parameters = listOf("Landroid/content/Context;", "Landroid/util/AttributeSet;"),
    custom = { _, classDef ->
        classDef.superclass == "Landroid/widget/RelativeLayout;" &&
            classDef.methods.any { method ->
                method.implementation?.instructions?.any {
                    (it as? com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction)
                        ?.reference.let { reference ->
                            reference is StringReference && reference.string == "pk_msc_task_progress"
                        }
                } == true
            }
    },
)

/** The bottom notice card of a match of several LIVEs, which also carries the Enigma offer. */
internal object MatchBottomNoticeFingerprint : Fingerprint(
    definingClass = "Lcom/bytedance/android/live/liveinteract/multimatch/ui/MatchBottomNoticeCard;",
    name = "onViewCreated",
    returnType = "V",
    parameters = listOf("Landroid/view/View;"),
)

/** The switch of the match's Enigma banner, which offers to hide who you are as you gift. */
internal object EnigmaBannerEnableFingerprint : Fingerprint(
    definingClass = "Lcom/bytedance/android/livesdk/livesetting/linkmic/match/EnigmaBannerRemoteConfig;",
    name = "getEnable",
    returnType = "Z",
    parameters = listOf(),
)

private fun MutableMethod.returnIndexes(what: String): List<Int> {
    val code = implementation?.instructions?.toList()
        ?: throw PatchException("$what has no body.")
    return code.indices.filter {
        code[it].opcode == Opcode.RETURN_VOID || code[it].opcode == Opcode.RETURN
    }.also { if (it.isEmpty()) throw PatchException("$what no longer returns.") }
}

/**
 * Hands the first argument to the extension just before each return, once the method has done its
 * own setup. Nothing returns early, since a widget that never finishes loading breaks the room.
 */
internal fun MutableMethod.hideBeforeReturn(what: String, extension: String, thisOrView: Int) {
    if (AccessFlags.STATIC.isSet(accessFlags)) throw PatchException("$what is static.")
    returnIndexes(what).asReversed().forEach { index ->
        addInstructionsAtControlFlowLabel(
            index,
            "invoke-static/range { p$thisOrView .. p$thisOrView }, $LIVE_PROMOS->$extension",
        )
    }
}

internal fun MutableMethod.hideWidgetAtReturn(what: String) =
    hideBeforeReturn(what, "hideWidget(Ljava/lang/Object;)V", 0)

internal fun MutableMethod.hideViewAtReturn(what: String, parameter: Int) =
    hideBeforeReturn(what, "hideView(Landroid/view/View;)V", parameter)

/** Lets the Enigma banner's switch answer false while the hides are on. */
internal fun MutableMethod.dropEnigmaBanner() {
    val index = returnIndexes("The Enigma banner's switch").single()
    val register = (implementation!!.instructions.toList()[index] as OneRegisterInstruction).registerA
    addInstructionsAtControlFlowLabel(
        index,
        """
            invoke-static/range { v$register .. v$register }, $LIVE_PROMOS->enigmaBanner(Z)Z
            move-result v$register
        """,
    )
}

internal fun requirePromoHooks(method: Method, what: String) {
    if (method.implementation == null) throw PatchException("$what has no body.")
}
