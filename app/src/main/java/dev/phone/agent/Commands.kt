package dev.phone.agent

import androidx.annotation.Keep

@Keep
data class Task(
    val type: String,
    val target: String = "",
    val mode: String = "auto",
    val seconds: Int = 0,
) {
    val valid
        get() =
            when (type) {
                "timer" -> seconds in 1..86400
                "route",
                "app" ->
                    target.isNotBlank() &&
                        target.length <= (if (type == "app") 96 else 320) &&
                        mode in modes &&
                        !Secrets.matches(target) &&
                        !target.contains("://") &&
                        '\n' !in target
                else -> false
            }

    val description
        get() =
            when (type) {
                "timer" -> "Таймер на " + duration(seconds)
                "app" -> "Открыть $target"
                else -> "Маршрут · $target · ${modes[mode]}"
            }

    companion object {
        val modes = mapOf("auto" to "на машине", "mt" to "на транспорте", "pd" to "пешком")
    }
}

fun duration(s: Int) =
    listOf(s / 3600 to "ч", s / 60 % 60 to "мин", s % 60 to "с")
        .filter { it.first > 0 }
        .joinToString(" ") { "${it.first} ${it.second}" }

data class Reply(
    val text: String = "",
    val task: Task? = null,
    val remember: List<Fact> = emptyList(),
    val follow: String = "",
    val forget: List<Fact> = emptyList(),
    val suggest: Boolean = false,
)

object Commands {
    private val numbers =
        mapOf(
            "один" to 1,
            "одну" to 1,
            "одна" to 1,
            "одной" to 1,
            "два" to 2,
            "две" to 2,
            "три" to 3,
            "четыре" to 4,
            "пять" to 5,
            "шесть" to 6,
            "семь" to 7,
            "восемь" to 8,
            "девять" to 9,
            "десять" to 10,
            "одиннадцать" to 11,
            "двенадцать" to 12,
            "тринадцать" to 13,
            "четырнадцать" to 14,
            "пятнадцать" to 15,
            "шестнадцать" to 16,
            "семнадцать" to 17,
            "восемнадцать" to 18,
            "девятнадцать" to 19,
            "двадцать" to 20,
            "тридцать" to 30,
            "сорок" to 40,
            "пятьдесят" to 50,
            "шестьдесят" to 60,
        )
    private val unit =
        Regex("""(\d{1,6})\s*(час(?:а|ов)?|ч|минут[ыуа]?|мин|м|секунд[ыуа]?|сек|с)\b""")

