package dev.phone.agent

import android.graphics.Point
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// Opt-in only. Run against the signed package on a disposable phone AVD with a local test profile.
@RunWith(AndroidJUnit4::class)
class FloatingTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val pkg = "dev.phone.agent"
    private val field = By.clazz("android.widget.EditText")
    private val clock = "com.google.android.deskclock"
    private val planet = By.desc("Открыть окно агента")
    private val minimize = By.desc("Свернуть")

    @Before
    fun init() {
        Assume.assumeTrue(
            InstrumentationRegistry.getArguments().getString("floating") == "emulator"
        )
        Assume.assumeTrue(Build.MODEL.contains("sdk", true))
        Configurator.getInstance().waitForIdleTimeout = 280
    }

    private fun shell(command: String) = device.executeShellCommand(command)

    private fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), 10000) ?: error("Missing selector $selector")

    private fun tap(text: String) = find(By.text(text)).click()

    private fun icon(text: String) = find(By.desc(text)).click()

    private fun type(text: String) {
        find(field).text = text
    }

    private fun send(text: String) {
        type(text)
        icon("Отправить")
    }

    private fun waitGone(sel: BySelector) {
        assertTrue("Still visible: $sel", device.wait(Until.gone(sel), 6000))
    }

    private fun snap(name: String) {
        Thread.sleep(800)
        shell("screencap -p /sdcard/agent-float-$name.png")
    }

    private fun main() {
        shell("am start -W -n $pkg/.MainActivity")
        find(By.desc("Меню"))
    }

    private fun menuPage(title: String) {
        main()
        icon("Меню")
        Thread.sleep(640)
        reveal(title)
        tap(title)
        find(By.desc("Назад"))
        Thread.sleep(450)
    }

    private fun reveal(text: String) {
        val h = device.displayHeight
        repeat(5) {
            if (device.hasObject(By.text(text))) return
            device.swipe(200, h * 8 / 10, 200, h * 4 / 10, 25)
            Thread.sleep(390)
        }
        find(By.text(text))
    }

    private fun clock() {
        shell(
            "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $clock"
        )
        find(By.pkg(clock))
    }

    private fun overlay() {
        shell(
            "am start -W -a $pkg.SHOW_ASSISTANT -p $pkg --es android.intent.extra.TEXT 'Открой настройки'"
        )
        find(minimize)
    }

    private fun backToClock() {
        waitGone(minimize)
        find(By.pkg(clock))
        var focus = ""
        repeat(25) {
            focus =
                shell(
                        if (Build.VERSION.SDK_INT < 30) "dumpsys window"
                        else "dumpsys window displays"
                    )
                    .lineSequence()
                    .firstOrNull { it.contains("mCurrentFocus=") }
                    .orEmpty()
            if (focus.contains(clock)) return
            Thread.sleep(100)
        }
        fail("Clock is not focused after closing the assistant. Focus was $focus")
    }

    @Test
    fun previewAndDiagnostics() {
        menuPage("Быстрый вызов")
        tap("Попробовать окно")
        find(minimize).click()
        waitGone(minimize)
        reveal("Диагностика вызова")
        tap("Диагностика вызова")
        find(By.text("Запрос · Проверка"))
        find(By.textContains("Окно показано ·"))
        tap("Готово")
        icon("Назад")
    }

    private fun selectMode(label: String) {
        menuPage("Настройки")
        reveal("Диагностика голоса")
        val expected =
            By.textContains(
                when (label) {
                    "Системное окно" -> "Ввод в отдельном окне Android"
                    "Системная служба" -> "Выбранная в Android служба"
                    else -> "Сначала на телефоне"
                }
            )
        // A fling can still be settling when Compose first exposes the chip.
        repeat(3) {
            if (!device.hasObject(expected)) {
                val point = find(By.text(label)).visibleCenter
                Thread.sleep(240)
                if (find(By.text(label)).visibleCenter == point) {
                    tap(label)
                    device.wait(Until.hasObject(expected), 1500)
                }
            }
        }
        find(expected)
        icon("Назад")
        find(field)
    }

    @Test
    fun quickVoice() {
        // Dedicated Google APIs AVD in Auto mode. Only open and cancel the system UI.
        selectMode("Системное окно")
        try {
            clock()
            overlay()
            icon("Новый чат")
            for (button in listOf("Говорить", "Голосовой диалог")) {
                icon(button)
                find(By.pkg("com.google.android.tts"))
                device.pressBack()
                find(By.desc("Говорить"))
            }
            find(minimize).click()
            backToClock()
        } finally {
            selectMode("Авто")
        }
    }

    @Test
    fun conversation() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("dialog") == "emulator")
        val fixture = "dev.phone.agent.fixture.voice"
        check(shell("pm path $fixture").contains("package:"))
        fun setting(key: String) = shell("settings get secure $key").trim()
        val synth = setting("tts_default_synth")
        val recognizer = setting("voice_recognition_service")
        fun change(key: String, value: String) {
            if (value.isBlank() || value == "null") shell("settings delete secure $key")
            else shell("settings put secure $key $value")
        }
        fun scene(name: String) {
            shell("am broadcast -n $fixture/.Script --es mode $name")
        }
        fun startVoice(name: String) {
            scene(name)
            icon("Голосовой диалог")
        }
        val paused = By.text("Продолжить")
        shell("am force-stop $pkg")
        try {
            change("tts_default_synth", fixture)
            change("voice_recognition_service", "$fixture/.Script\$Listener")
            shell("pm grant $fixture android.permission.RECORD_AUDIO")
            shell("pm grant $pkg android.permission.RECORD_AUDIO")
            selectMode("Системная служба")
            icon("Новый чат")
            startVoice("hold")
            find(By.text("Слушаю"))
            snap("listening")
            tap("Пауза")
            find(paused)
            scene("controls")
            tap("Продолжить")
            find(By.text("Слушаю"))
            find(paused)
            tap("Продолжить")
            find(field)
            assertFalse(device.hasObject(By.text("Стоп")))
            startVoice("silent")
            find(By.textContains("Не расслышал"))
            tap("ОК")
            startVoice("broken")
            find(By.textContains("На сколько поставить таймер"))
            find(paused)
            if (device.hasObject(By.text("ОК"))) tap("ОК")
            tap("Завершить")
            icon("Новый чат")
            startVoice("interrupt")
            find(By.text("Перебить"))
            snap("speaking")
            tap("Перебить")
            find(paused)
            tap("Завершить")
            find(field)
            clock()
            overlay()
            icon("Новый чат")
            startVoice("hold")
            find(By.text("Слушаю"))
            snap("dialog")
            find(minimize).click()
            backToClock()
            overlay()
            find(field)
            startVoice("apps")
            find(By.textContains("Какое приложение открыть?"))
            find(By.pkg("org.telegram.messenger.web"))
            waitGone(minimize)
            main()
            find(By.text("Открыл приложение «Telegram»."))
            find(field)
            assertFalse(device.hasObject(By.text("Завершить")))
        } finally {
            shell("am force-stop $pkg")
            change("voice_recognition_service", recognizer)
            change("tts_default_synth", synth)
            selectMode("Авто")
        }
    }

    @Test
    fun panelSharesState() {
        clock()
        overlay()
        icon("Новый чат")
        find(By.text("Чем помочь?"))
        assertTrue(find(field).text.isNullOrEmpty() || find(field).text == "Сообщение…")
        snap("panel")
        find(field).click()
        type("Как меня зовут?")
        assertTrue(
            device.wait(Until.hasObject(By.pkg("com.google.android.inputmethod.latin")), 8000)
        )
        snap("typing")
        icon("Развернуть чат")
        waitGone(minimize)
        find(By.desc("Меню"))
        assertEquals("Как меня зовут?", find(field).text)
        clock()
        overlay()
        assertEquals("Как меня зовут?", find(field).text)
        icon("Отправить")
        find(By.text("Имя: Саша"))
        snap("answer")
        find(minimize).click()
        backToClock()
        main()
        find(By.text("Имя: Саша"))
    }

    @Test
    fun quickActions() {
        clock()
        overlay()
        icon("Новый чат")
        send("Открой проверочное имя")
        find(By.text("Какое приложение открыть?"))
        tap("Отмена")
        find(minimize)
        send("Открой телегу")
        find(By.pkg("org.telegram.messenger.web"))
        waitGone(minimize)
        clock()
        overlay()
        find(By.text("Открыл приложение «Telegram»."))
        device.pressBack()
        backToClock()
    }

    @Test
    fun dismissAndReopen() {
        clock()
        overlay()
        icon("Новый чат")
        type("Черновик")
        device.click(device.displayWidth / 2, device.displayHeight / 6)
        backToClock()
        overlay()
        assertEquals("Черновик", find(field).text)
        val top = find(minimize).visibleCenter.y
        device.swipe(
            device.displayWidth / 2,
            top,
            device.displayWidth / 2,
            top + device.displayHeight / 3,
            22,
        )
        backToClock()
        overlay()
        icon("Новый чат")
        find(minimize).click()
        backToClock()
    }

    // On the API 26 AVD, UiAutomator sometimes omits a visible right-edge overlay.
    // Read the displayed window bounds in the test process and tap the actual centre.
    private fun oreoPlanet(): Point? {
        val window =
            shell("dumpsys window windows").split("Window #").firstOrNull {
                it.substringBefore('\n').contains("Планета агента") &&
                    it.contains("package=$pkg ") &&
                    it.contains("Surface: shown=true")
            } ?: return null
        val frame =
            Regex("""mFrame=\[(\d+),(\d+)]\[(\d+),(\d+)]""").find(window)
                ?: error("No bounds for visible overlay")
        val (left, top, right, bottom) = frame.groupValues.drop(1).map { it.toInt() }
        return Point((left + right) / 2, (top + bottom) / 2)
    }

    private fun planetCenter(): Point {
        if (Build.VERSION.SDK_INT != 26) return find(planet).visibleCenter
        repeat(30) {
            oreoPlanet()?.let {
                return it
            }
            Thread.sleep(100)
        }
        error("Planet window is not visible")
    }

    @Test
    fun draggablePlanet() {
        // Requires manual overlay opt-in on this emulator. No appops grants on a user's device.
        clock()
        val point = planetCenter()
        val w = device.displayWidth
        val h = device.displayHeight
        val target = if (point.x > w / 2) w / 5 else w * 4 / 5
        device.swipe(point.x, point.y, target, h / 3, 26)
        Thread.sleep(680)
        val dragged = planetCenter()
        assertTrue(if (target < w / 2) dragged.x < w / 6 else dragged.x > w * 5 / 6)
        snap("planet")
        if (Build.VERSION.SDK_INT == 26) device.click(dragged.x, dragged.y)
        else find(planet).click()
        find(minimize)
        if (Build.VERSION.SDK_INT == 26) assertNull(oreoPlanet()) else waitGone(planet)
        find(minimize).click()
        backToClock()
        val restored = planetCenter()
        assertTrue(kotlin.math.abs(restored.y - dragged.y) < 5)
        assertTrue(kotlin.math.abs(restored.x - dragged.x) < 5)
    }
}
