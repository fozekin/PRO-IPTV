package com.proiptv.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import androidx.media3.ui.PlayerView
import androidx.media3.ui.CaptionStyleCompat

/** Default subtitle appearance, persisted across playback sessions. */
class SubtitlePrefs(private val context:Context) {
    private val p=context.getSharedPreferences("pro_iptv_subtitle_appearance",Context.MODE_PRIVATE)
    var foreground:Int
        get()=p.getInt("text_color",Color.WHITE)
        set(v){p.edit().putInt("text_color",v).apply()}
    var background:Int
        get()=p.getInt("background",Color.BLACK)
        set(v){p.edit().putInt("background",v).apply()}
    var backgroundEnabled:Boolean
        get()=p.getBoolean("background_enabled",false)
        set(v){p.edit().putBoolean("background_enabled",v).apply()}
    var opacity:Int
        get()=p.getInt("opacity",75)
        set(v){p.edit().putInt("opacity",v.coerceIn(0,100)).apply()}
    var size:Int
        get()=p.getInt("size",1)
        set(v){p.edit().putInt("size",v.coerceIn(0,3)).apply()}
    var bold:Boolean
        get()=p.getBoolean("bold",false)
        set(v){p.edit().putBoolean("bold",v).apply()}
    var edge:Int
        get()=p.getInt("edge",1)
        set(v){p.edit().putInt("edge",v.coerceIn(0,3)).apply()}
    fun reset(){
        p.edit().clear().apply()
    }
    fun style():CaptionStyleCompat {
        val bg=if(backgroundEnabled) {
            Color.argb(opacity*255/100,Color.red(background),
                Color.green(background),Color.blue(background))
        }else Color.TRANSPARENT
        val edgeType=when(edge){
            1->CaptionStyleCompat.EDGE_TYPE_OUTLINE
            2->CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            3->CaptionStyleCompat.EDGE_TYPE_OUTLINE
            else->CaptionStyleCompat.EDGE_TYPE_NONE
        }
        return CaptionStyleCompat(foreground,bg,Color.TRANSPARENT,edgeType,
            Color.BLACK,if(bold)Typeface.DEFAULT_BOLD else Typeface.DEFAULT)
    }
    fun apply(view:PlayerView, colorOverride:Int?=null, sizeOverride:Int?=null){
        view.subtitleView?.apply{
            setApplyEmbeddedStyles(false)
            setApplyEmbeddedFontSizes(false)
            val base=style()
            setStyle(if(colorOverride==null)base else CaptionStyleCompat(
                colorOverride,base.backgroundColor,base.windowColor,base.edgeType,
                base.edgeColor,base.typeface))
            setFixedTextSize(TypedValue.COMPLEX_UNIT_SP,
                listOf(14f,19f,25f,31f)[(sizeOverride?:size).coerceIn(0,3)])
        }
    }
}
