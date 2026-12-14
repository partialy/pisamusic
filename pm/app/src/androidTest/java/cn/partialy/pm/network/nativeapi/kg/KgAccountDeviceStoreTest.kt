package cn.partialy.pm.network.nativeapi.kg

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class KgAccountDeviceStoreTest {
    @Test fun accountIsolationAndReuse() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "dfid-test-" + UUID.randomUUID()
        try {
            val store = KgAccountDeviceStore(context, name)
            var calls = 0
            suspend fun bind(profile: KgProtocolProfile, uid: String) =
                store.resolve(profile, uid, KgDeviceContext.fromGuid()) { "dfid-test-" + (++calls) }
            val first = async { bind(KgProtocolProfile.KG, "101") }
            val second = async { bind(KgProtocolProfile.KG, "101") }
            val a = first.await()
            assertEquals(a, second.await())
            val b = bind(KgProtocolProfile.KG, "102")
            val c = bind(KgProtocolProfile.KG, "103")
            val d = bind(KgProtocolProfile.KL, "101")
            assertEquals(4, setOf(a.dfid,b.dfid,c.dfid,d.dfid).size)
            assertEquals(a, KgAccountDeviceStore(context,name).find(KgProtocolProfile.KG,"101"))
            assertEquals(a, bind(KgProtocolProfile.KG,"101"))
            assertTrue(runCatching { store.adopt(KgProtocolProfile.KG,"104",a) }.isFailure)
            assertEquals(4,calls)
        } finally { context.getSharedPreferences(name,Context.MODE_PRIVATE).edit().clear().commit() }
    }
}
