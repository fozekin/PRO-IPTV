package com.proiptv.app

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Build
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.nio.charset.StandardCharsets
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private const val BG = 0xFF0B0814.toInt()
private const val PANEL = 0xFF191329.toInt()
private const val PURPLE = 0xFF9333EA.toInt()
private const val TEXT = 0xFFF5F3FF.toInt()
private const val MUTED = 0xFFB1A3BF.toInt()
// Default XtreamTV+ provider URL. The address is not displayed in the app UI.
private const val XTREAMTV_SERVER = "http://150431.rav6.com:80"

private data class Account(val username: String, val server: String)
private data class Channel(val id: String, val name: String, val category: String)

class MainActivity : Activity() {
    private var accounts = mutableListOf<Account>()
    private var accountUser = ""
    private var accountServer = ""
    private var accountPassword = ""
    private var player: ExoPlayer? = null
    private var experience: ProExperience? = null
    private var statusView: TextView? = null
    private var busy = false
    private val credentialStore by lazy { getSharedPreferences("pro_iptv_credentials", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        applyImmersiveMode()
        accounts = loadAccounts().take(2).toMutableList()
        if (accounts.size == 1) openAccount(accounts.first()) else showEntry()
    }

    private fun applyImmersiveMode(){
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility =
            (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
        if(Build.VERSION.SDK_INT>=30){
            window.insetsController?.let{controller->
                controller.systemBarsBehavior=
                    WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus:Boolean){
        super.onWindowFocusChanged(hasFocus)
        if(hasFocus)applyImmersiveMode()
    }

    override fun onResume(){
        super.onResume()
        applyImmersiveMode()
    }

    private fun localized(value:String):String{
        if(getSharedPreferences("pro_iptv",MODE_PRIVATE)
            .getString("language","tr")!="en")return value
        val map=mapOf(
            "KULLANICI SEÇİMİ" to "SELECT PROFILE",
            "Varsayılan" to "Default",
            "Hesapları Yönet / Sil" to "Manage / Delete Accounts",
            "Kullanıcı Ekle" to "Add User",
            "Sağlayıcınızı seçin" to "Choose your provider",
            "Varsayılan\nKullanıcı adı + Parola" to "Default\nUsername + Password",
            "XtreamTV+\nKullanıcı adı + Parola + URL" to "XtreamTV+\nUsername + Password + URL",
            "Kullanıcı listesine dön" to "Back to profiles",
            "Varsayılan • Kullanıcı Ekle" to "Default • Add User",
            "XtreamTV+ • Kullanıcı Ekle" to "XtreamTV+ • Add User",
            "1 - Kullanıcı adı" to "1 - Username",
            "Kullanıcı adı" to "Username",
            "2 - Parola" to "2 - Password",
            "Parola" to "Password",
            "3 - Adres" to "3 - URL",
            "BAĞLAN" to "CONNECT",
            "Bağlanmak için kullanıcı adı ve parolanızı girin." to
                "Enter your username and password to connect.",
            "Bağlanmak için üç alanı doldurun." to
                "Enter all three fields to connect.",
            "Parolayı bu cihazda güvenli kaydet (tek dokunuşla giriş)" to
                "Save password securely on this device (one-tap sign-in)",
            "Kullanıcı listesine dön" to "Back to profiles",
            "Parola kaydetme seçiliyse parola Android Keystore ile şifrelenir; seçili değilse saklanmaz." to
                "Saved passwords are encrypted with Android Keystore.",
            "Hesaplara dön" to "Back to accounts",
            "Tüm kanallar" to "All channels",
            "Diğer" to "Other",
            "Hesap kontrol ediliyor..." to "Checking account...",
            "En fazla 2 kullanıcı eklenebilir." to "Up to 2 accounts supported.",
            "Bağlantı kurulamadı." to "Connection failed."
        )
        return map[value]?:value
    }

    private fun background(color: Int, radius: Float = 16f): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius * resources.displayMetrics.density }

    private fun text(content: String, size: Float, color: Int = TEXT, bold: Boolean = false) =
        TextView(this).apply {
            text = localized(content)
            setTextColor(color)
            textSize = size
            if (bold) setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun column(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(22))
        }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()

    private fun spacer(parent: LinearLayout, value: Int) {
        parent.addView(View(this), LinearLayout.LayoutParams(1, dp(value)))
    }

    private fun button(label: String, primary: Boolean = false, click: () -> Unit) =
        Button(this).apply {
            text = localized(label)
            setTextColor(Color.WHITE)
            textSize = 15f
            isAllCaps = false
            background = background(if (primary) PURPLE else 0xFF332344.toInt(), 12f)
            setOnClickListener { click() }
        }

    private fun field(hintText: String, password: Boolean = false): EditText =
        EditText(this).apply {
            hint = localized(hintText)
            setHintTextColor(0xFF86768F.toInt())
            setTextColor(TEXT)
            textSize = 16f
            setSingleLine(true)
            inputType = if (password) InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_VARIATION_PASSWORD else
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = background(0xFF271A38.toInt(), 10f)
        }

    private fun openAccount(account: Account) {
        accountUser=account.username
        accountServer=account.server
        val password=readEncryptedPassword(account)
        if(password.isNullOrBlank()) {
            accountPassword=""
            showForm(defaultProvider=accountServer==XTREAMTV_SERVER)
        } else {
            accountPassword=password
            statusView=null
            connectAccount(accountServer,accountUser,accountPassword)
        }
    }

    private fun profileAvatar(): View = object: View(this) {
        private val brush=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val s=kotlin.math.min(width,height).toFloat()
            canvas.save()
            canvas.translate((width-s)/2,(height-s)/2)
            brush.style=Paint.Style.FILL
            brush.color=0xFF67309A.toInt()
            canvas.drawCircle(s*.5f,s*.5f,s*.47f,brush)
            brush.color=0xFFE5BCFF.toInt()
            canvas.drawCircle(s*.5f,s*.38f,s*.15f,brush)
            canvas.drawRoundRect(s*.23f,s*.57f,s*.77f,s*.82f,s*.15f,s*.15f,brush)
            canvas.restore()
        }
    }

    private fun showEntry() {
        experience?.release()
        experience=null
        player?.release()
        player=null
        if(accounts.isEmpty()){showProviderChoice();return}
        if(accounts.size==1){openAccount(accounts.first());return}
        val root=column().apply {
            background=PremiumBackdrop()
            gravity=Gravity.CENTER
        }
        root.addView(ImageView(this).apply { setImageResource(R.drawable.ic_pro_iptv) },
            LinearLayout.LayoutParams(dp(100),dp(74)).apply { gravity=Gravity.CENTER })
        root.addView(text("PRO IPTV",36f,TEXT,true).apply { gravity=Gravity.CENTER },
            LinearLayout.LayoutParams(-1,dp(44)))
        root.addView(text("PURPLE PREMIUM",13f,0xFFCC9BFC.toInt(),true).apply { gravity=Gravity.CENTER },
            LinearLayout.LayoutParams(-1,dp(24)))
        root.addView(text("KULLANICI SEÇİMİ",14f,MUTED).apply { gravity=Gravity.CENTER },
            LinearLayout.LayoutParams(-1,dp(34)))
        spacer(root,22)
        val cards=LinearLayout(this).apply { orientation=LinearLayout.HORIZONTAL }
        accounts.take(2).forEachIndexed { i, account ->
            val card=LinearLayout(this).apply {
                orientation=LinearLayout.VERTICAL
                gravity=Gravity.CENTER
                setPadding(dp(15),dp(12),dp(15),dp(12))
                isFocusable=true
                background=NeonCardDrawable(false)
                setOnClickListener { openAccount(account) }
            }
            card.addView(profileAvatar(),LinearLayout.LayoutParams(dp(78),dp(78)))
            card.addView(text(account.username,20f,TEXT,true).apply{gravity=Gravity.CENTER})
            card.addView(text(if(account.server==XTREAMTV_SERVER) "Varsayılan" else "XtreamTV+",13f,MUTED)
                .apply{gravity=Gravity.CENTER})
            card.setOnFocusChangeListener { _,hasFocus->
                card.background=NeonCardDrawable(hasFocus)
                card.alpha=1f
                card.scaleX=if(hasFocus)1.035f else 1f
                card.scaleY=if(hasFocus)1.035f else 1f
            }
            cards.addView(card,LinearLayout.LayoutParams(0,dp(205),1f).apply{
                leftMargin=dp(9);rightMargin=dp(9)
            })
        }
        root.addView(cards,LinearLayout.LayoutParams(-1,dp(205)))
        spacer(root,22)
        root.addView(button("Hesapları Yönet / Sil") { showAccountManager() },
            LinearLayout.LayoutParams(-1,dp(46)))
        setContentView(root)
        cards.getChildAt(0)?.requestFocus()
    }

    private fun uiLanguage(tr:String,en:String):String =
        if(getSharedPreferences("pro_iptv",MODE_PRIVATE).getString("language","tr")=="en")en else tr

    private fun showAccountManager() {
        val scroll=ScrollView(this).apply{background=PremiumBackdrop();isFillViewport=true}
        val page=column()
        scroll.addView(page)
        page.addView(text(uiLanguage("HESAPLARI YÖNET","MANAGE ACCOUNTS"),27f,TEXT,true))
        spacer(page,7)
        page.addView(text(uiLanguage("Kayıtlı hesaplar: ","Saved accounts: ")+accounts.size+"/2",
            15f,MUTED))
        spacer(page,14)
        if(accounts.isEmpty())page.addView(text(uiLanguage("Henüz hesap eklenmedi.",
            "No account saved yet."),16f,MUTED))
        for(account in accounts.toList()){
            val panel=column().apply {
                background=NeonCardDrawable(false)
                setPadding(dp(20),dp(13),dp(20),dp(13))
            }
            panel.addView(text(account.username,21f,TEXT,true))
            panel.addView(text(if(normalizedDefaultProvider(account.server))
                uiLanguage("Varsayılan Sağlayıcı","Default Provider") else "XtreamTV+",
                13f,MUTED))
            val status=text(uiLanguage("Hesap bilgileri yükleniyor...",
                "Loading account information..."),13f,MUTED)
            spacer(panel,7)
            panel.addView(status)
            spacer(panel,10)
            val actions=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL}
            actions.addView(button(uiLanguage("Detaylar","Details")){
                showAccountDetails(account)
            },LinearLayout.LayoutParams(0,dp(46),1f))
            actions.addView(button(uiLanguage("Düzenle","Edit")){
                editAccount(account)
            },LinearLayout.LayoutParams(0,dp(46),1f).apply{leftMargin=dp(7)})
            actions.addView(button(uiLanguage("Sil","Delete")){
                confirmDeleteAccount(account)
            },LinearLayout.LayoutParams(0,dp(46),1f).apply{leftMargin=dp(7)})
            panel.addView(actions)
            page.addView(panel,LinearLayout.LayoutParams(-1,-2))
            spacer(page,9)
            val secret=readEncryptedPassword(account)
            if(secret.isNullOrBlank()){
                status.text=uiLanguage("Durum ve tarih bilgileri için hesaba giriş gerekiyor.",
                    "Sign in to retrieve account status and dates.")
            }else Thread{
                val info=try{
                    JSONObject(IptvData.download(IptvData.api(account.server,account.username,secret)))
                        .optJSONObject("user_info")
                }catch(_:Exception){null}
                runOnUiThread{
                    if(!isFinishing)status.text=if(info==null)
                        uiLanguage("Durum doğrulanamadı","Status could not be verified")
                    else {
                        val active=info.optString("status","Unknown")
                        val expires=formatAccountDate(info.optString("exp_date"))
                        uiLanguage("Durum: ","Status: ")+active+
                            "  •  "+uiLanguage("Bitiş: ","Expiry: ")+expires
                    }
                }
            }.start()
        }
        if(accounts.size<2){
            page.addView(button(uiLanguage("+ Yeni Hesap Ekle","+ Add Account"),true){
                accountUser="";accountServer="";accountPassword="";showProviderChoice()
            },LinearLayout.LayoutParams(-1,dp(50)))
            spacer(page,10)
        }
        page.addView(button(uiLanguage("Geri","Back")) {
            if(experience!=null)experience?.settings() else showEntry()
        },LinearLayout.LayoutParams(-1,dp(48)))
        setContentView(scroll)
    }

    private fun formatAccountDate(raw:String):String{
        val seconds=raw.toLongOrNull() ?: return uiLanguage("Bilgi bulunamadı","Unavailable")
        if(seconds<=0)return uiLanguage("Bilgi bulunamadı","Unavailable")
        return java.text.SimpleDateFormat("dd.MM.yyyy HH:mm",
            java.util.Locale.getDefault()).format(java.util.Date(seconds*1000L))
    }

    private fun showAccountDetails(account:Account){
        val details=column().apply{background=PremiumBackdrop()}
        details.addView(text(account.username,24f,TEXT,true))
        details.addView(text(uiLanguage("Sağlayıcı: ","Provider: ")+
            (if(normalizedDefaultProvider(account.server))uiLanguage("Varsayılan","Default")
                else account.server),15f,MUTED))
        spacer(details,9)
        val information=text(uiLanguage("Hesap bilgileri kontrol ediliyor...",
            "Checking account details..."),15f,TEXT)
        details.addView(information)
        android.app.AlertDialog.Builder(this)
            .setTitle(uiLanguage("Hesap Detayları","Account Details"))
            .setView(details)
            .setPositiveButton(uiLanguage("Kapat","Close"),null)
            .setNeutralButton(uiLanguage("Düzenle","Edit")){_,_->editAccount(account)}
            .show()
        val secret=readEncryptedPassword(account)
        if(secret.isNullOrBlank()){
            information.text=uiLanguage("Tarih ve durum sorgusu için kayıtlı parola bulunamadı. " +
                "Parola hiçbir yerde görüntülenmez.",
                "No stored password. Account status and dates cannot be checked. " +
                "Passwords are never displayed.")
            return
        }
        Thread{
            val info=try{
                JSONObject(IptvData.download(IptvData.api(account.server,account.username,secret)))
                    .optJSONObject("user_info")
            }catch(_:Exception){null}
            runOnUiThread{
                if(info==null){
                    information.text=uiLanguage("Sunucu bilgileri alınamadı.","Provider information unavailable.")
                }else{
                    val state=info.optString("status","Unknown")
                    val active=state.equals("Active",true)
                    val exp=info.optLong("exp_date",0)
                    val stateLabel=if(active && (exp<=0||exp*1000>System.currentTimeMillis()))
                        uiLanguage("Aktif","Active") else uiLanguage("Pasif","Inactive")
                    information.text=uiLanguage("Kullanıcı Adı: ","Username: ")+account.username+
                        "\n"+uiLanguage("Başlangıç: ","Start: ")+formatAccountDate(info.optString("created_at"))+
                        "\n"+uiLanguage("Bitiş: ","Expiry: ")+formatAccountDate(info.optString("exp_date"))+
                        "\n"+uiLanguage("Durum: ","Status: ")+stateLabel+
                        "\n"+uiLanguage("Şifre gizlidir.","Password hidden.")
                }
            }
        }.start()
    }

    private fun confirmDeleteAccount(account:Account){
        android.app.AlertDialog.Builder(this)
            .setTitle(uiLanguage("Hesabı sil?","Delete account?"))
            .setMessage(account.username+uiLanguage(" cihazdan silinecek. IPTV sağlayıcısındaki hesap silinmez.",
                " will be removed from this device, not from the IPTV provider."))
            .setNegativeButton(uiLanguage("Vazgeç","Cancel"),null)
            .setPositiveButton(uiLanguage("Sil","Delete")){_,_->
                credentialStore.edit().remove(passwordKey(account)).apply()
                accounts.remove(account);saveAccounts();showAccountManager()
            }.show()
    }

    private fun editAccount(old:Account){
        val content=column().apply{background=PremiumBackdrop()}
        val username=field(uiLanguage("Kullanıcı Adı","Username")).apply{setText(old.username)}
        val server=field(uiLanguage("Sağlayıcı URL","Provider URL")).apply{setText(old.server)}
        val password=field(uiLanguage("Yeni parola (boş bırakılırsa mevcut)","New password (optional)"),true)
        content.addView(text(uiLanguage("Kullanıcı Adı","Username"),13f,MUTED))
        content.addView(username)
        spacer(content,8)
        content.addView(text(uiLanguage("Sağlayıcı adresi","Provider address"),13f,MUTED))
        content.addView(server)
        spacer(content,8)
        content.addView(text(uiLanguage("Yeni parola (gösterilmez)","New password (hidden)"),13f,MUTED))
        content.addView(password)
        val dialog=android.app.AlertDialog.Builder(this)
            .setTitle(uiLanguage("Hesabı Düzenle","Edit Account"))
            .setView(content)
            .setNegativeButton(uiLanguage("Vazgeç","Cancel"),null)
            .setPositiveButton(uiLanguage("Kaydet","Save"),null).create()
        dialog.setOnShowListener{
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener{
                val newName=username.text.toString().trim()
                val newServer=try{normalizeServer(server.text.toString())}
                    catch(_:Exception){Toast.makeText(this,uiLanguage("Adres geçersiz","Invalid URL"),Toast.LENGTH_SHORT).show();return@setOnClickListener}
                val secret=password.text.toString().ifBlank{readEncryptedPassword(old).orEmpty()}
                if(newName.isBlank()||secret.isBlank()){
                    Toast.makeText(this,uiLanguage("Kullanıcı adı ve parola gerekli","Username and password required"),
                        Toast.LENGTH_LONG).show();return@setOnClickListener
                }
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled=false
                Thread{
                    val error=try{IptvData.validate(newServer,newName,secret);null}
                        catch(e:Exception){e.message?:"Connection failed"}
                    runOnUiThread{
                        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).isEnabled=true
                        if(error!=null){
                            Toast.makeText(this,error,Toast.LENGTH_LONG).show()
                        }else{
                            val replacement=Account(newName,newServer)
                            if(replacement!=old && accounts.contains(replacement)){
                                Toast.makeText(this,uiLanguage("Bu hesap zaten kayıtlı","Already saved"),
                                    Toast.LENGTH_LONG).show()
                                return@runOnUiThread
                            }
                            val index=accounts.indexOf(old)
                            if(index>=0){
                                accounts[index]=replacement
                                credentialStore.edit().remove(passwordKey(old)).apply()
                                writeEncryptedPassword(replacement,secret)
                                saveAccounts()
                            }
                            dialog.dismiss()
                            showAccountManager()
                        }
                    }
                }.start()
            }
        }
        dialog.show()
    }

