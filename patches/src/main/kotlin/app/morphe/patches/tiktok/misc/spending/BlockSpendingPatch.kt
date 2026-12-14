/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.tiktok.interaction.ghostmode.CALL_SERVER_INTERCEPTOR
import app.morphe.patches.tiktok.interaction.ghostmode.NETWORK_EXECUTE_CALL
import app.morphe.patches.tiktok.interaction.ghostmode.planLiveEnterHold
import app.morphe.patches.tiktok.interaction.live.LiveMessageDispatchFingerprint
import app.morphe.patches.tiktok.misc.extension.sharedExtensionPatch
import app.morphe.patches.tiktok.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.tiktok.misc.settings.registerForBuildDetails
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.findMutableMethodOf
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

private const val PATCH_NAME = "Block gifts and coin purchases"

@Suppress("unused")
val blockSpendingPatch = bytecodePatch(
    name = "Block gifts and coin purchases",
    description = "Stops TikTok opening Google Play's payment sheet and stops gifts and other " +
        "coin spending. Hides LIVE's rose and gift buttons, gift goals, other people's gift pop-ups, the match's x2/x3 bonus bar and Enigma offer, and TikTok's gift chat notices, and blocks LIVE's links to tiktok.com/coin. " +
        "It has no switch, so only patching again without it turns it off.",
    default = false,
) {
    category("Privacy")
    dependsOn(sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.tiktok())

    execute {
        val lancet = mutableClassDefBy(CALL_SERVER_INTERCEPTOR).methods
            .singleOrNull { it.name == NETWORK_EXECUTE_CALL && it.implementation != null }
            ?: throw PatchException("$PATCH_NAME: TikTok's network call was not found.")
        // The same spot Ghost mode holds LIVE enters at: in front of the send, inside the try
        // that takes a failed request.
        val send = try {
            planLiveEnterHold(lancet)
        } catch (moved: PatchException) {
            throw PatchException("$PATCH_NAME: TikTok's network send moved. ${moved.message}")
        }
        // Every place is found before any is written.
        val buttonList = GiftButtonListFingerprint.method
        val linkOpeners = listOf(LiveLinkOpenFingerprint.method, LiveLinkOpenWithoutHostFingerprint.method)
        linkOpeners.forEach(::requireCoinLinkHook)
        val dispatch = LiveMessageDispatchFingerprint.method
        requireNoticeHook(dispatch)
        val webReaders = mutableListOf<Pair<ClassDef, Method>>()
        val webReads = mutableListOf<WebRechargeRead>()
        classDefForEach { classDef ->
            if (!isWebRechargeReader(classDef.type)) return@classDefForEach
            classDef.methods.forEach { method ->
                val reads = webRechargeReads(method)
                if (reads.isNotEmpty()) {
                    webReaders += classDef to method
                    webReads += reads
                }
            }
        }
        requireWebRechargeReads(webReads)
        val webMethods = webReaders.map { (classDef, method) ->
            mutableClassDefBy(classDef).findMutableMethodOf(method)
        }
        val promoWidgets = PROMO_WIDGETS.map { it to PromoWidgetFingerprints.of(it).method }
        val taskBar = MatchTaskBarFingerprint.method
        val bottomNotice = MatchBottomNoticeFingerprint.method
        val enigma = EnigmaBannerEnableFingerprint.method
        val playScreen = ProxyBillingActivityOnCreateFingerprint.method
        val playSheet = planPlaySheetHook(playScreen)
        playScreen.holdPlaySheet(playSheet)
        buttonList.dropGiftButtons()
        linkOpeners.forEach { it.holdCoinLinks() }
        dispatch.dropLiveNotices()
        promoWidgets.forEach { (widget, method) -> method.hideWidgetAtReturn(widget.label) }
        taskBar.hideWidgetAtReturn("match task bar")
        bottomNotice.hideViewAtReturn("match bottom notice", 1)
        enigma.dropEnigmaBanner()
        webMethods.forEach { it.dropWebRecharge(webRechargeReads(it)) }
        lancet.addInstructionsAtControlFlowLabel(
            send.index,
            "invoke-static {v${send.interceptor}, v${send.chain}}, " +
                "$SPENDING_BLOCK->check(Ljava/lang/Object;Ljava/lang/Object;)V",
        )
        registerForBuildDetails("enableBlockSpending")
    }
}
