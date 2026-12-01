package cn.partialy.pm.ui.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

class WebHostApiPolicyTest {

    private val httpsOrigin = "https" + "://h5.example.com"
    private val httpOrigin = "http" + "://192.168.9.100:5174"

    @Test
    fun documentOrigin_respectsAllowHttpFlag() {
        assertEquals(
            httpsOrigin,
            WebHostApiRules.documentOrigin("$httpsOrigin/h5/#/quota", allowHttp = false),
        )
        assertNull(
            WebHostApiRules.documentOrigin("$httpOrigin/h5/#/quota", allowHttp = false),
        )
        assertEquals(
            httpOrigin,
            WebHostApiRules.documentOrigin("$httpOrigin/h5/#/quota", allowHttp = true),
        )
        assertNull(
            WebHostApiRules.documentOrigin("http" + "://user:pass@192.168.9.100:5174/h5/", allowHttp = true),
        )
    }

    @Test
    fun authorize_allowsConfiguredHttpOriginAndEnforcesQueryWhitelist() {
        val policy = WebHostApiPolicy(
            enabled = true,
            version = 1L,
            rules = listOf(
                WebHostApiOrigin(
                    origin = httpOrigin,
                    enabled = true,
                    endpoints = listOf(
                        WebHostApiEndpoint(
                            method = "GET",
                            path = "/api/config/get",
                            auth = "none",
                            enabled = true,
                            query = mapOf("id" to setOf("gain_method", "redeem_rule")),
                        ),
                        WebHostApiEndpoint(
                            method = "GET",
                            path = "/api/checkin/status",
                            auth = "optional",
                            enabled = true,
                            query = null,
                        ),
                    ),
                ),
            ),
            businessOrigin = httpOrigin,
        )

        val dyn = WebHostApiRules.authorize(
            policy,
            httpOrigin,
            "GET",
            "/api/config/get?id=gain_method",
        )
        assertEquals("GET", dyn.method)
        assertEquals("/api/config/get?id=gain_method", dyn.path)
        assertEquals("none", dyn.auth)

        val checkin = WebHostApiRules.authorize(
            policy,
            httpOrigin,
            "GET",
            "/api/checkin/status",
        )
        assertEquals("optional", checkin.auth)

        try {
            WebHostApiRules.authorize(
                policy,
                httpOrigin,
                "GET",
                "/api/config/get?id=unknown_key",
            )
            fail("Expected WebHostPolicyException for disallowed query param")
        } catch (e: WebHostPolicyException) {
            assertEquals("INVALID_PARAMS", e.code)
        }
    }
}
