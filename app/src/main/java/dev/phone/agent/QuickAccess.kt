package dev.phone.agent

import android.app.*
import android.content.*
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.core.content.edit

// Both activities use the same session, job queue and encrypted Store. Starting the bubble
// or handling boot alone never opens the vault, warms up speech or makes a network request.
class AgentApp : Application() {
    val agent by lazy { Agent(this) }
    val quick by lazy { QuickAccess(this) }
}

enum class EntryPoint(val title: String) {
    PLANET("Планета"),
    TILE("Плитка"),
    SHORTCUT("Ярлык или кнопка"),
    NOTICE("Уведомление"),
    PREVIEW("Проверка"),
    ASSIST("Системный помощник");

    fun action(context: Context) = "${context.packageName}.quick.$name"
}

class QuickActivity : MainActivity() {
    private var opening = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) received(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        received(intent)
    }

    private fun received(request: Intent) {
        // The public alias is launch-only. Never parse extras, text, URIs or screen context.
        val source =
            when {
                request.action == Intent.ACTION_ASSIST -> EntryPoint.ASSIST
                request.component?.className != QuickActivity::class.java.name ->
                    EntryPoint.SHORTCUT
                else ->
                    EntryPoint.entries.firstOrNull { it.action(this) == request.action }
                        ?: EntryPoint.SHORTCUT
            }
        setIntent(Intent(this, QuickActivity::class.java))
        access.recordRequest(source)
        opening = true
        if (hasWindowFocus()) shown()
    }

    private fun shown() {
        if (!opening) return
        opening = false
        access.recordVisible()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) shown()
    }
}

class QuickAccess(private val context: Context) {
    private val prefs = context.getSharedPreferences("quick_access", Context.MODE_PRIVATE)
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val shortcuts = context.getSystemService(ShortcutManager::class.java)

    // Non-sensitive device settings only. No account IDs, conversation text or app names.
    var planet by mutableStateOf(prefs.getBoolean("planet", false))
        private set

    var notice by mutableStateOf(prefs.getBoolean("notice", false))
        private set

    var restore by mutableStateOf(prefs.getBoolean("restore", false))
        private set

    var tileAdded by mutableStateOf(prefs.getBoolean("tile", false))
        private set

    var serviceRunning by mutableStateOf(false)
        private set

    var issue by mutableStateOf(prefs.getString("issue", "").orEmpty())
        private set

    var lastSource by mutableStateOf(prefs.getString("source", "").orEmpty())
        private set

    var requested by mutableLongStateOf(prefs.getLong("request", 0))
        private set

    var visible by mutableLongStateOf(prefs.getLong("visible", 0))
        private set

    var anchor: PlanetAnchor
        get() = PlanetAnchor(prefs.getBoolean("right", true), prefs.getFloat("height", .55f))
        set(value) {
            prefs.edit {
                putBoolean("right", value.right)
                putFloat("height", value.fraction)
            }
        }

    private var activities = 0
    private var onVisibility: (() -> Unit)? = null
    val inAgent
        get() = activities > 0

    fun activityStarted() {
        activities++
        onVisibility?.invoke()
    }

    fun activityStopped() {
        activities = (activities - 1).coerceAtLeast(0)
        onVisibility?.invoke()
    }

    fun serviceChanged(listener: (() -> Unit)?) {
        serviceRunning = listener != null
        onVisibility = listener
    }

    fun recordRequest(source: EntryPoint) {
        lastSource = source.title
        requested = System.currentTimeMillis()
        prefs.edit {
            putString("source", lastSource)
            putLong("request", requested)
        }
    }

    fun recordVisible() {
        visible = System.currentTimeMillis()
        prefs.edit { putLong("visible", visible) }
    }

    fun report(reason: String) {
        issue = reason
        prefs.edit { putString("issue", reason) }
    }

    fun setTilePresent(present: Boolean) {
        tileAdded = present
        prefs.edit { putBoolean("tile", present) }
    }

    fun setRestoreEnabled(enabled: Boolean) {
        restore = enabled
        prefs.edit { putBoolean("restore", enabled) }
    }

