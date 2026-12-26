package dev.phone.agent

import java.util.UUID

val categories =
    listOf(
        "Обо мне",
        "Места",
        "Предпочтения",
        "Окружение",
        "Проекты",
        "Привычки",
        "Инструкции",
        "Другое",
    )

const val transferPrompt =
    """Составь на русском сводку того, что ты помнишь обо мне и что пригодится моему личному ассистенту. Используй только известные устойчивые факты, без домыслов. Не включай пароли, коды доступа, платёжные данные и устаревшие сведения. Разделы Markdown: ## Обо мне, ## Места, ## Предпочтения, ## Окружение, ## Проекты, ## Привычки, ## Инструкции. Под каждым заголовком перечисли по одному факту на строку в формате «- Короткое уникальное название: значение». Для мест используй названия Дом, Дача, Университет, Работа и известные адреса или координаты. Пропускай неизвестное. Не добавляй введение и заключение."""

fun uid(): String = UUID.randomUUID().toString()

fun String.key() = lowercase().replace('ё', 'е').replace(Regex("""[^\p{L}\d]+"""), " ").trim()

@androidx.annotation.Keep
data class Fact(
    val title: String,
    val value: String,
    val group: String = "Другое",
    val id: String = uid(),
    val time: Long = System.currentTimeMillis(),
) {
    val label
        get() = if (title == value || title == group) value else "$title: $value"

    val valid
        get() =
            title.length in 1..96 &&
                value.length in 1..1500 &&
                title.isNotBlank() &&
                value.isNotBlank() &&
                group in categories &&
                !Secrets.matches("$title $value") &&
                title.none { it.isISOControl() || it == ':' } &&
                value.none { it.isISOControl() }

    val slot
        get() =
            if (title in categories || title == value || title.key() in genericKeys)
                "text:" + value.key()
            else "name:" + (if (group == "Места") placeKey(title) else title.key())

    companion object {
        private val genericKeys =
            setOf(
                "люблю",
                "не люблю",
                "предпочитаю",
                "проект",
                "интерес",
                "увлечение",
                "факт",
                "хобби",
                "правило",
                "предпочтение",
            )
    }
}

object Secrets {
    private val markers =
        listOf(
                """\b(?:парол\p{L}*|пин(?:[\s-]*код)?|cvv\d*|cvc\d*|otp|pin|password|passcode|passphrase|bearer|токен\p{L}*|token|iban|бик|реквизит\p{L}*)\b""",
                """(?:смс|sms)[\s-]*код|код\s+(?:подтвержд|доступ|вход|из\s+смс|безопасност|карты)|\bкод\s*[:=—-]?\s*\d{3,8}\b|одноразов\p{L}*\s+код""",
                """(?:банковск\p{L}*|платежн\p{L}*|кредитн\p{L}*|дебетов\p{L}*|номер)\s+карт|карт[аыуе]\s*[:=—-]?\s*\d|счет[а]?\s*[:№]?\s*\d{6,}""",
                """(?:api|секретный|приватный)[\s_-]*(?:key|ключ)|sk-[a-z\d_-]{12,}|private key|access_token|refresh_token|(?:\d[ \t-]*){13,19}""",
                """(?:^|[\s:])\d{4,8}\s*[.!]?$""",
            )
            .map { Regex(it, RegexOption.IGNORE_CASE) }
    private val year = Regex("""(?:^|(?<=\s))(?:19|20)\d{2}$""")

    fun matches(text: String): Boolean {
        val normalized = text.replace('ё', 'е').replace('Ё', 'Е').trim()
        val check = if (normalized.length > 4) year.replace(normalized, "год") else normalized
        return markers.any { it.containsMatchIn(check) }
    }
}

private val home =
    setOf(
        "домой",
        "дома",
        "дом",
        "дому",
        "мой дом",
        "адрес дома",
        "домашний адрес",
        "место жительства",
        "мой адрес",
        "мой домашний адрес",
    )

fun placeKey(text: String): String =
    when (val k = text.key()) {
        in home -> "дом"
        "дачу",
        "дачи",
        "даче",
        "дача",
        "моя дача",
        "адрес дачи",
        "дачный адрес",
        "дачей" -> "дача"
        "работу",
        "работы",
        "работе",
        "работа",
        "офис",
        "офиса",
        "адрес работы" -> "работа"
        "универа",
        "универ",
        "университет",
        "университета",
        "вуз",
        "вуза",
        "адрес университета" -> "университет"
        else -> k
    }

fun String.pretty() = replaceFirstChar { it.uppercase() }

data class ImportResult(val facts: List<Fact>, val omitted: Int)

