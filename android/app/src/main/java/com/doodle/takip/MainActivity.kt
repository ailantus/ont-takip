package com.doodle.takip

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

object Ui {
    val Paper = Color(0xFFFFF6E5)
    val Ink = Color(0xFF2B2B2B)
    val Coral = Color(0xFFFF6B6B)
    val Green = Color(0xFF3ECF8E)
    val Blue = Color(0xFF4D96FF)
    val Yellow = Color(0xFFFFD93D)
    val SoftYellow = Color(0xFFFFF1B8)
    val Card = Color.White
}

enum class Tab { HARITA, ARKADASLAR, GECMIS }

class MainActivity : ComponentActivity() {
    private var pendingTab by mutableStateOf<String?>(null)
    private var pendingPeer by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FriendsManager.init(applicationContext)
        AccountSync.init(applicationContext)
        StepStore.init(applicationContext)
        StepStore.register(applicationContext)
        pendingTab = intent?.getStringExtra("open_tab")
        pendingPeer = intent?.getStringExtra("open_peer")
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Ui.Coral, background = Ui.Paper, surface = Ui.Card, onBackground = Ui.Ink
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Ui.Paper) {
                    DoodleApp(tabRequest = pendingTab, peerRequest = pendingPeer)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingTab = intent.getStringExtra("open_tab")
        pendingPeer = intent.getStringExtra("open_peer")
    }

    override fun onResume() {
        super.onResume()
        FriendsManager.appForeground = true
        FriendsManager.openChatPeerId?.let { FriendsManager.markPeerRead(it) }
    }

    override fun onPause() {
        FriendsManager.appForeground = false
        super.onPause()
    }
}

/** Metni diğer uygulamalarla paylaş (WhatsApp, Telegram vb. paylaşım menüsü). */
fun shareTextAnyApp(context: Context, subject: String, body: String) {
    try {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        context.startActivity(Intent.createChooser(send, "Paylaş"))
    } catch (e: Exception) {
        Toast.makeText(context, "Paylaşılamadı", Toast.LENGTH_SHORT).show()
    }
}

