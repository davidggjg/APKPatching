package io.github.davidggjg.patchwork.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import io.github.davidggjg.patchwork.Container
import io.github.davidggjg.patchwork.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What every screen can reach. */
class Ui(val container: Container, val nav: NavController, private val snackbar: SnackbarHostState, private val scope: CoroutineScope) {
    fun go(route: String) = nav.navigate(route) { launchSingleTop = true }

    // A quick second tap on "back" must not leave an empty screen behind
    fun back() {
        if (nav.previousBackStackEntry != null) nav.popBackStack()
    }

    fun openApp(packageName: String) = go("app/${Uri.encode(packageName)}")

    fun say(text: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(text)
        }
    }
}

val LocalUi = staticCompositionLocalOf<Ui> { error("No UI around") }

private enum class Tab(val route: String, val label: Int, val icon: ImageVector, val selectedIcon: ImageVector) {
    HOME("home", R.string.tab_apps, Icons.Outlined.Apps, Icons.Rounded.Apps),
    POPUPS("popups", R.string.tab_popups, Icons.Outlined.ChatBubbleOutline, Icons.Rounded.ChatBubble),
    SOURCES("sources", R.string.tab_sources, Icons.Outlined.Extension, Icons.Rounded.Extension),
    HISTORY("history", R.string.tab_history, Icons.Outlined.History, Icons.Rounded.History)
}

@Composable
fun PatchworkUi(container: Container, route: MutableStateFlow<String?>, document: MutableStateFlow<Uri?>) {
    val nav = rememberNavController()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val ui = remember(nav) { Ui(container, nav, snackbar, scope) }
    val settings by container.settings.flow.collectAsStateWithLifecycle()
    // Finishing the introduction is a navigation of its own, so the start stays what it was
    val start = remember { if (settings.onboarded) "home" else "welcome" }

    val wantedRoute by route.collectAsStateWithLifecycle()
    LaunchedEffect(wantedRoute) {
        val wanted = wantedRoute ?: return@LaunchedEffect
        route.value = null
        if (settings.onboarded) ui.go(wanted)
    }
    val wantedDocument by document.collectAsStateWithLifecycle()
    LaunchedEffect(wantedDocument) {
        val uri = wantedDocument ?: return@LaunchedEffect
        document.value = null
        ui.say(context.getString(R.string.reading_file))
        scope.launch {
            try {
                val apk = container.apks.takeDocument(uri)
                container.choose(apk)
                ui.say(context.getString(R.string.file_ready, apk.label, apk.version))
                ui.openApp(apk.packageName)
            } catch (e: Exception) {
                ui.say(e.message ?: e.toString())
            }
        }
    }

    CompositionLocalProvider(LocalUi provides ui) {
        val current = nav.currentBackStackEntryAsState().value?.destination?.route
        val tab = Tab.entries.firstOrNull { it.route == current }
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0),
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                AnimatedVisibility(tab != null, enter = fadeIn(), exit = fadeOut()) {
                    NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        Tab.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == tab,
                                onClick = {
                                    nav.navigate(item.route) {
                                        popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                        launchSingleTop = true
                                        restoreState = true
                                    }
                                },
                                icon = { Icon(if (item == tab) item.selectedIcon else item.icon, null) },
                                label = { Text(stringResource(item.label)) },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface
                                )
                            )
                        }
                    }
                }
            }
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
                NavHost(nav, start, enterTransition = { fadeIn() }, exitTransition = { fadeOut() }) {
                    composable("welcome") { WelcomeScreen() }
                    composable("home") { HomeScreen() }
                    composable("popups") { PopupsScreen() }
                    composable("sources") { SourcesScreen() }
                    composable("history") { HistoryScreen() }
                    composable("app/{package}") { AppScreen(it.arguments?.getString("package").orEmpty()) }
                    composable("get/{package}?version={version}") {
                        GetApkScreen(it.arguments?.getString("package").orEmpty(), it.arguments?.getString("version"))
                    }
                    composable("run") { RunScreen() }
                    composable("popup/{id}") { PopupScreen(it.arguments?.getString("id").orEmpty()) }
                    composable("source/{id}") { SourceScreen(it.arguments?.getString("id").orEmpty()) }
                    composable("catalog") { CatalogScreen() }
                    composable("history/{id}") { HistoryEntryScreen(it.arguments?.getString("id").orEmpty()) }
                    composable("settings") { SettingsScreen() }
                    composable("about") { AboutScreen() }
                }
            }
        }
    }
}
