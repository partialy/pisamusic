package cn.partialy.pm.conceptvip

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.account.ConceptVipAccountStore
import cn.partialy.pm.conceptvip.api.*
import cn.partialy.pm.conceptvip.checkin.ConceptVipClaimStore
import cn.partialy.pm.conceptvip.checkin.ConceptVipReceipt
import cn.partialy.pm.conceptvip.schedule.ConceptVipSchedulePolicy
import cn.partialy.pm.conceptvip.auth.ConceptVipAccountAccess
import cn.partialy.pm.conceptvip.auth.ConceptVipQrLogin
import cn.partialy.pm.conceptvip.auth.ConceptVipDeviceRegistration
import cn.partialy.pm.conceptvip.auth.ConceptVipDeviceBinding
import cn.partialy.pm.conceptvip.auth.DeviceBindingResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Device-local account service. Authenticated requests never enter the Pisa gateway. */
internal class ConceptVipService(context: Context) {
    private val appContext=context.applicationContext
    private val store = ConceptVipAccountStore(appContext)
    private val client = ConceptVipDirectClient()
    private val access = object : ConceptVipAccountAccess {
        override fun read() = store.read()
        override fun save(account: ConceptVipAccount, expectedRevision: String?) = store.update(account, expectedRevision)
        override fun commit(account:ConceptVipAccount,expectedRevision:String?)=store.commit(account,expectedRevision)
    }
    val qr = ConceptVipQrLogin(access, client)
    private val registration = ConceptVipDeviceRegistration(context)
    private val binding = ConceptVipDeviceBinding(access, registration::register)

    suspend fun bindDevice(userid: String) = withContext(Dispatchers.IO) { binding.ensure(userid) }
    suspend fun pollQr(id: String) = withContext(Dispatchers.IO) {
        val result = qr.poll(id)
        val uid = result.userid
        if (result.state == "completed" && uid != null && !result.hasDeviceBinding) {
            val bound = binding.ensure(uid)
            result.copy(hasDeviceBinding = bound == DeviceBindingResult.BOUND || bound == DeviceBindingResult.ALREADY_BOUND)
        } else result
    }

    suspend fun list() = withContext(Dispatchers.IO) { store.read().map { it.publicView() } }
    private fun account(userid: String) = store.read().firstOrNull { it.userid == userid } ?: error("账号不存在")
    suspend fun remove(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        cn.partialy.pm.conceptvip.schedule.ConceptVipMonitor.remove(appContext,userid){store.remove(userid,a.credentialRevision)}
    }
    suspend fun history(userid: String) = withContext(Dispatchers.IO) {
        val a = account(userid)
        val guid = a.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
        val mid = a.extraCookieFields["KUGOU_API_MID"] ?: a.mid ?: error("设备信息缺失")
        check(!a.dfid.isNullOrBlank()) { "请先绑定设备" }
        val device = ConceptVipProtocol.deviceFromGuid(guid).copy(mid = mid, dfid = a.dfid)
        val response = client.get(ConceptEndpoint.HISTORY, device, credential = DirectCredential(a.userid, a.token))
        check(account(userid).credentialRevision == a.credentialRevision) { "账号已变更，请重新查询" }
        ConceptVipHistory.read(response,System.currentTimeMillis())
    }
    suspend fun verifyReceipt(userid:String)=withContext(Dispatchers.IO){
        val before=account(userid)
        val day=ConceptVipSchedulePolicy.businessDay(System.currentTimeMillis()).toString()
        val result=history(userid)
        check(account(userid).credentialRevision==before.credentialRevision){"账号已变更，请重新查询"}
        ConceptVipClaimStore(appContext).use{ConceptVipReceipt.reconcile(userid,day,result,it,System.currentTimeMillis())}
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
