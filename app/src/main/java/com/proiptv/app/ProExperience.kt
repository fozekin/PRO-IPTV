package com.proiptv.app

import android.app.Activity
import android.app.Dialog
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.view.MotionEvent
import android.view.WindowManager
import androidx.media3.common.C
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import android.os.SystemClock
import java.util.Calendar
import java.text.SimpleDateFormat
import java.util.Locale
import java.net.URL
import java.net.HttpURLConnection
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Canvas
import android.graphics.RectF
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.KeyEvent
import android.os.Handler
import android.os.Looper
import android.widget.*
import com.bumptech.glide.Glide
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.ui.PlayerView
import androidx.media3.ui.AspectRatioFrameLayout
import java.text.DateFormat
import java.util.Date

private const val NIGHT=0xFF0B0814.toInt()
private const val SURFACE=0xCB191329.toInt()
private const val VIOLET=0xFF9333EA.toInt()
private const val WHITE=0xFFF7F4FA.toInt()
private const val SOFT=0xFFB1A3BF.toInt()

class ProExperience(
    private val activity:Activity,
    private val server:String,
    private val user:String,
    private val pass:String,
    private val onAccounts:()->Unit,
    private val onAddAccount:()->Unit
) {
    private var player:ExoPlayer?=null
    private var playbackRetry:Runnable?=null
    private fun cancelPlaybackRetry(){playbackRetry?.let{uiHandler.removeCallbacks(it)};playbackRetry=null}
    private var preview:PlayerView?=null
    private var playing:IptvItem?=null
    private var fullscreen:Dialog?=null
    private var currentSection="home"
    private var returnType="live"
    private var lastCategoryType="live"
    private var closing=false
    private var selectedLiveId=""
    private var lastLiveTapId=""
    private var lastLiveTapTime=0L
    private var episodeQueue:List<IptvItem> = emptyList()
    private var episodeIndex=-1
    private var fullscreenView:PlayerView?=null
    private var refreshLivePreview:((IptvItem)->Unit)?=null
    private val uiHandler=Handler(Looper.getMainLooper())
    private var ticker:Runnable?=null
    private var selectedCategory=""
    private var searchTerm=""
    private var displayCount=60
    private var refreshing=false
    private val cache=HashMap<String,IptvListing>()
    private var language="tr"
    private var status:TextView?=null
    private var detailItem:IptvItem?=null
    private var activeLiveChannels:List<IptvItem> = emptyList()
    private var refreshDialog:Dialog?=null
    private var refreshStage=0
    private var refreshCounts=IntArray(3)
    private var preferences=activity.getSharedPreferences("pro_iptv_playback",Context.MODE_PRIVATE)
    private var audioPreference=preferences.getString("audio","tr") ?: "tr"
    private var subtitlePreference=preferences.getString("subtitle","auto") ?: "auto"
    private var manualTrackChoice=false
    private var currentVideoFormat="fit"
    private val visibility=ContentRules(activity,server,user)
    private val subtitles=SubtitlePrefs(activity)
    private val watchLibrary=WatchLibrary(activity,server,user)
    private var playParentType=""
    private var playParentId=""
    private var playEpisodeId=""
    private var playSeason=0
    private var lastResumeSave=0L
    private var pendingResumePosition=0L
    private fun saveCurrentPosition(){
        val exo=player?:return
        if(playParentId.isNotBlank() && exo.currentPosition>0L){
            watchLibrary.save(playParentType,playParentId,playEpisodeId,playSeason,
                exo.currentPosition,exo.duration.coerceAtLeast(0L))
        }
    }
    private var playbackSubtitleColor:Int?=null
    private var playbackSubtitleSize:Int?=null
    private fun applyPlaybackSubtitles(){
        fullscreenView?.let{subtitles.apply(it,playbackSubtitleColor,playbackSubtitleSize)}
        preview?.let{subtitles.apply(it,playbackSubtitleColor,playbackSubtitleSize)}
    }
    private var homeView:View?=null
    private var updateHomeClock:(()->Unit)?=null
    private var countGeneration=0
    private var completedCountGeneration=-1
    private var countTaskRunning=false
    private val countLabels=HashMap<String,TextView>()
    private val lastCounts=HashMap<String,Int>()

    private fun invalidateHomeCounts(){
        countGeneration++
        if(currentSection=="home")updateHomeCounts()
    }
    private fun updateHomeCounts(){
        if(completedCountGeneration==countGeneration){
            for((type,label) in countLabels)label.text=countCaption(type,lastCounts[type]?:0)
            return
        }
        if(countTaskRunning)return
        countTaskRunning=true
        val generation=countGeneration
        val snapshot=listOf("live","vod","series").associateWith{
            cache[it]?:IptvListing(emptyList(),emptyList())
        }
        Thread{
            val computed=snapshot.mapValues{(type,listing)->
                this@ProExperience.visibility.visibleItems(type,listing).distinctBy{it.id}.size
            }
            activity.runOnUiThread{
                countTaskRunning=false
                if(generation==countGeneration){
                    lastCounts.clear();lastCounts.putAll(computed)
                    completedCountGeneration=generation
                    if(currentSection=="home"){
                        for((type,label) in countLabels){
                            label.text=countCaption(type,computed[type]?:0)
                        }
                    }
                }else updateHomeCounts()
            }
        }.start()
    }
    private fun countCaption(type:String,count:Int):String=when(type){
        "live"->loc("$count Kanal","$count Channels")
        "vod"->loc("$count Film","$count Movies")
        else->loc("$count Dizi","$count Series")
    }

    init {
        language=activity.getSharedPreferences("pro_iptv",Context.MODE_PRIVATE).getString("language","tr") ?: "tr"
        for(type in listOf("live","vod","series")){
            cache[type]=IptvData.read(activity,server,user,type)
            if(type!="live")watchLibrary.ensureBaseline(type,cache[type]?.items?:emptyList())
        }
    }

    private fun loc(tr:String,en:String)=if(language=="tr")tr else en
    private fun dp(i:Int)=(i*activity.resources.displayMetrics.density+.5f).toInt()
    private fun bg(color:Int, radius:Float=12f)=GradientDrawable().apply{
        setColor(color);cornerRadius=radius*activity.resources.displayMetrics.density
    }
    private fun label(s:String,size:Float=15f,bold:Boolean=false,color:Int=WHITE)=TextView(activity).apply{
        text=s;textSize=size;setTextColor(color)
        if(bold)setTypeface(null,Typeface.BOLD)
        gravity=Gravity.CENTER_VERTICAL
    }
    private fun col(pad:Int=12)=LinearLayout(activity).apply{
        orientation=LinearLayout.VERTICAL;setPadding(dp(pad),dp(pad),dp(pad),dp(pad))
    }
    private fun row()=LinearLayout(activity).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
    private fun space(parent:LinearLayout,n:Int){parent.addView(View(activity),LinearLayout.LayoutParams(1,dp(n)))}
    private fun button(title:String,selected:Boolean=false,action:()->Unit)=Button(activity).apply{
        text=title;isAllCaps=false;textSize=14f;setTextColor(WHITE)
        setPadding(dp(8),0,dp(8),0)
        fun paint(focused:Boolean) {
            background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(if(selected||focused)0xFF7533AD.toInt() else 0xFF342047.toInt(),
                    if(selected||focused)0xFF522478.toInt() else 0xFF1F152D.toInt())).apply {
                cornerRadius=dp(11).toFloat()
                setStroke(dp(if(focused)2 else 1),if(focused)0xFFE3BBFF.toInt() else 0xFF65427C.toInt())
            }
        }
        paint(false)
        setOnFocusChangeListener{_,focused->paint(focused)}
        setOnClickListener{action()}
        isFocusable=true
    }
    private fun image(url:String, width:Int,height:Int):ImageView=ImageView(activity).apply{
        scaleType=ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(0xFF251C32.toInt())
        if(url.startsWith("http")) Glide.with(activity).load(url)
            .placeholder(android.R.drawable.ic_menu_gallery).into(this)
        else setImageResource(android.R.drawable.ic_media_play)
        layoutParams=LinearLayout.LayoutParams(dp(width),dp(height))
    }
    private fun vectorIcon(kind:String,size:Int=48):View=object:View(activity){
        private val pen=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=if(kind=="power")0xFFFF9BB2.toInt() else 0xFFE9D8FF.toInt()
            strokeWidth=5.2f
            style=Paint.Style.STROKE
            strokeCap=Paint.Cap.ROUND
            strokeJoin=Paint.Join.ROUND
        }
        override fun onDraw(canvas:Canvas){
            super.onDraw(canvas)
            canvas.save()
            val side=kotlin.math.min(width,height).toFloat()
            canvas.translate((width-side)/2f,(height-side)/2f)
            canvas.scale(side/100f,side/100f)
            when(kind){
                "live","logo"->{
                    canvas.drawRoundRect(16f,24f,84f,79f,10f,10f,pen)
                    canvas.drawLine(42f,24f,32f,12f,pen)
                    canvas.drawLine(58f,24f,68f,12f,pen)
                    pen.style=Paint.Style.FILL
                    val p=Path().apply{moveTo(44f,39f);lineTo(44f,66f);lineTo(65f,52f);close()}
                    canvas.drawPath(p,pen)
                    pen.style=Paint.Style.STROKE
                }
                "vod"->{
                    canvas.drawRoundRect(17f,38f,83f,77f,5f,5f,pen)
                    canvas.save();canvas.rotate(-17f,48f,30f)
                    canvas.drawRoundRect(15f,20f,82f,37f,3f,3f,pen)
                    for(i in 0..3)canvas.drawLine(22f+i*17f,20f,31f+i*17f,37f,pen)
                    canvas.restore()
                    pen.style=Paint.Style.FILL
                    val p=Path().apply{moveTo(42f,46f);lineTo(42f,68f);lineTo(62f,57f);close()}
                    canvas.drawPath(p,pen);pen.style=Paint.Style.STROKE
                }
                "series"->{
                    canvas.drawRoundRect(15f,22f,85f,78f,6f,6f,pen)
                    canvas.drawLine(28f,23f,28f,77f,pen)
                    canvas.drawLine(72f,23f,72f,77f,pen)
                    for(i in 0..3){
                        val y=29f+i*13f
                        canvas.drawLine(17f,y,27f,y,pen);canvas.drawLine(73f,y,83f,y,pen)
                    }
                    pen.style=Paint.Style.FILL
                    val p=Path().apply{moveTo(43f,37f);lineTo(43f,64f);lineTo(63f,51f);close()}
                    canvas.drawPath(p,pen);pen.style=Paint.Style.STROKE
                }
                "refresh"->{
                    canvas.drawArc(22f,22f,78f,78f,35f,270f,false,pen)
                    canvas.drawLine(71f,20f,79f,27f,pen)
                    canvas.drawLine(79f,27f,69f,37f,pen)
                }
                "settings"->{
                    canvas.drawCircle(50f,50f,21f,pen);canvas.drawCircle(50f,50f,8f,pen)
                    for(i in 0..7){
                        val angle=i*Math.PI/4
                        canvas.drawLine((50+25*kotlin.math.cos(angle)).toFloat(),
                            (50+25*kotlin.math.sin(angle)).toFloat(),
                            (50+35*kotlin.math.cos(angle)).toFloat(),
                            (50+35*kotlin.math.sin(angle)).toFloat(),pen)
                    }
                }
                "power"->{
                    canvas.drawArc(22f,22f,78f,78f,-55f,290f,false,pen)
                    canvas.drawLine(50f,13f,50f,50f,pen)
                }
                "back"->{
                    canvas.drawLine(70f,50f,28f,50f,pen)
                    canvas.drawLine(28f,50f,46f,32f,pen)
                    canvas.drawLine(28f,50f,46f,68f,pen)
                }
                "home"->{
                    val p=Path().apply{
                        moveTo(16f,47f);lineTo(50f,20f);lineTo(84f,47f)
                        moveTo(27f,43f);lineTo(27f,79f);lineTo(73f,79f);lineTo(73f,43f)
                    }
                    canvas.drawPath(p,pen)
                }
            }
            canvas.restore()
        }
    }.apply { contentDescription=kind;isFocusable=false }

    private fun topIconButton(kind:String,action:()->Unit):View {
        val box=FrameLayout(activity).apply{
            isFocusable=true
            isClickable=true
            setOnClickListener{action()}
            setPadding(dp(10),dp(9),dp(10),dp(9))
        }
        fun paint(active:Boolean){
            val danger=kind=="power"
            box.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,
                if(danger)intArrayOf(if(active)0xFFB72B59.toInt() else 0xFF67213A.toInt(),
                    0xFF210C22.toInt())
                else intArrayOf(if(active)0xFF8541D9.toInt() else 0xFF52247A.toInt(),
                    0xFF170E2C.toInt())).apply{
                cornerRadius=dp(14).toFloat()
                setStroke(dp(if(active)3 else 2),
                    if(danger)(if(active)0xFFFFA3B4.toInt() else 0xFFDB4D76.toInt())
                    else if(active)0xFFE6B4FF.toInt() else 0xFF9955CC.toInt())
            }
            box.elevation=dp(if(active)15 else 7).toFloat()
            box.scaleX=if(active)1.045f else 1f
            box.scaleY=if(active)1.045f else 1f
        }
        box.addView(vectorIcon(kind),FrameLayout.LayoutParams(-1,-1))
        box.setOnFocusChangeListener{_,active->paint(active)}
        paint(false)
        return box
    }

    // All non-video screens share the same full-screen Purple Premium artwork.
    private fun premiumGradient():android.graphics.drawable.Drawable=PremiumBackdrop()
    private fun applySharedBackdrop(root:LinearLayout){
        // Draw one fully opaque backdrop as the root of EACH screen. A transparent
        // root over the decor background can preserve stale frames in emulators.
        // Keep the same drawable on every screen without stacking old content.
        activity.window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(NIGHT))
        root.background=premiumGradient()
    }

    private fun premiumTile(actionTitle:String,symbol:String,countTitle:String,doClick:()->Unit):View {
        val tile=col(4).apply {
            gravity=Gravity.CENTER
            isFocusable=true
            isClickable=true
        }
        fun paint(focused:Boolean) {
            tile.background=NeonCardDrawable(focused)
            tile.elevation=dp(if(focused)15 else 5).toFloat()
            tile.scaleX=if(focused)1.015f else 1f
            tile.scaleY=if(focused)1.015f else 1f
        }
        tile.addView(vectorIcon(symbol),
            LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=dp(27);bottomMargin=dp(7) })
        tile.addView(label(actionTitle,22f,true).apply{gravity=Gravity.CENTER},
            LinearLayout.LayoutParams(-1,dp(43)))
        val description=when(symbol){
            "live"->loc("Televizyon Kanalları","TV Channels")
            "vod"->loc("Binlerce Film","Thousands of Movies")
            else->loc("Popüler Diziler","Popular Series")
        }
        tile.addView(label(description,12f,false,0xFFCCB6DC.toInt()).apply{gravity=Gravity.CENTER},
            LinearLayout.LayoutParams(-1,dp(31)))
        tile.addView(label(countTitle,16f,true,0xFFE3BAFF.toInt()).apply{
            tag="counter_$symbol"
            gravity=Gravity.CENTER
            background=bg(0x783E155D.toInt(),15f)
        },LinearLayout.LayoutParams(-1,dp(38)).apply{leftMargin=dp(20);rightMargin=dp(20);bottomMargin=dp(8)})
        tile.setOnFocusChangeListener{_,focused->paint(focused)}
        tile.setOnClickListener{doClick()}
        paint(false)
        return tile
    }

    private fun brandedTop(home:Boolean=false):LinearLayout {
        val top=row()
        val mark=vectorIcon("logo")
        top.addView(mark,LinearLayout.LayoutParams(dp(49),dp(58)))
        val brand=col(0)
        brand.addView(label("PRO IPTV",25f,true),LinearLayout.LayoutParams(-1,dp(35)))
        brand.addView(label("PURPLE PREMIUM",10f,true,0xFFC9A7DE.toInt()))
        top.addView(brand,LinearLayout.LayoutParams(0,dp(58),1f))
        fun action(icon:String,callback:()->Unit) {
            val btn=topIconButton(when(icon){"⟳"->"refresh";"⚙"->"settings";"⏻"->"power";"⌂"->"home";else->"back"},callback)
            val p=LinearLayout.LayoutParams(dp(56),dp(50)).apply { leftMargin=dp(9) }
            top.addView(btn,p)
        }
        if(home) {
            action("⟳"){refresh()}
            action("⚙"){settings()}
            action("⏻"){confirmExit()}
        }else{
            action("⌂"){navigateHome()}
            action("↶"){handleBack()}
        }
        return top
    }

    private fun base(title:String):LinearLayout=col(12).apply{
        applySharedBackdrop(this)
        addView(brandedTop())
        if(title.isNotBlank()) {
            addView(label(title,19f,true),LinearLayout.LayoutParams(-1,dp(37)))
            space(this,5)
        }
    }

    fun home() {
        stopPlayback()
        currentSection="home"
        homeView?.let{existing->
            (existing.parent as? ViewGroup)?.removeView(existing)
            activity.setContentView(existing)
            updateHomeClock?.invoke()
            updateHomeCounts()
            return
        }
        val root=col(13).apply{applySharedBackdrop(this)}
        root.addView(brandedTop(true))
        val content=col(7).apply{gravity=Gravity.CENTER}
        content.addView(View(activity),LinearLayout.LayoutParams(1,0,1f))
        val tiles=row().apply{gravity=Gravity.CENTER}
        var firstTile:View?=null
        listOf(
            Triple("live",loc("CANLI","LIVE"),"live"),
            Triple("vod",loc("FİLMLER","MOVIES"),"vod"),
            Triple("series",loc("DİZİLER","SERIES"),"series")
        ).forEach{(type,title,icon)->
            val tile=premiumTile(title,icon,loc("Yükleniyor…","Loading…")) {
                stopPlayback();selectedCategory="";searchTerm="";displayCount=60
                if(type=="live")showCategories(type) else showCatalog(type)
            }
            countLabels[type]=tile.findViewWithTag<TextView>("counter_$type")
            if(firstTile==null)firstTile=tile
            tiles.addView(tile,LinearLayout.LayoutParams(0,-1,1f).apply{
                leftMargin=dp(7);rightMargin=dp(7)
            })
        }
        val tileHeight=kotlin.math.min(dp(300),(activity.resources.displayMetrics.heightPixels*0.47f).toInt())
        content.addView(tiles,LinearLayout.LayoutParams(-1,tileHeight))
        content.addView(View(activity),LinearLayout.LayoutParams(1,0,1f))
        space(content,14)
        val information=row().apply{
            background=bg(0xC71A112C.toInt(),11f)
            setPadding(dp(13),dp(4),dp(13),dp(4))
        }
        val date=label("",13f,true)
        val expiry=label("",13f,true)
        information.addView(date,LinearLayout.LayoutParams(0,dp(44),1f))
        information.addView(expiry,LinearLayout.LayoutParams(0,dp(44),2f))
        information.addView(label("● "+loc("Aktif","Active"),12f,true,0xFF77E7B4.toInt()))
        content.addView(information)
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))
        val clock=object:Runnable{
            override fun run(){
                if(currentSection!="home")return
                val now=Date()
                date.text=SimpleDateFormat("dd.MM.yyyy  HH:mm",Locale("tr","TR")).format(now)
                val exp=IptvData.expiry(activity,server,user)
                if(exp<=0)expiry.text=loc("Bitiş: Bilinmiyor","Expiry: Unknown")
                else{
                    val endCal=Calendar.getInstance().apply{timeInMillis=exp*1000L}
                    val nowCal=Calendar.getInstance()
                    val formatted=SimpleDateFormat("dd.MM.yyyy",Locale("tr","TR")).format(endCal.time)
                    var months=0
                    val cursor=Calendar.getInstance().apply{
                        set(nowCal.get(Calendar.YEAR),nowCal.get(Calendar.MONTH),nowCal.get(Calendar.DAY_OF_MONTH),0,0,0)
                        set(Calendar.MILLISECOND,0)
                    }
                    while(months<240 && cursor.clone().let{
                        (it as Calendar).apply{add(Calendar.MONTH,1)}.timeInMillis<=endCal.timeInMillis
                    }){cursor.add(Calendar.MONTH,1);months++}
                    val days=java.util.concurrent.TimeUnit.MILLISECONDS.toDays(
                        (endCal.timeInMillis-cursor.timeInMillis).coerceAtLeast(0L)
                    ).toInt()
                    expiry.text=if(endCal.timeInMillis<=nowCal.timeInMillis)
                        loc("Bitiş: $formatted • Süre doldu","Expires: $formatted • Expired")
                    else loc("Bitiş: $formatted • Kalan: $months ay $days gün",
                        "Expires: $formatted • Left: $months months $days days")
                    expiry.setTextColor(if(days<=7&&months==0)0xFFFFA366.toInt() else WHITE)
                }
                uiHandler.postDelayed(this,30_000)
            }
        }
        updateHomeClock={
            uiHandler.removeCallbacks(clock)
            clock.run()
        }
        homeView=root
        activity.setContentView(root)
        updateHomeClock?.invoke()
        updateHomeCounts()
        firstTile?.requestFocus()
        if(cache.values.all{it.items.isEmpty()})refresh()
    }

    private fun stopPlayback() {
        cancelPlaybackRetry()
        saveCurrentPosition()
        playbackSubtitleColor=null
        playbackSubtitleSize=null
        ticker?.let{uiHandler.removeCallbacks(it)}
        ticker=null
        preview?.player=null
        preview=null
        fullscreen?.dismiss()
        fullscreen=null
        fullscreenView=null
        player?.stop()
        player?.release()
        player=null
        playing=null
        playParentId=""
        playParentType=""
        playEpisodeId=""
    }
    private fun navigateHome() {
        home()
    }
    fun confirmExit() {
        if(closing)return
        closing=true
        AlertDialog.Builder(activity)
            .setTitle(loc("Uygulamadan çıkılsın mı?","Exit PRO IPTV?"))
            .setMessage(loc("PRO IPTV uygulamasını kapatmak istediğinize emin misiniz?","Are you sure you want to exit?"))
            .setNegativeButton(loc("Hayır, Vazgeç","No, cancel")) { dialog,_ -> closing=false;dialog.dismiss() }
            .setPositiveButton(loc("Evet, Çık","Yes, exit")) { _,_ ->
                closing=false
                stopPlayback()
                activity.finish()
            }
            .setOnCancelListener{closing=false}
            .show()
    }

    private fun categoryTitle(type:String)=when(type) {
        "live"->loc("Canlı TV Kategorileri","Live TV Categories")
        "vod"->loc("Film Kategorileri","Movie Categories")
        else->loc("Dizi Kategorileri","Series Categories")
    }
    private fun sectionTitle(type:String)=when(type) {
        "live"->loc("Canlı TV","Live TV")
        "vod"->loc("Filmler","Movies")
        else->loc("Diziler","Series")
    }
    fun showCategories(type:String) {
        if(type!="live")stopPlayback()
        preview?.player=null
        preview=null
        lastCategoryType=type
        currentSection="categories"
        selectedCategory=""
        val raw=cache[type]?:IptvListing(emptyList(),emptyList())
        val listing=raw.copy(items=this@ProExperience.visibility.visibleItems(type,raw),
            categories=raw.categories.filter{cat->
                !this@ProExperience.visibility.isHidden(type,cat.id) &&
                !(this@ProExperience.visibility.isLocked(type,cat.id)&&!this@ProExperience.visibility.unlocked()) &&
                !(this@ProExperience.visibility.isAdult(cat.name)&&!this@ProExperience.visibility.unlocked())
            })
        val counts=listing.items.groupingBy{it.category}.eachCount()
        val root=base(categoryTitle(type))
        val scroll=ScrollView(activity)
        val grid=android.widget.GridLayout(activity).apply{
            columnCount=2
            setPadding(dp(7),dp(7),dp(7),dp(7))
        }
        val categories=listOf(IptvCategory("",loc("TÜMÜ","ALL")))+listing.categories
        categories.forEachIndexed{index,category->
            val count=if(category.id.isBlank())listing.items.size else counts[category.id]?:0
            val title=category.name+" ($count)"
            val tile=button(title, false) {
                selectedCategory=category.id
                searchTerm=""
                displayCount=60
                if(type=="live")showLiveChannels()
                else showCatalog(type)
            }
            val params=android.widget.GridLayout.LayoutParams(
                android.widget.GridLayout.spec(index/2),
                android.widget.GridLayout.spec(index%2,1f)
            ).apply { width=0;height=dp(60);setMargins(dp(8),dp(7),dp(8),dp(7)) }
            grid.addView(tile,params)
        }
        if(categories.size==1)grid.addView(label(loc("Kategori bilgisi bulunamadı.","Categories unavailable.")))
        scroll.addView(grid)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        activity.setContentView(root)
    }

    private fun showLiveChannels() {
        preview?.player=null
        preview=null
        currentSection="live"
        val raw=cache["live"]?:IptvListing(emptyList(),emptyList())
        val listing=raw.copy(items=this@ProExperience.visibility.visibleItems("live",raw),
            categories=raw.categories.filter{cat->
                !this@ProExperience.visibility.isHidden("live",cat.id)&&
                !(this@ProExperience.visibility.isLocked("live",cat.id)&&!this@ProExperience.visibility.unlocked())&&
                !(this@ProExperience.visibility.isAdult(cat.name)&&!this@ProExperience.visibility.unlocked())
            })
        activeLiveChannels=listing.items.filter{selectedCategory.isBlank()||it.category==selectedCategory}
        val root=base(sectionTitle("live"))
        val controls=row()
        val names=listOf(IptvCategory("",loc("Tümü","All")))+listing.categories
        var currentIndex=names.indexOfFirst{it.id==selectedCategory}.coerceAtLeast(0)
        val categoryLabel=label(names[currentIndex].name,16f,true).apply{gravity=Gravity.CENTER}
        controls.addView(button("❮") {
            currentIndex=(currentIndex-1+names.size)%names.size
            selectedCategory=names[currentIndex].id
            showLiveChannels()
        },LinearLayout.LayoutParams(dp(58),dp(48)))
        controls.addView(categoryLabel,LinearLayout.LayoutParams(0,dp(48),1f))
        controls.addView(button("❯") {
            currentIndex=(currentIndex+1)%names.size
            selectedCategory=names[currentIndex].id
            showLiveChannels()
        },LinearLayout.LayoutParams(dp(58),dp(48)))
        controls.addView(button(loc("Kategoriler","Categories")){showCategories("live")},
            LinearLayout.LayoutParams(dp(115),dp(48)))
        root.addView(controls)
        val split=row()
        root.addView(split,LinearLayout.LayoutParams(-1,0,1f))
        val left=col(5).apply{background=bg(SURFACE)}
        val list=ListView(activity).apply {
            dividerHeight=dp(1)
            setBackgroundColor(SURFACE)
        }
        val search=EditText(activity).apply{
            hint=loc("Kanal ara","Search channels")
            setSingleLine(true);setTextColor(WHITE);setHintTextColor(SOFT)
        }
        left.addView(search,LinearLayout.LayoutParams(-1,dp(48)))
        left.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        split.addView(left,LinearLayout.LayoutParams(0,-1,1.05f))
        val right=col(8)
        split.addView(right,LinearLayout.LayoutParams(0,-1,1f))
        right.addView(label(loc("Canlı Önizleme","Live Preview"),16f,true))
        space(right,8)
        var view=PlayerView(activity).apply{
            useController=false
            setBackgroundColor(Color.BLACK)
            isFocusable=false
        }
        subtitles.apply(view,playbackSubtitleColor,playbackSubtitleSize)
        preview=view
        view.player=player
        val miniPlayer=FrameLayout(activity).apply{
            isFocusable=true
            isFocusableInTouchMode=false
            contentDescription=loc("Canlı önizleme, tam ekran için OK","Live preview, press OK for fullscreen")
        }
        miniPlayer.addView(view,FrameLayout.LayoutParams(-1,-1))
        // PlayerView's native surface may intercept mouse double-clicks.
        val miniTapLayer=View(activity).apply{
            isClickable=true
            isFocusable=false
            setBackgroundColor(Color.TRANSPARENT)
        }
        miniPlayer.addView(miniTapLayer,FrameLayout.LayoutParams(-1,-1))
        var updateMiniPause:()->Unit={}
        var showMiniPause:()->Unit={}
        val miniPause=button("⏸") {
            player?.let { exo ->
                if(exo.playWhenReady)exo.pause() else exo.play()
            }
            updateMiniPause()
            showMiniPause()
        }.apply {
            alpha=0.60f
            contentDescription=loc("Oynat veya duraklat","Play or pause")
            background=bg(0xC5221438.toInt(),26f)
        }
        updateMiniPause={
            miniPause.text=if(player?.playWhenReady==false)"▶" else "⏸"
            miniPause.contentDescription=if(player?.playWhenReady==false)
                loc("Oynat","Play") else loc("Duraklat","Pause")
            if(player?.playWhenReady==false)miniPause.visibility=View.VISIBLE
        }
        miniPlayer.addView(miniPause,FrameLayout.LayoutParams(dp(58),dp(52),Gravity.CENTER))
        var miniPauseHide:Runnable?=null
        showMiniPause={
            miniPause.visibility=View.VISIBLE
            miniPauseHide?.let{uiHandler.removeCallbacks(it)}
            miniPauseHide=Runnable{
                if(player?.playWhenReady!=false)miniPause.visibility=View.GONE
            }
            uiHandler.postDelayed(miniPauseHide!!,5000L)
        }
        miniPause.setOnHoverListener { _,event ->
            if(event.actionMasked==MotionEvent.ACTION_HOVER_ENTER ||
                event.actionMasked==MotionEvent.ACTION_HOVER_MOVE)showMiniPause()
            false
        }
        // BlueStacks does not always deliver hover to the parent frame.
        // A single press on the gesture layer reveals controls; double press still opens fullscreen.
        val miniDoubleTap=DoubleTapHandler(activity){if(player!=null)fullScreen()}
        miniTapLayer.setOnTouchListener { target,event ->
            if(event.actionMasked==MotionEvent.ACTION_DOWN)showMiniPause()
            miniDoubleTap.onTouch(target,event)
        }
        miniPlayer.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
            override fun onViewAttachedToWindow(v:View){}
            override fun onViewDetachedFromWindow(v:View){
                miniPauseHide?.let{uiHandler.removeCallbacks(it)}
            }
        })
        updateMiniPause()
        showMiniPause()
        // BlueStacks may send hover/touch to the PlayerView child, not its parent.
        // Keep a faint fullscreen control available even without hover support.
        val fullscreenOverlay=button("⛶") { if(player!=null)fullScreen() }.apply{
            alpha=0.40f
            visibility=View.VISIBLE
            contentDescription=loc("Tam ekran","Fullscreen")
            background=bg(0xB825123C.toInt(),8f)
        }
        miniPlayer.addView(fullscreenOverlay,FrameLayout.LayoutParams(dp(52),dp(44),
            Gravity.TOP or Gravity.RIGHT).apply{setMargins(0,dp(8),dp(8),0)})
        fun highlight(hovered:Boolean){
            fullscreenOverlay.alpha=if(hovered)1f else 0.40f
        }
        val hoverHandler=View.OnHoverListener { _,event->
            when(event.actionMasked){
                MotionEvent.ACTION_HOVER_ENTER,MotionEvent.ACTION_HOVER_MOVE -> {
                    highlight(true)
                    showMiniPause()
                }
                MotionEvent.ACTION_HOVER_EXIT -> highlight(false)
            }
            false
        }
        view.setOnHoverListener(hoverHandler)
        miniPlayer.setOnHoverListener(hoverHandler)
        fullscreenOverlay.setOnHoverListener(hoverHandler)
        // A touch listener on the actual video surface handles double-clicks.
        miniTapLayer.setOnHoverListener(hoverHandler)
        miniPlayer.setOnKeyListener { _,key,event->
            if(event.action==KeyEvent.ACTION_DOWN &&
                (key==KeyEvent.KEYCODE_DPAD_CENTER ||
                 key==KeyEvent.KEYCODE_ENTER ||
                 key==KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                if(player!=null){fullScreen();true}else false
            }else false
        }
        miniPlayer.setOnFocusChangeListener{_,focused->
            highlight(focused)
        }
        right.addView(miniPlayer,LinearLayout.LayoutParams(-1,0,1f))

        var filtered:List<IptvItem> = emptyList()
        val listAdapter=object:android.widget.BaseAdapter() {
            override fun getCount():Int=filtered.size
            override fun getItem(position:Int):Any=filtered[position]
            override fun getItemId(position:Int):Long=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
                val item=filtered[position]
                val r=row().apply{setPadding(dp(8),dp(5),dp(8),dp(5))}
                r.addView(label((position+1).toString(),13f,false,SOFT),LinearLayout.LayoutParams(dp(36),dp(45)))
                r.addView(image(item.image,48,43),LinearLayout.LayoutParams(dp(48),dp(43)))
                r.addView(label(item.name,14f),LinearLayout.LayoutParams(0,dp(48),1f))
                r.addView(label(if(playing?.id==item.id)"▶" else "",14f,true,VIOLET))
                r.setBackgroundColor(if(selectedLiveId==item.id)0xFF543277.toInt() else SURFACE)
                return r
            }
        }
        list.adapter=listAdapter
        fun updateList(refilter:Boolean=false) {
            val first=list.firstVisiblePosition
            val oldTop=list.getChildAt(0)?.top ?: 0
            if(refilter)filtered=listing.items.filter {
                (selectedCategory.isBlank()||it.category==selectedCategory)
                    && it.name.contains(search.text.toString(),true)
            }
            listAdapter.notifyDataSetChanged()
            if(!refilter)list.setSelectionFromTop(first,oldTop)
        }
        fun openChannel(item:IptvItem) {
            selectedLiveId=item.id
            play(item)
            updateMiniPause()
            updateList()
        }
        refreshLivePreview={active:IptvItem->
            if(currentSection=="live" && miniPlayer.parent!=null){
                // A new SurfaceView prevents a frozen frame from the previous channel.
                val previous=view
                previous.player=null
                miniPlayer.removeView(previous)
                val fresh=PlayerView(activity).apply{
                    useController=false
                    setBackgroundColor(Color.BLACK)
                    isFocusable=false
                    setOnHoverListener(hoverHandler)
                }
                subtitles.apply(fresh,playbackSubtitleColor,playbackSubtitleSize)
                miniPlayer.addView(fresh,0,FrameLayout.LayoutParams(-1,-1))
                view=fresh
                preview=fresh
                selectedLiveId=active.id
                updateMiniPause()
                updateList()
            }
        }
        search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){updateList(true)}
            override fun afterTextChanged(s:Editable?){}
        })
        list.setOnItemClickListener{_,_,position,_->
            val item=filtered[position]
            val now=android.os.SystemClock.uptimeMillis()
            if(lastLiveTapId==item.id && now-lastLiveTapTime<=420L)openChannel(item)
            else {selectedLiveId=item.id;updateList()}
            lastLiveTapId=item.id;lastLiveTapTime=now
        }
        list.setOnItemSelectedListener(object:AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,v:View?,pos:Int,id:Long){
                filtered.getOrNull(pos)?.let { selectedLiveId=it.id }
            }
        })
        list.setOnKeyListener{_,key,event->
            if(event.action==KeyEvent.ACTION_DOWN &&
                (key==KeyEvent.KEYCODE_DPAD_CENTER || key==KeyEvent.KEYCODE_ENTER || key==KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                filtered.getOrNull(list.selectedItemPosition)?.let{item->
                    if(playing?.type=="live" && playing?.id==item.id && player!=null)
                        fullScreen()
                    else openChannel(item)
                }
                true
            }else false
        }
        list.setOnItemLongClickListener{_,_,position,_ ->
            filtered.getOrNull(position)?.let{openChannel(it);fullScreen()}
            true
        }
        updateList(true)
        activity.setContentView(root)
    }
    fun showCatalog(type:String) {
        if(type=="live")stopPlayback()
        currentSection=type
        lastCategoryType=type
        val title=when(type){"live"->loc("Canlı TV","Live TV");"vod"->loc("Filmler","Movies");else->loc("Diziler","Series")}
        val root=base(title)
        val raw=cache[type] ?: IptvListing(emptyList(),emptyList())
        val listing=raw.copy(items=this@ProExperience.visibility.visibleItems(type,raw),
            categories=raw.categories.filter{cat->
                !this@ProExperience.visibility.isHidden(type,cat.id)&&
                !(this@ProExperience.visibility.isLocked(type,cat.id)&&!this@ProExperience.visibility.unlocked())&&
                !(this@ProExperience.visibility.isAdult(cat.name)&&!this@ProExperience.visibility.unlocked())
            })
        val categoryCounts=listing.items.groupingBy{it.category}.eachCount()
        val content=row()
        root.addView(content,LinearLayout.LayoutParams(-1,0,1f))

        val left=ScrollView(activity).apply{setBackgroundColor(SURFACE)}
        val categories=col(6)
        left.addView(categories)
        val leftWidth=if(activity.resources.configuration.orientation==2)0.26f else 0.32f
        content.addView(left,LinearLayout.LayoutParams(0,-1,leftWidth))

        val right=col(6)
        content.addView(right,LinearLayout.LayoutParams(0,-1,1f-leftWidth))

        val controls=row()
        val query=EditText(activity).apply{
            hint=loc("İçerik ara","Search")
            setSingleLine(true)
            textSize=13f
            setTextColor(WHITE);setHintTextColor(SOFT)
            setPadding(dp(8),0,dp(6),0)
            background=bg(SURFACE)
        }
        controls.addView(query,LinearLayout.LayoutParams(0,dp(45),1f))
        controls.addView(button("A-Z"){sortAlphabetically=!sortAlphabetically;renderGrid()},LinearLayout.LayoutParams(dp(64),dp(45)))
        right.addView(controls)
        space(right,5)
        val previewColumn=col(3)
        if(type=="live")right.addView(previewColumn)
        val gridScroll=ScrollView(activity)
        val gridColumn=col(2)
        gridScroll.addView(gridColumn)
        right.addView(gridScroll,LinearLayout.LayoutParams(-1,0,1f))

        fun showPreview(item:IptvItem) {
            preview?.player=null
            previewColumn.removeAllViews()
            val top=row()
            top.addView(label(item.name,13f,true),LinearLayout.LayoutParams(0,dp(36),1f))
            top.addView(button("⛶"){fullScreen()},LinearLayout.LayoutParams(dp(55),dp(40)))
            previewColumn.addView(top)
            preview=PlayerView(activity).apply{useController=true}
            preview?.let{subtitles.apply(it,playbackSubtitleColor,playbackSubtitleSize)}
            previewColumn.addView(preview,LinearLayout.LayoutParams(-1,dp(164)))
            preview?.setOnClickListener{fullScreen()}
            preview?.setOnTouchListener(DoubleTapHandler(activity){fullScreen()})
            preview?.player=player
        }

        fun card(item:IptvItem):View {
            val card=col(4).apply{background=bg(SURFACE);isFocusable=true}
            val poster=image(item.image,105,if(type=="live")78 else 140)
            val posterFrame=FrameLayout(activity)
            posterFrame.addView(poster,FrameLayout.LayoutParams(-1,-1))
            if((type=="vod"||type=="series") && watchLibrary.isNew(type,item.id)){
                val newBadge=label(loc("YENİ","NEW"),11f,true,WHITE).apply{
                    background=bg(0xFF8637CB.toInt(),7f)
                    gravity=Gravity.CENTER
                    setPadding(dp(9),dp(2),dp(9),dp(2))
                }
                posterFrame.addView(newBadge,FrameLayout.LayoutParams(-2,dp(26),
                    Gravity.TOP or Gravity.RIGHT).apply{setMargins(0,dp(7),dp(7),0)})
            }
            card.addView(posterFrame,LinearLayout.LayoutParams(-1,dp(if(type=="live")78 else 140)))
            card.addView(label(item.name,12f).apply{maxLines=2;gravity=Gravity.CENTER},
                LinearLayout.LayoutParams(-1,dp(if(selectedCategory=="__continue__")31 else 43)))
            if(selectedCategory=="__continue__"){
                card.addView(button(loc("Listeden Kaldır","Remove")){
                    watchLibrary.remove(type,item.id)
                    renderGrid()
                },LinearLayout.LayoutParams(-1,dp(30)))
            }
            card.setOnClickListener {
                if(type=="live") {
                    play(item)
                    showPreview(item)
                } else detail(item)
            }
            return card
        }

        fun drawGrid() {
            gridColumn.removeAllViews()
            val available=when(selectedCategory){
                "__continue__"->watchLibrary.continueItems(type,listing.items)
                "__new__"->watchLibrary.newItems(type,listing.items)
                else->listing.items.filter{selectedCategory.isBlank()||it.category==selectedCategory}
            }
            val filtered=available.filter{it.name.contains(searchTerm,true)}.let{
                if(sortAlphabetically && selectedCategory!="__continue__" && selectedCategory!="__new__")
                    it.sortedBy{x->x.name.lowercase()}else it
            }
            val cols=if(activity.resources.configuration.orientation==2)5 else 3
            filtered.take(displayCount).chunked(cols).forEach { group ->
                val line=row()
                group.forEach{item->
                    val params=LinearLayout.LayoutParams(0,dp(if(cols==5)205 else 215),1f)
                    params.setMargins(dp(3),dp(3),dp(3),dp(3))
                    line.addView(card(item),params)
                }
                repeat(cols-group.size){line.addView(View(activity),LinearLayout.LayoutParams(0,1,1f))}
                gridColumn.addView(line)
            }
            if(filtered.size>displayCount)gridColumn.addView(button(loc("Daha fazla göster","Show more")){
                displayCount+=60;drawGrid()
            },LinearLayout.LayoutParams(-1,dp(45)))
            if(filtered.isEmpty())gridColumn.addView(label(loc("Bu kategoride içerik yok.","No content in this category."),14f,false,SOFT))
        }
        renderGrid={drawGrid()}
        refreshLivePreview=if(type=="live")({item:IptvItem->showPreview(item)}) else null
        categories.addView(button(loc("Tüm içerikler","All content"),selectedCategory.isBlank()){
            selectedCategory="";displayCount=60;showCatalog(type)
        },LinearLayout.LayoutParams(-1,dp(49)))
        if(type=="vod"||type=="series"){
            val resumeCount=watchLibrary.continueItems(type,listing.items).size
            val newCount=watchLibrary.newItems(type,listing.items).size
            categories.addView(button(loc("▶ Devam Et","▶ Continue")+" ($resumeCount)",
                selectedCategory=="__continue__"){
                selectedCategory="__continue__";displayCount=60;showCatalog(type)
            },LinearLayout.LayoutParams(-1,dp(50)))
            categories.addView(button(loc("✦ Yeni Eklenenler","✦ New Arrivals")+" ($newCount)",
                selectedCategory=="__new__"){
                selectedCategory="__new__";displayCount=60;showCatalog(type)
            },LinearLayout.LayoutParams(-1,dp(50)))
        }
        listing.categories.forEach{cat->
            val count=categoryCounts[cat.id] ?: 0
            categories.addView(button("${cat.name} ($count)",selectedCategory==cat.id){
                selectedCategory=cat.id;displayCount=60;showCatalog(type)
            },LinearLayout.LayoutParams(-1,dp(52)))
            space(categories,3)
        }
        query.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                searchTerm=s.toString();displayCount=60;drawGrid()
            }
            override fun afterTextChanged(s:Editable?){}
        })
        drawGrid()
        if(type=="live")playing?.takeIf{it.type=="live"}?.let{showPreview(it)}
        activity.setContentView(root)

    }
    private var sortAlphabetically=false
    private var renderGrid:()->Unit={}

    private fun detail(item:IptvItem) {
        returnType=item.type
        detailItem=item
        currentSection="detail"
        stopPlayback()
        val root=base(item.name)
        val scroll=ScrollView(activity)
        val body=col(12)
        scroll.addView(body)
        root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val header=row()
        header.addView(image(item.image,112,170))
        val description=col(9)
        description.addView(label(item.name,21f,true))
        space(description,8)
        description.addView(label(loc("Ayrıntılar yükleniyor...","Loading details..."),14f,false,SOFT))
        header.addView(description,LinearLayout.LayoutParams(0,-2,1f))
        body.addView(header)
        val details=col(6)
        body.addView(details)
        activity.setContentView(root)
        Thread {
            val result=try{IptvData.detail(server,user,pass,item)}catch(_:Exception){
                IptvDetail(item.description,item.image,emptyList())
            }
            activity.runOnUiThread {
                description.removeAllViews()
                description.addView(label(item.name,21f,true))
                description.addView(label(result.description.ifBlank{loc("Açıklama bulunmuyor.","No description available.")},14f,false,SOFT))
                details.removeAllViews()
                if(item.type=="vod"){
                    details.addView(button(loc("FİLMİ OYNAT","PLAY MOVIE"),true){
                        val last=watchLibrary.position("vod",item.id)
                        play(item,last?.milliseconds?:0L);fullScreen()
                    },LinearLayout.LayoutParams(-1,dp(48)))
                }else{
                    if(result.seasons.isEmpty())details.addView(label(loc("Sezon bilgisi bulunamadı.","No season information.")))
                    else {
                        details.addView(label(loc("SEZONLAR","SEASONS"),17f,true))
                        val seasonTabs=HorizontalScrollView(activity).apply{isHorizontalScrollBarEnabled=false}
                        val tabs=row()
                        seasonTabs.addView(tabs)
                        details.addView(seasonTabs,LinearLayout.LayoutParams(-1,dp(59)))
                        val episodeList=col(3)
                        val saved=watchLibrary.position("series",item.id)
                        if(saved!=null){
                            val savedSeason=result.seasons.find{it.number==saved.season}
                            val savedEpisode=savedSeason?.episodes?.find{it.id==saved.episodeId}
                            if(savedEpisode!=null){
                                details.addView(button(loc("▶ KALDIĞIN YERDEN DEVAM ET",
                                    "▶ RESUME SERIES"),true){
                                    episodeQueue=savedSeason.episodes
                                    episodeIndex=episodeQueue.indexOfFirst{it.id==saved.episodeId}
                                    play(savedEpisode,saved.milliseconds);fullScreen()
                                },LinearLayout.LayoutParams(-1,dp(50)))
                            }
                        }
                        details.addView(episodeList)
                        fun selectSeason(number:Int) {
                            val active=result.seasons.first{it.number==number}
                            episodeQueue=active.episodes
                            episodeIndex=-1
                            tabs.removeAllViews()
                            result.seasons.forEach{season->
                                val tab=button(loc("Sezon ","Season ")+season.number,season.number==number) {
                                    selectSeason(season.number)
                                }
                                val layout=LinearLayout.LayoutParams(dp(125),dp(48)).apply{rightMargin=dp(7)}
                                tabs.addView(tab,layout)
                            }
                            episodeList.removeAllViews()
                            episodeList.addView(label(loc("BÖLÜMLER","EPISODES")+" ("+active.episodes.size+")",16f,true))
                            active.episodes.forEachIndexed{index,ep->
                                val line=row().apply{background=bg(SURFACE,8f);setPadding(dp(6),dp(4),dp(6),dp(4))}
                                line.addView(image(ep.image,76,48),LinearLayout.LayoutParams(dp(76),dp(48)))
                                line.addView(label(ep.name,14f),LinearLayout.LayoutParams(0,dp(52),1f))
                                line.addView(label("▶",20f,true,VIOLET))
                                line.isFocusable=true
                                line.setOnClickListener{
                                    episodeQueue=active.episodes
                                    episodeIndex=index
                                    play(ep);fullScreen()
                                }
                                episodeList.addView(line,LinearLayout.LayoutParams(-1,dp(62)))
                                space(episodeList,4)
                            }
                        }
                        selectSeason(result.seasons.first().number)
                    }
                }
            }
        }.start()
    }
    private fun showInlinePlayer(container:LinearLayout,item:IptvItem) {
        preview?.player=null
        val box=col(4)
        val bar=row()
        bar.addView(label(item.name,13f,true),LinearLayout.LayoutParams(0,dp(43),1f))
        bar.addView(button("⛶"){fullScreen()},LinearLayout.LayoutParams(dp(62),dp(44)))
        box.addView(bar)
        preview=PlayerView(activity).apply{useController=true}
        box.addView(preview,LinearLayout.LayoutParams(-1,dp(220)))
        preview?.player=player
        preview?.setOnTouchListener(DoubleTapHandler(activity){fullScreen()})
        val previous=container.findViewWithTag<View>("inline_player")
        if(previous!=null)container.removeView(previous)
        box.tag="inline_player"
        container.addView(box,0)
    }
    @OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun play(item:IptvItem,seekTo:Long=0L) {
        cancelPlaybackRetry()
        saveCurrentPosition()
        playing=item
        if(item.type=="vod"){
            playParentType="vod";playParentId=item.id
            playEpisodeId="";playSeason=0
        }else if(item.type=="episode"){
            playParentType="series";playParentId=detailItem?.id?:""
            playEpisodeId=item.id;playSeason=item.category.toIntOrNull()?:0
        }else{
            playParentType="";playParentId="";playEpisodeId=""
        }
        pendingResumePosition=seekTo
        lastResumeSave=0L
        currentVideoFormat="fit"
        manualTrackChoice=false
        try{
            // One active video output only: do not steal fullscreen's surface
            // by attaching the new player to an offscreen mini preview.
            preview?.player=null
            fullscreenView?.player=null
            player?.release()
            val httpFactory=DefaultHttpDataSource.Factory()
                .setUserAgent("PRO-IPTV/0.7 Android")
                .setConnectTimeoutMs(12000)
                .setReadTimeoutMs(20000)
                .setAllowCrossProtocolRedirects(true)
            val mediaFactory=DefaultMediaSourceFactory(
                DefaultDataSource.Factory(activity,httpFactory))
            player=ExoPlayer.Builder(activity)
                .setMediaSourceFactory(mediaFactory)
                .build().also{ exo->
                var attempt=0
                exo.addListener(object:Player.Listener{
                    override fun onPlayerError(error:PlaybackException){
                        if(player!==exo)return
                        var cause:Throwable?=error
                        var httpStatus:Int?=null
                        while(cause!=null){
                            if(cause is HttpDataSource.InvalidResponseCodeException){
                                httpStatus=cause.responseCode
                                break
                            }
                            cause=cause.cause
                        }
                        val retryable=httpStatus in listOf(429,500,502,503,504) ||
                            error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                            error.errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                        if(retryable && attempt<2){
                            val delay=if(attempt==0)2000L else 5000L
                            attempt++
                            val retry=Runnable {
                                playbackRetry=null
                                if(player===exo && playing?.id==item.id){
                                    exo.prepare()
                                    exo.playWhenReady=true
                                }
                            }
                            cancelPlaybackRetry()
                            playbackRetry=retry
                            uiHandler.postDelayed(retry,delay)
                            Toast.makeText(activity,loc("Bağlantı kesildi; yeniden deneniyor (","Connection interrupted; retrying (")+
                                "$attempt/2)",Toast.LENGTH_SHORT).show()
                        }else{
                            val reason=when(httpStatus){
                                401,403->loc("Yayın erişimi reddedildi","Stream access denied")
                                404->loc("Yayın adresi bulunamadı","Stream URL not found")
                                429->loc("Sunucu istek sınırına ulaştı","Server rate limit")
                                500,502,503,504->loc("Yayın sunucusu yanıt veremiyor","Stream server unavailable")
                                else->error.errorCodeName
                            }
                            val status=httpStatus?.let{" (HTTP $it)"}?:""
                            Toast.makeText(activity,
                                loc("Oynatma hatası: ","Playback error: ")+reason+status,
                                Toast.LENGTH_LONG).show()
                        }
                    }
                })
                exo.addListener(object:Player.Listener {
                    override fun onTracksChanged(tracks:Tracks) { if(!manualTrackChoice)applyLanguagePreferences(exo,tracks) }
                    override fun onIsPlayingChanged(isPlaying:Boolean){
                        if(!isPlaying)saveCurrentPosition()
                    }
                    override fun onPlaybackStateChanged(state:Int) {
                        if(player!==exo)return
                        if(state==Player.STATE_READY) {
                            attempt=0
                            cancelPlaybackRetry()
                        }
                        if(state==Player.STATE_READY && pendingResumePosition>0L){
                            val resume=pendingResumePosition
                            pendingResumePosition=0L
                            exo.seekTo(resume)
                        }
                        if(state==Player.STATE_ENDED && playing?.id==item.id) {
                            watchLibrary.markFinished(playParentType,playParentId)
                            playParentId=""
                            if(item.type=="episode" && episodeIndex+1<episodeQueue.size)playAdjacentEpisode(1)
                            else if(item.type=="episode"||item.type=="vod")fullscreen?.dismiss()
                        }
                    }
                })
                exo.setMediaItem(MediaItem.fromUri(IptvData.streamUrl(server,user,pass,item)))
                exo.prepare();exo.playWhenReady=true
            }
            if(fullscreen!=null)fullscreenView?.player=player
            else preview?.player=player
        }catch(e:Exception){Toast.makeText(activity,e.message,Toast.LENGTH_LONG).show()}
    }

    private fun playAdjacentEpisode(delta:Int) {
        val next=episodeIndex+delta
        if(next<0||next>=episodeQueue.size) {
            Toast.makeText(activity,loc("Bu sezonda başka bölüm yok.","No more episodes in this season."),Toast.LENGTH_SHORT).show()
            return
        }
        episodeIndex=next
        play(episodeQueue[next])
        fullscreenView?.player=player
    }

    private fun applyLanguagePreferences(exo:ExoPlayer,tracks:Tracks=exo.currentTracks) {
        val hasTurkishAudio=tracks.groups.any { g->
            g.type==C.TRACK_TYPE_AUDIO && (0 until g.length).any{i->
                g.isTrackSupported(i) && g.getTrackFormat(i).language?.lowercase()?.startsWith("tr")==true
            }
        }
        val subtitle=if(subtitlePreference=="auto") {
            if(hasTurkishAudio)"off" else "tr"
        } else subtitlePreference
        val builder=exo.trackSelectionParameters.buildUpon()
            .setPreferredAudioLanguage(if(audioPreference=="auto"||audioPreference=="custom")"tr" else audioPreference)
        if(subtitle=="off")builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true)
        else builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false).setPreferredTextLanguage(subtitle)
        exo.trackSelectionParameters=builder.build()
    }
    private fun overlayMenu(title:String,options:List<Pair<String,Boolean>>,
                            selected:(Int)->Unit,onClose:()->Unit={}) {
        val dlg=Dialog(activity)
        val panel=col(12).apply{
            background=bg(0xEC170F28.toInt(),18f)
        }
        panel.addView(label(title,21f,true,0xFFD8B4FE.toInt()))
        space(panel,9)
        options.forEachIndexed{index,choice->
            val line=row().apply{
                background=GradientDrawable().apply{
                    setColor(if(choice.second)0xFF542579.toInt() else 0xDD291B39.toInt())
                    cornerRadius=dp(10).toFloat()
                    setStroke(dp(if(choice.second)2 else 1),
                        if(choice.second)0xFFE6BFFF.toInt() else 0xFF59406E.toInt())
                }
                setPadding(dp(13),dp(5),dp(13),dp(5))
                isFocusable=true
                isClickable=true
            }
            line.addView(label(choice.first,15f,choice.second),
                LinearLayout.LayoutParams(0,dp(45),1f))
            if(choice.second)line.addView(label("✓",21f,true,0xFFE6BFFF.toInt()))
            line.setOnClickListener{selected(index);dlg.dismiss()}
            panel.addView(line)
            space(panel,6)
        }
        panel.addView(button(loc("Kapat","Close")){dlg.dismiss()},
            LinearLayout.LayoutParams(-1,dp(43)))
        dlg.setContentView(panel)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.setOnDismissListener{onClose()}
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.window?.setLayout(dp(520).coerceAtMost(activity.resources.displayMetrics.widthPixels-dp(32)),-2)
    }

    private fun quickSubtitleDialog(after:()->Unit){
        val dlg=Dialog(activity)
        val panel=col(9).apply{background=bg(0xF01C1132.toInt(),16f)}
        panel.addView(label(loc("ALTYAZI HIZLI AYARLAR","QUICK SUBTITLE SETTINGS"),
            19f,true,0xFFE6C2FF.toInt()))
        panel.addView(label(loc("Değişiklikler videoyu durdurmadan uygulanır.",
            "Changes apply without pausing playback."),12f,false,SOFT))
        space(panel,6)
        val example=label(loc("Altyazı önizlemesi","Subtitle preview"),19f,true).apply{
            gravity=Gravity.CENTER
            background=bg(0xD4000000.toInt(),8f)
        }
        panel.addView(example,LinearLayout.LayoutParams(-1,dp(56)))
        var chosenColor=playbackSubtitleColor?:subtitles.foreground
        var chosenSize=playbackSubtitleSize?:subtitles.size
        fun update(){
            example.setTextColor(chosenColor)
            example.textSize=listOf(14f,19f,25f,31f)[chosenSize]
            playbackSubtitleColor=chosenColor
            playbackSubtitleSize=chosenSize
            applyPlaybackSubtitles()
        }
        panel.addView(label(loc("Yazı Rengi","Text Color"),15f,true))
        val palette=row()
        val colors=listOf(Color.WHITE,Color.YELLOW,0xFF70E58B.toInt(),
            0xFF73BDFF.toInt(),0xFFE7A2FF.toInt())
        for(color in colors){
            palette.addView(button("●",chosenColor==color){
                chosenColor=color;update()
            }.apply{setTextColor(color)},LinearLayout.LayoutParams(0,dp(46),1f).apply{
                leftMargin=dp(3)
            })
        }
        panel.addView(palette)
        space(panel,4)
        panel.addView(label(loc("Yazı Boyutu","Text Size"),15f,true))
        val sizes=row()
        listOf(loc("Küçük","Small"),loc("Normal","Normal"),
            loc("Büyük","Large"),loc("Çok Büyük","XL")).forEachIndexed{index,title->
            sizes.addView(button(title,chosenSize==index){
                chosenSize=index;update()
            },LinearLayout.LayoutParams(0,dp(46),1f).apply{leftMargin=dp(3)})
        }
        panel.addView(sizes)
        space(panel,4)
        val actions=row()
        actions.addView(button(loc("Bu Video İçin","This Video"),true){
            update();dlg.dismiss()
        },LinearLayout.LayoutParams(0,dp(48),1f))
        actions.addView(button(loc("Varsayılan Kaydet","Save Default"),true){
            subtitles.foreground=chosenColor
            subtitles.size=chosenSize
            playbackSubtitleColor=null
            playbackSubtitleSize=null
            applyPlaybackSubtitles()
            dlg.dismiss()
            Toast.makeText(activity,loc("Varsayılan altyazı kaydedildi",
                "Default subtitle style saved"),Toast.LENGTH_SHORT).show()
        },LinearLayout.LayoutParams(0,dp(48),1f).apply{leftMargin=dp(5)})
        panel.addView(actions)
        panel.addView(button(loc("Kapat","Close")){dlg.dismiss()},
            LinearLayout.LayoutParams(-1,dp(40)))
        update()
        dlg.setContentView(panel)
        dlg.setOnDismissListener{after()}
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.window?.setLayout(dp(560).coerceAtMost(activity.resources.displayMetrics.widthPixels-dp(28)),-2)
    }

    private fun soundSubtitleMenu(after:()->Unit) {
        val exo=player?:return
        val dlg=Dialog(activity)
        val panel=col(12).apply{background=bg(0xED170F28.toInt(),17f)}
        panel.addView(label(loc("SES VE ALTYAZI","AUDIO & SUBTITLES"),21f,true,
            0xFFDDB4FF.toInt()))
        space(panel,10)
        val columns=row()
        val audioColumn=col(5).apply{background=bg(0x992C173F.toInt(),12f)}
        val subtitleColumn=col(5).apply{background=bg(0x992C173F.toInt(),12f)}
        for(content in listOf(audioColumn,subtitleColumn)){
            val scroller=ScrollView(activity).apply{isVerticalScrollBarEnabled=false}
            scroller.addView(content)
            columns.addView(scroller,LinearLayout.LayoutParams(0,-1,1f).apply{
                leftMargin=dp(4);rightMargin=dp(4)
            })
        }
        panel.addView(columns,LinearLayout.LayoutParams(-1,0,1f))
        fun render() {
            audioColumn.removeAllViews()
            subtitleColumn.removeAllViews()
            fun header(content:LinearLayout,text:String) {
                content.addView(label(text,17f,true,0xFFD9A6FF.toInt()),
                    LinearLayout.LayoutParams(-1,dp(36)))
            }
            fun option(content:LinearLayout,title:String,selected:Boolean,choose:()->Unit) {
                val line=row().apply{
                    setPadding(dp(13),dp(4),dp(13),dp(4))
                    background=GradientDrawable().apply{
                        setColor(if(selected)0xFF572675.toInt() else 0xC92B1B3D.toInt())
                        cornerRadius=dp(9).toFloat()
                        setStroke(dp(if(selected)2 else 1),
                            if(selected)0xFFECBFFF.toInt() else 0xFF634779.toInt())
                    }
                    isFocusable=true
                    setOnFocusChangeListener{view,focus->
                        view.alpha=if(focus||selected)1f else .86f
                    }
                    setOnClickListener { choose();render() }
                }
                line.addView(label(title,14f,selected),
                    LinearLayout.LayoutParams(0,dp(39),1f))
                if(selected)line.addView(label("✓",19f,true,0xFFECC8FF.toInt()))
                content.addView(line,LinearLayout.LayoutParams(-1,dp(47)))
                space(content,5)
            }
            val tracks=exo.currentTracks
            val params=exo.trackSelectionParameters
            header(audioColumn,loc("SES","AUDIO"))
            val hasAudioOverride=params.overrides.values.any{
                it.mediaTrackGroup.type==C.TRACK_TYPE_AUDIO
            }
            option(audioColumn,loc("Otomatik / Türkçe Öncelikli","Auto / Turkish Priority"),
                !hasAudioOverride){
                manualTrackChoice=true
                exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                    .setPreferredAudioLanguage("tr").build()
            }
            for(group in tracks.groups) {
                if(group.type!=C.TRACK_TYPE_AUDIO)continue
                for(i in 0 until group.length) {
                    if(!group.isTrackSupported(i))continue
                    val format=group.getTrackFormat(i)
                    val name=format.label?.takeIf{it.isNotBlank()}?:
                        when(format.language?.lowercase()?.take(2)){
                            "tr"->"Türkçe";"en"->"English"
                            else->format.language?:("Ses "+(i+1))
                        }
                    val selected=group.isTrackSelected(i)
                    val override=TrackSelectionOverride(group.mediaTrackGroup,listOf(i))
                    option(audioColumn,name,selected){
                        manualTrackChoice=true
                        exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
                            .setOverrideForType(override).build()
                    }
                }
            }
            header(subtitleColumn,loc("ALTYAZI","SUBTITLES"))
            val disabled=params.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            option(subtitleColumn,loc("Kapalı","Off"),disabled){
                manualTrackChoice=true
                exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,true).build()
            }
            for(group in tracks.groups) {
                if(group.type!=C.TRACK_TYPE_TEXT)continue
                for(i in 0 until group.length) {
                    if(!group.isTrackSupported(i))continue
                    val format=group.getTrackFormat(i)
                    val name=format.label?.takeIf{it.isNotBlank()}?:
                        when(format.language?.lowercase()?.take(2)){
                            "tr"->"Türkçe";"en"->"English"
                            else->format.language?:("Altyazı "+(i+1))
                        }
                    val selected=!disabled&&group.isTrackSelected(i)
                    val override=TrackSelectionOverride(group.mediaTrackGroup,listOf(i))
                    option(subtitleColumn,name,selected){
                        manualTrackChoice=true
                        exo.trackSelectionParameters=exo.trackSelectionParameters.buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT,false)
                            .setOverrideForType(override).build()
                    }
                }
            }
        }
        render()
        panel.addView(button(loc("Altyazı Stili","Subtitle Style"),true){
            dlg.dismiss()
            quickSubtitleDialog(after)
        },LinearLayout.LayoutParams(-1,dp(44)))
        panel.addView(button(loc("KAPAT","CLOSE")){dlg.dismiss()},
            LinearLayout.LayoutParams(-1,dp(43)))
        dlg.setContentView(panel)
        dlg.setOnDismissListener{after()}
        dlg.show()
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val metrics=activity.resources.displayMetrics
        dlg.window?.setLayout(kotlin.math.min(dp(740),metrics.widthPixels-dp(30)),
            kotlin.math.min(dp(430),metrics.heightPixels-dp(50)))
    }

    private fun formatMenu(video:PlayerView,after:()->Unit) {
        val opts=listOf(
            Triple("fit",loc("Ekrana Sığdır","Fit Screen"),"Orijinal oran"),
            Triple("zoom",loc("Ekranı Doldur","Fill Screen"),"Kenarlar kırpılabilir"),
            Triple("stretch",loc("Esnet","Stretch"),"Oran değişebilir"),
            Triple("16:9","16:9","Geniş ekran"),
            Triple("4:3","4:3","Klasik ekran")
        )
        overlayMenu(loc("Ekran Formatı","Video Aspect Ratio"),
            opts.map{(key,name,_)->name to (currentVideoFormat==key)},
            {index->
                currentVideoFormat=opts[index].first
                applyVideoFormat(video)
            },{after()})
    }

    private fun applyVideoFormat(video:PlayerView) {
        video.resizeMode=when(currentVideoFormat){
            "zoom"->AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            "stretch"->AspectRatioFrameLayout.RESIZE_MODE_FILL
            else->AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
        val lp=video.layoutParams as? FrameLayout.LayoutParams ?:return
        if(currentVideoFormat=="16:9"||currentVideoFormat=="4:3"){
            val screen=activity.resources.displayMetrics
            val target=if(currentVideoFormat=="16:9")16f/9f else 4f/3f
            val width=screen.widthPixels
            val height=screen.heightPixels
            val desiredWidth=kotlin.math.min(width,(height*target).toInt())
            val desiredHeight=kotlin.math.min(height,(width/target).toInt())
            lp.width=desiredWidth
            lp.height=desiredHeight
            lp.gravity=Gravity.CENTER
        }else{
            lp.width=-1
            lp.height=-1
            lp.gravity=Gravity.CENTER
        }
        video.layoutParams=lp
    }

    private fun fullScreen() {
        val exo=player?:return
        if(fullscreen!=null)return
        val previousPreview=preview
        val type=playing?.type ?: "live"
        val live=type=="live"
        val dialog=Dialog(activity,android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame=FrameLayout(activity).apply{setBackgroundColor(Color.BLACK)}
        val video=PlayerView(activity).apply{useController=false}
        subtitles.apply(video,playbackSubtitleColor,playbackSubtitleSize)
        applyVideoFormat(video)
        fullscreenView=video
        frame.addView(video,FrameLayout.LayoutParams(-1,-1))
        // Transparent touch target sits above the SurfaceView and below controls.
        val fullscreenTapLayer=View(activity).apply{
            isClickable=true
            setBackgroundColor(Color.TRANSPARENT)
        }
        frame.addView(fullscreenTapLayer,FrameLayout.LayoutParams(-1,-1))
        val overlay=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        frame.addView(overlay,FrameLayout.LayoutParams(-1,-1))
        var reveal:()->Unit={}
        var syncFullscreenPause:()->Unit={}
        val fullscreenPause=button("⏸") {
            player?.let { exo ->
                if(exo.playWhenReady)exo.pause() else exo.play()
            }
            syncFullscreenPause()
            reveal()
        }.apply {
            alpha=0.60f
            contentDescription=loc("Oynat veya duraklat","Play or pause")
            background=bg(0xC5221438.toInt(),36f)
        }
        syncFullscreenPause={
            fullscreenPause.text=if(player?.playWhenReady==false)"▶" else "⏸"
            fullscreenPause.contentDescription=if(player?.playWhenReady==false)
                loc("Oynat","Play") else loc("Duraklat","Pause")
        }
        fullscreenPause.setOnHoverListener { _,event ->
            if(event.actionMasked==MotionEvent.ACTION_HOVER_ENTER ||
                event.actionMasked==MotionEvent.ACTION_HOVER_MOVE)reveal()
            false
        }
        fullscreenTapLayer.setOnHoverListener { _,event ->
            if(event.actionMasked==MotionEvent.ACTION_HOVER_ENTER ||
                event.actionMasked==MotionEvent.ACTION_HOVER_MOVE)reveal()
            false
        }
        syncFullscreenPause()
        var closeFullscreen:()->Unit={dialog.dismiss()}
        val top=row().apply{
            setPadding(dp(12),dp(5),dp(12),dp(5))
            setBackgroundColor(0xBA090611.toInt())
        }
        val name=label(playing?.name ?: "",17f,true)
        top.addView(name,LinearLayout.LayoutParams(0,dp(52),1f))
        top.addView(button("▣ "+loc("Format","Aspect")){
            reveal()
            formatMenu(video){reveal()}
        },LinearLayout.LayoutParams(dp(105),dp(50)))
        top.addView(button("⚙ "+loc("Ses / Altyazı","Audio / Subtitles")){
            reveal()
            soundSubtitleMenu{reveal()}
        },LinearLayout.LayoutParams(dp(160),dp(50)))
        top.addView(button("↶ "+loc("Geri","Back")){closeFullscreen()},
            LinearLayout.LayoutParams(dp(92),dp(50)))
        overlay.addView(top)
        val centerControls=FrameLayout(activity)
        centerControls.addView(fullscreenPause,
            FrameLayout.LayoutParams(dp(74),dp(68),Gravity.CENTER))
        overlay.addView(centerControls,LinearLayout.LayoutParams(-1,0,1f))
        val bottom=col(5).apply{setBackgroundColor(0xBA090611.toInt())}
        if(!live){
            val seek=SeekBar(activity).apply{max=1000}
            bottom.addView(seek,LinearLayout.LayoutParams(-1,dp(40)))
            val time=row()
            val elapsed=label("00:00",12f)
            val durationLabel=label("--:--",12f,false,SOFT).apply{gravity=Gravity.RIGHT}
            time.addView(elapsed,LinearLayout.LayoutParams(0,dp(22),1f))
            time.addView(durationLabel,LinearLayout.LayoutParams(0,dp(22),1f))
            bottom.addView(time)
            var dragging=false
            seek.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(s:SeekBar?,p:Int,fromUser:Boolean){
                    if(fromUser){
                        val duration=player?.duration?:0L
                        if(duration>0)elapsed.text=formatMs(duration*p/1000)
                        reveal()
                    }
                }
                override fun onStartTrackingTouch(s:SeekBar?){dragging=true;reveal()}
                override fun onStopTrackingTouch(s:SeekBar?){
                    val d=player?.duration?:0L
                    if(d>0)player?.seekTo(d*seek.progress/1000)
                    dragging=false;reveal()
                }
            })
            val task=object:Runnable{
                override fun run(){
                    if(fullscreen!=dialog)return
                    val p=player
                    if(p!=null && p.isPlaying && SystemClock.elapsedRealtime()-lastResumeSave>5000L){
                        saveCurrentPosition()
                        lastResumeSave=SystemClock.elapsedRealtime()
                    }
                    val d=p?.duration?:0L
                    seek.isEnabled=d>0
                    if(d>0 && !dragging)seek.progress=(1000L*(p?.currentPosition?:0L)/d).toInt().coerceIn(0,1000)
                    if(!dragging)elapsed.text=formatMs(p?.currentPosition?:0L)
                    durationLabel.text=if(d>0)formatMs(d) else "--:--"
                    name.text=playing?.name ?: ""
                    uiHandler.postDelayed(this,450)
                }
            }
            ticker=task
            uiHandler.post(task)
        }
        val controls=row().apply{gravity=Gravity.CENTER}
        if(live){
            controls.addView(button("❮ "+loc("Önceki","Previous")){
                changeLive(-1);name.text=playing?.name?:"";syncFullscreenPause();reveal()
            },
                LinearLayout.LayoutParams(0,dp(52),1f))
            controls.addView(button(loc("Sonraki","Next")+" ❯"){
                changeLive(1);name.text=playing?.name?:"";syncFullscreenPause();reveal()
            },
                LinearLayout.LayoutParams(0,dp(52),1f))
        }else{
            if(type=="episode")controls.addView(button("⏮"){playAdjacentEpisode(-1);reveal()},
                LinearLayout.LayoutParams(0,dp(52),1f))
            controls.addView(button("-30"){player?.let{it.seekTo((it.currentPosition-30000L).coerceAtLeast(0L))};reveal()},
                LinearLayout.LayoutParams(0,dp(52),1f))
            controls.addView(button("⏯"){player?.let{it.playWhenReady=!it.playWhenReady};syncFullscreenPause();reveal()},
                LinearLayout.LayoutParams(0,dp(52),1f))
            controls.addView(button("+30"){player?.let{it.seekTo((it.currentPosition+30000L).coerceAtMost(it.duration.takeIf{d->d>0}?:Long.MAX_VALUE))};reveal()},
                LinearLayout.LayoutParams(0,dp(52),1f))
            if(type=="episode")controls.addView(button("⏭"){playAdjacentEpisode(1);reveal()},
                LinearLayout.LayoutParams(0,dp(52),1f))
        }
        bottom.addView(controls)
        overlay.addView(bottom)
        var hide:Runnable?=null
        fun show(){
            overlay.visibility=View.VISIBLE
            hide?.let{uiHandler.removeCallbacks(it)}
            hide=Runnable{overlay.visibility=View.GONE}
            uiHandler.postDelayed(hide!!,5000)
        }
        reveal={show()}
        var transferred=false
        fun transferToPreview(){
            if(!live || transferred)return
            val active=playing
            if(active!=null && active.type=="live" && currentSection=="live"){
                refreshLivePreview?.invoke(active)
            }
            val target=preview
            val current=player
            if(target!=null && current!=null){
                PlayerView.switchTargetView(current,video,target)
                transferred=true
            }
        }
        // Move the video surface while both views are still attached.
        closeFullscreen={
            transferToPreview()
            dialog.dismiss()
        }
        var lastFullscreenTap=0L
        fun handleFullscreenTouch(event:MotionEvent):Boolean {
            when(event.actionMasked){
                MotionEvent.ACTION_DOWN -> show()
                MotionEvent.ACTION_UP -> {
                    val now=SystemClock.uptimeMillis()
                    if(now-lastFullscreenTap in 1L..330L){
                        lastFullscreenTap=0L
                        closeFullscreen()
                    }else{
                        lastFullscreenTap=now
                        show()
                    }
                }
                MotionEvent.ACTION_MOVE -> show()
            }
            return true
        }
        fullscreenTapLayer.setOnTouchListener{_,event->handleFullscreenTouch(event)}
        video.setOnTouchListener{_,event->handleFullscreenTouch(event)}
        dialog.setOnKeyListener{_,key,event->
            if(event.action==KeyEvent.ACTION_DOWN){
                val hidden=overlay.visibility!=View.VISIBLE
                show()
                if(key==KeyEvent.KEYCODE_BACK){closeFullscreen();true}
                else hidden
            }else false
        }
        dialog.setContentView(frame)
        dialog.setOnDismissListener{
            hide?.let{uiHandler.removeCallbacks(it)}
            ticker?.let{uiHandler.removeCallbacks(it)}
            ticker=null
            saveCurrentPosition()
            if(live){
                // System Back may dismiss the dialog without our click handler.
                transferToPreview()
                if(!transferred)video.player=null
            }else {
                cancelPlaybackRetry()
                video.player=null
                player?.release();player=null;playing=null;playParentId=""
            }
            fullscreenView=null
            fullscreen=null
        }
        fullscreen=dialog
        dialog.show()
        // A fullscreen Dialog has its own Window; hide system navigation there too.
        dialog.window?.let { win ->
            @Suppress("DEPRECATION")
            win.decorView.systemUiVisibility=(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            if(android.os.Build.VERSION.SDK_INT>=30){
                win.insetsController?.let { controller ->
                    controller.systemBarsBehavior=
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(android.view.WindowInsets.Type.statusBars() or
                        android.view.WindowInsets.Type.navigationBars())
                }
            }
        }
        PlayerView.switchTargetView(exo,previousPreview,video)
        show()
    }
    private fun changeLive(delta:Int){
        val current=playing?:return
        val index=activeLiveChannels.indexOfFirst{it.id==current.id}
        if(index<0||activeLiveChannels.isEmpty())return
        play(activeLiveChannels[(index+delta+activeLiveChannels.size)%activeLiveChannels.size])
    }
    private fun formatMs(ms:Long):String{
        val s=ms.coerceAtLeast(0L)/1000
        return String.format(Locale.getDefault(),"%02d:%02d:%02d",s/3600,(s/60)%60,s%60)
    }
    private fun settingsShell(section:String):Pair<LinearLayout,LinearLayout>{
        currentSection=if(section=="speed")"speed" else "settings"
        val root=col(12).apply{applySharedBackdrop(this)}
        root.addView(brandedTop())
        val layout=row()
        root.addView(layout,LinearLayout.LayoutParams(-1,0,1f))
        val side=col(6).apply{background=bg(0xBD190C2C.toInt())}
        val menu=listOf(
            loc("Genel Ayarlar","General Settings"),
            loc("Oynatma Ayarları","Playback Settings"),
            loc("İçerik Yönetimi","Content Management"),
            loc("Liste Güncelle","Refresh Playlists"),
            loc("İnternet Hız Testi","Internet Speed Test"),
            loc("Hakkında","About")
        )
        menu.forEachIndexed{index,title->
            val chosen=(section=="speed"&&index==4)||
                (section=="general"&&index==0)||(section=="playback"&&index==1)||
                (section=="lists"&&index==2)||(section=="content"&&index==2)||
                (section=="about"&&index==5)
            val option=button(title,chosen){
                when(index){
                    0->settings()
                    1->settingsPage("playback")
                    2->contentManagement()
                    3->refresh()
                    4->networkTest()
                    5->settingsPage("about")
                }
            }
            side.addView(option,LinearLayout.LayoutParams(-1,dp(73)).apply{
                topMargin=dp(4);bottomMargin=dp(4)
            })
        }
        layout.addView(side,LinearLayout.LayoutParams(0,-1,0.26f))
        val right=col(9).apply{background=bg(0x8C130E20.toInt())}
        layout.addView(right,LinearLayout.LayoutParams(0,-1,0.74f).apply{leftMargin=dp(12)})
        return root to right
    }

    private fun pinPrompt(create:Boolean=false,onGranted:()->Unit){
        val entry=EditText(activity).apply{
            hint=if(create)loc("4–6 haneli yeni PIN","New 4–6 digit PIN")
                else loc("Koruma PIN'i","Protection PIN")
            inputType=android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters=arrayOf(android.text.InputFilter.LengthFilter(6))
            setSingleLine(true)
            setPadding(dp(23),dp(15),dp(23),dp(15))
        }
        AlertDialog.Builder(activity)
            .setTitle(if(create)loc("PIN oluştur","Create PIN")
                else loc("PIN ile kilidi aç","Unlock with PIN"))
            .setView(entry)
            .setNegativeButton(loc("Vazgeç","Cancel"),null)
            .setPositiveButton(loc("Onayla","Confirm")){_,_->
                val pin=entry.text.toString()
                val ok=if(create)this@ProExperience.visibility.setPin(pin) else this@ProExperience.visibility.unlock(pin)
                if(ok){if(create)Toast.makeText(activity,
                    loc("PIN oluşturuldu","PIN saved"),Toast.LENGTH_SHORT).show();onGranted()}
                else Toast.makeText(activity,loc("Geçersiz PIN","Invalid PIN"),Toast.LENGTH_SHORT).show()
            }.show()
    }

    private var contentManageScrollY=0
    private val contentManageSelected=mutableSetOf<Pair<String,String>>()
    private fun contentManagement(){
        val (root,right)=settingsShell("content")
        val header=col(5).apply{background=bg(0xE322103A.toInt(),12f)}
        right.addView(header,LinearLayout.LayoutParams(-1,-2))
        header.addView(label(loc("İÇERİK YÖNETİMİ","CONTENT MANAGEMENT"),
            19f,true,0xFFDDB4FF.toInt()))
        val selectionLabel=label("",13f,true,0xFFD9AEFF.toInt())
        fun updateSelection(){
            selectionLabel.text=loc("${contentManageSelected.size} kategori seçili",
                "${contentManageSelected.size} categories selected")
        }
        updateSelection()
        header.addView(selectionLabel)
        fun perform(locked:Boolean,enabled:Boolean){
            if(contentManageSelected.isEmpty())return
            val operation={
                for(type in listOf("live","vod","series")){
                    val ids=contentManageSelected.filter{it.first==type}.mapTo(HashSet()){it.second}
                    this@ProExperience.visibility.setCategories(type,ids,locked,enabled)
                }
                invalidateHomeCounts()
                contentManageSelected.clear()
                contentManagement()
            }
            if(locked && !this@ProExperience.visibility.hasPin())pinPrompt(true){operation()}
            else if(locked && !this@ProExperience.visibility.unlocked())pinPrompt{operation()}
            else operation()
        }
        val controls=row()
        for((title,locked,enabled) in listOf(
            Triple(loc("Gizle","Hide"),false,true),
            Triple(loc("Kilitle","Lock"),true,true),
            Triple(loc("Göster","Show"),false,false),
            Triple(loc("Kilidi Aç","Unlock"),true,false)
        )){
            controls.addView(button(title){perform(locked,enabled)},
                LinearLayout.LayoutParams(0,dp(46),1f).apply{leftMargin=dp(3)})
        }
        header.addView(controls)
        val tools=row()
        tools.addView(button(loc("Seçimi Temizle","Clear Selection")){
            contentManageSelected.clear();contentManagement()
        },LinearLayout.LayoutParams(0,dp(39),1f))
        tools.addView(button(if(this@ProExperience.visibility.unlocked())
            loc("PIN Kilitle","Lock PIN") else loc("PIN Aç","Unlock PIN")){
            if(this@ProExperience.visibility.unlocked()){
                this@ProExperience.visibility.lock();contentManagement()
            }else if(!this@ProExperience.visibility.hasPin()){
                pinPrompt(true){contentManagement()}
            }else pinPrompt{contentManagement()}
        },LinearLayout.LayoutParams(0,dp(39),1f).apply{leftMargin=dp(5)})
        header.addView(tools)
        val scroll=ScrollView(activity).apply{
            isVerticalScrollBarEnabled=true
            viewTreeObserver.addOnScrollChangedListener{contentManageScrollY=scrollY}
        }
        val body=col(7)
        scroll.addView(body)
        right.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        val adultControl=CheckBox(activity).apply{
            text=loc("XX / 18+ otomatik koruma","Auto-protect XX / 18+")
            setTextColor(WHITE)
            isChecked=this@ProExperience.visibility.autoDetect()
            setOnCheckedChangeListener{view,checked->
                if(this@ProExperience.visibility.hasPin() &&
                    !this@ProExperience.visibility.unlocked()){
                    view.setOnCheckedChangeListener(null)
                    view.isChecked=!checked
                    pinPrompt{contentManagement()}
                } else{
                    this@ProExperience.visibility.setAutoDetect(checked)
                    invalidateHomeCounts()
                    contentManagement()
                }
            }
        }
        body.addView(adultControl)
        for(type in listOf("live","vod","series")){
            val name=when(type){
                "live"->loc("CANLI KANALLAR","LIVE CHANNELS")
                "vod"->loc("FİLMLER","MOVIES")
                else->loc("DİZİLER","SERIES")
            }
            body.addView(label(name,17f,true,0xFFDDB4FF.toInt()))
            val categories=(cache[type]?.categories ?: emptyList()).filter{
                !this@ProExperience.visibility.isAdult(it.name) ||
                    this@ProExperience.visibility.unlocked()
            }
            val selectAll=CheckBox(activity).apply{
                text=loc("Bu bölümde tümünü seç","Select all in this section")
                setTextColor(0xFFD8B5FF.toInt())
                isChecked=categories.isNotEmpty()&&categories.all{
                    (type to it.id) in contentManageSelected
                }
                setOnCheckedChangeListener{_,checked->
                    for(cat in categories){
                        if(checked)contentManageSelected.add(type to cat.id)
                        else contentManageSelected.remove(type to cat.id)
                    }
                    updateSelection()
                    contentManageScrollY=scroll.scrollY
                    contentManagement()
                }
            }
            body.addView(selectAll)
            for(cat in categories){
                val hidden=this@ProExperience.visibility.isHidden(type,cat.id)
                val locked=this@ProExperience.visibility.isLocked(type,cat.id)
                val line=row().apply{
                    background=bg(when{
                        hidden&&locked->0xB04B2842.toInt()
                        hidden->0xA83A3447.toInt()
                        locked->0xB0553623.toInt()
                        else->0x86221A35.toInt()
                    },8f)
                }
                val selection=CheckBox(activity).apply{
                    isChecked=(type to cat.id) in contentManageSelected
                    setOnCheckedChangeListener{_,checked->
                        if(checked)contentManageSelected.add(type to cat.id)
                        else contentManageSelected.remove(type to cat.id)
                        updateSelection()
                    }
                }
                line.addView(selection,LinearLayout.LayoutParams(dp(49),dp(46)))
                val title=label(cat.name+"  ›",13f,true).apply{
                    isClickable=true;isFocusable=true
                    setOnClickListener{contentItems(type,cat.id,cat.name)}
                }
                line.addView(title,LinearLayout.LayoutParams(0,dp(46),1f))
                if(hidden)line.addView(label(loc("GİZLİ","HIDDEN"),11f,true,
                    0xFFBAB3CC.toInt()))
                if(locked)line.addView(label(loc(" KİLİTLİ"," LOCKED"),11f,true,
                    0xFFFFC677.toInt()))
                body.addView(line,LinearLayout.LayoutParams(-1,dp(48)))
                space(body,3)
            }
            space(body,7)
        }
        activity.setContentView(root)
        scroll.post{scroll.scrollTo(0,contentManageScrollY)}
    }

    private fun contentItems(type:String,category:String,categoryTitle:String){
        val (root,right)=settingsShell("content")
        val body=col(8)
        right.addView(body,LinearLayout.LayoutParams(-1,-1))
        val nav=row()
        nav.addView(label(categoryTitle,20f,true,0xFFDDB4FF.toInt()),
            LinearLayout.LayoutParams(0,dp(45),1f))
        nav.addView(button(loc("Geri","Back")){contentManagement()},
            LinearLayout.LayoutParams(dp(100),dp(44)))
        body.addView(nav)
        val query=EditText(activity).apply{
            hint=loc("Kanal / film / dizi ara","Search channel / movie / series")
            setTextColor(WHITE);setHintTextColor(SOFT);setSingleLine(true)
        }
        body.addView(query,LinearLayout.LayoutParams(-1,dp(44)))
        val chosen=mutableSetOf<String>()
        val status=label("",13f,true,0xFFDDB4FF.toInt())
        fun updateStatus(){
            status.text=loc("${chosen.size} içerik seçildi","${chosen.size} items selected")
        }
        updateStatus()
        val all=(cache[type]?.items ?: emptyList()).filter{it.category==category}
        var display=all
        val toolbar=row()
        val allBox=CheckBox(activity).apply{
            text=loc("Tümünü Seç","Select All")
            setTextColor(WHITE)
        }
        toolbar.addView(allBox,LinearLayout.LayoutParams(0,dp(45),1f))
        toolbar.addView(status,LinearLayout.LayoutParams(0,dp(45),1f))
        body.addView(toolbar)
        val list=ListView(activity).apply{
            dividerHeight=dp(2)
            setBackgroundColor(SURFACE)
            isFastScrollEnabled=true
        }
        // List is attached below the fixed action bar; only it scrolls.
        lateinit var adapter:android.widget.BaseAdapter
        fun refreshList(){
            val pos=list.firstVisiblePosition
            val top=list.getChildAt(0)?.top?:0
            adapter.notifyDataSetChanged()
            list.setSelectionFromTop(pos,top)
            updateStatus()
            allBox.setOnCheckedChangeListener(null)
            allBox.isChecked=display.isNotEmpty()&&display.all{it.id in chosen}
            allBox.setOnCheckedChangeListener{_,checked->
                if(checked)chosen.addAll(display.map{it.id})
                else chosen.removeAll(display.map{it.id}.toSet())
                refreshList()
            }
        }
        adapter=object:android.widget.BaseAdapter(){
            override fun getCount()=display.size
            override fun getItem(position:Int):Any=display[position]
            override fun getItemId(position:Int)=position.toLong()
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
                val item=display[position]
                val line=row().apply{setPadding(dp(7),dp(3),dp(7),dp(3))}
                val box=CheckBox(activity).apply{
                    isChecked=item.id in chosen
                    setOnCheckedChangeListener{_,yes->
                        if(yes)chosen.add(item.id) else chosen.remove(item.id)
                        updateStatus()
                        allBox.setOnCheckedChangeListener(null)
                        allBox.isChecked=display.isNotEmpty()&&display.all{it.id in chosen}
                        allBox.setOnCheckedChangeListener{_,checked->
                            if(checked)chosen.addAll(display.map{it.id})
                            else chosen.removeAll(display.map{it.id}.toSet())
                            refreshList()
                        }
                    }
                }
                line.addView(box,LinearLayout.LayoutParams(dp(52),dp(48)))
                val hidden=this@ProExperience.visibility.isItemHidden(type,item.id)
                val locked=this@ProExperience.visibility.isItemLocked(type,item.id)
                line.background=bg(when{
                    hidden&&locked->0xB04B2842.toInt()
                    hidden->0xA8383446.toInt()
                    locked->0xB05A351D.toInt()
                    else->0x66221A35
                },8f)
                line.addView(label(item.name,14f),LinearLayout.LayoutParams(0,dp(50),1f))
                if(hidden)line.addView(label(loc("GİZLİ","HIDDEN"),11f,true,0xFFC8C0D5.toInt()))
                if(locked)line.addView(label(loc(" KİLİTLİ"," LOCKED"),11f,true,0xFFFFC677.toInt()))
                line.setOnClickListener{box.isChecked=!box.isChecked}
                return line
            }
        }
        list.adapter=adapter
        allBox.setOnCheckedChangeListener{_,yes->
            if(yes)chosen.addAll(display.map{it.id})
            else chosen.removeAll(display.map{it.id}.toSet())
            refreshList()
        }
        fun applySelected(locked:Boolean,enabled:Boolean){
            if(chosen.isEmpty())return
            val action={
                this@ProExperience.visibility.setItems(type,chosen.toSet(),locked,enabled)
                invalidateHomeCounts()
                chosen.clear()
                refreshList()
            }
            if(locked&&!this@ProExperience.visibility.hasPin())pinPrompt(true){action()}
            else if(locked&&!this@ProExperience.visibility.unlocked())pinPrompt{action()}
            else action()
        }
        val actions=row().apply{background=bg(0xE322103A.toInt(),10f)}
        actions.addView(button(loc("Gizle","Hide"),true){applySelected(false,true)},
            LinearLayout.LayoutParams(0,dp(52),1f))
        actions.addView(button(loc("Kilitle","Lock"),true){applySelected(true,true)},
            LinearLayout.LayoutParams(0,dp(52),1f).apply{leftMargin=dp(4)})
        actions.addView(button(loc("Göster","Show")){applySelected(false,false)},
            LinearLayout.LayoutParams(0,dp(52),1f).apply{leftMargin=dp(4)})
        actions.addView(button(loc("Kilidi Aç","Unlock")){applySelected(true,false)},
            LinearLayout.LayoutParams(0,dp(52),1f).apply{leftMargin=dp(4)})
        // The controls remain visible even when the user scrolls thousands of entries.
        val selectionBar=row()
        selectionBar.addView(actions,LinearLayout.LayoutParams(0,dp(49),1f))
        selectionBar.addView(button("✕"){chosen.clear();refreshList()},
            LinearLayout.LayoutParams(dp(46),dp(49)))
        body.addView(selectionBar)
        body.addView(list,LinearLayout.LayoutParams(-1,0,1f))
        query.addTextChangedListener(object:TextWatcher{
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
                display=all.filter{it.name.contains(s.toString(),true)}
                adapter.notifyDataSetChanged()
                list.setSelectionFromTop(0,0)
                updateStatus()
                allBox.setOnCheckedChangeListener(null)
                allBox.isChecked=display.isNotEmpty()&&display.all{it.id in chosen}
                allBox.setOnCheckedChangeListener{_,checked->
                    if(checked)chosen.addAll(display.map{it.id})
                    else chosen.removeAll(display.map{it.id}.toSet())
                    refreshList()
                }
            }
            override fun afterTextChanged(s:Editable?){}
        })
        body.addView(label(loc("Seçilen işlemlerden sonra liste konumu ve arama korunur.",
            "Selection actions preserve list position and search."),12f,false,SOFT))
        activity.setContentView(root)
    }

    private fun subtitleAppearance(){
        val (root,right)=settingsShell("playback")
        val scroll=ScrollView(activity).apply{isVerticalScrollBarEnabled=false}
        val body=col(10)
        scroll.addView(body)
        right.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        body.addView(label(loc("ALTYAZI GÖRÜNÜMÜ","SUBTITLE APPEARANCE"),21f,true,0xFFDDB4FF.toInt()))
        space(body,8)
        val preview=label(loc("Hayat bazen yeni bir başlangıçtır.","Life can be a new beginning."),
            20f,true).apply{
            gravity=Gravity.CENTER
            setPadding(dp(15),dp(15),dp(15),dp(15))
        }
        val sample=FrameLayout(activity).apply{background=bg(0xFF111B2E.toInt(),12f)}
        sample.addView(preview,FrameLayout.LayoutParams(-1,dp(102),Gravity.BOTTOM))
        body.addView(sample,LinearLayout.LayoutParams(-1,dp(153)))
        fun refreshPreview(){
            preview.setTextColor(subtitles.foreground)
            preview.textSize=listOf(14f,19f,25f,31f)[subtitles.size]
            preview.setTypeface(null,if(subtitles.bold)Typeface.BOLD else Typeface.NORMAL)
            val color=subtitles.background
            preview.setBackgroundColor(if(subtitles.backgroundEnabled)
                Color.argb(subtitles.opacity*255/100,Color.red(color),Color.green(color),Color.blue(color))
                else Color.TRANSPARENT)
            preview.setShadowLayer(if(subtitles.edge==0)0f else dp(2).toFloat(),
                1f,1f,Color.BLACK)
        }
        fun colorPicker(title:String,isBackground:Boolean){
            body.addView(label(title,16f,true,0xFFE0C2FA.toInt()))
            val colors=listOf(Color.WHITE,Color.YELLOW,0xFFCACACA.toInt(),Color.BLACK,
                0xFF8A2BE2.toInt(),Color.BLUE,Color.RED,Color.GREEN)
            val choices=row()
            colors.forEach{color->
                val chip=button("●",if(isBackground)subtitles.background==color else subtitles.foreground==color){
                    if(isBackground)subtitles.background=color else subtitles.foreground=color
                    subtitleAppearance()
                }
                chip.setTextColor(color)
                choices.addView(chip,LinearLayout.LayoutParams(0,dp(43),1f).apply{leftMargin=dp(2)})
            }
            body.addView(choices)
            val custom=row()
            val entry=EditText(activity).apply{
                hint="#RRGGBB"
                setSingleLine(true);setTextColor(WHITE);setHintTextColor(SOFT)
                textSize=13f
                background=bg(0xFF2A1A3D.toInt(),10f)
                setPadding(dp(12),0,dp(10),0)
            }
            custom.addView(entry,LinearLayout.LayoutParams(0,dp(45),1f))
            custom.addView(button(loc("Özel Renk","Custom Color")){
                try{
                    val chosen=Color.parseColor(entry.text.toString().trim())
                    if(isBackground)subtitles.background=chosen else subtitles.foreground=chosen
                    subtitleAppearance()
                }catch(_:Exception){
                    Toast.makeText(activity,loc("Renk kodu geçersiz","Invalid color code"),
                        Toast.LENGTH_SHORT).show()
                }
            },LinearLayout.LayoutParams(dp(165),dp(45)).apply{leftMargin=dp(7)})
            body.addView(custom)
            space(body,8)
        }
        refreshPreview()
        body.addView(label(loc("Hazır stiller","Presets"),16f,true,0xFFE0C2FA.toInt()))
        val presets=row()
        listOf("Sinematik" to 0,"Klasik" to 1,"Sarı" to 2,"Mor" to 3).forEach{(title,id)->
            presets.addView(button(title){
                subtitles.foreground=if(id==2)Color.YELLOW else Color.WHITE
                subtitles.background=if(id==3)0xFF39165A.toInt() else Color.BLACK
                subtitles.backgroundEnabled=id==1||id==3
                subtitles.edge=if(id==1)0 else 1
                subtitleAppearance()
            },LinearLayout.LayoutParams(0,dp(43),1f).apply{leftMargin=dp(3)})
        }
        body.addView(presets)
        colorPicker(loc("Yazı rengi","Text color"),false)
        colorPicker(loc("Zemin rengi","Background color"),true)
        val check=CheckBox(activity).apply{
            text=loc("Altyazı zemini açık","Enable subtitle background")
            setTextColor(WHITE)
            isChecked=subtitles.backgroundEnabled
            setOnCheckedChangeListener{_,yes->subtitles.backgroundEnabled=yes;refreshPreview()}
        }
        body.addView(check)
        body.addView(label(loc("Zemin saydamlığı","Background opacity"),15f,true))
        val opacity=SeekBar(activity).apply{max=100;progress=subtitles.opacity}
        opacity.setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
            override fun onProgressChanged(bar:SeekBar?,value:Int,fromUser:Boolean){
                if(fromUser){subtitles.opacity=value;refreshPreview()}
            }
            override fun onStartTrackingTouch(bar:SeekBar?){}
            override fun onStopTrackingTouch(bar:SeekBar?){}
        })
        body.addView(opacity)
        body.addView(label(loc("Yazı boyutu","Text size"),15f,true))
        val sizes=row()
        listOf(loc("Küçük","Small"),loc("Normal","Normal"),
            loc("Büyük","Large"),loc("Çok Büyük","XL")).forEachIndexed{index,title->
            sizes.addView(button(title,subtitles.size==index){
                subtitles.size=index;subtitleAppearance()
            },LinearLayout.LayoutParams(0,dp(47),1f).apply{leftMargin=dp(4)})
        }
        body.addView(sizes)
        val weight=CheckBox(activity).apply{
            text=loc("Kalın yazı","Bold text");setTextColor(WHITE)
            isChecked=subtitles.bold
            setOnCheckedChangeListener{_,yes->subtitles.bold=yes;refreshPreview()}
        }
        body.addView(weight)
        body.addView(label(loc("Yazı kenarlığı / gölge","Outline / shadow"),15f,true))
        val edges=row()
        listOf(loc("Yok","None"),loc("İnce","Outline"),
            loc("Gölge","Shadow"),loc("Kalın","Bold Edge")).forEachIndexed{index,title->
            edges.addView(button(title,subtitles.edge==index){
                subtitles.edge=index;subtitleAppearance()
            },LinearLayout.LayoutParams(0,dp(47),1f).apply{leftMargin=dp(4)})
        }
        body.addView(edges)
        space(body,8)
        body.addView(button(loc("Varsayılan Olarak Kaydet","Save as Default"),true){
            Toast.makeText(activity,loc("Altyazı ayarları kaydedildi",
                "Subtitle preferences saved"),Toast.LENGTH_SHORT).show()
            settingsPage("playback")
        },LinearLayout.LayoutParams(-1,dp(47)))
        body.addView(button(loc("Varsayılanlara Dön","Reset Defaults")){
            subtitles.reset();subtitleAppearance()
        },LinearLayout.LayoutParams(-1,dp(43)))
        activity.setContentView(root)
    }

    private fun settingsPage(section:String) {
        val (root,right)=settingsShell(section)
        val content=col(14)
        right.addView(content,LinearLayout.LayoutParams(-1,-1))
        when(section) {
            "playback" -> {
                content.addView(label(loc("OYNATMA AYARLARI","PLAYBACK SETTINGS"),
                    23f,true,0xFFDDB4FF.toInt()))
                space(content,15)
                content.addView(label(loc("Varsayılan ses dili","Preferred audio language"),
                    17f,true))
                content.addView(label(loc("Türkçe öncelikli; bulunamazsa mevcut ses parçası kullanılır.",
                    "Turkish preferred, otherwise the available audio track."),
                    14f,false,SOFT))
                space(content,13)
                content.addView(label(loc("Ekran formatı","Video aspect ratio"),17f,true))
                content.addView(label(loc("Her film, dizi ve kanal Ekrana Sığdır ile başlar. " +
                    "Oynatıcı içinde istenirse değiştirilebilir.",
                    "Each title starts Fit Screen. Change it inside the player."),
                    14f,false,SOFT))
                space(content,13)
                content.addView(label(loc("Ses ve altyazı","Audio and subtitles"),17f,true))
                content.addView(label(loc("İkisi de video üzerindeki tek yarı saydam panelden yönetilir.",
                    "Both are controlled from the same translucent video panel."),
                    14f,false,SOFT))
                space(content,14)
                content.addView(button(loc("Altyazı Görünümü","Subtitle Appearance"),true){
                    subtitleAppearance()
                },LinearLayout.LayoutParams(-1,dp(54)))
            }
            "lists" -> {
                content.addView(label(loc("LİSTE YÖNETİMİ","PLAYLIST MANAGEMENT"),
                    23f,true,0xFFDDB4FF.toInt()))
                space(content,10)
                for(type in listOf("live","vod","series")){
                    val display=when(type){
                        "live"->loc("Canlı TV","Live TV")
                        "vod"->loc("Filmler","Movies")
                        else->loc("Diziler","Series")
                    }
                    val size=cache[type]?.items?.size?:0
                    val info=label("$display: $size",17f,true).apply{
                        gravity=Gravity.CENTER_VERTICAL
                        background=bg(0xFF2E1C43.toInt(),11f)
                        setPadding(dp(15),dp(4),dp(15),dp(4))
                    }
                    content.addView(info,LinearLayout.LayoutParams(-1,dp(58)))
                    space(content,8)
                }
                content.addView(label(loc("Otomatik yenileme: 72 saat",
                    "Automatic refresh: 72 hours"),14f,false,SOFT))
                space(content,14)
                content.addView(button(loc("Listeleri Şimdi Güncelle","Update Playlists"),true){
                    refresh()
                },LinearLayout.LayoutParams(-1,dp(52)))
            }
            else -> {
                content.addView(label("PRO IPTV",28f,true,0xFFDDB4FF.toInt()))
                space(content,12)
                content.addView(label("Purple Premium • v1.0.10",17f,true))
                content.addView(label(loc("Android TV, Android telefon ve BlueStacks için " +
                    "geliştirilmiş IPTV oynatıcı.",
                    "IPTV player for Android TV, Android phones and BlueStacks."),
                    14f,false,SOFT))
            }
        }
        activity.setContentView(root)
    }

    fun settings() {
        val (root,right)=settingsShell("general")
        val scroll=ScrollView(activity).apply{isFillViewport=true}
        val panel=col(10)
        scroll.addView(panel)
        right.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        panel.addView(label(loc("GENEL AYARLAR","GENERAL SETTINGS"),23f,true,0xFFD9A7FF.toInt()))
        space(panel,12)
        panel.addView(label(loc("Dil","Language"),17f,true))
        val langs=row()
        langs.addView(button(if(language=="tr")"✓ TR — Türkçe" else "TR — Türkçe",language=="tr"){
            language="tr";persistLanguage();homeView=null;settings()
        },LinearLayout.LayoutParams(0,dp(48),1f))
        langs.addView(button(if(language=="en")"✓ EN — English" else "EN — English",language=="en"){
            language="en";persistLanguage();homeView=null;settings()
        },LinearLayout.LayoutParams(0,dp(48),1f).apply{leftMargin=dp(9)})
        panel.addView(langs)
        space(panel,16)
        panel.addView(label(loc("KULLANICI HESAPLARI","USER ACCOUNTS"),17f,true,0xFFD9A7FF.toInt()))
        panel.addView(label(loc("Kullanıcı: ","Username: ")+user,14f))
        panel.addView(label(loc("Sağlayıcı: ","Provider: ")+
            (if(server=="http://150431.rav6.com:80")loc("Varsayılan","Default") else "XtreamTV+"),
            13f,false,SOFT))
        val accounts=row()
        accounts.addView(button(loc("Hesapları Yönet","Manage Accounts")){onAccounts()},
            LinearLayout.LayoutParams(0,dp(47),1f))
        accounts.addView(button(loc("Kullanıcı Ekle","Add User")){onAddAccount()},
            LinearLayout.LayoutParams(0,dp(47),1f).apply{leftMargin=dp(8)})
        panel.addView(accounts)
        space(panel,15)
        panel.addView(label(loc("LİSTE GÜNCELLEME","PLAYLIST UPDATES"),17f,true,0xFFD9A7FF.toInt()))
        panel.addView(label(loc("Otomatik: 72 saatte bir","Automatic: every 72 hours"),13f,false,SOFT))
        panel.addView(button(loc("Şimdi Güncelle","Refresh Now"),true){refresh()},
            LinearLayout.LayoutParams(-1,dp(48)))
        activity.setContentView(root)
    }

    private fun networkTest() {
        currentSection="speed"
        val (root,right)=settingsShell("speed")
        val scroll=ScrollView(activity).apply{isFillViewport=true;isVerticalScrollBarEnabled=false}
        val panel=col(9)
        scroll.addView(panel)
        right.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
        panel.addView(label(loc("İNTERNET HIZ TESTİ","INTERNET SPEED TEST"),
            22f,true,0xFFD8B4FE.toInt()).apply{gravity=Gravity.CENTER},
            LinearLayout.LayoutParams(-1,dp(34)))
        val speed=label("0.0 Mbps",34f,true,0xFFDBA7FF.toInt()).apply{
            gravity=Gravity.CENTER
        }
        val gauge=object:View(activity) {
            var fraction=0f
            private val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND}
            private val letters=Paint(Paint.ANTI_ALIAS_FLAG).apply{
                color=WHITE;textAlign=Paint.Align.CENTER;textSize=dp(13).toFloat()
            }
            override fun onDraw(canvas:Canvas) {
                super.onDraw(canvas)
                val cx=width/2f
                val cy=height*.86f
                val radius=kotlin.math.min(width*.36f,height*.71f)
                val rect=RectF(cx-radius,cy-radius,cx+radius,cy+radius)
                brush.strokeWidth=dp(17).toFloat()
                brush.color=0xFF302044.toInt()
                canvas.drawArc(rect,155f,230f,false,brush)
                brush.strokeWidth=dp(15).toFloat()
                for(i in 0..35){
                    val start=155f+230f*i/36f
                    brush.color=if(i/36f<=fraction)0xFFCC50FF.toInt() else 0xFF49325E.toInt()
                    canvas.drawArc(rect,start,4.3f,false,brush)
                }
                for((i,t) in listOf("0","10","25","50","100","250","500").withIndex()){
                    val angle=Math.toRadians((155.0+230.0*i/6.0))
                    val inner=radius*.73f
                    canvas.drawText(t,(cx+inner*kotlin.math.cos(angle)).toFloat(),
                        (cy+inner*kotlin.math.sin(angle)+dp(4)).toFloat(),letters)
                }
                val angle=Math.toRadians((155.0+230.0*fraction.toDouble()))
                val needle=radius*.82f
                brush.color=0xFFEFC6FF.toInt()
                brush.strokeWidth=dp(4).toFloat()
                canvas.drawLine(cx,cy,(cx+needle*kotlin.math.cos(angle)).toFloat(),
                    (cy+needle*kotlin.math.sin(angle)).toFloat(),brush)
                brush.style=Paint.Style.FILL
                canvas.drawCircle(cx,cy,dp(7).toFloat(),brush)
                brush.style=Paint.Style.STROKE
            }
        }
        panel.addView(gauge,LinearLayout.LayoutParams(-1,dp(246)))
        panel.addView(label(loc("İNDİRME HIZI","DOWNLOAD SPEED"),16f,true).apply{
            gravity=Gravity.CENTER
        },LinearLayout.LayoutParams(-1,dp(26)))
        panel.addView(speed,LinearLayout.LayoutParams(-1,dp(47)))
        space(panel,9)
        val metrics=row()
        val upload=label(loc("Yükleme: —","Upload: —"),18f,true).apply{
            gravity=Gravity.CENTER
            background=bg(0xFF39214F.toInt(),12f)
        }
        val ping=label("Ping: —",18f,true).apply{
            gravity=Gravity.CENTER
            background=bg(0xFF39214F.toInt(),12f)
        }
        metrics.addView(upload,LinearLayout.LayoutParams(0,dp(65),1f).apply{rightMargin=dp(7)})
        metrics.addView(ping,LinearLayout.LayoutParams(0,dp(65),1f).apply{leftMargin=dp(7)})
        panel.addView(metrics)
        space(panel,11)
        panel.addView(label(loc("YAYIN KALİTESİ UYGUNLUĞU","STREAMING QUALITY"),
            14f,true,0xFFD8B4FE.toInt()))
        val qualityRow=row()
        val tierViews=mutableListOf<TextView>()
        listOf("SD","HD","FHD","4K").forEach { title ->
            val badge=label(title+"\n—",14f,true,0xFFE5D8EF.toInt()).apply{
                gravity=Gravity.CENTER
                background=bg(0xFF291934.toInt(),10f)
            }
            tierViews.add(badge)
            qualityRow.addView(badge,LinearLayout.LayoutParams(0,dp(57),1f).apply{
                leftMargin=dp(4);rightMargin=dp(4)
            })
        }
        panel.addView(qualityRow)
        val advice=label(loc("Ölçümden sonra uygun yayın kalitesi gösterilir.",
            "Supported quality appears after the test."),12f,false,SOFT)
        panel.addView(advice,LinearLayout.LayoutParams(-1,dp(27)))
        fun showQuality(down:Double?,pingMs:Long?){
            val tiers=listOf(3.0,5.0,10.0,25.0)
            if(down==null){
                tierViews.forEachIndexed { index,v ->
                    v.text=listOf("SD","HD","FHD","4K")[index]+"\n?"
                    v.background=bg(0xFF291934.toInt(),10f)
                }
                advice.text=loc("Bağlantı ölçülemedi; kalite tahmini yapılamıyor.",
                    "Connection unavailable; no quality estimate.")
                return
            }
            tiers.forEachIndexed { index,minSpeed ->
                val ok=down>=minSpeed
                val name=listOf("SD","HD","FHD","4K")[index]
                tierViews[index].text=name+"\n"+if(ok)loc("✓ Uygun","✓ Ready")
                    else loc("✕ Yetersiz","✕ Low")
                tierViews[index].background=GradientDrawable().apply {
                    setColor(if(ok)0xFF174733.toInt() else 0xFF44233D.toInt())
                    cornerRadius=dp(10).toFloat()
                    setStroke(dp(1),if(ok)0xFF38D9A2.toInt() else 0xFFB86187.toInt())
                }
            }
            val preferred=when {
                down>=25.0->"4K"
                down>=10.0->"FHD"
                down>=5.0->"HD"
                down>=3.0->"SD"
                else->loc("SD altı","Below SD")
            }
            advice.text=loc("Tahmini: ${preferred} • Gerçek yayın, sunucu ve bağlantı kararlılığına bağlıdır.",
                "Estimate: ${preferred} • Actual results depend on stream and network stability.")
            if(pingMs!=null&&pingMs>120) advice.text=advice.text.toString()+
                loc(" • Yüksek gecikme"," • High latency")
        }
        space(panel,8)
        val serverPanel=col(7).apply{background=bg(0xFF261638.toInt(),12f)}
        serverPanel.addView(label(loc("IPTV SUNUCU BAĞLANTISI","IPTV SERVER CONNECTION"),
            16f,true,0xFFE0BDFF.toInt()))
        val serverBar=row()
        val serverState=label(loc("Henüz test edilmedi","Not tested yet"),14f,false,SOFT)
        serverBar.addView(serverState,LinearLayout.LayoutParams(0,dp(42),1f))
        val serverButton=button(loc("Sunucuyu Test Et","Test Server")){}
        serverBar.addView(serverButton,LinearLayout.LayoutParams(dp(165),dp(43)))
        serverPanel.addView(serverBar)
        panel.addView(serverPanel)
        space(panel,12)
        val start=button(loc("▶ HIZ TESTİNİ BAŞLAT","▶ START SPEED TEST"),true){}
        panel.addView(start,LinearLayout.LayoutParams(-1,dp(58)))
        val result=label("",13f,false,SOFT).apply{gravity=Gravity.CENTER}
        panel.addView(result,LinearLayout.LayoutParams(-1,dp(32)))
        var running=false
        fun testServer(){
            if(running)return
            serverState.text=loc("Bağlantı kontrol ediliyor...","Checking connection...")
            Thread {
                val began=SystemClock.elapsedRealtime()
                val answer=try {
                    IptvData.validate(server,user,pass)
                    val ms=SystemClock.elapsedRealtime()-began
                    loc("Bağlı • Yanıt: ","Connected • Response: ")+ms+" ms"
                } catch(e:Exception){loc("Bağlantı kurulamadı: ","Connection failed: ")+(e.message?:"")}
                activity.runOnUiThread{serverState.text=answer}
            }.start()
        }
        serverButton.setOnClickListener{testServer()}
        start.setOnClickListener{
            if(running)return@setOnClickListener
            running=true
            result.text=loc("İndirme hızı ölçülüyor...","Measuring download...")
            speed.text="0.0 Mbps";gauge.fraction=0f;gauge.invalidate()
            Thread{
                var down:Double?=null
                var up:Double?=null
                var latency:Long?=null
                try{
                    val t=SystemClock.elapsedRealtime()
                    val con=URL("https://speed.cloudflare.com/cdn-cgi/trace").openConnection() as HttpURLConnection
                    con.connectTimeout=5000;con.readTimeout=5000
                    try{con.inputStream.use{it.readBytes()};latency=SystemClock.elapsedRealtime()-t}finally{con.disconnect()}
                }catch(_:Exception){}
                try{
                    val conn=URL("https://speed.cloudflare.com/__down?bytes=4000000").openConnection() as HttpURLConnection
                    conn.connectTimeout=5000;conn.readTimeout=5000
                    val started=SystemClock.elapsedRealtime()
                    var totalBytes=0L
                    try {
                        conn.inputStream.use{stream->
                            val buffer=ByteArray(32768)
                            while(true){
                                val n=stream.read(buffer)
                                if(n<0)break
                                totalBytes+=n
                                val duration=(SystemClock.elapsedRealtime()-started).coerceAtLeast(1)
                                val measured=totalBytes*8.0/duration/1000.0
                                activity.runOnUiThread{
                                    speed.text=String.format(Locale.US,"%.1f Mbps",measured)
                                    gauge.fraction=(measured/500.0).toFloat().coerceIn(0f,1f)
                                    gauge.invalidate()
                                }
                            }
                        }
                    }finally{conn.disconnect()}
                    val elapsed=(SystemClock.elapsedRealtime()-started).coerceAtLeast(1)
                    if(totalBytes>0)down=totalBytes*8.0/elapsed/1000.0
                }catch(_:Exception){}
                activity.runOnUiThread{result.text=loc("Yükleme hızı ölçülüyor...","Measuring upload...")}

                try {
                    val conn=URL("https://speed.cloudflare.com/__up").openConnection() as HttpURLConnection
                    conn.requestMethod="POST";conn.doOutput=true;conn.connectTimeout=5000;conn.readTimeout=5000
                    conn.setRequestProperty("Content-Type","application/octet-stream")
                    val bytes=ByteArray(500000)
                    val started=SystemClock.elapsedRealtime()
                    try {
                        conn.outputStream.use{it.write(bytes)}
                        if(conn.responseCode in 200..299) {
                            val elapsed=(SystemClock.elapsedRealtime()-started).coerceAtLeast(1)
                            up=bytes.size*8.0/elapsed/1000.0
                        }
                    }finally{conn.disconnect()}
                }catch(_:Exception){}
                activity.runOnUiThread{
                    running=false
                    speed.text=if(down!=null)String.format(Locale.US,"%.1f Mbps",down) else loc("Ölçülemedi","Unavailable")
                    upload.text=loc("Yükleme: ","Upload: ")+(if(up!=null)String.format(Locale.US,"%.1f Mbps",up) else "—")
                    ping.text="Ping: "+(latency?.toString()?.plus(" ms")?:"—")
                    result.text=loc("Test tamamlandı. Sonuçlar bu bağlantının ölçümüdür.","Test complete. Results reflect this connection.")
                    showQuality(down,latency)
                }
            }.start()
        }
        activity.setContentView(root)
    }
    private fun persistLanguage(){
        activity.getSharedPreferences("pro_iptv",Context.MODE_PRIVATE).edit().putString("language",language).apply()
    }

    fun refresh() {
        if(refreshing)return
        refreshing=true
        refreshStage=0
        refreshCounts=IntArray(3)
        if(currentSection!="home")home()
        val dlg=Dialog(activity)
        dlg.setCancelable(false)
        dlg.setCanceledOnTouchOutside(false)
        val panel=col(22).apply{background=bg(0xE6191029.toInt(),18f)}
        val heading=label(loc("Listeler Güncelleniyor","Updating Lists"),21f,true).apply{gravity=Gravity.CENTER}
        panel.addView(heading)
        space(panel,12)
        val progress=ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal).apply{
            max=3;setProgress(0);progressTintList=ColorStateList.valueOf(VIOLET)
        }
        panel.addView(progress,LinearLayout.LayoutParams(-1,dp(15)))
        space(panel,10)
        val percent=label("0%",22f,true,VIOLET).apply{gravity=Gravity.CENTER}
        panel.addView(percent)
        val counts=label("Canlı TV: —     Filmler: —     Diziler: —",13f).apply{gravity=Gravity.CENTER}
        panel.addView(counts)
        space(panel,8)
        val stage=label(loc("Sunucuya bağlanılıyor...","Connecting to server..."),13f,false,SOFT)
            .apply{gravity=Gravity.CENTER}
        panel.addView(stage)
        dlg.setContentView(panel)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.window?.setLayout(dp(490).coerceAtMost(activity.resources.displayMetrics.widthPixels-dp(28)),-2)
        refreshDialog=dlg
        dlg.show()
        dlg.window?.setLayout(dp(490).coerceAtMost(activity.resources.displayMetrics.widthPixels-dp(28)),-2)
        fun finish(ok:Boolean,message:String) {
            if(refreshDialog!==dlg)return
            heading.text=if(ok)loc("Güncelleme Tamamlandı","Update Complete") else loc("Güncelleme Yapılamadı","Update Failed")
            stage.text=message
            if(ok){progress.progress=3;percent.text="100%"}
            else stage.setTextColor(0xFFFF8888.toInt())
            uiHandler.postDelayed({
                if(refreshDialog===dlg) {
                    refreshDialog=null;dlg.dismiss()
                    if(currentSection!="home")home()
                    else home()
                }
            },3000)
        }
        Thread {
            try{
                IptvData.updateAll(activity,server,user,pass){type,count,completed->
                    activity.runOnUiThread{
                        if(refreshDialog===dlg){
                            refreshStage=completed;refreshCounts[completed-1]=count
                            progress.progress=completed
                            percent.text=(completed*100/3).toString()+"%"
                            counts.text="Canlı TV: "+(if(completed>=1)refreshCounts[0].toString() else "—")+
                                "   Filmler: "+(if(completed>=2)refreshCounts[1].toString() else "—")+
                                "   Diziler: "+(if(completed>=3)refreshCounts[2].toString() else "—")
                            stage.text=when(type){"live"->loc("Kanallar alındı","Channels loaded");"vod"->loc("Filmler alındı","Movies loaded");else->loc("Diziler alındı","Series loaded")}
                        }
                    }
                }
                val result=HashMap<String,IptvListing>()
                for(type in listOf("live","vod","series")){
                    result[type]=IptvData.read(activity,server,user,type)
                    if(type!="live")watchLibrary.registerListing(type,result[type]?.items?:emptyList())
                }
                activity.runOnUiThread{
                    cache.putAll(result);refreshing=false
                    invalidateHomeCounts()
                    finish(true,loc("İçerik listeleri hazır.","Content lists are ready."))
                }
            }catch(e:Exception){
                activity.runOnUiThread{
                    refreshing=false
                    finish(false,loc("Sunucu yanıt vermedi. Eski listeler korundu.","Server unavailable. Previous lists retained."))
                }
            }
        }.start()
    }
    fun handleBack() {
        when(currentSection) {
            "detail" -> {stopPlayback();showCatalog(returnType)}
            "categories" -> navigateHome()
            "home" -> confirmExit()
            "live" -> showCategories("live")
            "vod", "series" -> navigateHome()
            "speed" -> settings()
            else -> navigateHome()
        }
    }
    fun pause(){player?.pause()}
    fun release(){stopPlayback()}
}

private class DoubleTapHandler(
    context:Context,
    private val onDouble:()->Unit
):View.OnTouchListener{
    private var last=0L
    override fun onTouch(v:View,event:android.view.MotionEvent):Boolean{
        if(event.action==android.view.MotionEvent.ACTION_UP){
            val now=android.os.SystemClock.uptimeMillis()
            if(now-last<330){last=0;onDouble();return true}
            last=now
        }
        return false
    }
}
