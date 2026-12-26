package dev.phone.agent

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import android.provider.AlarmClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import androidx.core.net.toUri
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

data class Point(val lat: Double, val lon: Double) {
    val valid
        get() = lat in -90.0..90.0 && lon in -180.0..180.0

    override fun toString() = "$lat,$lon"

    companion object {
        private val pair =
            Regex("""^\s*(-?\d{1,3}(?:\.\d+)?)\s*[,;\s]\s*(-?\d{1,3}(?:\.\d+)?)\s*$""")

        fun parse(text: String): Point? =
            pair.matchEntire(text)?.let {
                Point(it.groupValues[1].toDouble(), it.groupValues[2].toDouble()).takeIf { p ->
                    p.valid
                }
            }
    }
}

fun routeUrl(from: Point, to: Point, mode: String, web: Boolean): String {
    require(from.valid && to.valid && mode in Task.modes)
    return (if (web) "https://yandex.ru/maps/?mode=routes&" else "yandexmaps://maps.yandex.ru/?") +
        "rtext=$from~$to&rtt=$mode"
}

data class Option(
    val label: String,
    val intent: Intent,
    val receipt: String,
    val web: String = "",
    val app: AppInfo? = null,
    val rememberAs: String = "",
    val alternatives: List<String> = emptyList(),
)

data class Options(
    val title: String,
    val choices: List<Option>,
    val forceChoice: Boolean = false,
    val appQuery: String = "",
)

fun Context.hasLocation() =
    listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        .any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

class Phone(private val context: Context) {
    private val pm
        get() = context.packageManager

    suspend fun prepare(
        task: Task,
        manualStart: String? = null,
        aliases: Map<String, String> = emptyMap(),
    ): Options =
        withContext(Dispatchers.IO) {
            if (!task.valid) throw Notice("Не удалось разобрать команду. Уточни параметры.")
            when (task.type) {
                "app" -> apps(task.target, aliases)
                "timer" -> timer(task.seconds)
                "route" -> route(task, manualStart)
                else -> throw Notice("Команда не поддерживается.")
            }
        }

    // Some launchers expose a user-enabled activity alias whose manifest default is disabled.
    // Ask Android for launchable activities and keep both the launcher and application labels.
    suspend fun catalog(): List<AppInfo> =
        withContext(Dispatchers.IO) {
            val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val items =
                pm.queryIntentActivities(main, 0)
                    .mapNotNull { item ->
                        val info = item.activityInfo
                        if (info.packageName == context.packageName || !info.exported)
                            return@mapNotNull null
                        runCatching {
                            AppInfo(
                                info.packageName,
                                item.loadLabel(pm).toString(),
                                info.applicationInfo.loadLabel(pm).toString(),
                            )
                        }
                            .getOrNull()
                    }
                    .associateByTo(linkedMapOf()) { it.pkg }
            for (pkg in telegramPackages + telegramX) {
                if (pkg in items) continue
                runCatching {
                    val app = pm.getApplicationInfo(pkg, 0)
                    if (app.enabled) items[pkg] = AppInfo(pkg, app.loadLabel(pm).toString())
                }
            }
            items.values.sortedBy { it.label.lowercase() }
        }

    fun appOption(app: AppInfo, rememberAs: String = ""): Option {
        val intent =
            Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(app.pkg)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Option(
            app.label,
            intent,
            "Открыл приложение «${app.label}».",
            app = app,
            rememberAs = rememberAs,
        )
    }

    private suspend fun apps(raw: String, aliases: Map<String, String>): Options {
        val name = cleanAppName(raw)
        val key = appKey(name)
        if (key.isBlank()) throw Notice("Укажи название приложения.")
        val matches = matchApps(name, catalog(), aliases)
        // Android can sometimes start a known package even if the launcher query omitted it.
        val known =
            when (key) {
                "telegram" -> telegramPackages
                "telegramx" -> listOf(telegramX)
                else -> emptyList()
            }
        if (
            known.isNotEmpty() &&
                matches.apps.none { it.pkg in known } &&
                aliases.keys.none { appKey(it) == key }
        ) {
            val label = if (key == "telegram") "Telegram" else "Telegram X"
            val option = appOption(AppInfo(known.first(), label)).copy(alternatives = known.drop(1))
            return Options(label, listOf(option))
        }
        return Options(
            "Какое приложение открыть?",
            matches.apps.map { appOption(it) },
            forceChoice = !matches.auto,
            appQuery = name,
        )
    }

