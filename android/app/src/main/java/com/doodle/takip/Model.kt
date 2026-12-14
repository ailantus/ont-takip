package com.doodle.takip

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val timeMs: Long,
    val speedMs: Float = -1f,      // -1: bilinmiyor
    val accuracyM: Float = -1f     // -1: bilinmiyor
)

data class SavedTrack(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val distanceMeters: Double,
    val durationMs: Long,
    val points: List<TrackPoint>,
    val steps: Int = 0
)

/** Servis + arayüzün paylaştığı canlı takip durumu. */
object TrackerState {
    val points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val currentLocation = MutableStateFlow<TrackPoint?>(null)
    val isTracking = MutableStateFlow(false)
    val isPaused = MutableStateFlow(false)
    val distanceMeters = MutableStateFlow(0.0)
    val startedAtMs = MutableStateFlow(0L)
    val currentSpeedKmh = MutableStateFlow(0.0)
    val steps = MutableStateFlow(0)

    @Volatile private var lastGpsFixMs = 0L
    private var pausedAccumulatedMs = 0L
    private var pausedAtMs = 0L
    private var finished = false
    // Adım sensörü: donanım sayacı cihaz açılışından beri toplamı verir; başlangıç değeri sıfır kabul edilir
    private var stepBaseline = -1f
    private var lastSensorTotal = -1f
    private var pausedStepsAccum = 0

    fun elapsedMs(now: Long = System.currentTimeMillis()): Long {
        val start = startedAtMs.value
        if (start == 0L) return 0L
        val effectiveNow = if (isPaused.value && pausedAtMs > 0) pausedAtMs else now
        return (effectiveNow - start - pausedAccumulatedMs).coerceAtLeast(0L)
    }

    fun start() {
        finished = false
        points.value = emptyList()
        distanceMeters.value = 0.0
        currentSpeedKmh.value = 0.0
        steps.value = 0
        stepBaseline = -1f
        lastSensorTotal = -1f
        pausedStepsAccum = 0
        pausedAccumulatedMs = 0L
        pausedAtMs = 0L
        startedAtMs.value = System.currentTimeMillis()
        isPaused.value = false
        isTracking.value = true
        val cur = currentLocation.value
        if (cur != null) {
            points.value = listOf(cur.copy(timeMs = System.currentTimeMillis()))
        }
    }

    fun pause() {
        if (!isTracking.value || isPaused.value) return
        pausedStepsAccum = steps.value
        pausedAtMs = System.currentTimeMillis()
        isPaused.value = true
        currentSpeedKmh.value = 0.0
    }

    /** Adım sensörü olayı (cihaz açılışından beri toplam adım). */
    fun onStepSensor(totalSinceBoot: Float) {
        if (!isTracking.value) return
        lastSensorTotal = totalSinceBoot
        if (stepBaseline < 0f) stepBaseline = totalSinceBoot
        if (isPaused.value) {
            // Duraklamadaki adımlar sayılmaz: taban çizgisini güncel tut
            stepBaseline = totalSinceBoot
            return
        }
        val delta = totalSinceBoot - stepBaseline
        if (delta < 0f) {
            // Sayaç sıfırlandı (cihaz yeniden başladı): yeni tabandan devam et
            stepBaseline = totalSinceBoot
            return
        }
        steps.value = pausedStepsAccum + delta.toInt()
    }

    /** STEP_DETECTOR yedeği: her olay bir adımdır. */
    fun onStepDetected() {
        if (!isTracking.value || isPaused.value) return
        steps.value += 1
    }

    fun resume() {
        if (!isTracking.value || !isPaused.value) return
        val now = System.currentTimeMillis()
        if (pausedAtMs > 0) pausedAccumulatedMs += (now - pausedAtMs)
        pausedAtMs = 0L
        if (lastSensorTotal >= 0f) stepBaseline = lastSensorTotal
        isPaused.value = false
        // Duraklama sonrası ilk nokta yeni segment başlangıcı sayılır;
        // mesafe hesabında zıplama olmaması için son noktayı tazeleriz.
        val cur = currentLocation.value
        if (cur != null) {
            val pts = points.value
            points.value = pts + cur.copy(timeMs = now)
        }
    }

