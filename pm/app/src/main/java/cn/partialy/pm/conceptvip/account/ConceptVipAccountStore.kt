package cn.partialy.pm.conceptvip.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Device-local only; never pass this model to UI, export, logs or general account sync. */
@Serializable
internal data class ConceptVipAccount(
    val userid: String,
    val token: String,
    val dfid: String? = null,
    val mid: String? = null,
    val uuid: String? = null,
    val nickname: String = "",
    val extraCookieFields: Map<String, String> = emptyMap(),
    val autoCheckinEnabled: Boolean = false,
    val credentialRevision: String = UUID.randomUUID().toString(),
) {
    internal fun validate() {
        require(userid.matches(Regex("[1-9][0-9]{0,29}"))) { "账号标识无效" }
        require(token.isNotBlank()) { "账号凭据为空" }
        require(credentialRevision.isNotBlank())
        ConceptVipCookie.build(this)
    }
    fun publicView() = ConceptVipAccountView(userid, nickname, !dfid.isNullOrBlank(), autoCheckinEnabled)
    override fun toString() = "ConceptVipAccount(redacted)"
}

data class ConceptVipAccountView(val userid: String, val nickname: String, val hasDeviceBinding: Boolean, val autoCheckinEnabled: Boolean)

/** Pure merge policy used by explicit imports; never combine credentials from different sessions. */
internal fun planKlImport(accounts: List<ConceptVipAccount>, incoming: ConceptVipAccount, targetRevision: String?, personal: Boolean): List<ConceptVipAccount>? {
    if (personal) {
        val current = accounts.firstOrNull()
        if (current?.credentialRevision != targetRevision) return null
        val candidate = incoming.copy(
            autoCheckinEnabled = false,
            credentialRevision = UUID.randomUUID().toString(),
        )
        candidate.validate()
        return listOf(candidate)
    }
    val current = accounts.singleOrNull { it.userid == incoming.userid }
    if (current?.credentialRevision != targetRevision) return null
    val candidate = incoming.copy(autoCheckinEnabled = current?.autoCheckinEnabled ?: false,
        credentialRevision = UUID.randomUUID().toString())
    candidate.validate()
    check(candidate.dfid.isNullOrBlank() || accounts.none { it.userid != candidate.userid && it.dfid == candidate.dfid }) { "设备绑定与其他账号冲突" }
    return accounts.filterNot { it.userid == candidate.userid } + candidate
}

