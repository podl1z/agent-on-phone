package dev.phone.agent

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.annotation.Keep
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import com.google.gson.Gson
import java.io.ByteArrayOutputStream
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Keep
data class Message(
    val content: String,
    val user: Boolean = false,
    val kind: String = "",
    val follow: String = "",
    val id: String = uid(),
    val time: Long = System.currentTimeMillis(),
    val web: String = "",
)

@Keep
data class Dialog(
    val messages: List<Message> = emptyList(),
    val id: String = uid(),
) {
    val title
        get() =
            messages.firstOrNull { it.user }?.content?.replace('\n', ' ')?.take(72) ?: "Новый чат"

    val updated
        get() = messages.lastOrNull()?.time ?: 0L
}

@Keep
data class Profile(
    val facts: List<Fact> = emptyList(),
    val model: String = "",
    val welcomed: Boolean = false,
    val skipIntro: Boolean = false,
    val contextSince: Long = 0L,
    val appAliases: Map<String, String> = emptyMap(),
)

@Keep
data class Preferences(
    val host: String = "urn:uuid:" + uid(),
    val seen: Boolean = false,
    val theme: String = "system",
    val speak: Boolean = false,
    val local: Boolean = false,
    val accounts: List<Registration> = emptyList(),
    val active: String = "",
    val voiceMode: String = "auto",
)

@Keep
data class Registration(val client: String, val subject: String, val email: String) {
    val key
        get() = sha("$subject|$client")
}

@Keep
data class Session(
    val account: Registration,
    val access: String,
    val refresh: String,
    val identity: String,
    val expires: Long,
    val scopes: List<String>,
) {
    val enabled
        get() = "chatgpt.tokens.use.direct" in scopes
}

fun sha(value: String): String =
    Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))

@Entity(tableName = "vault", primaryKeys = ["owner", "kind", "ref"])
data class Record(val owner: String, val kind: String, val ref: String, val payload: ByteArray)

@Dao
interface Records {
    @Query("SELECT * FROM vault WHERE owner=:owner AND kind=:kind AND ref=:ref")
    fun read(owner: String, kind: String, ref: String): Record?

    @Query("SELECT * FROM vault WHERE owner=:owner AND kind=:kind ORDER BY ref")
    fun list(owner: String, kind: String): List<Record>

    @Query("DELETE FROM vault WHERE owner=:owner AND kind=:kind")
    fun clearKind(owner: String, kind: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE) fun put(record: Record)

    @Query("DELETE FROM vault WHERE owner=:owner AND kind=:kind AND ref=:ref")
    fun remove(owner: String, kind: String, ref: String)
}

@Database(entities = [Record::class], version = 1)
abstract class AgentDb : RoomDatabase() {
    abstract fun records(): Records
}

class Store(context: Context, dbName: String = "agent.db", alias: String = "phone-agent.v1") {
    private val db =
        Room.databaseBuilder(context.applicationContext, AgentDb::class.java, dbName).build()
    private val dao = db.records()
    private val gson = Gson()
    private val key: SecretKey by lazy {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)
            ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(
                            alias,
                            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                        )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setKeySize(256)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
    }

    // Keep individual Android Keystore calls small on older devices. The record is still
    // a single AES-GCM operation. Only return the result after doFinal succeeds.
    private fun Cipher.finishRecord(bytes: ByteArray, start: Int = 0): ByteArray {
        val step = 32 * 1024
        if (bytes.size - start <= step) return doFinal(bytes, start, bytes.size - start)
        val out = ByteArrayOutputStream(bytes.size + 16)
        var offset = start
        while (bytes.size - offset > step) {
            update(bytes, offset, step)?.let { out.write(it) }
            offset += step
        }
        out.write(doFinal(bytes, offset, bytes.size - offset))
        return out.toByteArray()
    }

    private fun put(owner: String, kind: String, obj: Any, ref: String = "") {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD("$owner|$kind|$ref".toByteArray())
        val data = cipher.finishRecord(gson.toJson(obj).toByteArray())
        val encrypted = cipher.iv + data
        // A single SQLite cursor row may not fit a long conversation on Android.
        // Keep one authenticated envelope, and split only the ciphertext.
        val chunkSize = 256 * 1024
        val parts = "parts:$kind:$ref"
        atomic {
            dao.clearKind(owner, parts)
            if (encrypted.size <= chunkSize) dao.put(Record(owner, kind, ref, encrypted))
            else {
                dao.put(Record(owner, kind, ref, byteArrayOf()))
                for (offset in encrypted.indices step chunkSize) {
                    val block =
                        encrypted.copyOfRange(offset, minOf(offset + chunkSize, encrypted.size))
                    dao.put(Record(owner, parts, offset.toString().padStart(10, '0'), block))
                }
            }
        }
    }

    private fun payload(r: Record): ByteArray {
        if (r.payload.isNotEmpty()) return r.payload
        val output = ByteArrayOutputStream()
        dao.list(r.owner, "parts:${r.kind}:${r.ref}").forEach { output.write(it.payload) }
        return output.toByteArray()
    }

    private inline fun <reified T> decode(r: Record): T {
        val bytes = payload(r)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, 12))
        cipher.updateAAD("${r.owner}|${r.kind}|${r.ref}".toByteArray())
        return gson.fromJson(
            String(cipher.finishRecord(bytes, 12), Charsets.UTF_8),
            T::class.java,
        )
    }

    fun preferences(): Preferences =
        dao.read("_", "prefs", "")?.let { decode<Preferences>(it) }
            ?: Preferences().also { save(it) }

    fun save(prefs: Preferences) = put("_", "prefs", prefs)

    fun session(owner: String) = dao.read(owner, "session", "")?.let { decode<Session>(it) }

    fun save(session: Session) = put(session.account.key, "session", session)

    fun dropSession(owner: String) = atomic {
        dao.remove(owner, "session", "")
        dao.clearKind(owner, "parts:session:")
    }

    fun profile(owner: String) =
        dao.read(owner, "profile", "")?.let { decode<Profile>(it) } ?: Profile()

    fun save(owner: String, profile: Profile) = put(owner, "profile", profile)

    fun dialogs(owner: String) =
        dao.list(owner, "chat").map { decode<Dialog>(it) }.sortedByDescending { it.updated }

    fun save(owner: String, chat: Dialog) = put(owner, "chat", chat, chat.id)

    fun remove(owner: String, chat: Dialog) = atomic {
        dao.remove(owner, "chat", chat.id)
        dao.clearKind(owner, "parts:chat:${chat.id}")
    }

    fun atomic(block: () -> Unit) = db.runInTransaction(Runnable(block))

    fun close() = db.close()
}