/** ONT TAKİP APK'sını dosya olarak diğer uygulamalarla paylaş. */
fun shareAppFile(context: Context) {
    try {
        val src = java.io.File(context.applicationInfo.sourceDir)
        val dest = java.io.File(context.cacheDir, "ONT-Takip.apk")
        src.copyTo(dest, overwrite = true)
        val uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".fileprovider", dest)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.android.package-archive"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "ONT TAKİP")
            putExtra(Intent.EXTRA_TEXT, "ONT TAKİP konum takip uygulaması — indir: https://github.com/ailantus/ont-takip/releases/latest")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Uygulamayı paylaş"))
    } catch (e: Exception) {
        Toast.makeText(context, "Uygulama paylaşılamadı: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

fun permissionList(): Array<String> {
    val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
    if (Build.VERSION.SDK_INT >= 29) list.add(Manifest.permission.ACTIVITY_RECOGNITION)
    return list.toTypedArray()
}

fun primeLastLocation(context: Context) {
    if (!hasLocationPermission(context)) return
    try {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .firstNotNullOfOrNull { p -> try { lm.getLastKnownLocation(p) } catch (_: Exception) { null } }
        if (loc != null && TrackerState.currentLocation.value == null) {
            // Takip yokken sadece işaretçiyi yerleştirmek için:
            TrackerState.onLocation(loc)
        }
    } catch (_: Exception) {
    }
}

fun isLocationEnabled(context: Context): Boolean {
    return try {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
    } catch (_: Exception) {
        true
    }
}

@Composable
fun DoodleApp(tabRequest: String? = null, peerRequest: String? = null) {
    val context = LocalContext.current
    var tab by remember { mutableStateOf(if (tabRequest == "friends") Tab.ARKADASLAR else Tab.HARITA) }
    LaunchedEffect(tabRequest, peerRequest) {
        if (tabRequest == "friends") tab = Tab.ARKADASLAR
    }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var locationEnabled by remember { mutableStateOf(isLocationEnabled(context)) }
    var resumeTick by remember { mutableIntStateOf(0) }
    var savedTracks by remember { mutableStateOf(TrackStore.load(context)) }
    var viewingTrack by remember { mutableStateOf<SavedTrack?>(null) }
    var confirmDeleteId by remember { mutableStateOf<String?>(null) }
    var justSaved by remember { mutableStateOf(false) }
    var shareDraft by remember { mutableStateOf<ShareDraft?>(null) }

    var follow by remember { mutableStateOf(true) }
    var centerRequest by remember { mutableIntStateOf(0) }
    var zoomDelta by remember { mutableIntStateOf(0) }
    var focusPoint by remember { mutableStateOf<TrackPoint?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }

    val points by TrackerState.points.collectAsState()
    val current by TrackerState.currentLocation.collectAsState()
    val isTracking by TrackerState.isTracking.collectAsState()
    val isPaused by TrackerState.isPaused.collectAsState()
    val distance by TrackerState.distanceMeters.collectAsState()
    val speedKmh by TrackerState.currentSpeedKmh.collectAsState()
    val liveSteps by TrackerState.steps.collectAsState()
    val friendMap by FriendsManager.friends.collectAsState()
    val unreadCount by FriendsManager.unread.collectAsState()

    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isTracking) {
        while (true) {
            delay(500)
            nowTick = System.currentTimeMillis()
        }
    }

    // Uygulama her ön plana geldiğinde izin/konum/kayıt durumunu tazele
    DisposableEffect(context) {
        val owner = context as? androidx.lifecycle.LifecycleOwner
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumeTick++
                hasPermission = hasLocationPermission(context)
                locationEnabled = isLocationEnabled(context)
                savedTracks = TrackStore.load(context)
                // Arka planda konum/mesaj bildirimlerinin yaşaması için ön plan servisini canlı tut
                if (hasPermission) {
                    try { TrackingService.start(context) } catch (_: Exception) {}
                }
            }
        }
        owner?.lifecycle?.addObserver(observer)
        onDispose { owner?.lifecycle?.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasPermission = hasLocationPermission(context)
        if (hasPermission) {
            primeLastLocation(context)
            Toast.makeText(context, "Konum izni verildi 📍", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Konum izni olmadan takip yapılamaz", Toast.LENGTH_LONG).show()
        }
    }

    LaunchedEffect(resumeTick) {
        if (resumeTick > 0 && hasPermission) primeLastLocation(context)
    }

    // İlk açılışta izin iste (daha önce sorulmadıysa sistem gösterir)
    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(permissionList())
        else primeLastLocation(context)
    }

    // GitHub'dan yeni sürüm var mı denetle
    var updateAvailable by remember { mutableStateOf(false) }
    var updateDismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableStateOf(0f) }
    val updateScope = androidx.compose.runtime.rememberCoroutineScope()
    LaunchedEffect(Unit) {
        try {
            val remote = AppUpdate.fetchRemoteVersionCode()
            if (remote != null && remote > AppUpdate.currentVersionCode(context)) {
                updateAvailable = true
            }
            android.util.Log.d("AppUpdate", "remote=$remote current=${AppUpdate.currentVersionCode(context)}")
        } catch (_: Exception) {
        }
    }
    if (updateAvailable && !updateDismissed) {
        AlertDialog(
            onDismissRequest = { updateDismissed = true },
            title = { Text("🚀 Yeni sürüm var!") },
            text = {
                Column {
                    Text("ONT TAKİP'in yeni sürümü GitHub'da yayımlandı. Şimdi güncellesin mi?")
                    if (downloading) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(progress = { downloadProgress }, modifier = Modifier.fillMaxWidth())
                        Text("İndiriliyor… %${(downloadProgress * 100).toInt()}")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !downloading,
                    onClick = {
                        downloading = true
                        updateScope.launch {
                            val file = AppUpdate.downloadApk(context) { p -> downloadProgress = p }
                            downloading = false
                            if (file == null) {
                                Toast.makeText(context, "İndirme başarısız, internet bağlantısını kontrol edin", Toast.LENGTH_LONG).show()
                            } else if (!AppUpdate.install(context, file)) {
                                Toast.makeText(context, "Kurulum için 'Bilinmeyen kaynaklara izin ver' seçeneğini açın, sonra tekrar deneyin", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                ) { Text(if (downloading) "İndiriliyor…" else "Güncelle") }
            },
            dismissButton = {
                TextButton(enabled = !downloading, onClick = { updateDismissed = true }) { Text("Sonra") }
            }
        )
    }

    fun startTracking() {
        if (!hasPermission) {
            permissionLauncher.launch(permissionList())
            return
        }
        if (!isLocationEnabled(context)) {
            Toast.makeText(context, "⚠️ Konum servisleri kapalı görünüyor, yine de başlatılıyor…", Toast.LENGTH_LONG).show()
        }
        viewingTrack = null
        justSaved = false
        follow = true
        TrackerState.start()
        try {
            LocationEngine.start(context)
        } catch (_: Exception) {
        }
        try {
            TrackingService.start(context)
        } catch (_: Exception) {
            // Servis başlatılamazsa arayüz LocationEngine ile takip etmeye devam eder
        }
    }

    fun stopTracking() {
        val track = TrackerState.finish()
        if (track != null) {
            TrackStore.save(context, track)
            FriendsManager.syncTrackToDb(track)
            savedTracks = TrackStore.load(context)
            justSaved = true
            Toast.makeText(context, "✓ Karalama tamam! Kayıtlara eklendi", Toast.LENGTH_SHORT).show()
        }
        try { LocationEngine.stop() } catch (_: Exception) {}
        try { TrackingService.stop(context) } catch (_: Exception) {}
    }

    fun sendViaGmail(to: String, subject: String, body: String) {
        val emails = if (to.isNotBlank()) arrayOf(to) else emptyArray<String>()
        val sendTo = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (emails.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, emails)
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_TEXT, body)
        }
        val gmailPkg = "com.google.android.gm"
        val hasGmail = try {
            context.packageManager.getPackageInfo(gmailPkg, 0)
            true
        } catch (_: Exception) {
            false
        }
        fun fallbackChooser() {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                if (emails.isNotEmpty()) putExtra(Intent.EXTRA_EMAIL, emails)
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, body)
            }
            context.startActivity(Intent.createChooser(send, "Gmail ile gönder"))
        }
        try {
            if (hasGmail) {
                sendTo.setPackage(gmailPkg)
                context.startActivity(sendTo)
            } else {
                fallbackChooser()
            }
        } catch (_: Exception) {
            try {
                fallbackChooser()
            } catch (_: Exception) {
                Toast.makeText(context, "E-posta uygulaması bulunamadı", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun openCurrentLocationShare() {
        val c = TrackerState.currentLocation.value
        if (c == null) {
            Toast.makeText(context, "Konum henüz bulunamadı, GPS'in sinyal almasını bekleyin 📍", Toast.LENGTH_LONG).show()
            return
        }
        val (subject, body) = buildCurrentLocationShare(c)
        shareDraft = ShareDraft(subject, body)
    }

    fun openTrackShare(track: SavedTrack) {
        val (subject, body) = buildTrackShare(track)
        shareDraft = ShareDraft(subject, body)
    }

    Column(modifier = Modifier.fillMaxSize().background(Ui.Paper).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Header()
        // Sekmeler
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            TabButton(
                text = "🗺 Harita",
                selected = tab == Tab.HARITA,
                modifier = Modifier.weight(1f),
                fontSize = 13,
                onClick = { tab = Tab.HARITA }
            )
            TabButton(
                text = if (unreadCount > 0) "👥 Arkadaş ($unreadCount)" else "👥 Arkadaş",
                selected = tab == Tab.ARKADASLAR,
                modifier = Modifier.weight(1f),
                fontSize = 13,
                onClick = { tab = Tab.ARKADASLAR }
            )
            TabButton(
                text = "Geçmiş (${savedTracks.size})",
                selected = tab == Tab.GECMIS,
                modifier = Modifier.weight(1f),
                fontSize = 13,
                onClick = { tab = Tab.GECMIS }
            )
        }

        when (tab) {
            Tab.HARITA -> {
                MapScreen(
                    modifier = Modifier.weight(1f),
                    points = viewingTrack?.points ?: points,
                    current = if (viewingTrack != null) null else current,
                    isTracking = isTracking && viewingTrack == null,
                    follow = follow && viewingTrack == null,
                    fitTrackId = viewingTrack?.id,
                    centerRequest = centerRequest,
                    zoomDelta = zoomDelta,
                    hasPermission = hasPermission,
                    locationEnabled = locationEnabled,
                    viewingTrack = viewingTrack,
                    isLiveTracking = isTracking,
                    isPaused = isPaused,
                    distanceMeters = if (viewingTrack != null) viewingTrack!!.distanceMeters else distance,
                    durationMs = if (viewingTrack != null) viewingTrack!!.durationMs else TrackerState.elapsedMs(nowTick),
                    speedKmh = if (viewingTrack != null) 0.0 else speedKmh,
                    avgSpeedKmh = if (viewingTrack != null) {
                        val sec = viewingTrack!!.durationMs / 1000.0
                        if (sec > 0) (viewingTrack!!.distanceMeters / sec) * 3.6 else 0.0
                    } else TrackerState.avgSpeedKmh(),
                    pointCount = (viewingTrack?.points ?: points).size,
                    stepsCount = viewingTrack?.steps ?: liveSteps,
                    friends = friendMap.values.toList(),
                    focusPoint = focusPoint,
                    focusTick = focusTick,
                    accuracy = current?.accuracyM ?: -1f,
                    justSaved = justSaved && viewingTrack == null,
                    onFollowToggle = { follow = !follow },
                    onCenter = { centerRequest++ },
                    onZoomIn = { zoomDelta++ },
                    onZoomOut = { zoomDelta-- },
                    onRequestPermission = { permissionLauncher.launch(permissionList()) },
                    onOpenSettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    },
                    onOpenLocationSettings = {
                        context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    },
                    onStart = { startTracking() },
                    onPause = {
                        TrackerState.pause()
                        try { TrackingService.pause(context) } catch (_: Exception) {}
                    },
                    onResumeTracking = {
                        TrackerState.resume()
                        try { TrackingService.resume(context) } catch (_: Exception) {}
                    },
                    onStop = { stopTracking() },
                    onClear = {
                        TrackerState.resetDisplay()
                        viewingTrack = null
                        justSaved = false
                    },
                    onBackToLive = { viewingTrack = null },
                    onShowVehicleOnMap = { friend ->
                        focusPoint = TrackPoint(friend.lat, friend.lon, friend.tsMs, friend.accuracyM)
                        focusTick++
                        follow = false
                    },
                    onShareLocation = { openCurrentLocationShare() },
                    onShareViewingTrack = { viewingTrack?.let { val (s, b) = buildTrackShare(it); shareTextAnyApp(context, s, b) } },
                    onShareAny = {
                        val vt = viewingTrack
                        if (vt != null) {
                            val (s, b) = buildTrackShare(vt)
                            shareTextAnyApp(context, s, b)
                        } else {
                            val cur = current
                            if (cur != null) {
                                val (s, b) = buildCurrentLocationShare(cur)
                                shareTextAnyApp(context, s, b)
                            } else {
                                Toast.makeText(context, "Konum henüz bulunamadı", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                )
            }
            Tab.ARKADASLAR -> {
                FriendsScreen(
                    onShowVehicleHistory = { track ->
                        viewingTrack = track
                        follow = false
                        tab = Tab.HARITA
                    },
                    onShowFriendOnMap = { friend ->
                        focusPoint = TrackPoint(friend.lat, friend.lon, friend.tsMs, friend.accuracyM)
                        focusTick++
                        follow = false
                        tab = Tab.HARITA
                    },
                    onShareCode = {
                        val (subject, body) = buildRoomCodeShare(FriendsManager.myCode.value.uppercase(), FriendsManager.myName.value)
                        shareDraft = ShareDraft(subject, body)
                    },
                    initialOpenPeerId = peerRequest
                )
            }
            Tab.GECMIS -> {
                HistoryScreen(
                    tracks = savedTracks,
                    confirmDeleteId = confirmDeleteId,
                    onConfirmDelete = { confirmDeleteId = it },
                    onDelete = { track ->
                        TrackStore.delete(context, track.id)
                        FriendsManager.deleteTrackFromDb(track.id)
                        savedTracks = TrackStore.load(context)
                        if (viewingTrack?.id == track.id) viewingTrack = null
                        confirmDeleteId = null
                        Toast.makeText(context, "Kayıt silindi 🗑", Toast.LENGTH_SHORT).show()
                    },
                    onCancelDelete = { confirmDeleteId = null },
                    onShowOnMap = { track ->
                        viewingTrack = track
                        tab = Tab.HARITA
                    },
                    onGoMap = { tab = Tab.HARITA },
                    onShareTrack = { track -> val (s, b) = buildTrackShare(track); shareTextAnyApp(context, s, b) }
                )
            }
        }
        shareDraft?.let { draft ->
            ShareDialog(
                draft = draft,
                onDismiss = { shareDraft = null },
                onSend = { to, subject, body -> sendViaGmail(to, subject, body) }
            )
        }
    }
}

@Composable
fun Header() {
    Column(modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(48.dp).rotate(-4f)
                    .shadow(3.dp, RoundedCornerShape(14.dp))
                    .background(Ui.Yellow, RoundedCornerShape(14.dp))
                    .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text("📍", fontSize = 24.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "ONT TAKİP",
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Black,
                    color = Ui.Ink,
                    fontFamily = FontFamily.SansSerif
                )
                Text("Yürüyüşünü karala, rotan kalsın! ✦", fontSize = 13.sp, color = Color(0xFF6B6257), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            // Başlığın yanında: uydu şekli + sayısı (yazısız)
            val sats by FriendsManager.satellites.collectAsState()
            val cur by TrackerState.currentLocation.collectAsState()
            val acc = cur?.accuracyM?.takeIf { it >= 0 }?.toInt()
            Box(
                modifier = Modifier
                    .width(66.dp)
                    .background(Ui.SoftYellow, RoundedCornerShape(10.dp))
                    .border(1.5.dp, Ui.Ink, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    when {
                        sats > 0 -> "🛰 $sats"
                        cur != null && acc != null -> "📡 ±$acc"
                        cur != null -> "📡"
                        else -> "🛰 —"
                    },
                    fontSize = 14.sp, fontWeight = FontWeight.Black, color = Ui.Ink,
                    maxLines = 1, softWrap = false
                )
            }
        }
        // Karalama çizgisi
        Canvas(modifier = Modifier.fillMaxWidth().height(8.dp).padding(top = 2.dp)) {
            val path = Path().apply {
                moveTo(0f, size.height / 2)
                var x = 0f
                var up = true
                while (x < size.width) {
                    val nx = x + 26f
                    lineTo(nx, if (up) 1f else size.height - 1f)
                    up = !up
                    x = nx
                }
            }
            drawPath(path, Ui.Coral, style = Stroke(width = 3.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
    }
}

@Composable
fun SketchButton(
    text: String,
    bg: Color,
    textColor: Color = Ui.Ink,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    fontSize: Int = 17,
    heightDp: Int = 54,
    onClick: () -> Unit
) {
    Box(
        modifier = modifier
            .shadow(4.dp, RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) bg else Color(0xFFE3DCCB))
            .border(2.dp, Ui.Ink, RoundedCornerShape(16.dp))
            .then(if (enabled) Modifier.clickable { onClick() } else Modifier)
            .heightIn(min = heightDp.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (enabled) textColor else Color(0xFF9A917F), fontSize = fontSize.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
fun TabButton(text: String, selected: Boolean, modifier: Modifier = Modifier, fontSize: Int = 16, onClick: () -> Unit) {
    Box(
        modifier = modifier
            .shadow(3.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) Ui.Ink else Color.White)
            .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .height(46.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (selected) Ui.Paper else Ui.Ink, fontSize = fontSize.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun RoundIconButton(symbol: String, desc: String, selected: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp)
            .semantics { contentDescription = desc }
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(if (selected) Ui.Yellow else Color.White)
            .border(2.dp, Ui.Ink, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
    }
}

@Composable
fun StatusChip(text: String, bg: Color, fg: Color) {
    Box(
        modifier = Modifier.shadow(3.dp, RoundedCornerShape(50))
            .clip(RoundedCornerShape(50))
            .background(bg)
            .border(2.dp, Ui.Ink, RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun StatCard(label: String, value: String, modifier: Modifier = Modifier, bg: Color = Color.White) {
    Column(
        modifier = modifier
            .shadow(3.dp, RoundedCornerShape(14.dp))
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp))
            .padding(vertical = 5.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            value,
            fontSize = when {
                value.length > 7 -> 11.sp
                value.length > 4 -> 13.sp
                else -> 15.sp
            },
            fontWeight = FontWeight.Black, color = Ui.Ink, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun MapScreen(
    modifier: Modifier = Modifier,
    points: List<TrackPoint>,
    current: TrackPoint?,
    isTracking: Boolean,
    follow: Boolean,
    fitTrackId: String?,
    centerRequest: Int,
    zoomDelta: Int,
    hasPermission: Boolean,
    locationEnabled: Boolean,
    viewingTrack: SavedTrack?,
    isLiveTracking: Boolean,
    isPaused: Boolean,
    distanceMeters: Double,
    durationMs: Long,
    speedKmh: Double,
    avgSpeedKmh: Double,
    pointCount: Int,
    stepsCount: Int,
    friends: List<Friend>,
    focusPoint: TrackPoint?,
    focusTick: Int,
    accuracy: Float,
    justSaved: Boolean,
    onFollowToggle: () -> Unit,
    onCenter: () -> Unit,
    onZoomIn: () -> Unit,
    onZoomOut: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLocationSettings: () -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResumeTracking: () -> Unit,
    onStop: () -> Unit,
    onClear: () -> Unit,
    onBackToLive: () -> Unit,
    onShareLocation: () -> Unit,
    onShareViewingTrack: () -> Unit,
    onShareAny: () -> Unit,
    onShowVehicleOnMap: (Friend) -> Unit = {}
) {
    var expanded by remember { mutableStateOf(false) }
    var showVehicleCard by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LaunchedEffect(viewingTrack?.id) {
        if (viewingTrack != null) expanded = true
    }
    Box(modifier = modifier.fillMaxWidth()) {
        DoodleMap(
            modifier = Modifier.fillMaxSize(),
            points = points,
            current = current,
            isTracking = isTracking,
            follow = follow,
            fitTrackId = fitTrackId,
            centerRequest = centerRequest,
            zoomDelta = zoomDelta,
            friends = friends,
            focusPoint = focusPoint,
            focusTick = focusTick
        )

        // Durum etiketi (sol üst) + altında araç ikonu
        Column(
            modifier = Modifier.align(Alignment.TopStart).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            when {
                viewingTrack != null -> StatusChip("📜 Kayıt görüntüleniyor", Ui.SoftYellow, Ui.Ink)
                isLiveTracking && isPaused -> StatusChip("⏸ Duraklatıldı", Ui.Yellow, Ui.Ink)
                isLiveTracking -> StatusChip("● Kaydediliyor", Ui.Coral, Color.White)
                justSaved -> StatusChip("✓ Karalama kaydedildi!", Ui.Green, Ui.Ink)
                friends.isNotEmpty() -> StatusChip("👥 ${friends.size}", Ui.SoftYellow, Ui.Ink)
                else -> StatusChip("○ Hazır", Color.White, Ui.Ink)
            }
            val vehicle = friends.firstOrNull { it.code == "vehicle" }
            if (vehicle != null) {
                Box(
                    modifier = Modifier
                        .shadow(3.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ui.SoftYellow, RoundedCornerShape(14.dp))
                        .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp))
                        .clickable {
                            showVehicleCard = !showVehicleCard
                            if (showVehicleCard) onShowVehicleOnMap(vehicle)
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("🚗 ⚙", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.rotate(if (showVehicleCard) 45f else 0f))
                }
                if (showVehicleCard) {
                    val vdist = current?.let { me ->
                        val r = FloatArray(1)
                        android.location.Location.distanceBetween(me.lat, me.lon, vehicle.lat, vehicle.lon, r)
                        formatDistance(r[0].toDouble())
                    } ?: ""
                    Column(
                        modifier = Modifier
                            .width(250.dp)
                            .shadow(5.dp, RoundedCornerShape(16.dp))
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White, RoundedCornerShape(16.dp))
                            .border(2.dp, Ui.Ink, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(vehicle.name, fontSize = 16.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                        if (vehicle.vehicleStatus.isNotBlank()) {
                            Text(vehicle.vehicleStatus, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                        }
                        Text(
                            "${lastSeenText(vehicle.receivedMs)}${if (vdist.isNotEmpty()) " • $vdist uzakta" else ""}",
                            fontSize = 12.sp, color = Color(0xFF6B6257)
                        )
                        if (vehicle.vehicleMoving && vehicle.vehicleSpeedKmh > 0) {
                            Text("Hız: ${vehicle.vehicleSpeedKmh.toInt()} km/sa", fontSize = 12.sp, color = Color(0xFF6B6257))
                        }
                        if (vehicle.vehicleTotalKm > 0) {
                            Text("Toplam: ${formatDistance(vehicle.vehicleTotalKm * 1000)}", fontSize = 12.sp, color = Color(0xFF6B6257))
                        }
                        Text("${fmtCoord(vehicle.lat)}, ${fmtCoord(vehicle.lon)}", fontSize = 11.sp, color = Color(0xFF8A7F6B), fontFamily = FontFamily.Monospace)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SketchButton("🧭 Yol Tarifi", Ui.Green, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 38) {
                                openDirections(context, vehicle.lat, vehicle.lon)
                            }
                            SketchButton("🗺 Göster", Color.White, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 38) {
                                showVehicleCard = false
                                onShowVehicleOnMap(vehicle)
                            }
                        }
                    }
                }
            }
        }

        // Harita kontrolleri (sağ)
        Column(
            modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.End
        ) {
            RoundIconButton("◎", "Konumuma git") { onCenter() }
            RoundIconButton("＋", "Yakınlaştır") { onZoomIn() }
            RoundIconButton("－", "Uzaklaştır") { onZoomOut() }
            RoundIconButton("🧭", "Beni takip et", selected = follow) { onFollowToggle() }
        }

        // İzin gerekli kartı
        if (!hasPermission) {
            Column(
                modifier = Modifier.align(Alignment.Center)
                    .padding(horizontal = 28.dp)
                    .shadow(6.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .border(2.dp, Ui.Ink, RoundedCornerShape(20.dp))
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("📍✦", fontSize = 34.sp)
                Text("Konum izni gerekli", fontSize = 19.sp, fontWeight = FontWeight.Black, color = Ui.Ink, textAlign = TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Rotanı çizmek için konumuna ihtiyacımız var. İznin yalnızca takip sırasında kullanılır.",
                    fontSize = 14.sp, color = Color(0xFF6B6257), textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                SketchButton("📍 İzin Ver", Ui.Green, modifier = Modifier.fillMaxWidth()) { onRequestPermission() }
                Spacer(Modifier.height(10.dp))
                SketchButton("⚙ Ayarlara Git", Color.White, modifier = Modifier.fillMaxWidth()) { onOpenSettings() }
            }
        } else if (!locationEnabled && viewingTrack == null) {
            Box(modifier = Modifier.align(Alignment.TopCenter).padding(top = 58.dp, start = 12.dp, end = 12.dp)) {
                Row(
                    modifier = Modifier.shadow(3.dp, RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .background(Ui.SoftYellow)
                        .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp))
                        .clickable { onOpenLocationSettings() }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("⚠️ Cihazda konum servisleri kapalı — açmak için dokun", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                }
            }
        }

        // Alt panel: istatistik + kontroller
        Column(
            modifier = Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(12.dp)
                .shadow(6.dp, RoundedCornerShape(20.dp))
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White)
                .border(2.dp, Ui.Ink, RoundedCornerShape(20.dp))
                .padding(10.dp)
        ) {
            val miniText = if (viewingTrack != null) {
                "📏 ${formatDistance(distanceMeters)} • 👣${formatSteps(stepsCount)}"
            } else {
                "📏 ${formatDistance(distanceMeters)} • ⏱ ${formatDuration(durationMs)} • 👣${formatSteps(stepsCount)}"
            }
            if (!expanded) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        miniText,
                        modifier = Modifier.weight(1f),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    when {
                        viewingTrack != null -> SketchButton("🗺 Canlı", Ui.Blue, Color.White, modifier = Modifier.width(104.dp), fontSize = 13, heightDp = 44) { onBackToLive() }
                        isLiveTracking && isPaused -> SketchButton("▶ Devam Et", Ui.Green, modifier = Modifier.width(112.dp), fontSize = 13, heightDp = 44) { onResumeTracking() }
                        isLiveTracking -> SketchButton("⏸ Duraklat", Color.White, modifier = Modifier.width(116.dp), fontSize = 13, heightDp = 44) { onPause() }
                        else -> SketchButton("▶ Başlat", Ui.Green, modifier = Modifier.width(104.dp), fontSize = 13, heightDp = 44) { onStart() }
                    }
                    SketchButton("▴", Ui.Yellow, modifier = Modifier.width(48.dp), fontSize = 16, heightDp = 44) { expanded = true }
                }
            } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("🎛 Kontrol Paneli", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                SketchButton("▾ Gizle", Color.White, modifier = Modifier.width(84.dp), fontSize = 12, heightDp = 36) { expanded = false }
            }
            Spacer(Modifier.height(7.dp))
            if (viewingTrack != null) {
                Text(formatDate(viewingTrack.startMs), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                Spacer(Modifier.height(6.dp))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatCard("MESAFE", formatDistance(distanceMeters), Modifier.weight(1f), if (isLiveTracking) Ui.SoftYellow else Color.White)
                StatCard("SÜRE", formatDuration(durationMs), Modifier.weight(1f))
                StatCard("HIZ", if (viewingTrack != null) "—" else formatSpeed(speedKmh), Modifier.weight(1f))
                StatCard("ORT. HIZ", formatSpeed(avgSpeedKmh), Modifier.weight(1f))
            }
            Spacer(Modifier.height(7.dp))

            when {
                viewingTrack != null -> {
                    SketchButton("📤 Rotayı Diğer Uygulamalarla Paylaş", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 14, heightDp = 44) { onShareAny() }
                    Spacer(Modifier.height(7.dp))
                    SketchButton("🗺 Canlı Haritaya Dön", Ui.Blue, Color.White, Modifier.fillMaxWidth(), heightDp = 44) { onBackToLive() }
                }
                isLiveTracking && isPaused -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SketchButton("▶ Devam Et", Ui.Green, modifier = Modifier.weight(1f), heightDp = 44) { onResumeTracking() }
                        SketchButton("■ Bitir", Ui.Coral, Color.White, Modifier.weight(1f), heightDp = 44) { onStop() }
                    }
                }
                isLiveTracking -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SketchButton("⏸ Duraklat", Color.White, modifier = Modifier.weight(1f), heightDp = 44) { onPause() }
                        SketchButton("■ Bitir", Ui.Coral, Color.White, Modifier.weight(1f), heightDp = 44) { onStop() }
                    }
                }
                else -> {
                    SketchButton("▶ Takibi Başlat", Ui.Green, modifier = Modifier.fillMaxWidth(), heightDp = 44) { onStart() }
                }
            }

            if (viewingTrack == null) {
                Spacer(Modifier.height(7.dp))
                SketchButton("📤 Konumu Diğer Uygulamalarla Paylaş", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 44) { onShareAny() }
            }

            Spacer(Modifier.height(6.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val info = when {
                    viewingTrack != null -> buildString {
                        append("${viewingTrack.points.size} nokta")
                        if (stepsCount > 0) append(" • 👣 ${formatSteps(stepsCount)} adım")
                    }
                    isLiveTracking -> buildString {
                        append("$pointCount nokta")
                        append(" • 👣 ${formatSteps(stepsCount)} adım")
                        if (accuracy >= 0) append(" • doğruluk ±${kotlin.math.round(accuracy).toInt()} m")
                        if (follow) append(" • 🧭 takip açık")
                    }
                    current != null -> buildString {
                        append("Konumun bulundu 📍")
                        if (stepsCount > 0) append(" • 👣 ${formatSteps(stepsCount)} adım")
                    }
                    hasPermission -> "GPS bekleniyor… açık havada daha hızlı bulur"
                    else -> "İzin bekleniyor"
                }
                Text(info, fontSize = 12.sp, color = Color(0xFF8A7F6B), maxLines = 2)
                if (!isLiveTracking && viewingTrack == null && pointCount > 1 && justSaved) {
                    Text(
                        "Temizle ✕", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Ui.Coral,
                        modifier = Modifier.clickable { onClear() }.padding(horizontal = 4.dp)
                    )
                }
            }
            }
        }
    }
}

@Composable
fun HistoryScreen(
    tracks: List<SavedTrack>,
    confirmDeleteId: String?,
    onConfirmDelete: (String?) -> Unit,
    onDelete: (SavedTrack) -> Unit,
    onCancelDelete: () -> Unit,
    onShowOnMap: (SavedTrack) -> Unit,
    onGoMap: () -> Unit,
    onShareTrack: (SavedTrack) -> Unit
) {
    if (tracks.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // Kesikli çizgili doodle daire
            Canvas(modifier = Modifier.size(130.dp)) {
                drawCircle(
                    color = Ui.Ink,
                    style = Stroke(width = 4f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(18f, 14f), 0f))
                )
                drawCircle(color = Ui.Coral, radius = 14f, center = center + Offset(-28f, 10f))
                drawCircle(color = Ui.Green, radius = 14f, center = center + Offset(30f, -14f))
            }
            Spacer(Modifier.height(18.dp))
            Text("Henüz karalama kaydın yok", fontSize = 20.sp, fontWeight = FontWeight.Black, color = Ui.Ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Harita sekmesinden ▶ Takibi Başlata bas, yürü ve rotan buraya çizilsin.",
                fontSize = 15.sp, color = Color(0xFF6B6257), textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(18.dp))
            SketchButton("🗺 Haritaya Git", Ui.Green, modifier = Modifier.fillMaxWidth(0.7f)) { onGoMap() }
        }
        return
    }

    val totalDist = tracks.sumOf { it.distanceMeters }
    val totalDur = tracks.sumOf { it.durationMs }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .shadow(4.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Ui.SoftYellow)
                    .border(2.dp, Ui.Ink, RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                Text("✦ Toplam Özetim", fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatCard("TOPLAM MESAFE", formatDistance(totalDist), Modifier.weight(1f))
                    StatCard("KAYIT", "${tracks.size}", Modifier.weight(1f))
                    StatCard("TOPLAM SÜRE", formatDuration(totalDur), Modifier.weight(1f))
                }
            }
        }
        itemsIndexed(tracks, key = { _, t -> t.id }) { index, track ->
            val confirming = confirmDeleteId == track.id
            val avg = if (track.durationMs > 0) (track.distanceMeters / (track.durationMs / 1000.0)) * 3.6 else 0.0
            Column(
                modifier = Modifier.fillMaxWidth()
                    .rotate(if (index % 2 == 0) -0.5f else 0.5f)
                    .shadow(4.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White)
                    .border(2.dp, Ui.Ink, RoundedCornerShape(18.dp))
                    .padding(12.dp)
            ) {
                RoutePreview(points = track.points, modifier = Modifier.fillMaxWidth().height(92.dp))
                Spacer(Modifier.height(10.dp))
                Text(formatDate(track.startMs), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                ) {
                    SmallPill("📏 ${formatDistance(track.distanceMeters)}")
                    SmallPill("⏱ ${formatDuration(track.durationMs)}")
                    SmallPill("🚀 ${formatSpeed(avg)}")
                    if (track.steps > 0) SmallPill("👣 ${formatSteps(track.steps)} adım")
                    SmallPill("• ${track.points.size} nokta")
                }
                Spacer(Modifier.height(10.dp))
                if (confirming) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SketchButton("🗑 Evet, Sil", Ui.Coral, Color.White, modifier = Modifier.weight(1f)) { onDelete(track) }
                        SketchButton("Vazgeç", Color.White, modifier = Modifier.weight(1f)) { onCancelDelete() }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SketchButton("🗺 Haritada Göster", Ui.Green, modifier = Modifier.weight(1.3f), fontSize = 14) { onShowOnMap(track) }
                        SketchButton("📤 Paylaş", Ui.Yellow, modifier = Modifier.weight(0.95f), fontSize = 14) { onShareTrack(track) }
                        SketchButton("🗑 Sil", Color.White, modifier = Modifier.weight(0.75f), fontSize = 14) { onConfirmDelete(track.id) }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }
}

@Composable
fun SmallPill(text: String) {
    Box(
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(Ui.Paper)
            .border(1.5.dp, Ui.Ink, RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
    }
}

@Composable
fun RoutePreview(points: List<TrackPoint>, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(Ui.Paper)
            .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (points.isEmpty()) return@Canvas
            // Noktalı arka plan
            val step = 34f
            var gx = step
            while (gx < size.width) {
                var gy = step
                while (gy < size.height) {
                    drawCircle(Color(0xFFE8D9B0), radius = 3f, center = Offset(gx, gy))
                    gy += step
                }
                gx += step
            }
            if (points.size == 1) {
                drawCircle(Ui.Coral, radius = 12f, center = center)
                return@Canvas
            }
            val pad = 22f
            val minLat = points.minOf { it.lat }; val maxLat = points.maxOf { it.lat }
            val minLon = points.minOf { it.lon }; val maxLon = points.maxOf { it.lon }
            val latRange = (maxLat - minLat).takeIf { it > 0 } ?: 0.001
            val lonRange = (maxLon - minLon).takeIf { it > 0 } ?: 0.001
            val availW = (size.width - pad * 2).coerceAtLeast(1f)
            val availH = (size.height - pad * 2).coerceAtLeast(1f)
            val scale = minOf(availW / lonRange.toFloat(), availH / latRange.toFloat())
            val usedW = lonRange.toFloat() * scale
            val usedH = latRange.toFloat() * scale
            val offX = (size.width - usedW) / 2f
            val offY = (size.height - usedH) / 2f
            fun proj(p: TrackPoint) = Offset(
                offX + (p.lon - minLon).toFloat() * scale,
                size.height - offY - (p.lat - minLat).toFloat() * scale
            )
            // Halo (beyaz kalın çizgi)
            val haloPath = Path().apply {
                moveTo(proj(points.first()).x, proj(points.first()).y)
                for (p in points.drop(1)) lineTo(proj(p).x, proj(p).y)
            }
            drawPath(haloPath, Color.White, style = Stroke(width = 11f, cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            drawPath(
                haloPath, Ui.Coral,
                style = Stroke(
                    width = 5.5f, cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    join = androidx.compose.ui.graphics.StrokeJoin.Round,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 11f), 0f)
                )
            )
            drawCircle(Ui.Green, radius = 9f, center = proj(points.first()))
            drawCircle(Ui.Ink, radius = 9f, center = proj(points.first()), style = Stroke(width = 3f))
            drawCircle(Ui.Coral, radius = 9f, center = proj(points.last()))
            drawCircle(Ui.Ink, radius = 9f, center = proj(points.last()), style = Stroke(width = 3f))
        }
    }
}
