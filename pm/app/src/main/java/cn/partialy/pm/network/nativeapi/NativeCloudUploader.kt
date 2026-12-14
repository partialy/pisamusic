package cn.partialy.pm.network.nativeapi

import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject

/** Personal cloud writes only. The caller owns the active account and cancellation guard. */
@Singleton
class NativeCloudUploader @Inject constructor(private val native: NativeMusicClient) {
    internal fun upload(source: String, cookie: String, name: String, extension: String, title: String,
        artist: String, duration: Int, size: Long, listVer: Long?, open: () -> InputStream, guard: () -> Unit,
        progress: (Int) -> Unit, onCall: (Call) -> Unit) {
        require(size in 1..100L*1024*1024) { "文件大小无效或超过100MB" }
        val ext=extension.lowercase(java.util.Locale.ROOT).ifBlank { "mp3" }
        require(ext.matches(Regex("[a-z0-9]{1,8}")))
        val digest=MessageDigest.getInstance("MD5")
        open().use { input ->
            val bytes=ByteArray(32768);var total=0L
            while(true){guard();val n=input.read(bytes);if(n<0)break;total+=n;require(total<=size);digest.update(bytes,0,n)}
            require(total==size){"文件大小已变化"}
        }
        val hash=digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        guard();progress(0)
        if(source=="kg") kg(cookie,name,ext,artist,duration,size,listVer,hash,open,guard,progress,onCall)
        else { require(source=="wy");wy(cookie,name,ext,title,artist,size,hash,open,guard,progress,onCall) }
        guard();progress(100)
    }
    private fun storage(host:String,path:String,allowed:List<String>):HttpUrl{
        val u=(if(host.contains("://"))host else "https://"+host).toHttpUrl()
        require(u.username.isEmpty()&&u.password.isEmpty()&&allowed.any{u.host==it||u.host.endsWith("."+it)}){"上传节点不受信任"}
        return u.newBuilder().scheme("https").port(443).encodedPath(path).query(null).fragment(null).build()
    }
    private fun kg(cookie:String,name:String,ext:String,artist:String,duration:Int,size:Long,listVer:Long?,hash:String,
        open:()->InputStream,guard:()->Unit,progress:(Int)->Unit,onCall:(Call)->Unit){
        val c=native.kgSession(native.bindKgPersonalCookie(cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile.KG,cookie));require(c.getValue("token").isNotBlank()&&c.getValue("userid")!="0")
        val bucket="musicclound"
        val base=mapOf("bucket" to bucket,"filename" to hash,"version" to NativeMusicCrypto.KG_VERSION.toString(),
            "userid" to c.getValue("userid"),"token" to c.getValue("token"),"dfid" to c.getValue("dfid"),"mid" to c.getValue("mid"),
            "uuid" to c.getValue("uuid"),"appid" to NativeMusicCrypto.KG_APP_ID.toString(),"clientver" to NativeMusicCrypto.KG_VERSION.toString())
        fun bss(host:String,path:String,params:Map<String,String>,authorization:String?=null,bytes:ByteArray?=null,method:String="POST"):JSONObject{
            guard()
            val p=(base+params+("clienttime" to native.nowSec())).toMutableMap();p["signature"]=NativeMusicCrypto.kgSign(p)
            val headers=if(authorization==null)emptyMap()else mapOf("Authorization" to authorization)
            val body=if(method=="GET")null else (bytes?:byteArrayOf()).toRequestBody("application/octet-stream".toMediaType())
            return native.json(native.execute(native.request(storage(host,path,listOf("kugou.com","kugou.net")),p,body,headers,method),true,onCall,privateRead=true))
        }
        val auth=bss("gateway.kugou.com","/bsstrackercdngz/v1/upload/auth",mapOf("method" to "POST","loginType" to "1",
            "buVerifyCode" to NativeMusicCrypto.md5(NativeMusicCrypto.KG_APP_ID.toString()+bucket+"8ae10344e9738dcb"),"extranet" to "1"),method="GET")
        val authorization=auth.optJSONObject("data")?.optString("authorization")?.takeIf{it.isNotBlank()}?:error("酷狗上传授权失败")
        val init=bss("bssulbig.kugou.com","/v2/multipart/initiate/music",mapOf("ssl" to "1","extendname" to ext,"authorization" to authorization),authorization)
        val data=init.optJSONObject("data")?:error("酷狗上传初始化失败")
        val id=data.optString("upload_id");var remoteHash=data.optString("x-bss-filename",hash)
        if(id.isNotBlank()){
            val host=data.optString("external_host");require(host.isNotBlank())
            val chunk=1024*1024;val count=((size+chunk-1)/chunk).toInt();val verify=MessageDigest.getInstance("MD5")
            open().use { input -> for(i in 0 until count){
                guard();val bytes=ByteArray(minOf(chunk.toLong(),size-i.toLong()*chunk).toInt());var pos=0
                while(pos<bytes.size){val n=input.read(bytes,pos,bytes.size-pos);require(n>0){"文件已变化"};pos+=n}
                verify.update(bytes)
                val part=bss(host,"/v3/multipart/upload",mapOf("authorization" to authorization,"upload_id" to id,"partnumber" to (i+1).toString(),"body_empty" to "1"),authorization,bytes)
                require(part.optInt("status")==1){"酷狗分片上传失败"}
                progress(((i+1)*95/count).coerceAtMost(95))
            };require(input.read()==-1){"文件已变化"} }
            require(verify.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==hash){"文件内容已变化"}
            val complete=bss(host,"/v3/multipart/complete",mapOf("authorization" to authorization,"upload_id" to id,
                "partnumber" to count.toString(),"md5" to hash,"if_id3" to "1"),authorization)
            require(complete.optInt("status")==1){"酷狗上传合并失败"}
            remoteHash=complete.optJSONObject("data")?.optString("x-bss-filename")?.takeIf{it.isNotBlank()}?:remoteHash
        }else require(data.optString("x-bss-hash").isNotBlank()||data.optString("x-bss-filename").isNotBlank()){"酷狗上传初始化失败"}
        guard();native.kgCloud("/v1/add_files",mapOf("data" to listOf(mapOf("name" to name,"ext" to ext,"author_name" to artist,
            "hash" to remoteHash,"hash_std" to hash,"audio_id" to 0,"bitrate" to 4,"album_audio_id" to 0,"size" to size,
            "timelen" to duration.coerceAtLeast(0))),"list_ver" to (listVer?:0L)),cookie,onCall)
    }
    private fun wy(cookie:String,name:String,ext:String,title:String,artist:String,size:Long,hash:String,
        open:()->InputStream,guard:()->Unit,progress:(Int)->Unit,onCall:(Call)->Unit){
        require(native.cookies(cookie)["MUSIC_U"]?.isNotBlank()==true)
        fun post(path:String,data:Map<String,Any>,weapi:Boolean=false):JSONObject{
            guard();return native.wyOk(native.wy(path,data,cookie,weapi,onCall))
        }
        val bitrate="999000";val filename=name.substringBeforeLast('.').replace(Regex("[\\r\\n]"),"_")
        val checked=post("/api/cloud/upload/check",mapOf("bitrate" to bitrate,"ext" to "","length" to size,"md5" to hash,"songId" to "0","version" to 1))
        val args=mapOf("ext" to ext,"filename" to filename,"local" to false,"nos_product" to 3,"type" to "audio","md5" to hash)
        val token=post("/api/nos/token/alloc",args+("bucket" to "")).optJSONObject("result")?:error("网易云上传凭证缺失")
        require(token.optString("resourceId").isNotBlank())
        if(checked.optBoolean("needUpload")){
            val bucket="jd-musicrep-privatecloud-audio-public"
            val upload=post("/api/nos/token/alloc",args+("bucket" to bucket),true).optJSONObject("result")?:error("网易云上传凭证缺失")
            require(upload.optString("objectKey").isNotBlank()&&upload.optString("token").isNotBlank())
            guard()
            val lbs=native.json(native.execute(native.request("https://wanproxy.127.net/lbs?version=1.0&bucketname=".plus(bucket).toHttpUrl()),onCall=onCall))
            val host=lbs.optJSONArray("upload")?.optString(0)?.takeIf{it.isNotBlank()}?:error("网易云上传节点为空")
            val u=storage(host,"/",listOf("127.net","126.net","163.com")).newBuilder().addPathSegment(bucket)
                .addPathSegment(upload.getString("objectKey")).addQueryParameter("offset","0").addQueryParameter("complete","true").addQueryParameter("version","1.0").build()
            val mime=when(ext){"flac"->"audio/flac";"wav"->"audio/wav";"m4a"->"audio/mp4";"ogg"->"audio/ogg";else->"audio/mpeg"}
            val body=object:RequestBody(){
                override fun contentType()=mime.toMediaType()
                override fun contentLength()=size
                override fun writeTo(sink:BufferedSink){
                    val verify=MessageDigest.getInstance("MD5")
                    open().use{ input -> val buf=ByteArray(32768);var sent=0L
                        while(sent<size){guard();val n=input.read(buf,0,minOf(buf.size.toLong(),size-sent).toInt());require(n>0){"文件已变化"}
                            verify.update(buf,0,n);sink.write(buf,0,n);sent+=n;progress((sent*95/size).toInt())}
                        require(input.read()==-1){"文件已变化"}
                    }
                    require(verify.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==hash){"文件内容已变化"}
                }
            }
            native.execute(native.request(u,body=body,headers=mapOf("x-nos-token" to upload.getString("token"),"Content-MD5" to hash)),true,onCall)
        }
        val info=post("/api/upload/cloud/info/v2",mapOf("md5" to hash,"songid" to checked.get("songId"),"filename" to name,
            "song" to title.ifBlank{filename},"album" to "未知专辑","artist" to artist.ifBlank{"未知歌手"},"bitrate" to bitrate,"resourceId" to token.get("resourceId")))
        post("/api/cloud/pub/v2",mapOf("songid" to info.get("songId")))
    }
}
