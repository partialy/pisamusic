package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.runtime.RuntimeScheduler
import cn.partialy.pm.customsource.runtime.LxRuntimeResult
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class RuntimeSchedulerTest {
    @Test fun circuitIsVersionScoped()=runBlocking{
        var calls=0
        val scheduler=RuntimeScheduler{_,_,_,_->calls++;error("SCRIPT_RUNTIME_ERROR")}
        repeat(3){assertEquals("SCRIPT_RUNTIME_ERROR",runCatching{scheduler.run("a")}.exceptionOrNull()?.message)}
        assertEquals("CIRCUIT_OPEN",runCatching{scheduler.run("a")}.exceptionOrNull()?.message)
        assertEquals(3,calls)
        assertEquals("SCRIPT_RUNTIME_ERROR",runCatching{scheduler.run("b")}.exceptionOrNull()?.message)
        assertEquals(4,calls)
    }
    @Test fun cancellationRemovesActiveVersion()=runBlocking{
        val entered=CompletableDeferred<Unit>()
        var first=true
        val scheduler=RuntimeScheduler{_,_,_,_->if(first){first=false;entered.complete(Unit);awaitCancellation()};LxRuntimeResult(emptyList())}
        supervisorScope {
            val task=async{scheduler.run("a")}
            entered.await()
            scheduler.cancelVersion(RuntimeScheduler.fingerprint("a"))
            assertTrue(runCatching{task.await()}.exceptionOrNull() is CancellationException)
        }
        assertNotNull(scheduler.run("a"))
    }
}
