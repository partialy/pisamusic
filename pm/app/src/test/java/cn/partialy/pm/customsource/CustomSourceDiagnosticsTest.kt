package cn.partialy.pm.customsource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
class CustomSourceDiagnosticsTest {
    @Test fun noRawErrorsOrUnexpectedFields()=runBlocking{
        val events=mutableListOf<CustomSourceDiagnosticEvent>()
        CustomSourceDiagnostics.bind{{events.add(it);Unit}}
        try{
            runCatching{CustomSourceDiagnostics.track("script_init","not-a-hash","https://private.example/token"){error("https://private.example/token")}}
            val event=events.single()
            assertEquals("SCRIPT_RUNTIME_ERROR",event.errorCode)
            assertNull(event.source);assertNull(event.versionFingerprint)
            assertEquals("failed",event.outcome)
        }finally{CustomSourceDiagnostics.bind{{}}}
    }
}
