package dev.phone.agent

import com.google.gson.JsonObject
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.crypto.RSASSAVerifier
import com.nimbusds.jose.jwk.JWKSet
import com.nimbusds.jose.jwk.RSAKey
import com.nimbusds.jwt.SignedJWT
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okio.buffer
import okio.source

const val USAGE = "https://chatgpt.com/settings/usage"
const val RESOURCE = "https://api.openai.com/v1"
private const val AUTH = "https://auth.openai.com"
private const val TOKEN = "$AUTH/api/accounts/oauth/token"
private const val NEW_CLIENT = "dynamic_agent_client"
private const val SCOPES =
    "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"

private fun randomId(): String =
    Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

data class Grant(val code: String, val client: String)

class Attempt(private val port: Int, val previous: Registration? = null) {
    val verifier = randomId()
    val nonce = randomId()
    val state = randomId()
    val redirect = "http://127.0.0.1:$port/auth/callback"

    fun url(host: String, consent: Boolean): HttpUrl =
        "$AUTH/api/accounts/authorize"
            .toHttpUrl()
            .newBuilder()
            .addQueryParameter("client_id", previous?.client ?: NEW_CLIENT)
            .apply {
                if (previous == null) addQueryParameter("agent_name_hint", "Agent on Phone")
                if (consent) addQueryParameter("prompt", "consent")
            }
            .addQueryParameter("ext_agent_host_id", host)
            .addQueryParameter("response_type", "code")
            .addQueryParameter("redirect_uri", redirect)
            .addQueryParameter("scope", SCOPES)
            .addQueryParameter("resource", RESOURCE)
            .addQueryParameter("nonce", nonce)
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", sha(verifier))
            .addQueryParameter("code_challenge_method", "S256")
            .build()

    fun callback(url: HttpUrl): Grant? {
        if (
            url.newBuilder().query(null).fragment(null).build().toString() != redirect ||
                url.queryParameterValues("state").singleOrNull() != state
        )
            return null
        if ("error" in url.queryParameterNames)
            throw Notice("Вход отменён или недоступен. Проверь разрешения в ChatGPT.")
        val issued = url.queryParameterValues("client_id")
        if (issued.size > 1) return null
        val client = issued.firstOrNull() ?: previous?.client
        if (
            client.isNullOrBlank() ||
                client == NEW_CLIENT ||
                (previous != null && previous.client != client)
        )
            throw Notice("Не получен идентификатор приложения. Повтори вход.")
        val code =
            url.queryParameterValues("code").singleOrNull()?.takeIf { it.isNotBlank() }
                ?: return null
        return Grant(code, client)
    }

    suspend fun listen(server: ServerSocket): Grant {
        server.soTimeout = 400
        while (true) {
            currentCoroutineContext().ensureActive()
            try {
                server.accept().use { socket ->
                    if (!socket.inetAddress.isLoopbackAddress) return@use
                    socket.soTimeout = 1500
                    val input = socket.source().buffer()
                    val path = input.readUtf8LineStrict(16_384).split(' ')
                    if (
                        path.size != 3 || path[0] != "GET" || !path[1].startsWith("/auth/callback?")
                    )
                        return@use
                    var host = ""
                    for (i in 0..60) {
                        val header = input.readUtf8LineStrict(8192)
                        if (header.isBlank()) break
                        if (header.startsWith("Host:", true))
                            host = header.substringAfter(':').trim()
                    }
                    if (host != "127.0.0.1:$port") return@use
                    val result = runCatching { callback("http://$host${path[1]}".toHttpUrl()) }
                    val message =
                        if (result.getOrNull() == null) "Вход не завершён." else "Код получен."
                    val page =
                        """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1"><title>Agent on Phone</title><body style="background:#0b1018;color:#edfff8;font:18px system-ui;padding:10vw"><h2 style="color:#84f3d9">Agent on Phone</h2><p>$message Вернись в приложение.</p></body>"""
                            .toByteArray()
                    runCatching {
                        socket.getOutputStream().apply {
                            write(
                                ("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'\r\nConnection: close\r\nContent-Length: ${page.size}\r\n\r\n")
                                    .toByteArray()
                            )
                            write(page)
                            flush()
                        }
                    }
                    result.getOrThrow()?.let {
                        return it
                    }
                }
            } catch (_: SocketTimeoutException) {
                // Short accept timeouts let cancellation close the loopback listener.
            } catch (_: java.io.EOFException) {
                // Browser preconnect or abandoned callback.
            }
        }
    }
}

