package io.github.davidggjg.patchwork.e2e

import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.regex.Pattern

private const val APP = "io.github.davidggjg.patchwork"
private const val TARGET = "org.quantumbadger.redreader"

// The first name of ours is taken: run-on-emulator.sh installs an app that has it, signed by another key
private const val PATCHED = "patchwork2.$TARGET"

private const val NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"

// One version of it, so what somebody else releases next cannot fail this
private const val SOURCE = "https://github.com/hxreborn/morphe-patches/releases/download/v1.110.0/patches-1.110.0.mpp"

/**
 * The whole way a user goes, on a real Android: write a popup, add a source, patch an installed app,
 * install it next to the original, see the popup in it, patch it again and update it, and then have it read
 * and patched with what came out of that. Nothing
 * that was installed is removed or changed along the way.
 *
 * Expects RedReader to be installed (tools/fetch-test-data.sh has it) and the device to speak English.
 */
@RunWith(AndroidJUnit4::class)
class JourneyTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val packages = InstrumentationRegistry.getInstrumentation().context.packageManager
    private var pictures = 0

    @Before
    fun prepare() {
        assumeTrue("RedReader is not installed", certificate(TARGET) != null)
        device.wakeUp()
        device.executeShellCommand("appops set $APP REQUEST_INSTALL_PACKAGES allow")
        device.executeShellCommand("pm grant $APP android.permission.POST_NOTIFICATIONS")
        device.executeShellCommand("am start -W -n $APP/.MainActivity")
    }

    @Test
    fun patchInstallAndUpdate() = try {
        val original = certificate(TARGET)

        picture("welcome")
        tap("Skip")
        tap("Start")
        see("On this phone", "the home screen")
        picture("home")

        // A popup for every app
        tap("Popups")
        tap("New popup")
        tap("Welcome")
        see("Saved as you go", "the popup editor")
        tap("Preview")
        see("Let's start", "the preview of the popup")
        picture("popup-preview")
        tap("Let's start")
        scrollTo("In every app").click()
        picture("popup-everywhere")
        device.pressBack()

        // A source by its address
        tap("Sources")
        tap(By.desc("Add a source"), "the button for adding a source")
        find(By.clazz("android.widget.EditText"), "the address field").text = SOURCE
        tap("Add")
        find(By.text(Pattern.compile("\\d+ patches · .*[1-9].*")), "a downloaded source", 120_000)
        picture("sources")

        // Patch the installed app
        tap("Apps")
        scrollTo("RedReader").click()
        see("Overview", "the app screen")
        SystemClock.sleep(1500)
        picture("app")
        find(By.text(Pattern.compile("Patches \\([1-9]\\d*\\)")), "patches chosen on their own", 120_000).click()
        SystemClock.sleep(1000)
        picture("app-patches")
        run("patching")
        picture("done")

        // The original has another signature, and stays where it is
        tap("Install")
        tapInstaller("(?i)install", "the question whether to install")
        find(By.text("Open").pkg(APP), "the installed app", 120_000)
        assertEquals("The original was touched", original, certificate(TARGET))
        val own = certificate(PATCHED)
        assertNotNull("Not installed under a name of ours", own)
        assertNotEquals("Still signed by its maker", original, own)
        picture("installed")

        tap("Open")
        find(By.text("This version was prepared for you. Enjoy!").pkg(PATCHED), "the popup in the patched app", 60_000)
        picture("popup-in-app")
        tap("Let's start")

        // Patching again keeps the signature, so this time it is an update
        device.executeShellCommand("am start -W -n $APP/.MainActivity --es route home")
        see("Your patched apps", "the patched app at home")
        picture("home-patched")
        tap("RedReader")
        see("Overview", "the app screen")
        SystemClock.sleep(1500)
        run("patching again")
        tap("Install")
        findOrNull(installer("(?i)install|update"), 15_000)?.click() // Android 12 and later do not even ask
        find(By.text("Open").pkg(APP), "the updated app", 120_000)
        assertEquals("The signature changed", own, certificate(PATCHED))
        assertEquals("The original was touched", original, certificate(TARGET))

        // Patches made of what is in the app itself, all of them at once
        device.executeShellCommand("am start -W -n $APP/.MainActivity --es route home")
        tap("RedReader")
        see("Overview", "the app screen")
        SystemClock.sleep(1500)
        scrollTo("Learn the app").click()
        scrollTo("Go through the patches", 60_000)
        picture("learned")
        scrollTo("Go through the patches").click()
        see("Made for this app", "the patches that were made")
        tap("Select")
        tap("All")
        see("Allow screenshots", "the patch for screenshots")
        SystemClock.sleep(1000)
        picture("learned-patches")
        assertTrue("There was nothing to refuse", NOTIFICATIONS in permissions(PATCHED))
        run("patching with what was learned")
        tap("Install")
        findOrNull(installer("(?i)install|update"), 15_000)?.click()
        find(By.text("Open").pkg(APP), "the app with the patches made for it", 120_000)
        assertFalse("It can still ask to notify", NOTIFICATIONS in permissions(PATCHED))
        tap("Open")
        assertTrue("The app with the patches made for it does not start", device.wait(Until.hasObject(By.pkg(PATCHED).depth(0)), 30_000))
        SystemClock.sleep(4000)
        picture("learned-in-app")
        assertTrue("The app with the patches made for it closed again", device.hasObject(By.pkg(PATCHED).depth(0)))

        device.executeShellCommand("am start -W -n $APP/.MainActivity --es route home")
        tap("History")
        SystemClock.sleep(1000)
        picture("history")
    } catch (e: Throwable) {
        picture("failure")
        File(folder, "failure.xml").outputStream().use { device.dumpWindowHierarchy(it) }
        throw e
    }

    private fun run(what: String) {
        tap("Patch")
        SystemClock.sleep(4000)
        picture("running")
        val end = find(By.text(Pattern.compile("RedReader is ready|It did not work out|A patch did not fit")), "the end of $what", 600_000)
        if (end.text != "RedReader is ready") {
            device.findObject(By.text("Show"))?.click()
            SystemClock.sleep(500)
            throw AssertionError("${end.text}: " + device.findObjects(By.pkg(APP)).mapNotNull { it.text }.joinToString("\n"))
        }
    }

    private fun installer(text: String): BySelector =
        By.pkg(Pattern.compile(".*(packageinstaller|permissioncontroller).*")).text(Pattern.compile(text)).clickable(true)

    private fun tapInstaller(text: String, what: String) = tap(installer(text), what)

    private fun find(selector: BySelector, what: String, timeout: Long = 30_000): UiObject2 =
        findOrNull(selector, timeout) ?: throw AssertionError("Not on screen: $what")

    private fun findOrNull(selector: BySelector, timeout: Long): UiObject2? = device.wait(Until.findObject(selector), timeout)

    private fun see(text: String, what: String) = find(By.text(text), what)

    private fun tap(text: String) = tap(By.text(text), "\"$text\"")

    private fun tap(selector: BySelector, what: String) {
        find(selector, what)
        SystemClock.sleep(400) // Lets it come to rest, as a list that still moves swallows the tap
        find(selector, what).click()
        device.waitForIdle(2000)
    }

    /** @param patience How long it may take to appear where the screen is now, before it is looked for further down. */
    private fun scrollTo(text: String, patience: Long = 0): UiObject2 {
        if (patience > 0) device.wait(Until.hasObject(By.text(text)), patience)
        repeat(15) {
            device.findObject(By.text(text))?.let { found ->
                // Not behind the bar at the bottom
                if (found.visibleCenter.y < device.displayHeight * .8) return found
            }
            device.findObjects(By.scrollable(true)).maxByOrNull { it.visibleBounds.height() }?.scroll(Direction.DOWN, .5f)
            SystemClock.sleep(500)
        }
        return find(By.text(text), "\"$text\"", 1000)
    }

    @Suppress("DEPRECATION")
    private fun certificate(packageName: String): Int? = try {
        packages.getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures?.firstOrNull()?.hashCode()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun permissions(packageName: String): List<String> =
        packages.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS).requestedPermissions?.toList().orEmpty()

    private val folder = File(
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?: InstrumentationRegistry.getInstrumentation().context.getExternalFilesDir(null)!!.path
    ).apply { mkdirs() }

    private fun picture(name: String) {
        val file = File(folder, "%02d-%s.png".format(++pictures, name))
        if (!device.takeScreenshot(file)) Log.w("Journey", "No picture of $name")
    }
}
