package cn.partialy.pm.network.kg

import android.content.Context

interface DfidStore {
    fun read(): String?
    fun write(dfid: String?)
}

class SharedPrefsDfidStore(context: Context) : DfidStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun read(): String? =
        prefs.getString(KEY_DFID, null)?.trim()?.takeIf { it.isNotEmpty() }

    override fun write(dfid: String?) {
        val clean = dfid?.trim()?.takeIf { it.isNotEmpty() }
        prefs.edit().apply {
            if (clean == null) remove(KEY_DFID) else putString(KEY_DFID, clean)
        }.apply()
    }

    private companion object {
        const val PREFS_NAME = "pm_kg_dfid"
        const val KEY_DFID = "dfid"
    }
}

/**
 * 蓝源 [dfid] 由 [/register/dev] 获取并持久化，供 KG 请求附加。
 */
class DfidHolder(
    private val store: DfidStore? = null,
) {
    @Volatile
    private var cached: String? = store?.read()

    var dfid: String?
        get() = cached
        set(value) {
            val clean = value?.trim()?.takeIf { it.isNotEmpty() }
            cached = clean
            store?.write(clean)
        }

    fun clear() {
        dfid = null
    }
}
