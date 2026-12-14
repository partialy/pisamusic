package cn.partialy.pm.customsource.runtime

import android.os.Bundle
import android.os.Message
import android.os.Messenger
import android.os.SharedMemory
import android.system.OsConstants
import java.nio.charset.CodingErrorAction

/** Binder messages carry bounded metadata; scripts and HTTP payloads use read-only shared memory. */
internal object RuntimeWire {
    const val RUN=1
    const val RESULT=2
    const val ERROR=3
    const val HTTP=4
    const val HTTP_RESULT=5
    const val HTTP_CANCEL=6
    const val MAX_OPTIONS=2*1024*1024
    const val MAX_HTTP_RESULT=8*1024*1024
    const val SESSION="session"
    const val MEMORY="memory"
    fun send(target:Messenger,what:Int,session:String,body:Bundle=Bundle(),reply:Messenger?=null) {
        body.putString(SESSION,session)
        target.send(Message.obtain(null,what).apply{data=body;replyTo=reply})
    }
    fun withPayload(text:String,max:Int,block:(SharedMemory)->Unit) {
        val bytes=text.toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..max){"PAYLOAD_LIMIT"}
        SharedMemory.create("custom-source",bytes.size).use{memory->
            val buffer=memory.mapReadWrite()
            try{buffer.put(bytes)}finally{SharedMemory.unmap(buffer)}
            check(memory.setProtect(OsConstants.PROT_READ)){"SHARED_MEMORY_PROTECT"}
            block(memory)
        }
    }
    @Suppress("DEPRECATION")
    fun takeMemory(bundle:Bundle):SharedMemory? {
        bundle.classLoader=SharedMemory::class.java.classLoader
        return bundle.getParcelable(MEMORY)
    }
    fun read(memory:SharedMemory,max:Int):String=memory.use{
        require(it.size in 1..max){"PAYLOAD_LIMIT"}
        val buffer=it.mapReadOnly()
        try{Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(buffer).toString()}
        finally{SharedMemory.unmap(buffer)}
    }
    fun closePayload(bundle:Bundle){runCatching{takeMemory(bundle)?.close()}}
    fun errorCode(error:Throwable):String {
        val code=error.message.orEmpty()
        return if(code in setOf("CANCELLED","SCRIPT_TIMEOUT","NOT_INITIALIZED","INVALID_MEDIA_URL","INVALID_CAPABILITY","NO_SUPPORTED_CAPABILITY","SOURCE_UNSUPPORTED","INVALID_METADATA","SCRIPT_TOO_LARGE","SECURITY_VIOLATION","HOST_ACCESS_DENIED","BRIDGE_UNAVAILABLE","PAYLOAD_LIMIT","HTTP_BUSY","HTTP_NETWORK_ERROR","RUNTIME_BUSY","RUNTIME_EXITED","RUNTIME_START_FAILED","INVALID_RUNTIME_REPLY"))code else "SCRIPT_RUNTIME_ERROR"
    }
}