    fun intent(source: EntryPoint) =
        Intent(context, QuickActivity::class.java)
            .setAction(source.action(context))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    fun pending(source: EntryPoint): PendingIntent =
        PendingIntent.getActivity(
            context,
            source.ordinal,
            intent(source),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    private val shortcut: ShortcutInfo
        get() =
            ShortcutInfo.Builder(context, "quick")
                .setShortLabel(context.getString(R.string.quick_title))
                .setLongLabel("Открыть компактный чат")
                .setIcon(Icon.createWithResource(context, R.drawable.ic_orbit))
                .setIntent(
                    Intent(context.packageName + ".SHOW_ASSISTANT")
                        .setClassName(context.packageName, QUICK_LAUNCH_NAME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                .build()

    fun publishShortcut() {
        runCatching {
            if (shortcuts.dynamicShortcuts.none { it.id == "quick" })
                shortcuts.addDynamicShortcuts(listOf(shortcut))
        }
    }

    fun pin() = runCatching {
        shortcuts.isRequestPinShortcutSupported && shortcuts.requestPinShortcut(shortcut, null)
    }
        .getOrDefault(false)

    fun shortcutResult(): Intent? = runCatching {
        shortcuts.createShortcutResultIntent(shortcut)
    }
        .getOrNull()

    fun canPost(): Boolean =
        notifications.areNotificationsEnabled() &&
            notifications.getNotificationChannel(CHANNEL)?.importance !=
                NotificationManager.IMPORTANCE_NONE

    fun notification(floating: Boolean): Notification {
        notifications.createNotificationChannel(
            NotificationChannel(
                    CHANNEL,
                    "Быстрый вызов",
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = "Открывает компактный чат без перехода в приложение"
                    setShowBadge(false)
                }
        )
        val stop =
            PendingIntent.getBroadcast(
                context,
                0,
                Intent(context, QuickReceiver::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_quick)
            .setContentTitle("Открыть окно агента")
            .setContentText(
                if (floating) "Плавающая планета включена" else "Быстрый вызов из шторки"
            )
            .setContentIntent(pending(EntryPoint.NOTICE))
            .setVisibility(Notification.VISIBILITY_SECRET)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(
                Notification.Action.Builder(null, if (floating) "Отключить" else "Убрать", stop)
                    .build()
            )
            .build()
    }

    fun setNoticeEnabled(enabled: Boolean) {
        notice = enabled
        prefs.edit { putBoolean("notice", enabled) }
        if (!serviceRunning) refreshNotice()
        if (!notice && !planet) setRestoreEnabled(false)
    }

    @android.annotation.SuppressLint("MissingPermission")
    fun refreshNotice() {
        if (serviceRunning) return
        if (!notice || !canPost()) {
            notifications.cancel(NOTIFICATION)
            return
        }
        runCatching { notifications.notify(NOTIFICATION, notification(false)) }
            .onFailure {
                report("Android не показал уведомление. Проверь разрешения.")
            }
    }

    fun setPlanetEnabled(enabled: Boolean) {
        planet = enabled
        prefs.edit { putBoolean("planet", enabled) }
        val service = Intent(context, PlanetService::class.java)
        if (!enabled) {
            context.stopService(service)
            if (!notice) setRestoreEnabled(false)
            refreshNotice()
            return
        }
        if (!Settings.canDrawOverlays(context)) {
            unavailable("Разреши показ поверх других приложений и включи планету снова.")
            return
        }
        report("")
        try {
            ContextCompat.startForegroundService(context, service)
        } catch (_: RuntimeException) {
            unavailable("Android запретил запуск из фона. Включи планету из приложения.")
        }
    }

    fun unavailable(reason: String) {
        report(reason)
        setPlanetEnabled(false)
    }

    fun restoreAfterRestart(boot: Boolean) {
        if (boot && !restore) {
            setNoticeEnabled(false)
            setPlanetEnabled(false)
        } else if (planet) {
            setPlanetEnabled(true)
        } else if (notice) {
            refreshNotice()
        }
    }

    companion object {
        const val NOTIFICATION = 1601
        const val STOP = "dev.phone.agent.STOP_QUICK"
        const val CHANNEL = "quick_access"
        const val QUICK_LAUNCH_NAME = "dev.phone.agent.QuickLaunch"
    }
}

class QuickReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val quick = (context.applicationContext as AgentApp).quick
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED -> quick.restoreAfterRestart(true)
            Intent.ACTION_MY_PACKAGE_REPLACED -> quick.restoreAfterRestart(false)
            QuickAccess.STOP -> {
                quick.setNoticeEnabled(false)
                quick.setPlanetEnabled(false)
            }
        }
    }
}

class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == Intent.ACTION_CREATE_SHORTCUT)
            (application as AgentApp).quick.shortcutResult()?.let { setResult(RESULT_OK, it) }
        finish()
    }
}

class QuickTile : TileService() {
    private val access
        get() = (application as AgentApp).quick

    override fun onTileAdded() {
        access.setTilePresent(true)
    }

    override fun onTileRemoved() {
        access.setTilePresent(false)
    }

    override fun onStartListening() {
        access.setTilePresent(true)
        qsTile?.apply {
            state = Tile.STATE_INACTIVE
            label = getString(R.string.quick_tile)
            if (Build.VERSION.SDK_INT >= 29) subtitle = getString(R.string.quick_title)
            updateTile()
        }
    }

    override fun onClick() {
        if (isLocked) unlockAndRun { openPanel() } else openPanel()
    }

    // The PendingIntent overload does not exist until API 34.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openPanel() {
        access.recordRequest(EntryPoint.TILE)
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startActivityAndCollapse(access.pending(EntryPoint.TILE))
            else startActivityAndCollapse(access.intent(EntryPoint.TILE))
        } catch (_: RuntimeException) {
            access.report("Android не открыл окно из плитки. Попробуй ярлык или уведомление.")
        }
    }
}
