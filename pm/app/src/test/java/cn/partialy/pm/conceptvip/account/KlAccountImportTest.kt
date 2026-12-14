package cn.partialy.pm.conceptvip.account

import org.junit.Assert.*
import org.junit.Test

class KlAccountImportTest {
    private val incoming = ConceptVipAccount("123", "incoming-token", "source-dfid", "source-mid",
        nickname="Source", autoCheckinEnabled=true, credentialRevision="source-revision")
    private val current = incoming.copy(token="old-token", dfid="target-dfid", mid="target-mid",
        nickname="Target", credentialRevision="target-revision")
    @Test fun personalImportCopiesWholeTupleWithoutAutomation() {
        val next = planKlImport(emptyList(), incoming, null, true)!!.single()
        assertEquals(incoming.token,next.token)
        assertEquals(incoming.dfid,next.dfid)
        assertEquals(incoming.mid,next.mid)
        assertFalse(next.autoCheckinEnabled)
        assertNotEquals(incoming.credentialRevision,next.credentialRevision)
        assertTrue(incoming.autoCheckinEnabled)
    }
    @Test fun overwritePreservesTargetAutomationAndOtherAccounts() {
        val other = current.copy(userid="456", dfid="other-dfid")
        val next = planKlImport(listOf(current,other), incoming,current.credentialRevision,false)!!
        assertEquals(other,next.single { it.userid=="456" })
        val changed=next.single { it.userid=="123" }
        assertTrue(changed.autoCheckinEnabled)
        assertEquals(incoming.token,changed.token)
        assertEquals(incoming.dfid,changed.dfid)
        assertNotEquals(current.credentialRevision,changed.credentialRevision)
        assertNull(planKlImport(listOf(current), incoming,"stale",false))
        assertNull(planKlImport(listOf(current), incoming,null,false))
    }
    @Test fun rejectDeviceCollision() {
        val other=incoming.copy(userid="456")
        assertTrue(runCatching { planKlImport(listOf(other),incoming,null,true) }.isFailure)
    }
}