data class Merge(val all: List<Fact>, val changes: List<Fact>)

object Memory {
    fun merge(old: List<Fact>, new: List<Fact>): Merge {
        val map = old.associateByTo(linkedMapOf()) { it.slot }
        val changed = linkedSetOf<String>()
        val labels = old.associate { it.label.key() to it.slot }.toMutableMap()
        for (f in new.filter { it.valid }) {
            val existing = map[f.slot]
            if (
                existing != null &&
                    existing.value == f.value &&
                    existing.group == f.group &&
                    existing.title == f.title
            )
                continue
            if (labels[f.label.key()]?.let { it != f.slot } == true) continue
            if (existing != null) labels.remove(existing.label.key())
            labels[f.label.key()] = f.slot
            val record = if (existing == null) f else f.copy(id = existing.id)
            map[f.slot] = record
            changed += f.slot
        }
        return Merge(map.values.sortedByDescending { it.time }, changed.map { map.getValue(it) })
    }

    private val placeWords =
        Regex(
            """^(?:мой |моя |наш |наша |адрес |адрес моей |место )?(дом|дача|дачи|дома|работа|работы|университет|университета|офис|жительства|адрес|домашний адрес)$"""
        )

    fun classify(text: String): String {
        val k = text.key()
        return when {
            Regex("""\b(адрес|живу|дом|дач[аи]|офис|улица|ул|проспект)\b""").containsMatchIn(k) ->
                "Места"
            Regex("зовут|возраст|имя|учусь|родился|родилась|студент|учится").containsMatchIn(k) ->
                "Обо мне"
            Regex("обожаю|люблю|любит|нравится|предпоч|любим").containsMatchIn(k) -> "Предпочтения"
            Regex("друг|подруга|брат|сестра|семья|родители|мама|папа").containsMatchIn(k) ->
                "Окружение"
            Regex("проект|разрабатыва|программир|изучаю").containsMatchIn(k) -> "Проекты"
            Regex("обычно|часто|привыч|каждое|ежеднев").containsMatchIn(k) -> "Привычки"
            Regex("отвечай|обращайся|пиши |всегда |никогда ").containsMatchIn(k) -> "Инструкции"
            else -> "Другое"
        }
    }

    private val address =
        Regex(
            """(?iu)^(?:теперь\s+)?(?:(?:это\s+)?(?:мой|моя|наш|наша|у меня|новый|новая)\s+)?(?:адрес\s+(?:моей\s+)?)?(дач[аи]|дом[а]?|домашний адрес|адрес|работ[аы]|офис|университет[а]?)\s*(?:теперь\s+)?(?:находится\s+|расположен[а]?\s+)?(?:[=:—–-]\s*|это\s+|по адресу\s*[:,]?\s*|в\s+|на\s+)(.+)$"""
        )
    private val residence =
        Regex(
            """(?iu)^(?:теперь\s+)?я\s+(?:теперь\s+)?живу\s+(?:по адресу\s*[:,]?\s*|в\s+|на\s+)(.+)$"""
        )
    private val name =
        Regex("""(?iu)^(?:меня зовут|мо[её] имя|зови меня)\s*[:—-]?\s+([\p{L} -]{2,64})$""")
    private val favorite =
        Regex(
            """(?iu)^(?:теперь\s+)?(?:мо[йяеиё]\s+)?(любим(?:ый|ая|ое|ые)\s+[\p{L}-]+)\s+(?:теперь\s+)?(?:это\s+|[—–:-]\s*)?(.+)$"""
        )
    private val fields = Regex("""^([^:]{1,96}?)(?::\s*|\s+[—–-]\s+)(.+)$""")
    private val durable =
        Regex(
            """(?iu)^(?:я\s+)?(?:обычно|всегда|каждый день|предпочитаю|(?:не )?люблю|обожаю|учусь|работаю|занимаюсь|мне нравится|мне нравятся|мой любимый|моя любимая|мои любимые|у меня аллергия|отвечай мне|пиши мне)\s+.{2,}$"""
        )

    private fun clean(text: String) = text.trim().trimEnd('.', '!', ';').trim()

