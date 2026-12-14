package cn.partialy.pm.conceptvip.auth

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import kotlinx.coroutines.CancellationException

internal enum class DeviceBindingResult { BOUND, ALREADY_BOUND, BUSY, UNCONFIRMED, STALE }
internal class ConceptVipDeviceBinding(
    private val accounts: ConceptVipAccountAccess,
    private val register: suspend (ConceptVipAccount) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val boundDevice: (String) -> cn.partialy.pm.network.nativeapi.kg.KgDeviceContext? = { null },
) {
    private val active = mutableSetOf<String>()
    private val lastAttempt = mutableMapOf<String, Long>()
    suspend fun ensure(uid: String): DeviceBindingResult {
        val account = accounts.read().firstOrNull { it.userid == uid } ?: return DeviceBindingResult.STALE
        if (!account.dfid.isNullOrBlank()) return DeviceBindingResult.ALREADY_BOUND
        synchronized(active) {
            if (uid in active || lastAttempt[uid]?.let { clock() - it < 60_000 } == true) return DeviceBindingResult.BUSY
            active.add(uid)
            lastAttempt[uid] = clock()
        }
        try {
            val dfid = register(account)
            if (!DeviceRegistrationProtocol.validDfid(dfid)) return DeviceBindingResult.UNCONFIRMED
            val all = accounts.read()
            if (all.any { it.userid != uid && it.dfid == dfid }) return DeviceBindingResult.UNCONFIRMED
            if (all.firstOrNull { it.userid == uid }?.credentialRevision != account.credentialRevision) return DeviceBindingResult.STALE
            val device = boundDevice(uid)
            val updated = if (device == null) account.copy(dfid = dfid) else account.copy(
                dfid = dfid, mid = device.mid, uuid = device.guid,
                extraCookieFields = account.extraCookieFields + mapOf("KUGOU_API_GUID" to device.guid, "KUGOU_API_MID" to device.mid),
            )
            return if (accounts.save(updated,account.credentialRevision)) DeviceBindingResult.BOUND else DeviceBindingResult.STALE
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { return DeviceBindingResult.UNCONFIRMED }
        finally { synchronized(active) { active.remove(uid) } }
    }
}