    fun resetDisplay() {
        finished = false
        points.value = emptyList()
        distanceMeters.value = 0.0
        currentSpeedKmh.value = 0.0
        startedAtMs.value = 0L
        pausedAccumulatedMs = 0L
        pausedAtMs = 0L
        isPaused.value = false
        isTracking.value = false
    }

    /** Bitir: geçerli rotayı döndürür, durumu sıfırlamaz (haritada rota görünmeye devam eder). */
    fun finish(): SavedTrack? {
        if (finished) return null
        finished = true
        val pts = points.value
        val start = startedAtMs.value
        isTracking.value = false
        isPaused.value = false
        currentSpeedKmh.value = 0.0
        if (pts.isEmpty() || start == 0L) return null
        return SavedTrack(
            id = UUID.randomUUID().toString(),
            startMs = start,
            endMs = System.currentTimeMillis(),
            distanceMeters = distanceMeters.value,
            durationMs = elapsedMs(),
            points = pts,
            steps = steps.value
        )
    }

    fun onLocation(loc: Location) {
        val p = TrackPoint(
            lat = loc.latitude,
            lon = loc.longitude,
            timeMs = if (loc.time > 0) loc.time else System.currentTimeMillis(),
            speedMs = if (loc.hasSpeed()) loc.speed else -1f,
            accuracyM = if (loc.hasAccuracy()) loc.accuracy else -1f
        )
        currentLocation.value = p
        val isNetworkProvider = loc.provider == LocationManager.NETWORK_PROVIDER
        if (loc.provider == LocationManager.GPS_PROVIDER) lastGpsFixMs = p.timeMs
        // Arkadaş paylaşımı açıksa konumu yayınla (kendi içinde kısma var)
        FriendsManager.maybePublish(p)
        if (!isTracking.value || isPaused.value) return
        // GSM/ağ kaynaklı nokta yakın zamanda GPS varken rotaya eklenmez (konum sıçraması yapar);
        // GPS hiç yoksa GSM konumu yine de kullanılır
        if (isNetworkProvider && points.value.isNotEmpty() && p.timeMs - lastGpsFixMs < 60_000) return
        // Çok düşük doğruluklu ilk/sallanan noktaları rotaya ekleme (işaretçi yine de güncellenir)
        if (p.accuracyM > 100f && points.value.isNotEmpty()) return

        val pts = points.value
        val last = pts.lastOrNull()
        if (last == null) {
            points.value = listOf(p)
            return
        }
        val results = FloatArray(1)
        Location.distanceBetween(last.lat, last.lon, p.lat, p.lon, results)
        val d = results[0].toDouble()
        val dtSec = (p.timeMs - last.timeMs) / 1000.0
        // İmkânsız sıçrama (teleport): kısa sürede 300 m+ atlama rotaya eklenmez
        if (dtSec in 0.0..10.0 && d > 300.0) return
        // Hareketsizlik titreşimini ele: 3 m'den yakın ve 1 sn'den kısa noktaları ekleme
        if (d < 3.0 && dtSec < 5.0) {
            // Hızı yine de güncelle (cihaz hızı veriyorsa)
            if (p.speedMs >= 0f) currentSpeedKmh.value = p.speedMs * 3.6
            return
        }
        if (dtSec > 0 && d / dtSec < 70.0) { // saatte 250 km üstü hatalı GPS sayılır
            distanceMeters.value += d
            currentSpeedKmh.value = if (p.speedMs >= 0f) p.speedMs * 3.6 else (d / dtSec) * 3.6
        }
        points.value = pts + p
    }

