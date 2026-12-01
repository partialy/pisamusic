package cn.partialy.pm.network.cookie

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/** 本机加密存储咪咕 / 5sing / 千千网页登录凭据，按当前 Pisa 账号隔离。 */
@Singleton
class WebMusicSessionStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val revisions = mutableMapOf<WebMusicLoginSource, Long>()

    internal data class Attempt(val source: WebMusicLoginSource, val generation: Long, val revision: Long)

    internal fun begin(source: WebMusicLoginSource): Attempt = synchronized(AccountSessionStore.libraryBoundary) {
        val next = (revisions[source] ?: 0L) + 1L
        revisions[source] = next
        Attempt(source, AccountSessionStore.libraryGeneration, next)
    }

    internal fun isCurrent(attempt: Attempt): Boolean = synchronized(AccountSessionStore.libraryBoundary) {
        attempt.generation == AccountSessionStore.libraryGeneration &&
            attempt.revision == (revisions[attempt.source] ?: 0L)
    }

    internal fun cancel(attempt: Attempt) {
        synchronized(AccountSessionStore.libraryBoundary) {
            if (isCurrent(attempt)) {
                revisions[attempt.source] = (revisions[attempt.source] ?: 0L) + 1L
            }
        }
    }

    private fun file(source: WebMusicLoginSource): AtomicFile {
        val account = AccountSessionStore.read(context)
        val id = if (account.loggedIn) account.user.id else ""
        val scope = MessageDigest.getInstance("SHA-256").digest(id.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        return AtomicFile(File(context.noBackupFilesDir, "web-music-${source.sourceKey}-$scope.enc"))
    }

    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null || !create) return existing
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

    internal fun save(attempt: Attempt, candidate: WebMusicSession): Boolean = synchronized(AccountSessionStore.libraryBoundary) {
        if (!isCurrent(attempt) || attempt.source != candidate.source) return@synchronized false
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, requireNotNull(key(true)))
        val data = JSONObject()
            .put("cookie", candidate.cookie)
            .put("userId", candidate.userId)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val iv = cipher.iv
        require(iv.size == 12)
        val payload = byteArrayOf(1) + iv + cipher.doFinal(data)
        val target = file(candidate.source)
        val out = target.startWrite()
        try {
            out.write(payload)
            target.finishWrite(out)
        } catch (error: Exception) {
            target.failWrite(out)
            throw error
        }
        revisions[candidate.source] = (revisions[candidate.source] ?: 0L) + 1L
        true
    }

    internal fun read(source: WebMusicLoginSource): WebMusicSession? = synchronized(AccountSessionStore.libraryBoundary) {
        runCatching {
            val payload = file(source).readFully()
            require(payload.size in 30..131072 && payload[0] == 1.toByte())
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, requireNotNull(key(false)), GCMParameterSpec(128, payload.copyOfRange(1, 13)))
            val data = JSONObject(String(cipher.doFinal(payload.copyOfRange(13, payload.size)), Charsets.UTF_8))
            WebMusicLoginPolicy.parseSession(source, data.getString("cookie"))
        }.getOrNull()
    }

    fun hasSession(source: WebMusicLoginSource): Boolean = read(source) != null

    fun clear(source: WebMusicLoginSource) = synchronized(AccountSessionStore.libraryBoundary) {
        revisions[source] = (revisions[source] ?: 0L) + 1L
        file(source).delete()
    }

    private companion object {
        const val ALIAS = "pisa.web.music.session.v1"
    }
}
