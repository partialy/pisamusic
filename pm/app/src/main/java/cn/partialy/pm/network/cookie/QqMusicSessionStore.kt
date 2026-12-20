package cn.partialy.pm.network.cookie

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

/** Private, device-local QQ music credentials. Never use general Cookie debug/export or sync. */
@Singleton
class QqMusicSessionStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playlistCandidates: ThirdPartyPlaylistCandidateStore,
    private val favoriteStore: cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteStore,
) {
    private var revision = 0L
    private val mutableChanges = MutableStateFlow(0L)
    internal val changes = mutableChanges.asStateFlow()
    internal data class Attempt(val generation: Long, val revision: Long) {
        val sessionKey: String get() = "$generation:$revision"
    }

    init {
        AccountSessionStore.onLibraryAccountChanged { mutableChanges.update { it + 1 } }
    }

    internal fun sessionKey(): String = synchronized(AccountSessionStore.libraryBoundary) {
        Attempt(AccountSessionStore.libraryGeneration, revision).sessionKey
    }

    internal fun snapshot(): Pair<Attempt, QqMusicSession?> = synchronized(AccountSessionStore.libraryBoundary) {
        Attempt(AccountSessionStore.libraryGeneration, revision) to read()
    }

    internal fun <T> withCurrent(attempt: Attempt, action: () -> T): T? = synchronized(AccountSessionStore.libraryBoundary) {
        if (isCurrent(attempt)) action() else null
    }

    internal fun begin(): Attempt = synchronized(AccountSessionStore.libraryBoundary) {
        Attempt(AccountSessionStore.libraryGeneration, ++revision)
    }
    internal fun isCurrent(attempt: Attempt): Boolean = synchronized(AccountSessionStore.libraryBoundary) {
        attempt.generation == AccountSessionStore.libraryGeneration && attempt.revision == revision
    }
    internal fun cancel(attempt: Attempt) {
        synchronized(AccountSessionStore.libraryBoundary) {
            if (isCurrent(attempt)) revision++
        }
    }

    private fun pisaAccountId(): String {
        val account = AccountSessionStore.read(context)
        return if (account.loggedIn) account.user.id else ""
    }

    private fun scopeHash(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 255) }

    internal fun playlistCacheSource(session: QqMusicSession): String =
        "qq:" + scopeHash("${pisaAccountId()}:${session.userId}")

    private fun file(): AtomicFile =
        AtomicFile(File(context.noBackupFilesDir, "qq-music-" + scopeHash(pisaAccountId()) + ".enc"))
    private fun key(create: Boolean): SecretKey? {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null || !create) return existing
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    internal fun save(attempt: Attempt, candidate: QqMusicSession): Boolean = synchronized(AccountSessionStore.libraryBoundary) {
        if (!isCurrent(attempt)) return@synchronized false
        read()?.takeIf { it.userId != candidate.userId }?.let {
            val oldScope = playlistCacheSource(it)
            playlistCandidates.clearSource(oldScope)
            favoriteStore.clearScope(oldScope)
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, requireNotNull(key(true)))
        val data = JSONObject().put("cookie", candidate.cookie).put("userId", candidate.userId).toString().toByteArray(Charsets.UTF_8)
        val iv = cipher.iv
        require(iv.size == 12)
        val payload = byteArrayOf(1) + iv + cipher.doFinal(data)
        val target = file()
        val out = target.startWrite()
        try {
            out.write(payload)
            target.finishWrite(out)
        } catch (error: Exception) {
            target.failWrite(out)
            throw error
        }
        revision++
        mutableChanges.update { it + 1 }
        true
    }
    internal fun read(): QqMusicSession? = synchronized(AccountSessionStore.libraryBoundary) {
        runCatching {
            val payload = file().readFully()
            require(payload.size in 30..131072 && payload[0] == 1.toByte())
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, requireNotNull(key(false)), GCMParameterSpec(128, payload.copyOfRange(1, 13)))
            val data = JSONObject(String(cipher.doFinal(payload.copyOfRange(13, payload.size)), Charsets.UTF_8))
            QqWebLoginPolicy.pick(data.getString("cookie"))
        }.getOrNull()
    }
    fun hasSession(): Boolean = read() != null
    fun clear() = synchronized(AccountSessionStore.libraryBoundary) {
        read()?.let {
            val oldScope = playlistCacheSource(it)
            playlistCandidates.clearSource(oldScope)
            favoriteStore.clearScope(oldScope)
        }
        revision++
        file().delete()
        mutableChanges.update { it + 1 }
    }
    private companion object { const val ALIAS = "pisa.qq.music.session.v1" }
}
