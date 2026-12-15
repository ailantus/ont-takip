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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
    val vehicleSpeedKmh: Double = 0.0,
    val vehicleIgnition: Boolean = false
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

/** Uygulamayı paylaş (indirme bağlantısı ile sistem paylaşım penceresi). */
fun shareVehicleApp(context: Context) {
    val text = "🚗 ONT ARAÇ — Arabamın yerini anlık takip ediyorum\nİndir: https://github.com/ailantus/ont-takip/releases/latest"
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "ONT ARAÇ")
        putExtra(Intent.EXTRA_TEXT, text)
    }
    try {
        context.startActivity(Intent.createChooser(intent, "Uygulamayı paylaş").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    } catch (_: Exception) {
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

/** Cihaz SIM'ine SMS komutu gönderme ekranını açar (gönderme kullanıcı onayıyle). */
fun sendSmsDirect(context: Context, number: String, body: String): Boolean {
    return try {
        @Suppress("DEPRECATION")
        val sm = android.telephony.SmsManager.getDefault()
        sm.sendTextMessage(number, null, body, null, null)
        true
    } catch (_: Exception) {
        false
    }
}

fun openSmsComposer(context: Context, number: String, body: String) {
    try {
        val intent = Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:$number")).apply {
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    } catch (_: Exception) {
        Toast.makeText(context, "Mesaj uygulaması açılamadı", Toast.LENGTH_LONG).show()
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

/** Cihaz zamanından (gpsts) veri yaşı: saniye hassasiyetinde */
fun ageText(tsMs: Long, nowMs: Long): String {
    val sec = ((nowMs - tsMs) / 1000).coerceAtLeast(0)
    return when {
        sec < 5 -> "şimdi"
        sec < 60 -> "$sec sn önce"
        sec < 3600 -> "${sec / 60} dk önce"
        else -> "${sec / 3600} sa önce"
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

data class VehicleEntry(
    val code: String,
    val deviceId: String,
    val label: String,
    val sim: String,
    val fuelType: String = "",
    val fuelL100: Float = 0f,
    val fenceLat: Double = 0.0,
    val fenceLon: Double = 0.0,
    val fenceRadius: Int = 0,
    val fenceEnabled: Boolean = false
)

@Composable
fun VehicleApp() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ont_arac", Context.MODE_PRIVATE) }

    fun loadVehicles(): List<VehicleEntry> {
        val raw = prefs.getString("vehicles_json", "") ?: ""
        val out = mutableListOf<VehicleEntry>()
        try {
            val arr = org.json.JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val c = o.optString("code", "")
                val d = o.optString("deviceId", "")
                if (c.isNotEmpty() && d.isNotEmpty()) {
                    out.add(VehicleEntry(c, d, o.optString("label", d), o.optString("sim", ""), o.optString("fuelType", ""), o.optDouble("fuelL100", 0.0).toFloat(), o.optDouble("fenceLat", 0.0), o.optDouble("fenceLon", 0.0), o.optInt("fenceRadius", 0), o.optBoolean("fenceEnabled", false)))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    var vehicles by remember { mutableStateOf(loadVehicles()) }
    var selectedKey by remember { mutableStateOf(prefs.getString("sel_vehicle", "") ?: "") }
    var vehicleMap by remember { mutableStateOf<Map<String, Friend>>(emptyMap()) }
    var phoneLoc by remember { mutableStateOf<TrackPoint?>(null) }
    val stablePending = remember { mutableMapOf<String, Int>() }
    val stableTs = remember { mutableMapOf<String, Long>() }
    val acceptedPos = remember { mutableMapOf<String, Pair<Double, Double>>() }
    val lastRaw = remember { mutableMapOf<String, Triple<Double, Double, Long>>() }
    var nowTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowTick = System.currentTimeMillis()
        }
    }
    val phoneLock = remember { object { var lat = 0.0; var lon = 0.0; var has = false } }
    var historyPoints by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var calYear by remember { mutableIntStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) }
    var calMonth by remember { mutableIntStateOf(java.util.Calendar.getInstance().get(java.util.Calendar.MONTH)) }
    var calDayKm by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var calDayAvg by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var dayPopKey by remember { mutableStateOf<String?>(null) }
    var dayPopText by remember { mutableStateOf("") }
    var dayPopPts by remember { mutableStateOf<List<TrackPoint>>(emptyList()) }
    var fuelTypeSel by remember { mutableStateOf("benzin") }
    var fuelInput by remember { mutableStateOf("") }
    var fuelPrices by remember { mutableStateOf<JSONObject?>(null) }
    var fuelUsage by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var openFuel by remember { mutableStateOf(false) }
    var openCal by remember { mutableStateOf(false) }
    var openPlate by remember { mutableStateOf(false) }
    var openFence by remember { mutableStateOf(false) }
    var fenceEnabledSel by remember { mutableStateOf(false) }
    var fenceRadiusSel by remember { mutableIntStateOf(500) }
    var fenceLatSel by remember { mutableStateOf(0.0) }
    var fenceLonSel by remember { mutableStateOf(0.0) }
    var historyId by remember { mutableStateOf<String?>(null) }
    var focusPoint by remember {
        mutableStateOf<TrackPoint?>(run {
            try {
                val lp = context.getSharedPreferences("ont_lastpos", Context.MODE_PRIVATE)
                val selKey = prefs.getString("sel_vehicle", "") ?: ""
                val devId = selKey.substringAfter("|", "")
                var stored = if (devId.isNotEmpty()) lp.getString(devId, null) else null
                if (stored == null) stored = lp.all.values.filterIsInstance<String>().firstOrNull()
                val parts = stored?.split(",")
                val la = parts?.getOrNull(0)?.toDoubleOrNull()
                val lo = parts?.getOrNull(1)?.toDoubleOrNull()
                if (la != null && lo != null) TrackPoint(la, lo, 0L) else null
            } catch (_: Exception) { null }
        })
    }
    var focusTick by remember { mutableIntStateOf(0) }
    var zoomDelta by remember { mutableIntStateOf(0) }
    var centeredOnce by remember { mutableStateOf(false) }
    var hasPermission by remember { mutableStateOf(hasLocationPermission(context)) }
    var openCard by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var openSms by remember { mutableStateOf(false) }
    var smsNumber by remember { mutableStateOf("+905320540665") }
    var plateInput by remember { mutableStateOf("") }
    val accPrefs = remember { context.getSharedPreferences("ont_account", Context.MODE_PRIVATE) }
    var isLoggedIn by remember { mutableStateOf((accPrefs.getString("token", "") ?: "").isNotEmpty()) }
    var accountEmail by remember { mutableStateOf(accPrefs.getString("email", "") ?: "") }
    var accEmail by remember { mutableStateOf("") }
    var accPass by remember { mutableStateOf("") }
    var accName by remember { mutableStateOf("") }
    var regMode by remember { mutableStateOf(false) }
    var accBusy by remember { mutableStateOf(false) }
    var accError by remember { mutableStateOf("") }
    var openAdd by remember { mutableStateOf(false) }
    var addTraccar by remember { mutableStateOf(true) }
    var addDeviceId by remember { mutableStateOf("") }
    var addPlate by remember { mutableStateOf("") }
    var addSim by remember { mutableStateOf("") }
    var addUser by remember { mutableStateOf("") }
    var addPass by remember { mutableStateOf("") }
    var addUrl by remember { mutableStateOf("https://82.70.251.87") }
    val scope = rememberCoroutineScope()

    fun keyOf(e: VehicleEntry) = e.code + "|" + e.deviceId
    fun saveVehicles(list: List<VehicleEntry>, sel: String = selectedKey) {
        val arr = org.json.JSONArray()
        for (e in list) {
            arr.put(JSONObject().apply {
                put("code", e.code); put("deviceId", e.deviceId); put("label", e.label); put("sim", e.sim); put("fuelType", e.fuelType); put("fuelL100", e.fuelL100.toDouble()); put("fenceLat", e.fenceLat); put("fenceLon", e.fenceLon); put("fenceRadius", e.fenceRadius); put("fenceEnabled", e.fenceEnabled)
            })
        }
        prefs.edit().putString("vehicles_json", arr.toString()).putString("sel_vehicle", sel).apply()
        vehicles = list
        selectedKey = sel
    }
    suspend fun mergeFromServer(code: String) {
        // Üyelik (token) ile: sunucudaki araç listesi esas alınır (kodsuz).
        // Token yanıt vermezse eski kod yolu yedek olarak denenir.
        var serverList: List<VehicleEntry>? = null
        try {
            val resp = AccountSync.dbPostAuth("my_vehicles", JSONObject())
            val arr = resp.optJSONArray("vehicles")
            if (arr != null) {
                val list = mutableListOf<VehicleEntry>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val devId = o.optString("deviceId", "")
                    if (devId.isBlank()) continue
                    val nm = o.optString("name", "")
                    val existingSim = vehicles.firstOrNull { it.deviceId == devId }?.sim ?: ""
                    list.add(VehicleEntry(code.ifBlank { AccountSync.savedMyCode() }, devId, nm.ifBlank { devId }, existingSim.ifBlank { if (devId == "6028277000") "+905320540665" else "" }, o.optString("fuelType", ""), o.optDouble("fuelL100", 0.0).toFloat(), o.optDouble("fenceLat", 0.0), o.optDouble("fenceLon", 0.0), o.optInt("fenceRadius", 0), o.optBoolean("fenceEnabled", false)))
                }
                serverList = list
            }
        } catch (_: Exception) {}
        if (serverList == null) {
            // Yedek: kod ile durum sorgusu (yalnız ekleme yapar)
            val c = code.ifBlank { AccountSync.savedMyCode() }
            if (c.isEmpty()) return
            try {
                val resp = AccountSync.dbGet("gps51_status", "code=$c")
                val arr = resp.optJSONArray("vehicles") ?: return
                var merged = vehicles
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val devId = o.optString("deviceId", "")
                    if (devId.isEmpty()) continue
                    if (merged.none { it.deviceId == devId }) {
                        val nm = o.optString("name", "")
                        merged = merged + VehicleEntry(c, devId, nm.ifBlank { devId }, if (devId == "6028277000") "+905320540665" else "", o.optString("fuelType", ""), o.optDouble("fuelL100", 0.0).toFloat(), o.optDouble("fenceLat", 0.0), o.optDouble("fenceLon", 0.0), o.optInt("fenceRadius", 0), o.optBoolean("fenceEnabled", false))
                    }
                }
                if (merged.size != vehicles.size) saveVehicles(merged, selectedKey.ifBlank { merged.firstOrNull()?.let { keyOf(it) } ?: "" })
            } catch (_: Exception) {}
            return
        }
        val list = serverList
        val sel = list.firstOrNull { keyOf(it) == selectedKey } ?: list.firstOrNull()
        val serialized = list.joinToString(",") { keyOf(it) + "=" + it.label }
        val current = vehicles.joinToString(",") { keyOf(it) + "=" + it.label }
        if (serialized != current || list.any { e -> vehicles.firstOrNull { it.deviceId == e.deviceId }?.sim != e.sim }) {
            saveVehicles(list, sel?.let { keyOf(it) } ?: "")
        }
    }

    fun doLogout() {
        VehicleWatchService.stop(context)
        AccountSync.logout()
        isLoggedIn = false
        accountEmail = ""
        vehicleMap = emptyMap()
        centeredOnce = false
        historyPoints = emptyList()
        historyId = null
        saveVehicles(emptyList(), "")
        Toast.makeText(context, "Çıkış yapıldı", Toast.LENGTH_SHORT).show()
    }
    fun doAuth() {
        if (accBusy) return
        if (accEmail.isBlank() || accPass.isBlank() || (regMode && accName.isBlank())) {
            accError = "Tüm alanları doldurun"
            return
        }
        accBusy = true
        accError = ""
        scope.launch {
            try {
                val resp = if (regMode) AccountSync.register(accName, accEmail, accPass) else AccountSync.login(accEmail, accPass)
                val u = resp.optJSONObject("user")
                accountEmail = u?.optString("email", accEmail) ?: accEmail
                isLoggedIn = true
                val mc = u?.optString("my_code", "") ?: ""
                vehicleMap = emptyMap()
                centeredOnce = false
                saveVehicles(emptyList(), "")
                if (mc.isNotEmpty()) mergeFromServer(mc)
                Toast.makeText(context, "Hoş geldin, $accountEmail", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                accError = e.message ?: "Giriş başarısız"
            }
            accBusy = false
        }
    }

    val selected: VehicleEntry? = vehicles.firstOrNull { keyOf(it) == selectedKey } ?: vehicles.firstOrNull()
    val selectedFriend: Friend? = selected?.let { vehicleMap[keyOf(it)] }

    fun fuelTypeOf(entry: VehicleEntry): String =
        (vehicles.firstOrNull { it.deviceId == entry.deviceId }?.fuelType ?: entry.fuelType)
            .takeIf { it == "benzin" || it == "dizel" || it == "lpg" } ?: fuelTypeSel

    fun fetchFuelUsage(entry: VehicleEntry) {
        scope.launch {
            try {
                val resp = AccountSync.dbGetAuth("fuel_usage_list", "code=${entry.code}&deviceid=${entry.deviceId}&days=62")
                val arr = resp.optJSONArray("rows")
                val list = mutableListOf<JSONObject>()
                if (arr != null) for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                if (entry.deviceId == selected?.deviceId) fuelUsage = list
            } catch (_: Exception) {}
        }
    }

    fun syncFuelUsage(entry: VehicleEntry) {
        val fp = fuelPrices ?: return
        if (!fp.optBoolean("ok", false)) return
        val l100 = fuelInput.replace(",", ".").toFloatOrNull() ?: entry.fuelL100
        if (l100 <= 0f) return
        val ft = fuelTypeOf(entry)
        val price = fp.optDouble(ft, 0.0)
        if (price <= 0) return
        val snapshot = calDayKm.toMap()
        val avgSnapshot = calDayAvg.toMap()
        if (snapshot.isEmpty()) return
        scope.launch {
            try {
                for ((day, meters) in snapshot) {
                    val km = meters / 1000.0
                    if (km <= 0.0) continue
                    val liters = km * l100 / 100.0
                    AccountSync.dbPostAuth("fuel_usage_save", JSONObject().apply {
                        put("code", entry.code); put("deviceid", entry.deviceId); put("day", day)
                        put("km", km); put("liters", liters); put("price", price); put("cost", liters * price)
                        put("fueltype", ft); put("l100", l100.toDouble()); put("avgSpeed", (avgSnapshot[day] ?: 0f).toDouble())
                    })
                }
                fetchFuelUsage(entry)
            } catch (_: Exception) {}
        }
    }

    suspend fun loadCalMonth(entry: VehicleEntry) {
        val beginCal = java.util.Calendar.getInstance().apply {
            set(calYear, calMonth, 1, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        val endCal = java.util.Calendar.getInstance().apply {
            set(calYear, calMonth, 1, 0, 0, 0); set(java.util.Calendar.MILLISECOND, 0)
            add(java.util.Calendar.MONTH, 1)
        }
        val begin = beginCal.timeInMillis
        val end = minOf(endCal.timeInMillis, System.currentTimeMillis())
        try {
            val resp = AccountSync.dbGetAuth("vehicle_history", "code=${entry.code}&deviceid=${entry.deviceId}&begin=$begin&end=$end")
            val arr = resp.optJSONArray("points") ?: return
            val pts = mutableListOf<TrackPoint>()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONArray(i) ?: continue
                pts.add(TrackPoint(a.optDouble(0, 0.0), a.optDouble(1, 0.0), a.optLong(2, 0L), a.optDouble(3, -1.0).toFloat(), -1f))
            }
            pts.sortBy { it.timeMs }
            val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            val map = mutableMapOf<String, Float>()
            val moveDist = mutableMapOf<String, Double>()
            val moveTime = mutableMapOf<String, Long>()
            for (i in pts.indices) {
                val k = fmt.format(java.util.Date(pts[i].timeMs))
                if (!map.containsKey(k)) map[k] = 0f
                if (i > 0) {
                    val pk = fmt.format(java.util.Date(pts[i - 1].timeMs))
                    if (pk == k) {
                        val r = FloatArray(1)
                        Location.distanceBetween(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon, r)
                        map[k] = map[k]!! + r[0]
                        val dtMs = pts[i].timeMs - pts[i - 1].timeMs
                        if (dtMs > 0) {
                            val segKmh = (r[0].toDouble() / (dtMs / 1000.0)) * 3.6
                            if (segKmh >= 3.0) {
                                moveDist[k] = (moveDist[k] ?: 0.0) + r[0].toDouble()
                                moveTime[k] = (moveTime[k] ?: 0L) + dtMs
                            }
                        }
                    }
                }
            }
            val avgMap = mutableMapOf<String, Float>()
            for ((dayK, distM) in moveDist) {
                val tMs = moveTime[dayK] ?: 0L
                if (tMs > 0) avgMap[dayK] = ((distM / 1000.0) / (tMs / 3600000.0)).toFloat()
            }
            if (entry.deviceId == selected?.deviceId) { calDayKm = map; calDayAvg = avgMap }
            syncFuelUsage(entry)
        } catch (_: Exception) {}
    }

    fun openDay(entry: VehicleEntry, dayKey: String) {
        dayPopKey = dayKey
        dayPopText = "Yükleniyor…"
        dayPopPts = emptyList()
        scope.launch {
            try {
                val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                val dt = fmt.parse(dayKey) ?: return@launch
                val begin = dt.time
                val end = minOf(begin + 86400000L, System.currentTimeMillis())
                val resp = AccountSync.dbGetAuth("vehicle_history", "code=${entry.code}&deviceid=${entry.deviceId}&begin=$begin&end=$end")
                val arr = resp.optJSONArray("points")
                val pts = mutableListOf<TrackPoint>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONArray(i) ?: continue
                        pts.add(TrackPoint(a.optDouble(0, 0.0), a.optDouble(1, 0.0), a.optLong(2, 0L), a.optDouble(3, -1.0).toFloat(), -1f))
                    }
                }
                pts.sortBy { it.timeMs }
                if (pts.size < 2) {
                    dayPopText = "Bu gün için yeterli konum kaydı yok — kayıt devam ediyor.\nAraç hareket ettikçe rota kaydedilir."
                    historyPoints = emptyList(); historyId = null
                } else {
                    var dist = 0.0
                    var moveDistD = 0.0; var moveTimeD = 0L
                    for (i in 1 until pts.size) {
                        val r = FloatArray(1)
                        Location.distanceBetween(pts[i - 1].lat, pts[i - 1].lon, pts[i].lat, pts[i].lon, r)
                        dist += r[0].toDouble()
                        val dtD = pts[i].timeMs - pts[i - 1].timeMs
                        if (dtD > 0) {
                            val segKmhD = (r[0].toDouble() / (dtD / 1000.0)) * 3.6
                            if (segKmhD >= 3.0) { moveDistD += r[0].toDouble(); moveTimeD += dtD }
                        }
                    }
                    val avgKmh = if (moveTimeD > 0) (moveDistD / 1000.0) / (moveTimeD / 3600000.0) else 0.0
                    val timeFmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale("tr", "TR"))
                    dayPopText = "🚗 ${entry.label.ifBlank { entry.deviceId }}\n📍 ${pts.size} nokta • 🛣 ${formatDistance(dist)}\n🕐 ${timeFmt.format(java.util.Date(pts[0].timeMs))} – ${timeFmt.format(java.util.Date(pts[pts.size - 1].timeMs))}" + if (avgKmh > 0) "\nOrtalama hız: " + String.format(java.util.Locale("tr", "TR"), "%.1f", avgKmh) + " km/sa" else ""
                    dayPopPts = pts
                    historyPoints = pts
                    historyId = "vh-${System.currentTimeMillis()}"
                }
            } catch (e: Exception) {
                dayPopText = "Yüklenemedi: ${e.message}"
            }
        }
    }


    fun fetchFuelPrices(force: Boolean = false) {
        scope.launch {
            try {
                val resp = AccountSync.dbGetAuth("fuel_prices", "city=istanbul-avrupa" + if (force) "&force=1" else "")
                fuelPrices = resp
                selected?.let { syncFuelUsage(it); fetchFuelUsage(it) }
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(selected?.let { keyOf(it) }) {
        centeredOnce = false
        historyPoints = emptyList()
        historyId = null
        smsNumber = selected?.sim?.ifBlank { "+905320540665" } ?: "+905320540665"
        plateInput = selected?.label ?: ""
        fuelTypeSel = selected?.fuelType?.takeIf { it == "benzin" || it == "dizel" || it == "lpg" } ?: "benzin"
        fuelInput = selected?.fuelL100?.takeIf { it > 0f }?.let { if (it == it.toInt().toFloat()) it.toInt().toString() else it.toString() } ?: ""
        openFuel = false
        openCal = false
        openPlate = false
        openFence = false
        fenceEnabledSel = selected?.fenceEnabled ?: false
        fenceRadiusSel = if ((selected?.fenceRadius ?: 0) > 0) selected!!.fenceRadius else 500
        fenceLatSel = selected?.fenceLat ?: 0.0
        fenceLonSel = selected?.fenceLon ?: 0.0
        val nowC = java.util.Calendar.getInstance()
        calYear = nowC.get(java.util.Calendar.YEAR); calMonth = nowC.get(java.util.Calendar.MONTH)
        calDayKm = emptyMap(); calDayAvg = emptyMap()
        fuelUsage = emptyList()
        selected?.let { if (isLoggedIn) loadCalMonth(it); if (isLoggedIn) fetchFuelUsage(it) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { hasPermission = hasLocationPermission(context) }

    var pendingSmsCmd by remember { mutableStateOf("") }
    var pendingSmsNum by remember { mutableStateOf("") }
    val smsPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (pendingSmsCmd.isNotEmpty()) {
            if (granted && sendSmsDirect(context, pendingSmsNum, pendingSmsCmd)) {
                Toast.makeText(context, "📩 Kapatma komutu gönderildi: $pendingSmsCmd — cihaz SET OK cevabı verecektir", Toast.LENGTH_LONG).show()
            } else {
                openSmsComposer(context, pendingSmsNum, pendingSmsCmd)
            }
        }
        pendingSmsCmd = ""
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(permissionList())
    }

    // GitHub'dan yeni sürüm var mı denetle (ana uygulama ile aynı sistem)
    var updateAvailable by remember { mutableStateOf(false) }
    var updateVersionName by remember { mutableStateOf("") }
    var updateDismissed by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        try {
            val remote = AppUpdate.fetchRemote()
            if (remote != null && remote.first > AppUpdate.currentVersionCode(context)) {
                updateVersionName = remote.second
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
                    Text("ONT ARAÇ'ın yeni sürümü ($updateVersionName) GitHub'da yayımlandı. Şimdi güncellesin mi?")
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
                        scope.launch {
                            val file = AppUpdate.downloadApk(context, updateVersionName) { p -> downloadProgress = p }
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

    DisposableEffect(hasPermission) {
        if (!hasPermission) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    var lat = loc.latitude; var lon = loc.longitude
                    if (phoneLock.has) {
                        val rr = FloatArray(1)
                        Location.distanceBetween(phoneLock.lat, phoneLock.lon, lat, lon, rr)
                        val spd = if (loc.hasSpeed()) loc.speed else -1f
                        if (rr[0] < 10f && spd < 0.3f) {
                            lat = phoneLock.lat; lon = phoneLock.lon
                        } else {
                            phoneLock.lat = lat; phoneLock.lon = lon
                        }
                    } else {
                        phoneLock.lat = lat; phoneLock.lon = lon; phoneLock.has = true
                    }
                    phoneLoc = TrackPoint(
                        lat, lon,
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
                try { lm?.requestLocationUpdates(p, 2000L, 1f, listener, Looper.getMainLooper()) } catch (_: Exception) {}
            }
            onDispose { try { lm?.removeUpdates(listener) } catch (_: Exception) {} }
        }
    }

    suspend fun fetchVehicle(entry: VehicleEntry): Friend? {
        return try {
            val resp = AccountSync.dbGetAuth("vehicle_get", "code=${entry.code}&deviceid=${entry.deviceId}")
            if (!resp.optBoolean("linked", false)) return null
            val lat = resp.optDouble("lat", 0.0)
            val lon = resp.optDouble("lon", 0.0)
            if (lat == 0.0 && lon == 0.0) return null
            val rawSpeed = resp.optDouble("speed", 0.0)
            val kmh = if (rawSpeed > 300) rawSpeed / 1000.0 else rawSpeed
            val gpsts = resp.optLong("gpsts", 0L)
            Friend(
                id = "vehicle-${resp.optString("deviceId", entry.deviceId)}",
                name = resp.optString("name", "🚗 " + entry.label.ifBlank { entry.deviceId }),
                lat = lat, lon = lon,
                accuracyM = resp.optDouble("acc", -1.0).toFloat(),
                tsMs = if (gpsts > 0) gpsts else System.currentTimeMillis(),
                receivedMs = System.currentTimeMillis(),
                code = "vehicle",
                vehicleStatus = resp.optString("status", ""),
                vehicleTotalKm = resp.optDouble("totalKm", 0.0),
                vehicleMoving = resp.optBoolean("moving", false),
                vehicleSpeedKmh = kmh,
                vehicleIgnition = resp.optBoolean("ignition", resp.optString("status", "").contains("Açık") || resp.optString("status", "").contains("ACC On"))
            )
        } catch (_: Exception) {
            null
        }
    }

    LaunchedEffect(vehicles, isLoggedIn) {
        if (!isLoggedIn) return@LaunchedEffect
        var syncCounter = 0
        while (true) {
            syncCounter++
            if (syncCounter % 4 == 1) {
                try { mergeFromServer(AccountSync.savedMyCode()) } catch (_: Exception) {}
            }
            val snapshotList = vehicles
            for (entry in snapshotList) {
                var f = fetchVehicle(entry)
                if (f == null) {
                    delay(600)
                    f = fetchVehicle(entry)
                }
                if (f != null) {
                    // Park halinde konum kilidi: hız <5 km/sa ise duruyor sayılır; karşılaştırma son kabul edilen GERÇEK konuma göre.
                    // 50 m altı titreşim yoksayılır; gerçek yer değişimi peş peşe 3 FARKLI paketle doğrulanırsa kabul edilir.
                    val accKey = keyOf(entry)
                    val accPrev = acceptedPos[accKey]
                    var f2 = f
                    val effMoving = f.vehicleMoving && f.vehicleSpeedKmh >= 1.0
                    val stationary = !f.vehicleMoving || f.vehicleSpeedKmh < 5.0
                    val fastMoving = f.vehicleMoving && f.vehicleSpeedKmh >= 5.0
                    if (accPrev != null) {
                        val r = FloatArray(1)
                        Location.distanceBetween(accPrev.first, accPrev.second, f.lat, f.lon, r)
                        if (stationary) {
                            if (r[0] < 50f) {
                                f2 = f.copy(lat = accPrev.first, lon = accPrev.second)
                                stablePending.remove(accKey); stableTs.remove(accKey)
                            } else {
                                val cnt = if (stableTs[accKey] == f.tsMs) (stablePending[accKey] ?: 0) else (stablePending[accKey] ?: 0) + 1
                                stableTs[accKey] = f.tsMs
                                stablePending[accKey] = cnt
                                if (cnt < 3) {
                                    f2 = f.copy(lat = accPrev.first, lon = accPrev.second)
                                } else {
                                    stablePending.remove(accKey); stableTs.remove(accKey)
                                    acceptedPos[accKey] = Pair(f.lat, f.lon)
                                }
                            }
                        } else {
                            stablePending.remove(accKey); stableTs.remove(accKey)
                            if (r[0] < 5f) {
                                f2 = f.copy(lat = accPrev.first, lon = accPrev.second)
                            } else {
                                acceptedPos[accKey] = Pair(f.lat, f.lon)
                            }
                        }
                    } else {
                        acceptedPos[accKey] = Pair(f.lat, f.lon)
                    }
                    // Dead reckoning: yalnızca taze pakette (≤15 sn) ve hız ≥5 km/sa ise, en fazla 150 m ileriye tahmin et.
                    var f3 = f2
                    val rawPrev = lastRaw[accKey]
                    if (fastMoving && rawPrev != null && f.tsMs > rawPrev.third) {
                        val dtSec = (f.tsMs - rawPrev.third) / 1000.0
                        val ageSec = ((System.currentTimeMillis() - f.tsMs) / 1000.0).coerceIn(0.0, 15.0)
                        if (dtSec in 1.0..300.0 && ageSec > 1.0) {
                            var dLat = f.lat + ((f.lat - rawPrev.first) / dtSec) * ageSec * 0.85
                            var dLon = f.lon + ((f.lon - rawPrev.second) / dtSec) * ageSec * 0.85
                            val off = FloatArray(1)
                            Location.distanceBetween(f.lat, f.lon, dLat, dLon, off)
                            if (off[0] > 150f) {
                                val sc = 150.0 / off[0].toDouble()
                                dLat = f.lat + (dLat - f.lat) * sc
                                dLon = f.lon + (dLon - f.lon) * sc
                            }
                            f3 = f2.copy(lat = dLat, lon = dLon)
                        }
                    }
                    lastRaw[accKey] = Triple(f.lat, f.lon, f.tsMs)
                    vehicleMap = vehicleMap + (keyOf(entry) to f3)
                    try {
                        val lp = context.getSharedPreferences("ont_lastpos", Context.MODE_PRIVATE)
                        val sval = "${f2.lat},${f2.lon}"
                        if (lp.getString(entry.deviceId, null) != sval) lp.edit().putString(entry.deviceId, sval).apply()
                    } catch (_: Exception) {}
                    IgnitionWatcher.check(context, entry.deviceId, entry.label.ifBlank { entry.deviceId }, f2.vehicleIgnition)
                    GeofenceWatcher.check(context, entry.deviceId, entry.label.ifBlank { entry.deviceId }, entry.fenceEnabled, entry.fenceLat, entry.fenceLon, entry.fenceRadius, f2.lat, f2.lon)
                    // Araba konumu hep ortalı: her güncellemede seçili araca ortala (rota görünümünde değilse)
                    if (historyId == null && selected != null && keyOf(entry) == keyOf(selected)) {
                        val fp = focusPoint
                        if (fp == null || kotlin.math.abs(fp.lat - f2.lat) > 0.00001 || kotlin.math.abs(fp.lon - f2.lon) > 0.00001) {
                            focusPoint = TrackPoint(f3.lat, f3.lon, f3.tsMs, f3.accuracyM)
                            focusTick++
                        }
                    }
                }
            }
            delay(2_000)
        }
    }

    LaunchedEffect(isLoggedIn) {
        if (isLoggedIn) {
            VehicleWatchService.start(context)
            if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
            try {
                val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                val wp = context.getSharedPreferences("vehicle_watch", Context.MODE_PRIVATE)
                if (pm != null && !pm.isIgnoringBatteryOptimizations(context.packageName) && wp.getString("batt_prompted", null) == null) {
                    wp.edit().putString("batt_prompted", "1").apply()
                    val intent = Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:" + context.packageName))
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
            } catch (_: Exception) {}
        }
    }

    LaunchedEffect(Unit) {
        if (!isLoggedIn) return@LaunchedEffect
        val c = AccountSync.savedMyCode()
        if (c.isNotEmpty()) mergeFromServer(c)
        fetchFuelPrices()
    }

    fun fetchHistory(entry: VehicleEntry, begin: Long, end: Long) {
        Toast.makeText(context, "📜 Araç geçmişi yükleniyor…", Toast.LENGTH_SHORT).show()
        scope.launch {
            try {
                val resp = AccountSync.dbGetAuth("vehicle_history", "code=${entry.code}&deviceid=${entry.deviceId}&begin=$begin&end=$end")
                val arr = resp.optJSONArray("points")
                val pts = mutableListOf<TrackPoint>()
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONArray(i) ?: continue
                        pts.add(TrackPoint(a.optDouble(0, 0.0), a.optDouble(1, 0.0), a.optLong(2, 0L), a.optDouble(3, -1.0).toFloat(), -1f))
                    }
                }
                if (pts.size < 2) {
                    Toast.makeText(context, "Bu aralıkta yeterli araç geçmişi yok — kayıt devam ediyor", Toast.LENGTH_LONG).show()
                } else {
                    historyPoints = pts
                    historyId = "vh-${System.currentTimeMillis()}"
                }
            } catch (_: Exception) {
                Toast.makeText(context, "Araç geçmişi alınamadı", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun focusVehicle() {
        historyPoints = emptyList(); historyId = null
        val v = selectedFriend
        if (v != null) {
            focusPoint = TrackPoint(v.lat, v.lon, v.tsMs, v.accuracyM)
            focusTick++
        } else {
            // Henüz konum gelmediyse kayıtlı son konuma ortala
            try {
                val lp = context.getSharedPreferences("ont_lastpos", Context.MODE_PRIVATE)
                val devId = (selectedKey.substringAfter("|", "").takeIf { it.isNotEmpty() })
                    ?: vehicles.firstOrNull()?.deviceId
                var stored = devId?.let { lp.getString(it, null) }
                if (stored == null) stored = lp.all.values.filterIsInstance<String>().firstOrNull()
                val parts = stored?.split(",")
                val la = parts?.getOrNull(0)?.toDoubleOrNull()
                val lo = parts?.getOrNull(1)?.toDoubleOrNull()
                if (la != null && lo != null) {
                    focusPoint = TrackPoint(la, lo, 0L)
                    focusTick++
                }
            } catch (_: Exception) {}
        }
        // Şimdi taze konumu çekip ona ortala
        val entry = selected ?: vehicles.firstOrNull()
        if (entry != null) {
            scope.launch {
                val fresh = fetchVehicle(entry)
                if (fresh != null) {
                    vehicleMap = vehicleMap + (keyOf(entry) to fresh)
                    focusPoint = TrackPoint(fresh.lat, fresh.lon, fresh.tsMs, fresh.accuracyM)
                    focusTick++
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Column(modifier = Modifier.fillMaxSize().background(Ui.Paper).statusBarsPadding().navigationBarsPadding().imePadding()) {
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
                Text("Arabanız nerede? 🚗", fontSize = 13.sp, color = Color(0xFF6B6257))
            }
            val v = selectedFriend
            if (v != null) {
                StatusChip(
                    if (v.vehicleMoving && v.vehicleSpeedKmh >= 1.0) "🟢 " + String.format(java.util.Locale("tr", "TR"), "%.1f", v.vehicleSpeedKmh) + " km/sa" else "⚪ Parkta",
                    if (v.vehicleMoving && v.vehicleSpeedKmh >= 1.0) Ui.Green else Color.White, Ui.Ink
                )
            }
        }

        if (isLoggedIn && vehicles.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (e in vehicles) {
                    val sel = selected != null && keyOf(e) == keyOf(selected)
                    Box(
                        modifier = Modifier
                            .shadow(2.dp, RoundedCornerShape(50))
                            .clip(RoundedCornerShape(50))
                            .background(if (sel) Ui.Yellow else Color.White, RoundedCornerShape(50))
                            .border(2.dp, Ui.Ink, RoundedCornerShape(50))
                            .clickable {
                                selectedKey = keyOf(e)
                                prefs.edit().putString("sel_vehicle", selectedKey).apply()
                                centeredOnce = false
                                historyPoints = emptyList(); historyId = null
                                val f = vehicleMap[keyOf(e)]
                                if (f != null) { focusPoint = TrackPoint(f.lat, f.lon, f.tsMs, f.accuracyM); focusTick++; centeredOnce = true }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        val vf = vehicleMap[keyOf(e)]
                        val speedTxt = if (vf != null && vf.vehicleMoving && vf.vehicleSpeedKmh >= 1.0) " • " + String.format(java.util.Locale("tr", "TR"), "%.1f", vf.vehicleSpeedKmh) + " km/sa" else ""
                        Text("🚗 " + e.label.ifBlank { e.deviceId } + speedTxt, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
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
                friends = vehicleMap.values.toList(),
                focusPoint = focusPoint,
                focusTick = focusTick,
                focusZoom = if (selectedFriend?.vehicleMoving == true && (selectedFriend?.vehicleSpeedKmh ?: 0.0) >= 1.0) 18.5 else 17.5,
                fenceCenter = selected?.takeIf { it.fenceEnabled && it.fenceLat != 0.0 }?.let { org.osmdroid.util.GeoPoint(it.fenceLat, it.fenceLon) },
                fenceRadiusM = (selected?.fenceRadius ?: 0).toDouble()
            )
            Column(
                modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.End
            ) {
                RoundIconButton("⚙", "Menüler", selected = menuOpen) { menuOpen = !menuOpen }
                RoundIconButton("◎", "Araba konumuma git") { focusVehicle() }
                RoundIconButton("＋", "Yakınlaştır") { zoomDelta++ }
                RoundIconButton("－", "Uzaklaştır") { zoomDelta-- }
            }
            if (vehicles.isEmpty()) {
                Box(modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    StatusChip(if (!isLoggedIn) "Giriş yapın" else "Araç bekleniyor", Ui.SoftYellow, Ui.Ink)
                }
            }
            if (historyId != null) {
                Box(modifier = Modifier.align(Alignment.TopStart).padding(12.dp)) {
                    SketchButton("← Geri", Ui.Yellow, modifier = Modifier.width(118.dp), fontSize = 13, heightDp = 42) {
                        historyPoints = emptyList(); historyId = null
                        if (selectedFriend != null) focusVehicle()
                    }
                }
            }
            if (isLoggedIn && menuOpen) {
                Column(
                    modifier = Modifier.align(Alignment.TopEnd)
                        .padding(top = 242.dp, end = 12.dp, bottom = 12.dp)
                        .fillMaxWidth(0.92f)
                        .widthIn(max = 340.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
        SketchCard {
            val v = selectedFriend
            val entry = selected
            if (entry == null) {
                Text("🚗 Henüz araç yok", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                Text("Hesabınıza bağlı araçlar burada otomatik görünür.", fontSize = 12.sp, color = Color(0xFF6B6257))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("👤 $accountEmail", fontSize = 12.sp, color = Color(0xFF6B6257), modifier = Modifier.weight(1f))
                    Text("Çıkış", fontSize = 12.sp, color = Ui.Coral, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { doLogout() }.padding(6.dp))
                }
            } else if (v == null) {
                Text("🚗 " + entry.label.ifBlank { entry.deviceId }, fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                Text("Konum bekleniyor…", fontSize = 13.sp, color = Color(0xFF6B6257))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("👤 $accountEmail", fontSize = 12.sp, color = Color(0xFF6B6257), modifier = Modifier.weight(1f))
                    Text("Çıkış", fontSize = 12.sp, color = Ui.Coral, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { doLogout() }.padding(6.dp))
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openCard = !openCard },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(v.name, fontSize = 17.sp, fontWeight = FontWeight.Black, color = Ui.Ink)
                    }
                    Text("⚙", modifier = Modifier.rotate(if (openCard) 45f else 0f), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                }
                val distText = phoneLoc?.let { me ->
                    val r = FloatArray(1)
                    Location.distanceBetween(me.lat, me.lon, v.lat, v.lon, r)
                    formatDistance(r[0].toDouble())
                } ?: ""
                val info = buildString {
                    if (v.vehicleStatus.isNotBlank()) append(v.vehicleStatus)
                    if (v.vehicleMoving && v.vehicleSpeedKmh >= 1.0) append(if (isNotEmpty()) " • " else "").append("${String.format(java.util.Locale("tr", "TR"), "%.1f", v.vehicleSpeedKmh)} km/sa")
                    if (v.vehicleTotalKm > 0) append(if (isNotEmpty()) " • " else "").append("Toplam ${formatDistance(v.vehicleTotalKm * 1000)}")
                    append(if (isNotEmpty()) " • " else "").append(ageText(v.tsMs, nowTick))
                    if (distText.isNotEmpty()) append(" • $distText uzakta")
                }
                Text(info, fontSize = 13.sp, color = Color(0xFF6B6257))
                if (v.tsMs > 0 && nowTick - v.tsMs > 120000) {
                    Text("⚠️ Son konum paketi " + ageText(v.tsMs, nowTick) + " — cihaz yeni konum göndermiyor (kapalı alan/GPS sorunu olabilir). SMS menüsünden 'Konumu Sor' deneyin.", fontSize = 11.sp, color = Ui.Coral)
                }
                if (openCard) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("👤 $accountEmail", fontSize = 12.sp, color = Color(0xFF6B6257), modifier = Modifier.weight(1f))
                        Text("Çıkış", fontSize = 12.sp, color = Ui.Coral, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { doLogout() }.padding(6.dp))
                    }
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
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { openCal = !openCal },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("📅 Sürüş Geçmişi — Aylık Takvim", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                        Text("⚙", modifier = Modifier.rotate(if (openCal) 45f else 0f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (openCal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SketchButton("‹", Color.White, modifier = Modifier.width(44.dp), fontSize = 16, heightDp = 36) {
                            val c = java.util.Calendar.getInstance(); c.set(calYear, calMonth, 1)
                            c.add(java.util.Calendar.MONTH, -1)
                            calYear = c.get(java.util.Calendar.YEAR); calMonth = c.get(java.util.Calendar.MONTH)
                            calDayKm = emptyMap(); calDayAvg = emptyMap()
                            scope.launch { loadCalMonth(entry) }
                        }
                        val monthTitle = java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale("tr", "TR")).format(java.util.Calendar.getInstance().apply { set(calYear, calMonth, 1) }.time)
                        Text(monthTitle, modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                        val nowCal = java.util.Calendar.getInstance()
                        val isCurrentMonth = calYear == nowCal.get(java.util.Calendar.YEAR) && calMonth == nowCal.get(java.util.Calendar.MONTH)
                        SketchButton("›", Color.White, modifier = Modifier.width(44.dp), fontSize = 16, heightDp = 36, enabled = !isCurrentMonth) {
                            val c = java.util.Calendar.getInstance(); c.set(calYear, calMonth, 1)
                            c.add(java.util.Calendar.MONTH, 1)
                            calYear = c.get(java.util.Calendar.YEAR); calMonth = c.get(java.util.Calendar.MONTH)
                            calDayKm = emptyMap(); calDayAvg = emptyMap()
                            scope.launch { loadCalMonth(entry) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Row {
                        listOf("Pzt", "Sal", "Çar", "Per", "Cum", "Cmt", "Paz").forEach { w ->
                            Text(w, modifier = Modifier.weight(1f), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color(0xFF8A7F6B), textAlign = TextAlign.Center)
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    run {
                        val firstCal = java.util.Calendar.getInstance().apply { set(calYear, calMonth, 1) }
                        val firstDow = (firstCal.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7
                        val daysIn = firstCal.getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
                        val todayKey = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                        val cells = List(firstDow) { 0 } + (1..daysIn).toList()
                        cells.chunked(7).forEach { rowDays ->
                            Row {
                                rowDays.forEach { d ->
                                    if (d == 0) {
                                        Spacer(Modifier.weight(1f))
                                    } else {
                                        val dtKey = "%04d-%02d-%02d".format(calYear, calMonth + 1, d)
                                        val isToday = dtKey == todayKey
                                        val future = dtKey > todayKey
                                        val km = calDayKm[dtKey]
                                        Box(
                                            modifier = Modifier.weight(1f).padding(1.dp)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(if (isToday) Ui.Yellow else Color.White)
                                                .border(if (isToday) 2.dp else 1.dp, if (isToday) Ui.Ink else Color(0xFFD8CFBB), RoundedCornerShape(8.dp))
                                                .then(if (!future) Modifier.clickable { openDay(entry, dtKey) } else Modifier)
                                                .padding(vertical = 4.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                                Text("$d", fontSize = 12.sp, fontWeight = if (isToday) FontWeight.Black else FontWeight.Bold, color = if (future) Color(0xFFB9AF9C) else Ui.Ink)
                                                if (km != null) {
                                                    Text(
                                                        if (km >= 1000f) String.format(java.util.Locale("tr", "TR"), "%.1f km", km / 1000f)
                                                        else if (km > 0f) "${km.toInt()} m" else "•",
                                                        fontSize = 8.sp, fontWeight = FontWeight.Bold, color = Color(0xFF6B6257)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                                repeat((7 - rowDays.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                    Text("• işareti kayıt olan günleri gösterir. Güne dokununca popup açılır.", fontSize = 11.sp, color = Color(0xFF8A7F6B))
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { openFuel = !openFuel },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("⛽ Yakıt", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                        Text("⚙", modifier = Modifier.rotate(if (openFuel) 45f else 0f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (openFuel) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (ft in listOf("benzin" to "Benzin", "dizel" to "Dizel", "lpg" to "LPG")) {
                            val sel = fuelTypeSel == ft.first
                            Box(
                                modifier = Modifier.weight(1f).shadow(2.dp, RoundedCornerShape(50)).clip(RoundedCornerShape(50))
                                    .background(if (sel) Ui.Yellow else Color.White, RoundedCornerShape(50))
                                    .border(2.dp, Ui.Ink, RoundedCornerShape(50))
                                    .clickable { fuelTypeSel = ft.first }
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(ft.second, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Ui.Ink) }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = fuelInput,
                        onValueChange = { fuelInput = it.replace(",", ".").filter { ch -> ch.isDigit() || ch == '.' }.take(6) },
                        label = { Text("100 km'de tüketim (L/100km)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SketchButton("Yakıtı Kaydet", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                            val l100 = fuelInput.replace(",", ".").toFloatOrNull()
                            if (l100 == null || l100 <= 0f || l100 > 60f) {
                                Toast.makeText(context, "100 km tüketimini girin (örn: 7,5)", Toast.LENGTH_LONG).show()
                            } else {
                                scope.launch {
                                    try {
                                        AccountSync.dbPostAuth("vehicle_fuel_set", JSONObject().apply {
                                            put("code", entry.code); put("deviceid", entry.deviceId); put("fueltype", fuelTypeSel); put("l100", l100.toDouble())
                                        })
                                        val updated = vehicles.map { if (keyOf(it) == keyOf(entry)) it.copy(fuelType = fuelTypeSel, fuelL100 = l100) else it }
                                        saveVehicles(updated, keyOf(entry))
                                        openFuel = false
                                        syncFuelUsage(entry)
                                        Toast.makeText(context, "⛽ Yakıt kaydedildi", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                        SketchButton("↻ Fiyatları Güncelle", Color.White, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 42) {
                            fetchFuelPrices(true)
                        }
                    }
                    }
                    run {
                        val fp = fuelPrices
                        val l100v = fuelInput.replace(",", ".").toFloatOrNull() ?: entry.fuelL100
                        if (fp != null && fp.optBoolean("ok", false)) {
                            val price = fp.optDouble(fuelTypeSel, 0.0)
                            if (price > 0 && l100v > 0f) {
                                val cost100 = price * l100v
                                val todayKey2 = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                                val typeName = when (fuelTypeSel) { "dizel" -> "Dizel"; "lpg" -> "LPG"; else -> "Benzin" }
                                val tr = java.util.Locale("tr", "TR")
                                val priceStr = String.format(tr, "%.2f", price)
                                var infoStr = "⛽ $typeName $priceStr ₺/L • 100 km ≈ ₺" + String.format(tr, "%.0f", cost100)
                                fun usageLine(label: String, km: Float, liters: Double, cost: Double, avgKmh: Double = 0.0): String? {
                                    if (km <= 0f) return null
                                    var line = "\n$label " + String.format(tr, "%.1f", km) + " km • " + String.format(tr, "%.1f", liters) + " L ≈ ₺" + String.format(tr, "%.0f", cost)
                                    if (avgKmh > 0) line += " • ort. " + String.format(tr, "%.1f", avgKmh) + " km/sa"
                                    return line
                                }
                                if (fuelUsage.isNotEmpty()) {
                                    var tKm = 0f; var tL = 0.0; var tC = 0.0; var tH = 0.0
                                    var wKm = 0f; var wL = 0.0; var wC = 0.0; var wH = 0.0
                                    var mKm = 0f; var mL = 0.0; var mC = 0.0; var mH = 0.0
                                    val cutoffKey = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() - 6L * 86400000L))
                                    val monthPrefix = todayKey2.take(7)
                                    for (row in fuelUsage) {
                                        val day = row.optString("day", "")
                                        val km = row.optDouble("km", 0.0).toFloat()
                                        val liters = row.optDouble("liters", 0.0)
                                        val cost = row.optDouble("cost", 0.0)
                                        if (day == todayKey2) { tKm += km; tL += liters; tC += cost }
                                        if (day >= cutoffKey) { wKm += km; wL += liters; wC += cost }
                                        if (day.startsWith(monthPrefix)) { mKm += km; mL += liters; mC += cost }
                                        val avgR = row.optDouble("avgSpeed", 0.0)
                                        if (avgR > 0) {
                                            val hrs = km / avgR
                                            if (day == todayKey2) tH += hrs
                                            if (day >= cutoffKey) wH += hrs
                                            if (day.startsWith(monthPrefix)) mH += hrs
                                        }
                                    }
                                    usageLine("Bugün", tKm, tL, tC, if (tH > 0) tKm / tH else 0.0)?.let { infoStr += it }
                                    usageLine("Son 7 gün", wKm, wL, wC, if (wH > 0) wKm / wH else 0.0)?.let { infoStr += it }
                                    usageLine("Bu ay", mKm, mL, mC, if (mH > 0) mKm / mH else 0.0)?.let { infoStr += it }
                                } else {
                                    val todayKm = (calDayKm[todayKey2] ?: 0f) / 1000f
                                    val monthKm = calDayKm.values.sum() / 1000f
                                    var weekKm = 0f
                                    val cutoffKey2 = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(System.currentTimeMillis() - 6L * 86400000L))
                                    for ((day, meters) in calDayKm) {
                                        if (day >= cutoffKey2) weekKm += meters / 1000f
                                    }
                                    fun wAvgFor(days: Collection<String>): Double {
                                        var totKm = 0.0; var totH = 0.0
                                        for (dayK in days) {
                                            val avgD = (calDayAvg[dayK] ?: 0f).toDouble()
                                            val kmD = (calDayKm[dayK] ?: 0f) / 1000.0
                                            if (avgD > 0 && kmD > 0) { totKm += kmD; totH += kmD / avgD }
                                        }
                                        return if (totH > 0) totKm / totH else 0.0
                                    }
                                    usageLine("Bugün", todayKm, (todayKm * l100v / 100f).toDouble(), (todayKm * l100v / 100f * price).toDouble(), (calDayAvg[todayKey2] ?: 0f).toDouble())?.let { infoStr += it }
                                    usageLine("Son 7 gün", weekKm, (weekKm * l100v / 100f).toDouble(), (weekKm * l100v / 100f * price).toDouble(), wAvgFor(calDayKm.keys.filter { it >= cutoffKey2 }))?.let { infoStr += it }
                                    if (monthKm > todayKm) usageLine("Bu ay", monthKm, (monthKm * l100v / 100f).toDouble(), (monthKm * l100v / 100f * price).toDouble(), wAvgFor(calDayKm.keys))?.let { infoStr += it }
                                }
                                Text(infoStr, fontSize = 12.sp, color = Color(0xFF6B6257))
                                val fetchedAt = fp.optLong("fetchedAt", 0L)
                                if (fetchedAt > 0) {
                                    val dateStr = java.text.SimpleDateFormat("d MMM HH:mm", tr).format(java.util.Date(fetchedAt))
                                    Text("Petrol Ofisi • " + fp.optString("cityLabel", "İstanbul Avrupa") + " • " + dateStr, fontSize = 10.sp, color = Color(0xFF8A7F6B))
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { openPlate = !openPlate },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("🏷 Plaka", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                        Text("⚙", modifier = Modifier.rotate(if (openPlate) 45f else 0f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (openPlate) {
                    OutlinedTextField(
                        value = plateInput,
                        onValueChange = { plateInput = it.take(32) },
                        label = { Text("Plaka") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SketchButton("Plakayı Kaydet", Ui.Green, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                            val newLabel = plateInput.trim()
                            if (newLabel.isEmpty()) {
                                Toast.makeText(context, "Plaka boş olamaz", Toast.LENGTH_SHORT).show()
                            } else {
                                scope.launch {
                                    try {
                                        AccountSync.dbPostAuth("vehicle_rename", JSONObject().apply {
                                            put("code", entry.code); put("deviceid", entry.deviceId); put("name", newLabel)
                                        })
                                        val updated = vehicles.map { if (keyOf(it) == keyOf(entry)) it.copy(label = newLabel) else it }
                                        saveVehicles(updated, keyOf(entry))
                                        openPlate = false
                                        Toast.makeText(context, "Plaka kaydedildi: $newLabel", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                        SketchButton("🗑 Aracı Kaldır", Ui.Coral, Color.White, modifier = Modifier.weight(1f), fontSize = 13, heightDp = 42) {
                            scope.launch {
                                try {
                                    AccountSync.dbPostAuth("vehicle_unlink", JSONObject().apply {
                                        put("code", entry.code); put("deviceid", entry.deviceId)
                                    })
                                } catch (_: Exception) {}
                                val remaining = vehicles.filter { keyOf(it) != keyOf(entry) }
                                vehicleMap = vehicleMap - keyOf(entry)
                                saveVehicles(remaining, remaining.firstOrNull()?.let { keyOf(it) } ?: "")
                                if (remaining.isEmpty()) { historyPoints = emptyList(); historyId = null }
                                Toast.makeText(context, "Araç kaldırıldı", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { openFence = !openFence },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("🛡️ Çember (Alan)", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                        Text("⚙", modifier = Modifier.rotate(if (openFence) 45f else 0f), fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    }
                    Spacer(Modifier.height(6.dp))
                    if (openFence) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SketchButton("Çember Kapalı", if (!fenceEnabledSel) Ui.Blue else Color.White, if (!fenceEnabledSel) Color.White else Ui.Ink, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 40) { fenceEnabledSel = false }
                            SketchButton("Çember Açık", if (fenceEnabledSel) Ui.Blue else Color.White, if (fenceEnabledSel) Color.White else Ui.Ink, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 40) { fenceEnabledSel = true }
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SketchButton("−", Color.White, modifier = Modifier.width(48.dp), fontSize = 18, heightDp = 40) { fenceRadiusSel = (fenceRadiusSel - 50).coerceAtLeast(50) }
                            Text("$fenceRadiusSel m", modifier = Modifier.weight(1f), textAlign = TextAlign.Center, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                            SketchButton("+", Color.White, modifier = Modifier.width(48.dp), fontSize = 18, heightDp = 40) { fenceRadiusSel = (fenceRadiusSel + 50).coerceAtMost(5000) }
                        }
                        Spacer(Modifier.height(6.dp))
                        SketchButton("📍 Merkezi Araç Konumu Yap", Color.White, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 42) {
                            fenceLatSel = v.lat; fenceLonSel = v.lon
                            Toast.makeText(context, "Merkez araç konumuna ayarlandı", Toast.LENGTH_SHORT).show()
                        }
                        Spacer(Modifier.height(6.dp))
                        SketchButton("Çemberi Kaydet", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 42) {
                            if (fenceEnabledSel && (fenceLatSel == 0.0 || fenceLonSel == 0.0)) {
                                Toast.makeText(context, "Önce merkezi araç konumu yapın", Toast.LENGTH_LONG).show()
                            } else {
                                scope.launch {
                                    try {
                                        AccountSync.dbPostAuth("vehicle_fence_set", JSONObject().apply {
                                            put("code", entry.code); put("deviceid", entry.deviceId); put("enabled", fenceEnabledSel); put("lat", fenceLatSel); put("lon", fenceLonSel); put("radius", fenceRadiusSel)
                                        })
                                        val updated = vehicles.map { if (keyOf(it) == keyOf(entry)) it.copy(fenceEnabled = fenceEnabledSel, fenceLat = fenceLatSel, fenceLon = fenceLonSel, fenceRadius = fenceRadiusSel) else it }
                                        saveVehicles(updated, keyOf(entry))
                                        val rr2 = FloatArray(1)
                                        Location.distanceBetween(fenceLatSel, fenceLonSel, v.lat, v.lon, rr2)
                                        GeofenceWatcher.seed(context, entry.deviceId, rr2[0] <= fenceRadiusSel.toFloat())
                                        openFence = false
                                        Toast.makeText(context, "🛡️ Çember kaydedildi", Toast.LENGTH_SHORT).show()
                                    } catch (e: Exception) {
                                        Toast.makeText(context, "Kaydedilemedi: ${e.message}", Toast.LENGTH_LONG).show()
                                    }
                                }
                            }
                        }
                        if (fenceLatSel != 0.0 && fenceLonSel != 0.0) {
                            val rr = FloatArray(1)
                            Location.distanceBetween(fenceLatSel, fenceLonSel, v.lat, v.lon, rr)
                            val insideNow = rr[0] <= fenceRadiusSel.toFloat()
                            val statusTxt = if (!fenceEnabledSel) "Çember kapalı" else if (insideNow) "🟢 Araç çemberin içinde" else "🔴 Araç çemberin dışında!"
                            Text("$statusTxt • merkezden " + formatDistance(rr[0].toDouble()), fontSize = 12.sp, color = Color(0xFF6B6257))
                            Text("Merkez: ${fmtCoord(fenceLatSel)}, ${fmtCoord(fenceLonSel)} • Yarıçap: $fenceRadiusSel m", fontSize = 10.sp, color = Color(0xFF8A7F6B))
                        } else {
                            Text("Merkez ayarlı değil — araç konumunu merkez yapın.", fontSize = 12.sp, color = Color(0xFF8A7F6B))
                        }
                    }
                }
            }
        }

        // SMS Komutları — ayrı menü (cihaza kısa yollar)
        SketchCard {
            Column {
                val entry = selected
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openSms = !openSms },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("📩 SMS Komutları", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                        Text("Cihaza: $smsNumber", fontSize = 12.sp, color = Color(0xFF6B6257))
                    }
                    Text("⚙", modifier = Modifier.rotate(if (openSms) 45f else 0f), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                }
                if (openSms) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = smsNumber,
                        onValueChange = { nv ->
                            smsNumber = nv.take(20)
                            if (entry != null) {
                                val updated = vehicles.map { if (keyOf(it) == keyOf(entry)) it.copy(sim = smsNumber) else it }
                                saveVehicles(updated, keyOf(entry))
                            }
                        },
                        label = { Text("Cihaz SIM numarası") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    val commands = listOf(
                        "📍 Konumu Sor" to "6690000",
                        "🔗 Sunucu: Traccar (Bizim Sunucu)" to "8040000 82.70.251.87 5023",
                        "🔁 Sunucu: iTrackSafe (Geri Al)" to "8040000 s2.itracksafe.com 8000",
                        "🌐 APN Ayarla (internet)" to "8030000 internet",
                        "⏱ ACC Açık Aralık 3 sn" to "8050000 3",
                        "⏱ ACC Açık Aralık 5 sn" to "8050000 5",
                        "⏱ ACC Açık Aralık 10 sn" to "8050000 10",
                        "⏱ ACC Kapalı Aralık 300 sn" to "8090000 300",
                        "🔕 Cihaz Kontak SMS'ini Kapat" to "8870000"
                    )
                    for ((label, cmd) in commands) {
                        SketchButton(label, Color.White, modifier = Modifier.fillMaxWidth(), fontSize = 13, heightDp = 42) {
                            if (cmd == "8870000") {
                                // Kontak SMS'lerini kapat: izin varsa doğrudan gönder, yoksa izin iste (verilmezse mesaj uygulamasını aç)
                                if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
                                    if (sendSmsDirect(context, smsNumber.trim(), cmd)) {
                                        Toast.makeText(context, "📩 Kapatma komutu gönderildi: $cmd — cihaz SET OK cevabı verecektir", Toast.LENGTH_LONG).show()
                                    } else {
                                        openSmsComposer(context, smsNumber.trim(), cmd)
                                    }
                                } else {
                                    pendingSmsCmd = cmd
                                    pendingSmsNum = smsNumber.trim()
                                    smsPermLauncher.launch(Manifest.permission.SEND_SMS)
                                }
                            } else {
                                openSmsComposer(context, smsNumber.trim(), cmd)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                    Text(
                        "Düğmeye basınca mesaj uygulaması komut hazır açılır; göndermek için orada Gönder'e basın.",
                        fontSize = 11.sp, color = Color(0xFF8A7F6B)
                    )
                }
            }
        }

        // Araç Ekle — ayrı menü (kod hesap girişinden otomatik gelir, kodsuz)
        SketchCard {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { openAdd = !openAdd },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("➕ Araç Ekle", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                        Text("Aracınız hesabınıza eklenir", fontSize = 12.sp, color = Color(0xFF6B6257))
                    }
                    Text("⚙", modifier = Modifier.rotate(if (openAdd) 45f else 0f), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                }
                if (openAdd) {
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SketchButton("Traccar (Bizim Sunucu)", if (addTraccar) Ui.Blue else Color.White, if (addTraccar) Color.White else Ui.Ink, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 40) { addTraccar = true }
                        SketchButton("GPS51 / iTrackSafe", if (!addTraccar) Ui.Blue else Color.White, if (!addTraccar) Color.White else Ui.Ink, modifier = Modifier.weight(1f), fontSize = 12, heightDp = 40) { addTraccar = false }
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = addDeviceId, onValueChange = { addDeviceId = it.take(32) }, label = { Text("Cihaz ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = addPlate, onValueChange = { addPlate = it.take(32) }, label = { Text("Plaka") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = addSim, onValueChange = { addSim = it.take(20) }, label = { Text("Cihaz SIM numarası") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (addTraccar) {
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(value = addUrl, onValueChange = { addUrl = it.take(200) }, label = { Text("Traccar adresi") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(value = addUser, onValueChange = { addUser = it.take(100) }, label = { Text(if (addTraccar) "Traccar kullanıcı e-postası" else "GPS51 kullanıcı adı") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = addPass, onValueChange = { addPass = it.take(100) },
                        label = { Text("Parola") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    SketchButton("➕ Aracı Ekle", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 14, heightDp = 44) {
                        val code = AccountSync.savedMyCode()
                        val nd = addDeviceId.trim()
                        if (code.isEmpty()) {
                            Toast.makeText(context, "Önce giriş yapın", Toast.LENGTH_LONG).show()
                        } else if (nd.isEmpty() || addUser.isBlank() || addPass.isBlank()) {
                            Toast.makeText(context, "Cihaz ID, kullanıcı adı ve parola gerekli", Toast.LENGTH_LONG).show()
                        } else {
                            scope.launch {
                                try {
                                    if (addTraccar) {
                                        AccountSync.dbPostAuth("traccar_set", JSONObject().apply {
                                            put("code", code); put("url", addUrl.trim()); put("username", addUser.trim()); put("password", addPass); put("deviceid", nd); put("name", addPlate.trim())
                                        })
                                    } else {
                                        AccountSync.dbPostAuth("gps51_set", JSONObject().apply {
                                            put("code", code); put("username", addUser.trim()); put("password", addPass); put("deviceid", nd); put("name", addPlate.trim())
                                        })
                                    }
                                    mergeFromServer(code)
                                    // SIM bilgisini yerelde sakla (SMS menüsü için)
                                    if (addSim.isNotBlank()) {
                                        val updated = vehicles.map { if (it.deviceId == nd) it.copy(sim = addSim.trim()) else it }
                                        saveVehicles(updated, selectedKey.ifBlank { updated.firstOrNull { it.deviceId == nd }?.let { keyOf(it) } ?: "" })
                                    }
                                    addDeviceId = ""; addPlate = ""; addSim = ""; addUser = ""; addPass = ""
                                    openAdd = false
                                    Toast.makeText(context, "🚗 Araç hesabınıza eklendi", Toast.LENGTH_SHORT).show()
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Eklenemedi: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                    }
                }
            }
        }

        // Uygulamayı Paylaş
        SketchCard {
            SketchButton("📤 Uygulamayı Paylaş", Ui.Yellow, modifier = Modifier.fillMaxWidth(), fontSize = 14, heightDp = 44) {
                shareVehicleApp(context)
            }
        }

                }
            }
        }

        if (!isLoggedIn) {
            SketchCard {
                Column {
                    Text("👤 Hesap ile takip", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = Ui.Ink)
                    Text("Araçlarınız hesabınızla otomatik gelir; kod girmenize gerek yok.", fontSize = 12.sp, color = Color(0xFF6B6257))
                    Spacer(Modifier.height(8.dp))
                    if (regMode) {
                        OutlinedTextField(value = accName, onValueChange = { accName = it.take(40) }, label = { Text("Ad Soyad") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(6.dp))
                    }
                    OutlinedTextField(value = accEmail, onValueChange = { accEmail = it.take(100) }, label = { Text("E-posta") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = accPass, onValueChange = { accPass = it.take(100) },
                        label = { Text("Parola") }, singleLine = true,
                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (accError.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(accError, fontSize = 12.sp, color = Ui.Coral)
                    }
                    Spacer(Modifier.height(8.dp))
                    SketchButton(if (accBusy) "Bağlanıyor…" else if (regMode) "Kayıt Ol" else "Giriş Yap", Ui.Green, modifier = Modifier.fillMaxWidth(), fontSize = 14, heightDp = 44) { doAuth() }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        if (regMode) "Zaten hesabın var mı? Giriş yap" else "Hesabın yok mu? Kayıt ol",
                        fontSize = 13.sp, color = Ui.Blue, fontWeight = FontWeight.Bold,
                        modifier = Modifier.clickable { regMode = !regMode; accError = "" }.padding(4.dp)
                    )
                }
            }
        }
    }
    }
    if (dayPopKey != null) {
        val titleFmt = java.text.SimpleDateFormat("d MMMM yyyy EEEE", java.util.Locale("tr", "TR"))
        val titleDate = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).parse(dayPopKey!!)
        AlertDialog(
            onDismissRequest = { dayPopKey = null },
            title = { Text("📅 " + (titleDate?.let { titleFmt.format(it) } ?: dayPopKey!!)) },
            text = { Text(dayPopText) },
            confirmButton = {
                TextButton(onClick = { dayPopKey = null; menuOpen = false }) { Text("🗺 Rotayı Göster") }
            },
            dismissButton = {
                TextButton(onClick = { dayPopKey = null }) { Text("Kapat") }
            }
        )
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
