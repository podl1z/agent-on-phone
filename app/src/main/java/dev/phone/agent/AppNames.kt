package dev.phone.agent

/** The installed catalog stays local. A profile stores only chosen alias-to-package pairs. */
data class AppInfo(val pkg: String, val label: String, val alternate: String = "")

data class Matches(val apps: List<AppInfo>, val auto: Boolean)

val telegramPackages = listOf("org.telegram.messenger", "org.telegram.messenger.web")
const val telegramX = "org.thunderdog.challegram"

private val names =
    mapOf(
        "telegram" to
            "телега|телегу|телеге|телеги|тг|tg|телеграм|телеграмм|телеграмму|телеграмчик|тележку|телеграму|телеграмма|телеграма",
        "telegramx" to "телеграм икс|телега икс|телеграм х|тг икс",
        "hseappx" to
            "хсе апп икс|хсе ап икс|хсе эпп икс|хсе эп икс|хсэ апп икс|хсэ ап икс|эйч эс и апп икс|эйч эс и ап икс|эйч эс и эп икс|вышка|вышку|вшэ|вышки|hse апп икс|hse app икс|хсе app x|хсе апп x",
        "delivery" to
            "деливери|деливэри|дэливери|деливири|деливери клаб|деливери клуб|delivery club|яндекс деливери|маркет деливери|market delivery",
        "spotify" to "спотик|спотифай|спотифайчик",
        "youtube" to "ютуб|ютьюб|ютюб|ютубчик",
        "whatsapp" to "вотсап|ватсап|вацап|вотсапп",
        "chrome" to "хром|гугл хром|google chrome|браузер",
        "вконтакте" to "вк|vk",
        "discord" to "дискорд",
        "chatgpt" to "чат гпт|чат джипити|чатгпт",
        "calculator" to "калькулятор",
        "clock" to "часы",
        "settings" to "настройки",
        "camera" to "камера|камеру",
        "calendar" to "календарь",
        "яндексмузыка" to "ямузыка|ямузыку|яндекс музыку|yandex music",
        "галерея" to "галерею",
        "gmail" to "джимейл|гмейл|почту",
        "wildberries" to "вайлдберриз|вайлдберис|вб",
        "ozon" to "озон",
        "instagram" to "инста|инсту|инстаграм",
        "tiktok" to "тикток",
    )
private val aliasIndex = buildMap {
    for ((key, words) in names) for (word in words.split('|')) put(word.key().replace(" ", ""), key)
}

private val polite =
    Regex("""(?iu)^(?:(?:пожалуйста|плиз|мне|приложение)[\s,]+)+|[\s,]+(?:пожалуйста|плиз)$""")

fun cleanAppName(raw: String) =
    raw.trim(' ', ',', '«', '»', '"').replace(polite, "").trim(' ', ',', '«', '»', '"')

fun appKey(label: String): String {
    val key = label.key().replace(" ", "")
    return aliasIndex[key] ?: key
}

private val letters =
    "абвгдежзийклмнопрстуфхцчшщъыьэюя"
        .toList()
        .zip(
            listOf(
                "a",
                "b",
                "v",
                "g",
                "d",
                "e",
                "zh",
                "z",
                "i",
                "i",
                "k",
                "l",
                "m",
                "n",
                "o",
                "p",
                "r",
                "s",
                "t",
                "u",
                "f",
                "h",
                "ts",
                "ch",
                "sh",
                "sh",
                "",
                "i",
                "",
                "e",
                "yu",
                "ya",
            )
        )
        .toMap()

private fun sound(value: String) = buildString {
    value.forEach { append(letters[it] ?: it) }
}
    .replace("ph", "f")
    .replace("ck", "k")
    .replace('y', 'i')
    .replace('c', 'k')
    .replace("x", "ks")
    .replace(Regex("""(.)\1+"""), "$1")

// Allow one edit or a swapped pair. Approximate hits always require a tap.
private fun near(a: String, b: String): Boolean {
    if (minOf(a.length, b.length) < 4 || kotlin.math.abs(a.length - b.length) > 1) return false
    val i = a.commonPrefixWith(b).length
    return when {
        a.length > b.length -> a.removeRange(i, i + 1) == b
        b.length > a.length -> b.removeRange(i, i + 1) == a
        i == a.length -> true
        a.substring(i + 1) == b.substring(i + 1) -> true
        else ->
            i + 1 < a.length &&
                a[i] == b[i + 1] &&
                a[i + 1] == b[i] &&
                a.substring(i + 2) == b.substring(i + 2)
    }
}

fun matchApps(raw: String, installed: List<AppInfo>, saved: Map<String, String>): Matches {
    val key = appKey(cleanAppName(raw))
    val all = installed.distinctBy { it.pkg }
    if (key.isEmpty()) return Matches(emptyList(), false)
    val preferred = saved.entries.firstOrNull { appKey(it.key) == key }?.value
    all.firstOrNull { it.pkg == preferred }
        ?.let {
            return Matches(listOf(it), true)
        }
    val official =
        when (key) {
            "telegram" -> all.filter { it.pkg in telegramPackages }
            "telegramx" -> all.filter { it.pkg == telegramX }
            "яндекскарты" -> all.filter { it.pkg == "ru.yandex.yandexmaps" }
            else -> emptyList()
        }
    if (official.isNotEmpty()) return Matches(official, official.size == 1 && preferred == null)

    val phonetic = sound(key)
    val closeAliases = aliasIndex.filterKeys { near(key, it) }.values.toSet()
    val scores =
        all.mapNotNull { app ->
                val rank =
                    listOf(app.label, app.alternate)
                        .filter { it.isNotBlank() }
                        .minOfOrNull { label ->
                            val other = appKey(label)
                            when {
                                key == other -> 0
                                key.length >= 3 && sound(other) == phonetic -> 1
                                key.length >= 3 && other.startsWith(key) -> 2
                                key.length >= 3 && other.contains(key) -> 3
                                other in closeAliases ||
                                    near(key, other) ||
                                    near(phonetic, sound(other)) -> 4
                                else -> 5
                            }
                        } ?: 5
                if (rank < 5) app to rank else null
            }
            .sortedBy { it.second }
    val best = scores.firstOrNull()?.second
    val matches =
        if (best == 0) scores.filter { it.second == 0 }.map { it.first }
        else scores.map { it.first }
    val direct = best == 0 && preferred == null && key !in setOf("telegram", "telegramx")
    return Matches(matches, direct && matches.size == 1)
}
