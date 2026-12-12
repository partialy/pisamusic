package cn.partialy.pm.conceptvip

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.api.*
import cn.partialy.pm.conceptvip.auth.ConceptVipAccountAccess
import cn.partialy.pm.conceptvip.auth.ConceptVipQrLogin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Device-local account service. Authenticated requests never enter the Pisa gateway. */
internal class ConceptVipService(context: Context) {
    private val store = ConceptVipAccountStore(context.applicationContext)
    private val client = ConceptVipDirectClient()
    val qr = ConceptVipQrLogin(object : ConceptVipAccountAccess {
        override fun read() = store.read()
        override fun save(account: ConceptVipAccount, expectedRevision: String?) = store.update(account, expectedRevision)
    }, client)

    suspend fun list() = withContext(Dispatchers.IO) { store.read().map { it.publicView() } }
    private fun account(userid: String) = store.read().firstOrNull { it.userid == userid } ?: error("账号不存在")
    suspend fun remove(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        check(store.remove(userid, a.credentialRevision)) { "账号已变更" }
    }
    suspend fun vip(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        val guid = a.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失，请重新登录")
        val mid = a.extraCookieFields["KUGOU_API_MID"] ?: a.mid ?: error("设备信息缺失，请重新登录")
        val device = ConceptVipProtocol.deviceFromGuid(guid).copy(mid = mid, dfid = a.dfid)
        val response = client.get(ConceptEndpoint.UNION_VIP, device, credential = DirectCredential(a.userid, a.token))
        check(account(userid).credentialRevision == a.credentialRevision) { "账号已变更，请重新查询" }
        ConceptVipResponse.vip(response, System.currentTimeMillis())
    }
}
