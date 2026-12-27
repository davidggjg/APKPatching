package io.github.davidggjg.patchwork.engine

import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import com.android.tools.smali.dexlib2.immutable.ImmutableMethodImplementation
import com.android.tools.smali.dexlib2.immutable.instruction.ImmutableInstruction10x
import com.android.tools.smali.smali.Smali
import com.android.tools.smali.smali.SmaliOptions
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.xml.ResXmlElement
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** An app is read, patches come out, and they do what they say. */
class MadePatchesTest {
    @get:Rule val folder = TemporaryFolder()

    private val redreader = File(System.getProperty("patchwork.testData").orEmpty(), "redreader.apk")
    private val calendar = File(System.getProperty("patchwork.testData").orEmpty(), "calendar.apk")

    /** RedReader along with what it does not have: ads, a tracker, nags and hidden switches. */
    private fun withExtras(): File {
        assumeTrue("No test data", redreader.isFile)
        val sources = SMALI.split("# file\n").filter { it.isNotBlank() }.mapIndexed { index, text -> folder.root.resolve("$index.smali").also { it.writeText(text) } }
        val dex = folder.root.resolve("extras.dex")
        assertTrue(Smali.assemble(SmaliOptions().apply { outputDexFile = dex.path }, sources.map { it.path }))
        return folder.root.resolve("extras.apk").also { target ->
            ZipFile(redreader).use { zip ->
                ZipOutputStream(target.outputStream().buffered()).use { out ->
                    val entries = zip.entries().toList()
                    entries.forEach { entry ->
                        out.putNextEntry(ZipEntry(entry.name))
                        zip.getInputStream(entry).use { it.copyTo(out) }
                    }
                    out.putNextEntry(ZipEntry("classes${entries.count { it.name.endsWith(".dex") } + 1}.dex"))
                    dex.inputStream().use { it.copyTo(out) }
                }
            }
        }
    }

    private fun read(apk: File) = AppReader(apk, READER, 1).read()

    private fun patch(apk: File, packageName: String, made: List<MadePatch>): File = File(runBlocking {
        Engine(
            PatchRequest(
                inputFile = apk.path, outputFile = folder.root.resolve("out.apk").path, workDir = folder.root.resolve("work").path,
                packageName = packageName, made = made, slim = false, device = DeviceRef(listOf("arm64-v8a")),
                keystore = KeystoreRef(folder.root.resolve("key.p12").path, "patchwork", "secret")
            )
        ) { }.run()
    }.outputFile)

    private fun AppReport.of(key: String) = assertNotNull(patches.firstOrNull { it.key == key }, "No $key among ${patches.map { it.key }}")

