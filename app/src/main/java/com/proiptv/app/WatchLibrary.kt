package com.proiptv.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.MessageDigest

/** Account-scoped resume positions and playlist-diff discovery. */
class WatchLibrary(context:Context,server:String,user:String) {
    private val account=Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest("$server:$user".toByteArray()),
        Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    private val prefs=context.getSharedPreferences("watch_library_$account",Context.MODE_PRIVATE)
    data class Position(val parentType:String,val parentId:String,val episodeId:String,
        val season:Int,val milliseconds:Long,val duration:Long,val updated:Long)
    private fun key(type:String,id:String)="$type:$id"
    fun position(type:String,id:String):Position? {
        return try {
            val stored=prefs.getString("progress_"+key(type,id),null)?:return null
            val v=JSONObject(stored)
            Position(type,id,v.optString("episode"),v.optInt("season",0),
                v.optLong("position"),v.optLong("duration"),v.optLong("updated"))
        }catch(_:Exception){null}
    }
    fun save(type:String,id:String,episodeId:String,season:Int,pos:Long,duration:Long) {
        if(type !in listOf("vod","series") || id.isBlank() || pos<5000L)return
        if(duration>0 && pos>=duration*95/100){remove(type,id);return}
        val data=JSONObject().put("episode",episodeId).put("season",season)
            .put("position",pos).put("duration",duration)
            .put("updated",System.currentTimeMillis())
        prefs.edit().putString("progress_"+key(type,id),data.toString()).apply()
    }
    fun remove(type:String,id:String){prefs.edit().remove("progress_"+key(type,id)).apply()}
    fun markFinished(type:String,id:String){remove(type,id)}
    fun continueItems(type:String,available:List<IptvItem>):List<IptvItem> =
        available.mapNotNull{item->position(type,item.id)?.let{item to it.updated}}
            .sortedByDescending{it.second}.map{it.first}
    // Keep the first discovery time so refreshing does not extend the 30-day window.
    private val monthMs=30L*24L*60L*60L*1000L
    private fun discoveries(type:String):JSONObject=try{
        JSONObject(prefs.getString("new_dates_$type","{}")?:"{}")
    }catch(_:Exception){JSONObject()}
    fun newItems(type:String,available:List<IptvItem>):List<IptvItem>{
        val dates=discoveries(type)
        val now=System.currentTimeMillis()
        return available.mapNotNull{item->
            val whenFound=dates.optLong(item.id,0L)
            if(whenFound>0L && whenFound<=now && now-whenFound<monthMs)
                item to whenFound else null
        }.sortedByDescending{it.second}.map{it.first}
    }
    fun isNew(type:String,id:String):Boolean {
        val found=discoveries(type).optLong(id,0L)
        val now=System.currentTimeMillis()
        return found>0L && found<=now && now-found<monthMs
    }
    fun registerListing(type:String,items:List<IptvItem>){
        if(type !in listOf("vod","series") || items.isEmpty())return
        val now=System.currentTimeMillis()
        val present=items.mapTo(HashSet()){it.id}
        val previouslySeen=prefs.getStringSet("seen_$type",null)
        val dates=discoveries(type)
        // Migrate the old "new" set once without falsely marking the full archive as new.
        if(!prefs.contains("new_dates_$type")){
            for(id in prefs.getStringSet("new_$type",emptySet())?:emptySet()){
                if(id in present && !dates.has(id))dates.put(id,now)
            }
        }
        if(previouslySeen!=null){
            for(id in present){
                if(id !in previouslySeen && !dates.has(id))dates.put(id,now)
            }
        }
        val oldKeys=ArrayList<String>()
        val keys=dates.keys()
        while(keys.hasNext()){
            val id=keys.next()
            val found=dates.optLong(id,0L)
            if(id !in present || found<=0L || found>now || now-found>=monthMs)
                oldKeys.add(id)
        }
        for(id in oldKeys)dates.remove(id)
        prefs.edit().putStringSet("seen_$type",present)
            .putString("new_dates_$type",dates.toString())
            .remove("new_$type").apply()
    }
    fun ensureBaseline(type:String,items:List<IptvItem>){
        if(type !in listOf("vod","series") || items.isEmpty() || prefs.contains("seen_$type"))return
        prefs.edit().putStringSet("seen_$type",items.mapTo(HashSet()){it.id})
            .putString("new_dates_$type","{}").apply()
    }

}
