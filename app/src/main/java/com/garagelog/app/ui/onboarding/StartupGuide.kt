package com.garagelog.app.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Settings
import com.garagelog.app.ui.components.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.garagelog.app.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.garagelog.app.ui.components.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.garagelog.app.data.ai.ASSISTANT_NAME
import com.garagelog.app.data.onboarding.Tip
import com.garagelog.app.ui.components.ConfirmDialog
import com.garagelog.app.ui.components.GarageCard
import com.garagelog.app.ui.theme.garageColors
import kotlinx.coroutines.launch

private data class IntroCard(val icon: ImageVector, val title: String, val body: String)

private val introCards = listOf(
    IntroCard(
        Icons.Filled.DirectionsCar,
        "Welcome to Garage Log",
        "Keep every vehicle's maintenance, fuel, repairs, and issues in one place.\n\n" +
            "We've added two sample vehicles so you can look around. When you're ready, " +
            "remove them from Home and add your own.",
    ),
    IntroCard(
        Icons.Filled.Home,
        "Home: every vehicle at a glance",
        "Each card shows a vehicle's mileage, open issues, recent costs, and what's due next.\n\n" +
            "Tap \"Update mileage\" after a drive or \"Add fueling\" at the pump. " +
            "Tap anything that's due to go straight to it.",
    ),
    IntroCard(
        Icons.AutoMirrored.Filled.MenuBook,
        "Log: a record of all your work",
        "Log fill-ups, mileage, service, repairs, and upgrades, along with their costs, parts, and " +
            "photos.\n\nLink a service to a maintenance item, and its next due date updates for you. " +
            "Fill the tank each time, and the app works out your mpg.",
    ),
    IntroCard(
        Icons.Filled.Build,
        "Maintenance: know what's next",
        "Open Maintenance from the menu at the top left. Set how often each job is due, by miles, " +
            "months, or both, and the app counts down to it.\n\nNot sure how to do a job? Tap its " +
            "video icon to find a how-to.",
    ),
    IntroCard(
        Icons.Filled.AutoAwesome,
        "Issues: get help from $ASSISTANT_NAME",
        "Write down problems as they come up, and mark the safety-critical ones so they stand out.\n\n" +
            "$ASSISTANT_NAME, your built-in assistant, can use your records to diagnose an issue or " +
            "answer a question. To start using $ASSISTANT_NAME, set up a shared garage in Settings.",
    ),
    IntroCard(
        Icons.AutoMirrored.Filled.ShowChart,
        "Trends: see what it costs",
        "Chart your costs, mileage, and mpg over time. Selling a vehicle? Export its history as a " +
            "PDF for the buyer.",
    ),
    IntroCard(
        Icons.Filled.Settings,
        "Settings: make it yours",
        "Sign in to back up your records and share a garage with family.\n\nYou can also set a " +
            "mileage reminder, choose a light or dark theme, and turn vibration and sounds on or off. " +
            "To see this guide again, look under Help and about.",
    ),
)

/**
 * The intro cards: a full-screen swipeable set shown once on a fresh install, and again from
 * Settings → Help and about. Skipping, finishing or Back all count as seen.
 */
@Composable
fun IntroCards(onDone: () -> Unit) {
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false),
    ) {
        BackHandler(onBack = onDone)
        // A dialog has its own window, which doesn't pick up the app's status bar style.
        val view = LocalView.current
        val lightBackground = MaterialTheme.colorScheme.background.luminance() > 0.5f
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                WindowCompat.getInsetsController(window, view).apply {
                    isAppearanceLightStatusBars = lightBackground
                    isAppearanceLightNavigationBars = lightBackground
                }
            }
        }
        val pagerState = rememberPagerState { introCards.size }
        val scope = rememberCoroutineScope()
        val last = pagerState.currentPage == introCards.lastIndex
        Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.End) {
                    // Hidden rather than removed on the last card, so the page doesn't jump up.
                    TextButton(onClick = onDone, enabled = !last, modifier = Modifier.alpha(if (last) 0f else 1f)) { Text("Skip") }
                }
                HorizontalPager(state = pagerState, modifier = Modifier.weight(1f)) { page ->
                    IntroPage(introCards[page])
                }
                PageDots(count = introCards.size, current = pagerState.currentPage)
                Button(
                    onClick = { if (last) onDone() else scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
                ) { Text(if (last) "Get started" else "Next") }
            }
        }
    }
}

@Composable
private fun IntroPage(card: IntroCard) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(112.dp).background(garageColors.chrome, RoundedCornerShape(24.dp)),
        ) {
            Icon(card.icon, contentDescription = null, tint = garageColors.info, modifier = Modifier.size(56.dp))
        }
        Spacer(Modifier.height(32.dp))
        Text(card.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Text(
            card.body,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PageDots(count: Int, current: Int) {
    Row(horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
        repeat(count) { index ->
            Box(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .size(width = if (index == current) 20.dp else 8.dp, height = 8.dp)
                    .background(if (index == current) garageColors.info else garageColors.chromeEdge, CircleShape),
            )
        }
    }
}

/** What each screen's first-time tip says. Short: it sits above the screen's own content. */
fun Tip.text(): String = when (this) {
    Tip.Home -> "Tap a vehicle's picture to add a photo. \"Show vehicle details\" holds its specs, Edit and the PDF report. Swipe left and right to move between tabs."
    Tip.Log -> "Tap + to log a fill-up, mileage reading, service, repair or upgrade. Search, or pick a vehicle at the top to narrow the list. Swipe an entry left to delete it."
    Tip.Issues -> "Tap + to note a problem. Mark it safety-critical so it stands out on Home. The sparkle icon on an issue has $ASSISTANT_NAME diagnose it."
    Tip.Trends -> "Charts fill in as you log fill-ups and services. Pick a vehicle at the top for its own charts and the Export report button."
    Tip.Maintenance -> "\"Mark done today\" resets an item's countdown. Logging the service and linking it to the item does the same, and keeps the cost. The video icon finds a how-to for that job."
    Tip.Vehicles -> "Add, edit and reorder vehicles here. Deleting one removes its log, issues and schedule too."
    Tip.AskBob -> "Ask about this vehicle: what's due, what a noise might be, what oil it takes. $ASSISTANT_NAME reads its records and starts with a short summary."
    Tip.Diagnosis -> "$ASSISTANT_NAME reads the issue and the vehicle's history, then researches likely causes. More detail in the issue gives a better answer."
}

/** A screen's one-time tip, above its content until "Got it". */
@Composable
fun FirstTimeTip(
    tip: Tip,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GarageCard(
        accentColor = garageColors.info,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Lightbulb, contentDescription = null, tint = garageColors.info, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(tip.text(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
        TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Got it") }
    }
}

/** On Home while the sample vehicles are loaded: what they are, and the way to clear them. */
@Composable
fun SampleDataBanner(onRemove: () -> Unit, modifier: Modifier = Modifier) {
    var confirm by remember { mutableStateOf(false) }
    GarageCard(accentColor = garageColors.warn, modifier = modifier) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Science, contentDescription = null, tint = garageColors.warn, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "Sample truck and Sample car are made-up examples. Look around, then remove them and add your own.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
            Text("Remove sample data")
        }
    }
    if (confirm) {
        ConfirmDialog(
            title = "Remove sample data?",
            message = "Deletes the two sample vehicles and everything logged on them. Your own vehicles aren't touched. You can add them back in Settings.",
            confirmLabel = "Remove",
            onConfirm = onRemove,
            onDismiss = { confirm = false },
        )
    }
}
