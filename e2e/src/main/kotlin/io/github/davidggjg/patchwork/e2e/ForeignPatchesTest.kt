package io.github.davidggjg.patchwork.e2e

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.io.File
import java.util.regex.Pattern
import kotlin.math.abs
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** What ForeignPatchesTest of the engine patches and names: RedReader with our popup and a patch that nags. */
private const val PATCHED = "patchwork.org.quantumbadger.redreader"

@RunWith(AndroidJUnit4::class)
class ForeignPatchesTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val folder = File(
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")
            ?: InstrumentationRegistry.getInstrumentation().context.getExternalFilesDir(null)!!.path
    ).apply { mkdirs() }

    @Test
    fun onlyOurPopupOpens() = try {
        device.wakeUp()
        val launcher = InstrumentationRegistry.getInstrumentation().context.packageManager.getLaunchIntentForPackage(PATCHED)
        assertNotNull("The app is not installed under our name", launcher)
        device.executeShellCommand("am start -W -n ${launcher!!.component!!.flattenToString()}")

        assertNotNull("Our own popup did not open", device.wait(Until.findObject(By.text("The only one to open")), 30_000))
        assertNull("A patch opened a dialog", device.wait(Until.findObject(By.text(Pattern.compile("Nag .*"))), 4000))
        picture("foreign-popup")
        device.findObject(By.text("Fine")).click()

        // The next one is a page of code, which draws itself and closes itself
        assertNotNull("The popup made of code did not open", device.wait(Until.findObject(By.text("Made of code")), 30_000))
        SystemClock.sleep(2000)
        picture("foreign-code")
        val button = device.findObject(By.text("Lovely"))
        val screen = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        val bounds = button.visibleBounds
        device.executeShellCommand("dumpsys window windows").let { File(folder, "windows.txt").writeText(it) }
        assertColor("The button of the code", 0x2B4373, screen, bounds.left + bounds.width() / 6, bounds.centerY())
        // The code asks for 60 % of black over the #333333 of the app, and for nothing else to darken it
        assertColor("What is behind the code", 0x141414, screen, 20, screen.height / 2)
        button.click()
        assertTrue("The code cannot close its popup", device.wait(Until.gone(By.text("Made of code")), 10_000))
        assertNull("A patch opened a dialog afterwards", device.wait(Until.findObject(By.text(Pattern.compile("Nag .*"))), 4000))
        picture("foreign-quiet")

        // What the user asks for still opens, even if it takes a moment
        device.wait(Until.findObject(By.text(Pattern.compile("(?i)patch settings"))), 5000).click()
        assertNotNull("The settings of the patch are dead", device.wait(Until.findObject(By.text("Choice in the settings")), 10_000))
        picture("foreign-settings")
    } catch (e: Throwable) {
        picture("foreign-failure")
        throw e
    }

    private fun assertColor(what: String, wanted: Int, screen: Bitmap, x: Int, y: Int) {
        val found = screen.getPixel(x, y)
        val isClose = listOf(16, 8, 0).all { abs((wanted shr it and 0xFF) - (found shr it and 0xFF)) <= 5 }
        assertTrue("$what is #%06X instead of #%06X".format(found and 0xFFFFFF, wanted), isClose)
    }

    private fun picture(name: String) {
        device.takeScreenshot(File(folder, "$name.png"))
    }
}
