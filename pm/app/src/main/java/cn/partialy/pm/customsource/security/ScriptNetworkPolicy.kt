package cn.partialy.pm.customsource.security

import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress
import java.net.UnknownHostException

object ScriptNetworkPolicy {
    private fun prefix(bytes: ByteArray, network: IntArray, bits: Int): Boolean {
        val whole=bits/8
        for(i in 0 until whole) if((bytes[i].toInt() and 255)!=network[i]) return false
        val rest=bits%8
        if(rest==0) return true
        val mask=(255 shl (8-rest)) and 255
        return (bytes[whole].toInt() and mask)==(network[whole] and mask)
    }
    private val denied4=listOf(
        intArrayOf(0,0,0,0) to 8,intArrayOf(10,0,0,0) to 8,intArrayOf(100,64,0,0) to 10,
        intArrayOf(127,0,0,0) to 8,intArrayOf(169,254,0,0) to 16,intArrayOf(172,16,0,0) to 12,
        intArrayOf(192,0,0,0) to 24,intArrayOf(192,0,2,0) to 24,intArrayOf(192,88,99,0) to 24,
        intArrayOf(192,168,0,0) to 16,intArrayOf(198,18,0,0) to 15,intArrayOf(198,51,100,0) to 24,
        intArrayOf(203,0,113,0) to 24,intArrayOf(224,0,0,0) to 3
    )
    fun isPublicAddress(address: InetAddress): Boolean {
        val bytes=address.address
        return when(bytes.size) {
            4 -> denied4.none { (network,bits)->prefix(bytes,network,bits) }
            16 -> prefix(bytes,intArrayOf(0x20),3) &&
                !prefix(bytes,intArrayOf(0x20,0x01,0,0),23) &&
                !prefix(bytes,intArrayOf(0x20,0x01,0x0d,0xb8),32) &&
                !prefix(bytes,intArrayOf(0x20,0x02),16) &&
                !prefix(bytes,intArrayOf(0x3f,0xff,0),20)
            else -> false
        }
    }
    fun parseUrl(raw:String, httpsOnly:Boolean=false):HttpUrl {
        require(raw.length<=8192 && raw.none { it.isISOControl() } && !raw.contains('\\')) { "INVALID_URL" }
        val url=raw.toHttpUrlOrNull() ?: error("INVALID_URL")
        require((!httpsOnly||url.isHttps)&&url.username.isEmpty()&&url.password.isEmpty()&&url.fragment==null) { "INVALID_URL" }
        val host=url.host.lowercase().trimEnd('.')
        require(host.isNotEmpty() && host!="localhost" && !host.endsWith(".localhost") && !host.endsWith(".local") && !host.endsWith(".internal") && (host.contains('.')||host.contains(':'))) { "SECURITY_VIOLATION" }
        if(host.contains(':') || host.all { it.isDigit() || it=='.' }) {
            val address=runCatching { InetAddress.getByName(host) }.getOrNull() ?: error("SECURITY_VIOLATION")
            require((!host.contains(':')||address.address.size==16)&&isPublicAddress(address)) { "SECURITY_VIOLATION" }
        }
        return url
    }
    /** 交给 OkHttp 实际连接的 DNS 结果全部通过检查，拒绝混合公网/私网答案。 */
    fun guardedDns(delegate:Dns=Dns.SYSTEM):Dns = object:Dns {
        override fun lookup(hostname:String):List<InetAddress> {
            val result=delegate.lookup(hostname)
            if(result.isEmpty()||result.any { !isPublicAddress(it) }) throw UnknownHostException("SECURITY_VIOLATION")
            return result
        }
    }
}
