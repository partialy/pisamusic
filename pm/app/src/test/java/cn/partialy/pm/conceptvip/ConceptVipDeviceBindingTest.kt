package cn.partialy.pm.conceptvip

import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.conceptvip.auth.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class ConceptVipDeviceBindingTest {
    private val sample = ConceptVipAccount(userid="123",token="fake-token",mid="1234",credentialRevision="r1",
        extraCookieFields=mapOf("KUGOU_API_GUID" to "test-guid","KUGOU_API_MID" to "1234"))
    private class Access(var accounts: List<ConceptVipAccount>) : ConceptVipAccountAccess {
        var saves = 0
        override fun read() = accounts
        override fun save(account: ConceptVipAccount, expectedRevision: String?): Boolean {
            if (accounts.firstOrNull { it.userid == account.userid }?.credentialRevision != expectedRevision) return false
            saves++
            accounts = accounts.filterNot { it.userid == account.userid } + account
            return true
        }
    }
    @Test fun requestOnlyUsesProvidedFacts() {
        val facts = buildJsonObject { put("uuid","test-guid");put("device","test-device") }
        val request = DeviceRegistrationProtocol.request(sample,facts,1000,"test12")
        assertEquals("userservice.kugou.com",request.url.host)
        assertEquals("/risk/v3/r_register_dev",request.url.encodedPath)
        val buffer = Buffer()
        request.body!!.writeTo(buffer)
        assertEquals(facts,DeviceRegistrationProtocol.decrypt(Base64.getDecoder().decode(buffer.readUtf8()),"test12"))
    }
    @Test fun bindingIsStable() = runBlocking {
        val a = Access(listOf(sample))
        var calls = 0
        val binder = ConceptVipDeviceBinding(a,{calls++; "real-dfid-123"})
        assertEquals(DeviceBindingResult.BOUND,binder.ensure("123"))
        assertEquals(DeviceBindingResult.ALREADY_BOUND,binder.ensure("123"))
        assertEquals(1,calls)
        assertEquals("real-dfid-123",a.accounts.single().dfid)
    }
    @Test fun staleAndDuplicateAreRejected() = runBlocking {
        val a = Access(listOf(sample))
        val b = ConceptVipDeviceBinding(a,{a.accounts=listOf(sample.copy(credentialRevision="r2")); "real-dfid-123"})
        assertEquals(DeviceBindingResult.STALE,b.ensure("123"))
        a.accounts=listOf(sample,sample.copy(userid="456",dfid="real-dfid-123"))
        assertEquals(DeviceBindingResult.UNCONFIRMED,ConceptVipDeviceBinding(a,{"real-dfid-123"}).ensure("123"))
        assertEquals(0,a.saves)
    }
    @Test fun failureHasCooldown() = runBlocking {
        val a = Access(listOf(sample))
        var calls = 0
        val b = ConceptVipDeviceBinding(a,{calls++;error("timeout")},{100L})
        assertEquals(DeviceBindingResult.UNCONFIRMED,b.ensure("123"))
        assertEquals(DeviceBindingResult.BUSY,b.ensure("123"))
        assertEquals(1,calls)
    }
}
