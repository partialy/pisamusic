package cn.partialy.pm.ui.guide

import android.content.Context
import android.content.SharedPreferences

/**
 * 独立于业务设置的聚焦式功能引导持久化仓库（`pm_feature_guides`）。
 * 每个引导按唯一 ID 记录完成态，与 App 版本号解耦。
 */
internal object FeatureGuidePrefs {

    private const val PREF_NAME = "pm_feature_guides"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    internal fun storageKey(id: String, policy: GuideShowPolicy): String? = when (policy) {
        GuideShowPolicy.Once -> id
        is GuideShowPolicy.OncePerVersion -> "$id::v::${policy.versionKey}"
        GuideShowPolicy.Manual -> null
    }

    fun isCompleted(context: Context, id: String, policy: GuideShowPolicy = GuideShowPolicy.Once): Boolean =
        isCompleted(prefs(context), id, policy)

    internal fun isCompleted(shared: SharedPreferences, id: String, policy: GuideShowPolicy): Boolean {
        val key = storageKey(id, policy) ?: return false
        return shared.getBoolean(key, false)
    }

    fun markCompleted(context: Context, id: String, policy: GuideShowPolicy = GuideShowPolicy.Once) {
        markCompleted(prefs(context), id, policy)
    }

    internal fun markCompleted(shared: SharedPreferences, id: String, policy: GuideShowPolicy) {
        val key = storageKey(id, policy) ?: return
        if (!shared.getBoolean(key, false)) {
            shared.edit().putBoolean(key, true).apply()
        }
    }

    fun reset(context: Context, id: String) {
        reset(prefs(context), id)
    }

    internal fun reset(shared: SharedPreferences, id: String) {
        val prefix = "$id::v::"
        val editor = shared.edit().remove(id)
        shared.all.keys
            .filter { it.startsWith(prefix) }
            .forEach { editor.remove(it) }
        editor.apply()
    }

    fun resetAll(context: Context) {
        prefs(context).edit().clear().apply()
    }
}
