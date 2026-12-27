package io.github.davidggjg.patchwork

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.data.AppSetup
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.IconMaker
import io.github.davidggjg.patchwork.data.RunResult
import io.github.davidggjg.patchwork.data.SavedPopup
import io.github.davidggjg.patchwork.data.Source
import io.github.davidggjg.patchwork.data.SourceRepository
import io.github.davidggjg.patchwork.data.ThemeMode
import io.github.davidggjg.patchwork.data.UsedSource
import io.github.davidggjg.patchwork.engine.AppReport
import io.github.davidggjg.patchwork.engine.AppSupport
import io.github.davidggjg.patchwork.engine.BundleInfo
import io.github.davidggjg.patchwork.engine.Frequency
import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.engine.MadeKind
import io.github.davidggjg.patchwork.engine.MadePatch
import io.github.davidggjg.patchwork.engine.Nag
import io.github.davidggjg.patchwork.engine.OptionInfo
import io.github.davidggjg.patchwork.engine.OptionKind
import io.github.davidggjg.patchwork.engine.PatchInfo
import io.github.davidggjg.patchwork.engine.PatchworkJson
import io.github.davidggjg.patchwork.engine.PermissionGroup
import io.github.davidggjg.patchwork.engine.Popup
import io.github.davidggjg.patchwork.engine.PopupButton
import io.github.davidggjg.patchwork.engine.PopupRules
import io.github.davidggjg.patchwork.engine.PopupType
import io.github.davidggjg.patchwork.engine.Stage
import io.github.davidggjg.patchwork.engine.VersionSupport
import io.github.davidggjg.patchwork.run.RunPlan
import io.github.davidggjg.patchwork.run.RunState
import io.github.davidggjg.patchwork.ui.PatchworkTheme
import io.github.davidggjg.patchwork.ui.PatchworkUi
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val YOUTUBE = "com.google.android.youtube"

