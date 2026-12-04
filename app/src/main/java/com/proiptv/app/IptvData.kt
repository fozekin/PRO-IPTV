package com.proiptv.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.work.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class IptvItem(val id:String,val name:String,val category:String,val image:String="",val type:String="live",val extension:String="mp4",val description:String="")
data class IptvCategory(val id:String,val name:String)
data class IptvListing(val categories:List<IptvCategory>,val items:List<IptvItem>)
data class IptvSeason(val number:Int,val episodes:List<IptvItem>)
data class IptvDetail(val description:String,val image:String,val seasons:List<IptvSeason>)

object IptvData {
    private fun enc(s:String)=URLEncoder.encode(s,"UTF-8")
    fun api(server:String,user:String,pass:String,action:String?=null,extra:String=""):String =
        "${server.trimEnd('/')}/player_api.php?username=${enc(user)}&password=${enc(pass)}" +
        (if(action==null) "" else "&action=$action") + extra

    fun download(url:String):String {
        val conn=URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout=5000
        conn.readTimeout=5000
        conn.setRequestProperty("Accept","application/json")
        conn.setRequestProperty("User-Agent","PRO-IPTV/0.7 Android")
        try {
            val status=conn.responseCode
            if(status !in 200..299) error("HTTP $status")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally { conn.disconnect() }
    }
    fun validate(server:String,user:String,pass:String) {
        val info=JSONObject(download(api(server,user,pass))).optJSONObject("user_info") ?: error("Sunucu Xtream Codes yanıtı vermedi.")
        if(info.optString("auth")!="1") error("Kullanıcı adı veya parola hatalı.")
        if(!info.optString("status","Active").equals("Active",true)) error("Hesap aktif değil.")
    }
    fun fetchListing(server:String,user:String,pass:String,type:String):JSONObject {
        val categoryAction=when(type) {"live"->"get_live_categories";"vod"->"get_vod_categories";else->"get_series_categories"}
        val itemsAction=when(type) {"live"->"get_live_streams";"vod"->"get_vod_streams";else->"get_series"}
        return JSONObject().put("categories",JSONArray(download(api(server,user,pass,categoryAction))))
            .put("items",JSONArray(download(api(server,user,pass,itemsAction))))
    }
    private fun key(server:String,user:String):String=Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest("$server:$user".toByteArray(StandardCharsets.UTF_8)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    )
    private fun folder(context:Context)=File(context.filesDir,"iptv_cache").apply{mkdirs()}
    fun read(context:Context,server:String,user:String,type:String):IptvListing {
        val file=File(folder(context),"${key(server,user)}_$type.json")
        return try { if(file.exists()) parse(JSONObject(file.readText()),type) else IptvListing(emptyList(),emptyList()) }
        catch(_:Exception){IptvListing(emptyList(),emptyList())}
    }
    fun write(context:Context,server:String,user:String,type:String,json:JSONObject) {
        val file=File(folder(context),"${key(server,user)}_$type.json")
        val tmp=File(file.path+".tmp")
        tmp.writeText(json.toString())
        if(!tmp.renameTo(file)){file.writeText(tmp.readText());tmp.delete()}
    }
    fun updateAll(
        context:Context,server:String,user:String,pass:String,
        progress:((type:String,count:Int,completed:Int)->Unit)?=null
    ) {
        val profile=JSONObject(download(api(server,user,pass))).optJSONObject("user_info")
            ?: error("Sunucu yanıt vermedi.")
        if(profile.optString("auth")!="1")error("Hesap doğrulanamadı.")
        val expiry=profile.optLong("exp_date",0L)
        val pending=HashMap<String,JSONObject>()
        for((index,type) in listOf("live","vod","series").withIndex()) {
            try {
                val received=fetchListing(server,user,pass,type)
                pending[type]=received
                progress?.invoke(type,received.optJSONArray("items")?.length()?:0,index+1)
            } catch(e:Exception) {
                if(type=="live")throw e
                progress?.invoke(type,read(context,server,user,type).items.size,index+1)
            }
        }
        // Replace cached entries only after all required downloads succeed.
        for((type,data) in pending)write(context,server,user,type,data)
        context.getSharedPreferences("pro_iptv",Context.MODE_PRIVATE).edit()
            .putLong("updated_${key(server,user)}",System.currentTimeMillis())
            .putLong("expiry_${key(server,user)}",expiry).apply()
    }
    fun expiry(context:Context,server:String,user:String):Long =
        context.getSharedPreferences("pro_iptv",Context.MODE_PRIVATE).getLong("expiry_${key(server,user)}",0L)
    fun lastUpdated(context:Context,server:String,user:String):Long=
        context.getSharedPreferences("pro_iptv",Context.MODE_PRIVATE).getLong("updated_${key(server,user)}",0)
    fun parse(data:JSONObject,type:String):IptvListing {
        val cat=data.optJSONArray("categories") ?: JSONArray()
        val arr=data.optJSONArray("items") ?: JSONArray()
        val categories=ArrayList<IptvCategory>()
        for(i in 0 until cat.length()){
            val x=cat.optJSONObject(i) ?: continue
            categories.add(IptvCategory(x.optString("category_id"),x.optString("category_name")))
        }
        val items=ArrayList<IptvItem>()
        for(i in 0 until arr.length()){
            val x=arr.optJSONObject(i) ?: continue
            val id=if(type=="series") x.optString("series_id") else x.optString("stream_id")
            if(id.isBlank()) continue
            items.add(IptvItem(id,x.optString("name","İçerik $id"),x.optString("category_id"),
                if(type=="series")x.optString("cover") else x.optString("stream_icon"),
                type,x.optString("container_extension").ifBlank{"mp4"},x.optString("plot")))
        }
        return IptvListing(categories,items)
    }
    fun detail(server:String,user:String,pass:String,item:IptvItem):IptvDetail {
        val isVod=item.type=="vod"
        val action=if(isVod)"get_vod_info" else "get_series_info"
        val parameter=if(isVod)"vod_id" else "series_id"
        val raw=JSONObject(download(api(server,user,pass,action,"&$parameter=${enc(item.id)}")))
        val info=raw.optJSONObject("info") ?: JSONObject()
        if(isVod)return IptvDetail(info.optString("plot",item.description),info.optString("movie_image",item.image),emptyList())
        val eps=raw.optJSONObject("episodes") ?: JSONObject()
        val seasons=ArrayList<IptvSeason>()
        for(key in eps.keys()){
            val number=key.toIntOrNull() ?: continue
            val group=eps.optJSONArray(key) ?: continue
            val episodes=ArrayList<IptvItem>()
            for(i in 0 until group.length()){
                val ep=group.optJSONObject(i) ?: continue
                val meta=ep.optJSONObject("info") ?: JSONObject()
                val episodeExtension=ep.optString("container_extension").trim().trimStart('.').ifBlank{"mp4"}
                episodes.add(IptvItem(ep.optString("id"),ep.optString("title","Bölüm ${i+1}"),key,
                    meta.optString("movie_image"),"episode",episodeExtension,meta.optString("plot")))
            }
            seasons.add(IptvSeason(number,episodes))
        }
        return IptvDetail(info.optString("plot",item.description),info.optString("cover",item.image),seasons.sortedBy{it.number})
    }
    fun streamUrl(server:String,user:String,pass:String,item:IptvItem):String {
        val path=when(item.type){"live"->"live";"vod"->"movie";else->"series"}
        val ext=if(item.type=="live")"ts" else item.extension.trim().trimStart('.').ifBlank{"mp4"}
        return "${server.trimEnd('/')}/$path/${enc(user)}/${enc(pass)}/${item.id}.$ext"
    }
    fun schedule(context:Context,server:String,user:String) {
        val task=PeriodicWorkRequestBuilder<IptvRefreshWorker>(72,TimeUnit.HOURS)
            .setInputData(workDataOf("server" to server,"user" to user))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "iptv_${key(server,user)}",ExistingPeriodicWorkPolicy.UPDATE,task)
    }
}
class IptvRefreshWorker(context:Context,params:WorkerParameters):Worker(context,params) {
    override fun doWork():Result {
        val server=inputData.getString("server") ?: return Result.failure()
        val user=inputData.getString("user") ?: return Result.failure()
        val pass=IptvVault.read(applicationContext,server,user) ?: return Result.success()
        return try{IptvData.updateAll(applicationContext,server,user,pass);Result.success()}
        catch(_:Exception){Result.retry()}
    }
}
object IptvVault {
    private fun key(user:String,server:String)=Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest("$user:$server".toByteArray(StandardCharsets.UTF_8)),Base64.NO_WRAP)
    private fun secret():SecretKey {
        val alias="pro_iptv_local_password_key"
        val store=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        (store.getKey(alias,null) as? SecretKey)?.let{return it}
        val generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }
    fun read(context:Context,server:String,user:String):String? {
        val raw=context.getSharedPreferences("pro_iptv_credentials",Context.MODE_PRIVATE).getString(key(user,server),null) ?: return null
        return try{
            val bytes=Base64.decode(raw,Base64.NO_WRAP)
            if(bytes.size<=12)return null
            val cipher=Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE,secret(),GCMParameterSpec(128,bytes.copyOfRange(0,12)))
            String(cipher.doFinal(bytes.copyOfRange(12,bytes.size)),StandardCharsets.UTF_8)
        }catch(_:Exception){null}
    }
}
