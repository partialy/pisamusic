package cn.partialy.pm.customsource

import cn.partialy.pm.customsource.security.CustomMediaTransport
import org.junit.Assert.*
import org.junit.Test

class CustomMediaTransportTest {
    @Test fun validateRangeAndRepresentation() {
        val range=CustomMediaTransport.Range(100)
        fun valid(status:Int=206,length:String="100",contentRange:String="bytes 100-199/200",encoding:String?=null,type:String="audio/mpeg")=
            CustomMediaTransport.validate(status,length,contentRange,encoding,type,range)
        assertEquals(CustomMediaTransport.Representation(100,100,200),valid())
        assertTrue(runCatching{valid(status=200)}.isFailure)
        assertTrue(runCatching{valid(contentRange="bytes 99-198/200")}.isFailure)
        assertTrue(runCatching{valid(type="text/html")}.isFailure)
        assertTrue(runCatching{valid(encoding="gzip")}.isFailure)
        assertEquals(CustomMediaTransport.Representation(0,100,100),CustomMediaTransport.validate(200,"100",null,null,"audio/flac",null))
    }
}
