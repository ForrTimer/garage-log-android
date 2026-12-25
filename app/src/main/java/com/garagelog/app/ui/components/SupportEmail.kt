package com.garagelog.app.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.core.net.toUri

/** Where feedback, reports of Bob's answers and the privacy policy's contact link go. */
const val SUPPORT_EMAIL = "createakapp@gmail.com"

/** Opens the person's email app with a draft to [SUPPORT_EMAIL]. Nothing is sent until they send it. */
fun openSupportEmail(context: Context, subject: String, body: String) {
    val intent = Intent(Intent.ACTION_SENDTO, "mailto:".toUri()).apply {
        putExtra(Intent.EXTRA_EMAIL, arrayOf(SUPPORT_EMAIL))
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, body)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No email app found. Write to $SUPPORT_EMAIL", Toast.LENGTH_LONG).show()
    }
}
