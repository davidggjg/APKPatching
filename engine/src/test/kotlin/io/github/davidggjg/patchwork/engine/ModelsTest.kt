package io.github.davidggjg.patchwork.engine

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `same-named patches get stable keys`() {
        val app = AppSupport("com.example")
        val patches = listOf(
            PatchInfo("Hide ads", description = "universal"),
            PatchInfo("Hide ads", description = "own", apps = listOf(app)),
            PatchInfo("Other", apps = listOf(AppSupport("com.other")))
        )
        val keyed = BundleInspector.keyed(patches, "com.example")
        assertEquals(mapOf("Hide ads" to "own", "Hide ads (2)" to "universal"), keyed.mapValues { it.value.description })
        assertEquals(keyed, BundleInspector.keyed(patches.reversed(), "com.example"))
    }

    @Test
    fun `popups are written the way the hook reads them`() {
        val json = PatchworkJson.encodeToString(PopupPack.serializer(), PopupPack(listOf(
            Popup("a", PopupType.SHEET, rules = PopupRules(Frequency.EVERY_N, days = listOf(6)), buttons = listOf(PopupButton("x", ButtonAction.NEVER)))
        )))
        listOf("\"dialogs\"", "\"type\":\"sheet\"", "\"frequency\":\"every_n\"", "\"days\":[6]", "\"action\":\"never\"")
            .forEach { assertTrue(it in json, "$it is missing in $json") }
    }

    @Test
    fun `a signing key survives export and import`() {
        val ref = KeystoreRef(folder.root.resolve("a.p12").path, "patchwork", "one")
        Keystores.ensure(ref)
        val exported = Keystores.export(ref, "two")
        val other = KeystoreRef(folder.root.resolve("b.p12").path, "patchwork", "three")
        assertFailsWith<IllegalArgumentException> { Keystores.import(exported.inputStream(), "wrong", other) }
        Keystores.import(exported.inputStream(), "two", other)
        assertEquals(Keystores.fingerprint(ref), Keystores.fingerprint(other))
    }
}
