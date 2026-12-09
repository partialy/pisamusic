package cn.partialy.pm.network.auth

import android.content.Context
import cn.partialy.pm.model.AccountAuthResult
import cn.partialy.pm.model.AccountUser

object AccountSessionStore {
    val libraryBoundary = Any()
    @Volatile var libraryGeneration: Long = 0
        private set
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun onLibraryAccountChanged(listener: () -> Unit) { listeners.add(listener) }
    fun removeLibraryAccountChangedListener(listener: () -> Unit) { listeners.remove(listener) }
    private fun notifyLibraryAccountChanged() { libraryGeneration++; listeners.forEach { it() } }
    private const val PREFS_NAME = "pm_account_session"
    private const val KEY_TOKEN = "token"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_USERNAME = "username"
    private const val KEY_NICKNAME = "nickname"
    private const val KEY_EMAIL = "email"
    private const val KEY_PHONE = "phone"
    private const val KEY_GENDER = "gender"
    private const val KEY_BIRTHDAY = "birthday"
    private const val KEY_BIO = "bio"
    private const val KEY_AVATAR = "avatar"
    private const val KEY_AVATAR_KEY = "avatar_key"
    private const val KEY_AVATAR_URL = "avatar_url"
    private const val KEY_CREATED_AT = "created_at"
    private const val KEY_LAST_LOGIN_AT = "last_login_at"
    private const val KEY_VIP = "vip"
    private const val KEY_VIP_EXPIRES_AT = "vip_expires_at"
    private const val KEY_VIP_LEVEL = "vip_level"
    private const val KEY_CONTRIBUTOR = "is_contributor"
    private const val KEY_CONTRIBUTOR_GROWTH = "contributor_growth"
    private const val KEY_USERNAME_CHANGES_REMAINING = "username_changes_remaining_today"

    data class Session(
        val token: String,
        val expiresAt: Long,
        val user: AccountUser,
    ) {
        val loggedIn: Boolean get() = token.isNotBlank() && user.id.isNotBlank()
        val vipActive: Boolean
            get() = loggedIn &&
                user.vip &&
                user.vipExpiresAt?.let { it > System.currentTimeMillis() } == true
    }

    fun read(context: Context): Session {
        val sp = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return Session(
            token = sp.getString(KEY_TOKEN, "").orEmpty(),
            expiresAt = sp.getLong(KEY_EXPIRES_AT, 0L),
            user = AccountUser(
                id = sp.getString(KEY_USER_ID, "").orEmpty(),
                username = sp.getString(KEY_USERNAME, "").orEmpty(),
                nickname = sp.getString(KEY_NICKNAME, "").orEmpty(),
                email = sp.getString(KEY_EMAIL, "").orEmpty(),
                phone = sp.getString(KEY_PHONE, null),
                gender = sp.getString(KEY_GENDER, null),
                birthday = sp.getString(KEY_BIRTHDAY, null),
                bio = sp.getString(KEY_BIO, null),
                avatar = sp.getString(KEY_AVATAR, "").orEmpty(),
                avatarKey = sp.getString(KEY_AVATAR_KEY, "default").orEmpty().ifBlank { "default" },
                avatarUrl = sp.getString(KEY_AVATAR_URL, "").orEmpty(),
                createdAt = sp.getLong(KEY_CREATED_AT, 0L),
                lastLoginAt = sp.getLong(KEY_LAST_LOGIN_AT, 0L).takeIf { it > 0L },
                vip = sp.getBoolean(KEY_VIP, false),
                vipExpiresAt = sp.getLong(KEY_VIP_EXPIRES_AT, 0L)
                    .takeIf { sp.contains(KEY_VIP_EXPIRES_AT) },
                vipLevel = sp.getInt(KEY_VIP_LEVEL, 1).coerceAtLeast(1),
                isContributor = sp.getBoolean(KEY_CONTRIBUTOR, false),
                contributorGrowth = sp.getString(KEY_CONTRIBUTOR_GROWTH, null)?.let { json ->
                    runCatching { com.google.gson.Gson().fromJson(json, cn.partialy.pm.model.ContributorGrowth::class.java) }.getOrNull()
                },
                usernameChangesRemainingToday = sp.getInt(KEY_USERNAME_CHANGES_REMAINING, 5).coerceIn(0, 5),
            ),
        )
    }

