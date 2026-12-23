package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.apk.ApkManifest
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Patches real apps with a real bundle. Needs the files `tools/fetch-test-data.sh` downloads. */
class EngineTest {
    @get:Rule val folder = TemporaryFolder()

    private val data = File(System.getProperty("patchwork.testData").orEmpty())
    private val redreader = data.resolve("redreader.apk")
    private val calendar = data.resolve("calendar.apk")
    private val bundle = data.resolve("bundle.mpp")

    private val events = mutableListOf<EngineEvent>()
    private val keystore by lazy { KeystoreRef(folder.root.resolve("key.p12").path, "patchwork", "secret") }

    private val popup = Popup(
        id = "welcome",
        title = "ברוכים הבאים",
        message = "האפליקציה הזו הוכנה עבורכם",
        buttons = listOf(PopupButton("אישור"), PopupButton("לאתר", ButtonAction.URL, "https://example.com"))
    )

    private fun request(input: File, name: String, packageName: String, change: PatchRequest.() -> PatchRequest) = PatchRequest(
        inputFile = input.path,
        outputFile = folder.root.resolve("$name.apk").path,
        workDir = folder.root.resolve("work-$name").path,
        packageName = packageName,
        keystore = keystore,
        device = DeviceRef(listOf("arm64-v8a", "armeabi-v7a"), listOf("he-IL"), 420)
    ).change()

    private fun run(request: PatchRequest): File {
        assumeTrue("No test data", data.resolve("redreader.apk").isFile)
        val file = folder.newFile().apply { writeText(PatchworkJson.encodeToString(PatchRequest.serializer(), request)) }
        val succeeded = EngineHost.run(file) { synchronized(events) { events += EngineHost.decode(EngineHost.encode(it)) } }
        assertTrue(succeeded, events.filterIsInstance<EngineEvent.Failed>().joinToString { it.stackTrace })
        assertTrue(!File(request.workDir).exists(), "The work directory was left behind")
        return File(request.outputFile)
    }

    /** Whether a dex file of [apk] names [type]. Dex keeps class names as plain text. */
    private fun mentions(apk: File, type: String): Boolean = ZipFile(apk).use { zip ->
        zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }
            .any { type in zip.getInputStream(it).readBytes().toString(Charsets.ISO_8859_1) }
    }

    private fun assertHasPopups(apk: File, text: String) {
        ZipFile(apk).use { zip ->
            val config = assertNotNull(zip.getEntry("assets/patchwork/dialogs.json"), "No popups in the APK")
            assertTrue(text in zip.getInputStream(config).reader().readText())
        }
        assertTrue(mentions(apk, "Lio/github/davidggjg/patchwork/hook/HookProvider;"), "The hook is not in the APK")
    }

    @Test
    fun `bundle patches, popups and a new name end up in one signed app`() {
        assumeTrue("No test data", bundle.isFile)
        val info = BundleInspector.inspect(bundle)
        val chosen = BundleInspector.keyed(info.patches, "org.quantumbadger.redreader").filterValues { !it.isUniversal && it.enabled }
        assertTrue(chosen.isNotEmpty(), "The bundle has nothing for the app")

        val apk = run(request(redreader, "redreader", "org.quantumbadger.redreader") {
            copy(
                bundles = listOf(BundleSelection("hxreborn", bundle.path, chosen.keys)),
                popups = PopupPack(listOf(popup)),
                appLabel = "הקורא שלי"
            )
        })

        assertHasPopups(apk, "ברוכים הבאים")
        assertEquals("הקורא שלי", ApkManifest.of(apk, true).label)
        assertEquals(setOf(Keystores.fingerprint(keystore)), Keystores.certificatesOf(apk, 36))
        assertEquals(chosen.size + 1, events.filterIsInstance<EngineEvent.PatchFinished>().size)
        assertEquals(Stage.entries, events.filterIsInstance<EngineEvent.StageStarted>().map { it.stage })
        println("Chosen: ${chosen.keys}; ${events.last()}; peak ${events.filterIsInstance<EngineEvent.Memory>().maxOf { it.usedMb }} MB")
    }

    @Test
    fun `popups alone fit an app no bundle knows, and patching it again replaces them`() {
        val first = run(request(calendar, "first", "org.fossify.calendar") { copy(popups = PopupPack(listOf(popup))) })
        assertHasPopups(first, "ברוכים הבאים")

        val second = run(request(first, "second", "org.fossify.calendar") {
            copy(popups = PopupPack(listOf(popup.copy(title = "גרסה שנייה"))))
        })
        assertHasPopups(second, "גרסה שנייה")
        assertEquals(Keystores.certificatesOf(first, 36), Keystores.certificatesOf(second, 36), "An update needs the same signature")
    }

    @Test
    fun `a split archive is merged first`() {
        assumeTrue("No test data", redreader.isFile)
        val archive = folder.root.resolve("app.apks")
        ZipOutputStream(archive.outputStream()).use { zip ->
            zip.putNextEntry(ZipEntry("base.apk"))
            redreader.inputStream().use { it.copyTo(zip) }
        }
        val apk = run(request(archive, "merged", "org.quantumbadger.redreader") { copy(popups = PopupPack(listOf(popup))) })
        assertHasPopups(apk, "ברוכים הבאים")
        assertEquals("org.quantumbadger.redreader", ApkManifest.of(apk).packageName)
    }

    @Test
    fun `a missing patch is reported rather than skipped`() {
        assumeTrue("No test data", bundle.isFile)
        val request = request(redreader, "missing", "org.quantumbadger.redreader") {
            copy(bundles = listOf(BundleSelection("hxreborn", bundle.path, setOf("No such patch"))))
        }
        val file = folder.newFile().apply { writeText(PatchworkJson.encodeToString(PatchRequest.serializer(), request)) }
        assertTrue(!EngineHost.run(file) { synchronized(events) { events += it } })
        assertTrue("No such patch" in events.filterIsInstance<EngineEvent.Failed>().single().message)
    }
}