/** Device scope, independent of Pisa account identity. No plaintext fallback. */
internal class ConceptVipAccountStore(context: Context, private val personal: Boolean = false) {
    private val appContext = context.applicationContext
    private val bindings = cn.partialy.pm.network.nativeapi.kg.KgAccountDeviceStore(context)
    private val alias = if (personal) "pisa-kl-personal-accounts-v1" else ALIAS
    private val target = AtomicFile(File(context.applicationContext.noBackupFilesDir, if (personal) "kl-personal-accounts-v1.enc" else "concept-vip-accounts-v1.enc"))
    private val json = Json { ignoreUnknownKeys = true }
    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create) { "概念会员安全存储密钥不可用" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).setRandomizedEncryptionRequired(true).build())
        }.generateKey()
    }

    fun read(): List<ConceptVipAccount> = synchronized(LOCK) {
        val bytes = try {
            target.readFully()
        } catch (error: java.io.FileNotFoundException) {
            if (target.baseFile.exists() || File(target.baseFile.path + ".bak").exists()) throw error
            return@synchronized emptyList()
        }
        check(bytes.size >= 29 && bytes[0] == 1.toByte()) { "概念会员存储格式错误" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
        val accounts = try {
            json.decodeFromString<List<ConceptVipAccount>>(cipher.doFinal(bytes.copyOfRange(13, bytes.size)).toString(Charsets.UTF_8))
        } catch (_: Exception) {
            error("概念会员凭据无法解密或读取")
        }
        accounts.forEach { it.validate(); registerExistingBinding(it) }
        check(accounts.map { it.userid }.toSet().size == accounts.size) { "账号存储冲突" }
        accounts.map { account ->
            val known = bindings.find(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KL, account.userid)
            if (known == null) account else account.copy(
                dfid = known.dfid, mid = known.mid, uuid = known.guid,
                extraCookieFields = account.extraCookieFields.filterKeys {
                    !it.equals("KUGOU_API_GUID", true) && !it.equals("KUGOU_API_MID", true)
                } + mapOf("KUGOU_API_GUID" to known.guid, "KUGOU_API_MID" to known.mid),
            )
        }
    }

    private fun registerExistingBinding(account: ConceptVipAccount) {
        val guid = account.extraCookieFields["KUGOU_API_GUID"] ?: return
        val mid = account.extraCookieFields["KUGOU_API_MID"] ?: account.mid ?: return
        if (!cn.partialy.pm.network.nativeapi.kg.KgDeviceContext.validDfid(account.dfid)) return
        bindings.adopt(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KL, account.userid,
            cn.partialy.pm.network.nativeapi.kg.KgDeviceContext(guid, mid, account.dfid))
    }

    /** Opaque revision avoids ABA after account deletion and re-login. */
    fun update(account: ConceptVipAccount, expectedRevision: String?): Boolean = commit(account,expectedRevision)!=null

    fun migratePersonalSingleSlot(isExpired: (String) -> Boolean = { false }): List<String> = synchronized(LOCK) {
        if (!personal) return@synchronized emptyList()
        val accounts = read()
        if (accounts.size <= 1) return@synchronized emptyList()
        val kept = accounts.firstOrNull { !isExpired(it.userid) } ?: accounts.first()
        val dropped = accounts.filter { it.userid != kept.userid }.map { it.userid }
        save(listOf(kept.copy(autoCheckinEnabled = false)))
        dropped
    }

    fun clearPersonal(): String? = synchronized(LOCK) {
        if (!personal) return@synchronized null
        val current = read().firstOrNull() ?: return@synchronized null
        save(emptyList())
        current.userid
    }

    /** 仅清空 KLAUTO (auto) 作用域本地加密凭据，严禁触碰 personal 作用域。 */
    fun clearAuto(): List<String> = synchronized(LOCK) {
        if (personal) return@synchronized emptyList()
        val removed = runCatching { read().map { it.userid } }.getOrDefault(emptyList())
        runCatching { target.delete() }
        removed
    }

    fun commit(account: ConceptVipAccount, expectedRevision: String?): ConceptVipAccount? = synchronized(LOCK) {
        account.validate()
        val accounts = read()
        val current = if (personal) accounts.firstOrNull() else accounts.firstOrNull { it.userid == account.userid }
        if (personal) {
            if (expectedRevision != null && current?.credentialRevision != expectedRevision) return@synchronized null
        } else {
            if (current?.credentialRevision != expectedRevision) return@synchronized null
        }
        val sameUser = if (current?.userid == account.userid) current else null
        if (bindings.find(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KL, account.userid) == null) {
            ConceptVipAccountStore(appContext, !personal).read()
        }
        val known = bindings.find(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KL, account.userid)
        val candidate = if (known != null) account.copy(
            dfid = known.dfid, mid = known.mid, uuid = known.guid,
            extraCookieFields = (sameUser?.extraCookieFields.orEmpty() + account.extraCookieFields)
                .filterKeys { !it.equals("KUGOU_API_GUID", true) && !it.equals("KUGOU_API_MID", true) } +
                mapOf("KUGOU_API_GUID" to known.guid, "KUGOU_API_MID" to known.mid),
            autoCheckinEnabled = if (personal) false else account.autoCheckinEnabled,
            credentialRevision = UUID.randomUUID().toString(),
        ) else account.copy(
            dfid = ConceptVipCookie.stableDeviceField(sameUser?.dfid, account.dfid),
            mid = ConceptVipCookie.stableDeviceField(sameUser?.mid, account.mid),
            uuid = ConceptVipCookie.stableDeviceField(sameUser?.uuid, account.uuid),
            extraCookieFields = ConceptVipCookie.mergeExtras(sameUser?.extraCookieFields.orEmpty(), account.extraCookieFields),
            autoCheckinEnabled = if (personal) false else account.autoCheckinEnabled,
            credentialRevision = UUID.randomUUID().toString(),
        )
        candidate.validate()
        registerExistingBinding(candidate)
        if (personal) {
            save(listOf(candidate))
        } else {
            check(candidate.dfid.isNullOrBlank() || accounts.none { it.userid != candidate.userid && it.dfid == candidate.dfid }) { "设备绑定与其他账号冲突" }
            save(accounts.filterNot { it.userid == account.userid } + candidate)
        }
        candidate
    }

    /** Explicit transfer only: replace the complete credential tuple, not a token/device mixture. */
    fun importFrom(source: ConceptVipAccountStore, userid: String, sourceRevision: String, targetRevision: String?): Boolean = synchronized(LOCK) {
        require(source.personal != personal)
        val incoming = source.read().singleOrNull { it.userid == userid && it.credentialRevision == sourceRevision }
            ?: return@synchronized false
        val accounts = read()
        val next = planKlImport(accounts, incoming, targetRevision, personal) ?: return@synchronized false
        save(next)
        true
    }

    fun remove(userid: String, expectedRevision: String): Boolean = synchronized(LOCK) {
        val accounts = read()
        if (accounts.none { it.userid == userid && it.credentialRevision == expectedRevision }) return@synchronized false
        save(accounts.filterNot { it.userid == userid })
        true
    }

    private fun save(accounts: List<ConceptVipAccount>) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        require(cipher.iv.size == 12)
        val payload = byteArrayOf(1) + cipher.iv + cipher.doFinal(json.encodeToString(accounts).toByteArray(Charsets.UTF_8))
        val stream = target.startWrite()
        try {
            stream.write(payload)
            target.finishWrite(stream)
        } catch (e: Exception) {
            target.failWrite(stream)
            throw e
        }
    }

    companion object {
        private const val ALIAS = "pisa-concept-vip-accounts-v1"
        private val LOCK = Any()
    }
}
