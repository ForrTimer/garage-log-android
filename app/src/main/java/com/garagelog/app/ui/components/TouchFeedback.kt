package com.garagelog.app.ui.components

import android.media.AudioManager
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button as MaterialButton
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton as MaterialIconButton
import androidx.compose.material3.OutlinedButton as MaterialOutlinedButton
import androidx.compose.material3.Switch as MaterialSwitch
import androidx.compose.material3.TextButton as MaterialTextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.platform.LocalView
import com.garagelog.app.data.prefs.AppPrefs
import com.garagelog.app.ui.theme.garageSwitchColors

/** What was just done, which decides how it feels and sounds. */
enum class Touch { Tap, On, Off, Save, Delete, Drag }

val LocalAppPrefs = compositionLocalOf { AppPrefs() }

/**
 * The vibration and sound for a press, each only if Settings has it on.
 *
 * Vibration uses Android's named effects rather than timed buzzes, so it's tuned per phone and
 * stays quiet when the phone's own touch feedback is off. Sounds are the system's own key clicks,
 * and never play while the phone is on silent or vibrate.
 */
class TouchFeedback(private val view: View, private val prefs: AppPrefs) {

    operator fun invoke(touch: Touch) {
        if (prefs.vibration) view.performHapticFeedback(touch.haptic())
        if (prefs.sounds) playSound(touch)
    }

    private fun playSound(touch: Touch) {
        val audio = view.context.getSystemService(AudioManager::class.java)
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val effect = when (touch) {
            Touch.Save -> AudioManager.FX_KEYPRESS_RETURN
            Touch.Delete -> AudioManager.FX_KEYPRESS_DELETE
            else -> AudioManager.FX_KEY_CLICK
        }
        audio.playSoundEffect(effect, SOUND_VOLUME)
    }

    private fun Touch.haptic(): Int = when (this) {
        Touch.Tap -> HapticFeedbackConstants.CONTEXT_CLICK
        Touch.On -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.CONTEXT_CLICK
        Touch.Off -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.TOGGLE_OFF else HapticFeedbackConstants.CLOCK_TICK
        Touch.Save -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
        Touch.Delete, Touch.Drag -> HapticFeedbackConstants.LONG_PRESS
    }

    private companion object {
        const val SOUND_VOLUME = 0.5f
    }
}

@Composable
fun rememberTouchFeedback(): TouchFeedback {
    val view = LocalView.current
    val prefs = LocalAppPrefs.current
    return remember(view, prefs) { TouchFeedback(view, prefs) }
}

// The app's own buttons: Material's, plus the feedback above. Screens import these instead of
// Material's, so every button responds the same way. Rows and cards that open something stay quiet.

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touch: Touch = Touch.Tap,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    val feedback = rememberTouchFeedback()
    MaterialButton(onClick = { feedback(touch); onClick() }, modifier = modifier, enabled = enabled, colors = colors, content = content)
}

@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touch: Touch = Touch.Tap,
    content: @Composable RowScope.() -> Unit,
) {
    val feedback = rememberTouchFeedback()
    MaterialOutlinedButton(onClick = { feedback(touch); onClick() }, modifier = modifier, enabled = enabled, content = content)
}

@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touch: Touch = Touch.Tap,
    content: @Composable RowScope.() -> Unit,
) {
    val feedback = rememberTouchFeedback()
    MaterialTextButton(onClick = { feedback(touch); onClick() }, modifier = modifier, enabled = enabled, content = content)
}

@Composable
fun IconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    touch: Touch = Touch.Tap,
    content: @Composable () -> Unit,
) {
    val feedback = rememberTouchFeedback()
    MaterialIconButton(onClick = { feedback(touch); onClick() }, modifier = modifier, enabled = enabled, content = content)
}

@Composable
fun Switch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val feedback = rememberTouchFeedback()
    MaterialSwitch(
        checked = checked,
        onCheckedChange = { on -> feedback(if (on) Touch.On else Touch.Off); onCheckedChange(on) },
        modifier = modifier,
        enabled = enabled,
        colors = garageSwitchColors(),
    )
}

/** `clickable` with feedback, for chips and tiles that act as buttons. */
fun Modifier.tappable(enabled: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val feedback = rememberTouchFeedback()
    clickable(enabled = enabled) { feedback(Touch.Tap); onClick() }
}
