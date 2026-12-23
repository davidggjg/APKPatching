package io.github.davidggjg.patchwork

import io.github.davidggjg.patchwork.data.AppSetup
import io.github.davidggjg.patchwork.data.Catalog
import io.github.davidggjg.patchwork.data.CatalogApp
import io.github.davidggjg.patchwork.data.CatalogSource
import io.github.davidggjg.patchwork.data.LoadedSource
import io.github.davidggjg.patchwork.data.Planner
import io.github.davidggjg.patchwork.data.RankedSource
import io.github.davidggjg.patchwork.data.Source
import io.github.davidggjg.patchwork.engine.AppSupport
import io.github.davidggjg.patchwork.engine.BundleInfo
import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.engine.PatchInfo
import io.github.davidggjg.patchwork.engine.VersionSupport
import io.github.davidggjg.patchwork.net.SourceAddress
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val APP = "com.example.app"

class PlannerTest {
    private fun patch(name: String, vararg versions: String, enabled: Boolean = true, minSdk: Int? = null) =
        PatchInfo(name, enabled = enabled, apps = listOf(AppSupport(APP, versions = versions.map { VersionSupport(it, minSdk = minSdk) })))

    private fun source(id: String, vararg patches: PatchInfo) =
        LoadedSource(Source(id, "https://github.com/x/$id", id, version = "1"), BundleInfo(patches = patches.toList()))

    private fun plan(setup: AppSetup, vararg sources: LoadedSource, catalog: Catalog = Catalog(), sdk: Int = 35) =
        Planner.plan(APP, setup, sources.toList(), catalog, sdk)

    @Test
    fun `the source the catalog ranks first is used on its own`() {
        val catalog = Catalog(
            sources = listOf(CatalogSource("https://github.com/x/big", "big"), CatalogSource("https://github.com/X/Best", "best")),
            apps = listOf(CatalogApp(APP, "App", sources = listOf(RankedSource(1, 1), RankedSource(0, 3))))
        )
        val big = source("big", patch("a"), patch("b"), patch("c"))
        val plan = plan(AppSetup(), big, source("best", patch("d")), catalog = catalog)
        assertEquals("best", plan.sources.single { it.active }.loaded.source.id)
        assertEquals(listOf("d"), plan.selected.map { it.info.name })
        // Without the catalog, more patches win
        assertEquals("big", plan(AppSetup(), big, source("best", patch("d"))).sources.single { it.active }.loaded.source.id)
    }

    @Test
    fun `sources can be mixed and patches switched one by one`() {
        val setup = AppSetup(sources = setOf("one", "two"), patches = mapOf("one" to mapOf("a" to false), "two" to mapOf("off" to true)))
        val plan = plan(setup, source("one", patch("a"), patch("b")), source("two", patch("off", enabled = false)))
        assertEquals(setOf("b", "off"), plan.selected.mapTo(HashSet()) { it.info.name })
    }

    @Test
    fun `the icon stays the original one unless a patch was picked to change it`() {
        val source = source("one", patch("Custom branding"), patch("Custom launcher icon", enabled = false))
        val untouched = AppSetup()
        assertEquals(IconChoice.ORIGINAL, plan(untouched, source).iconFor(untouched))
        val picked = AppSetup(patches = mapOf("one" to mapOf("Custom launcher icon" to true)))
        assertEquals(IconChoice.PATCHES, plan(picked, source).iconFor(picked))
        val decided = picked.copy(icon = IconChoice.ORIGINAL)
        assertEquals(IconChoice.ORIGINAL, plan(decided, source).iconFor(decided))
    }

    @Test
    fun `patches for any app wait to be asked for`() {
        val plan = plan(AppSetup(), source("one", patch("a"), PatchInfo("anywhere", enabled = true)))
        assertEquals(listOf("a"), plan.selected.map { it.info.name })
    }

    @Test
    fun `the version most patches support comes first, then the newest`() {
        val plan = plan(AppSetup(), source("one", patch("a", "9.9.1", "9.10.0", "10.0"), patch("b", "9.9.1", "9.10.0"), patch("any version")))
        assertEquals(listOf("9.10.0", "9.9.1", "10.0"), plan.versions.map { it.version })
        assertTrue(plan.supports("9.9.1"))
        assertFalse(plan.supports("10.0"))
        assertFalse(plan.supports("8"))
    }

    @Test
    fun `versions too new for the device are not offered`() {
        val app = AppSupport(APP, versions = listOf(VersionSupport("2", minSdk = 33), VersionSupport("1", minSdk = 24)))
        assertEquals("1", plan(AppSetup(), source("one", PatchInfo("a", apps = listOf(app))), sdk = 29).recommendedVersion)
    }

    @Test
    fun `without limits any version is fine`() {
        val plan = plan(AppSetup(), source("one", patch("a")))
        assertNull(plan.recommendedVersion)
        assertTrue(plan.supports("whatever"))
    }

    @Test
    fun `addresses of sources are understood in all their forms`() {
        for (text in listOf("https://github.com/Owner/repo", "github.com/Owner/repo/", "https://github.com/Owner/repo/releases/latest", "https://github.com/Owner/repo.git")) {
            val address = SourceAddress.parse(text)
            assertEquals("https://github.com/Owner/repo", address.url, text)
            assertFalse(address.isDirect, text)
        }
        assertTrue(SourceAddress.parse("https://github.com/o/r/releases/download/v1/patches-1.mpp").isDirect)
        assertFailsWith<IllegalArgumentException> { SourceAddress.parse("http://github.com/o/r") }
        assertFailsWith<IllegalArgumentException> { SourceAddress.parse("hello") }
    }

    @Test
    fun `packages the catalog leaves out are not listed`() {
        val catalog = Catalog(excluded = listOf("com\\.example\\..*"))
        assertEquals(listOf(false, false, true), listOf("com.example.app", "COM.Example.b", "org.example.app").map(catalog::isListed))
    }
}
