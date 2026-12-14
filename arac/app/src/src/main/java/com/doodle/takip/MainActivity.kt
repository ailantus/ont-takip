package com.doodle.takip

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject

data class Friend(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val tsMs: Long,
    val receivedMs: Long,
    val code: String = "",
    val stepsToday: Int = 0,
    val stepsWeek: Int = 0,
    val stepsMonth: Int = 0,
    val vehicleStatus: String = "",
    val vehicleTotalKm: Double = 0.0,
    val vehicleMoving: Boolean = false,
    val vehicleSpeedKmh: Double = 0.0
)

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

fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

fun permissionList(): Array<String> {
    val list = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
    return list.toTypedArray()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AccountSync.init(applicationContext)
        setContent {
            MaterialTheme(
                colorScheme = lightColorScheme(
                    primary = Ui.Coral, background = Ui.Paper, surface = Ui.Card, onBackground = Ui.Ink
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Ui.Paper) {
                    VehicleApp()
                }
            }
        }
    }
}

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

fun lastSeenText(receivedMs: Long): String {
    val diffSec = ((System.currentTimeMillis() - receivedMs) / 1000).coerceAtLeast(0)
    return when {
        diffSec < 20 -> "şimdi"
        diffSec < 90 -> "az önce"
        diffSec < 3600 -> "${diffSec / 60} dk önce"
        else -> "${diffSec / 3600} sa önce"
    }
}

