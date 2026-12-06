package dev.veil.launcher

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.veil.launcher.data.CourtsideGuide
import dev.veil.launcher.data.NetflixButton
import dev.veil.launcher.data.ScoresOverlayKeys
import dev.veil.launcher.data.ScoresShortcut
import dev.veil.launcher.ui.ScoresOverlay

/**
 * Makes the remote's Home button open Ravine, and (if chosen) the Netflix button open SmartTube. While Scores is over a player,
 * it also routes navigation keys to the panel. It never reads screen content.
 */
class HomeButtonService : AccessibilityService() {

    public override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_HOME) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) goHome()
            return true
        }
        val panel = scoresOverlay
        val navigation = overlayKeys.route(event.keyCode, event.action, event.repeatCount, panel?.showing == true) {
            panel?.key(event)
        }
        return navigation || netflixKey(event)
    }

    private val remote by lazy { NetflixButton.prefs(this) }
    private var netflixPressedAt: Long? = null
    private val handler = Handler(Looper.getMainLooper())
    private val overlayKeys = ScoresOverlayKeys()
    private var scoresOverlay: ScoresOverlay? = null
    private val shortcut = ScoresShortcut(
        { task, at -> handler.postAtTime(task, at) }, handler::removeCallbacks,
        single = { target ->
            if (remote.getString(NetflixButton.TARGET, "") == target) {
                netflixPressedAt = SystemClock.uptimeMillis()
                open(target)
            }
        },
        toggle = ::toggleScores,
    )

    private fun toggleScores() {
        netflixPressedAt = null
        if (scoresOverlay?.showing == true) {
            closeScores()
        } else if (!MainActivity.toggleScoresIfResumed()) {
            val panel = ScoresOverlay(this) { if (scoresOverlay === it) scoresOverlay = null }
            scoresOverlay = panel
            try {
                panel.show()
            } catch (_: android.view.WindowManager.BadTokenException) {
                closeScores() // The service lost its overlay permission while opening.
            }
        }
    }

    private fun closeScores() {
        scoresOverlay?.close()
        scoresOverlay = null
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            shortcut.cancel()
            closeScores()
        }
    }

    /** The Netflix button opens the chosen app instead (D47); while the menu is learning, its code is recorded. */
    private fun netflixKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        val learned = remote.getInt(NetflixButton.KEY, -1)
        // Media and volume keys always reach the player, unless one of them is the button already learned
        // (the existing single-press mapping must keep working whatever code the remote sends).
        if (code != learned && NetflixButton.playerControl(code)) return false
        if (remote.getBoolean(NetflixButton.LEARNING, false) && !NetflixButton.ordinary(code)) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                remote.edit().putInt(NetflixButton.KEY, code)
                    .putString(NetflixButton.TARGET, remote.getString("pending_target", "") ?: "")
                    .putBoolean(NetflixButton.LEARNING, false).apply()
            }
            return true
        }
        if (code != learned || code == -1) return false
        val target = remote.getString(NetflixButton.TARGET, "") ?: ""
        if (target.isEmpty()) return false
        val enabled = NetflixButton.doubleScoresOverride(remote) ?: CourtsideGuide.configured(this)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) {
                netflixPressedAt = null
                shortcut.down(code, event.eventTime, enabled)
            }
            KeyEvent.ACTION_UP -> shortcut.up(code, event.eventTime, target, enabled, event.isCanceled)
        }
        return true
    }

    private fun open(pkg: String) {
        try {
            val pm = packageManager
            (pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg))
                ?.let { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } catch (_: Exception) {
        }
    }

    /** The app on screen, for score alerts (D52): your team's alerts wait while TiviMate is open. */
    @Volatile private var foreground: String? = null
    private var overlay: dev.veil.launcher.alerts.AlertOverlay? = null
    private var alerts: dev.veil.launcher.alerts.AlertEngine? = null

    override fun onCreate() {
        super.onCreate()
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        val o = dev.veil.launcher.alerts.AlertOverlay(this).also { overlay = it }
        alerts = dev.veil.launcher.alerts.AlertEngine(applicationContext, { foreground }, { o.show(it) }).also { it.start() }
    }

    override fun onDestroy() {
        unregisterReceiver(screenOff)
        shortcut.cancel()
        closeScores()
        alerts?.stop(); alerts = null
        overlay?.clear(); overlay = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        // Fallback: if Google's home screen still comes up (e.g. after a system event), replace it.
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        // The service's own dialog and alert chip are windows too. Only our activity is a foreground app.
        if (pkg == packageName && event.className != MainActivity::class.java.name) return
        if (pkg != "com.android.systemui" && !pkg.contains("inputmethod", true) && !pkg.contains("keyboard", true)) {
            if (foreground != pkg) closeScores()
            foreground = pkg
        }
        val cls = event.className?.toString() ?: return
        // If the system still opens Netflix for its button (some firmware does so before apps see the key),
        // put the chosen app back in front. Only within seconds of a press: opening Netflix yourself is untouched.
        if (pkg == NetflixButton.NETFLIX && netflixPressedAt?.let { SystemClock.uptimeMillis() - it < 5_000 } == true) {
            val target = remote.getString(NetflixButton.TARGET, "") ?: ""
            if (target.isNotEmpty()) { netflixPressedAt = null; open(target); return }
        }
        // Only the TV's own home *screen* (not its other screens, like an apps list or settings).
        if (pkg == GOOGLE_HOME && cls.endsWith("HomeActivity")) { goHome(); return }
        if (otherHomes.any { (p, c) -> p == pkg && c == cls }) goHome()
    }

    override fun onInterrupt() {
        shortcut.cancel()
        closeScores()
    }

    private fun goHome() {
        try {
            startActivity(
                Intent(this, MainActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP,
                ),
            )
        } catch (_: Exception) {
            // Never crash the service; Google's home screen remains as a fallback.
        }
    }

    /**
     * The TV's *default* home screen (package, activity), e.g. the Shield's com.google.android.tvlauncher.
     * Ravine: only the system default is replaced. Veil listed every app that *can* be a home screen, which
     * also bounced launcher apps like Projectivy straight back to Ravine whenever you opened them (or their
     * settings) from the apps list. Android's boot-time "FallbackHome" in Settings is left out.
     */
    private val otherHomes: List<Pair<String, String>> by lazy {
        runCatching {
            val r = packageManager.resolveActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY,
            ) ?: return@runCatching emptyList()
            val p = r.activityInfo.packageName
            if (p == packageName || p == "android" || p == "com.android.settings" || p == "com.android.tv.settings") emptyList()
            else listOf(p to r.activityInfo.name)
        }.getOrDefault(emptyList())
    }

    private companion object { const val GOOGLE_HOME = "com.google.android.apps.tv.launcherx" }
}