object Identity {
    fun check(
        token: String,
        keys: String,
        client: String,
        nonce: String?,
        previous: Registration?,
    ): Registration {
        return runCatching {
            val jwt = SignedJWT.parse(token)
            require(jwt.header.algorithm == JWSAlgorithm.RS256)
            val kid = requireNotNull(jwt.header.keyID)
            val key = JWKSet.parse(keys).getKeyByKeyId(kid) as RSAKey
            require(jwt.verify(RSASSAVerifier(key.toRSAPublicKey())))
            val claims = jwt.jwtClaimsSet
            val now = System.currentTimeMillis()
            require(
                claims.issuer == AUTH &&
                    client in claims.audience &&
                    claims.expirationTime.time > now
            )
            if (claims.audience.size > 1 || claims.getClaim("azp") != null)
                require(claims.getStringClaim("azp") == client)
            require(
                (claims.notBeforeTime?.time ?: 0) <= now + 60_000 &&
                    claims.issueTime.time <= now + 60_000
            )
            if (nonce != null) require(claims.getStringClaim("nonce") == nonce)
            val sub = claims.subject.also { require(!it.isNullOrBlank()) }
            if (previous != null) require(client == previous.client && sub == previous.subject)
            Registration(client, sub, claims.getStringClaim("email") ?: previous?.email.orEmpty())
        }
            .getOrElse {
                throw Notice(
                    "Не удалось проверить подпись или данные аккаунта. Проверь время на телефоне и повтори вход."
                )
            }
    }
}

class Auth(private val net: Network) {
    suspend fun login(
        host: String,
        previous: Registration?,
        consent: Boolean,
        open: (String) -> Unit,
    ): Session =
        withContext(Dispatchers.IO) {
            val (attempt, grant) =
                ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { server ->
                    val attempt = Attempt(server.localPort, previous)
                    withContext(Dispatchers.Main) { open(attempt.url(host, consent).toString()) }
                    val result =
                        withTimeoutOrNull(300_000) { attempt.listen(server) }
                            ?: throw Notice("Время ожидания истекло. Начни вход ещё раз.")
                    attempt to result
                }
            val data =
                FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", grant.code)
                    .add("client_id", grant.client)
                    .add("resource", RESOURCE)
                    .add("code_verifier", attempt.verifier)
                    .add("redirect_uri", attempt.redirect)
                    .build()
            val body =
                try {
                    net.json(Request.Builder().url(TOKEN).post(data).build())
                } catch (e: ServiceError) {
                    if (e.code == "invalid_grant")
                        throw Notice("Код входа истёк. Запусти вход через ChatGPT ещё раз.")
                    throw e
                }
            tokens(body, grant.client, previous, attempt.nonce, null)
        }

    private suspend fun tokens(
        body: JsonObject,
        client: String,
        previous: Registration?,
        nonce: String?,
        old: Session?,
    ): Session {
        val token = body.str("id_token")
        val account =
            if (token.isEmpty() && old != null) old.account
            else {
                val keys =
                    net.request(Request.Builder().url("$AUTH/.well-known/jwks.json").build()) {
                        it.body!!.string()
                    }
                Identity.check(token, keys, client, nonce, previous)
            }
        val access = body.str("access_token")
        val scopes = if (body.has("scope")) body.str("scope").split(" ") else old?.scopes.orEmpty()
        if (
            "chatgpt.tokens.use.direct" in scopes &&
                (access.isBlank() || !body.str("token_type").equals("Bearer", true))
        )
            throw Notice("OpenAI не вернул токен доступа к подписке.")
        val seconds = body.str("expires_in").toLongOrNull() ?: 3600L
        return Session(
            account,
            access,
            body.str("refresh_token").ifEmpty { old?.refresh.orEmpty() },
            token.ifEmpty { old?.identity.orEmpty() },
            System.currentTimeMillis() + seconds * 1000,
            scopes,
        )
    }

    suspend fun refresh(old: Session): Session {
        if (old.refresh.isBlank()) throw ServiceError(401, "token_expired")
        val data =
            FormBody.Builder()
                .add("grant_type", "refresh_token")
                .add("client_id", old.account.client)
                .add("refresh_token", old.refresh)
                .add("resource", RESOURCE)
                .build()
        return tokens(
            net.json(Request.Builder().url(TOKEN).post(data).build()),
            old.account.client,
            old.account,
            null,
            old,
        )
    }

    suspend fun revoke(session: Session): Boolean {
        if (session.refresh.isEmpty()) return true
        val data =
            FormBody.Builder()
                .add("token", session.refresh)
                .add("token_type_hint", "refresh_token")
                .add("client_id", session.account.client)
                .build()
        val request = Request.Builder().url("$AUTH/api/accounts/oauth/revoke").post(data).build()
        return withTimeoutOrNull(12_000) {
            repeat(2) {
                try {
                    return@withTimeoutOrNull net.request(request) { it.code == 200 }
                } catch (e: ServiceError) {
                    if (e.status < 500) return@withTimeoutOrNull false
                } catch (_: IOException) {
                    /* retry once */
                }
                delay(500)
            }
            false
        } ?: false
    }
}
