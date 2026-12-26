package dev.phone.agent

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith

// Extra, opt-in checks on a disposable emulator with a signed, non-debug install.
// Never pass -e phone emulator to a real device.
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    private val pkg = "dev.phone.agent"
    private val field = By.clazz("android.widget.EditText")
    private val start = "am start -W -n $pkg/dev.phone.agent.MainActivity"

    private fun find(selector: BySelector): UiObject2 =
        device.wait(Until.findObject(selector), 8000) ?: error("Missing selector $selector")

    private fun tap(text: String) = find(By.text(text)).click()

    private fun icon(text: String) = find(By.desc(text)).click()

    private fun snap(name: String) {
        Thread.sleep(800)
        device.executeShellCommand("screencap -p /sdcard/agent-$name.png")
    }

    private fun enter(text: String) {
        find(field).text = text
        icon("Отправить")
    }

    private fun open(request: String, expected: String) {
        enter(request)
        assertTrue("Expected $expected", device.wait(Until.hasObject(By.pkg(expected)), 12000))
        device.executeShellCommand(start)
        find(By.textContains("Открыл приложение «"))
    }

    private fun reveal(text: String) {
        repeat(5) {
            if (device.hasObject(By.text(text))) return
            val h = device.displayHeight
            device.swipe(200, h * 8 / 10, 200, h * 4 / 10, 25)
            Thread.sleep(380)
        }
        find(By.text(text))
    }

    @Before
    fun init() {
        Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("phone") == "emulator")
        Assume.assumeTrue(Build.MODEL.contains("sdk", true))
        Configurator.getInstance().waitForIdleTimeout = 250
        device.executeShellCommand("am force-stop $pkg")
        device.executeShellCommand(start)
        find(By.desc("Новый чат"))
    }

    @Test
    fun upgrade() {
        val existing = find(By.textContains("• Имя: Саша")).text
        assertTrue(existing.contains("Дача: 55.76009"))
        icon("Новый чат")
        enter("Как меня зовут?")
        find(By.text("Имя: Саша"))
        icon("Меню")
        Thread.sleep(650)
        tap("История")
        find(By.text("Поиск по диалогам"))
        assertTrue(device.findObjects(By.text("Что ты обо мне помнишь?")).size >= 2)
    }

    @Test
    fun keyboard() {
        icon("Новый чат")
        find(By.text("Маршрут"))
        find(field).click()
        find(By.text("Чем помочь?"))
        assertTrue(device.wait(Until.gone(By.text("Маршрут")), 8000))
        assertFalse(device.hasObject(By.textContains("Подключить ChatGPT")))
        snap("typing")
        find(field).text = "Открой, пожалуйста, деливери"
        snap("draft")
        device.pressBack()
        find(By.text("Маршрут"))
        snap("closed")
    }

    @Test
    fun apps() {
        icon("Новый чат")
        open("открой пожалуйста хсе апп икс", "dev.phone.agent.fixture.hse")
        open("открой деливери", "dev.phone.agent.fixture.delivery")
        open("открой телегу", "org.telegram.messenger.web")
        find(By.text("Открыл приложение «Telegram»."))
        snap("opened")
    }

    @Test
    fun rememberChoice() {
        icon("Новый чат")
        enter("Открой проверочное имя")
        find(By.text("Какое приложение открыть?"))
        val search = device.wait(Until.findObjects(field), 3000).last()
        search.text = "Delivery"
        find(By.text("dev.phone.agent.fixture.delivery"))
        snap("chooser")
        tap("dev.phone.agent.fixture.delivery")
        find(By.pkg("dev.phone.agent.fixture.delivery"))
        device.executeShellCommand(start)
        find(By.text("Открыл приложение «Delivery»."))
        device.executeShellCommand("am force-stop $pkg")
        device.executeShellCommand(start)
        find(By.desc("Новый чат"))
        open("Открой проверочное имя", "dev.phone.agent.fixture.delivery")
        icon("Меню")
        Thread.sleep(650)
        tap("Настройки")
        find(By.desc("Назад"))
        Thread.sleep(450)
        reveal("Добавить название")
        icon("Удалить название проверочное имя")
        tap("Удалить")
        find(By.textContains("Если подойдут несколько приложений"))
    }

    @Test
    fun diagnostics() {
        device.executeShellCommand("pm grant $pkg android.permission.RECORD_AUDIO")
        icon("Меню")
        Thread.sleep(650)
        tap("Настройки")
        find(By.desc("Назад"))
        Thread.sleep(450)
        reveal("Диагностика голоса")
        tap("Диагностика голоса")
        find(By.text("Микрофон агента · разрешён"))
        Thread.sleep(5500)
        snap("voice")
        tap("Готово")
        tap("Системное окно")
        Thread.sleep(500)
        icon("Назад")
        icon("Говорить")
        assertTrue(device.wait(Until.hasObject(By.pkg("com.google.android.tts")), 8000))
        device.pressBack()
        device.executeShellCommand(start)
        find(By.desc("Говорить"))
        icon("Меню")
        Thread.sleep(650)
        tap("Настройки")
        find(By.desc("Назад"))
        Thread.sleep(450)
        reveal("Голосовой ввод")
        tap("Авто")
        Thread.sleep(400)
    }
}
