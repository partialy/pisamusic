package cn.partialy.pm.network.cookie

import android.content.Context
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.account.ConceptVipCookie
import cn.partialy.pm.conceptvip.auth.ConceptVipRefreshStore
import cn.partialy.pm.network.api.KgLiteApiService
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicSourceRuntime
import cn.partialy.pm.network.login.UnifiedAuthorizedCredential
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

@Singleton
class KlPersonalAccountRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val kgLiteApi: KgLiteApiService,
    private val configManager: ConfigManager,
) {
    private val store = ConceptVipAccountStore(context.applicationContext, personal = true)
    private val refreshStore = ConceptVipRefreshStore(
        File(context.applicationContext.noBackupFilesDir, "kl-personal-refresh-state.json"),
    )
    private val mutableState = MutableStateFlow(readInitialState())
    val state = mutableState.asStateFlow()

    @Volatile
    private var migrated = false

    private fun ensureSingleSlot(): ConceptVipAccount? {
        if (!migrated) {
            migrated = true
            val dropped = store.migratePersonalSingleSlot { uid ->
                refreshStore.read(uid)?.needsRelogin == true
            }
            dropped.forEach { refreshStore.remove(it) }
        }
        return store.read().firstOrNull()
    }

    private fun readInitialState(): ThirdPartyAccountState {
        val account = ensureSingleSlot() ?: return ThirdPartyAccountState(
            source = SOURCE_KL,
            profile = null,
            loggedIn = false,
            validity = ThirdPartyLoginValidity.UNCHECKED,
            sessionKey = "",
        )
        val expired = refreshStore.read(account.userid)?.needsRelogin == true
        return ThirdPartyAccountState(
            source = SOURCE_KL,
            profile = MusicLoginProfile(
                userId = account.userid,
                nickname = account.nickname.ifBlank { account.userid },
                avatarUrl = "",
                isVip = null,
            ),
            loggedIn = true,
            validity = if (expired) ThirdPartyLoginValidity.EXPIRED else ThirdPartyLoginValidity.UNCHECKED,
            sessionKey = "${account.userid}:${account.credentialRevision}",
        )
    }

    fun snapshotState(): ThirdPartyAccountState = synchronized(this) {
        val current = mutableState.value
        val account = ensureSingleSlot()
        if (account == null) {
            ThirdPartyAccountState(SOURCE_KL, null, false, ThirdPartyLoginValidity.UNCHECKED, sessionKey = "")
        } else {
            val key = "${account.userid}:${account.credentialRevision}"
            if (current.sessionKey == key && current.loggedIn) current else readInitialState()
        }
    }

    fun sessionKey(): String = ensureSingleSlot()?.let { "${it.userid}:${it.credentialRevision}" }.orEmpty()

    suspend fun saveFromAuthorized(cred: UnifiedAuthorizedCredential): ThirdPartyAccountState = withContext(Dispatchers.IO) {
        val previousUid = ensureSingleSlot()?.userid
        val token = cred.token ?: error("KL 登录凭据缺少 token")
        val saved = store.commit(
            ConceptVipAccount(
                userid = cred.accountId,
                token = token,
                dfid = cred.dfid,
                mid = cred.mid,
                uuid = cred.uuid,
                nickname = cred.nickname.orEmpty().ifBlank { cred.accountId },
                extraCookieFields = cred.extraFields,
                autoCheckinEnabled = false,
            ),
            expectedRevision = null,
        ) ?: error("保存 KL 三方账号失败")
        if (previousUid != null && previousUid != saved.userid) {
            refreshStore.remove(previousUid)
        }
        refreshStore.clearRelogin(saved.userid)
        val next = ThirdPartyAccountState(
            source = SOURCE_KL,
            profile = MusicLoginProfile(
                userId = saved.userid,
                nickname = saved.nickname.ifBlank { saved.userid },
                avatarUrl = "",
                isVip = null,
            ),
            loggedIn = true,
            validity = ThirdPartyLoginValidity.UNCHECKED,
            sessionKey = "${saved.userid}:${saved.credentialRevision}",
        )
        mutableState.value = next
        fetchProfile()
    }

    suspend fun clear(): ThirdPartyAccountState = withContext(Dispatchers.IO) {
        val clearedUid = store.clearPersonal()
        if (clearedUid != null) {
            refreshStore.remove(clearedUid)
        }
        val empty = ThirdPartyAccountState(SOURCE_KL, null, false, ThirdPartyLoginValidity.UNCHECKED, sessionKey = "")
        mutableState.value = empty
        empty
    }

    internal suspend fun listKlAutoTransferChoices(): List<ConceptVipService.TransferChoice> = withContext(Dispatchers.IO) {
        ConceptVipService(context.applicationContext, personal = true).transferChoices()
    }

    internal suspend fun importFromKlAuto(choice: ConceptVipService.TransferChoice): Boolean = withContext(Dispatchers.IO) {
        val ok = ConceptVipService(context.applicationContext, personal = true).importAccount(choice)
        if (ok) {
            mutableState.value = readInitialState()
            fetchProfile()
        }
        ok
    }

    suspend fun fetchProfile(): ThirdPartyAccountState = withContext(Dispatchers.IO) {
        val account = ensureSingleSlot()
        if (account == null) {
            val empty = ThirdPartyAccountState(SOURCE_KL, null, false, ThirdPartyLoginValidity.UNCHECKED, sessionKey = "")
            mutableState.value = empty
            return@withContext empty
        }
        val key = "${account.userid}:${account.credentialRevision}"
        val runtime = configManager.captureRuntimeState()
        val kgLiteBase = MusicSourceRuntime.kgLiteServiceBaseUrl(runtime)
        if (kgLiteBase == null) {
            val unchecked = readInitialState()
            mutableState.value = unchecked
            return@withContext unchecked
        }

        val cookie = ConceptVipCookie.build(account)
        val now = System.currentTimeMillis()
        try {
            val (infoResp, vipResp) = coroutineScope {
                val infoDeferred = async {
                    kgLiteApi.getUserInfo(runtime, cookie, now, UUID.randomUUID().toString())
                }
                val vipDeferred = async {
                    runCatching { kgLiteApi.getVipDetail(runtime, cookie, now, UUID.randomUUID().toString()) }.getOrNull()
                }
                infoDeferred.await() to vipDeferred.await()
            }

            if (infoResp.code() == 502) {
                refreshStore.recordAuthExpired(account.userid, now)
                return@withContext emitExpired(account, key)
            }
            val infoText = infoResp.body()?.string().orEmpty()
            if (!infoResp.isSuccessful || infoText.isBlank()) {
                return@withContext mutableState.value
            }
            val infoRoot = JSONObject(infoText)
            val errCode = infoRoot.optInt("error_code", 0)
            if (errCode == 20017) {
                refreshStore.recordAuthExpired(account.userid, now)
                return@withContext emitExpired(account, key)
            }
            if (infoRoot.optInt("status", 0) != 1 || errCode != 0) {
                return@withContext mutableState.value
            }
            val data = infoRoot.optJSONObject("data") ?: infoRoot
            val respUid = data.opt("userid")?.toString()?.trim().orEmpty()
            if (respUid.isNotEmpty() && respUid != account.userid) {
                return@withContext mutableState.value
            }

            val nickname = data.optString("nickname", "").trim()
                .ifEmpty { data.optString("username", "").trim() }
                .ifEmpty { account.nickname.ifBlank { account.userid } }
            val rawPic = data.optString("pic", "").trim()
            val avatar = when {
                rawPic.startsWith("http://") -> "https://${rawPic.removePrefix("http://")}"
                rawPic.startsWith("https://") -> rawPic
                else -> ""
            }

            refreshStore.clearRelogin(account.userid)

            var isVip: Boolean? = null
            if (vipResp != null && vipResp.isSuccessful) {
                val vipText = vipResp.body()?.string().orEmpty()
                if (vipText.isNotBlank()) {
                    val vipRoot = JSONObject(vipText)
                    if (vipRoot.optInt("error_code", 0) != 20017 && vipRoot.optInt("status", 0) == 1) {
                        val vipData = vipRoot.optJSONObject("data") ?: vipRoot
                        isVip = MusicMembershipPolicy.flagWithExpiry(
                            vipData.opt("is_vip")?.toString(),
                            vipData.opt("vip_end_time")?.toString(),
                            now,
                        )
                    }
                }
            }

            val validState = ThirdPartyAccountState(
                source = SOURCE_KL,
                profile = MusicLoginProfile(
                    userId = account.userid,
                    nickname = nickname,
                    avatarUrl = avatar,
                    isVip = isVip,
                ),
                loggedIn = true,
                validity = ThirdPartyLoginValidity.VALID,
                sessionKey = key,
            )
            mutableState.value = validState
            validState
        } catch (_: Exception) {
            mutableState.value
        }
    }

    private fun emitExpired(account: ConceptVipAccount, key: String): ThirdPartyAccountState {
        val expired = ThirdPartyAccountState(
            source = SOURCE_KL,
            profile = MusicLoginProfile(
                userId = account.userid,
                nickname = account.nickname.ifBlank { account.userid },
                avatarUrl = "",
                isVip = null,
            ),
            loggedIn = true,
            validity = ThirdPartyLoginValidity.EXPIRED,
            sessionKey = key,
        )
        mutableState.value = expired
        return expired
    }

    companion object {
        const val SOURCE_KL = "kg-lite"
    }
}
