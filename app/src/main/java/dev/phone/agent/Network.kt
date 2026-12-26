package dev.phone.agent

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

class Notice(message: String) : Exception(message)

class ServiceError(val status: Int, val code: String, val requestId: String = "") : Exception() {
    val terminal
        get() =
            code in
                setOf(
                    "invalid_grant",
                    "invalid_refresh_token",
                    "token_expired",
                    "refresh_token_expired",
                    "refresh_token_invalidated",
                    "refresh_token_reused",
                    "subscription_sharing_invalid_user",
                    "token_revoked",
                )

    val hint
        get() =
            when {
                status == 429 || code == "subscription_sharing_usage_limit_exceeded" ->
                    "Достигнут лимит. Проверь расход в настройках ChatGPT и повтори позже."
                terminal || status == 401 ->
                    "Сессия истекла или отозвана. Войди снова в настройках."
                code == "subscription_sharing_user_not_eligible" ->
                    "Для этого аккаунта или рабочего пространства использование подписки недоступно."
                status == 403 ->
                    "Нет доступа. Проверь регион, разрешение на использование подписки и выбранную модель."
                status >= 500 -> "Сервис OpenAI временно недоступен. Повтори позже."
                else -> "Не получилось выполнить запрос к OpenAI. Проверь модель и разрешения."
            } + " (HTTP $status" + if (code.isBlank()) ")" else ", $code)"
}

fun Throwable.userHint() =
    when (this) {
        is Notice -> message ?: "Не удалось выполнить команду."
        is ServiceError -> hint
        is SocketTimeoutException -> "Сервис долго не отвечает. Попробуй ещё раз."
        is IOException -> "Не удалось подключиться. Проверь интернет и повтори запрос."
        is SecurityException -> "Нет доступа. Проверь разрешения приложения."
        else -> "Не удалось завершить действие. Попробуй ещё раз."
    }

fun JsonObject.str(name: String): String =
    get(name)?.takeIf { it.isJsonPrimitive }?.asString.orEmpty()

fun obj(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

fun failure(status: Int, body: String, req: String = ""): ServiceError {
    val code = runCatching {
        val root = obj(body)
        val err = root["error"]
        if (err?.isJsonObject == true) err.asJsonObject.str("code")
        else root.str("error").ifEmpty { root.str("code") }
    }
        .getOrNull()
        ?.takeIf { it.matches(Regex("[a-z_0-9]{1,90}")) }
        .orEmpty()
    return ServiceError(status, code, req)
}

class Network(
    private val http: OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(4, TimeUnit.MINUTES)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
) {
    suspend fun <T> request(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { wait ->
            val call = http.newCall(request)
            wait.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        wait.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val result = runCatching {
                            response.use {
                                if (!it.isSuccessful)
                                    throw failure(
                                        it.code,
                                        it.peekBody(64 * 1024L).string(),
                                        it.header("x-request-id").orEmpty(),
                                    )
                                read(it)
                            }
                        }
                        wait.resumeWith(result)
                    }
                }
            )
        }

    suspend fun json(request: Request): JsonObject = request(request) { obj(it.body!!.string()) }
}
