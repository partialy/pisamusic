package cn.partialy.pm.customsource.security

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import cn.partialy.pm.customsource.resolver.LocalResource
import cn.partialy.pm.model.SongInfo
import java.io.IOException
import java.util.UUID

/** Logical per-media-item handles only; no physical cache or persistent URL. */
object CustomPlaybackHandles {
    const val SCHEME="pmcustom"
    class Handle(val songId:String,val source:String,val qualityKey:String,val resource:LocalResource){
        private var total:Long?=null
        private var etag:String?=null
        @Synchronized fun verify(opened:CustomMediaTransport.Opened):Boolean{
            val rep=opened.representation
            if(total!=null&&total!=rep.total||etag!=null&&etag!=opened.etag)return false
            total=rep.total;etag=opened.etag
            return true
        }
    }
    private val entries=LinkedHashMap<String,Handle>()
    @Synchronized fun register(song:SongInfo,key:String,resource:LocalResource):String{
        check(resource.allowed()){"ACCESS_DENIED"}
        val token=UUID.randomUUID().toString()
        entries.entries.removeAll{!it.value.resource.allowed()}
        entries[token]=Handle(song.id,song.type.name,key,resource)
        while(entries.size>32)entries.remove(entries.keys.first())
        return "$SCHEME://media/$token"
    }
    @Synchronized fun find(uri:Uri):Handle? {
        if(uri.scheme!=SCHEME||uri.host!="media"||uri.port!=-1||uri.userInfo!=null||uri.query!=null||uri.fragment!=null)return null
        val token=uri.pathSegments.singleOrNull()?:return null
        return entries[token]?.takeIf{it.resource.allowed()}
    }
    @Synchronized fun clear(){entries.clear()}
}
@UnstableApi
class CustomPlaybackDataSource:BaseDataSource(true){
    private var opened:CustomMediaTransport.Opened?=null
    private var handle:CustomPlaybackHandles.Handle?=null
    private var logicalUri:Uri?=null
    private var started=false
    override fun open(dataSpec:DataSpec):Long{
        close()
        val entry=CustomPlaybackHandles.find(dataSpec.uri)?:throw IOException("ROUTE_CHANGED")
        transferInitializing(dataSpec)
        val length=dataSpec.length
        val range=if(dataSpec.position==0L&&length==C.LENGTH_UNSET.toLong())null else
            CustomMediaTransport.Range(dataSpec.position,if(length==C.LENGTH_UNSET.toLong())null else Math.addExact(dataSpec.position,length-1))
        val response=try{CustomMediaTransport.open(entry.resource.url,range)}catch(_:Exception){throw IOException("MEDIA_UNAVAILABLE")}
        if(!entry.resource.allowed()||!entry.verify(response)){response.close();throw IOException("ROUTE_CHANGED")}
        opened=response;handle=entry;logicalUri=dataSpec.uri
        started=true;transferStarted(dataSpec)
        return response.representation.length
    }
    override fun read(buffer:ByteArray,offset:Int,length:Int):Int{
        if(length==0)return 0
        val response=opened?:throw IOException("MEDIA_UNAVAILABLE")
        if(handle?.resource?.allowed()!=true)throw IOException("ACCESS_DENIED")
        val n=try{response.stream.read(buffer,offset,length)}catch(_:Exception){throw IOException("MEDIA_UNAVAILABLE")}
        if(handle?.resource?.allowed()!=true)throw IOException("ACCESS_DENIED")
        if(n>0)bytesTransferred(n)
        return n
    }
    override fun getUri():Uri?=logicalUri
    override fun getResponseHeaders():Map<String,List<String>> = opened?.let{response->
        mapOf("Content-Length" to listOf(response.representation.length.toString()),"Content-Type" to listOf(response.contentType))
    }.orEmpty()
    override fun close(){
        val response=opened;opened=null;handle=null;logicalUri=null
        try{response?.close()}finally{if(started){started=false;transferEnded()}}
    }
}
