package cn.partialy.pm.conceptvip.contribution

import com.google.gson.JsonObject

internal data class ConceptSyncState(
    val credentialId:String,val revision:Long,val enabled:Boolean,val autoSync:Boolean,
    val refreshOwner:String,val loginMode:String,
)
internal data class ConceptSyncStateView(
    val state:ConceptSyncState,
    val revokeTicket:String?,
    val pendingSync:Boolean=false,
    val pendingConflict:Boolean=false,
    val enableTicket:String?=null,
)
internal object ConceptSyncStateParser{
    fun read(raw:JsonObject,expectedId:String):ConceptSyncState{
        fun text(o:JsonObject,key:String)=o.get(key)?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isString}?.asString
        fun flag(key:String)=raw.get(key)?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isBoolean}?.asBoolean
            ?:error("同步状态不可用")
        val revision=raw.get("revision")?.takeIf{it.isJsonPrimitive&&it.asJsonPrimitive.isNumber}?.let{
            runCatching{it.asBigDecimal.longValueExact()}.getOrNull()
        }
        val refreshOwner=text(raw,"refreshOwner")
        check(expectedId.matches(Regex("[a-zA-Z0-9_-]{1,64}"))&&text(raw,"credentialId")==expectedId&&text(raw,"source")=="kg-lite"&&
            revision!=null&&revision in 1..9007199254740991L&&refreshOwner in setOf("client","server")){"同步状态不可用"}
        val enabled=flag("enabled");val autoSync=flag("autoSync")
        val mode=raw.get("authorization")?.takeIf{it.isJsonObject}?.asJsonObject?.let{text(it,"loginMode")}
            ?.takeIf{it in setOf("client_login","server_login")} ?:"unknown"
        check(!autoSync||(enabled&&refreshOwner=="client"&&mode=="client_login")){"同步状态不一致"}
        return ConceptSyncState(expectedId,requireNotNull(revision),enabled,autoSync,requireNotNull(refreshOwner),mode)
    }
}
