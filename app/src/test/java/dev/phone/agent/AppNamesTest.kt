package dev.phone.agent

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test

class AppNamesTest {
    private val hse = AppInfo("demo.hse", "HSE App X")
    private val food = AppInfo("demo.delivery", "Delivery")
    private val telegram = AppInfo(telegramPackages.first(), "Custom icon", "Telegram")
    private val web = AppInfo(telegramPackages.last(), "Telegram")
    private val tx = AppInfo(telegramX, "Telegram X")
    private val catalog = listOf(hse, food, telegram, tx, AppInfo("demo.spotify", "Spotify"))

    @Test
    fun politeCommandsAndCyrillic() {
        for ((request, app) in
            listOf(
                "открой пожалуйста хсе апп икс" to hse,
                "Пожалуйста, открой мне приложение «Вышка»!" to hse,
                "Запусти, пожалуйста, ХСЭ ап икс." to hse,
                "открой HSE app x" to hse,
                "открой приложение деливери, пожалуйста" to food,
                "Агент, запусти мне деливери клаб" to food,
                "Открой ТГ" to telegram,
                "Открой телегу" to telegram,
                "открой Телеграмм" to telegram,
                "Открой Telegram X" to tx,
                "Открой Телеграм икс" to tx,
                "Запусти спотик" to catalog.last(),
            )) {
            val task = Commands.answer(request, emptyList(), local = false)?.task
            assertEquals(request, "app", task?.type)
            assertFalse(task!!.target.contains("пожалуйста", true))
            assertEquals(
                request,
                Matches(listOf(app), true),
                matchApps(task.target, catalog, emptyMap()),
            )
        }
        assertEquals("app", Commands.answer("Открой, пожалуйста, приложение", emptyList())?.follow)
        assertNull(Commands.answer("Не открывай телегу", emptyList())?.task)
    }

    @Test
    fun multipleClientsAreNeverGuessed() {
        val both = catalog + web
        assertEquals(Matches(listOf(telegram, web), false), matchApps("тг", both, emptyMap()))
        assertEquals(Matches(listOf(web), true), matchApps("телегу", listOf(web, tx), emptyMap()))
        assertEquals(Matches(listOf(tx), false), matchApps("телега", listOf(tx), emptyMap()))
        assertEquals(
            Matches(listOf(telegram), true),
            matchApps("telegram", catalog + telegram, emptyMap()),
        )
        val mapped = mapOf("телегу" to tx.pkg)
        assertEquals(Matches(listOf(tx), true), matchApps("тг", both, mapped))
        assertFalse(matchApps("телеграм", listOf(telegram), mapped).auto)
    }

    @Test
    fun nearMatchesRequireConfirmationUntilTaught() {
        val fuzzy = matchApps("деливреи", catalog, emptyMap())
        assertFalse(fuzzy.auto)
        assertTrue(food in fuzzy.apps)
        val local = AppInfo("local", "Maxima")
        assertEquals(Matches(listOf(local), false), matchApps("максима", listOf(local), emptyMap()))
        assertEquals(
            Matches(listOf(hse), true),
            matchApps("универ", catalog, mapOf("Универ" to hse.pkg)),
        )
        assertTrue(matchApps("универ", catalog, emptyMap()).apps.isEmpty())
        assertFalse(matchApps("дел", catalog, emptyMap()).auto)
        assertTrue(matchApps("!!", catalog, emptyMap()).apps.isEmpty())
    }

    @Test
    fun oldProfilesAndSettingsHaveNewDefaults() {
        val gson = Gson()
        val p =
            gson.fromJson("""{"facts":[],"model":"demo","skipIntro":true}""", Profile::class.java)
        assertTrue(p.appAliases.isEmpty())
        assertEquals("demo", p.model)
        val prefs =
            gson.fromJson(
                """{"host":"same","seen":true,"active":"demo"}""",
                Preferences::class.java,
            )
        assertEquals("auto", prefs.voiceMode)
        assertEquals("demo", prefs.active)
        assertEquals("same", prefs.host)
    }
}