@Composable
fun VehicleApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ont_arac", Context.MODE_PRIVATE) }
    var code by remember { mutableStateOf(prefs.getString("ont_code", "") ?: "") }
    var codeInput by remember { mutableStateOf(code.uppercase()) }
    var editingCode by remember { mutableStateOf(code.isEmpty()) }
    var vehicle by remember { mutableStateOf<Friend?>(null) }
    var statusText by remember { mutableStateOf(if (code.isEmpty()) "ONT kodunuzu girin" else "Bağlanılıyor…") }
    var phoneLoc by remember { mutableStateOf<TrackPoint?>(null) }
    var historyPoints by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var historyId by remember { mutableStateOf<String?>(null) }
    var focusPoint by remember { mutableStateOf<TrackPoint?>(null) }
    var focusTick by remember { mutableIntStateOf(0) }
    var zoomDelta by remember { mutableIntStateOf(0) }
    var centeredOnce by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { hasPermission = hasLocationPermission(context) }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(permissionList())
    }

    DisposableEffect(hasPermission) {
        if (!hasPermission) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    phoneLoc = TrackPoint(
                        loc.latitude, loc.longitude,
                        if (loc.time > 0) loc.time else System.currentTimeMillis(),
                        if (loc.hasSpeed()) loc.speed else -1f,
                        if (loc.hasAccuracy()) loc.accuracy else -1f
                    )
                }
                override fun onLocationChanged(locations: MutableList<Location>) { locations.lastOrNull()?.let { onLocationChanged(it) } }
                override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            try {
                lm?.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { listener.onLocationChanged(it) }
                lm?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { listener.onLocationChanged(it) }
            } catch (_: Exception) {}
            for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try { lm?.requestLocationUpdates(p, 5000L, 5f, listener, Looper.getMainLooper()) } catch (_: Exception) {}
            }
            onDispose { try { lm?.removeUpdates(listener) } catch (_: Exception) {} }
        }
    }

    LaunchedEffect(code) {
        if (code.isEmpty()) return@LaunchedEffect
        while (true) {
            try {
                val resp = AccountSync.dbGet("vehicle_get", "code=$code")
                if (resp.optBoolean("linked", false)) {
                    val lat = resp.optDouble("lat", 0.0)
                    val lon = resp.optDouble("lon", 0.0)
                    if (lat != 0.0 || lon != 0.0) {
                        val rawSpeed = resp.optDouble("speed", 0.0)
                        val kmh = if (rawSpeed > 300) rawSpeed / 1000.0 else rawSpeed
                        val gpsts = resp.optLong("gpsts", 0L)
                        val devId = resp.optString("deviceId", code)
                        vehicle = Friend(
                            id = "vehicle-$devId",
                            name = resp.optString("name", "🚗 Arabam"),
                            lat = lat, lon = lon,
                            accuracyM = resp.optDouble("acc", -1.0).toFloat(),
                            tsMs = if (gpsts > 0) gpsts else System.currentTimeMillis(),
                            receivedMs = System.currentTimeMillis(),
                            code = "vehicle",
                            vehicleStatus = resp.optString("status", ""),
                            vehicleTotalKm = resp.optDouble("totalKm", 0.0),
                            vehicleMoving = resp.optBoolean("moving", false),
                            vehicleSpeedKmh = kmh
                        )
                        statusText = ""
                        if (!centeredOnce) {
                            centeredOnce = true
                            focusPoint = TrackPoint(lat, lon, System.currentTimeMillis(), -1f, -1f)
                            focusTick++
                        }
                    } else {
                        statusText = "Araç konumu bekleniyor…"
                    }
                } else {
                    vehicle = null
                    statusText = "Bu kodla bağlı araç bulunamadı"
                }
            } catch (e: Exception) {
                statusText = "Sunucuya ulaşılamadı, tekrar deneniyor…"
            }
            delay(15_000)
        }
    }

    fun focusVehicle() {
        val v = vehicle ?: return
        focusPoint = TrackPoint(v.lat, v.lon, v.tsMs, v.accuracyM)
        focusTick++
    }

    Column(modifier = Modifier.fillMaxSize().background(Ui.Paper).statusBarsPadding().navigationBarsPadding()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(48.dp).rotate(-4f)
                    .shadow(3.dp, RoundedCornerShape(14.dp))
                    .background(Ui.Yellow, RoundedCornerShape(14.dp))
                    .border(2.dp, Ui.Ink, RoundedCornerShape(14.dp)),
                contentAlignment = Alignment.Center
            ) { Text("🚗", fontSize = 24.sp) }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("ONT ARAÇ", fontSize = 23.sp, fontWeight = FontWeight.Black, color = Ui.Ink, fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif)
                Text("Arabam nerede? 🚗", fontSize = 13.sp, color = Color(0xFF6B6257))
            }
            val v = vehicle
            if (v != null) {
                StatusChip(
                    if (v.vehicleMoving) "🟢 Hareket" else "⚪ Parkta",
                    if (v.vehicleMoving) Ui.Green else Color.White, Ui.Ink
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            DoodleMap(
                modifier = Modifier.fillMaxSize(),
                points = historyPoints,
                current = phoneLoc,
                isTracking = false,
                follow = false,
                fitTrackId = historyId,
                centerRequest = 0,
                zoomDelta = zoomDelta,
                friends = listOfNotNull(vehicle),
                focusPoint = focusPoint,
                focusTick = focusTick
            )
            Column(
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.End
            ) {
                RoundIconButton("◎", "Araba konumuma git") { focusVehicle() }
                RoundIconButton("＋", "Yakınlaştır") { zoomDelta++ }
                RoundIconButton("－", "Uzaklaştır") { zoomDelta-- }
            }
            if (statusText.isNotEmpty()) {
                Box(modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    StatusChip(statusText, Ui.SoftYellow, Ui.Ink)
                }
            }
        }

        SketchCard {
            val v = vehicle
            if (editingCode) {
                Text("ONT kodunuz", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                Spacer(Modifier.height(6.dp))
                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it.take(32) },
                    label = { Text("Kod (örn: ailantus1903)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                SketchButton("Kaydet", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 15, heightDp = 44) {
                    val nc = codeInput.trim().lowercase()
                    if (nc.length < 4) {
                        Toast.makeText(context, "Geçerli bir kod girin", Toast.LENGTH_SHORT).show()
                    } else {
                        prefs.edit().putString("ont_code", nc).apply()
                        code = nc
                        vehicle = null
                        centeredOnce = false
                        historyPoints = emptyList()
                        historyId = null
                        editingCode = false
                        statusText = "Bağlanılıyor…"
                    }
                }
                Text(
                    "Kodu ONT TAKİP uygulamasında araç bağlı olan telefondaki kodunuzla aynı girin.",
                    fontSize = 11.sp, color = Color(0xFF8A7F6B)
                )
            } else if (v != null) {
                Text("🚗 Arabam", fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                val distText = phoneLoc?.let { me ->
                    val r = FloatArray(1)
                    Location.distanceBetween(me.lat, me.lon, v.lat, v.lon, r)
                    formatDistance(r[0].toDouble())
                } ?: ""
                val info = buildString {
                    if (v.vehicleStatus.isNotBlank()) append(v.vehicleStatus)
                    if (v.vehicleMoving && v.vehicleSpeedKmh > 0) append(if (isNotEmpty()) " • " else "").append("${v.vehicleSpeedKmh.toInt()} km/sa")
                    if (v.vehicleTotalKm > 0) append(if (isNotEmpty()) " • " else "").append("Toplam ${formatDistance(v.vehicleTotalKm * 1000)}")
                    append(if (isNotEmpty()) " • " else "").append(lastSeenText(v.receivedMs))
                    if (distText.isNotEmpty()) append(" • $distText uzakta")
                }
                Text(info, fontSize = 13.sp, color = Color(0xFF6B6257))
                Text("${fmtCoord(v.lat)}, ${fmtCoord(v.lon)}", fontSize = 11.sp, color = Color(0xFF8A7F6B), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SketchButton("🧭 Yol Tarifi", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 44) {
                        openDirections(context, v.lat, v.lon)
                    }
                    SketchButton("🗺 Göster", Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 44) {
                        focusVehicle()
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SketchButton("📜 Bugünkü Rota", Ui.Blue, Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                        Toast.makeText(context, "📜 Araç geçmişi yükleniyor…", Toast.LENGTH_SHORT).show()
                        scope.launch {
                            try {
                                val resp = AccountSync.dbGet("vehicle_history", "code=$code&hours=24")
                                val arr = resp.optJSONArray("points")
                                val pts = mutableListOf<TrackPoint>()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val a = arr.optJSONArray(i) ?: continue
                                        pts.add(TrackPoint(a.optDouble(0, 0.0), a.optDouble(1, 0.0), a.optLong(2, 0L), a.optDouble(3, -1.0).toFloat(), -1f))
                                    }
                                }
                                if (pts.size < 2) {
                                    Toast.makeText(context, "Henüz yeterli araç geçmişi yok — kayıt devam ediyor", Toast.LENGTH_LONG).show()
                                } else {
                                    historyPoints = pts
                                    historyId = "vh-${System.currentTimeMillis()}"
                                }
                            } catch (_: Exception) {
                                Toast.makeText(context, "Araç geçmişi alınamadı", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    Text(
                        "Kod: ${code.uppercase()}",
                        fontSize = 12.sp, color = Color(0xFF6B6257), fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { codeInput = code.uppercase(); editingCode = true }.padding(6.dp)
                    )
                }
            }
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
