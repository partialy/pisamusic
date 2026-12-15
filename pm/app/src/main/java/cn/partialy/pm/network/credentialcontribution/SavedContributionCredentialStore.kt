package cn.partialy.pm.network.credentialcontribution

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class SavedContributionStatus {
    SUBMITTED,
    FAILED,
    UNKNOWN,
}

@Serializable
internal data class SavedContributionRecord(
    val id: String,
    val source: String,
    val accountId: String,
    val nickname: String = "",
    val avatarUrl: String = "",
    val cookie: String,
    val status: SavedContributionStatus = SavedContributionStatus.UNKNOWN,
    val lastReason: String? = null,
    val addedAt: Long,
    val updatedAt: Long,
) {
    fun toView(): SavedContributionCredentialView = SavedContributionCredentialView(
        id = id,
        source = source,
        accountId = accountId,
        nickname = nickname,
        avatarUrl = avatarUrl,
        status = status,
        lastReason = lastReason,
        addedAt = addedAt,
        updatedAt = updatedAt,
    )

    override fun toString(): String = "SavedContributionRecord(id=$id, source=$source, accountId=$accountId, status=$status)"
}

data class SavedContributionCredentialView(
    val id: String,
    val source: String,
    val accountId: String,
    val nickname: String,
    val avatarUrl: String,
    val status: SavedContributionStatus,
    val lastReason: String?,
    val addedAt: Long,
    val updatedAt: Long,
)

@Singleton
class SavedContributionCredentialStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val target = AtomicFile(File(context.applicationContext.noBackupFilesDir, FILE_NAME))
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableItems = MutableStateFlow(readAll().map { it.toView() })
    val items: StateFlow<List<SavedContributionCredentialView>> = mutableItems.asStateFlow()

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        check(create) { "凭据加密密钥不可用" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build(),
            )
        }.generateKey()
    }

    private fun readAll(): List<SavedContributionRecord> = synchronized(LOCK) {
        val bytes = try {
            target.readFully()
        } catch (_: java.io.FileNotFoundException) {
            return@synchronized emptyList()
        } catch (_: Exception) {
            return@synchronized emptyList()
        }
        if (bytes.size < 29 || bytes[0] != 1.toByte()) return@synchronized emptyList()
        return@synchronized try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
            val raw = cipher.doFinal(bytes.copyOfRange(13, bytes.size)).toString(Charsets.UTF_8)
            json.decodeFromString<List<SavedContributionRecord>>(raw)
                .sortedByDescending { it.updatedAt }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun writeAll(records: List<SavedContributionRecord>) {
        val sorted = records.sortedByDescending { it.updatedAt }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        require(cipher.iv.size == 12)
        val payload = byteArrayOf(1) + cipher.iv + cipher.doFinal(json.encodeToString(sorted).toByteArray(Charsets.UTF_8))
        val stream = target.startWrite()
        try {
            stream.write(payload)
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
        mutableItems.value = sorted.map { it.toView() }
    }

    fun upsert(
        source: String,
        accountId: String,
        nickname: String,
        avatarUrl: String,
        cookie: String,
        status: SavedContributionStatus,
        lastReason: String?,
        now: Long = System.currentTimeMillis(),
    ): SavedContributionCredentialView = synchronized(LOCK) {
        val list = readAll().toMutableList()
        val cleanId = accountId.trim().ifEmpty { extractUidFromCookie(cookie) }
        val idx = list.indexOfFirst { it.source == source && (cleanId.isNotEmpty() && it.accountId == cleanId || it.cookie == cookie) }
        val next = if (idx >= 0) {
            val existing = list[idx]
            existing.copy(
                accountId = cleanId.ifEmpty { existing.accountId },
                nickname = nickname.ifBlank { existing.nickname },
                avatarUrl = avatarUrl.ifBlank { existing.avatarUrl },
                cookie = cookie,
                status = status,
                lastReason = lastReason,
                updatedAt = now,
            ).also { list[idx] = it }
        } else {
            SavedContributionRecord(
                id = UUID.randomUUID().toString(),
                source = source,
                accountId = cleanId,
                nickname = nickname,
                avatarUrl = avatarUrl,
                cookie = cookie,
                status = status,
                lastReason = lastReason,
                addedAt = now,
                updatedAt = now,
            ).also { list.add(0, it) }
        }
        writeAll(list)
        next.toView()
    }

    fun updateStatus(id: String, status: SavedContributionStatus, lastReason: String?, now: Long = System.currentTimeMillis()): SavedContributionCredentialView? =
        synchronized(LOCK) {
            val list = readAll().toMutableList()
            val idx = list.indexOfFirst { it.id == id }
            if (idx < 0) return@synchronized null
            val updated = list[idx].copy(status = status, lastReason = lastReason, updatedAt = now)
            list[idx] = updated
            writeAll(list)
            updated.toView()
        }

    internal fun readRecord(id: String): SavedContributionRecord? = synchronized(LOCK) {
        readAll().firstOrNull { it.id == id }
    }

    fun delete(id: String): Boolean = synchronized(LOCK) {
        val list = readAll()
        val next = list.filterNot { it.id == id }
        if (next.size == list.size) return@synchronized false
        writeAll(next)
        true
    }

    private fun extractUidFromCookie(cookie: String): String {
        val pairs = cookie.split(";").mapNotNull { seg ->
            val i = seg.indexOf('=')
            if (i > 0) seg.substring(0, i).trim() to seg.substring(i + 1).trim() else null
        }.toMap()
        return pairs["userid"] ?: pairs["musicid"] ?: pairs["str_musicid"] ?: pairs["uin"] ?: ""
    }

    companion object {
        private const val ALIAS = "pisa-firefly-saved-credentials-v1"
        private const val FILE_NAME = "firefly-saved-credentials-v1.enc"
        private val LOCK = Any()
    }
}
