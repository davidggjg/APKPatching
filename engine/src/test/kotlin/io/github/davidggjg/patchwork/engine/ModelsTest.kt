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
            Popup("a", PopupType.SHEET, rules = PopupRules(Frequency.EVERY_N, days = listOf(6)), buttons = listOf(PopupButton("x", ButtonAction.NEVER)),
                byCode = true, html = "<p>", revision = "abc123")
        )))
        listOf("\"dialogs\"", "\"byCode\":true", "\"html\":\"<p>\"", "\"type\":\"sheet\"", "\"frequency\":\"every_n\"", "\"days\":[6]", "\"action\":\"never\"", "\"revision\":\"abc123\"")
            .forEach { assertTrue(it in json, "$it is missing in $json") }
    }

    @Test
    fun `a popup becomes a page that says and does the same`() {
        val page = PopupCode.of(Popup(
            "a", title = "שלום <b>", message = "שורה\nעוד", accent = "#B3362B", image = "x.png", cancelable = false,
            buttons = listOf(PopupButton("קישור", ButtonAction.URL, "https://a.b/?q='x'&y=\"z\""), PopupButton("לא", ButtonAction.NEVER))
        ))
        listOf("<html dir=\"rtl\">", "--accent: #B3362B", "<h1>שלום &lt;b&gt;</h1>", "src=\"image\"", "Popup.never()",
            "onclick=\"Popup.open('https://a.b/?q=\\'x\\'&amp;y=&quot;z&quot;'); Popup.close()\"").forEach { assertTrue(it in page, "$it is missing in $page") }
        assertTrue("event.target" !in page, "It closes although it may not")
        assertEquals(page.trim(), PopupCode.from(page))
        java.io.File("build/popup-code.html").writeText(PopupCode.of(Popup("a", title = "ברוכים הבאים", message = "הגרסה הזו הוכנה במיוחד עבורכם.", buttons = listOf(PopupButton("מתחילים"), PopupButton("לא עכשיו")))))
    }

    @Test
    fun `code is found in the answer of a chat`() {
        val code = "<!DOCTYPE html>\n<html><body>x</body></html>"
        assertEquals(code, PopupCode.from("Sure! Here it is:\n```html\n$code\n```\nEnjoy <b>it</b>"))
        assertEquals(code, PopupCode.from("הנה הקוד:\n$code\nבהצלחה"))
        assertEquals("<div>x</div>", PopupCode.from("<div>x</div>"))
        assertEquals(null, PopupCode.from("I cannot do that, as 1 < 2"))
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