    fun seconds(text: String): Int? {
        var input =
            text
                .key()
                .replace("полтора часа", "90 минут")
                .replace("полчаса", "30 минут")
                .replace("полторы минуты", "90 секунд")
                .replace("четверть часа", "15 минут")
                .replace("час с половиной", "90 минут")
                .replace(" с половиной часа", " часа 30 минут")
                .replace(" и ", " ")
        if (input in setOf("минуту", "минута", "час", "секунду")) input = "1 $input"
        val words = input.split(' ')
        val parts = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            var n = numbers[words[i]]
            val next = numbers[words.getOrNull(i + 1)]
            if (n != null && n >= 20 && next != null && next < 10) {
                n += next
                i++
            }
            parts.add(n?.toString() ?: words[i])
            i++
        }
        input = parts.joinToString(" ")
        var result = 0L
        val leftover =
            unit.replace(input) {
                val scale =
                    when (it.groupValues[2].first()) {
                        'ч' -> 3600
                        'м' -> 60
                        else -> 1
                    }
                result += scale * it.groupValues[1].toLong()
                ""
            }
        return result.takeIf { leftover.isBlank() && it in 1L..86400L }?.toInt()
    }

    private val timer =
        Regex(
            """^(?:(?:поставь|поставить|запусти|включи|установи|установить|заведи|создай|выстави|засеки)(?: мне)? )?(?:таймер|отсчет)(?: времени)?(?: (?:мне )?(?:на )?(.*))?$|^засеки(?: мне)?(?: на)? (.*)$"""
        )
    private val launch =
        Regex("""(?iu)^(?:открой|откройте|открыть|запусти|запустите|запустить|включи)[,\s]+(.+)$""")
    private val route =
        Regex(
            """(?iu)^(?:(?:(?:построй|проложи|составь|покажи|построить|проложить|найди|открой)(?: мне)? )?(?:автомобильный |пеший )?маршрут|как (?:мне )?(?:добраться|доехать|дойти|проехать)|поехали|отвези меня|веди меня|навигатор)(?: из текущего местоположения)?(?:\s+(.*))?$"""
        )
    private val byBus =
        Regex(
            """(?iu)\b(?:на (?:общественном )?транспорте|на автобусе|на метро|на трамвае|общественным транспортом)\b"""
        )
    private val walk = Regex("""(?iu)\bпешком\b""")
    private val car = Regex("""(?iu)\b(?:на машине|на автомобиле|на авто)\b""")
    private val multiple =
        Regex(
            """(?iu)(?:\s+и\s+(?:открой|покажи|запусти|проложи|поставь|засеки|скажи|потом|затем)|\s+через\s+|[;\n])"""
        )

    fun answer(raw: String, facts: List<Fact>, follow: String = "", local: Boolean = true): Reply? {
        val text =
            raw.trim()
                .trimEnd('!', '.', '?', ' ')
                .replace(Regex("""(?iu)^(?:агент[ ,]+)?(?:пожалуйста[ ,]+)?"""), "")
                .replace(Regex("""(?iu)[ ,]+пожалуйста$"""), "")
                .trim()
        val key = text.key()
        if (key in setOf("отмена", "отмени", "не надо", "стоп")) return Reply("Отменено.")
        if (Secrets.matches(raw))
            return Reply("Похоже на секретные данные. Сообщение не сохранено и не отправлено.")
        if (key.startsWith("забудь ") || key.startsWith("удали из памяти ")) {
            val term =
                key.removePrefix("забудь ")
                    .removePrefix("удали из памяти ")
                    .removePrefix("про ")
                    .removePrefix("мой ")
                    .removePrefix("мою ")
                    .removePrefix("мое ")
            val found =
                if (term in setOf("все", "всю память")) facts
                else
                    facts.filter {
                        it.label.key().contains(term) ||
                            placeKey(it.title) == placeKey(term) ||
                            (term == "адрес" && placeKey(it.title) == "дом")
                    }
            return if (found.isEmpty()) Reply("Не нашёл такого факта. Проверь раздел «Память».")
            else Reply("Нашёл записей: ${found.size}. Подтверди удаление.", forget = found)
        }
        if (
            Regex(
                    """^(что ты (обо мне (помнишь|знаешь)|(помнишь|знаешь) обо мне)|покажи (мою )?память|что ты помнишь)$"""
                )
                .matches(key)
        ) {
            return Reply(
                if (facts.isEmpty())
                    "Пока ничего не записано. Скажи «Запомни…» или перенеси сводку из ChatGPT."
                else
                    facts.take(12).joinToString("\n") { "• ${it.label}" } +
                        if (facts.size > 12) "\nВсе записи доступны в разделе «Память»." else ""
            )
        }
        if (key in setOf("как меня зовут", "где я живу", "где моя дача", "какой мой адрес")) {
            val slot =
                when (key) {
                    "как меня зовут" -> "имя"
                    "где моя дача" -> "дача"
                    else -> "дом"
                }
            facts
                .firstOrNull { placeKey(it.title) == slot }
                ?.let {
                    return Reply(it.label)
                }
        }
        val explicit =
            Regex("""(?iu)^(?:запомни|сохрани в памяти|обнови в памяти)[,: ]+(?:что\s+)?(.+)""")
                .matchEntire(text)
        if (explicit != null) {
            val f = Memory.extract(explicit.groupValues[1], true)
            return if (f?.valid == true) Reply("Запомнил. ${f.label}", remember = listOf(f))
            else
                Reply(
                    "Не удалось записать факт. Укажи одно короткое значение без секретных данных."
                )
        }
        if (multiple.containsMatchIn(text)) return null
        val halfHour = text.replace(Regex("""(?iu)\b1[,.]5\s*час[а]?\b"""), "полтора часа")
        timer.matchEntire(halfHour.key())?.let { m ->
            val t = m.groupValues.drop(1).firstOrNull { it.isNotBlank() }.orEmpty()
            val n = seconds(t)
            return if (n != null && !Regex("""[-−]\s*\d|\d[.,:]\d""").containsMatchIn(halfHour))
                Reply(task = Task("timer", seconds = n))
            else
                Reply(
                    "На сколько поставить таймер? Например, «15 минут». Максимум 24 часа.",
                    follow = "timer",
                )
        }
        route.matchEntire(text)?.let { m ->
            val mode =
                when {
                    byBus.containsMatchIn(text) -> "mt"
                    walk.containsMatchIn(text) ||
                        key.startsWith("как дойти") ||
                        key.contains("пеший маршрут") -> "pd"
                    else -> "auto"
                }
            val dest =
                m.groupValues[1]
                    .replace(byBus, "")
                    .replace(walk, "")
                    .replace(car, "")
                    .trim()
                    .replace(Regex("""(?iu)^(?:до|в|к|на|ко)\s+(?:моей |моего |моему )?"""), "")
                    .trim()
            return routeTo(dest, mode, facts)
        }
        launch.matchEntire(text)?.let {
            val app = cleanAppName(it.groupValues[1])
            if (app.key() in setOf("", "приложение", "мне", "пожалуйста", "плиз"))
                return Reply("Какое приложение открыть?", follow = "app")
            if (app.length in 1..96 && !app.contains("://")) return Reply(task = Task("app", app))
        }
        if (follow == "timer" && !Regex("""[-−]\s*\d|\d[.,:]\d""").containsMatchIn(halfHour))
            seconds(halfHour.replaceFirst(Regex("""(?iu)^на\s+"""), ""))?.let {
                return Reply(task = Task("timer", seconds = it))
            }
        if (follow == "app" && text.length in 1..60 && '?' !in raw)
            return Reply(task = Task("app", text))
        if (follow.startsWith("route|") && text.length in 1..300 && '?' !in raw) {
            val (_, mode, alias) = follow.split("|", limit = 3)
            if (alias.isBlank()) return routeTo(text, mode, facts)
            val f = Memory.extract(text)?.takeIf { it.group == "Места" }
            val value = f?.value ?: text
            if (value.any { it.isDigit() } || value.contains(",") || f != null) {
                val save = Fact(alias.pretty(), value, "Места")
                return Reply("Запомнил. ${save.label}", Task("route", value, mode), listOf(save))
            }
            return Reply("Укажи адрес с городом и номером дома или координаты.", follow = follow)
        }
        if (local && mayRemember(text)) {
            Memory.extract(raw)
                ?.takeIf { it.valid }
                ?.let {
                    return Reply("Запомнил. ${it.label}", remember = listOf(it))
                }
            val hits = Memory.relevant(facts, text).filter { it.group != "Инструкции" }
            if (hits.isNotEmpty() && ('?' in raw || key.startsWith("где ")))
                return Reply(hits.take(4).joinToString("\n") { it.label })
        }
        return null
    }

    fun routeTo(dest: String, mode: String, facts: List<Fact>): Reply {
        val alias = placeKey(dest)
        if (alias.isEmpty()) return Reply("Куда проложить маршрут?", follow = "route|$mode|")
        val saved = facts.firstOrNull { it.group == "Места" && placeKey(it.title) == alias }
        if (saved == null && alias in setOf("дом", "работа", "дача", "университет"))
            return Reply(
                "У меня пока нет адреса «${alias.pretty()}». Пришли адрес или координаты, я запомню их и открою маршрут.",
                follow = "route|$mode|$alias",
            )
        return Reply(task = Task("route", saved?.value ?: dest, mode))
    }
}
