package cn.partialy.pm.customsource.bridge

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

object ScriptToolBridge {
    private const val MAX=1024*1024
    private fun bytes(value:JsonElement):ByteArray {
        require(value.isJsonArray && value.asJsonArray.size()<=MAX) { "INVALID_BYTES" }
        return value.asJsonArray.map {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isNumber) { "INVALID_BYTES" }
            val n=it.asDouble
            require(n.isFinite()&&n in 0.0..255.0&&n%1.0==0.0) { "INVALID_BYTES" }
            n.toInt().toByte()
        }.toByteArray()
    }
    private fun out(bytes:ByteArray):List<Int> {
        require(bytes.size<=MAX) { "TOOL_LIMIT" }
        return bytes.map { it.toInt() and 255 }
    }
    private fun text(value:JsonElement,limit:Int=MAX):String {
        require(value.isJsonPrimitive&&value.asJsonPrimitive.isString) { "INVALID_STRING" }
        return value.asString.also{require(it.length<=limit){"TOOL_LIMIT"}}
    }
    private fun charset(format:String):Charset=when(format){
        "utf8","utf-8"->Charsets.UTF_8
        "binary","latin1"->Charsets.ISO_8859_1
        "ascii"->Charsets.US_ASCII
        "utf16le","ucs2"->Charsets.UTF_16LE
        else->error("INVALID_ENCODING")
    }
    private fun decode(value:String,format:String):ByteArray=when(format){
        "hex"->{
            val hex=value.takeWhile { it.digitToIntOrNull(16)!=null }
            ByteArray(hex.length/2){hex.substring(it*2,it*2+2).toInt(16).toByte()}
        }
        "base64","base64url"->Base64.getDecoder().decode(value.replace('-','+').replace('_','/').filterNot(Char::isWhitespace))
        else->value.toByteArray(charset(format))
    }
    private fun encode(value:ByteArray,format:String):String=when(format){
        "hex"->value.joinToString(""){"%02x".format(it.toInt() and 255)}
        "base64"->Base64.getEncoder().encodeToString(value)
        "base64url"->Base64.getUrlEncoder().withoutPadding().encodeToString(value)
        "ascii"->value.map{(it.toInt() and 127).toChar()}.joinToString("")
        else->value.toString(charset(format))
    }
    private fun inflate(data:ByteArray):ByteArray{
        val output=ByteArrayOutputStream()
        InflaterInputStream(ByteArrayInputStream(data)).use{input->
            val buffer=ByteArray(8192)
            while(true){val count=input.read(buffer);if(count<0)break
                require(output.size()+count<=MAX){"TOOL_LIMIT"};output.write(buffer,0,count)}
        }
        return output.toByteArray()
    }
    fun call(method:String,args:JsonArray):Any{
        fun value(i:Int)=args.get(i)
        fun format()=if(args.size()>1&&!value(1).isJsonNull)text(value(1),32)else "utf8"
        return when(method){
            "buffer.from"->out(if(value(0).isJsonPrimitive&&value(0).asJsonPrimitive.isString)decode(text(value(0),MAX*2),format())else bytes(value(0)))
            "buffer.toString"->encode(bytes(value(0)),format())
            "crypto.md5"->encode(MessageDigest.getInstance("MD5").digest(if(value(0).isJsonPrimitive&&value(0).asJsonPrimitive.isString)text(value(0)).toByteArray(Charsets.UTF_8)else bytes(value(0))),"hex")
            "crypto.randomBytes"->{
                val n=value(0).asDouble;require(n.isFinite()&&n in 0.0..65536.0&&n%1.0==0.0){"TOOL_LIMIT"}
                out(ByteArray(n.toInt()).also{SecureRandom().nextBytes(it)})
            }
            "crypto.aesEncrypt"->{
                val mode=text(value(1),32);val match=Regex("aes-(128|192|256)-(cbc|ecb|ctr|cfb|ofb)").matchEntire(mode)?:error("INVALID_MODE")
                val key=bytes(value(2));require(key.size*8==match.groupValues[1].toInt()){"INVALID_KEY"}
                val block=match.groupValues[2].uppercase()
                val padding=if(block in setOf("CBC","ECB"))"PKCS5Padding" else "NoPadding"
                val cipher=Cipher.getInstance("AES/$block/$padding")
                val secret=SecretKeySpec(key,"AES")
                if(block=="ECB")cipher.init(Cipher.ENCRYPT_MODE,secret)else cipher.init(Cipher.ENCRYPT_MODE,secret,IvParameterSpec(bytes(value(3))))
                out(cipher.doFinal(bytes(value(0))))
            }
            "crypto.rsaEncrypt"->{
                val pem=text(value(1),16384)
                require(pem.contains("BEGIN PUBLIC KEY")){"INVALID_KEY"}
                val raw=Base64.getDecoder().decode(pem.replace("-----BEGIN PUBLIC KEY-----","").replace("-----END PUBLIC KEY-----","").filterNot(Char::isWhitespace))
                val key=KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(raw)) as RSAPublicKey
                val bits=key.modulus.bitLength();require(bits in 1024..4096){"INVALID_KEY"}
                val data=bytes(value(0));val size=(bits+7)/8;require(data.size<=size){"INVALID_BYTES"}
                val padded=ByteArray(size);data.copyInto(padded,size-data.size)
                out(Cipher.getInstance("RSA/ECB/NoPadding").apply{init(Cipher.ENCRYPT_MODE,key)}.doFinal(padded))
            }
            "zlib.inflate"->out(inflate(bytes(value(0))))
            "zlib.deflate"->{
                val output=ByteArrayOutputStream();DeflaterOutputStream(output).use{it.write(bytes(value(0)))};out(output.toByteArray())
            }
            else->error("UNSUPPORTED_TOOL")
        }
    }
    fun callJson(method:String,raw:String):String{
        require(raw.length<=5*MAX){"TOOL_LIMIT"}
        val args=JsonParser.parseString(raw).asJsonArray
        return com.google.gson.Gson().toJson(call(method,args))
    }
}
