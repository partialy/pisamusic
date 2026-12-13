package cn.partialy.pm.network.nativeapi.kg

/**
 * KG（标准版 1005/20489）与 KL（概念版 3116/11440）官方直连协议配置隔离。
 */
internal enum class KgProtocolProfile(
    val source: String,
    val appid: String,
    val clientver: String,
    val srcappid: String,
    val androidSalt: String,
    val rsaPublicKeyB64: String,
    val tokenKey: String,
    val tokenIv: String,
    val isLite: Boolean,
    val platformCookie: String?,
) {
    KG(
        source = "kg",
        appid = "1005",
        clientver = "20489",
        srcappid = "2919",
        androidSalt = "OIlwieks28dk2k092lksi2UIkp",
        rsaPublicKeyB64 = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB",
        tokenKey = "90b8382a1bb4ccdcf063102053fd75b8",
        tokenIv = "f063102053fd75b8",
        isLite = false,
        platformCookie = null,
    ),
    KL(
        source = "kg-lite",
        appid = "3116",
        clientver = "11440",
        srcappid = "2919",
        androidSalt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA",
        rsaPublicKeyB64 = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB",
        tokenKey = "c24f74ca2820225badc01946dba4fdf7",
        tokenIv = "adc01946dba4fdf7",
        isLite = true,
        platformCookie = "lite",
    );

    companion object {
        const val WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
        const val LITE_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98"
        const val LITE_T1_IV = "04bd09a46d8add98"
        const val LITE_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020"
        const val LITE_T2_IV = "17a20ae7adae7020"

        fun fromSource(source: String): KgProtocolProfile = when (source) {
            "kg" -> KG
            "kg-lite" -> KL
            else -> error("不支持的酷狗协议音源：$source")
        }
    }
}