    private fun showProviderChoice() {
        if(accounts.size>=2){showEntry();return}
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        val outer = column()
        scroll.addView(outer)
        spacer(outer, 20)
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_pro_iptv)
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        outer.addView(logo)
        spacer(outer, 10)
        outer.addView(text("PRO IPTV", 30f, TEXT, true).apply { gravity = Gravity.CENTER })
        outer.addView(text("PURPLE PREMIUM", 12f, MUTED).apply { gravity = Gravity.CENTER })
        spacer(outer, 22)
        val panel = column().apply { background = background(PANEL, 18f) }
        outer.addView(panel, LinearLayout.LayoutParams(-1, -2))
        panel.addView(text("Kullanıcı Ekle", 21f, TEXT, true))
        spacer(panel, 10)
        panel.addView(text("Sağlayıcınızı seçin", 14f, MUTED))
        spacer(panel, 14)
        val providerOptions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val defaultButton = button("Varsayılan\nKullanıcı adı + Parola", true) {
            accountServer = XTREAMTV_SERVER
            showForm(defaultProvider = true)
        }
        val customButton = button("XtreamTV+\nKullanıcı adı + Parola + URL") {
            accountServer = ""
            showForm(defaultProvider = false)
        }
        val leftParams = LinearLayout.LayoutParams(0, dp(90), 1f).apply {
            rightMargin = dp(6)
        }
        val rightParams = LinearLayout.LayoutParams(0, dp(90), 1f).apply {
            leftMargin = dp(6)
        }
        providerOptions.addView(defaultButton, leftParams)
        providerOptions.addView(customButton, rightParams)
        panel.addView(providerOptions, LinearLayout.LayoutParams(-1, dp(90)))
        if (accounts.isNotEmpty()) {
            spacer(panel, 16)
            panel.addView(button("Kullanıcı listesine dön") { showEntry() },
                LinearLayout.LayoutParams(-1, dp(46)))
        }
        spacer(outer, 15)
        outer.addView(text("PRO IPTV  •  v1.0.9", 12f, MUTED).apply { gravity = Gravity.CENTER })
        setContentView(scroll)
    }

    private fun showForm(defaultProvider: Boolean = accountServer == XTREAMTV_SERVER) {
        if(accounts.size>=2 && accounts.none{it.username==accountUser && it.server==accountServer}){showEntry();return}
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        val outer = column()
        scroll.addView(outer)
        spacer(outer, 10)
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_pro_iptv)
            layoutParams = LinearLayout.LayoutParams(dp(92), dp(92)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        outer.addView(logo)
        spacer(outer, 8)
        outer.addView(text("PRO IPTV", 30f, TEXT, true).apply { gravity = Gravity.CENTER })
        outer.addView(text("PURPLE PREMIUM", 12f, MUTED).apply { gravity = Gravity.CENTER })
        spacer(outer, 22)
        val panel = column().apply { background = background(PANEL, 18f) }
        outer.addView(panel, LinearLayout.LayoutParams(-1, -2))
        panel.addView(text(if (defaultProvider) "Varsayılan • Kullanıcı Ekle" else "XtreamTV+ • Kullanıcı Ekle", 21f, TEXT, true))
        spacer(panel, 16)
        panel.addView(text("1 - Kullanıcı adı", 14f, MUTED))
        spacer(panel, 5)
        val user = field("Kullanıcı adı").apply { setText(accountUser) }
        panel.addView(user, LinearLayout.LayoutParams(-1, dp(52)))
        spacer(panel, 13)
        panel.addView(text("2 - Parola", 14f, MUTED))
        spacer(panel, 5)
        val pass = field("Parola", true)
        panel.addView(pass, LinearLayout.LayoutParams(-1, dp(52)))
        spacer(panel, 13)
        var server: EditText? = null
        if (!defaultProvider) {
            panel.addView(text("3 - Adres", 14f, MUTED))
            spacer(panel, 5)
            server = field("http://xxx.xxx.com:port").apply { setText(accountServer) }
            panel.addView(server, LinearLayout.LayoutParams(-1, dp(52)))
        }
        spacer(panel, 17)
        statusView = text(
            if (defaultProvider) "Bağlanmak için kullanıcı adı ve parolanızı girin."
            else "Bağlanmak için üç alanı doldurun.", 13f, MUTED
        )
        val rememberPassword = CheckBox(this).apply {
            text = localized("Parolayı bu cihazda güvenli kaydet (tek dokunuşla giriş)")
            setTextColor(MUTED)
            isChecked = true
        }
        panel.addView(rememberPassword, LinearLayout.LayoutParams(-1, -2))
        spacer(panel, 8)
        val connect = button("BAĞLAN", true) {
            if (busy) return@button
            accountUser = user.text.toString().trim()
            accountPassword = pass.text.toString()
            accountServer = if (defaultProvider) XTREAMTV_SERVER else server?.text?.toString()?.trim().orEmpty()
            if (accountUser.isBlank() || accountPassword.isBlank() || accountServer.isBlank()) {
                statusView?.text = if (defaultProvider) "Lütfen kullanıcı adı ve parolayı doldurun."
                    else "Lütfen kullanıcı adı, parola ve adresi doldurun."
                return@button
            }
            connectAccount(accountServer, accountUser, accountPassword, rememberPassword.isChecked)
        }
        panel.addView(connect, LinearLayout.LayoutParams(-1, dp(52)))
        spacer(panel, 12)
        panel.addView(statusView)
        spacer(panel, 9)
        panel.addView(text("Parola kaydetme seçiliyse parola Android Keystore ile şifrelenir; seçili değilse saklanmaz.", 12f, MUTED))
        if (accounts.isNotEmpty()) {
            spacer(panel, 12)
            panel.addView(button("Kullanıcı listesine dön") { showEntry() },
                LinearLayout.LayoutParams(-1, dp(46)))
        }
        spacer(outer, 15)
        outer.addView(text("PRO IPTV  •  v1.0.9", 12f, MUTED).apply { gravity = Gravity.CENTER })
        setContentView(scroll)
    }

    private fun showChannels(channels: List<Channel>) {
        val root = column().apply { setBackgroundColor(BG) }
        root.addView(text("PRO IPTV  •  CANLI TV", 23f, TEXT, true))
        spacer(root, 8)
        root.addView(button("Hesaplara dön") { showEntry() },
            LinearLayout.LayoutParams(-1, dp(45)))
        spacer(root, 9)
        val playerView = PlayerView(this).apply {
            useController = true
            setBackgroundColor(Color.BLACK)
        }
        root.addView(playerView, LinearLayout.LayoutParams(-1, dp(190)))
        statusView = text("${channels.size} kanal yüklendi. Bir kanal seçin.", 13f, MUTED)
        spacer(root, 8)
        root.addView(statusView)
        val categoryNames = listOf("Tüm kanallar") + channels.map { it.category }.distinct()
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item, categoryNames)
        }
        root.addView(spinner)
        val list = ListView(this).apply { dividerHeight = dp(2) }
        root.addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        var visible = channels
        fun refresh() {
            list.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
                visible.map { it.name })
        }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                visible = if (pos == 0) channels else channels.filter { it.category == categoryNames[pos] }
                refresh()
            }
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val channel = visible[position]
            player?.release()
            player = ExoPlayer.Builder(this).build().also { exo ->
                playerView.player = exo
                exo.addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) {
                        statusView?.text = "Oynatma hatası: ${error.errorCodeName}"
                    }
                })
                exo.setMediaItem(MediaItem.fromUri(
                    "${accountServer.trimEnd('/')}/live/${encode(accountUser)}/${encode(accountPassword)}/${channel.id}.ts"
                ))
                exo.prepare()
                exo.playWhenReady = true
            }
            statusView?.text = "Oynatılıyor: ${channel.name}"
        }
        setContentView(root)
    }

    private fun normalizedDefaultProvider(server: String): Boolean =
        server.trim().trimEnd('/') == XTREAMTV_SERVER.trimEnd('/')

    private fun connectAccount(server: String, username: String, password: String, savePassword: Boolean = false) {
        if (busy) return
        busy = true
        statusView?.text = localized("Hesap kontrol ediliyor...")
        Thread {
            try {
                val normalized = normalizeServer(server)
                val channels = retrieveChannels(normalized, username, password)
                runOnUiThread {
                    busy = false
                    accountServer = normalized
                    accountUser = username
                    accountPassword = password
                    val profile = Account(username, normalized)
                    if (accounts.none { it == profile }) {
                        if(accounts.size>=2) {
                            Toast.makeText(this,"En fazla 2 kullanıcı eklenebilir.",Toast.LENGTH_LONG).show()
                            showEntry()
                            return@runOnUiThread
                        }
                        accounts.add(profile)
                        saveAccounts()
                    }
                    if (savePassword) {
                        try {
                            writeEncryptedPassword(profile, password)
                            IptvData.schedule(this,normalized,username)
                        }
                        catch (_: Exception) {
                            Toast.makeText(this, "Parola güvenli kaydedilemedi; sonraki girişte yeniden istenecek.", Toast.LENGTH_LONG).show()
                        }
                    }
                    experience?.release()
                    experience = ProExperience(this,accountServer,accountUser,accountPassword,
                        onAccounts = { showAccountManager() },
                        onAddAccount = { accountUser = ""; accountServer = ""; accountPassword = ""; showProviderChoice() })
                    experience?.home()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    busy = false
                    statusView?.text = e.message ?: "Bağlantı kurulamadı."
                    if (statusView == null) showForm(defaultProvider = normalizedDefaultProvider(server))
                }
            }
        }.start()
    }

    private fun passwordKey(account: Account): String =
        android.util.Base64.encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(
                (account.username + ":" + account.server).toByteArray(StandardCharsets.UTF_8)
            ), Base64.NO_WRAP
        )

    private fun secureKey(): SecretKey {
        val alias = "pro_iptv_local_password_key"
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun writeEncryptedPassword(account: Account, password: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secureKey())
        val encrypted = cipher.doFinal(password.toByteArray(StandardCharsets.UTF_8))
        val payload = cipher.iv + encrypted
        credentialStore.edit().putString(
            passwordKey(account), Base64.encodeToString(payload, Base64.NO_WRAP)
        ).apply()
    }

    private fun readEncryptedPassword(account: Account): String? {
        val raw = credentialStore.getString(passwordKey(account), null) ?: return null
        return try {
            val payload = Base64.decode(raw, Base64.NO_WRAP)
            if (payload.size <= 12) return null
            val iv = payload.copyOfRange(0, 12)
            val ciphertext = payload.copyOfRange(12, payload.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secureKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (_: Exception) {
            credentialStore.edit().remove(passwordKey(account)).apply()
            null
        }
    }

    private fun loadAccounts(): List<Account> = try {
        val raw = getSharedPreferences("pro_iptv", MODE_PRIVATE).getString("accounts_v1", "[]") ?: "[]"
        val data = JSONArray(raw)
        (0 until data.length()).mapNotNull { idx ->
            val item = data.optJSONObject(idx) ?: return@mapNotNull null
            val user = item.optString("username")
            val server = item.optString("server")
            if (user.isBlank() || server.isBlank()) null else Account(user, server)
        }
    } catch (_: Exception) { emptyList() }

    private fun saveAccounts() {
        val data = JSONArray()
        accounts.forEach { data.put(JSONObject().put("username", it.username).put("server", it.server)) }
        getSharedPreferences("pro_iptv", MODE_PRIVATE).edit().putString("accounts_v1", data.toString()).apply()
    }

    private fun normalizeServer(raw: String): String {
        val server = raw.trim().trimEnd('/').let {
            if (it.startsWith("http://", true) || it.startsWith("https://", true)) it else "http://$it"
        }
        val uri = android.net.Uri.parse(server)
        require(!uri.host.isNullOrBlank()) { "Sunucu adresi geçersiz." }
        return server
    }

    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8")

    private fun get(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("User-Agent", "PRO-IPTV/0.5 Android")
        try {
            val code = conn.responseCode
            if (code !in 200..299) error("Sunucu HTTP $code yanıtı verdi.")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally { conn.disconnect() }
    }

    private fun retrieveChannels(server: String, user: String, password: String): List<Channel> {
        val auth = JSONObject(get("$server/player_api.php?username=${encode(user)}&password=${encode(password)}"))
        val info = auth.optJSONObject("user_info") ?: error("Sunucu Xtream Codes yanıtı vermedi.")
        if (info.optString("auth") != "1") error("Kullanıcı adı veya parola doğrulanamadı.")
        val state = info.optString("status")
        if (state.isNotBlank() && !state.equals("Active", true)) error("Hesap aktif değil: $state")
        val base = "$server/player_api.php?username=${encode(user)}&password=${encode(password)}"
        val cats = JSONArray(get("$base&action=get_live_categories"))
        val categoryNames = mutableMapOf<String, String>()
        for (i in 0 until cats.length()) {
            cats.optJSONObject(i)?.let { categoryNames[it.optString("category_id")] = it.optString("category_name") }
        }
        val streams = JSONArray(get("$base&action=get_live_streams"))
        val channels = mutableListOf<Channel>()
        for (i in 0 until streams.length()) {
            val item = streams.optJSONObject(i) ?: continue
            val id = item.optString("stream_id")
            if (id.isNotBlank()) channels.add(Channel(
                id, item.optString("name").ifBlank { "Kanal $id" },
                categoryNames[item.optString("category_id")] ?: "Diğer"
            ))
        }
        if (channels.isEmpty()) error("Hesabınızda canlı kanal bulunamadı.")
        return channels
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (experience != null) experience?.handleBack() else super.onBackPressed()
    }

    override fun onStop() {
        super.onStop()
        player?.pause()
        experience?.pause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        experience?.release()
        experience = null
        super.onDestroy()
    }
}