    fun extract(text: String, explicit: Boolean = false, hint: String? = null): Fact? {
        val line = clean(text)
        if (line.isBlank() || Secrets.matches(line) || line.length > 1500) return null
        if (
            !explicit &&
                ('?' in text ||
                    line.contains('\n') ||
                    line.contains("://") ||
                    line.contains("«") ||
                    Regex(
                            """(?iu)\b(?:сегодня|временно|на этой неделе|пока что|до завтра|на пару дней)\b"""
                        )
                        .containsMatchIn(line))
        )
            return null
        val match = address.matchEntire(line)
        if (match != null) {
            val key = match.groupValues[1].key()
            val place = if (key == "адрес") "дом" else placeKey(key)
            return Fact(place.pretty(), match.groupValues[2].trim(), "Места")
        }
        residence.matchEntire(line)?.let {
            return Fact("Дом", it.groupValues[1], "Места")
        }
        name.matchEntire(line)?.let {
            return Fact("Имя", it.groupValues[1], "Обо мне")
        }
        favorite.matchEntire(line)?.let {
            return Fact(it.groupValues[1].pretty(), it.groupValues[2], "Предпочтения")
        }
        val kv = fields.matchEntire(line)
        if (kv != null && (explicit || placeWords.matches(kv.groupValues[1].key()))) {
            val title = kv.groupValues[1].trim()
            val group =
                if (placeWords.matches(title.key()) && (hint == null || hint == "Места")) "Места"
                else hint ?: classify(line)
            return Fact(title, kv.groupValues[2].trim(), group)
        }
        if (!explicit && !durable.matches(line)) return null
        val group = hint ?: classify(line)
        return Fact(group, line, group)
    }

    fun parse(source: String): ImportResult {
        require(source.length <= 256 * 1024) { "Размер текста превышает 256 КБ" }
        var hint: String? = null
        var omitted = 0
        val facts = mutableListOf<Fact>()
        for (raw in source.removePrefix("\uFEFF").lineSequence()) {
            val line =
                raw.trim()
                    .replace('\t', ' ')
                    .replace("**", "")
                    .replace("__", "")
                    .replace("\u0060", "")
                    .replace(Regex("""^(?:[-*•+]|\d+[.)])\s+"""), "")
                    .trim()
            if (line.isBlank() || line == "---") continue
            val heading = line.trimStart('#', ' ').trimEnd(':').key()
            val section = categories.firstOrNull { it.key() == heading }
            if (line.startsWith("#") || section != null) {
                hint = section
                continue
            }
            if (Secrets.matches(line)) {
                omitted++
                continue
            }
            val pieces =
                if (
                    fields.matches(line) ||
                        address.matches(clean(line)) ||
                        residence.matches(clean(line))
                )
                    listOf(line)
                else line.split(Regex("""(?<=[.!?])\s+(?=[А-ЯЁA-Z])"""))
            for (p in pieces) {
                val f = extract(p, true, hint)
                if (f?.valid == true && facts.size < 1000) facts += f else omitted++
            }
        }
        // Distinct values for the same key must be reviewed, not silently overwritten.
        val clean = facts.distinctBy { it.slot to it.value.lowercase().trim() }
        return ImportResult(clean, omitted + facts.size - clean.size)
    }

    fun export(facts: List<Fact>): String =
        categories.joinToString("") { group ->
            val list = facts.filter { it.group == group && it.valid }
            if (list.isEmpty()) ""
            else "## $group\n" + list.joinToString("\n") { "- ${it.title}: ${it.value}" } + "\n\n"
        }

    private val common =
        setOf(
            "как",
            "что",
            "про",
            "это",
            "меня",
            "мне",
            "где",
            "моя",
            "мой",
            "для",
            "есть",
            "тебя",
            "какой",
            "какая",
            "пожалуйста",
            "или",
            "помнишь",
            "знаешь",
            "расскажи",
            "какие",
            "этот",
            "мои",
            "при",
            "все",
            "могу",
            "чем",
            "кто",
            "тоже",
            "твой",
            "надо",
            "можно",
        )

    private fun tokens(text: String) =
        text
            .key()
            .split(' ')
            .filter { it.length >= 3 && it !in common }
            .map { placeKey(it).take(5) }
            .toSet()

    fun relevant(facts: List<Fact>, query: String): List<Fact> {
        val terms = tokens(query)
        return facts
            .filter { it.valid }
            .map { fact ->
                val same = tokens(fact.label).intersect(terms).size
                val count = tokens(fact.title).intersect(terms).size
                val boost =
                    when {
                        fact.group == "Инструкции" -> 1
                        "зовут" in terms && fact.title.key() == "имя" -> 4
                        terms.any {
                            it.startsWith("люб") ||
                                it in
                                    setOf(
                                        "предп",
                                        "посов",
                                        "выбра",
                                        "заказ",
                                        "приго",
                                        "поест",
                                        "ужин",
                                        "обед",
                                        "еду",
                                        "завтр",
                                        "порек",
                                    )
                        } && fact.group == "Предпочтения" -> 1
                        else -> 0
                    }
                fact to (same * 2 + count * 3 + boost)
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .take(8)
            .map { it.first }
    }
}
