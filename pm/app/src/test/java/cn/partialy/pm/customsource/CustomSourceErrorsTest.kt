package cn.partialy.pm.customsource

import org.junit.Assert.*
import org.junit.Test

class CustomSourceErrorsTest {
    @Test fun reportsSpecificRuntimeCodesAndHttpStatus() {
        val error = IllegalStateException("wrapper", IllegalArgumentException("NOT_INITIALIZED"))
        assertTrue(CustomSourceErrors.describe(error).contains("inited"))
        assertEquals("NOT_INITIALIZED", CustomSourceErrors.runtimeCode(error))
        assertTrue(CustomSourceErrors.describe(IllegalStateException("IMPORT_HTTP_ERROR:404")).contains("HTTP 404"))
        assertTrue(CustomSourceErrors.describe(IllegalStateException("RUNTIME_EXITED")).contains("隔离运行进程"))
    }

    @Test fun distinguishesScriptErrorKindsWithoutLeakingScriptData() {
        val error = IllegalStateException("ReferenceError: private_token")
        assertEquals("SCRIPT_REFERENCE_ERROR", CustomSourceErrors.runtimeCode(error))
        assertTrue(CustomSourceErrors.describe(error).contains("未定义"))
        assertFalse(CustomSourceErrors.describe(error).contains("private_token"))
        assertFalse(CustomSourceErrors.describe(IllegalStateException("https://example.com/?token=private_token")).contains("private_token"))
        assertEquals("SCRIPT_TYPE_ERROR", CustomSourceErrors.runtimeCode(IllegalStateException("TypeError: x")))
    }
}