    private fun methods(apk: File): Map<String, Method> = ZipFile(apk).use { zip ->
        zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }.flatMap { entry ->
            zip.getInputStream(entry).buffered().use { DexBackedDexFile.fromInputStream(Opcodes.getDefault(), it) }.classes
        }.filter { it.type.startsWith("Lcom/") || it.type.startsWith("Lorg/quantumbadger/") }.flatMap { it.methods }.associateBy { "${it.definingClass}->${it.name}" }
    }

    private fun Method.code() = implementation!!.instructions.toList()
    private fun Method.isSilent() = code().first().let { it.opcode == Opcode.RETURN_VOID || (it as? NarrowLiteralInstruction)?.narrowLiteral == 0 && code()[1].opcode == Opcode.RETURN }

    @Test
    fun findsWhatIsThere() {
        val progress = mutableListOf<Float>()
        val report = AppReader(withExtras(), READER, 7).read { fraction, _ -> progress += fraction }

        assertEquals(READER to 7L, report.packageName to report.versionCode)
        assertTrue(report.classes > 7000 && report.methods > 40000 && report.screens > 20, "$report")
        assertEquals(1f, progress.last())
        assertEquals(progress.sorted(), progress)
        assertEquals(listOf("Pangle"), report.beyondReach)

        assertEquals(1, report.of("ads:Google AdMob").places)
        assertEquals(1, report.of("tracker:Google Analytics").places)
        assertEquals(listOf("Extras.showRateDialog"), report.of("nag:RATE").examples)
        assertEquals(listOf("Extras.showInterstitial"), report.of("nag:ADS").examples)
        report.of("screenshots")
        report.of("boot")

        val switches = report.patches.filter { it.kind == MadeKind.SWITCH && "code:" !in it.target }
        assertEquals(
            // Not is_premium, not the key that depends on the way, not what the app remembers for itself
            mapOf("server:new_player" to true, "setting:enable_gestures" to true, "setting:show_preview" to false),
            switches.associate { it.target to it.turnOn }
        )
        assertEquals("new player", report.of("switch:server:new_player").title)
        assertTrue(report.of("switch:code:Lorg/quantumbadger/Extras;->isExperimentalSearchEnabled").turnOn)
        assertFalse(report.patches.any { "isPremiumEnabled" in it.target })
        // What was found is kept in a file
        assertEquals(report, PatchworkJson.decodeFromString(AppReport.serializer(), PatchworkJson.encodeToString(AppReport.serializer(), report)))
    }

    @Test
    fun doesWhatItSays() {
        val apk = withExtras()
        val before = read(apk)
        val after = methods(patch(apk, READER, before.patches))
        val original = methods(apk)

        val extras = "Lorg/quantumbadger/Extras;"
        listOf(
            "Lcom/google/android/gms/ads/BaseAdView;->loadAd", "Lcom/google/firebase/analytics/FirebaseAnalytics;->logEvent",
            "$extras->showRateDialog", "$extras->showInterstitial"
        ).forEach {
            assertFalse(original.getValue(it).isSilent(), it)
            assertTrue(after.getValue(it).isSilent(), it)
        }
        // Someone waits for these
        listOf("Lcom/google/android/gms/ads/rewarded/RewardedAd;->loadAd", "$extras->showInterstitialThen", "$extras->isPremiumEnabled").forEach {
            assertEquals(original.getValue(it).code().map { code -> code.opcode }, after.getValue(it).code().map { code -> code.opcode }, it)
        }

        fun answers(method: String) = after.getValue(method).code().filter { it.opcode == Opcode.CONST_16 }.map { (it as NarrowLiteralInstruction).narrowLiteral }
        assertEquals(listOf(1), answers("$extras->isExperimentalSearchEnabled"))
        assertEquals(listOf(1), answers("$extras->server"))
        assertEquals(listOf(1, 0), answers("$extras->settings"))
        assertTrue(answers("$extras->hands_off").isEmpty())
    }

    @Test
    fun opensScreensToCapture() {
        assumeTrue("No test data", redreader.isFile)
        val output = patch(redreader, READER, listOf(read(redreader).of("screenshots")))
        val after = read(output)
        assertNull(after.patches.firstOrNull { it.kind == MadeKind.SCREENSHOTS && it.examples.any { place -> !place.startsWith("ScreenGuard") } })
        val calls = methods(output).getValue("Lorg/quantumbadger/redreader/activities/BaseActivity;->onCreate").code()
        assertTrue(calls.any { it.opcode == Opcode.INVOKE_STATIC && "ScreenGuard" in (it as com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction).reference.toString() })
    }

    @Test
    fun changesTheManifest() {
        assumeTrue("No test data", calendar.isFile)
        val report = AppReader(calendar, CALENDAR, 25).read()
        val chosen = listOf("permission:CONTACTS", "rotation", "boot").map { report.of(it) }
        val manifest = ApkModule.loadApkFile(patch(calendar, CALENDAR, chosen)).androidManifest!!
        fun all(element: ResXmlElement): List<ResXmlElement> = listOf(element) + element.elements.asSequence().toList().flatMap { all(it) }
        val elements = all(manifest.manifestElement)
        val names = elements.mapNotNull { it.searchAttributeByResourceId(0x01010003)?.valueString }
        assertFalse("android.permission.READ_CONTACTS" in names)
        assertTrue("android.permission.READ_CALENDAR" in names)
        assertFalse("android.intent.action.BOOT_COMPLETED" in names)
        assertTrue(elements.none { it.name == "activity" && it.searchAttributeByResourceId(0x0101001e)?.data == 1 })
        assertTrue(elements.filter { it.name == "intent-filter" }.all { filter -> filter.elements.asSequence().any { it.name == "action" } })
    }

    /** Stores hand out most apps in parts. */
    @Test
    fun readsSplitArchives() {
        assumeTrue("No test data", calendar.isFile)
        val whole = AppReader(calendar, CALENDAR, 25).read()
        val archive = folder.root.resolve("calendar.apks")
        ZipOutputStream(archive.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("base.apk"))
            calendar.inputStream().use { it.copyTo(zip) }
            zip.putNextEntry(ZipEntry("info.json"))
            zip.write("{}".toByteArray())
        }
        assertEquals(whole, AppReader(archive, CALENDAR, 25).read())
        assertTrue(whole.classes > 5000)
    }

    @Test
    fun keepsTheNameInTheKey() {
        val switch = assertNotNull(MadePatch.of("switch:code:La/B;->isNewSearchEnabled"))
        assertEquals("is new search enabled", switch.title)
        assertEquals("switch:code:La/B;->isNewSearchEnabled", switch.key)
        assertEquals(MadeKind.BOOT, MadePatch.of("boot")?.kind)
        assertNull(MadePatch.of("Hide ads"))
    }

    @Test
    fun saysWhenThereIsNothingToChange() {
        assumeTrue("No test data", calendar.isFile)
        val failure = assertFailsWith<PatchFailure> { patch(calendar, CALENDAR, listOf(MadePatch(MadeKind.PERMISSION, PermissionGroup.SMS.name))) }
        assertEquals("permission:SMS", failure.patch)
    }

    /** Where one method loads every kind of ad, turning it off would take the rewards along. */
    @Test
    fun leavesRewardsAlone() {
        fun isEntrance(type: String, name: String): Boolean {
            val code = ImmutableMethodImplementation(1, listOf(ImmutableInstruction10x(Opcode.RETURN_VOID)), null, null)
            val method = ImmutableMethod(type, name, null, "V", 1, null, null, code)
            return Sdks.ads.first { it.owns(type) }.isEntrance(method)
        }
        listOf(
            "Lcom/vungle/ads/VungleBannerView;" to "load", "Lcom/unity3d/services/banners/BannerView;" to "load", "Lcom/inmobi/ads/InMobiBanner;" to "load",
            "Lcom/startapp/sdk/ads/banner/Banner;" to "loadAd", "Lcom/applovin/mediation/ads/MaxInterstitialAd;" to "loadAd"
        ).forEach { (type, name) -> assertTrue(isEntrance(type, name), type) }
        listOf(
            "Lcom/vungle/ads/BaseAd;" to "load", "Lcom/vungle/ads/BaseFullscreenAd;" to "load", "Lcom/unity3d/ads/UnityAds;" to "load",
            "Lcom/inmobi/ads/InMobiInterstitial;" to "load", "Lcom/startapp/sdk/adsbase/StartAppAd;" to "loadAd",
            "Lcom/applovin/mediation/ads/MaxRewardedAd;" to "loadAd", "Lcom/appodeal/ads/Appodeal;" to "show"
        ).forEach { (type, name) -> assertFalse(isEntrance(type, name), type) }
    }

    @Test
    fun tellsWordsApart() {
        assertEquals(listOf("show", "rate", "dialog"), wordsOf("showRateDialog"))
        assertEquals(listOf("show", "rate", "dialog"), wordsOf("show_rate-dialog"))
        assertEquals(listOf("is", "html", "enabled"), wordsOf("isHTMLEnabled"))
        val own = OwnCode("com.google.android.youtube")
        assertTrue("Lcom/google/android/youtube/A;" in own && "La/b;" in own)
        assertFalse("Lcom/google/android/gms/A;" in own || "Landroidx/a;" in own)
    }

    private companion object {
        const val READER = "org.quantumbadger.redreader"
        const val CALENDAR = "org.fossify.calendar"
        const val SMALI = """
# file
.class public Lcom/google/android/gms/ads/BaseAdView;
.super Ljava/lang/Object;
.method public loadAd(Ljava/lang/Object;)V
    .locals 0
    invoke-virtual {p1}, Ljava/lang/Object;->notify()V
    return-void
.end method
# file
.class public Lcom/google/android/gms/ads/rewarded/RewardedAd;
.super Ljava/lang/Object;
.method public loadAd(Ljava/lang/Object;)V
    .locals 0
    invoke-virtual {p1}, Ljava/lang/Object;->notify()V
    return-void
.end method
# file
.class public Lcom/bytedance/sdk/openadsdk/a/b;
.super Ljava/lang/Object;
# file
.class public Lcom/google/firebase/analytics/FirebaseAnalytics;
.super Ljava/lang/Object;
.method public logEvent(Ljava/lang/String;Landroid/os/Bundle;)V
    .locals 0
    invoke-virtual {p1}, Ljava/lang/Object;->notify()V
    return-void
.end method
# file
.class public Lorg/quantumbadger/Extras;
.super Ljava/lang/Object;
.method public showRateDialog(Landroid/app/Activity;)V
    .locals 0
    invoke-virtual {p1}, Landroid/app/Activity;->finish()V
    return-void
.end method
.method public static showInterstitial()V
    .locals 1
    const-string v0, "x"
    invoke-virtual {v0}, Ljava/lang/Object;->notify()V
    return-void
.end method
.method public static showInterstitialThen(Ljava/lang/Runnable;)V
    .locals 0
    invoke-interface {p0}, Ljava/lang/Runnable;->run()V
    return-void
.end method
.method public static isExperimentalSearchEnabled()Z
    .locals 1
    const/4 v0, 0x0
    return v0
.end method
.method public static isPremiumEnabled()Z
    .locals 1
    const/4 v0, 0x0
    return v0
.end method
.method public static server(Lcom/google/firebase/remoteconfig/FirebaseRemoteConfig;)Z
    .locals 1
    const-string v0, "new_player"
    invoke-virtual {p0, v0}, Lcom/google/firebase/remoteconfig/FirebaseRemoteConfig;->getBoolean(Ljava/lang/String;)Z
    move-result v0
    return v0
.end method
.method public static settings(Landroid/content/SharedPreferences;)Z
    .locals 3
    const-string v0, "enable_gestures"
    const/4 v1, 0x0
    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
    move-result v2
    const-string v0, "show_preview"
    const/4 v1, 0x1
    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
    move-result v0
    and-int/2addr v0, v2
    return v0
.end method
.method public static hands_off(Landroid/content/SharedPreferences;Z)Z
    .locals 3
    const/4 v1, 0x0
    const-string v0, "is_premium_enabled"
    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
    move-result v2
    const-string v0, "show_intro_seen"
    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
    move-result v2
    const-string v0, "show_one"
    if-eqz p1, :other
    const-string v0, "show_other"
    :other
    invoke-interface {p0, v0, v1}, Landroid/content/SharedPreferences;->getBoolean(Ljava/lang/String;Z)Z
    move-result v2
    return v2
.end method
"""
    }
}
