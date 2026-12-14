package com.doodle.takip

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.location.Location
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Hedefe yol tarifi/navigasyon başlat (Google Maps; yoksa tarayıcı bağlantısı). */
fun openDirections(context: Context, lat: Double, lon: Double) {
    val nav = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("google.navigation:q=$lat,$lon&mode=d")).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(nav)
        return
    } catch (_: Exception) {
    }
    try {
        val web = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/maps/dir/?api=1&destination=$lat,$lon")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(web)
    } catch (_: Exception) {
        Toast.makeText(context, "Harita uygulaması açılamadı", Toast.LENGTH_SHORT).show()
    }
}

@Composable
fun SketchCard(
    modifier: Modifier = Modifier,
    bg: Color = Color.White,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier)
            .border(2.dp, Ui.Ink, RoundedCornerShape(18.dp))
            .padding(14.dp)
    ) { content() }
}

@Composable
fun AvatarDot(name: String, color: Color, size: Int = 44) {
    Box(
        modifier = Modifier.size(size.dp)
            .clip(CircleShape)
            .background(color)
            .border(2.dp, Ui.Ink, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            name.trim().firstOrNull()?.uppercase() ?: "?",
            color = Color.White, fontSize = (size * 0.45).sp, fontWeight = FontWeight.Black
        )
    }
}

fun lastSeenText(receivedMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - receivedMs) / 1000).coerceAtLeast(0)
    return when {
        diffSec < 20 -> "şimdi"
        diffSec < 90 -> "az önce"
        diffSec < 3600 -> "${diffSec / 60} dk önce"
        else -> "${diffSec / 3600} sa önce"
    }
}

fun formatClock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