    fun save(context: Context, result: AccountAuthResult) = synchronized(libraryBoundary) {
        val previousId = read(context).let { if (it.loggedIn) it.user.id else "" }
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TOKEN, result.token)
            .putLong(KEY_EXPIRES_AT, result.expiresAt)
            .putString(KEY_USER_ID, result.user.id)
            .putString(KEY_USERNAME, result.user.username)
            .putString(KEY_NICKNAME, result.user.nickname)
            .putString(KEY_EMAIL, result.user.email)
            .putString(KEY_PHONE, result.user.phone)
            .putString(KEY_GENDER, result.user.gender)
            .putString(KEY_BIRTHDAY, result.user.birthday)
            .putString(KEY_BIO, result.user.bio)
            .putString(KEY_AVATAR, result.user.avatar)
            .putString(KEY_AVATAR_KEY, result.user.avatarKey.ifBlank { "default" })
            .putString(KEY_AVATAR_URL, result.user.avatarUrl.ifBlank { result.user.avatar })
            .putLong(KEY_CREATED_AT, result.user.createdAt)
            .putLong(KEY_LAST_LOGIN_AT, result.user.lastLoginAt ?: 0L)
            .putBoolean(KEY_VIP, result.user.vip)
            .putInt(KEY_VIP_LEVEL, result.user.vipLevel.coerceAtLeast(1))
            .putBoolean(KEY_CONTRIBUTOR, result.user.isContributor)
            .putString(KEY_CONTRIBUTOR_GROWTH, result.user.contributorGrowth?.let { com.google.gson.Gson().toJson(it) })
            .putInt(KEY_USERNAME_CHANGES_REMAINING, result.user.usernameChangesRemainingToday.coerceIn(0, 5))
            .apply {
                result.user.vipExpiresAt?.let { putLong(KEY_VIP_EXPIRES_AT, it) }
                    ?: remove(KEY_VIP_EXPIRES_AT)
            }
            .apply()
        TokenManager.setToken(result.token)
        if (previousId != result.user.id) notifyLibraryAccountChanged()
    }

    fun updateUser(context: Context, user: AccountUser) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_USER_ID, user.id)
            .putString(KEY_USERNAME, user.username)
            .putString(KEY_NICKNAME, user.nickname)
            .putString(KEY_EMAIL, user.email)
            .putString(KEY_PHONE, user.phone)
            .putString(KEY_GENDER, user.gender)
            .putString(KEY_BIRTHDAY, user.birthday)
            .putString(KEY_BIO, user.bio)
            .putString(KEY_AVATAR, user.avatar)
            .putString(KEY_AVATAR_KEY, user.avatarKey.ifBlank { "default" })
            .putString(KEY_AVATAR_URL, user.avatarUrl.ifBlank { user.avatar })
            .putLong(KEY_CREATED_AT, user.createdAt)
            .putLong(KEY_LAST_LOGIN_AT, user.lastLoginAt ?: 0L)
            .putBoolean(KEY_VIP, user.vip)
            .putInt(KEY_VIP_LEVEL, user.vipLevel.coerceAtLeast(1))
            .putBoolean(KEY_CONTRIBUTOR, user.isContributor)
            .putString(KEY_CONTRIBUTOR_GROWTH, user.contributorGrowth?.let { com.google.gson.Gson().toJson(it) })
            .putInt(KEY_USERNAME_CHANGES_REMAINING, user.usernameChangesRemainingToday.coerceIn(0, 5))
            .apply {
                user.vipExpiresAt?.let { putLong(KEY_VIP_EXPIRES_AT, it) }
                    ?: remove(KEY_VIP_EXPIRES_AT)
            }
            .apply()
    }

    fun clear(context: Context) = synchronized(libraryBoundary) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().apply()
        TokenManager.clearToken()
        notifyLibraryAccountChanged()
    }
}
