package com.proiptv.app

import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private val Navy = Color(0xFF0B0814)
private val Panel = Color(0xFF191329)
private val Panel2 = Color(0xFF291B40)
private val Accent = Color(0xFFB14BFF)
private val Muted = Color(0xFFADA3BD)

// Set this to the primary provider portal before distributing the branded APK.
private const val DEFAULT_PROVIDER_URL = ""

data class ProviderProfile(val name: String, val server: String)

data class LiveCategory(val id: String, val name: String)
data class LiveChannel(
    val id: String,
    val name: String,
    val categoryId: String,
    val icon: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ProIptvApp() }
    }
}

@Composable
fun ProIptvApp() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var server by remember { mutableStateOf("") }
    var providerName by remember { mutableStateOf("") }
    var useCustomProvider by remember { mutableStateOf(false) }
    var providers by remember { mutableStateOf(loadProviderProfiles(context)) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

    var connected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Yetkili yayın sunucunuzun bilgileriyle giriş yapın.") }
    var categories by remember { mutableStateOf<List<LiveCategory>>(emptyList()) }
    var channels by remember { mutableStateOf<List<LiveChannel>>(emptyList()) }
    var selectedCategory by remember { mutableStateOf("all") }
    var selectedChannel by remember { mutableStateOf<LiveChannel?>(null) }
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    var showLogin by remember { mutableStateOf(true) }

    val lifecycleOwner = LocalLifecycleOwner.current

    fun stopPlayer() {
        player?.release()
        player = null
    }

    fun playChannel(channel: LiveChannel) {
        selectedChannel = channel
        stopPlayer()
        val streamUrl = buildLiveUrl(server, username, password, channel.id)
        player = ExoPlayer.Builder(context).build().also { exo ->
            exo.setMediaItem(MediaItem.fromUri(streamUrl))
            exo.prepare()
            exo.playWhenReady = true
            exo.addListener(object : Player.Listener {
                override fun onPlayerError(error: PlaybackException) {
                    status = "Yayın oynatılamadı: ${error.errorCodeName}"
                }
            })
        }
        status = "Oynatılıyor: ${channel.name}"
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player?.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            player?.release()
            player = null
        }
    }

    BackHandler(enabled = connected && selectedChannel != null) {
        stopPlayer()
        selectedChannel = null
        status = "Kanal seçin."
    }

    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Navy, surface = Panel, primary = Accent,
            onBackground = Color.White, onSurface = Color.White
        )
    ) {
        Box(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF321052), Navy)))
        ) {
            if (!connected) {
                LoginScreen(
                    server = server, onServer = { server = it },
                    providerName = providerName, onProviderName = { providerName = it },
                    useCustomProvider = useCustomProvider,
                    onUseCustomProvider = { useCustomProvider = it },
                    providers = providers,
                    onSelectProvider = { profile ->
                        providerName = profile.name
                        server = profile.server
                        useCustomProvider = true
                    },
                    onSaveProvider = {
                        val name = providerName.trim()
                        val address = server.trim()
                        if (name.isNotBlank() && address.isNotBlank()) {
                            val updated = (providers.filterNot { it.name.equals(name, true) } + ProviderProfile(name, address))
                            providers = updated
                            saveProviderProfiles(context, updated)
                            status = "'$name' sağlayıcısı kaydedildi."
                        }
                    },
                    username = username, onUsername = { username = it },
                    password = password, onPassword = { password = it },
                    busy = busy, status = status,
                    onConnect = {
                        val activeServer = if (useCustomProvider) server else DEFAULT_PROVIDER_URL
                        scope.launch {
                            busy = true
                            status = "Sunucu doğrulanıyor ve canlı TV listesi alınıyor..."
                            try {
                                val result = withContext(Dispatchers.IO) {
                                    XtreamRepository.connect(activeServer, username, password)
                                }
                                categories = result.first
                                channels = result.second
                                connected = true
                                showLogin = false
                                selectedCategory = "all"
                                status = "${channels.size} canlı kanal yüklendi."
                            } catch (e: Exception) {
                                status = e.message ?: "Bağlantı kurulamadı."
                            } finally {
                                busy = false
                            }
                        }
                    }
                )
            } else {
                LiveTvScreen(
                    categories = categories,
                    channels = channels.filter {
                        selectedCategory == "all" || it.categoryId == selectedCategory
                    },
                    selectedCategory = selectedCategory,
                    selectedChannel = selectedChannel,
                    player = player,
                    status = status,
                    onCategory = { selectedCategory = it },
                    onChannel = { playChannel(it) },
                    onDisconnect = {
                        stopPlayer()
                        connected = false
                        selectedChannel = null
                        status = "Bağlantı kesildi."
                    }
                )
            }
        }
    }
}