    private fun timer(seconds: Int): Options {
        val intent =
            Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Agent on Phone")
        val label = duration(seconds)
        return Options(
            "Таймер",
            listOf(Option(label, intent, "Передал в «Часы» таймер на $label.")),
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun position(): Point? {
        if (!context.hasLocation()) return null
        val service = context.getSystemService(LocationManager::class.java) ?: return null
        val providers =
            listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER).filter {
                runCatching { service.isProviderEnabled(it) }.getOrDefault(false)
            }
        for (provider in providers) {
            val loc =
                withTimeoutOrNull<Location?>(
                    if (provider == LocationManager.GPS_PROVIDER) 8_000 else 4_000
                ) {
                    suspendCancellableCoroutine { wait ->
                        val cancel = CancellationSignal()
                        wait.invokeOnCancellation { cancel.cancel() }
                        try {
                            LocationManagerCompat.getCurrentLocation(
                                service,
                                provider,
                                cancel,
                                ContextCompat.getMainExecutor(context),
                            ) {
                                if (wait.isActive) wait.resume(it)
                            }
                        } catch (_: RuntimeException) {
                            if (wait.isActive) wait.resume(null)
                        }
                    }
                }
            if (loc != null) return Point(loc.latitude, loc.longitude)
        }
        return null
    }

    @Suppress("DEPRECATION")
    private suspend fun places(input: String): List<Pair<String, Point>> {
        Point.parse(input)?.let {
            return listOf(input to it)
        }
        if (!Geocoder.isPresent()) return emptyList()
        val coder = Geocoder(context, Locale.forLanguageTag("ru-RU"))
        val found =
            try {
                if (Build.VERSION.SDK_INT >= 33)
                    withTimeoutOrNull(12_000) {
                            suspendCancellableCoroutine<List<android.location.Address>> { wait ->
                                coder.getFromLocationName(
                                    input,
                                    5,
                                    object : Geocoder.GeocodeListener {
                                        override fun onGeocode(
                                            addresses: MutableList<android.location.Address>
                                        ) {
                                            if (wait.isActive) wait.resume(addresses)
                                        }

                                        override fun onError(errorMessage: String?) {
                                            if (wait.isActive) wait.resume(emptyList())
                                        }
                                    },
                                )
                            }
                        }
                        .orEmpty()
                else coder.getFromLocationName(input, 5).orEmpty()
            } catch (_: java.io.IOException) {
                emptyList()
            }
        return found
            .filter { it.hasLatitude() && it.hasLongitude() }
            .map {
                (it.getAddressLine(0) ?: input) to Point(it.latitude, it.longitude)
            }
            .distinctBy { it.second }
    }

    private suspend fun route(task: Task, manualStart: String?): Options = coroutineScope {
        val destinations = async { places(task.target) }
        val from =
            if (manualStart == null) position()
            else {
                val starts = places(manualStart)
                if (starts.size > 1)
                    throw Notice("Уточни начальную точку. Найдено несколько вариантов.")
                starts.firstOrNull()?.second
            }
        if (from == null) {
            destinations.cancel()
            throw NeedStart(task)
        }
        val installed = runCatching { pm.getPackageInfo(MAPS, 0) }.isSuccess
        val results =
            destinations.await().map { (label, point) ->
                val web = routeUrl(from, point, task.mode, true)
                val intent =
                    if (installed)
                        Intent(Intent.ACTION_VIEW, routeUrl(from, point, task.mode, false).toUri())
                            .setPackage(MAPS)
                    else browser(web)
                Option(label, intent, "Передал маршрут до «$label» в Яндекс Карты.", web)
            }
        if (results.isEmpty()) throw NeedTarget(task)
        Options("Выбери точку назначения", results)
    }

    companion object {
        const val MAPS = "ru.yandex.yandexmaps"

        fun browser(link: String): Intent {
            require(link.startsWith("https://"))
            return Intent(Intent.ACTION_VIEW, link.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)
        }

        fun webOnly(link: String): Intent {
            val intent = browser(link)
            // Use an explicit browser selector to avoid sending a fallback back into Maps.
            intent.selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
            return intent
        }
    }
}

class NeedStart(val task: Task) : Exception()

class NeedTarget(val task: Task) : Exception()
