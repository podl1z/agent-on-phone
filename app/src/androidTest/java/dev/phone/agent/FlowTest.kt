package dev.phone.agent

import android.content.Intent
import android.provider.AlarmClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.net.Socket
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlowTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val ctx = instrumentation.targetContext

    @Test
    fun loginCallbackAndInferenceOnAndroid() {
        runBlocking {
            val key = RSAKeyGenerator(2048).keyID("test").generate()
            val keys = JWKSet(key.toPublicJWK()).toString()
            val client = "oaiapp_mock"
            var nonce = ""
            var challenge = ""
            val http =
                OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val reply =
                            when (request.url.encodedPath) {
                                "/api/accounts/oauth/token" -> {
                                    val form = request.body as FormBody
                                    val args =
                                        (0 until form.size).associate {
                                            form.name(it) to form.value(it)
                                        }
                                    check(args["client_id"] == client && args["code"] == "demo")
                                    check(sha(args.getValue("code_verifier")) == challenge)
                                    val claims =
                                        JWTClaimsSet.Builder()
                                            .subject("user")
                                            .issuer("https://auth.openai.com")
                                            .audience(client)
                                            .issueTime(Date())
                                            .expirationTime(
                                                Date(System.currentTimeMillis() + 60000)
                                            )
                                            .claim("nonce", nonce)
                                            .claim("email", "test@example.invalid")
                                            .build()
                                    val token =
                                        SignedJWT(
                                                JWSHeader.Builder(JWSAlgorithm.RS256)
                                                    .keyID("test")
                                                    .build(),
                                                claims,
                                            )
                                            .apply {
                                                sign(RSASSASigner(key))
                                            }
                                            .serialize()
                                    """{"access_token":"fake","token_type":"Bearer","scope":"openid resource.invoke chatgpt.tokens.use.direct","id_token":"$token","expires_in":900}"""
                                }
                                "/.well-known/jwks.json" -> keys
                                "/v1/models" ->
                                    """{"models":[{"slug":"demo","display_name":"Demo","visibility":"list"}]}"""
                                "/v1/responses" -> {
                                    check(request.header("Authorization") == "Bearer fake")
                                    "data: {\"type\":\"response.output_text.delta\",\"delta\":\"Привет\"}\n\n" +
                                        "data: {\"type\":\"response.completed\",\"response\":{\"status\":\"completed\",\"output\":[]}}\n\n"
                                }
                                else -> error("Unexpected request")
                            }
                        Response.Builder()
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .request(request)
                            .body(reply.toResponseBody())
                            .build()
                    }
                    .build()
            val network = Network(http)
            val auth = Auth(network)
            val session =
                withTimeout(12_000) {
                    auth.login("urn:uuid:" + uid(), null, false) { link ->
                        val url = link.toHttpUrl()
                        nonce = url.queryParameter("nonce")!!
                        challenge = url.queryParameter("code_challenge")!!
                        val port = url.queryParameter("redirect_uri")!!.toHttpUrl().port
                        val state = url.queryParameter("state")!!
                        launch(Dispatchers.IO) {
                            Socket("127.0.0.1", port).use { socket ->
                                val path = "/auth/callback?state=$state&client_id=$client&code=demo"
                                socket
                                    .getOutputStream()
                                    .write(
                                        "GET $path HTTP/1.1\r\nHost: 127.0.0.1:$port\r\n\r\n"
                                            .toByteArray()
                                    )
                                check(
                                    socket
                                        .getInputStream()
                                        .bufferedReader()
                                        .readLine()
                                        .contains("200")
                                )
                            }
                        }
                    }
                }
            assertTrue(session.enabled)
            assertEquals("user", session.account.subject)
            assertEquals(client, session.account.client)
            val assistant = Assistant(network)
            val model = assistant.models(session).single()
            val answer = assistant.chat(session, model.id, emptyList(), "Привет", emptyList()) {}
            assertEquals("Привет", answer.text)
        }
    }

    @Test
    fun encryptedPersistenceAndIsolation() {
        val dbName = "test-${uid()}.db"
        val alias = "test." + uid()
        val account = Registration("demo", "demo-user", "test@example.invalid")
        val session =
            Session(
                account,
                "dummy-access",
                "dummy-refresh",
                "dummy-id",
                123,
                listOf("chatgpt.tokens.use.direct"),
            )
        val msg = Dialog(listOf(Message("unique-message-893", true)))
        val fact = Fact("Дача", "unique-value-private", "Места")
        try {
            Store(ctx, dbName, alias).apply {
                save(session)
                save(
                    Preferences(
                        active = account.key,
                        accounts = listOf(account),
                        voiceMode = "window",
                    )
                )
                save(
                    account.key,
                    Profile(
                        facts = listOf(fact),
                        appAliases = mapOf("my-secret-alias" to "my.secret.package"),
                    ),
                )
                save(account.key, msg)
                close()
            }
            val raw = ctx.getDatabasePath(dbName).readBytes().toString(Charsets.ISO_8859_1)
            listOf(
                    "unique-value-private",
                    "dummy-access",
                    "unique-message-893",
                    "dummy-refresh",
                    "test@example.invalid",
                    "my-secret-alias",
                    "my.secret.package",
                )
                .forEach {
                    assertFalse(raw.contains(it))
                }
            Store(ctx, dbName, alias).apply {
                assertEquals(session, session(account.key))
                assertEquals(account, preferences().accounts.single())
                assertEquals("window", preferences().voiceMode)
                assertEquals(
                    "my.secret.package",
                    profile(account.key).appAliases["my-secret-alias"],
                )
                assertTrue(profile("local").appAliases.isEmpty())
                assertEquals(msg, dialogs(account.key).single())
                assertEquals(fact, profile(account.key).facts.single())
                assertTrue(profile("local").facts.isEmpty())
                assertTrue(dialogs("other").isEmpty())
                dropSession(account.key)
                assertNull(session(account.key))
                remove(account.key, msg)
                assertTrue(dialogs(account.key).isEmpty())
                close()
            }
        } finally {
            ctx.deleteDatabase(dbName)
            java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(alias)
            }
        }
    }

    @Test
    fun longConversationsSurviveReopenAndDelete() {
        val alias = "test." + uid()
        val dbName = "$alias.db"
        val large = Dialog(List(90) { Message("Обсуждение на русском языке $it ".repeat(600)) })
        try {
            Store(ctx, dbName, alias).apply {
                save("local", large)
                close()
            }
            Store(ctx, dbName, alias).apply {
                assertEquals(large, dialogs("local").single())
                // Include sizes either side of the provider call and SQLite row boundaries.
                for (length in listOf(32767, 32768, 32769, 262143, 262144, 262145)) {
                    val empty = large.copy(messages = listOf(Message("")))
                    val overhead = com.google.gson.Gson().toJson(empty).toByteArray().size
                    val text = "a".repeat(length - overhead)
                    val dialog =
                        empty.copy(messages = listOf(empty.messages.single().copy(content = text)))
                    save("local", dialog)
                    assertEquals(dialog, dialogs("local").single())
                }
                save("local", large.copy(messages = listOf(Message("short"))))
                assertEquals("short", dialogs("local").single().messages.single().content)
                remove("local", large)
                assertTrue(dialogs("local").isEmpty())
                close()
            }
        } finally {
            ctx.deleteDatabase(dbName)
            java.security.KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry(alias)
            }
        }
    }

    @Test
    fun intents() = runBlocking {
        val phone = Phone(ctx)
        val t = phone.prepare(Task("timer", seconds = 143)).choices.single().intent
        assertEquals(AlarmClock.ACTION_SET_TIMER, t.action)
        assertEquals(143, t.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
        val r = phone.prepare(Task("route", "55.75,37.61", "mt"), "55.65,37.67").choices.single()
        assertEquals("55.65,37.67~55.75,37.61", r.intent.data?.getQueryParameter("rtext"))
        assertEquals("mt", r.intent.data?.getQueryParameter("rtt"))
        assertTrue(r.web.startsWith("https://yandex.ru/maps/"))
        assertEquals(Intent.ACTION_VIEW, Phone.webOnly(r.web).action)
    }

    @Test
    fun backgroundActionsRequireConfirmation() = runBlocking {
        withContext(Dispatchers.Main) {
            val agent = (ctx.applicationContext as AgentApp).agent
            suspend fun waitUntilIdle() =
                withTimeout(8000) {
                    while (agent.working) delay(15)
                }
            waitUntilIdle()
            assertTrue(agent.loaded)
            val task = Task("timer", seconds = 143)
            // No activity is running. Nothing in this test actually sets a timer.
            agent.execute(task)
            agent.leaveChat()
            waitUntilIdle()
            val resume = agent.pending as Pending.Resume
            assertEquals(143, resume.option.intent.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
            agent.cancel()
            assertNull(agent.pending)

            agent.execute(task)
            waitUntilIdle()
            val ready = agent.pending as Pending.Launch
            agent.leaveChat()
            val deferred = agent.pending as Pending.Resume
            assertSame(ready.option, deferred.option)
            agent.choose(deferred.option)
            assertSame(ready.option, (agent.pending as Pending.Launch).option)
            agent.cancel()
        }
    }

    // Explicitly opt in only on a fresh, disposable emulator.
    @Test
    fun dialogTimerFollowUp() = runBlocking {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("dialog") == "emulator" &&
                android.os.Build.MODEL.contains("sdk", true)
        )
        withContext(Dispatchers.Main) {
            val agent = (ctx.applicationContext as AgentApp).agent
            withTimeout(8000) { while (agent.working) delay(15) }
            check(agent.loaded && agent.registration == null)
            agent.newChat()
            val question = agent.dialogTurn("Поставь таймер")
            assertTrue(question?.contains("На сколько") == true)
            assertEquals("timer", agent.current.messages.last().follow)
            assertNull(agent.speech)
            assertNull(agent.dialogTurn("На десять минут"))
            val action = (agent.pending as Pending.Launch).option.intent
            assertEquals(AlarmClock.ACTION_SET_TIMER, action.action)
            assertEquals(600, action.getIntExtra(AlarmClock.EXTRA_LENGTH, -1))
            agent.cancel()
            assertNull(agent.pending)
            assertEquals(4, agent.current.messages.size)
        }
    }

    // Explicitly opt in only on a fresh, disposable emulator.
    @Test
    fun emulatorJourney() {
        val pkg = InstrumentationRegistry.getArguments().getString("journey")
        assumeTrue(pkg == "dev.phone.agent" || pkg == "dev.phone.agent.debug")
        assumeTrue(android.os.Build.MODEL.contains("sdk", true))
        val device = UiDevice.getInstance(instrumentation)
        Configurator.getInstance().waitForIdleTimeout = 240
        fun find(sel: BySelector): UiObject2 =
            device.wait(Until.findObject(sel), 10_000) ?: error("Missing selector $sel")
        fun tap(text: String) = find(By.text(text)).click()
        fun icon(desc: String) = find(By.desc(desc)).click()
        fun type(text: String) {
            val input = find(By.clazz("android.widget.EditText"))
            input.text = text
        }
        fun send(text: String) {
            type(text)
            icon("Отправить")
        }
        fun snap(name: String) {
            Thread.sleep(800)
            device.executeShellCommand("screencap -p /sdcard/agent-$name.png")
        }
        val start = "am start -W -n $pkg/dev.phone.agent.MainActivity"
        device.executeShellCommand(start)
        find(By.text("Продолжить локально"))
        snap("welcome")
        tap("Продолжить локально")
        find(By.text("Перенести память из ChatGPT"))
        snap("home")
        tap("Перенести память из ChatGPT")
        find(By.text("Начни со сводки"))
        snap("transfer")
        type(
            "## Места\n- Дача: 55.76009,37.648801\n## Обо мне\n- Имя: Саша\n- Имя: Саша\n- Пароль: demoText\n## Предпочтения\n- Любимый напиток: чай"
        )
        tap("Проверить факты")
        find(By.text("Проверь записи"))
        snap("review")
        tap("Сохранить · 3")
        find(By.text("Личная память"))
        Thread.sleep(5400)
        snap("memory")
        icon("Назад")
        send("Как меня зовут?")
        find(By.text("Имя: Саша"))
        send("Я люблю горные лыжи")
        find(By.textContains("Запомнил. Я люблю горные лыжи"))
        Thread.sleep(5400)
        snap("chat")
        icon("Новый чат")
        send("Что ты обо мне помнишь?")
        find(By.textContains("• Я люблю горные лыжи"))
        send("Забудь про горные лыжи")
        find(By.text("Удалить из памяти?"))
        tap("Удалить")
        find(By.text("Забыл. Удалено записей: 1"))
        send("Построй маршрут до дачи на автобусе")
        find(By.text("Откуда едем?"))
        tap("Указать вручную")
        find(By.text("Точка отправления"))
        device.wait(Until.findObjects(By.clazz("android.widget.EditText")), 3000).last().text =
            "55.745719,37.604337"
        tap("Продолжить")
        assertTrue(device.wait(Until.hasObject(By.pkg("com.android.chrome")), 10_000))
        device.executeShellCommand(start)
        find(By.textContains("Передал маршрут"))
        snap("route")
        send("Открой настройки")
        assertTrue(device.wait(Until.hasObject(By.pkg("com.android.settings")), 10_000))
        device.executeShellCommand(start)
        find(By.textContains("Открыл приложение"))
        send("Поставь таймер на 45 минут")
        Thread.sleep(2000)
        val timerState =
            device.executeShellCommand(
                "dumpsys notification | grep 'NotificationRecord.*deskclock'"
            )
        val clockAlarm = device.executeShellCommand("dumpsys alarm | grep -i 'deskclock.*timer'")
        check(timerState.isNotBlank() || clockAlarm.isNotBlank()) {
            "Clock did not post a timer notification or schedule a timer"
        }
        device.executeShellCommand(start)
        find(By.textContains("Передал в «Часы» таймер на 45 мин."))
        snap("tasks")
        device.executeShellCommand("am force-stop com.google.android.deskclock")
        if (pkg != ctx.packageName) {
            device.executeShellCommand("am force-stop $pkg")
            device.executeShellCommand(start)
            find(By.textContains("Передал в «Часы» таймер на 45 мин."))
            icon("Новый чат")
            send("Что ты обо мне помнишь?")
            val list = find(By.textContains("• Имя: Саша")).text
            assertTrue(list.contains("Дача: 55.76009"))
            assertFalse(list.contains("горные лыжи"))
        }
        icon("Меню")
        find(By.text("История"))
        snap("menu")
        tap("История")
        find(By.text("Поиск по диалогам"))
        snap("history")
    }
}
