/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.tiktok.misc

import app.morphe.Fixtures
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.tiktok.misc.spending.ProxyBillingActivityOnCreateFingerprint
import app.morphe.patches.tiktok.misc.spending.SPENDING_BLOCK
import app.morphe.patches.tiktok.misc.spending.holdPlaySheet
import app.morphe.patches.tiktok.misc.spending.planPlaySheetHook
import app.morphe.takes
import app.morphe.util.getReference
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import org.junit.Assert.assertEquals
import org.junit.Test

/** Block gifts and coin purchases: Google Play's sheet is launched once, and that launch is taken. */
class SpendingPlaySheetAnchorsTest {
    @Test
    fun `the one launch of Play's sheet goes to the extension instead`() {
        Fixtures.forEachDeclared { apk ->
            val version = Fixtures.versionOf(apk)
            val found = mutableListOf<Method>()
            val container = Fixtures.dexContainer(apk, Opcodes.getDefault())
            for (entry in container.dexEntryNames) {
                for (classDef in container.getEntry(entry)!!.dexFile.classes) {
                    for (method in classDef.methods) {
                        if (ProxyBillingActivityOnCreateFingerprint.takes(method, classDef)) found += method
                    }
                }
            }
            assertEquals("$version: ProxyBillingActivity.onCreate", 1, found.size)
            val method = MutableMethod(found.single())
            val before = method.implementation!!.instructions.toList()
            val launch = planPlaySheetHook(method)
            method.holdPlaySheet(launch)

            val after = method.implementation!!.instructions.toList()
            assertEquals(before.size, after.size)
            assertEquals(Opcode.INVOKE_STATIC_RANGE, after[launch.index].opcode)
            val call = after[launch.index].getReference<MethodReference>()!!
            assertEquals(SPENDING_BLOCK, call.definingClass)
            assertEquals("launchPlaySheet", call.name)
            assertEquals(
                "$version: no way to Play is left",
                0,
                after.count { it.getReference<MethodReference>()?.name == "startIntentSenderForResult" },
            )
        }
    }
}