    fun avgSpeedKmh(): Double {
        val elapsedSec = elapsedMs() / 1000.0
        if (elapsedSec <= 0) return 0.0
        return (distanceMeters.value / elapsedSec) * 3.6
    }
}

/**
 * Günlük adım toplamları (kalıcı). Adım sensörü olaylarından beslenir;
 * yarış için bugün / son 7 gün / son 30 gün toplamlarını verir.
 */
object StepStore {
    private const val PREFS = "ont_steps"
    private const val KEY = "daily_json"
    val daily = MutableStateFlow<Map<String, Int>>(emptyMap())

    private var appCtx: Context? = null
    private var baseline = -1f
    private var sensorManager: SensorManager? = null
    private var stepListener: SensorEventListener? = null
    private var registered = false

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        try {
            val json = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
            if (json.isNotEmpty()) {
                val o = JSONObject(json)
                val m = mutableMapOf<String, Int>()
                o.keys().forEach { k -> m[k] = o.optInt(k, 0) }
                daily.value = m
            }
        } catch (_: Exception) {
        }
    }

    fun todayKey(timeMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timeMs))

    fun register(context: Context) {
        init(context)
        if (registered) return
        try {
            if (Build.VERSION.SDK_INT >= 29 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
            ) return
            val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager ?: return
            val sensor = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
                ?: sm.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) ?: return
            sensorManager = sm
            val l = object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent?) {
                    if (event == null || event.values.isEmpty()) return
                    if (event.sensor.type == Sensor.TYPE_STEP_COUNTER) onSensorTotal(event.values[0])
                    else onStepDetected()
                }
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            stepListener = l
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            registered = true
        } catch (_: Exception) {
        }
    }

    fun onSensorTotal(total: Float) {
        if (baseline < 0f) {
            baseline = total
            TrackerState.onStepSensor(total)
            return
        }
        val delta = (total - baseline).toInt()
        if (delta < 0) {
            baseline = total
        } else if (delta > 0) {
            addSteps(delta)
            baseline = total
        }
        TrackerState.onStepSensor(total)
    }

    fun onStepDetected() {
        addSteps(1)
        TrackerState.onStepDetected()
    }

    @Synchronized
    fun addSteps(delta: Int) {
        if (delta <= 0 || appCtx == null) return
        val m = daily.value.toMutableMap()
        val k = todayKey()
        m[k] = (m[k] ?: 0) + delta
        val cutoff = todayKey(System.currentTimeMillis() - 89L * 24 * 3600 * 1000)
        m.keys.removeAll { it < cutoff }
        daily.value = m
        persistDaily()
        AccountSync.queueStepsSync()
    }

    /** Sunucudan gelen günlük değerlerle birleştirir (gün bazında en büyüğü alır). */
    @Synchronized
    fun mergeDaily(server: Map<String, Int>) {
        if (server.isEmpty() || appCtx == null) return
        val m = daily.value.toMutableMap()
        var changed = false
        server.forEach { (k, v) ->
            if (v > (m[k] ?: 0)) {
                m[k] = v
                changed = true
            }
        }
        if (!changed) return
        val cutoff = todayKey(System.currentTimeMillis() - 89L * 24 * 3600 * 1000)
        m.keys.removeAll { it < cutoff }
        daily.value = m
        persistDaily()
    }

    private fun persistDaily() {
        try {
            val o = JSONObject()
            daily.value.forEach { (key, v) -> o.put(key, v) }
            appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString(KEY, o.toString())?.apply()
        } catch (_: Exception) {
        }
    }

    /** (bugün, son 7 gün, son 30 gün) adım toplamları */
    fun totals(): Triple<Int, Int, Int> {
        val m = daily.value
        val today = todayKey()
        val weekCutoff = todayKey(System.currentTimeMillis() - 6L * 24 * 3600 * 1000)
        val monthCutoff = todayKey(System.currentTimeMillis() - 29L * 24 * 3600 * 1000)
        var t = 0; var w = 0; var mo = 0
        for ((k, v) in m) {
            if (k == today) t += v
            if (k >= weekCutoff) w += v
            if (k >= monthCutoff) mo += v
        }
        return Triple(t, w, mo)
    }
}

