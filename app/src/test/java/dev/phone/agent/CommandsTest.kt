package dev.phone.agent

import org.junit.Assert.*
import org.junit.Test

class CommandsTest {
    private val saved =
        listOf(
            Fact("Дача", "Боровск, улица Полевая, 7", "Места"),
            Fact("Дом", "55.70,37.40", "Места"),
        )

    private fun answer(command: String, follow: String = "") =
        requireNotNull(Commands.answer(command, saved, follow))

    @Test
    fun timerPhrases() {
        for ((cmd, n) in
            mapOf(
                "засеки полтора часа" to 5400,
                "засеки полчаса" to 1800,
                "Таймер на 1,5 часа" to 5400,
                "Таймер на 1 час 15 минут!" to 4500,
                "Поставь мне таймер на тридцать две минуты" to 1920,
                "поставь таймер на 15 мин" to 900,
                "включи таймер на минуту" to 60,
                "Запусти таймер на 10 секунд" to 10,
                "Таймер на 24 часа" to 86400,
            )) {
            assertEquals(cmd, n, answer(cmd).task?.seconds)
        }
    }

    @Test
    fun timerClarification() {
        for (command in
            listOf(
                "Засеки 0 секунд",
                "Таймер на 25 часов",
                "Таймер на 999999999 секунд",
                "Таймер на -5 минут",
                "Таймер на 1.7 часа",
                "Таймер на 20",
                "Поставь таймер",
            )) {
            assertNull(command, answer(command).task)
            assertEquals("timer", answer(command).follow)
        }
        assertEquals(65, answer("1 минуту и 5 секунд", "timer").task?.seconds)
    }

    @Test
    fun spokenTimerFollowUp() {
        val follow = answer("Поставь таймер.").follow
        for (text in listOf("На десять минут.", "НА  10 МИНУТ!", "на 10 минут", "десять минут")) {
            assertEquals(text, Task("timer", seconds = 600), answer(text, follow).task)
        }
        for (text in listOf("На -10 минут", "На 1.2 минуты", "На 25 часов")) {
            assertNull(text, Commands.answer(text, saved, follow)?.task)
        }
    }

    @Test
    fun routePhrases() {
        assertEquals(
            Task("route", saved[0].value, "mt"),
            answer("Построй маршрут до дачи на автобусе").task,
        )
        assertEquals(Task("route", saved[1].value, "pd"), answer("Как дойти домой?").task)
        assertEquals(Task("route", saved[1].value, "auto"), answer("Проложи маршрут до дома").task)
        assertEquals(
            Task("route", "Казань, Кремль", "pd"),
            answer("Как добраться пешком до Казань, Кремль?").task,
        )
        assertEquals("route|auto|", answer("Построй маршрут").follow)
        assertEquals("route|mt|работа", answer("Как доехать на работу на метро?").follow)
        assertEquals("дом", placeKey("Мой дом"))
        assertEquals("дача", placeKey("на дачу".substringAfter(' ')))
    }

    @Test
    fun askOnceForUnknownPlace() {
        val ask = Commands.answer("Построй маршрут до дачи", emptyList())!!
        assertNull(ask.task)
        assertEquals("route|auto|дача", ask.follow)
        val reply = Commands.answer("55.76009,37.648801", emptyList(), ask.follow)!!
        assertEquals("Дача", reply.remember.single().title)
        assertEquals("55.76009,37.648801", reply.task?.target)
        assertEquals(reply.task, Commands.answer("Поехали на дачу", reply.remember)?.task)
        assertTrue(answer("Отмена", ask.follow).remember.isEmpty())
    }

    @Test
    fun launch() {
        assertEquals("Telegram", answer("Открой Telegram").task?.target)
        assertEquals("telegram", appKey("Телеграм"))
        assertEquals("youtube", appKey("Ютуб"))
        assertEquals("Настройки", answer("Запусти приложение Настройки").task?.target)
        assertNull(Commands.answer("Открой https://example.com", saved)?.task)
        assertNull(Commands.answer("Открой часы и поставь таймер на полчаса", saved)?.task)
        assertFalse(Task("anything", "test").valid)
    }

    @Test
    fun verifyMapParameters() {
        val point = Point.parse("55.76009, 37.648801")!!
        assertNull(Point.parse("91,37"))
        assertNull(Point.parse("12, -182"))
        val from = Point.parse("55.4 37.95")!!
        assertEquals(
            "yandexmaps://maps.yandex.ru/?rtext=55.4,37.95~55.76009,37.648801&rtt=mt",
            routeUrl(from, point, "mt", false),
        )
        assertEquals(
            "https://yandex.ru/maps/?mode=routes&rtext=55.4,37.95~55.76009,37.648801&rtt=pd",
            routeUrl(from, point, "pd", true),
        )
    }

    @Test
    fun forgetIsSeparateFromAnswer() {
        val forget = answer("Забудь про дачу")
        assertEquals(listOf(saved.first()), forget.forget)
        assertEquals(2, saved.size)
        assertTrue(answer("Что ты обо мне помнишь?").text.contains("Боровск"))
    }
}
