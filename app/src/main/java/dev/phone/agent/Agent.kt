package dev.phone.agent

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Page(val title: String) {
    CHAT("Чат"),
    HISTORY("История"),
    MEMORY("Память"),
    TOOLS("Действия"),
    QUICK("Быстрый вызов"),
    SETTINGS("Настройки"),
    TRANSFER("Перенос памяти"),
}

sealed interface Pending {
    data class Allow(val task: Task) : Pending

    data class Location(val task: Task) : Pending

    data class EditPlace(val task: Task, val start: Boolean, val from: String?) : Pending

    data class Pick(val options: Options) : Pending

    data class Launch(val option: Option) : Pending

    data class Resume(val option: Option) : Pending

    data class Forget(val items: List<Fact>) : Pending
}

private const val GUEST = "local"
private const val MAX_FILE = 256 * 1024
private const val SIGN_IN = "Ожидаю вход в браузере"
private const val LOGOUT = "Завершаю сеанс"
private const val STARTUP = "Открываю хранилище"

class Agent(app: Application) : AndroidViewModel(app) {
    private val store = Store(app)
    private val phone = Phone(app)
    private val network = Network()
    private val api = Assistant(network)
    private val auth = Auth(network)
    private var running: Job? = null
    private var interrupted = false
    private var owner = GUEST
    private var session: Session? = null
    private val context
        get() = getApplication<Application>()

    var loaded by mutableStateOf(false)
        private set

    var prefs by mutableStateOf(Preferences())
        private set

    var profile by mutableStateOf(Profile())
        private set

    var current by mutableStateOf(Dialog())
        private set

    var history by mutableStateOf(listOf<Dialog>())
        private set

    var models by mutableStateOf(listOf<Model>())
        private set

    var page by mutableStateOf(Page.CHAT)
        private set

    var draft by mutableStateOf("")
    var voiceIssue by mutableStateOf("")
    var stream by mutableStateOf("")
        private set

    var busy by mutableStateOf("")
        private set

    var notice by mutableStateOf("")
        private set

    var pending by mutableStateOf<Pending?>(null)
        private set

    var browser by mutableStateOf<String?>(null)
        private set

    var speech by mutableStateOf<String?>(null)
        private set

    var transfer by mutableStateOf("")
    var review by mutableStateOf<ImportResult?>(null)
        private set

    var usageWelcome by mutableStateOf(false)
        private set

    var limited by mutableStateOf(false)
    var registration by mutableStateOf<Registration?>(null)
        private set

    var enabled by mutableStateOf(false)
        private set

    var expired by mutableStateOf(false)
        private set

    val working
        get() = busy.isNotEmpty()

    val waiting
        get() = busy == SIGN_IN

    val canStop
        get() = working && busy !in listOf(STARTUP, LOGOUT, "Сохраняю")

    val model
        get() = models.firstOrNull { it.id == profile.model } ?: models.firstOrNull()

    val online
        get() = registration != null && enabled && !expired

    val reviewing
        get() = page == Page.TRANSFER && review != null

    init {
        start()
    }

