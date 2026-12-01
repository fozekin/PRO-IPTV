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
    private val adultWords=setOf("xx","xxx","xxxx","18+","adult","adults",
        "erotic","erotica","porno","porn","pornography","yetişkin",
        "erotik","sex","seks","nsfw","18plus")
    private val nonWord=Regex("[^\\p{L}\\p{N}+]")
    private val whitespace=Regex("\\s+")
    private val ageToken=Regex("(^|\\W)18\\s*\\+($|\\W)")
    fun hasPin()=prefs.contains("pin_hash")
    fun toggle(type:String,category:String,locked:Boolean){
        setCategories(type,setOf(category),locked,!set(if(locked)"locked_$type" else "hidden_$type").contains(category))
    }
    fun setCategories(type:String,ids:Set<String>,locked:Boolean,enabled:Boolean){
        if(ids.isEmpty())return
        val key=(if(locked)"locked_" else "hidden_")+type
        val next=set(key).toMutableSet()
        if(enabled)next.addAll(ids) else next.removeAll(ids)
        prefs.edit().putStringSet(key,next).apply()
    }
    fun isHidden(type:String,category:String)=set("hidden_$type").contains(category)
    fun isLocked(type:String,category:String)=set("locked_$type").contains(category)
    fun isItemHidden(type:String,id:String)=set("item_hidden_$type").contains(id)
    fun isItemLocked(type:String,id:String)=set("item_locked_$type").contains(id)
    fun toggleItem(type:String,id:String,locked:Boolean=false){
        setItems(type,setOf(id),locked,!(if(locked)isItemLocked(type,id)else isItemHidden(type,id)))
    }
    fun setItems(type:String,ids:Set<String>,locked:Boolean,enabled:Boolean){
        if(ids.isEmpty())return
        val key=(if(locked)"item_locked_" else "item_hidden_")+type
        val next=set(key).toMutableSet()
        if(enabled)next.addAll(ids) else next.removeAll(ids)
        prefs.edit().putStringSet(key,next).apply()
    }
    fun autoDetect()=prefs.getBoolean("auto_detect",true)
    fun setAutoDetect(enabled:Boolean){prefs.edit().putBoolean("auto_detect",enabled).apply()}
    private fun detectAdult(name:String):Boolean {
        val normalized=name.lowercase(java.util.Locale.ROOT).replace(nonWord," ")
        return whitespace.split(normalized).any{it in adultWords} ||
            ageToken.containsMatchIn(name) || normalized.contains("for adults")
    }
    fun isAdult(name:String)=autoDetect()&&detectAdult(name)
    fun visible(type:String,item:IptvItem,categoryName:String):Boolean {
        if(isHidden(type,item.category)||isItemHidden(type,item.id))return false
        if(!unlocked&&(isLocked(type,item.category)||isItemLocked(type,item.id)||
            (autoDetect()&&(detectAdult(categoryName)||detectAdult(item.name)))))return false
        return true
    }
    fun visibleItems(type:String,listing:IptvListing):List<IptvItem>{
        // Snapshot preference sets ONCE instead of repeating SharedPreferences reads per item.
        val hiddenCategories=set("hidden_$type")
        val hiddenItems=set("item_hidden_$type")
        val lockedCategories=if(unlocked)emptySet() else set("locked_$type")
        val lockedItems=if(unlocked)emptySet() else set("item_locked_$type")
        val auto=autoDetect()&&!unlocked
        val categories=listing.categories.associate{it.id to it.name}
        val adultCategories=if(auto)listing.categories.filter{detectAdult(it.name)}
            .mapTo(HashSet()){it.id} else emptySet()
        return listing.items.filter{item->
            item.category !in hiddenCategories && item.id !in hiddenItems &&
                item.category !in lockedCategories && item.id !in lockedItems &&
                (!auto || (item.category !in adultCategories && !detectAdult(item.name)))
        }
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
