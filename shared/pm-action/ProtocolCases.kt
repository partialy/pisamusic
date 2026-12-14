package cn.partialy.pm.action

import com.google.gson.JsonParser
import java.io.File

fun main(args: Array<String>) {
    val cases = JsonParser().parse(File(args[0]).readText()).asJsonArray
    for (item in cases) {
        val obj = item.asJsonObject
        val uri = obj.get("uri").asString
        val result = runCatching { PmActionProtocol.parse(uri) }
        if (obj.has("error")) {
            check((result.exceptionOrNull() as? PmActionException)?.code == obj.get("error").asString) {
                "Unexpected result for $uri: $result"
            }
        } else {
            val action = result.getOrThrow()
            val expected = obj.getAsJsonObject("params").entrySet().associate { it.key to it.value.asString }
            check(action.operation == obj.get("operation").asString && action.params == expected)
            check(PmActionProtocol.parse(PmActionProtocol.build(action.operation, action.params)) == action)
        }
    }
    check(PmActionProtocol.supports(PmActionProtocol.parse("pm://action/scan"), "android"))
    check(!PmActionProtocol.supports(PmActionProtocol.parse("pm://action/scan"), "desktop"))
    for (platform in listOf("android","desktop")) {
        check(PmActionProtocol.supports(PmActionProtocol.parse("pm://action/open_page?page=redemption"), platform))
        for (uri in listOf("pm://action/search?keyword=music&source=kg", "pm://action/open_playlist?source=wy&id=1", "pm://action/playback_control?command=play", "pm://action/open_dialog?dialog=sleep_timer", "pm://action/open_dialog?dialog=link_import", "pm://action/open_dialog?dialog=theme", "pm://action/open_page?page=home&tab=cloud", "pm://action/open_setting?section=playback&item=auto_next_no_source", "pm://action/open_faq?id=123")) {
            check(PmActionProtocol.supports(PmActionProtocol.parse(uri),platform))
        }
    }
    check(PmActionProtocol.supports(PmActionProtocol.parse("pm://action/open_page?page=nfc_center"), "android"))
    check(!PmActionProtocol.supports(PmActionProtocol.parse("pm://action/open_page?page=nfc_center"), "desktop"))
    check(PmActionProtocol.supports(PmActionProtocol.parse("pm://action/open_setting?section=download&item=folder_access"), "android"))
    check(!PmActionProtocol.supports(PmActionProtocol.parse("pm://action/open_setting?section=download&item=folder_access"), "desktop"))
    println("Kotlin protocol cases passed: " + cases.size())
}
