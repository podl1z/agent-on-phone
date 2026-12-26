package dev.phone.agent

import com.google.gson.JsonObject
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.RSASSASigner
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Date
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class ApiTest {
    private val reg = Registration("oaiapp_test", "subject", "demo@example.invalid")
    private val session =
        Session(
            reg,
            "test-only",
            "test-refresh",
            "test-id",
            123,
            listOf("chatgpt.tokens.use.direct"),
        )

    @Test
    fun dynamicVsReturning() {
        val a = Attempt(45725)
        val u = a.url("urn:uuid:demo", false)
        assertEquals("auth.openai.com", u.host)
        assertEquals("dynamic_agent_client", u.queryParameter("client_id"))
        assertEquals("Agent on Phone", u.queryParameter("agent_name_hint"))
        assertEquals("S256", u.queryParameter("code_challenge_method"))
        assertEquals(sha(a.verifier), u.queryParameter("code_challenge"))
        assertTrue(u.queryParameter("scope")!!.contains("chatgpt.tokens.use.direct"))
        assertFalse(u.toString().contains(a.verifier))
        val bad = a.redirect + "?state=bad&code=x&client_id=demo"
        assertNull(a.callback(bad.toHttpUrl()))
        val good = a.redirect + "?state=" + a.state + "&code=one&client_id=oaiapp_123"
        assertEquals(Grant("one", "oaiapp_123"), a.callback(good.toHttpUrl()))
        assertNull(a.callback((good + "&state=" + a.state).toHttpUrl()))
        assertNull(a.callback(good.replace("127.0.0.1", "example.com").toHttpUrl()))
        assertThrows(Notice::class.java) {
            a.callback((a.redirect + "?state=" + a.state + "&error=access_denied").toHttpUrl())
        }
        val again = Attempt(49232, reg)
        val re = again.url("urn:uuid:demo", true)
        assertEquals(reg.client, re.queryParameter("client_id"))
        assertEquals("consent", re.queryParameter("prompt"))
        assertNull(re.queryParameter("agent_name_hint"))
        assertNotEquals(a.state, again.state)
        val url = again.redirect + "?state=" + again.state + "&code=two"
        assertEquals(Grant("two", reg.client), again.callback(url.toHttpUrl()))
        assertThrows(Notice::class.java) {
            again.callback((url + "&client_id=unexpected").toHttpUrl())
        }
    }

    @Test
    fun realLoopbackOnEphemeralPort() {
        runBlocking {
            ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                val a = Attempt(server.localPort)
                val response = async(Dispatchers.IO) { withTimeout(7000) { a.listen(server) } }
                val url = a.redirect + "?state=" + a.state + "&code=only-once&client_id=oaiapp_123"
                OkHttpClient().newCall(Request.Builder().url(url).build()).execute().use {
                    assertEquals(200, it.code)
                    assertFalse(it.body!!.string().contains("only-once"))
                }
                assertEquals(Grant("only-once", "oaiapp_123"), response.await())
            }
        }
    }

    @Test
    fun verifiedIdentityOnly() {
        val key = RSAKeyGenerator(2048).keyID("test").generate()
        val keys = JWKSet(key.toPublicJWK()).toString()
        fun sign(time: Long, issuer: String = "https://auth.openai.com"): String {
            val claims =
                JWTClaimsSet.Builder()
                    .subject(reg.subject)
                    .issuer(issuer)
                    .audience(reg.client)
                    .issueTime(Date())
                    .expirationTime(Date(time))
                    .claim("nonce", "match")
                    .claim("email", reg.email)
                    .build()
            return SignedJWT(JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test").build(), claims)
                .apply {
                    sign(RSASSASigner(key))
                }
                .serialize()
        }
        val token = sign(System.currentTimeMillis() + 60000)
        assertEquals(reg, Identity.check(token, keys, reg.client, "match", null))
        assertThrows(Notice::class.java) { Identity.check(token, keys, reg.client, "no", null) }
        assertThrows(Notice::class.java) { Identity.check(token, keys, "another", "match", null) }
        assertThrows(Notice::class.java) {
            Identity.check(token, keys, reg.client, "match", reg.copy(subject = "unrelated"))
        }
        assertThrows(Notice::class.java) {
            Identity.check(sign(1000), keys, reg.client, "match", null)
        }
        assertThrows(Notice::class.java) {
            Identity.check(
                sign(System.currentTimeMillis() + 60000, "https://wrong.invalid"),
                keys,
                reg.client,
                "match",
                null,
            )
        }
        assertThrows(Notice::class.java) {
            Identity.check(token, JWKSet().toString(), reg.client, "match", null)
        }
    }

    private fun events(vararg items: String) =
        Buffer().writeUtf8(items.joinToString("") { "data: $it\n\n" })

    private fun completed(vararg calls: String) =
        """{"type":"response.completed","response":{"status":"completed","output":[${calls.joinToString(",")}]}}"""

    private fun tool(name: String, args: String, ns: String = "phone") =
        JsonObject()
            .apply {
                addProperty("type", "function_call")
                addProperty("name", name)
                addProperty("namespace", ns)
                addProperty("arguments", args)
            }
            .toString()

    @Test
    fun onlyCompletedToolCallsAreApplied() {
        val timer = tool("timer", """{"seconds":180}""")
        val item = """{"type":"response.output_item.done","item":$timer}"""
        assertThrows(Notice::class.java) {
            parseStream(events(item, "[DONE]"), "timer", emptyList()) {}
        }
        val reply = parseStream(events(item, completed(timer)), "таймер", emptyList()) {}
        assertEquals(180, reply.task!!.seconds)
        assertTrue(reply.suggest)
        for (invalid in
            listOf(
                tool("timer", """{"seconds":-1}"""),
                tool("exec", "{}"),
                tool("app", """{"target":"chat"}""", "invalid"),
            )) assertThrows(Notice::class.java) {
            parseStream(events(completed(invalid)), "timer", emptyList()) {}
        }
        assertNull(parseStream(events(completed(timer, timer)), "timer", emptyList()) {}.task)
    }

    @Test
    fun writeOnlyWithEvidence() {
        val call =
            tool(
                "remember",
                """{"title":"Напиток","group":"Предпочтения","value":"кофе","evidence":"беру кофе"}""",
            )
        val part = """{"type":"response.output_text.delta","delta":"Понял"}"""
        val queries = listOf("Обычно беру кофе", "Не запоминай, я беру кофе", "Я заказывал лимонад")
        for (q in queries) {
            val r = parseStream(events(part, completed(call)), q, emptyList()) {}
            assertEquals("Понял", r.text)
            assertEquals(if (q == queries[0]) 1 else 0, r.remember.size)
        }
    }

    @Test
    fun streamedApiAndScopes() {
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                val http =
                    OkHttpClient.Builder()
                        .addInterceptor { chain ->
                            val r = chain.request()
                            assertEquals("api.openai.com", r.url.host)
                            chain.proceed(r.newBuilder().url(server.url(r.url.encodedPath)).build())
                        }
                        .build()
                val api = Assistant(Network(http))
                server.enqueue(
                    MockResponse()
                        .setBody(
                            """{"models":[{"slug":"demo","display_name":"Demo","visibility":"list"},{"slug":"private","visibility":"hide"}]}"""
                        )
                )
                val models = api.models(session)
                assertEquals(listOf(Model("demo", "Demo")), models)
                assertEquals("/v1/models", server.takeRequest().path)
                val input =
                    events(
                        """{"type":"response.output_text.delta","delta":"Ответ"}""",
                        """{"type":"response.output_text.delta","delta":" готов"}""",
                        completed(),
                    )
                server.enqueue(MockResponse().setChunkedBody(input, 14))
                val partial = mutableListOf<String>()
                val facts =
                    listOf(Fact("Дача", "118", "Места"), Fact("Кофе", "мокко", "Предпочтения"))
                val result =
                    api.chat(
                        session,
                        "demo",
                        listOf(
                            Message("Тест"),
                            Message("пароль не нужен"),
                            Message("личная сводка", kind = "local"),
                        ),
                        "Какой кофе?",
                        facts,
                    ) {
                        partial += it
                    }
                assertEquals("Ответ готов", result.text)
                assertTrue(partial.first().startsWith("Ответ"))
                val req = server.takeRequest()
                assertEquals("/v1/responses", req.path)
                assertEquals("Bearer test-only", req.getHeader("Authorization"))
                val data = obj(req.body.readUtf8())
                assertFalse(data["store"].asBoolean)
                assertTrue(data["stream"].asBoolean)
                assertFalse(data.has("previous_response_id"))
                assertTrue(data["input"].toString().contains("мокко"))
                assertFalse(data["input"].toString().contains("Дача"))
                assertFalse(data["input"].toString().contains("пароль"))
                assertFalse(data["input"].toString().contains("личная сводка"))
                server.enqueue(
                    MockResponse()
                        .setResponseCode(429)
                        .setBody(
                            """{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}"""
                        )
                )
                val error = runCatching { api.models(session) }.exceptionOrNull() as ServiceError
                assertEquals(429, error.status)
                assertFalse(error.terminal)
                assertTrue(
                    runCatching { api.models(session.copy(scopes = emptyList())) }.exceptionOrNull()
                        is Notice
                )
                assertEquals(3, server.requestCount)
            }
        }
    }

    @Test
    fun refreshAndRevocation() {
        runBlocking {
            MockWebServer().use { server ->
                server.start()
                val fake =
                    OkHttpClient.Builder()
                        .addInterceptor { chain ->
                            val request = chain.request()
                            assertEquals("auth.openai.com", request.url.host)
                            chain.proceed(
                                request
                                    .newBuilder()
                                    .url(server.url(request.url.encodedPath))
                                    .build()
                            )
                        }
                        .build()
                val a = Auth(Network(fake))
                server.enqueue(
                    MockResponse()
                        .setBody(
                            """{"access_token":"new","token_type":"Bearer","refresh_token":"rotated","expires_in":3600}"""
                        )
                )
                val renewed = a.refresh(session)
                assertTrue(renewed.enabled)
                assertEquals("rotated", renewed.refresh)
                val req = server.takeRequest()
                assertEquals("/api/accounts/oauth/token", req.path)
                assertFalse(req.body.readUtf8().contains("scope="))
                server.enqueue(MockResponse().setResponseCode(200))
                assertTrue(a.revoke(renewed))
                val logout = server.takeRequest()
                assertEquals("/api/accounts/oauth/revoke", logout.path)
                assertTrue(logout.body.readUtf8().contains("token=rotated"))
                server.enqueue(
                    MockResponse().setResponseCode(400).setBody("""{"error":"invalid_grant"}""")
                )
                assertTrue(
                    (runCatching { a.refresh(renewed) }.exceptionOrNull() as ServiceError).terminal
                )
            }
        }
    }
}
