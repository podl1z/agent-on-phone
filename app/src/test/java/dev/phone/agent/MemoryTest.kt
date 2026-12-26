package dev.phone.agent

import org.junit.Assert.*
import org.junit.Test

class MemoryTest {
    @Test
    fun conflictsAreVisibleBeforeApproval() {
        val result = Memory.parse("- Имя: Анна\n- Имя: Анна\n- Имя: Даша")
        assertEquals(2, result.facts.size)
        assertEquals(1, result.omitted)
        assertEquals(1, result.facts.map { it.slot }.distinct().size)
    }

    @Test
    fun preferenceUpdateAndProgrammingQuestion() {
        assertFalse(Secrets.matches("Напиши код для проверки чисел"))
        val old = Memory.extract("Мой любимый цвет синий")!!
        val fresh = Memory.extract("Мой любимый цвет теперь зелёный")!!
        val saved = Memory.merge(listOf(old), listOf(fresh)).all
        assertEquals("зелёный", saved.single().value)
        assertEquals("Любимый цвет", saved.single().title)
        assertEquals(old.id, saved.single().id)
        assertFalse(Secrets.matches("Дача: 55.760099 37.648801"))
        assertEquals(1, Memory.parse("Дача: ул. Парковая, 29").facts.size)
    }

    @Test
    fun headingsLabelsBullets() {
        val src =
            """
            ## Места
            - Дача: 55.76009, 37.648801
            ## Обо мне
            - **Имя:** Андрей
            2. Имя: Андрей
            - Пароль: demo
            ## Привычки
            • Обычно рано встаю
            - Пью много воды
            """
                .trimIndent()
        val r = Memory.parse(src)
        assertEquals(2, r.omitted)
        assertEquals(4, r.facts.size)
        assertEquals(2, r.facts.count { it.group == "Привычки" })
        assertEquals("Андрей", r.facts.first { it.title == "Имя" }.value)
        val again = Memory.parse(Memory.export(r.facts))
        assertEquals(r.facts.map { it.label }.toSet(), again.facts.map { it.label }.toSet())
    }

    @Test
    fun secretsNeverImported() {
        val denied =
            listOf(
                "код подтверждения 3579",
                "пароль от почты: hidden",
                "CVV: 999",
                "CVC: 443",
                "PIN-код 8765",
                "номер карты: 4242 4242 4242 4242",
                "личный ключ: sk-democredentialvalue",
                "my password is demo",
                "Код из СМС: 1432",
                "Мой банковский счёт 12345678901234567890",
                "банковская карта 1234",
                "одноразовый код: 1122",
                "API_KEY: demo",
                "Пин-код от телефона: 5432",
            )
        denied.forEach {
            assertTrue(it, Secrets.matches(it))
            assertTrue(it, Memory.parse("- $it").facts.isEmpty())
            assertTrue(it, Commands.answer("Запомни $it", emptyList())!!.remember.isEmpty())
        }
        assertFalse(Secrets.matches("Саша, 2004"))
        assertFalse(Secrets.matches("Мой адрес: Садовая, дом 15"))
    }

    @Test
    fun cannotSmuggleSecretInMemoryTool() {
        assertFalse(Fact("Пароль", "sample").valid)
        assertFalse(Fact("Дом", "текст\n## Места").valid)
        assertFalse(Fact(" ", "sample").valid)
        assertTrue(Memory.merge(emptyList(), listOf(Fact("CVV", "123"))).all.isEmpty())
    }

    @Test
    fun preservesTitleAndIdOnChange() {
        val a = Memory.extract("Меня зовут Виталий")!!
        val b = Memory.extract("Меня зовут Пётр")!!
        val result = Memory.merge(listOf(a), listOf(b))
        assertEquals(a.id, result.all.single().id)
        assertEquals("Пётр", result.all.single().value)
        assertTrue(Memory.merge(result.all, listOf(b)).changes.isEmpty())
        val p = Memory.extract("Дача: Боровск, Цветочная улица, 4")!!
        val q = Memory.extract("Моя дача теперь в Калуге, улица Примерная, 4")!!
        assertEquals(
            "Калуге, улица Примерная, 4",
            Memory.merge(listOf(p), listOf(q)).all.single().value,
        )
    }

    @Test
    fun factsAndRetrieval() {
        val named = Memory.extract("Меня зовут Алексей")!!
        val hobbies = Memory.extract("Я люблю кофе")!!
        val addr = Memory.extract("Я живу по адресу Нижний Новгород, Лесная, 1")!!
        val all = listOf(named, hobbies, addr)
        assertEquals(listOf(named), Memory.relevant(all, "Напомни, как меня зовут?"))
        assertEquals(listOf(hobbies), Memory.relevant(all, "Я люблю кофе?"))
        assertTrue(Memory.relevant(all, "Сколько будет два плюс два?").isEmpty())
        assertNull(Memory.extract("Я люблю кофе?"))
        assertNull(Memory.extract("Запусти таймер"))
        assertFalse(mayRemember("Не запоминай, я люблю мёд."))
        assertFalse(mayRemember("Не сохраняй мой адрес"))
    }

    @Test
    fun unicodeAndLimits() {
        assertTrue(Memory.parse("\uFEFF## Обо мне\r\n- Имя: Ёлка\r\n").facts.single().valid)
        assertTrue(Memory.parse("ab".repeat(900)).facts.isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            Memory.parse("a".repeat(256 * 1024 + 1))
        }
    }
}
