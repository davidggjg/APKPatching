package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import app.morphe.patcher.patch.stringOption
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlElement
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.awt.image.BufferedImage
import java.io.File
import java.util.zip.ZipFile
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val READER = "org.quantumbadger.redreader"
private const val ICON = 0x01010002
private const val ROUND_ICON = 0x0101052c
private const val NAME = 0x01010003
private const val AUTHORITIES = 0x01010018

/** Whatever the patches do, the app is the user's: its icon, its name, and a place of its own on the phone. */
class OwnAppTest {
    @get:Rule val folder = TemporaryFolder()

    private val redreader = File(System.getProperty("patchwork.testData").orEmpty(), "redreader.apk")
    private val calendar = File(System.getProperty("patchwork.testData").orEmpty(), "calendar.apk")
    private val keystore by lazy { KeystoreRef(folder.root.resolve("key.p12").path, "patchwork", "secret") }
    private val popup = Popup(id = "ours", title = "Ours", message = "Next to the original", buttons = listOf(PopupButton("Fine")))

    private fun picture(name: String, color: Int) = folder.root.resolve(name).also { file ->
        val image = BufferedImage(432, 432, BufferedImage.TYPE_INT_ARGB)
        for (x in 0 until 432) for (y in 0 until 432) image.setRGB(x, y, color)
        ImageIO.write(image, "png", file)
    }

    /** Does all that patches do to the icon: another one, other pictures in the old one, and a new way to start the app. */
    private fun branding(): Patch = patch(name = "Custom branding") {
        execute {
            val logo = picture("logo.png", 0xFF00FF00.toInt())
            logo.copyTo(resourceFile("res/mipmap-xxxhdpi/their_logo.png").apply { parentFile.mkdirs() }, overwrite = true)
            logo.copyTo(resourceFile("res/mipmap-xxhdpi/icon.png"), overwrite = true)
        }
        finalize {
            document("AndroidManifest.xml").use { manifest ->
                val application = manifest.getElementsByTagName("application").item(0) as Element
                application.setAttribute("android:icon", "@mipmap/their_logo")
                application.setAttribute("android:roundIcon", "@mipmap/their_logo")
                application.setAttribute("android:label", "Nagger")
                val alias = manifest.createElement("activity-alias").apply {
                    setAttribute("android:name", "app.nag.Launcher")
                    setAttribute("android:targetActivity", "$READER.activities.MainActivity")
                    setAttribute("android:exported", "true")
                    setAttribute("android:icon", "@mipmap/their_logo")
                    setAttribute("android:label", "Nagger")
                    appendChild(manifest.createElement("intent-filter").apply {
                        appendChild(manifest.createElement("action").apply { setAttribute("android:name", "android.intent.action.MAIN") })
                        appendChild(manifest.createElement("category").apply { setAttribute("android:name", "android.intent.category.LAUNCHER") })
                    })
                }
                application.appendChild(alias)
            }
        }
    }

    private fun run(input: File, packageName: String, extra: List<Patch> = emptyList(), change: PatchRequest.() -> PatchRequest = { this }): File {
        assumeTrue("No test data", input.isFile)
        val request = PatchRequest(
            inputFile = input.path, outputFile = folder.root.resolve("out.apk").path, workDir = folder.root.resolve("work").path,
            packageName = packageName, keystore = keystore, device = DeviceRef(listOf("arm64-v8a")), slim = false
        ).change()
        return File(runBlocking { Engine(request, extra) { }.run() }.outputFile)
    }

    /** What the launcher makes of an APK. */
    private class Shown(apk: File) : AutoCloseable {
        private val module = ApkModule.loadApkFile(apk)
        val manifest = module.androidManifest!!
        private val zip = ZipFile(apk)
        val label = app.morphe.patcher.apk.ApkManifest.of(apk, true).label

        fun all(element: ResXmlElement = manifest.manifestElement): List<ResXmlElement> =
            listOf(element) + element.elements.asSequence().toList().flatMap { all(it) }

        fun values(attribute: Int) = all().mapNotNull { it.searchAttributeByResourceId(attribute) }

        fun names(attribute: Int) = values(attribute).mapNotNull { it.valueString }

        val icons get() = all().filter { it.name in setOf("application", "activity", "activity-alias") }
            .flatMap { listOf(it.searchAttributeByResourceId(ICON), it.searchAttributeByResourceId(ROUND_ICON)) }.mapNotNull { it?.data }.distinct()

        /** The name and the pictures of an icon, by screen density. */
        fun icon(id: Int) = module.tableBlock.getResource(id).let { resource ->
            resource.name to resource.iterator().asSequence().toList().associate { entry ->
                entry.resConfig.qualifiers.toString() to zip.getInputStream(zip.getEntry(entry.resValue.dataAsString)).readBytes()
            }
        }

        override fun close() {
            zip.close()
            module.close()
        }
    }