/** Kayıtlı takip geçmişini cihazda JSON dosyasında saklar. */
object TrackStore {
    private fun file(context: Context) = File(context.filesDir, "tracks.json")

    @Synchronized
    fun load(context: Context): List<SavedTrack> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        return try {
            val arr = JSONArray(f.readText())
            val out = mutableListOf<SavedTrack>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val ptsArr = o.optJSONArray("points") ?: JSONArray()
                val pts = mutableListOf<TrackPoint>()
                for (j in 0 until ptsArr.length()) {
                    val pa = ptsArr.getJSONArray(j)
                    pts.add(
                        TrackPoint(
                            lat = pa.getDouble(0),
                            lon = pa.getDouble(1),
                            timeMs = pa.optLong(2, 0L),
                            speedMs = pa.optDouble(3, -1.0).toFloat(),
                            accuracyM = pa.optDouble(4, -1.0).toFloat()
                        )
                    )
                }
                out.add(
                    SavedTrack(
                        id = o.getString("id"),
                        startMs = o.getLong("start"),
                        endMs = o.getLong("end"),
                        distanceMeters = o.getDouble("dist"),
                        durationMs = o.getLong("dur"),
                        points = pts,
                        steps = o.optInt("steps", 0)
                    )
                )
            }
            out.sortedByDescending { it.startMs }
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun save(context: Context, track: SavedTrack) {
        val all = load(context).toMutableList()
        all.add(0, track)
        writeAll(context, all)
    }

    @Synchronized
    fun delete(context: Context, id: String) {
        writeAll(context, load(context).filter { it.id != id })
    }

    /** Sunucudaki geçmişle birleştir (eksik kayıtları ekle). */
    @Synchronized
    fun merge(context: Context, incoming: List<SavedTrack>) {
        if (incoming.isEmpty()) return
        val all = load(context).toMutableList()
        val ids = all.map { it.id }.toHashSet()
        var added = false
        for (t in incoming) {
            if (ids.add(t.id)) { all.add(t); added = true }
        }
        if (added) writeAll(context, all.sortedByDescending { it.startMs })
    }

    private fun writeAll(context: Context, tracks: List<SavedTrack>) {
        val arr = JSONArray()
        for (t in tracks) {
            val o = JSONObject()
            o.put("id", t.id)
            o.put("start", t.startMs)
            o.put("end", t.endMs)
            o.put("dist", t.distanceMeters)
            o.put("dur", t.durationMs)
            o.put("steps", t.steps)
            val pts = JSONArray()
            for (p in t.points) {
                pts.put(JSONArray().put(p.lat).put(p.lon).put(p.timeMs).put(p.speedMs.toDouble()).put(p.accuracyM.toDouble()))
            }
            o.put("points", pts)
            arr.put(o)
        }
        file(context).writeText(arr.toString())
    }
}

// ---------- Biçimlendirme yardımcıları ----------

fun formatDistance(meters: Double): String {
    return if (meters < 1000) "${meters.roundInt()} m"
    else String.format(Locale("tr", "TR"), "%.2f km", meters / 1000.0)
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%02d:%02d", m, s)
}

fun formatSpeed(kmh: Double): String = String.format(Locale("tr", "TR"), "%.1f km/sa", kmh)

fun formatSteps(n: Int): String = java.text.NumberFormat.getInstance(Locale("tr", "TR")).format(n)

fun formatDate(ms: Long): String =
    SimpleDateFormat("d MMM yyyy • EEE HH:mm", Locale("tr", "TR")).format(Date(ms))

fun Double.roundInt(): Int = kotlin.math.round(this).toInt()

// ---------- Gmail ile paylaşım metinleri ----------

fun fmtCoord(v: Double): String = String.format(Locale.US, "%.6f", v)

