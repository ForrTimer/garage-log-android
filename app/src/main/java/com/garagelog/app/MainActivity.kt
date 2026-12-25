package com.garagelog.app

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.garagelog.app.data.prefs.ThemeMode
import com.garagelog.app.ui.GarageLogApp
import com.garagelog.app.ui.GarageLogViewModel
import com.garagelog.app.ui.SubScreen
import com.garagelog.app.ui.components.LocalAppPrefs
import com.garagelog.app.ui.theme.GarageLogTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {
    private val shell: GarageLogViewModel by viewModels { GarageLogViewModel.Factory }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Must be called before super.onCreate() / setContent.
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)

        // Hold the splash only while the first Room read is in flight, so the app
        // never sits on a branded screen longer than it needs to.
        var ready = false
        splash.setKeepOnScreenCondition { !ready }

        // Only on a genuine launch: a recreated activity, or one reopened from Recents, still
        // carries the notification's intent and would keep jumping back to that answer.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromRecents) openAnswer(intent)

        enableEdgeToEdge()
        val app = application as GarageLogApplication
        setContent {
            GarageLogRoot(app, onReady = { ready = true })
        }
    }

    /** A notification tapped while the app is already running. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openAnswer(intent)
    }

    private fun openAnswer(intent: Intent) {
        val vehicleId = intent.getStringExtra(EXTRA_VEHICLE_ID)
        val issueId = intent.getStringExtra(EXTRA_ISSUE_ID)
        when {
            vehicleId != null -> shell.openWhenReady(SubScreen.Chat(vehicleId, issueId))
            issueId != null -> shell.openWhenReady(SubScreen.Diagnosis(issueId))
        }
    }

    companion object {
        private const val EXTRA_VEHICLE_ID = "com.garagelog.app.VEHICLE_ID"
        private const val EXTRA_ISSUE_ID = "com.garagelog.app.ISSUE_ID"

        /** Opens the app on [issueId]'s diagnosis. */
        fun diagnosisIntent(context: Context, issueId: String): Intent =
            answerIntent(context).putExtra(EXTRA_ISSUE_ID, issueId)

        /** Opens the app on [vehicleId]'s chat, or the follow-up thread on [issueId]. */
        fun chatIntent(context: Context, vehicleId: String, issueId: String?): Intent =
            answerIntent(context).putExtra(EXTRA_VEHICLE_ID, vehicleId).putExtra(EXTRA_ISSUE_ID, issueId)

        // SINGLE_TOP hands the intent to the running activity instead of rebuilding it, which
        // would throw away whatever is open there.
        private fun answerIntent(context: Context) = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }
}

@Composable
private fun GarageLogRoot(app: GarageLogApplication, onReady: () -> Unit) {
    val viewModel: GarageLogViewModel = viewModel(factory = GarageLogViewModel.Factory)
    // Wait for the real first Room read (not just the next frame) before dismissing the splash,
    // plus a small floor so its 1000ms icon animation actually gets to play instead of the
    // splash vanishing on a fast local DB before it's had a chance to show.
    LaunchedEffect(Unit) {
        delay(900)
        viewModel.isDataLoaded.first { it }
        // On a fresh install, also wait for the sample vehicles, so Home doesn't flash empty first.
        viewModel.onboarding.first { it.ready }
        onReady()
    }
    val appPrefs by viewModel.appPrefs.collectAsStateWithLifecycle()
    val dark = when (appPrefs.theme) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    // The status and navigation bar icons follow the app's theme, not just the phone's.
    val activity = LocalActivity.current as? ComponentActivity
    LaunchedEffect(activity, dark) {
        val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
        activity?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }
    CompositionLocalProvider(LocalAppPrefs provides appPrefs) {
        GarageLogTheme(darkTheme = dark) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                GarageLogApp(shell = viewModel)
            }
        }
    }
}
