package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.apk.ApkManifest
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.File
import java.util.function.Supplier
import java.util.zip.ZipFile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val READER = "org.quantumbadger.redreader"
private const val MAIN = "Lorg/quantumbadger/redreader/activities/MainActivity;"
private const val NAG = "Lio/github/davidggjg/patchwork/nag/"
private const val GUARD = "Lio/github/davidggjg/patchwork/hook/DialogGuard;"

/** Patches of others greet the user with dialogs and name the app after themselves. Ours has the last word. */
class ForeignPatchesTest {
    @get:Rule val folder = TemporaryFolder()

    private val redreader = File(System.getProperty("patchwork.testData").orEmpty(), "redreader.apk")
    private val keystore by lazy { KeystoreRef(folder.root.resolve("key.p12").path, "patchwork", "secret") }
    private val popup = Popup(id = "ours", title = "Ours", message = "The only one to open", buttons = listOf(PopupButton("Fine")))

    /** The next in line, written as a page. Its square is the picture that was picked for it. */
    private fun codePopup() = Popup(id = "code", title = "Made of code", message = "Exactly as written", buttons = listOf(PopupButton("Lovely")), byCode = true).let { popup ->
        val picture = folder.root.resolve("picture.png")
        val image = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 64) for (y in 0 until 64) image.setRGB(x, y, 0xB3362B)
        javax.imageio.ImageIO.write(image, "png", picture)
        popup.copy(image = picture.path).let { it.copy(html = PopupCode.of(it)) }
    }

    /** What a source could hold: a nag, and a new package that is only set when all patches are through. */
    private fun foreignPatch() = patch(name = "Foreign") {
        extendWith(Supplier { checkNotNull(javaClass.classLoader.getResourceAsStream("patchwork/nag.bin")) })
        execute {
            document("AndroidManifest.xml").use { manifest ->
                (manifest.getElementsByTagName("application").item(0) as Element).appendChild(
                    manifest.createElement("provider").apply {
                        setAttribute("android:name", "io.github.davidggjg.patchwork.nag.NagProvider")
                        setAttribute("android:authorities", "app.nag.reader.files")
                        setAttribute("android:exported", "false")
                    }
                )
            }
            // A patch that sweeps every class also touches the code that shows our own popups.
            // That must not turn our popups into dialogs of a patch that ask first.
            if (classDefByOrNull("Lio/github/davidggjg/patchwork/hook/DialogRenderer;") != null) {
                mutableClassDefBy("Lio/github/davidggjg/patchwork/hook/DialogRenderer;")
            }
            // Right into the app, rather than by a class of its own
            mutableClassDefBy(MAIN).methods.single { it.name == "onCreate" }.addInstructions(
                0, """
                    move-object/from16 v0, p0
                    new-instance v1, Landroid/app/AlertDialog${'$'}Builder;
                    invoke-direct { v1, v0 }, Landroid/app/AlertDialog${'$'}Builder;-><init>(Landroid/content/Context;)V
                    const-string v0, "Nag in the app"
                    invoke-virtual { v1, v0 }, Landroid/app/AlertDialog${'$'}Builder;->setTitle(Ljava/lang/CharSequence;)Landroid/app/AlertDialog${'$'}Builder;
                    invoke-virtual { v1 }, Landroid/app/AlertDialog${'$'}Builder;->show()Landroid/app/AlertDialog;
                """
            )
        }
        finalize {
            document("AndroidManifest.xml").use { manifest ->
                manifest.documentElement.setAttribute("package", "app.nag.reader")
                listOf("provider" to "android:authorities", "permission" to "android:name", "uses-permission" to "android:name").forEach { (tag, attribute) ->
                    val nodes = manifest.getElementsByTagName(tag)
                    for (i in 0 until nodes.length) (nodes.item(i) as Element).let {
                        it.setAttribute(attribute, it.getAttribute(attribute).replace(READER, "app.nag.reader"))
                    }
                }
            }
        }
    }

    private fun run(change: PatchRequest.() -> PatchRequest = { this }): Pair<File, EngineEvent.Done> {
        assumeTrue("No test data", redreader.isFile)
        val request = PatchRequest(
            inputFile = redreader.path,
            outputFile = folder.root.resolve("out.apk").path,
            workDir = folder.root.resolve("work").path,
            packageName = READER,
            popups = PopupPack(listOf(popup, codePopup())),
            keystore = keystore,
            device = DeviceRef(listOf("arm64-v8a")),
            slim = false // It is started on an emulator later on, which is no phone inside
        ).change()
        val done = runBlocking { Engine(request, listOf(foreignPatch())) { }.run() }
        return File(done.outputFile) to done
    }

    private fun classesOf(apk: File): List<ClassDef> = ZipFile(apk).use { zip ->
        zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }.toList()
            .flatMap { DexBackedDexFile.fromInputStream(Opcodes.getDefault(), zip.getInputStream(it).buffered()).classes }
    }

    private fun List<ClassDef>.references() = flatMap { it.methods }.flatMap { it.implementation?.instructions ?: emptyList() }
        .mapNotNull { (it as? ReferenceInstruction)?.reference }

    private fun List<ClassDef>.shows() = references().filterIsInstance<MethodReference>().filter { it.name == "show" }.map { it.definingClass }

    @Test
    fun `dialogs of patches ask first and the package is ours`() {
        val (apk, done) = run()
        val classes = classesOf(apk)
        val nag = classes.filter { it.type.startsWith(NAG) }

        // The dialog that overrides show() still has to reach the real one
        assertEquals(listOf("Landroid/app/Dialog;"), nag.shows().filter { it != GUARD })
        assertEquals(4, nag.shows().count { it == GUARD })
        assertEquals(1, nag.references().count { it is MethodReference && it.name == "tapped" })
        assertEquals(1, classes.count { it.type == GUARD }, "The hook has to be there once")
        assertFalse(classes.filter { it.type.startsWith("Lio/github/davidggjg/patchwork/hook/") && it.type != GUARD }.shows().contains(GUARD), "Our own popups do not ask")
        assertEquals(listOf(MAIN), classes.filter { GUARD in listOf(it).shows() && !it.type.startsWith(NAG) }.map { it.type }, "Dialogs of the app itself do not ask")
        assertEquals(1, classes.filter { it.type == MAIN }.shows().count { it == GUARD })

        assertEquals("patchwork.$READER", done.packageName)
        assertEquals(done.packageName, ApkManifest.of(apk).packageName)
        assertTrue(nag.references().any { it is StringReference && it.string == "content://patchwork.$READER.files/shared" })
        assertFalse(classes.references().any { it is StringReference && "app.nag.reader" in it.string }, "The name of the patch is left in the code")
        assertEquals(setOf(Keystores.fingerprint(keystore)), Keystores.certificatesOf(apk, 36))

        // For the tests on a device
        System.getProperty("patchwork.foreignApk")?.let { apk.copyTo(File(it), overwrite = true) }
    }

    @Test
    fun `both can be turned off`() {
        val (apk, done) = run { copy(guardDialogs = false, ownPackage = false, popups = null) }
        assertEquals("app.nag.reader", done.packageName)
        assertFalse(classesOf(apk).shows().contains(GUARD))
    }

    @Test
    fun `renaming only touches what is named after the package`() {
        val rename = Renaming("app.other", "ours.app", "app.other.original") { it == "app.other.Main" }
        assertEquals("ours.app", rename("app.other"))
        assertEquals("content://ours.app.files/x?from=ours.app", rename("content://app.other.files/x?from=app.other"))
        assertEquals("ours.app_images", rename("app.other_images"))
        listOf("app.others", "my.app.other", "app.other.original.files", "app.other.Main").forEach { assertEquals(it, rename(it)) }
    }
}