@Composable
private fun LoginScreen(
    server: String, onServer: (String) -> Unit,
    providerName: String, onProviderName: (String) -> Unit,
    useCustomProvider: Boolean, onUseCustomProvider: (Boolean) -> Unit,
    providers: List<ProviderProfile>, onSelectProvider: (ProviderProfile) -> Unit,
    onSaveProvider: () -> Unit,
    username: String, onUsername: (String) -> Unit,
    password: String, onPassword: (String) -> Unit,
    busy: Boolean, status: String, onConnect: () -> Unit
) {
    Column(
        Modifier.fillMaxSize().verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(color = Accent.copy(alpha = 0.15f), shape = RoundedCornerShape(22.dp)) {
            Image(painter = painterResource(R.drawable.ic_pro_iptv), contentDescription = "PRO IPTV", modifier = Modifier.size(108.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text("PRO IPTV", fontSize = 30.sp, fontWeight = FontWeight.ExtraBold,
            color = Color.White, letterSpacing = 2.sp)
        Text("Canlı TV", color = Muted, fontSize = 14.sp)
        Spacer(Modifier.height(26.dp))
        Card(
            modifier = Modifier.fillMaxWidth().widthIn(max = 520.dp),
            colors = CardDefaults.cardColors(containerColor = Panel),
            shape = RoundedCornerShape(22.dp)
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                Text("Hesabınızla giriş yapın", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = !useCustomProvider,
                        onClick = { onUseCustomProvider(false) },
                        label = { Text("Varsayılan sağlayıcı") }
                    )
                    Spacer(Modifier.width(8.dp))
                    FilterChip(
                        selected = useCustomProvider,
                        onClick = { onUseCustomProvider(true) },
                        label = { Text("Başka sağlayıcı") }
                    )
                }
                if (useCustomProvider) {
                    if (providers.isNotEmpty()) {
                        Text("Kayıtlı sağlayıcılar", color = Muted, fontSize = 12.sp)
                        providers.forEach { profile ->
                            TextButton(onClick = { onSelectProvider(profile) }) {
                                Text("${profile.name}  •  ${profile.server}")
                            }
                        }
                    }
                    OutlinedTextField(
                        value = providerName, onValueChange = onProviderName,
                        label = { Text("Sağlayıcı adı") }, singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = server, onValueChange = onServer,
                        label = { Text("Sunucu adresi") },
                        placeholder = { Text("https://sunucu-adresi:port") },
                        singleLine = true, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = onSaveProvider,
                        enabled = providerName.isNotBlank() && server.isNotBlank(),
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Sağlayıcıyı kaydet") }
                } else if (DEFAULT_PROVIDER_URL.isBlank()) {
                    Text(
                        "Varsayılan sağlayıcı adresi uygulama dağıtılmadan önce yapılandırılmalı.",
                        color = Muted, fontSize = 12.sp
                    )
                }
                OutlinedTextField(
                    value = username, onValueChange = onUsername,
                    label = { Text("Kullanıcı adı") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password, onValueChange = onPassword,
                    label = { Text("Şifre") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = onConnect, enabled = !busy &&
                        (if (useCustomProvider) server.isNotBlank() else DEFAULT_PROVIDER_URL.isNotBlank()) &&
                        username.isNotBlank() && password.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    if (busy) CircularProgressIndicator(
                        modifier = Modifier.size(20.dp), strokeWidth = 2.dp
                    ) else Text("BAĞLAN", fontWeight = FontWeight.Bold)
                }
                Text(status, color = Muted, fontSize = 12.sp)
                Text(
                    "Varsayılan sağlayıcıda yalnızca kullanıcı adı ve şifre gerekir. Başka sağlayıcı için adresi bir kez kaydedin.",
                    color = Muted, fontSize = 11.sp
                )
                Text(
                    "Yalnızca kullanma yetkiniz olan yayın hesaplarını bağlayın.",
                    color = Muted, fontSize = 11.sp
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("PRO IPTV  •  v0.4.0", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun LiveTvScreen(
    categories: List<LiveCategory>,
    channels: List<LiveChannel>,
    selectedCategory: String,
    selectedChannel: LiveChannel?,
    player: ExoPlayer?,
    status: String,
    onCategory: (String) -> Unit,
    onChannel: (LiveChannel) -> Unit,
    onDisconnect: () -> Unit
) {
    val wide = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= 800
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("PRO IPTV", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold)
                Text("CANLI TV", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            TextButton(onClick = onDisconnect) { Text("Çıkış yap") }
        }
        Spacer(Modifier.height(10.dp))
        if (wide) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(0.85f)) {
                    Text("Kategoriler", color = Muted, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        item {
                            CategoryRow("Tüm kanallar", selectedCategory == "all") { onCategory("all") }
                        }
                        items(categories) { category ->
                            CategoryRow(category.name, selectedCategory == category.id) {
                                onCategory(category.id)
                            }
                        }
                    }
                }
                Column(Modifier.weight(1.15f)) {
                    Text("Kanallar (${channels.size})", color = Muted, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        items(channels) { channel ->
                            ChannelRow(channel, selectedChannel?.id == channel.id) { onChannel(channel) }
                        }
                    }
                }
                Column(Modifier.weight(1.8f)) {
                    Text(selectedChannel?.name ?: "Canlı yayın", color = Color.White,
                        fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    PlayerSurface(player, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                    Spacer(Modifier.height(8.dp))
                    Text(status, color = Muted, fontSize = 12.sp)
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                PlayerSurface(player, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                Spacer(Modifier.height(8.dp))
                Text(selectedChannel?.name ?: "Bir kanal seçin", color = Color.White,
                    fontWeight = FontWeight.Bold)
                Text(status, color = Muted, fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(selected = selectedCategory == "all",
                            onClick = { onCategory("all") }, label = { Text("Tümü") })
                    }
                    items(categories) { category ->
                        FilterChip(selected = selectedCategory == category.id,
                            onClick = { onCategory(category.id) }, label = { Text(category.name) })
                    }
                }
                Spacer(Modifier.height(6.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    items(channels) { channel ->
                        ChannelRow(channel, selectedChannel?.id == channel.id) { onChannel(channel) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CategoryRow(name: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) Accent.copy(alpha = 0.22f) else Panel,
        shape = RoundedCornerShape(9.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).focusable()
    ) {
        Text(name, color = if (selected) Accent else Color.White,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp), fontSize = 13.sp)
    }
}

@Composable
private fun ChannelRow(channel: LiveChannel, selected: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (selected) Accent.copy(alpha = 0.22f) else Panel,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).focusable()
    ) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("▶", color = Accent, fontSize = 13.sp)
            Spacer(Modifier.width(10.dp))
            Text(channel.name, color = Color.White, fontSize = 13.sp, maxLines = 2)
        }
    }
}

@Composable
private fun PlayerSurface(player: ExoPlayer?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    AndroidView(
        modifier = modifier.background(Color.Black, RoundedCornerShape(12.dp)),
        factory = {
            PlayerView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                useController = true
                this.player = player
            }
        },
        update = { it.player = player }
    )
}

private fun loadProviderProfiles(context: android.content.Context): List<ProviderProfile> {
    val raw = context.getSharedPreferences("pro_iptv", android.content.Context.MODE_PRIVATE)
        .getString("provider_profiles", "[]") ?: "[]"
    return try {
        val array = JSONArray(raw)
        buildList {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val name = item.optString("name")
                val server = item.optString("server")
                if (name.isNotBlank() && server.isNotBlank()) add(ProviderProfile(name, server))
            }
        }
    } catch (_: Exception) { emptyList() }
}

private fun saveProviderProfiles(context: android.content.Context, profiles: List<ProviderProfile>) {
    val array = JSONArray()
    profiles.forEach { profile ->
        array.put(JSONObject().put("name", profile.name).put("server", profile.server))
    }
    context.getSharedPreferences("pro_iptv", android.content.Context.MODE_PRIVATE)
        .edit().putString("provider_profiles", array.toString()).apply()
}

private object XtreamRepository {
    suspend fun connect(
        rawServer: String,
        username: String,
        password: String
    ): Pair<List<LiveCategory>, List<LiveChannel>> {
        val base = normalizeBase(rawServer)
        val authUrl = endpoint(base, username, password, null)
        val auth = getJson(authUrl)
        val userInfo = auth.optJSONObject("user_info")
            ?: throw IllegalStateException("Sunucu geçerli Xtream Codes yanıtı vermedi.")
        if (userInfo.optString("auth") != "1") {
            throw IllegalStateException("Kullanıcı adı veya şifre doğrulanamadı.")
        }
        val status = userInfo.optString("status")
        if (status.isNotBlank() && !status.equals("Active", true)) {
            throw IllegalStateException("Hesap durumu aktif değil: $status")
        }

        val categoryJson = getArray(endpoint(base, username, password, "get_live_categories"))
        val streamJson = getArray(endpoint(base, username, password, "get_live_streams"))

        val categories = buildList {
            for (i in 0 until categoryJson.length()) {
                val obj = categoryJson.optJSONObject(i) ?: continue
                add(LiveCategory(
                    id = obj.optString("category_id"),
                    name = obj.optString("category_name").ifBlank { "Diğer" }
                ))
            }
        }
        val streams = buildList {
            for (i in 0 until streamJson.length()) {
                val obj = streamJson.optJSONObject(i) ?: continue
                val id = obj.optString("stream_id")
                if (id.isBlank() || id == "null") continue
                add(LiveChannel(
                    id = id,
                    name = obj.optString("name").ifBlank { "Kanal $id" },
                    categoryId = obj.optString("category_id"),
                    icon = obj.optString("stream_icon")
                ))
            }
        }
        if (streams.isEmpty()) throw IllegalStateException("Sunucuda canlı TV kanalı bulunamadı.")
        return categories to streams
    }

    private fun getJson(url: String): JSONObject =
        JSONObject(download(url))

    private fun getArray(url: String): JSONArray =
        JSONArray(download(url))

    private fun download(urlString: String): String {
        val connection = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "PRO-IPTV/0.3 Android")
        }
        try {
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("Sunucu HTTP $code yanıtı verdi.")
            }
            return body
        } finally {
            connection.disconnect()
        }
    }
}

private fun normalizeBase(raw: String): String {
    var value = raw.trim().trimEnd('/')
    if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) {
        value = "http://$value"
    }
    val uri = Uri.parse(value)
    if (uri.host.isNullOrBlank()) throw IllegalArgumentException("Sunucu adresi geçersiz.")
    return value
}

private fun endpoint(base: String, user: String, pass: String, action: String?): String {
    fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    val query = "username=${enc(user)}&password=${enc(pass)}" +
        if (action == null) "" else "&action=${enc(action)}"
    return "$base/player_api.php?$query"
}

private fun buildLiveUrl(base: String, user: String, pass: String, streamId: String): String {
    fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    return "${base.trimEnd('/')}/live/${enc(user)}/${enc(pass)}/$streamId.ts"
}