/** Goes through the screens with some data in them. The pictures end up in `build/screenshots`. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = Application::class, qualifiers = "iw-ldrtl-w393dp-h852dp-420dpi")
class ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var container: Container
    private val route = MutableStateFlow<String?>(null)

    @Before
    fun fill() = runBlocking {
        install(YOUTUBE, "YouTube", "21.35.448")
        install("com.reddit.frontpage", "Reddit", "2026.12.0")
        install("org.telegram.messenger", "Telegram", "13.4.6")
        install("com.example.bank", "Bank", "5.1")

        val official = SourceRepository.OFFICIAL.copy(version = "2.7.0", changelog = "## 2.7.0\n* **YouTube:** Support 21.35.448 ([abc1234](x))")
        val folder = File(context.filesDir, "sources/${official.id}").apply { mkdirs() }
        File(folder, "2.7.0.mpp").writeText("x")
        File(folder, "2.7.0.json").writeText(PatchworkJson.encodeToString(BundleInfo.serializer(), bundle()))
        File(context.filesDir, "state").mkdirs()
        File(context.filesDir, "state/sources.json").writeText(
            PatchworkJson.encodeToString(kotlinx.serialization.builtins.ListSerializer(Source.serializer()), listOf(official))
        )

        container = Container(context)
        container.catalog.load()
        container.translations.load()
        container.sources.start()
        container.directory.refreshInstalled()
        container.settings.update { it.copy(onboarded = true) }
        container.popups.update { it.copy(popups = listOf(
            SavedPopup(welcome, everywhere = true),
            SavedPopup(Popup("b", PopupType.BANNER, "הצטרפו לקבוצה", accent = "#B8741A", rules = PopupRules(Frequency.DAILY)))
        )) }
        container.history.update { listOf(entry("1", RunResult.SUCCESS), entry("2", RunResult.FAILED).copy(error = "Patch failed"), entry("3", RunResult.CANCELLED)) }
        container.sources.flow.first { sources -> sources.any { it.isUsable } }
        container.directory.apps.first { apps -> apps != null && apps.any { it.installed != null } }
        Unit
    }

    private val welcome = Popup(
        "a", title = "ברוכים הבאים", message = "הגרסה הזו הוכנה במיוחד עבורכם.", accent = "#2A7561",
        buttons = listOf(PopupButton("מתחילים")), rules = PopupRules(Frequency.ONCE)
    )

    private fun install(packageName: String, label: String, version: String) {
        val packages = shadowOf(context.packageManager)
        packages.installPackage(PackageInfo().apply {
            this.packageName = packageName
            versionName = version
            longVersionCode = 1
            applicationInfo = ApplicationInfo().apply { this.packageName = packageName; nonLocalizedLabel = label; name = label }
        })
        val activity = ComponentName(packageName, "$packageName.Main")
        packages.addActivityIfNotPresent(activity)
        packages.addIntentFilterForActivity(activity, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
    }

    private fun bundle() = BundleInfo(
        name = "Morphe", version = "2.7.0", publicKey = "key",
        patches = listOf(
            "Hide ads" to "Hides ads in the feed, search and the player.", "SponsorBlock" to "Skips sponsored parts of videos.",
            "Return YouTube Dislike" to "Brings back the dislike count.", "Background playback" to "Keeps playing when the screen is off.",
            "GmsCore support" to "Signs in through MicroG RE.", "Custom branding" to "Changes the name and the icon of the app."
        ).map { (name, description) ->
            PatchInfo(
                name, description, enabled = name != "Custom branding",
                apps = listOf(AppSupport(YOUTUBE, "YouTube", 0xFF0033, versions = listOf(VersionSupport("21.35.448"), VersionSupport("21.28.208"), VersionSupport("20.51.39")))),
                options = if (name != "Custom branding") emptyList() else listOf(
                    OptionInfo("name", "App name", "The name under the icon.", kind = OptionKind.TEXT, default = JsonPrimitive("YouTube"), presets = mapOf("YouTube" to JsonPrimitive("YouTube"), "YT" to JsonPrimitive("YT"))),
                    OptionInfo("dark", "Dark icon", kind = OptionKind.BOOLEAN, default = JsonPrimitive(false)),
                    OptionInfo("size", "Icon size", kind = OptionKind.INTEGER, default = JsonPrimitive(48), min = 24.0, max = 96.0)
                )
            )
        } + PatchInfo("Change version code", "Sets the version code of any app.", enabled = false)
    )

    private fun entry(id: String, result: RunResult) = HistoryEntry(
        id, 1_765_000_000_000, result, YOUTUBE, "YouTube", "21.35.448",
        sources = listOf(UsedSource("morphe", "Morphe", "2.7.0", listOf("Hide ads", "SponsorBlock", "Background playback"))),
        popups = listOf("ברוכים הבאים"), tookMs = 84_000, sizeBytes = 143_000_000
    )

    private fun open(theme: ThemeMode = ThemeMode.LIGHT) = compose.setContent {
        PatchworkTheme(theme, false) { PatchworkUi(container, route, MutableStateFlow(null)) }
    }

    private fun go(to: String) {
        route.value = to
        settle()
    }

    /** Lets what runs on other threads arrive as well. */
    private fun settle() = repeat(4) {
        compose.waitForIdle()
        Thread.sleep(80)
        compose.waitForIdle()
    }

    private fun picture(name: String) = compose.onRoot().captureRoboImage("build/screenshots/$name.png")

    @Test
    fun home() {
        open()
        settle()
        picture("home")
        compose.onNodeWithText("Reddit").assertExists()
        compose.onNodeWithText("Bank").assertDoesNotExist()
    }

    @Test
    fun homeDark() {
        open(ThemeMode.DARK)
        settle()
        picture("home-dark")
    }

    @Test
    @Config(qualifiers = "en-ldltr-w393dp-h852dp-420dpi")
    fun homeEnglish() {
        open()
        settle()
        picture("home-en")
    }

    @Test
    fun app() {
        open()
        go("app/$YOUTUBE")
        picture("app")
        // It is there from the store, so the patched one goes next to it without being asked to
        compose.onNodeWithText("התקנה לצידה").assertExists()
        assertEquals(Place(separate = true, ownName = "patchwork.$YOUTUBE"), container.placeFor(YOUTUBE, container.setup(YOUTUBE)))
        assertEquals(false, container.placeFor(YOUTUBE, AppSetup(keepInstalled = false)).separate)
        assertEquals(false, container.placeFor("not.installed", AppSetup()).separate)
        assertEquals("21.35.448", container.plan(YOUTUBE).recommendedVersion)
        assertEquals(5, container.plan(YOUTUBE).selected.size)

        compose.onNodeWithText("פאצ'ים (5)").performClick()
        settle()
        picture("app-patches")
        // In Hebrew, with what the source itself calls it a tap away, and found by either
        compose.onNodeWithText("הסתרת פרסומות").performClick()
        settle()
        compose.onNodeWithText("Hide ads").assertExists()
        picture("app-patches-open")
        compose.onNodeWithText("חיפוש פאצ'").performTextInput("hide ad")
        settle()
        compose.onNodeWithText("הסתרת פרסומות").assertExists()
    }

    /** Nobody made patches for this one, so it is read, and patches are made of what was found. */
    @Test
    fun learnedApp() {
        val bank = "com.example.bank"
        val report = AppReport(
            packageName = bank, versionCode = 1, classes = 18_204, methods = 96_310, screens = 41, beyondReach = listOf("Pangle"),
            patches = listOf(
                MadePatch(MadeKind.ADS, "Google AdMob", "Google AdMob", places = 5, examples = listOf("BaseAdView.loadAd")),
                MadePatch(MadeKind.TRACKER, "AppsFlyer", "AppsFlyer", places = 2),
                MadePatch(MadeKind.NAG, Nag.RATE.name, places = 1, examples = listOf("MainActivity.showRateDialog")),
                MadePatch(MadeKind.PERMISSION, PermissionGroup.LOCATION.name, places = 2),
                MadePatch(MadeKind.SCREENSHOTS, places = 1, examples = listOf("BaseActivity.onCreate")),
                MadePatch(MadeKind.SWITCH, "server:new_transfer_screen", "new transfer screen", turnOn = true, places = 1, examples = listOf("Flags.a"))
            )
        )
        File(context.filesDir, "learned").mkdirs()
        File(context.filesDir, "learned/$bank.json").writeText(PatchworkJson.encodeToString(AppReport.serializer(), report))
        open()
        go("app/$bank")
        // Nothing to read yet, but what was learned earlier is still known
        compose.onNodeWithText("האפליקציה נלמדה").assertExists()
        container.choose(ApkFile("/x.apk", bank, "Bank", "5.1", 1))
        settle()
        assertEquals(report, container.learner.of(bank)?.report)
        assertEquals(listOf("ads:Google AdMob", "tracker:AppsFlyer", "nag:RATE"), container.plan(bank).made.filter { it.selected }.map { it.patch.key })
        picture("learned")

        compose.onNodeWithText("פאצ'ים (3)").performClick()
        settle()
        picture("learned-patches")
        compose.onNodeWithText("לאפשר צילומי מסך").performClick()
        settle()
        compose.onNodeWithText("BaseActivity.onCreate", substring = true).assertExists()
        container.editSetup(bank) { it.copy(made = mapOf("screenshots" to true, "nag:RATE" to false)) }
        settle()
        val run = RunPlan(ApkFile("/x.apk", bank, "Bank", "5.1", 1), "Bank", container.setup(bank), container.plan(bank), emptyList())
        assertEquals(listOf("ads:Google AdMob", "tracker:AppsFlyer", "screenshots"), run.sources.single().patches)
        assertEquals(listOf("ads:Google AdMob", "tracker:AppsFlyer"), run.without("screenshots", null).made.map { it.key })
    }

    /** What cannot be read says so, and can be tried again. */
    @Test
    fun unreadableApp() {
        val bank = "com.example.bank"
        val file = File(context.cacheDir, "bad.apk").apply { writeText("no app") }
        open()
        go("app/$bank")
        container.choose(ApkFile(file.path, bank, "Bank", "5.1", 1))
        // The screen itself starts the reading, so the thread it is on may not wait for it
        repeat(10) { if (container.learner.of(bank)?.error == null) settle() }
        settle()
        compose.onNodeWithText("לא הצלחתי לקרוא את האפליקציה").assertExists()
        compose.onNodeWithText("ניסיון נוסף").assertExists()
        assertEquals(0, container.plan(bank).patchCount)
    }

    @Test
    fun icon() {
        open()
        go("app/$YOUTUBE")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("תמונה שלי"))
        settle()
        assertEquals(IconChoice.ORIGINAL, container.plan(YOUTUBE).iconFor(container.setup(YOUTUBE)))

        // A blue square with a white dot, as a photo without a transparent edge
        val picked = Bitmap.createBitmap(300, 200, Bitmap.Config.ARGB_8888).apply {
            eraseColor(0xFF1565C0.toInt())
            Canvas(this).drawCircle(150f, 100f, 60f, Paint().apply { color = 0xFFFFFFFF.toInt() })
        }
        val made = IconMaker.iconFrom(picked)
        assertEquals(432, made.width)
        assertEquals(0xFF1565C0.toInt(), made.getPixel(2, 2))
        assertEquals(0xFFFFFFFF.toInt(), made.getPixel(216, 216))
        // One with a transparent edge is not cut
        picked.setPixel(0, 0, 0)
        assertEquals(0xFFFFFFFF.toInt(), IconMaker.iconFrom(picked).getPixel(2, 2))

        val file = File(context.filesDir, "icon.png")
        file.outputStream().use { made.compress(Bitmap.CompressFormat.PNG, 100, it) }
        container.editSetup(YOUTUBE) { it.copy(icon = IconChoice.CUSTOM, iconFile = file.path) }
        settle()
        picture("app-icon")
    }

    @Test
    fun appWithBetterSource() {
        open(ThemeMode.DARK)
        go("app/org.telegram.messenger")
        picture("app-suggestion-dark")
    }

    @Test
    fun popups() {
        open()
        go("popups")
        picture("popups")
        go("popup/a")
        picture("popup-editor")
        compose.onNodeWithText("ימים האלה", substring = true).performScrollTo()
        settle()
        picture("popup-rules")
    }

    @Test
    fun popupByCode() {
        open()
        go("popup/a")
        compose.onNodeWithText("קוד").performClick()
        settle()
        picture("popup-code")
        fun code() = container.popups.value.popups.first { it.popup.id == "a" }.popup.html
        assertTrue("ברוכים הבאים" in code() && "#2A7561" in code(), "The code does not start out as the popup")

        // The answer of a chat goes in with whatever it says around the code
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("", "הנה:\n```html\n<html><body>שלי</body></html>\n```\nבהצלחה!"))
        compose.onNodeWithText("הדבקה").performClick()
        settle()
        assertEquals("<html><body>שלי</body></html>", code())
        // The ready-made one is still what it was
        compose.onNodeWithText("עורך מוכן").performClick()
        settle()
        assertEquals("ברוכים הבאים", container.popups.value.popups.first { it.popup.id == "a" }.popup.title)
        compose.onNodeWithText("כותרת").assertExists()
    }

    @Test
    fun sources() {
        open()
        go("sources")
        picture("sources")
        go("source/${SourceRepository.OFFICIAL.id}")
        picture("source")
        go("catalog")
        picture("catalog")
    }

    @Test
    fun running() {
        val plan = RunPlan(ApkFile("/x.apk", YOUTUBE, "YouTube", "21.35.448", 1), "YouTube", container.setup(YOUTUBE), container.plan(YOUTUBE), listOf(welcome))
        val state = RunState(
            "1", plan, Stage.PATCH, detail = "SponsorBlock", patchesDone = 2, patchesTotal = 5, usedMb = 612, maxMb = 1536,
            log = listOf("Engine ready: heap 1536 MB", "── load", "✓ Hide ads  · Morphe")
        )
        container.runner.show(state)
        open()
        go("run")
        picture("run")
        container.runner.show(state.copy(finished = entry("1", RunResult.SUCCESS)))
        settle()
        picture("run-done")
        container.runner.show(state.copy(
            finished = entry("2", RunResult.FAILED),
            failedPatch = io.github.davidggjg.patchwork.engine.EngineEvent.Failed("No match", "", "SponsorBlock", "Morphe")
        ))
        settle()
        picture("run-failed")
        assertTrue("SponsorBlock" !in plan.without("SponsorBlock", "Morphe").sources.single().patches)
    }

    @Test
    fun history() {
        open()
        go("history")
        picture("history")
        go("history/1")
        picture("history-entry")
    }

    @Test
    fun settings() {
        open()
        go("settings")
        picture("settings")
        go("about")
        picture("about")
    }

    @Test
    fun welcome() {
        container.settings.update { it.copy(onboarded = false) }
        open()
        settle()
        picture("welcome")
        repeat(2) { page ->
            compose.onNodeWithText("הבא").performClick()
            settle()
            picture("welcome-${page + 2}")
        }
    }
}