    private fun job(label: String, work: suspend CoroutineScope.() -> Unit) {
        if (working) return
        interrupted = false
        busy = label
        running = viewModelScope.launch {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is ServiceError && e.status == 429) limited = true
                show(e.userHint())
            } finally {
                browser = null
                stream = ""
                busy = ""
            }
        }
    }

    private suspend fun <T> io(action: () -> T) = withContext(Dispatchers.IO) { action() }

    // Serialize writes with UI actions, and never interrupt a write between SQLite and UI state.
    private suspend fun commit(action: () -> Unit) {
        currentCoroutineContext().ensureActive()
        busy = "Сохраняю"
        withContext(NonCancellable + Dispatchers.IO) { action() }
    }

    fun start() =
        job(STARTUP) {
            val settings = io { store.preferences() }
            val account = settings.accounts.firstOrNull { it.key == settings.active }
            val active = account?.let { io { store.session(it.key) } }
            useProfile(
                if (settings.active.isNotEmpty() && active == null)
                    settings.copy(seen = false, active = "")
                else settings,
                active,
            )
            loaded = true
            // Keep local actions usable immediately, even when there is no network.
        }

    private suspend fun useProfile(settings: Preferences, active: Session?) {
        val key = active?.account?.key ?: GUEST
        val (data, chats) = io { store.profile(key) to store.dialogs(key) }
        prefs = settings
        owner = key
        profile = data
        session = active
        enabled = active?.enabled ?: false
        registration = active?.account
        expired = false
        models = emptyList()
        limited = false
        history = chats
        current = chats.firstOrNull() ?: Dialog()
        draft = ""
        pending = null
        transfer = ""
        review = null
        stream = ""
        speech = null
        notice = ""
        page = Page.CHAT
        usageWelcome = enabled && !data.welcomed
    }

    fun show(message: String) {
        notice = message
    }

    fun clearSpeech() {
        speech = null
    }

    // A reply may finish after the user leaves the chat. Never play it out loud or
    // open another app unexpectedly when the user next brings the agent forward.
    fun leaveChat() {
        interrupted = true
        speech = null
        (pending as? Pending.Launch)?.let { pending = Pending.Resume(it.option) }
    }

    fun opened() {
        browser = null
    }

    fun navigate(next: Page) {
        if (waiting || busy == LOGOUT || pending != null) return
        if (page == Page.TRANSFER && next != Page.TRANSFER) {
            review = null
            transfer = ""
        }
        page = next
    }

    fun newChat() = select(Dialog())

    fun select(d: Dialog) {
        if (!working && pending == null) {
            current = d
            page = Page.CHAT
            draft = ""
            speech = null
        }
    }

    fun removeChat(d: Dialog) =
        job("Сохраняю") {
            commit { store.remove(owner, d) }
            history = history.filterNot { it.id == d.id }
            if (current.id == d.id) {
                current = Dialog()
                draft = ""
            }
        }

    fun local() =
        job("Сохраняю") {
            val p = prefs.copy(seen = true, active = "", local = true)
            commit { store.save(p) }
            useProfile(p, null)
        }

    fun settings(next: Preferences) =
        job("Сохраняю") {
            commit { store.save(next) }
            prefs = next
        }

    private suspend fun update(next: Profile) {
        commit { store.save(owner, next) }
        profile = next
    }

    fun model(id: String) = job("Сохраняю") { update(profile.copy(model = id)) }

    fun skip() = job("Сохраняю") { update(profile.copy(skipIntro = true)) }

    fun understood() =
        job("Сохраняю") {
            update(profile.copy(welcomed = true))
            usageWelcome = false
        }

    fun login(previous: Registration? = null, consent: Boolean = false) =
        job(SIGN_IN) {
            val s = auth.login(prefs.host, previous, consent) { browser = it }
            val list =
                listOf(s.account) + prefs.accounts.filterNot { it.client == s.account.client }
            val next =
                prefs.copy(seen = true, accounts = list, active = s.account.key, local = false)
            commit {
                store.atomic {
                    store.save(s)
                    store.save(next)
                }
            }
            useProfile(next, s)
            if (!s.enabled)
                show(
                    "Вход выполнен. Для общения с GPT разреши использование подписки в настройках."
                )
            else {
                busy = "Загружаю модели"
                fetchModels()
            }
        }

    fun logout() =
        job(LOGOUT) {
            val revoked = session?.let { auth.revoke(it) } ?: true
            val next = prefs.copy(active = "", seen = false, local = false)
            commit {
                store.atomic {
                    store.dropSession(owner)
                    store.save(next)
                }
            }
            useProfile(next, null)
            if (!revoked)
                show(
                    "Локальный выход выполнен. Отзыв сессии не подтверждён. Проверь подключения в ChatGPT."
                )
        }

    private suspend fun <T> authorized(block: suspend (Session) -> T): T {
        var s = session ?: throw Notice("Войди через ChatGPT в настройках.")
        if (!s.enabled) throw Notice("Разреши использование подписки в настройках.")
        try {
            if (s.expires <= System.currentTimeMillis() + 90_000) {
                currentCoroutineContext().ensureActive()
                withContext(NonCancellable) {
                    s = auth.refresh(s)
                    io { store.save(s) }
                    session = s
                    enabled = s.enabled
                }
                currentCoroutineContext().ensureActive()
            }
            return block(s)
        } catch (e: ServiceError) {
            if (e.terminal) {
                io { store.dropSession(owner) }
                session = null
                expired = true
                enabled = false
            }
            throw e
        }
    }

    private suspend fun fetchModels() {
        models = authorized { api.models(it) }
    }

    fun reload() = job("Загружаю модели") { fetchModels() }

    fun cancel() {
        if (canStop) running?.cancel()
        pending = null
        browser = null
        speech = null
    }

    fun preview() =
        job("Разбираю сводку") {
            val source = transfer
            val result = io { Memory.parse(source) }
            if (result.facts.isEmpty())
                throw Notice(
                    "Нет подходящих записей. Укажи факты отдельными строками без секретных данных."
                )
            review = result
        }

    fun backToText() {
        review = null
    }

    fun importFile(uri: Uri) =
        job("Читаю файл") {
            transfer = io {
                val stream =
                    context.contentResolver.openInputStream(uri)
                        ?: throw Notice("Не удалось открыть файл.")
                stream.use {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = it.read(buf)
                        if (n < 0) break
                        if (out.size() + n > MAX_FILE)
                            throw Notice("Файл больше 256 КБ. Раздели сводку на части.")
                        out.write(buf, 0, n)
                    }
                    out.toString("UTF-8").also { s ->
                        if ('\u0000' in s || '\uFFFD' in s)
                            throw Notice("Нужен текстовый файл в кодировке UTF-8.")
                    }
                }
            }
        }

    fun export(uri: Uri) =
        job("Записываю файл") {
            io {
                val file =
                    context.contentResolver.openOutputStream(uri, "wt")
                        ?: throw Notice("Не удалось создать файл.")
                file.bufferedWriter(Charsets.UTF_8).use { it.write(Memory.export(profile.facts)) }
            }
            show("Сводка сохранена.")
        }

    fun saveImport(selected: List<Fact>) =
        job("Сохраняю") {
            val result = io { Memory.merge(profile.facts, selected) }
            val replaced = result.changes.any { f -> profile.facts.any { it.id == f.id } }
            update(
                profile.copy(
                    facts = result.all,
                    skipIntro = true,
                    contextSince =
                        if (replaced) System.currentTimeMillis() else profile.contextSince,
                )
            )
            navigate(Page.MEMORY)
            show("Добавлено или обновлено записей: ${result.changes.size}")
        }

    fun editFact(f: Fact) =
        job("Сохраняю") {
            if (!f.valid) throw Notice("Проверь название и значение. Секреты сохранять нельзя.")
            val rest = profile.facts.filterNot { it.id == f.id }
            if (rest.any { it.slot == f.slot || it.label.key() == f.label.key() })
                throw Notice("Такая запись уже есть. Отредактируй её.")
            val now = System.currentTimeMillis()
            update(
                profile.copy(
                    facts = listOf(f.copy(time = now)) + rest,
                    contextSince =
                        if (rest.size < profile.facts.size) now else profile.contextSince,
                )
            )
        }

    fun deleteFacts(items: List<Fact>, answer: Boolean = false) =
        job("Сохраняю") {
            pending = null
            val next =
                profile.copy(
                    facts = profile.facts.filterNot { f -> items.any { it.id == f.id } },
                    contextSince = System.currentTimeMillis(),
                )
            if (answer)
                append(Message("Забыл. Удалено записей: ${items.size}", kind = "memory"), next)
            else update(next)
        }

    private suspend fun append(msg: Message, next: Profile = profile, readAloud: Boolean = true) {
        val updated = current.copy(messages = current.messages + msg)
        commit {
            store.atomic {
                if (next != profile) store.save(owner, next)
                store.save(owner, updated)
            }
        }
        profile = next
        current = updated
        history = listOf(updated) + history.filterNot { it.id == updated.id }
        if (
            readAloud &&
                !interrupted &&
                prefs.speak &&
                !msg.user &&
                msg.kind != "error" &&
                msg.kind != "action"
        )
            speech = msg.content
    }

    fun send(input: String = draft) {
        submit(input, false)
    }

    // Called on the main thread. The dialog owns playback for this turn only.
    suspend fun dialogTurn(input: String): String? {
        if (working || pending != null || draft.isNotBlank()) return null
        val before = current
        submit(input, true)
        val turn = running ?: return null
        turn.join()
        if (
            turn.isCancelled ||
                running !== turn ||
                interrupted ||
                pending != null ||
                current.id != before.id ||
                current.messages.size != before.messages.size + 2
        )
            return null
        return current.messages
            .last()
            .takeUnless {
                it.user || it.kind in setOf("error", "task", "action")
            }
            ?.content
    }

    private fun submit(input: String, dialog: Boolean) {
        val text = input.trim()
        if (working || pending != null || text.isEmpty()) return
        if (text.length > 12_000) {
            show("Слишком длинное сообщение. Для переноса используй раздел «Память».")
            return
        }
        if (Secrets.matches(text)) {
            draft = ""
            show("Похоже на секретные данные. Сообщение не сохранено и не отправлено.")
            return
        }
        page = Page.CHAT
        draft = ""
        job("Разбираю команду") {
            val past = current.messages
            val follow = past.lastOrNull()?.follow.orEmpty()
            val facts = profile.facts
            val before = current
            current = before.copy(messages = past + Message(text, user = true))
            try {
                val localAnswer = io { Commands.answer(text, facts, follow, local = !online) }
                val reply =
                    localAnswer
                        ?: if (online) {
                            busy = "Думаю"
                            if (model == null) fetchModels()
                            val chosen = model?.id ?: throw Notice("Выбери модель в настройках.")
                            val token = currentCoroutineContext()[Job]!!
                            val recent = past.takeLast(40).filter { it.time > profile.contextSince }
                            authorized { s ->
                                api.chat(s, chosen, recent, text, facts) { part ->
                                    viewModelScope.launch {
                                        if (token.isActive && running == token) stream = part
                                    }
                                }
                            }
                        } else
                            Reply(
                                "В локальном режиме доступны память, маршруты, запуск приложений и таймер. Для свободного диалога подключи ChatGPT в настройках."
                            )
                stream = ""
                // Local actions, full memory listings and place lookups must not become cloud chat
                // history.
                if (localAnswer != null || !online) {
                    current =
                        current.copy(messages = past + current.messages.last().copy(kind = "local"))
                }
                val merged =
                    if (mayRemember(text)) Memory.merge(facts, reply.remember)
                    else Merge(facts, emptyList())
                val changed = merged.changes.any { f -> facts.any { it.id == f.id } }
                val next =
                    profile.copy(
                        facts = merged.all,
                        contextSince =
                            if (changed) System.currentTimeMillis() else profile.contextSince,
                    )
                if (reply.forget.isNotEmpty()) {
                    append(Message(reply.text, kind = "memory"), readAloud = !dialog)
                    pending = Pending.Forget(reply.forget)
                } else if (reply.task != null) {
                    val t = reply.task
                    if (!t.valid) throw Notice("Уточни название или параметры команды.")
                    val msg = reply.text.ifBlank { t.description }
                    append(Message(msg, kind = "task"), next, readAloud = !dialog)
                    busy = "Готовлю действие"
                    if (reply.suggest) pending = Pending.Allow(t) else prepare(t)
                } else {
                    val safe =
                        if (Secrets.matches(reply.text))
                            "Ответ содержит потенциально секретные данные и не сохранён."
                        else reply.text
                    val kind =
                        when {
                            reply.remember.isNotEmpty() -> "memory"
                            localAnswer != null || !online -> "local"
                            else -> ""
                        }
                    append(
                        Message(safe, follow = reply.follow, kind = kind),
                        next,
                        readAloud = !dialog,
                    )
                }
                if (merged.changes.isNotEmpty()) show("Память обновлена · ${merged.changes.size}")
            } catch (e: CancellationException) {
                if (current.messages.lastOrNull()?.user == true) {
                    current = before
                    draft = text
                }
                throw e
            } catch (e: Exception) {
                if (e is ServiceError && e.status == 429) limited = true
                append(Message(e.userHint(), kind = "error"))
            }
        }
    }

    private suspend fun prepare(
        t: Task,
        from: String? = null,
        permissionChecked: Boolean = false,
        manualChoice: Boolean = false,
    ) {
        pending = null
        if (t.type == "route" && from == null && !context.hasLocation() && !permissionChecked) {
            pending = Pending.Location(t)
            return
        }
        try {
            val choices = phone.prepare(t, from, profile.appAliases)
            pending =
                if (choices.choices.size == 1 && !choices.forceChoice && !manualChoice) {
                    val option = choices.choices.first()
                    if (interrupted) Pending.Resume(option) else Pending.Launch(option)
                } else Pending.Pick(choices)
        } catch (e: NeedStart) {
            pending = Pending.EditPlace(e.task, true, null)
        } catch (e: NeedTarget) {
            pending = Pending.EditPlace(e.task, false, from)
        }
    }

    fun execute(t: Task, from: String? = null, checked: Boolean = false) =
        job("Готовлю действие") {
            try {
                prepare(t, from, checked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                append(Message(e.userHint(), kind = "error"))
            }
        }

    fun choose(o: Option) {
        pending = Pending.Launch(o)
    }

    suspend fun apps() = phone.catalog()

    fun chooseApp(app: AppInfo, rememberAs: String) = choose(phone.appOption(app, rememberAs))

    private fun withAlias(name: String, pkg: String?): Profile {
        val label = cleanAppName(name)
        val key = appKey(label)
        if (key.isEmpty() || !Task("app", label).valid) return profile
        val rest = profile.appAliases.filterKeys { appKey(it) != key }
        return profile.copy(appAliases = if (pkg == null) rest else rest + (label to pkg))
    }

    fun setAlias(name: String, pkg: String?) =
        job("Сохраняю") {
            update(withAlias(name, pkg))
        }

    fun result(o: Option, success: Boolean) {
        pending = null
        job("Сохраняю") {
            val msg =
                when {
                    success -> Message(o.receipt, kind = "action", web = o.web)
                    o.app != null ->
                        Message(
                            "Android не открыл «${o.label}». Проверь, что приложение включено в этом профиле и разрешён запуск из других приложений. Можно привязать другой ярлык в настройках агента.",
                            kind = "error",
                        )
                    o.web.isNotEmpty() ->
                        Message(
                            "Не удалось открыть Карты. Маршрут доступен в браузере.",
                            kind = "error",
                            web = o.web,
                        )
                    else ->
                        Message(
                            "Нет приложения для выполнения команды. Проверь, что оно установлено и включено.",
                            kind = "error",
                        )
                }
            val next =
                if (success && o.app != null && o.rememberAs.isNotBlank())
                    withAlias(o.rememberAs, o.app.pkg)
                else profile
            append(msg, next)
        }
    }
}
