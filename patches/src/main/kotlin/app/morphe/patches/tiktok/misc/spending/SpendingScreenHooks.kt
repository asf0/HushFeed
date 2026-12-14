/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc.spending

import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private fun Method.readsButton(name: String): Boolean = implementation?.instructions?.any {
    val field = it.getReference<FieldReference>()
    it.opcode == Opcode.SGET_OBJECT && field?.name == name && field.definingClass == field.type
} == true

/**
 * The list of buttons a LIVE's bottom bar is built from. TikTok has two bar classes, picked by a
 * server setting, and both make only the buttons this list names.
 */
internal object GiftButtonListFingerprint : Fingerprint(
    returnType = "Ljava/util/List;",
    custom = { method, _ ->
        AccessFlags.STATIC.isSet(method.accessFlags) && method.parameterTypes.size == 2 &&
            method.readsButton("FAST_GIFT") && method.readsButton("GIFT") && method.readsButton("SHARE")
    },
)

/** Hands every list the method returns to the extension, which takes the gift buttons out. */
internal fun MutableMethod.dropGiftButtons() {
    val code = implementation?.instructions?.toList()
        ?: throw PatchException("The LIVE bottom bar's button list has no body.")
    val returns = code.indices.filter { code[it].opcode == Opcode.RETURN_OBJECT }
    if (returns.isEmpty()) throw PatchException("The LIVE bottom bar's button list no longer returns.")
    returns.asReversed().forEach { index ->
        val register = (code[index] as OneRegisterInstruction).registerA
        addInstructionsAtControlFlowLabel(
            index,
            """
                invoke-static/range { v$register .. v$register }, $SPENDING_BLOCK->withoutGiftButtons(Ljava/util/List;)Ljava/util/List;
                move-result-object v$register
            """,
        )
    }
}

private const val LIST_EXTRA = "Lwebcast/api/profit/IapListResult\$ListResultExtra;"
private const val LIST_V3_EXTRA = "Lwebcast/api/profit/ListV3Result\$Extra;"
private const val CASHIER_URL = "rechargeV3CashierUrl"

/**
 * What TikTok's two coin lists say about buying outside Google Play: the "Recharge on
 * tiktok.com/coin" row of the recharge sheet, its discount banner, the guide shown after a
 * payment fails, and the web recharge panel and cashier addresses.
 */
private val WEB_RECHARGE_FIELDS = setOf(
    "$LIST_EXTRA->iapCustomData",
    "$LIST_EXTRA->customEntranceBannerConfig",
    "$LIST_V3_EXTRA->iapCustomData",
    "$LIST_V3_EXTRA->$CASHIER_URL",
)

/** One read of a website recharge field: where it is, and the register it fills. */
internal data class WebRechargeRead(val index: Int, val register: Int, val field: String)

/** The server's own classes copy and print the fields; only TikTok's readers of them are changed. */
internal fun isWebRechargeReader(definingClass: String) = !definingClass.startsWith("Lwebcast/api/profit/")

private fun Instruction.webRechargeField(): FieldReference? {
    if (opcode != Opcode.IGET_OBJECT) return null
    val field = getReference<FieldReference>() ?: return null
    return field.takeIf { "${it.definingClass}->${it.name}" in WEB_RECHARGE_FIELDS }
}

/**
 * The method's reads of the website recharge fields. The patch answers each with nothing, so each
 * must cope with that: an object is checked for a missing value, and the cashier address, which
 * TikTok never checks, is measured for being empty.
 */
internal fun webRechargeReads(method: Method): List<WebRechargeRead> {
    val instructions = method.implementation?.instructions ?: return emptyList()
    // Asked of every method in TikTok, so nothing is copied unless one of the fields is read.
    if (instructions.none { it.webRechargeField() != null }) return emptyList()
    val code = instructions.toList()
    return code.indices.mapNotNull { index ->
        val field = code[index].webRechargeField() ?: return@mapNotNull null
        val register = (code[index] as OneRegisterInstruction).registerA
        val after = code.subList(index + 1, minOf(index + 4, code.size))
        val copes = if (field.name == CASHIER_URL) {
            after.any { it.getReference<MethodReference>()?.name == "length" }
        } else {
            after.any {
                (it.opcode == Opcode.IF_EQZ || it.opcode == Opcode.IF_NEZ) &&
                    (it as OneRegisterInstruction).registerA == register
            }
        }
        if (!copes) {
            throw PatchException(
                "${method.definingClass}->${method.name} no longer copes with a missing ${field.name}.",
            )
        }
        WebRechargeRead(index, register, "${field.definingClass}->${field.name}")
    }
}

/** Throws unless every field still has a reader, so a renamed field can't pass unnoticed. */
internal fun requireWebRechargeReads(reads: List<WebRechargeRead>) {
    val missing = WEB_RECHARGE_FIELDS - reads.map { it.field }.toSet()
    if (missing.isNotEmpty()) {
        throw PatchException("Nothing reads $missing: TikTok's website recharge moved.")
    }
}

/** Each read answers nothing. Each replacement is as long as the read it takes the place of. */
internal fun MutableMethod.dropWebRecharge(reads: List<WebRechargeRead>) {
    reads.forEach {
        val nothing = if (it.field.endsWith(CASHIER_URL)) {
            "const-string v${it.register}, \"\""
        } else {
            "const/16 v${it.register}, 0x0"
        }
        replaceInstruction(it.index, nothing)
    }
}