fun googleMapsLink(lat: Double, lon: Double): String =
    "https://www.google.com/maps/search/?api=1&query=${fmtCoord(lat)},${fmtCoord(lon)}"

fun osmLink(lat: Double, lon: Double, zoom: Int = 17): String =
    "https://www.openstreetmap.org/?mlat=${fmtCoord(lat)}&mlon=${fmtCoord(lon)}#map=$zoom/${fmtCoord(lat)}/${fmtCoord(lon)}"

/** (konu, gövde) üretir: anlık konum paylaşımı. */
fun buildCurrentLocationShare(p: TrackPoint): Pair<String, String> {
    val subject = "📍 ONT TAKİP Konumum"
    val whenStr = SimpleDateFormat("d MMMM yyyy HH:mm", Locale("tr", "TR")).format(Date(p.timeMs))
    val body = buildString {
        append("Merhaba,\n\n")
        append("ONT TAKİP üzerinden anlık konumumu paylaşıyorum.\n\n")
        append("Konum: ${fmtCoord(p.lat)}, ${fmtCoord(p.lon)}\n")
        if (p.accuracyM >= 0) append("Doğruluk: ±${kotlin.math.round(p.accuracyM).toInt()} m\n")
        append("Zaman: $whenStr\n\n")
        append("Haritada aç: ${googleMapsLink(p.lat, p.lon)}\n\n")
        append("— ONT TAKİP ile gönderildi")
    }
    return subject to body
}

/** (konu, gövde) üretir: kaydedilmiş rota paylaşımı. */
fun buildTrackShare(t: SavedTrack): Pair<String, String> {
    val subject = "📍 ONT TAKİP Rota Kaydım"
    val avgSec = t.durationMs / 1000.0
    val avgKmh = if (avgSec > 0) (t.distanceMeters / avgSec) * 3.6 else 0.0
    val first = t.points.firstOrNull()
    val last = t.points.lastOrNull()
    val body = buildString {
        append("Merhaba,\n\n")
        append("ONT TAKİP ile kaydettiğim rotayı paylaşıyorum.\n\n")
        append("Tarih: ${formatDate(t.startMs)}\n")
        append("Mesafe: ${formatDistance(t.distanceMeters)}\n")
        append("Süre: ${formatDuration(t.durationMs)}\n")
        append("Ortalama hız: ${formatSpeed(avgKmh)}\n")
        if (t.steps > 0) append("Adım: ${formatSteps(t.steps)}\n")
        append("Nokta sayısı: ${t.points.size}\n")
        if (first != null && last != null) {
            append("\nBaşlangıç: ${googleMapsLink(first.lat, first.lon)}\n")
            append("Bitiş: ${googleMapsLink(last.lat, last.lon)}\n")
            // Google Maps rota linki (aradaki noktalardan örnekleyerek)
            val waypoints = sampledWaypoints(t.points)
            append("\nRotayı haritada aç:\n")
            append("https://www.google.com/maps/dir/?api=1&origin=${fmtCoord(first.lat)},${fmtCoord(first.lon)}&destination=${fmtCoord(last.lat)},${fmtCoord(last.lon)}")
            if (waypoints.isNotEmpty()) {
                append("&waypoints=" + waypoints.joinToString("|") { "${fmtCoord(it.lat)},${fmtCoord(it.lon)}" })
            }
            append("\n")
            append("\n")
        }
        append("\n— ONT TAKİP ile gönderildi")
    }
    return subject to body
}

fun sampledWaypoints(points: List<TrackPoint>, max: Int = 8): List<TrackPoint> {
    if (points.size <= 2) return emptyList()
    val mids = points.subList(1, points.size - 1)
    if (mids.size <= max) return mids
    val out = mutableListOf<TrackPoint>()
    for (i in 1..max) {
        val idx = i * mids.size / (max + 1)
        if (idx in mids.indices && (out.isEmpty() || out.last() != mids[idx])) out.add(mids[idx])
    }
    return out
}
