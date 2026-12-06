package dev.veil.launcher.ui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.KeyEvent
import android.view.WindowManager.LayoutParams
import android.widget.Toast
import androidx.activity.ComponentDialog
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.ComposeView
import dev.veil.launcher.data.Apps
import dev.veil.launcher.state.GameDayState
import dev.veil.launcher.state.ScoresState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel

/** One viewing session. Android keeps window focus and media controls with the player. */
internal class ScoresOverlay(
    private val service: AccessibilityService,
    private val onDismiss: (ScoresOverlay) -> Unit,
) {
    private val scope = MainScope()
    val scores = ScoresState(service, scope)
    private val dialog = ComponentDialog(service, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen)
    private val window = requireNotNull(dialog.window)
    val showing: Boolean get() = dialog.isShowing

    fun show() {
        ThemeState.load(service)
        val installed by lazy { Apps.load(service) }
        val gameDay = GameDayState(service, scope, service.getSharedPreferences("veil", Context.MODE_PRIVATE),
            apps = { installed }, pinnedApps = { emptyList() },
            start = { intent -> runCatching { service.startActivity(intent) }.isSuccess }, onWallpaperChange = {})
        window.setType(LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        window.addFlags(LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE)
        window.clearFlags(LayoutParams.FLAG_DIM_BEHIND)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        dialog.setOnDismissListener {
            scope.cancel()
            onDismiss(this)
        }
        dialog.setContentView(ComposeView(dialog.context).apply {
            setContent {
                if (scores.open) VeilTheme {
                    ScoresPanelContent(scores, gameDay) { Toast.makeText(service, it, Toast.LENGTH_SHORT).show() }
                } else LaunchedEffect(Unit) { close() }
            }
        })
        scores.show()
        dialog.show()
    }

    fun key(event: KeyEvent) {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                scores.back()
                if (!scores.open) close()
            }
        } else window.decorView.dispatchKeyEvent(event)
    }

    fun close() {
        scores.close()
        dialog.dismiss()
        scope.cancel()
    }
}
