package com.proiptv.app

import android.content.Context
import android.util.Base64
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Account-scoped client-side visibility and protected content settings. */
class ContentRules(context:Context, server:String, user:String) {
    private val account=Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest("$server:$user".toByteArray()),
        Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING)
    private val prefs=context.getSharedPreferences("content_rules_$account",Context.MODE_PRIVATE)
    private var unlocked=false
    private fun set(key:String)=prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()
    fun hasPin()=prefs.contains("pin_hash")
    fun toggle(type:String,category:String,locked:Boolean){
        val key=(if(locked)"locked_" else "hidden_")+type
        val next=set(key).toMutableSet()
        if(!next.add(category))next.remove(category)
        prefs.edit().putStringSet(key,next).apply()
    }
    fun isHidden(type:String,category:String)=set("hidden_$type").contains(category)
    fun isLocked(type:String,category:String)=set("locked_$type").contains(category)
    fun toggleItem(type:String,id:String,locked:Boolean=false){
        val key=(if(locked)"item_locked_" else "item_hidden_")+type
        val next=set(key).toMutableSet()
        if(!next.add(id))next.remove(id)
        prefs.edit().putStringSet(key,next).apply()
    }
    fun autoDetect()=prefs.getBoolean("auto_detect",true)
    fun setAutoDetect(enabled:Boolean){prefs.edit().putBoolean("auto_detect",enabled).apply()}
    fun isAdult(name:String):Boolean {
        if(!autoDetect())return false
        val normalized=name.lowercase(java.util.Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}+]")," ")
        val words=normalized.split(Regex("\\s+")).filter{it.isNotBlank()}
        val explicit=setOf("xx","xxx","xxxx","18+","adult","adults",
            "erotic","erotica","porno","porn","pornography","yetişkin",
            "erotik","sex","seks","nsfw","18plus","18plus")
        return words.any{it in explicit} ||
            Regex("(^|\\W)18\\s*\\+($|\\W)").containsMatchIn(name) ||
            normalized.contains("for adults")
    }
    fun visible(type:String,item:IptvItem,categoryName:String):Boolean {
        if(isHidden(type,item.category)||set("item_hidden_$type").contains(item.id))return false
        if(!unlocked && (isLocked(type,item.category)||
            set("item_locked_$type").contains(item.id)||
            (autoDetect()&&(isAdult(categoryName)||isAdult(item.name)))))return false
        return true
    }
    fun visibleItems(type:String,listing:IptvListing):List<IptvItem>{
        val names=listing.categories.associate{it.id to it.name}
        return listing.items.filter{ visible(type,it,names[it.category]?:"") }
    }
    private fun digest(pin:String,salt:ByteArray):ByteArray {
        val spec=PBEKeySpec(pin.toCharArray(),salt,120000,256)
        return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}
        finally{spec.clearPassword()}
    }
    fun setPin(pin:String):Boolean{
        if(pin.length !in 4..6||!pin.all{it.isDigit()})return false
        val salt=ByteArray(16).also{SecureRandom().nextBytes(it)}
        prefs.edit().putString("pin_salt",Base64.encodeToString(salt,Base64.NO_WRAP))
            .putString("pin_hash",Base64.encodeToString(digest(pin,salt),Base64.NO_WRAP))
            .apply()
        unlocked=false
        return true
    }
    fun unlock(pin:String):Boolean{
        val salt=prefs.getString("pin_salt",null)?:return false
        val hash=prefs.getString("pin_hash",null)?:return false
        val expected=Base64.decode(hash,Base64.NO_WRAP)
        val actual=digest(pin,Base64.decode(salt,Base64.NO_WRAP))
        val ok=MessageDigest.isEqual(expected,actual)
        if(ok)unlocked=true
        return ok
    }
    fun lock(){unlocked=false}
    fun unlocked()=unlocked
}