@Composable
fun FriendsScreen(
    onShowFriendOnMap: (Friend) -> Unit,
    onShowVehicleHistory: (SavedTrack) -> Unit = {},
    onShareCode: () -> Unit,
    initialOpenPeerId: String? = null
) {
    val context = LocalContext.current
    val sharing by FriendsManager.sharing.collectAsState()
    val myCode by FriendsManager.myCode.collectAsState()
    val subscriptions by FriendsManager.subscriptions.collectAsState()
    val myName by FriendsManager.myName.collectAsState()
    val friendMap by FriendsManager.friends.collectAsState()
    val messages by FriendsManager.messages.collectAsState()
    val connected by FriendsManager.connected.collectAsState()
    val loggedIn by AccountSync.loggedIn.collectAsState()
    val accountEmail by AccountSync.accountEmail.collectAsState()
    val scope = rememberCoroutineScope()
    var showAccount by remember { mutableStateOf(false) }
    val current by TrackerState.currentLocation.collectAsState()

    var nameField by remember(myName) { mutableStateOf(myName) }
    var joinCode by remember { mutableStateOf("") }
    var openPeerId by remember(initialOpenPeerId) { mutableStateOf(initialOpenPeerId) }
    var confirmRemoveId by remember { mutableStateOf<String?>(null) }
    var confirmRemoveCode by remember { mutableStateOf<String?>(null) }
    var openFriendId by remember { mutableStateOf<String?>(null) } // isme dokununca açılır/kapanır
    var period by remember { mutableIntStateOf(0) } // 0 günlük, 1 haftalık, 2 aylık
    val dailySteps by StepStore.daily.collectAsState()

    LaunchedEffect(initialOpenPeerId) {
        if (initialOpenPeerId != null) openPeerId = initialOpenPeerId
    }

    // Sohbet açıkken o kişinin mesajları okundu işaretlenir, bildirim susar
    DisposableEffect(openPeerId) {
        FriendsManager.openChatPeerId = openPeerId
        FriendsManager.chatScreenVisible = openPeerId != null
        if (openPeerId != null) {
            FriendsManager.markPeerRead(openPeerId!!)
            val pid = openPeerId!!
            scope.launch { AccountSync.fetchAndMergeChat(pid) }
        }
        onDispose {
            if (FriendsManager.openChatPeerId == openPeerId) FriendsManager.openChatPeerId = null
            if (openPeerId != null) FriendsManager.chatScreenVisible = false
        }
    }

    val friendList = friendMap.values.sortedBy { it.name.lowercase() }
    // Kodu girilmiş ama henüz bağlanmamış kişiler de aynı listede kart olarak görünür
    val pendingSubs = subscriptions.filter { code -> friendList.none { it.code == code } }
    val now = System.currentTimeMillis()

    // ---------- Kişiye özel sohbet görünümü ----------
    val peer = openPeerId
    if (peer != null) {
        ChatView(
            peerId = peer,
            friend = friendMap[peer],
            allMessages = messages,
            current = current,
            onBack = { openPeerId = null },
            onShowOnMap = {
                friendMap[peer]?.let { f ->
                    onShowFriendOnMap(f)
                    openPeerId = null
                }
            }
        )
        return
    }

    // ---------- Genel görünüm: profil, kod, arkadaş listesi ----------
    Column(
        modifier = Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        SketchCard {
            var openCode by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { openCode = !openCode },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("👤 Kodum ve Hesabım", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                Text(if (openCode) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
            }
            if (openCode) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AvatarDot(nameField.ifBlank { "Ben" }, Ui.Blue, 48)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Görünen adım", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B))
                    OutlinedTextField(
                        value = nameField,
                        onValueChange = { nameField = it.take(24) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Spacer(Modifier.width(10.dp))
                SketchButton("Kaydet", Ui.Green, modifier = Modifier.width(86.dp), fontSize = 13) {
                    FriendsManager.saveName(nameField)
                    AccountSync.enqueueProfile(nameField)
                    FriendsManager.publishForce()
                    Toast.makeText(context, "✓ Adın kaydedildi", Toast.LENGTH_SHORT).show()
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("SENİN KODUN", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B))
            if (myCode.isEmpty()) {
                Text("Kodun hazırlanıyor…", fontSize = 14.sp, color = Ui.Ink)
            } else {
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Ui.Paper)
                        .border(2.dp, Ui.Ink, RoundedCornerShape(12.dp))
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(myCode.uppercase(), fontSize = 22.sp, fontWeight = FontWeight.Black, color = Ui.Ink, fontFamily = FontFamily.Monospace)
                }
            }
            Spacer(Modifier.height(10.dp))
            var showChangeConfirm by remember { mutableStateOf(false) }
            var codeChanged by remember { mutableStateOf(FriendsManager.codeChangedOnce()) }
            Text(
                if (codeChanged) "🔒 Kodun kalıcıdır, hiç değişmez" else "🔒 Kodun yalnızca BİR kez değiştirilebilir, sonra kalıcıdır",
                fontSize = 12.sp, color = Color(0xFF6B6257),
                modifier = Modifier.padding(top = 6.dp)
            )
            if (!codeChanged) {
                Spacer(Modifier.height(6.dp))
                SketchButton("✏️ Kodumu Belirle (1 kez)", Ui.Blue, Color.White, modifier = Modifier.width(230.dp), fontSize = 12, heightDp = 36) {
                    showChangeConfirm = true
                }
            }
            var customCode by remember { mutableStateOf("") }
            if (showChangeConfirm) {
                AlertDialog(
                    onDismissRequest = { showChangeConfirm = false },
                    title = { Text("Kodunu Belirle") },
                    text = {
                        Column {
                            Text("Kodun yalnızca BİR kez değiştirilebilir. Eski kodun geçersiz olur; arkadaşların yeni kodunu tekrar eklemeli.")
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(
                                value = customCode,
                                onValueChange = { customCode = it.take(24) },
                                label = { Text("İstediğin kod (örn: ferit61)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text("Boş bırakırsan rastgele kod üretilir. En az 4 karakter, harf/rakam.", fontSize = 12.sp, color = Color(0xFF6B6257))
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            val desired = customCode.trim()
                            if (desired.isNotEmpty() && FriendsManager.normalizeCode(desired).length < 4) {
                                Toast.makeText(context, "Kod en az 4 karakter olmalı", Toast.LENGTH_SHORT).show()
                                return@TextButton
                            }
                            showChangeConfirm = false
                            scope.launch {
                                var taken = false
                                if (desired.isNotEmpty()) {
                                    try {
                                        val q = java.net.URLEncoder.encode(FriendsManager.normalizeCode(desired), "UTF-8")
                                        val resp = AccountSync.dbGet("code_lookup", "code=$q")
                                        taken = resp.optBoolean("found", false)
                                    } catch (_: Exception) {
                                    }
                                }
                                if (taken) {
                                    Toast.makeText(context, "Bu kod kullanılıyor, başka bir şey deneyin", Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                val nc = FriendsManager.changeCodeOnce(desired.ifEmpty { null })
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                    if (nc != null) {
                                        codeChanged = true
                                        Toast.makeText(context, "Yeni kodun: ${nc.uppercase()} — arkadaşlarına gönder!", Toast.LENGTH_LONG).show()
                                    } else {
                                        Toast.makeText(context, "Kod yalnızca bir kez değiştirilebilir", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }) { Text("Evet, Değiştir") }
                    },
                    dismissButton = {
                        TextButton(onClick = { showChangeConfirm = false }) { Text("Vazgeç") }
                    }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SketchButton("📋 Kopyala", Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                    if (myCode.isEmpty()) {
                        Toast.makeText(context, "Kod henüz hazır değil", Toast.LENGTH_SHORT).show()
                    } else {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("ONT TAKİP kodu", myCode.uppercase()))
                        Toast.makeText(context, "Kod kopyalandı 📋", Toast.LENGTH_SHORT).show()
                    }
                }
                SketchButton("✉ Gmail", Ui.Yellow, modifier = Modifier.weight(1f), fontSize = 13) {
                    if (myCode.isEmpty()) {
                        Toast.makeText(context, "Kod henüz hazır değil", Toast.LENGTH_SHORT).show()
                    } else onShareCode()
                }
                SketchButton("📤 Paylaş", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13) {
                    if (myCode.isEmpty()) {
                        Toast.makeText(context, "Kod henüz hazır değil", Toast.LENGTH_SHORT).show()
                    } else {
                        shareTextAnyApp(
                            context,
                            "ONT TAKİP Kodum: ${myCode.uppercase()}",
                            "ONT TAKİP kodum: ${myCode.uppercase()}\n\nUygulamayı indirip bu kodu girerseniz konumumu görebilirsiniz.\nİndirme: https://github.com/ailantus/ont-takip/releases/latest"
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SketchButton("📤 Konumu Paylaş", Ui.Green, modifier = Modifier.weight(1f), fontSize = 12) {
                    val loc = TrackerState.currentLocation.value
                    if (loc == null) {
                        Toast.makeText(context, "Konum henüz bulunamadı", Toast.LENGTH_SHORT).show()
                    } else {
                        val (s, b) = buildCurrentLocationShare(loc)
                        shareTextAnyApp(context, s, b)
                    }
                }
                SketchButton("📲 Uygulamayı Paylaş", Ui.Blue, Color.White, modifier = Modifier.weight(1f), fontSize = 12) {
                    shareAppFile(context)
                }
            }
            Spacer(Modifier.height(10.dp))
            if (loggedIn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "☁️ $accountEmail",
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    SketchButton("Çıkış", Color.White, modifier = Modifier.width(92.dp), fontSize = 12, heightDp = 38) {
                        AccountSync.logout()
                        Toast.makeText(context, "Çıkış yapıldı (yerel mod)", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                SketchButton("👤 Hesap ile giriş yap", Ui.Yellow, modifier = Modifier.fillMaxWidth(), fontSize = 14, heightDp = 44) {
                    showAccount = true
                }
            }
            }
        }

        // Araç GPS'i (iTrackSafe / GPS51)
        SketchCard {
            val linked by FriendsManager.vehicleLinked.collectAsState()
            val linkedDevice by FriendsManager.vehicleDeviceId.collectAsState()
            var gUser by remember { mutableStateOf("") }
            var gPass by remember { mutableStateOf("") }
            var gDevice by remember { mutableStateOf("") }
            var gBusy by remember { mutableStateOf(false) }
            var openVehicle by remember { mutableStateOf(false) }
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openVehicle = !openVehicle },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("🚗 Arabam (GPS cihazı)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                        Text(
                            if (linked) "🟢 Bağlı: $linkedDevice — araç haritada görünür"
                            else "iTrackSafe hesabınızı girin; araç konumunuz haritada görünsün",
                            fontSize = 13.sp, color = Color(0xFF6B6257)
                        )
                    }
                    Text(if (openVehicle) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                }
                if (openVehicle) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = gUser, onValueChange = { gUser = it },
                    label = { Text("iTrackSafe kullanıcı adı") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = gPass, onValueChange = { gPass = it },
                    label = { Text("iTrackSafe şifresi") }, singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = gDevice, onValueChange = { gDevice = it.take(32) },
                    label = { Text("Cihaz ID (örn: 34BAS569)") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SketchButton(if (gBusy) "Bağlanıyor…" else "🚗 Aracı Bağla", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                        if (gBusy) return@SketchButton
                        if (gUser.isBlank() || gPass.isBlank() || gDevice.isBlank()) {
                            Toast.makeText(context, "Kullanıcı adı, şifre ve cihaz ID gerekli", Toast.LENGTH_LONG).show()
                            return@SketchButton
                        }
                        gBusy = true
                        FriendsManager.setVehicleLink(gUser, gPass, gDevice) { err ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                gBusy = false
                                if (err != null) {
                                    Toast.makeText(context, "Bağlantı başarısız: $err", Toast.LENGTH_LONG).show()
                                } else {
                                    Toast.makeText(context, "🚗 Araç bağlandı — haritada görünecek", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    if (linked) {
                        SketchButton("Bağlantıyı Kes", Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                            FriendsManager.clearVehicleLink()
                            Toast.makeText(context, "Araç bağlantısı kesildi", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                }
            }
        }

        SketchCard {
            var openShare by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { openShare = !openShare },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Konum + mesaj paylaşımı", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    Text(
                        when {
                            subscriptions.isNotEmpty() && connected -> "🟢 Bağlı — arkadaşların seni görüyor"
                            subscriptions.isNotEmpty() -> "🟡 Bağlanılıyor…"
                            else -> "🟢 Açık — kodunuzu ekleyenler sizi görür"
                        },
                        fontSize = 13.sp, color = Color(0xFF6B6257)
                    )
                }
                Text(if (openShare) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
            }
            if (openShare) {
            Spacer(Modifier.height(10.dp))
            SketchButton("🔔 Bildirim ayarları (ses + ekranda gösterme)", Ui.Yellow, modifier = Modifier.fillMaxWidth(), fontSize = 13) {
                try {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, "Ayarlar açılamadı", Toast.LENGTH_SHORT).show()
                }
            }
            Text(
                "Mesajlar sesli bildirimle gelir. Açılır (heads-up) görünüm için ayarlardan bildirime izin verin.",
                fontSize = 11.sp, color = Color(0xFF8A7F6B)
            )
            }
        }

        // ---------- Adım yarışı ----------
        SketchCard(bg = Ui.SoftYellow) {
            var openSteps by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { openSteps = !openSteps },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("🏆 Adım Yarışı", fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink, modifier = Modifier.weight(1f))
                Text(if (openSteps) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
            }
            if (openSteps) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SketchButton("Günlük", if (period == 0) Ui.Yellow else Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 40) { period = 0 }
                SketchButton("Haftalık", if (period == 1) Ui.Yellow else Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 40) { period = 1 }
                SketchButton("Aylık", if (period == 2) Ui.Yellow else Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 40) { period = 2 }
            }
            Spacer(Modifier.height(10.dp))
            val totals = StepStore.totals()
            val myPeriodSteps = when (period) { 0 -> totals.first; 1 -> totals.second; else -> totals.third }
            val entries = mutableListOf<Pair<Friend?, Int>>()
            entries.add(null to myPeriodSteps)
            friendList.forEach { f ->
                entries.add(f to when (period) { 0 -> f.stepsToday; 1 -> f.stepsWeek; else -> f.stepsMonth })
            }
            val ranked = entries.sortedByDescending { it.second }
            val maxSteps = ranked.maxOfOrNull { it.second } ?: 0
            if (ranked.all { it.second == 0 }) {
                Text(
                    "Henüz adım verisi yok — yürüyüş takibi başlatın; arkadaş ekleyince yarış başlar. 👣",
                    fontSize = 13.sp, color = Color(0xFF6B6257)
                )
            } else {
                ranked.forEachIndexed { idx, entry ->
                    val friend = entry.first
                    val stepsVal = entry.second
                    val isMe = friend == null
                    val dispName = if (isMe) "${FriendsManager.myDisplayName()} (sen)" else friend!!.name
                    val medalColor = when (idx) {
                        0 -> Color(0xFFFFD700)
                        1 -> Color(0xFFD9D9D9)
                        2 -> Color(0xFFE8A87C)
                        else -> Color.White
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier.size(30.dp).clip(CircleShape).background(medalColor).border(2.dp, Ui.Ink, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("${idx + 1}", fontSize = 13.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                        }
                        Spacer(Modifier.width(8.dp))
                        AvatarDot(dispName, if (isMe) Ui.Blue else Color(friendColorForId(friend!!.id)), 36)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    dispName,
                                    modifier = Modifier.weight(1f),
                                    fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis
                                )
                                Text("${formatSteps(stepsVal)} adım", fontSize = 14.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                            }
                            Spacer(Modifier.height(3.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(50)).background(Color(0xFFE8D9B0))
                            ) {
                                if (maxSteps > 0 && stepsVal > 0) {
                                    Box(
                                        modifier = Modifier.fillMaxWidth(stepsVal.toFloat() / maxSteps).height(8.dp)
                                            .clip(RoundedCornerShape(50))
                                            .background(if (isMe) Ui.Green else Color(friendColorForId(friend!!.id)))
                                    )
                                }
                            }
                        }
                    }
                    if (idx < ranked.lastIndex) Spacer(Modifier.height(10.dp))
                }
            }
            }
        }

        SketchCard {
            var openAdd by remember { mutableStateOf(false) }
            Row(
                modifier = Modifier.fillMaxWidth().clickable { openAdd = !openAdd },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Kişi Ekle (onun kodunu gir)", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    Text(
                        "Kodunu girdiğin kişiyi hemen görürsün, onay gerekmez. Karşılıklı görünmek için o da senin kodunu girmeli.",
                        fontSize = 12.sp, color = Color(0xFF6B6257)
                    )
                }
                Text(if (openAdd) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
            }
            if (openAdd) {
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = joinCode,
                    onValueChange = { joinCode = it.uppercase().take(16) },
                    label = { Text("Kişinin kodu") },
                    placeholder = { Text("Örn: AB3K9PXQ") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                SketchButton("Ekle", Ui.Green, modifier = Modifier.width(96.dp), fontSize = 15) {
                    val err = FriendsManager.addSubscription(joinCode)
                    if (err != null) {
                        Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                    } else {
                        if (!sharing) FriendsManager.setSharing(true)
                        Toast.makeText(context, "✓ Eklendi: ${joinCode.trim().uppercase()} — kişi de senin kodunu girince birbirinizi görürsünüz", Toast.LENGTH_LONG).show()
                        joinCode = ""
                    }
                }
            }
            }
        }

        var openFriends by remember { mutableStateOf(false) }
        Row(
            modifier = Modifier.fillMaxWidth().clickable { openFriends = !openFriends },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Arkadaşların (${friendList.size + pendingSubs.size})", fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink, modifier = Modifier.weight(1f))
            Text(if (openFriends) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
        }
        if (openFriends) {
        if (friendList.isEmpty() && pendingSubs.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Canvas(modifier = Modifier.size(90.dp)) {
                    drawCircle(
                        color = Ui.Ink,
                        style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f), 0f))
                    )
                }
                Spacer(Modifier.height(10.dp))
                Text("Henüz çevrimiçi arkadaş yok", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, textAlign = TextAlign.Center)
                Text(
                    "Kodunu bir arkadaşınla paylaş; o da kodu girip paylaşımı açınca ikiniz de haritada birbirinizi görürsünüz.",
                    fontSize = 13.sp, color = Color(0xFF6B6257), textAlign = TextAlign.Center
                )
            }
        } else {
            for (friend in friendList) {
                val unreadPeer = messages.count { it.peerId == friend.id && !it.mine && !it.read }
                val distText = current?.let { me ->
                    if (me.lat == 0.0 && me.lon == 0.0) ""
                    else {
                        val res = FloatArray(1)
                        Location.distanceBetween(me.lat, me.lon, friend.lat, friend.lon, res)
                        " • ${formatDistance(res[0].toDouble())} uzakta"
                    }
                } ?: ""
                val stale = now - friend.receivedMs > 10 * 60 * 1000
                val cardOpen = openFriendId == friend.id
                SketchCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable {
                            openFriendId = if (cardOpen) null else friend.id
                            if (!cardOpen) confirmRemoveId = null
                        },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AvatarDot(friend.name, Color(friendColorForId(friend.id)))
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(friend.name, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (unreadPeer > 0) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier.clip(RoundedCornerShape(50))
                                            .background(Ui.Coral)
                                            .border(1.5.dp, Ui.Ink, RoundedCornerShape(50))
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text("$unreadPeer", fontSize = 12.sp, fontWeight = FontWeight.Black, color = Color.White)
                                    }
                                }
                            }
                            Text(
                                "${if (stale) "⚪" else "🟢"} ${lastSeenText(friend.receivedMs)}$distText",
                                fontSize = 13.sp, color = Color(0xFF6B6257)
                            )
                            Text(
                                "${fmtCoord(friend.lat)}, ${fmtCoord(friend.lon)}",
                                fontSize = 11.sp, color = Color(0xFF8A7F6B), fontFamily = FontFamily.Monospace
                            )
                            if (friend.code == "vehicle") {
                                val vinfo = buildString {
                                    if (friend.vehicleStatus.isNotBlank()) append("🚗 ${friend.vehicleStatus}")
                                    if (friend.vehicleMoving && friend.vehicleSpeedKmh > 0) append(if (isNotEmpty()) " • " else "").append("${friend.vehicleSpeedKmh.toInt()} km/sa")
                                    if (friend.vehicleTotalKm > 0) append(if (isNotEmpty()) " • " else "").append("Toplam ${formatDistance(friend.vehicleTotalKm * 1000)}")
                                }
                                if (vinfo.isNotEmpty()) {
                                    Text(vinfo, fontSize = 12.sp, color = Color(0xFF6B6257), fontWeight = FontWeight.Bold)
                                }
                            } else if (friend.code.isNotEmpty()) {
                                Text(
                                    "Kod: ${friend.code.uppercase()}",
                                    fontSize = 11.sp, color = Color(0xFF8A7F6B), fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                        Text(if (cardOpen) "▲" else "▼", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    }
                    if (cardOpen) {
                    Spacer(Modifier.height(10.dp))
                    if (confirmRemoveId == friend.id) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SketchButton("🗑 Evet, Kaldır", Ui.Coral, Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                                FriendsManager.removeFriend(friend.id)
                                confirmRemoveId = null
                                Toast.makeText(context, "Kişi kaldırıldı", Toast.LENGTH_SHORT).show()
                            }
                            SketchButton("Vazgeç", Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                                confirmRemoveId = null
                            }
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (friend.code != "vehicle") {
                                SketchButton("💬 Mesajlaş", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13) {
                                    openPeerId = friend.id
                                }
                            } else {
                                SketchButton("🧭 Yol Tarifi", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13) {
                                    openDirections(context, friend.lat, friend.lon)
                                }
                            }
                            SketchButton("🗺 Haritada Göster", Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                                onShowFriendOnMap(friend)
                            }
                            SketchButton("🗑", Color.White, modifier = Modifier.width(54.dp), fontSize = 13) {
                                confirmRemoveId = friend.id
                            }
                        }
                        if (friend.code == "vehicle") {
                            Spacer(Modifier.height(8.dp))
                            SketchButton("📜 Bugünkü Araç Rotası", Ui.Blue, Color.White, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 42) {
                                Toast.makeText(context, "📜 Araç geçmişi yükleniyor…", Toast.LENGTH_SHORT).show()
                                FriendsManager.fetchVehicleHistory { pts ->
                                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                                        if (pts.size < 2) {
                                            Toast.makeText(context, "Henüz yeterli araç geçmişi yok — kayıt devam ediyor", Toast.LENGTH_LONG).show()
                                        } else {
                                            var distM = 0.0
                                            val res = FloatArray(1)
                                            for (i in 1 until pts.size) {
                                                Location.distanceBetween(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon, res)
                                                distM += res[0].toDouble()
                                            }
                                            val track = SavedTrack(
                                                id = "vehicle-history",
                                                startMs = pts.first().timeMs,
                                                endMs = pts.last().timeMs,
                                                distanceMeters = distM,
                                                durationMs = (pts.last().timeMs - pts.first().timeMs).coerceAtLeast(0L),
                                                points = pts,
                                                steps = 0
                                            )
                                            onShowVehicleHistory(track)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            }
            // Kodu girilmiş ama henüz bağlanmamış kişiler aynı listede kart olarak durur
            for (subCode in pendingSubs) {
                SketchCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AvatarDot("?", Color(0xFF9A917F), 44)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(subCode.uppercase(), fontSize = 16.sp, fontWeight = FontWeight.Black, color = Ui.Ink, fontFamily = FontFamily.Monospace)
                            Text(
                                "⏳ Konum bekleniyor — kişi uygulamayı açınca görünür",
                                fontSize = 12.sp, color = Color(0xFF6B6257)
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    if (confirmRemoveCode == subCode) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SketchButton("🗑 Evet, Kaldır", Ui.Coral, Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                                FriendsManager.removeSubscription(subCode)
                                confirmRemoveCode = null
                                Toast.makeText(context, "Kod kaldırıldı", Toast.LENGTH_SHORT).show()
                            }
                            SketchButton("Vazgeç", Color.White, modifier = Modifier.weight(1f), fontSize = 13) {
                                confirmRemoveCode = null
                            }
                        }
                    } else {
                        SketchButton("🗑 Kodu Kaldır", Color.White, modifier = Modifier.fillMaxWidth(), fontSize = 13) {
                            confirmRemoveCode = subCode
                        }
                    }
                }
            }
        }
        }
        Text(
            "💡 Bir arkadaşın kartına dokununca onunla sohbet açılır.",
            fontSize = 12.sp, color = Color(0xFF8A7F6B), textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(24.dp))
    }
    if (showAccount) {
        AccountDialog(onDismiss = { showAccount = false })
    }
}

/** Hesap girişi / kayıt penceresi (InfinityFree sunucusu). */
@Composable
private fun AccountDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var registerMode by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .border(2.dp, Ui.Ink, RoundedCornerShape(20.dp))
                .verticalScroll(rememberScrollState())
                .padding(18.dp)
        ) {
            Text(if (registerMode) "👤 Kayıt Ol" else "👤 Giriş Yap", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
            Spacer(Modifier.height(4.dp))
            Text(
                "Giriş yaparsanız kodlarınız, arkadaşlarınız ve adım geçmişiniz sunucuda saklanır.",
                fontSize = 13.sp, color = Color(0xFF6B6257)
            )
            if (registerMode) {
                Spacer(Modifier.height(12.dp))
                Text("Adınız", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    placeholder = { Text("örn: Ferit") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Spacer(Modifier.height(10.dp))
            Text("E-posta", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B))
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                placeholder = { Text("ornek@eposta.com") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Text("Şifre", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B))
            OutlinedTextField(
                value = pass,
                onValueChange = { pass = it },
                placeholder = { Text("En az 6 karakter") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth()
            )
            if (error != null) {
                Spacer(Modifier.height(8.dp))
                Text(error!!, fontSize = 12.sp, color = Ui.Coral)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SketchButton(
                    if (registerMode) "Zaten hesabın var mı? Giriş yap" else "Hesabın yok mu? Kayıt ol",
                    Color.White, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 44
                ) {
                    registerMode = !registerMode
                    error = null
                }
                SketchButton(
                    if (registerMode) "Kayıt Ol" else "Giriş Yap",
                    Ui.Green, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 44
                ) {
                    if (busy) return@SketchButton
                    if (email.isBlank() || pass.isBlank()) {
                        error = "E-posta ve şifre girin"
                        return@SketchButton
                    }
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            if (registerMode) {
                                AccountSync.register(name, email, pass)
                                Toast.makeText(context, "✓ Hesabın oluşturuldu! Kodun: ${FriendsManager.myCode.value.uppercase()}", Toast.LENGTH_LONG).show()
                            } else {
                                AccountSync.login(email, pass)
                                Toast.makeText(context, "✓ Hoş geldin!", Toast.LENGTH_SHORT).show()
                            }
                            busy = false
                            onDismiss()
                        } catch (e: Exception) {
                            busy = false
                            error = e.message ?: "Bir hata oluştu"
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            SketchButton("Kapat", Color.White, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 40) { onDismiss() }
        }
    }
}

/** Tek kişiyle sohbet ekranı. */
/** Mesaj metni: içindeki bağlantılar (örn. Buradayım konumu) tıklanabilir olur. */
@Composable
private fun ChatTextWithLinks(text: String, mine: Boolean, context: Context) {
    val urlRegex = Regex("""https?://[^\s]+""")
    val linkColor = if (mine) Color.White else Color(0xFF1565C0)
    val annotated = buildAnnotatedString {
        var last = 0
        for (m in urlRegex.findAll(text)) {
            if (m.range.first > last) append(text.substring(last, m.range.first))
            val url = m.value
            pushStringAnnotation(tag = "URL", annotation = url)
            withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                // Uzun Google Maps bağlantısını kısa ve net göster
                if (url.contains("google.com/maps")) append("📍 Konumu Haritada Gör") else append(url)
            }
            pop()
            last = m.range.last + 1
        }
        if (last < text.length) append(text.substring(last))
    }
    ClickableText(
        text = annotated,
        style = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, color = Ui.Ink),
        onClick = { offset ->
            val ann = annotated.getStringAnnotations(tag = "URL", start = offset, end = offset).firstOrNull()
            if (ann != null) {
                try {
                    val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(ann.item)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (e: Exception) {
                    Toast.makeText(context, "Harita açılamadı", Toast.LENGTH_SHORT).show()
                }
            }
        }
    )
}

@Composable
private fun ChatView(
    peerId: String,
    friend: Friend?,
    allMessages: List<ChatMessage>,
    current: TrackPoint?,
    onBack: () -> Unit,
    onShowOnMap: () -> Unit
) {
    val context = LocalContext.current
    val msgs = remember(allMessages, peerId) { allMessages.filter { it.peerId == peerId } }
    var input by remember(peerId) { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(msgs.size) {
        if (msgs.isNotEmpty()) {
            try { listState.animateScrollToItem(msgs.size - 1) } catch (_: Exception) {}
        }
    }

    val displayName = friend?.name ?: msgs.lastOrNull { !it.mine }?.senderName ?: "Arkadaş"
    val statusText = if (friend != null) {
        val dist = current?.let { me ->
            if (me.lat == 0.0 && me.lon == 0.0) ""
            else {
                val res = FloatArray(1)
                Location.distanceBetween(me.lat, me.lon, friend.lat, friend.lon, res)
                " • ${formatDistance(res[0].toDouble())} uzakta"
            }
        } ?: ""
        "${if (System.currentTimeMillis() - friend.receivedMs > 10 * 60 * 1000) "⚪" else "🟢"} ${lastSeenText(friend.receivedMs)}$dist"
    } else {
        "⚪ çevrimdışı olabilir"
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SketchCard(bg = Ui.SoftYellow) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SketchButton("←", Ui.Green, modifier = Modifier.width(58.dp), fontSize = 18) { onBack() }
                Spacer(Modifier.width(12.dp))
                AvatarDot(displayName, Color(friendColorForId(peerId)), 46)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(displayName, fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(statusText, fontSize = 12.sp, color = Color(0xFF6B6257), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (friend != null) {
                    SketchButton("🗺", Ui.Blue, Color.White, modifier = Modifier.width(58.dp), fontSize = 17) { onShowOnMap() }
                }
            }
        }

        if (msgs.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    "🧑‍🤝‍🧑 $displayName ile henüz mesaj yok\nİlk mesajı yaz! 👋",
                    fontSize = 15.sp, color = Color(0xFF6B6257), textAlign = TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(msgs, key = { it.tsMs.toString() + it.senderId + it.text }) { msg ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (msg.mine) Arrangement.End else Arrangement.Start
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(0.78f)
                                .clip(
                                    RoundedCornerShape(
                                        topStart = 16.dp, topEnd = 16.dp,
                                        bottomStart = if (msg.mine) 16.dp else 4.dp,
                                        bottomEnd = if (msg.mine) 4.dp else 16.dp
                                    )
                                )
                                .background(if (msg.mine) Ui.Green else Color.White)
                                .border(1.5.dp, Ui.Ink, RoundedCornerShape(16.dp))
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            ChatTextWithLinks(msg.text, msg.mine, context)
                            Text(
                                formatClock(msg.tsMs),
                                fontSize = 10.sp, color = Color(0xFF6B6257),
                                modifier = Modifier.align(Alignment.End)
                            )
                        }
                    }
                }
            }
        }

        Row(
            horizontalArrangement = Arrangement.End,
            modifier = Modifier.fillMaxWidth()
        ) {
            SketchButton("📍 Buradayım", Ui.Yellow, modifier = Modifier.width(132.dp), fontSize = 12, heightDp = 36) {
                Toast.makeText(context, "📍 Hassas konum alınıyor…", Toast.LENGTH_SHORT).show()
                FriendsManager.sendBuradayim(peerId) { err ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (err != null) {
                            Toast.makeText(context, err, Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(context, "📍 Konumun arkadaşına gönderildi", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it.take(500) },
                placeholder = { Text("Mesaj yaz…") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            SketchButton("Gönder ➤", Ui.Green, modifier = Modifier.width(92.dp), fontSize = 12) {
                val text = input.trim()
                if (text.isEmpty()) return@SketchButton
                if (FriendsManager.subscriptions.value.isEmpty()) {
                    Toast.makeText(context, "Önce bir kişinin kodunu ekleyin", Toast.LENGTH_LONG).show()
                    return@SketchButton
                }
                FriendsManager.sendChat(text, peerId)
                input = ""
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
