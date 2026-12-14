/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.interaction.live.LiveMessageDispatchFingerprint
import app.morphe.patches.tiktok.misc.spending.GiftButtonListFingerprint
import app.morphe.patches.tiktok.misc.spending.dropLiveNotices
import app.morphe.patches.tiktok.misc.spending.PROMO_WIDGETS
import app.morphe.patches.tiktok.misc.spending.PromoWidgetFingerprints
import app.morphe.patches.tiktok.misc.spending.MatchTaskBarFingerprint
import app.morphe.patches.tiktok.misc.spending.MatchBottomNoticeFingerprint
import app.morphe.patches.tiktok.misc.spending.EnigmaBannerEnableFingerprint
import app.morphe.patches.tiktok.misc.spending.hideWidgetAtReturn
import app.morphe.patches.tiktok.misc.spending.hideViewAtReturn
import app.morphe.patches.tiktok.misc.spending.dropEnigmaBanner
import app.morphe.patches.tiktok.misc.spending.LiveLinkOpenFingerprint
import app.morphe.patches.tiktok.misc.spending.LiveLinkOpenWithoutHostFingerprint
import app.morphe.patches.tiktok.misc.spending.holdCoinLinks
import app.morphe.patches.tiktok.misc.spending.WebRechargeRead
import app.morphe.patches.tiktok.misc.spending.dropWebRecharge
import app.morphe.patches.tiktok.misc.spending.isWebRechargeReader
import app.morphe.patches.tiktok.misc.spending.requireWebRechargeReads
import app.morphe.patches.tiktok.misc.spending.dropGiftButtons
import app.morphe.patches.tiktok.misc.spending.webRechargeReads
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Test

/** Block gifts and coin purchases: the bottom bar's button list and the website recharge readers. */
class SpendingScreenAnchorsTest {
    @Test
    fun `the gift buttons are skipped and the website recharge reads as absent`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val lists = mutableListOf<Method>()
            val readers = mutableListOf<Method>()
            val openers = mutableListOf<Method>()
            val hostless = mutableListOf<Method>()
            val dispatches = mutableListOf<Method>()
            val promos = mutableMapOf<String, MutableList<Method>>()
            val reads = mutableListOf<WebRechargeRead>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (GiftButtonListFingerprint.takes(method, classDef)) lists += method
                        if (LiveLinkOpenFingerprint.takes(method, classDef)) openers += method
                        if (LiveMessageDispatchFingerprint.takes(method, classDef)) dispatches += method
                        PROMO_WIDGETS.forEach { if (PromoWidgetFingerprints.of(it).takes(method, classDef)) promos.getOrPut(it.label) { mutableListOf() } += method }
                        if (MatchTaskBarFingerprint.takes(method, classDef)) promos.getOrPut("task bar") { mutableListOf() } += method
                        if (MatchBottomNoticeFingerprint.takes(method, classDef)) promos.getOrPut("bottom notice") { mutableListOf() } += method
                        if (EnigmaBannerEnableFingerprint.takes(method, classDef)) promos.getOrPut("enigma") { mutableListOf() } += method
                        if (LiveLinkOpenWithoutHostFingerprint.takes(method, classDef)) hostless += method
                        if (!isWebRechargeReader(classDef.type)) continue
                        val found = webRechargeReads(method)
                        if (found.isNotEmpty()) {
                            readers += method
                            reads += found
                        }
                    }
                }
            }

            assertEquals("$version: the bottom bar's button list", 1, lists.size)
            val list = MutableMethod(lists.single())
            val returns = list.implementation!!.instructions.count { it.opcode == Opcode.RETURN_OBJECT }
            list.dropGiftButtons()
            val filtered = list.implementation!!.instructions.count {
                it.getReference<MethodReference>()?.name == "withoutGiftButtons"
            }
            assertEquals("$version: every returned list is filtered", returns, filtered)

            listOf("the link opener" to openers, "the opener without a host" to hostless).forEach { (name, found) ->
                assertEquals("$version: $name", 1, found.size)
                val opener = MutableMethod(found.single())
                opener.holdCoinLinks()
                val hook = opener.implementation!!.instructions.first()
                assertEquals("holdLink", hook.getReference<MethodReference>()!!.name)
            }

            assertEquals("$version: the LIVE message dispatch", 1, dispatches.size)
            val dispatch = MutableMethod(dispatches.single())
            dispatch.dropLiveNotices()
            val drop = dispatch.implementation!!.instructions.first()
            assertEquals("isSystemNotice", drop.getReference<MethodReference>()!!.name)

            val labels = PROMO_WIDGETS.map { it.label }.toSet() + setOf("task bar", "bottom notice", "enigma")
            assertEquals("$version: promo hooks found", labels, promos.keys)
            labels.forEach { assertEquals("$version: $it", 1, promos.getValue(it).size) }
            MutableMethod(promos.getValue("task bar").single()).hideWidgetAtReturn("task bar")
            MutableMethod(promos.getValue("bottom notice").single()).hideViewAtReturn("bottom notice", 1)
            MutableMethod(promos.getValue("enigma").single()).dropEnigmaBanner()

            requireWebRechargeReads(reads)
            for (reader in readers) {
                val mutable = MutableMethod(reader)
                val before = mutable.implementation!!.instructions.toList().size
                val found = webRechargeReads(mutable)
                mutable.dropWebRecharge(found)
                val after = mutable.implementation!!.instructions.toList()
                assertEquals(before, after.size)
                found.forEach {
                    val cashier = it.field.endsWith("rechargeV3CashierUrl")
                    assertEquals(if (cashier) Opcode.CONST_STRING else Opcode.CONST_16, after[it.index].opcode)
                }
                assertEquals("$version: no read is left", 0, webRechargeReads(mutable).size)
            }
        }
    }
}
