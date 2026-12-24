package com.garagelog.app.ui.ai

import androidx.core.net.toUri
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.garagelog.app.BuildConfig
import com.garagelog.app.data.ai.ASSISTANT_NAME
import com.garagelog.app.ui.components.ActionLink

/** Where reports of Bob's answers (and the privacy policy's contact link) go. */
const val SUPPORT_EMAIL = "createakapp@gmail.com"

/** Longest answer quoted in a report; mail apps cope with this, and the start is what matters. */
private const val MAX_QUOTED_CHARS = 4_000

/**
 * "Report" under each of Bob's answers. Google Play's AI-generated content policy needs a way to
 * flag an AI answer from inside the app; this opens an email to [SUPPORT_EMAIL] with the answer
 * quoted, so nothing is sent until the person reviews it and taps Send.
 */
@Composable
fun ReportAnswerLink(answer: String, kind: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    ActionLink(
        text = "Report",
        onClick = { openReportEmail(context, answer, kind) },
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

internal fun reportEmailBody(answer: String, kind: String, version: String): String = buildString {
    appendLine("What's wrong with this answer? (harmful, unsafe, offensive, or just wrong)")
    appendLine()
    appendLine()
    appendLine("---")
    appendLine("$ASSISTANT_NAME $kind, Garage Log $version:")
    appendLine()
    if (answer.length > MAX_QUOTED_CHARS) appendLine(answer.take(MAX_QUOTED_CHARS) + "\n[…cut]") else appendLine(answer)
}

private fun openReportEmail(context: Context, answer: String, kind: String) {
    val intent = Intent(Intent.ACTION_SENDTO, "mailto:".toUri()).apply {
        putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
        putExtra(Intent.EXTRA_SUBJECT, "Report a $ASSISTANT_NAME answer")
        putExtra(Intent.EXTRA_TEXT, reportEmailBody(answer, kind, BuildConfig.VERSION_NAME))
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No email app found. Write to $SUPPORT_EMAIL", Toast.LENGTH_LONG).show()
    }
}
