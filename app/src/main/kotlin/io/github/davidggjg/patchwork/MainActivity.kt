package io.github.davidggjg.patchwork

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import io.github.davidggjg.patchwork.ui.PatchworkTheme
import io.github.davidggjg.patchwork.ui.PatchworkUi
import io.github.davidggjg.patchwork.ui.isDark
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {
    private val container get() = (application as PatchworkApp).container

    /** Where a notification or another app wants to go. Set back to null once it was followed. */
    private val route = MutableStateFlow<String?>(null)
    private val document = MutableStateFlow<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // A recreated activity comes with the intent it was once started with
        if (savedInstanceState == null) follow(intent)
        setContent {
            val settings by container.settings.flow.collectAsStateWithLifecycle()
            val dark = isDark(settings.theme)
            DisposableEffect(dark) {
                val style = SystemBarStyle.auto(0, 0) { dark }
                enableEdgeToEdge(style, style)
                onDispose {}
            }
            PatchworkTheme(settings.theme, settings.wallpaperColors) {
                PatchworkUi(container, route, document)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    override fun onStart() {
        super.onStart()
        isInFront = true
        // Apps come and go while this one is not looking
        lifecycleScope.launch { container.directory.refreshInstalled() }
    }

    override fun onStop() {
        isInFront = false
        super.onStop()
    }

    private fun follow(intent: Intent) {
        intent.getStringExtra(EXTRA_ROUTE)?.takeIf { it in ROUTES }?.let { route.value = it }
        when (intent.action) {
            Intent.ACTION_VIEW -> document.value = intent.data
            Intent.ACTION_SEND -> document.value = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        }
    }

    companion object {
        const val EXTRA_ROUTE = "route"

        /** The activity is exported, so only places that are safe to be sent to are followed. */
        private val ROUTES = setOf("home", "run")

        @Volatile
        var isInFront = false
            private set
    }
}