    @Test
    fun `the app keeps its own icon and name`() {
        val apk = run(redreader, READER, listOf(branding()))
        Shown(redreader).use { before ->
            Shown(apk).use { after ->
                assertEquals(before.label, after.label)
                assertEquals(before.icons.map { before.icon(it).first }, after.icons.map { after.icon(it).first })
                val old = before.icon(before.icons.first()).second
                val new = after.icon(after.icons.first()).second
                assertEquals(old.keys, new.keys)
                new.filterKeys { "xxhdpi" in it }.forEach { (density, picture) ->
                    val was = ImageIO.read(old.getValue(density).inputStream())
                    val now = ImageIO.read(picture.inputStream())
                    assertEquals(was.getRGB(was.width / 2, was.height / 2), now.getRGB(now.width / 2, now.height / 2), density)
                }
                assertTrue("app.nag.Launcher" in after.names(NAME), "Only its looks are taken from the entry of the patch")
            }
        }
    }

    @Test
    fun `a picture of the user goes before everything`() {
        val mine = picture("mine.png", 0xFF0000FF.toInt())
        val apk = run(redreader, READER, listOf(branding())) { copy(icon = IconChoice.CUSTOM, iconFile = mine.path, appLabel = "שלי") }
        Shown(apk).use { after ->
            val (name, pictures) = after.icon(after.icons.single())
            assertEquals("patchwork_icon", name)
            val plain = ImageIO.read(pictures.entries.single { "xxxhdpi" in it.key }.value.inputStream())
            assertEquals(0xFF0000FF.toInt(), plain.getRGB(200, 200))
            assertEquals("שלי", after.label)
        }
    }

    @Test
    fun `an app no source knows can get a picture as well`() {
        val mine = picture("mine.png", 0xFF0000FF.toInt())
        Shown(run(calendar, "org.fossify.calendar") { copy(icon = IconChoice.CUSTOM, iconFile = mine.path) }).use { after ->
            assertEquals(listOf("patchwork_icon"), after.icons.map { after.icon(it).first })
        }
    }

    @Test
    fun `the icon of the patches is there for those who ask`() {
        Shown(run(redreader, READER, listOf(branding())) { copy(icon = IconChoice.PATCHES) }).use { after ->
            assertTrue("their_logo" in after.icons.map { after.icon(it).first })
            assertEquals("Nagger", after.label)
        }
    }

    @Test
    fun `an app installs next to the original`() {
        val apk = run(redreader, READER) { copy(separate = true, popups = PopupPack(listOf(popup))) }
        Shown(redreader).use { before ->
            Shown(apk).use { after ->
                assertEquals("patchwork.$READER", after.manifest.packageName)
                assertEquals(before.label, after.label)
                // Two apps on a phone may not share any of these
                val taken = before.names(AUTHORITIES).toSet()
                assertTrue(taken.isNotEmpty())
                assertTrue(after.names(AUTHORITIES).none { it in taken }, "${after.names(AUTHORITIES)}")
                fun permissions(shown: Shown) = shown.all().filter { it.name == "permission" }.mapNotNull { it.searchAttributeByResourceId(NAME)?.valueString }
                assertTrue(permissions(before).isNotEmpty() && permissions(after).none { it in permissions(before) }, "${permissions(after)}")
                // The classes stay where they are
                fun activities(shown: Shown) = shown.all().filter { it.name == "activity" }.map { it.searchAttributeByResourceId(NAME).valueString }
                assertEquals(activities(before), activities(after))
            }
        }
        assertEquals(setOf(Keystores.fingerprint(keystore)), Keystores.certificatesOf(apk, 36))

        // The next version goes over it, and one that cannot gets the next name
        val again = run(calendar, "org.fossify.calendar") { copy(separate = true, ownName = ownPackageOf(packageName, 2)) }
        Shown(again).use { assertEquals("patchwork2.org.fossify.calendar", it.manifest.packageName) }
    }

    @Test
    fun `moving aside only touches what there can be one of`() {
        val move = MovingAside("app.one", "patchwork.", setOf("app.one.files", "app.one.files.more", "other.provider", "app.one.permission.READ"))
        assertEquals("patchwork.app.one", move("app.one"))
        assertEquals("package:patchwork.app.one", move("package:app.one"))
        assertEquals("content://patchwork.app.one.files/a?b=patchwork.other.provider", move("content://app.one.files/a?b=other.provider"))
        assertEquals("patchwork.app.one.files.more", move("app.one.files.more"))
        listOf("app.one.MainActivity", "app.one.files2", "my.app.one.files", "app.one.").forEach { assertEquals(it, move(it)) }
    }

    @Test
    fun `patches are asked for the original icon`() {
        fun option(change: PatchRequest.() -> PatchRequest): String? {
            var seen: String? = null
            val branding = patch(name = "Branding") {
                val icon by stringOption("appIcon", values = mapOf("Black" to "black", "Original" to "original"))
                execute { seen = icon }
            }
            run(redreader, READER, listOf(branding), change)
            return seen
        }
        assertEquals("original", option { this })
        assertNotEquals("original", option { copy(icon = IconChoice.PATCHES) })
    }
}
