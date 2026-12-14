package com.doodle.takip

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.Executors

data class Friend(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val accuracyM: Float,
    val tsMs: Long,
    val receivedMs: Long,
    /** Bu kişinin kodu (eklediğim abonelik) */
    val code: String = "",
    val stepsToday: Int = 0,
    val stepsWeek: Int = 0,
    val stepsMonth: Int = 0,
    /** Araç GPS'i (GPS51) ek bilgileri */
    val vehicleStatus: String = "",
    val vehicleTotalKm: Double = 0.0,
    val vehicleMoving: Boolean = false,
    val vehicleSpeedKmh: Double = 0.0
)

data class ChatMessage(
    val senderId: String,
    val senderName: String,
    val text: String,
    val tsMs: Long,
    val mine: Boolean,
    /** Sohbetin karşı tarafı */
    val peerId: String = "",
    val read: Boolean = true
)

/**
 * Arkadaş modeli (kişi bazlı):
 * - Herkesin kendi kodu (my_code) vardır; konu onttakip-<kendi kodum> olur.
 * - Bir kişinin kodunu girince yalnızca o kişiyle aranızda özel bir kanal açılır:
 *   kanal adı, iki kodun sıralı birleşiminin SHA-256 özetinden türetilir (pair topic).
 * - Konum ve sohbet mesajları o çifte özel kanala yayımlanır.
 * Eklenen abonelikler ve kişiler kalıcıdır; silme yalnızca açık "Kaldır" işlemiyle olur.
 */
object FriendsManager {
    private const val APP_ID = "onttakip-friend-v1"
    private const val PREFS = "ont_friends"
    private const val KEY_ID = "my_id"
    private const val KEY_NAME = "my_name"
    private const val KEY_MYCODE = "my_code"
    private const val KEY_SUBS = "subs_json"
    private const val KEY_SHARING = "sharing_on"
    private const val KEY_KNOWN = "known_friends_json"
    private const val KEY_CHAT = "chat_json"
    private const val KEY_PEERCODES = "peer_codes_json"

    val friends = MutableStateFlow<Map<String, Friend>>(emptyMap())
    val sharing = MutableStateFlow(false)
    val myCode = MutableStateFlow("")
    val subscriptions = MutableStateFlow<List<String>>(emptyList())
    val myName = MutableStateFlow("")
    val connected = MutableStateFlow(false)
    /** GPS'e bağlı uydu sayısı (NMEA $GxGSA'dan) — sağ üst göstergesi için. */
    val satellites = MutableStateFlow(0)
    private var nmeaRegistered = false
    @Volatile private var lastSatMs = 0L

    private fun registerGnss() {
        val ctx = appCtx ?: return
        if (nmeaRegistered) return
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) return
        try {
            val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
            val listener = android.location.OnNmeaMessageListener { message, _ ->
                try {
                    // $GxGSA: alan 3..14 düzeltmede kullanılan uyduların PRN'leri
                    if (message.contains("GSA")) {
                        val parts = message.split(",")
                        if (parts.size > 14) {
                            val used = (3..14).count { parts[it].isNotEmpty() }
                            val now = System.currentTimeMillis()
                            if (used > satellites.value || now - lastSatMs > 15_000) {
                                satellites.value = used
                                lastSatMs = now
                            }
                        }
                    } else if (message.contains("GSV")) {
                        // $GxGSV: alan 3 = görüşteki uydu sayısı (GSA yoksa yedek)
                        val parts = message.split(",")
                        if (parts.size > 3) {
                            val inView = parts[3].trim().toIntOrNull() ?: 0
                            if (inView > 0 && satellites.value == 0) satellites.value = inView
                        }
                    }
                } catch (_: Exception) {
                }
            }
            if (lm.addNmeaListener(executor, listener)) nmeaRegistered = true
        } catch (_: Exception) {
        }
    }
    val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val unread = MutableStateFlow(0)
    /** Araç GPS'i (GPS51/iTrackSafe) bağlı mı? */
    val vehicleLinked = MutableStateFlow(false)
    val vehicleDeviceId = MutableStateFlow("")

    @Volatile var appForeground = true
    @Volatile var chatScreenVisible = false
    @Volatile var openChatPeerId: String? = null
    private const val MSG_NOTIF_ID = 2001
    private const val MSG_CHANNEL = "friend_messages"

    private var appCtx: Context? = null
    private var myId: String = ""
    private val peerCodes = mutableMapOf<String, String>()
    private val executor = Executors.newCachedThreadPool()
    @Volatile private var heartbeatRunning = false
    private val activeConns = mutableMapOf<String, HttpURLConnection>()
    private val activeSubs = mutableSetOf<String>()
    private var locManager: LocationManager? = null
    private var locListener: LocationListener? = null
    private var lastPublishedMs = 0L
    private var lastPublishedLat = 0.0
    private var lastPublishedLon = 0.0

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        myId = prefs.getString(KEY_ID, "") ?: ""
        if (myId.isEmpty()) {
            myId = UUID.randomUUID().toString()
            prefs.edit().putString(KEY_ID, myId).apply()
        }
        myName.value = prefs.getString(KEY_NAME, "") ?: ""
        var code = prefs.getString(KEY_MYCODE, "") ?: ""
        if (code.isEmpty()) {
            code = generateCode().lowercase()
            prefs.edit().putString(KEY_MYCODE, code).apply()
        }
        myCode.value = code
        subscriptions.value = parseStringArray(prefs.getString(KEY_SUBS, "") ?: "")
            .map { normalizeCode(it) }.filter { it.isNotEmpty() && it != code }.distinct()
        sharing.value = true // Paylaşım sürekli açık; kapatma anahtarı yok
        lastChatSinceMs = prefs.getLong("last_chat_since", 0L)
        loadChat(prefs.getString(KEY_CHAT, "") ?: "")
        loadKnown(prefs.getString(KEY_KNOWN, "") ?: "")
        loadPeerCodes(prefs.getString(KEY_PEERCODES, "") ?: "")
        if (sharing.value) startAllSubs()
        registerCodeNow()
        fetchTracksFromDb()
        vehicleLinked.value = prefs.getBoolean("gps51_linked", false)
        vehicleDeviceId.value = prefs.getString("gps51_device", "") ?: ""
        if (vehicleLinked.value) pollNow()
        // Sunucudaki bağlantı durumunu da senkronla (webden bağlandıysa telefonda da görünsün)
        executor.execute {
            try {
                val resp = runBlocking { AccountSync.dbGet("gps51_status", "code=$code") }
                val linked = resp.optBoolean("linked", false)
                val dev = resp.optString("deviceId", "")
                vehicleLinked.value = linked
                vehicleDeviceId.value = dev
                try {
                    prefs().edit().putBoolean("gps51_linked", linked).putString("gps51_device", dev).apply()
                } catch (_: Exception) {}
                if (linked) pollNow()
            } catch (_: Exception) {
            }
        }
    }

    // ---------- Araç GPS'i (GPS51 / iTrackSafe) ----------
    fun setVehicleLink(username: String, password: String, deviceId: String, onDone: (String?) -> Unit) {
        val code = myCode.value
        if (code.isEmpty()) { onDone("Kod henüz hazır değil"); return }
        val payload = JSONObject().apply {
            put("code", code)
            put("username", username.trim())
            put("password", password)
            put("deviceid", deviceId.trim())
        }
        executor.execute {
            try {
                runBlocking { AccountSync.dbPost("gps51_set", payload) }
                try {
                    prefs().edit()
                        .putBoolean("gps51_linked", true)
                        .putString("gps51_device", deviceId.trim())
                        .apply()
                } catch (_: Exception) {}
                vehicleLinked.value = true
                vehicleDeviceId.value = deviceId.trim()
                pollNow()
                onDone(null)
            } catch (e: Exception) {
                onDone(e.message ?: "GPS51 bağlantısı başarısız")
            }
        }
    }

    fun clearVehicleLink() {
        val code = myCode.value
        try {
            prefs().edit().putBoolean("gps51_linked", false).putString("gps51_device", "").apply()
        } catch (_: Exception) {}
        vehicleLinked.value = false
        vehicleDeviceId.value = ""
        val vid = "vehicle-$code"
        friends.value = friends.value - vid
        persistKnown()
        val payload = JSONObject().apply { put("code", code) }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("gps51_unlink", payload) } } catch (_: Exception) {}
        }
    }

    /** Araç geçmişi (son 24 saat) noktalarını çeker. */
    fun fetchVehicleHistory(onDone: (List<TrackPoint>) -> Unit) {
        val code = myCode.value
        if (code.isEmpty()) { onDone(emptyList()); return }
        executor.execute {
            var out: List<TrackPoint> = emptyList()
            try {
                val resp = runBlocking { AccountSync.dbGet("vehicle_history", "code=$code&hours=24") }
                val arr = resp.optJSONArray("points")
                if (arr != null) {
                    val pts = mutableListOf<TrackPoint>()
                    for (i in 0 until arr.length()) {
                        val a = arr.optJSONArray(i) ?: continue
                        pts.add(TrackPoint(a.optDouble(0, 0.0), a.optDouble(1, 0.0), a.optLong(2, 0L), a.optDouble(3, -1.0).toFloat(), -1f))
                    }
                    out = pts
                }
            } catch (_: Exception) {
            }
            onDone(out)
        }
    }

    private fun handleVehicle(resp: JSONObject) {
        val lat = resp.optDouble("lat", 0.0)
        val lon = resp.optDouble("lon", 0.0)
        val deviceId = resp.optString("deviceId", "")
        if (lat == 0.0 && lon == 0.0) return
        val vid = "vehicle-$deviceId"
        val gpsts = resp.optLong("gpsts", 0L)
        val rawSpeed = resp.optDouble("speed", 0.0)
        val speedKmh = if (rawSpeed > 300) rawSpeed / 1000.0 else rawSpeed
        val friend = Friend(
            id = vid,
            name = resp.optString("name", "🚗 34BAS569"),
            lat = lat, lon = lon,
            accuracyM = resp.optDouble("acc", -1.0).toFloat(),
            tsMs = if (gpsts > 0) gpsts else resp.optLong("ts", System.currentTimeMillis()),
            receivedMs = System.currentTimeMillis(),
            code = "vehicle",
            stepsToday = 0, stepsWeek = 0, stepsMonth = 0,
            vehicleStatus = resp.optString("status", ""),
            vehicleTotalKm = resp.optDouble("totalKm", 0.0),
            vehicleMoving = resp.optBoolean("moving", false),
            vehicleSpeedKmh = speedKmh
        )
        friends.value = friends.value + (vid to friend)
        persistKnown()
    }

    // ---------- Geçmiş rotalar: veritabanında kalıcı ----------
    fun syncTrackToDb(track: SavedTrack) {
        val code = myCode.value
        if (code.isEmpty()) return
        val payload = JSONObject().apply {
            put("code", code)
            put("clientId", track.id)
            put("deviceId", myId)
            put("name", myName.value)
            put("start", track.startMs)
            put("end", track.endMs)
            put("dist", track.distanceMeters)
            put("dur", track.durationMs)
            put("steps", track.steps)
            val pts = JSONArray()
            for (p in track.points) pts.put(JSONArray().put(p.lat).put(p.lon).put(p.timeMs).put(p.speedMs.toDouble()).put(p.accuracyM.toDouble()))
            put("points", pts)
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("track_save", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "track_save failed", e) }
        }
    }

    fun fetchTracksFromDb() {
        val ctx = appCtx ?: return
        val code = myCode.value
        if (code.isEmpty()) return
        executor.execute {
            try {
                val resp = runBlocking { AccountSync.dbGet("tracks_get", "code=$code") }
                val arr = resp.optJSONArray("tracks") ?: return@execute
                val tracks = mutableListOf<SavedTrack>()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val clientId = o.optString("clientId", "")
                    if (clientId.isEmpty()) continue
                    val ptsArr = o.optJSONArray("points") ?: JSONArray()
                    val pts = mutableListOf<TrackPoint>()
                    for (j in 0 until ptsArr.length()) {
                        val pa = ptsArr.optJSONArray(j) ?: continue
                        pts.add(TrackPoint(pa.optDouble(0, 0.0), pa.optDouble(1, 0.0), pa.optLong(2, 0L), pa.optDouble(3, -1.0).toFloat(), pa.optDouble(4, -1.0).toFloat()))
                    }
                    tracks.add(SavedTrack(
                        id = clientId,
                        startMs = o.optLong("start", 0L),
                        endMs = o.optLong("end", 0L),
                        distanceMeters = o.optDouble("dist", 0.0),
                        durationMs = o.optLong("dur", 0L),
                        points = pts,
                        steps = o.optInt("steps", 0)
                    ))
                }
                // Çevrimdışıyken kaydedilmiş yerel kayıtları da DB'ye gönder
                val serverIds = tracks.map { it.id }.toHashSet()
                for (t in TrackStore.load(ctx)) {
                    if (!serverIds.contains(t.id)) syncTrackToDb(t)
                }
                if (tracks.isNotEmpty()) TrackStore.merge(ctx, tracks)
            } catch (_: Exception) {
            }
        }
    }

    fun deleteTrackFromDb(clientId: String) {
        val code = myCode.value
        if (code.isEmpty()) return
        val payload = JSONObject().apply {
            put("code", code)
            put("clientId", clientId)
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("track_delete", payload) } }
            catch (_: Exception) {
            }
        }
    }

    /** Kişisel kodu veritabanına kalıcı yazar (uygulama silinse bile kod kaybolmaz). */
    fun registerCodeNow() {
        val code = myCode.value
        if (code.isEmpty()) return
        val payload = JSONObject().apply {
            put("code", code)
            put("deviceId", myId)
            put("name", myName.value)
            put("ts", System.currentTimeMillis())
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("code_register", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "code_register failed", e) }
        }
    }

    fun myDisplayName(): String = myName.value.ifBlank { "Ben" }

    fun saveName(name: String) {
        myName.value = name.trim()
        prefs().edit().putString(KEY_NAME, name.trim()).apply()
        registerCodeNow()
    }

    fun generateCode(): String {
        val alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
        val rnd = java.util.Random()
        return (1..8).map { alphabet[rnd.nextInt(alphabet.length)] }.joinToString("")
    }

    fun normalizeCode(raw: String): String =
        raw.lowercase().filter { it.isLetterOrDigit() }.take(32)

    fun pairTopic(a: String, b: String): String {
        val sorted = listOf(normalizeCode(a), normalizeCode(b)).sorted().joinToString(":")
        val digest = MessageDigest.getInstance("SHA-256").digest(sorted.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(24)
        return "onttakip-p-$hex"
    }

    fun peerCodeOf(peerId: String): String =
        friends.value[peerId]?.code?.ifEmpty { peerCodes[peerId] ?: "" } ?: peerCodes[peerId] ?: ""

    /** Sunucudaki kodu benimser: abonelikler yeni çift kanallarla yeniden başlar. */
    fun adoptServerCode(newCodeRaw: String) {
        val code = normalizeCode(newCodeRaw)
        if (code.isEmpty() || code == myCode.value) return
        val subs = subscriptions.value.toList()
        subs.forEach { stopSub(it) }
        stopSub(myCode.value)
        myCode.value = code
        prefs().edit().putString(KEY_MYCODE, code).apply()
        lastPublishedMs = 0L
        // Kendi kodunu içeren abonelik düşer
        applySubscriptions(subscriptions.value.filter { it != code })
        if (sharing.value) {
            startInbox()
            subscriptions.value.forEach { startSub(it) }
            publishForce()
        }
    }

    /** Abonelik listesini uygular (sunucu senkronu için). */
    fun applySubscriptions(newSubs: List<String>) {
        val normalized = newSubs.map { normalizeCode(it) }
            .filter { it.isNotEmpty() && it != myCode.value }.distinct()
        val current = subscriptions.value
        val removed = current.filter { !normalized.contains(it) }
        val added = normalized.filter { !current.contains(it) }
        subscriptions.value = normalized
        persistSubs()
        removed.forEach { stopSub(it) }
        if (sharing.value) {
            added.forEach { startSub(it) }
            if (added.isNotEmpty()) publishForce()
        }
    }

    /** Sunucudan gelen adım toplamlarıyla bilinen arkadaşları günceller (yalnızca artı yönde). */
    fun updateStepsFromServer(arr: JSONArray) {
        var changed = false
        val updated = friends.value.toMutableMap()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val code = normalizeCode(o.optString("code", ""))
            if (code.isEmpty()) continue
            val existing = updated.values.firstOrNull { it.code == code } ?: continue
            val t = maxOf(existing.stepsToday, o.optInt("stepsToday", 0))
            val w = maxOf(existing.stepsWeek, o.optInt("stepsWeek", 0))
            val mo = maxOf(existing.stepsMonth, o.optInt("stepsMonth", 0))
            if (t != existing.stepsToday || w != existing.stepsWeek || mo != existing.stepsMonth) {
                updated[existing.id] = existing.copy(stepsToday = t, stepsWeek = w, stepsMonth = mo)
                changed = true
            }
        }
        if (changed) {
            friends.value = updated
            persistKnown()
        }
    }

    /** Sunucudaki sohbet yedeğini yerel geçmişle birleştirir. */
    fun mergeServerChat(peerId: String, rows: JSONArray) {
        val cur = messages.value.toMutableList()
        var added = false
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val mine = row.optBoolean("mine", false)
            val ts = row.optLong("ts", 0L)
            val text = row.optString("text")
            if (text.isEmpty()) continue
            val exists = cur.any { it.peerId == peerId && it.tsMs == ts && it.text == text && it.mine == mine }
            if (exists) continue
            cur.add(
                ChatMessage(
                    senderId = if (mine) myId else peerId,
                    senderName = if (mine) myDisplayName() else row.optString("sender_name", "Arkadaş"),
                    text = text,
                    tsMs = ts,
                    mine = mine,
                    peerId = peerId,
                    read = true
                )
            )
            added = true
        }
        if (added) {
            messages.value = cur.sortedBy { it.tsMs }.takeLast(200)
            persistChat()
        }
    }

    /** Yeni kişisel kod üretir (arkadaşların yeni kodu tekrar girmesi gerekir). */
    fun regenerateMyCode(): String {
        return setMyCode(generateCode().lowercase())
    }

    fun setMyCode(newCodeRaw: String): String {
        val oldSubs = activeSubs.toList()
        oldSubs.forEach { stopSub(it) }
        val code = normalizeCode(newCodeRaw)
        myCode.value = code
        prefs().edit().putString(KEY_MYCODE, code).apply()
        lastPublishedMs = 0L
        if (sharing.value) subscriptions.value.forEach { startSub(it) }
        return code
    }

    fun codeChangedOnce(): Boolean = try {
        prefs().getBoolean("code_changed_once", false)
    } catch (_: Exception) {
        false
    }

    /** Kodu yalnızca BİR kez değiştirir (istenen kod verilebilir; null ise rastgele).
     *  Başarılıysa yeni kodu, değilse null döner. */
    fun changeCodeOnce(desiredRaw: String? = null): String? {
        if (codeChangedOnce()) return null
        val desired = desiredRaw?.let { normalizeCode(it) }?.takeIf { it.length >= 4 }
        val old = myCode.value
        if (desired != null && desired == normalizeCode(old)) return null
        val newCode = if (desired != null) setMyCode(desired) else regenerateMyCode()
        try { prefs().edit().putBoolean("code_changed_once", true).apply() } catch (_: Exception) {}
        val payload = JSONObject().apply {
            put("oldCode", old)
            put("code", newCode)
            put("deviceId", myId)
            put("name", myName.value)
            put("ts", System.currentTimeMillis())
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("code_change", payload) } }
            catch (_: Exception) {
            }
            // Hesap giriş yapılmışsa sunucudaki kullanıcı kodu da güncellensin
            try {
                if (AccountSync.isLoggedIn()) {
                    runBlocking { AccountSync.call("set_code", JSONObject().put("code", newCode), true) }
                }
            } catch (_: Exception) {
            }
        }
        registerCodeNow()
        if (sharing.value) publishForce()
        return newCode
    }

    /** Kişi ekle: yalnızca kodu girilen kişiyle arkadaş olunur. Hata varsa mesajı döner. */
    fun addSubscription(rawCode: String): String? {
        val code = normalizeCode(rawCode)
        if (code.length < 4) return "Geçerli bir kod girin (en az 4 karakter)"
        if (code == myCode.value) return "Bu senin kendi kodun 📍"
        if (subscriptions.value.contains(code)) return "Bu kişi zaten ekli 👥"
        subscriptions.value = subscriptions.value + code
        persistSubs()
        AccountSync.enqueueFriendAdd(code)
        publishFriendAdded(code)
        if (sharing.value) {
            startSub(code)
            publishForce()
            pollNow()
        }
        return null
    }

    /** Kodu ve ona bağlı kişiyi kaldırır. */
    fun removeSubscription(code: String) {
        val c = normalizeCode(code)
        stopSub(c)
        subscriptions.value = subscriptions.value.filter { it != c }
        persistSubs()
        AccountSync.enqueueFriendRemove(c)
        val linked = friends.value.values.firstOrNull { it.code == c }
        if (linked != null) {
            friends.value = friends.value - linked.id
            peerCodes.remove(linked.id)
            messages.value = messages.value.filter { it.peerId != linked.id }
        }
        val orphanPeers = peerCodes.filter { it.value == c }.keys.toList()
        orphanPeers.forEach { pid ->
            peerCodes.remove(pid)
            messages.value = messages.value.filter { it.peerId != pid }
        }
        persistKnown(); persistChat(); persistPeerCodes()
        recomputeUnread()
        refreshMessageNotification()
    }

    fun setSharing(on: Boolean) {
        sharing.value = on
        prefs().edit().putBoolean(KEY_SHARING, on).apply()
        if (on) {
            registerLocation()
            startInbox()
            subscriptions.value.forEach { startSub(it) }
            startHeartbeat()
            publishForce()
        } else {
            stopAllSubs()
        }
    }

    private fun prefs() = appCtx!!.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun persistSubs() {
        val arr = JSONArray()
        subscriptions.value.forEach { arr.put(it) }
        prefs().edit().putString(KEY_SUBS, arr.toString()).apply()
    }

    private fun parseStringArray(json: String): List<String> {
        if (json.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { arr.optString(it) }
        } catch (_: Exception) { emptyList() }
    }

    // ---------- Abonelikler ----------

    private fun startAllSubs() {
        registerLocation()
        startInbox()
        subscriptions.value.forEach { startSub(it) }
        startHeartbeat()
        // Ön plan servisini başlat: uygulama arka plana geçse/ekran kapansa bile
        // süreç yaşar, konum yayınlanır ve mesaj bildirimleri ulaşır.
        try {
            val ctx = appCtx
            if (ctx != null && (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)) {
                TrackingService.start(ctx)
            }
        } catch (_: Exception) {
        }
    }

    /** Kendi kanalımıza (onttakip-<kendi kodum>) abonelik: onay/sohbet mesajları buraya gelir. */
    private fun startInbox() {
        val code = myCode.value
        if (code.isEmpty()) return
        synchronized(activeSubs) {
            if (activeSubs.contains(code)) return
            activeSubs.add(code)
        }
        startPolling()
    }

    private fun startHeartbeat() {
        if (heartbeatRunning) return
        heartbeatRunning = true
        executor.execute {
            while (heartbeatRunning) {
                try { Thread.sleep(120_000) } catch (_: InterruptedException) { break }
                if (heartbeatRunning && sharing.value) publishForce()
            }
        }
    }

    private fun startSub(code: String) {
        synchronized(activeSubs) {
            if (activeSubs.contains(code)) return
            activeSubs.add(code)
        }
        startPolling()
    }

    private fun stopSub(code: String) {
        synchronized(activeSubs) { activeSubs.remove(code) }
        val conn = synchronized(activeConns) { activeConns.remove(code) }
        try { conn?.disconnect() } catch (_: Exception) {}
        updateConnected()
    }

    private fun stopAllSubs() {
        val codes = synchronized(activeSubs) { activeSubs.toList() }
        codes.forEach { stopSub(it) }
        heartbeatRunning = false
        try { locListener?.let { locManager?.removeUpdates(it) } } catch (_: Exception) {}
        locListener = null
        locManager = null
        updateConnected()
    }

    private fun updateConnected() {
        connected.value = pollRunning && sharing.value
    }

    @Volatile private var pollRunning = false
    private var lastChatSinceMs = 0L

    private fun startPolling() {
        if (pollRunning) return
        pollRunning = true
        executor.execute {
            while (sharing.value) {
                try { pollOnce() } catch (_: Exception) {}
                try { Thread.sleep(pollDelayMs()) } catch (_: InterruptedException) { break }
            }
            pollRunning = false
            connected.value = false
        }
    }

    // ---------- Çevrimdışı kuyruk: internet yokken gönderilemeyen mesajlar saklanır ----------
    private fun enqueuePending(payload: JSONObject) {
        try {
            val arr = JSONArray(prefs().getString("pending_posts", "[]") ?: "[]")
            arr.put(payload)
            val trimmed = JSONArray()
            val start = maxOf(0, arr.length() - 50)
            for (i in start until arr.length()) arr.optJSONObject(i)?.let { trimmed.put(it) }
            prefs().edit().putString("pending_posts", trimmed.toString()).apply()
        } catch (_: Exception) {
        }
    }

    /** Kuyruktaki mesajları göndermeyi dener; en az biri gittiyse true döner. */
    private fun flushPending(): Boolean {
        val raw = try { prefs().getString("pending_posts", "[]") ?: "[]" } catch (_: Exception) { return false }
        val arr = try { JSONArray(raw) } catch (_: Exception) { return false }
        if (arr.length() == 0) return false
        var sent = 0
        val remaining = JSONArray()
        var i = 0
        while (i < arr.length()) {
            val p = arr.optJSONObject(i)
            if (p == null) { i++; continue }
            try {
                runBlocking { AccountSync.dbPost("chat_post", p) }
                sent++
                i++
            } catch (_: Exception) {
                // İnternet hâlâ yok demektir: kalanların hepsini koru
                for (j in i until arr.length()) arr.optJSONObject(j)?.let { remaining.put(it) }
                break
            }
        }
        try { prefs().edit().putString("pending_posts", remaining.toString()).apply() } catch (_: Exception) {}
        return sent > 0
    }

    /** Pil tasarrufu: ekran kapalıyken 30 sn, hareket ederken 10 sn, sabitken 20 sn yoklama. */
    private fun pollDelayMs(): Long {
        val ctx = appCtx
        val interactive = try {
            (ctx?.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive ?: true
        } catch (_: Exception) {
            true
        }
        if (!interactive) return 30_000L
        val loc = TrackerState.currentLocation.value
        val moving = loc != null && loc.speedMs >= 0.5f
        return if (moving) 10_000L else 20_000L
    }

    /** Kod ekleme anında beklemeden hemen yoklama yap (kişi anında görünsün). */
    fun pollNow() {
        executor.execute {
            try { pollOnce() } catch (_: Exception) {}
        }
    }

    private fun pollOnce() {
        val codes = subscriptions.value.toList()
        if (codes.isNotEmpty()) {
            try {
                val q = URLEncoder.encode(codes.joinToString(","), "UTF-8")
                val resp = runBlocking { AccountSync.dbGet("locations_get", "codes=$q") }
                connected.value = true
                val arr = resp.optJSONArray("locations")
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { handleDbLocation(it) }
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("FriendsManager", "locations poll failed", e)
            }
        }
        val my = myCode.value
        if (my.isNotEmpty()) {
            try {
                val resp = runBlocking { AccountSync.dbGet("chat_fetch", "code=$my&since=$lastChatSinceMs") }
                connected.value = true
                val arr = resp.optJSONArray("messages")
                if (arr != null) {
                    var advanced = false
                    for (i in 0 until arr.length()) {
                        val row = arr.optJSONObject(i) ?: continue
                        handleDbChat(row)
                        val ts = row.optLong("ts", 0L)
                        if (ts > lastChatSinceMs) { lastChatSinceMs = ts; advanced = true }
                    }
                    if (advanced) prefs().edit().putLong("last_chat_since", lastChatSinceMs).apply()
                }
            } catch (e: Exception) {
                android.util.Log.e("FriendsManager", "chat poll failed", e)
            }
        }
        // Araç GPS'i bağlıysa konumlarını çek (InfinityFree senkron: tüm araçlar)
        if (vehicleLinked.value && my.isNotEmpty()) {
            try {
                val statusResp = runBlocking { AccountSync.dbGet("gps51_status", "code=$my") }
                connected.value = true
                val vehicleIds = mutableListOf<String>()
                statusResp.optJSONArray("vehicles")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.optString("deviceId", "")?.takeIf { it.isNotEmpty() }?.let { vehicleIds.add(it) }
                    }
                }
                if (vehicleIds.isEmpty() && vehicleDeviceId.value.isNotEmpty()) vehicleIds.add(vehicleDeviceId.value)
                for (vid in vehicleIds) {
                    try {
                        val resp = runBlocking { AccountSync.dbGet("vehicle_get", "code=$my&deviceid=$vid") }
                        if (resp.optBoolean("linked", false)) handleVehicle(resp)
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {
            }
        }
        // İnternet geri geldiyse çevrimdışı mesajları gönder + güncel konumu tazele
        try {
            if (flushPending()) publishForce()
        } catch (_: Exception) {
        }
    }

    private fun handleDbLocation(row: JSONObject) {
        val code = normalizeCode(row.optString("code", ""))
        val deviceId = row.optString("deviceId", "")
        if (code.isEmpty() || deviceId.isEmpty() || deviceId == myId) return
        peerCodes[deviceId] = code
        persistPeerCodes()
        val ts = row.optLong("ts", System.currentTimeMillis())
        val friend = Friend(
            id = deviceId,
            name = row.optString("name", "Arkadaş"),
            lat = row.optDouble("lat", 0.0),
            lon = row.optDouble("lon", 0.0),
            accuracyM = row.optDouble("acc", -1.0).toFloat(),
            tsMs = ts,
            receivedMs = ts,
            code = code,
            stepsToday = row.optInt("stepsToday", 0),
            stepsWeek = row.optInt("stepsWeek", 0),
            stepsMonth = row.optInt("stepsMonth", 0)
        )
        friends.value = friends.value + (friend.id to friend)
        persistKnown()
    }

    private fun handleDbChat(row: JSONObject) {
        val deviceId = row.optString("deviceId", "")
        if (deviceId.isEmpty() || deviceId == myId) return
        val fromCode = normalizeCode(row.optString("from_code", ""))
        if (fromCode.isNotEmpty()) {
            peerCodes[deviceId] = fromCode
            persistPeerCodes()
        }
        val kind = row.optString("kind", "chat")
        val senderName = row.optString("sender_name", "Arkadaş")
        val ts = row.optLong("ts", System.currentTimeMillis())
        if (kind == "friend_added") {
            val text = "👥 $senderName kodunu girip seni ekledi — artık arkadaşsınız!"
            val exists = messages.value.any { it.peerId == deviceId && it.text == text }
            if (!exists) {
                messages.value = (messages.value + ChatMessage(
                    senderId = deviceId, senderName = senderName, text = text,
                    tsMs = ts, mine = false, peerId = deviceId, read = true
                )).takeLast(200)
                persistChat()
            }
            // Karşılıklı takip: kodumu girip beni ekleyen kişiyi ben de otomatik eklerim
            if (fromCode.isNotEmpty() && fromCode != myCode.value && !subscriptions.value.contains(fromCode)) {
                subscriptions.value = subscriptions.value + fromCode
                persistSubs()
                AccountSync.enqueueFriendAdd(fromCode)
                if (sharing.value) {
                    startSub(fromCode)
                    publishForce()
                    pollNow()
                }
            }
            postFriendNotification(senderName, deviceId)
            return
        }
        val isBuradayim = kind == "buradayim"
        val text = row.optString("text", "").take(500).ifEmpty { if (isBuradayim) "📍 Buradayım!" else "" }
        if (text.isEmpty()) return
        if (messages.value.any { it.peerId == deviceId && it.tsMs == ts && it.text == text && !it.mine }) return
        val isOpen = appForeground && openChatPeerId == deviceId
        val chat = ChatMessage(
            senderId = deviceId, senderName = senderName, text = text,
            tsMs = ts, mine = false, peerId = deviceId, read = isOpen
        )
        messages.value = (messages.value + chat).takeLast(200)
        recomputeUnread()
        persistChat()
        AccountSync.enqueueSaveMessage(fromCode, text, ts, mine = false, senderName = senderName)
        if (!isOpen) {
            if (isBuradayim) postBuradayimNotification(senderName, text, deviceId)
            else postChatNotification(chat)
        }
    }

    private fun postBuradayimNotification(senderName: String, text: String, senderId: String) {
        val ctx = appCtx ?: return
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            ensureMessageChannel(nm)
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open_tab", "friends")
                putExtra("open_peer", senderId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 80, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val title = "📍 $senderName buradayım dedi!"
            val body = text.ifBlank { "Konumunu gönderdi" }
            val notif = NotificationCompat.Builder(ctx, MSG_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body).setBigContentTitle(title))
                .setWhen(System.currentTimeMillis())
                .setNumber(unread.value)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(2003, notif)
        } catch (_: Exception) {
        }
    }

    private fun registerLocation() {
        val ctx = appCtx ?: return
        registerGnss()
        StepStore.register(ctx)
        val hasFine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return
        if (locListener != null) return
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locManager = lm
        val listener = object : LocationListener {
            override fun onLocationChanged(locations: MutableList<Location>) {
                for (loc in locations) TrackerState.onLocation(loc)
            }
            override fun onLocationChanged(loc: Location) {
                TrackerState.onLocation(loc)
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        locListener = listener
        val providers = listOfNotNull(
            LocationManager.GPS_PROVIDER.takeIf { try { lm.isProviderEnabled(it) } catch (_: Exception) { false } },
            LocationManager.NETWORK_PROVIDER.takeIf { try { lm.isProviderEnabled(it) } catch (_: Exception) { false } }
        ).ifEmpty { listOf(LocationManager.GPS_PROVIDER) }
        for (p in providers) {
            try {
                lm.requestLocationUpdates(p, 8000L, 10f, listener, Looper.getMainLooper())
                lm.getLastKnownLocation(p)?.let { TrackerState.onLocation(it) }
            } catch (_: Exception) {
            }
        }
    }

    // ---------- Yayınlama ----------

    fun maybePublish(p: TrackPoint) {
        if (!sharing.value || appCtx == null) return
        // Düşük hassasiyetli düzeltmeler yanlış konum göstermesin;
        // ama GPS olmayan yerde (kapalı alan) 2 dk'dan uzun süre hiç yayın yoksa GSM/ağ konumuna düş
        if (p.accuracyM > 100f && lastPublishedMs != 0L && System.currentTimeMillis() - lastPublishedMs < 120_000) return
        val now = System.currentTimeMillis()
        val results = FloatArray(1)
        Location.distanceBetween(lastPublishedLat, lastPublishedLon, p.lat, p.lon, results)
        val moved = if (lastPublishedMs == 0L) Double.MAX_VALUE else results[0].toDouble()
        val elapsed = now - lastPublishedMs
        if (elapsed < 60_000) return
        if (moved < 25.0 && elapsed < 300_000) return
        lastPublishedMs = now
        lastPublishedLat = p.lat
        lastPublishedLon = p.lon
        publishLocation(p)
    }

    fun publishForce() {
        val c = TrackerState.currentLocation.value ?: return
        lastPublishedMs = System.currentTimeMillis()
        lastPublishedLat = c.lat
        lastPublishedLon = c.lon
        publishLocation(c)
    }

    private fun publishLocation(p: TrackPoint) {
        val payload = JSONObject().apply {
            put("app", APP_ID)
            put("kind", "location")
            put("id", myId)
            put("from", myCode.value)
            put("name", myDisplayName())
            put("lat", p.lat)
            put("lon", p.lon)
            put("acc", p.accuracyM.toDouble())
            put("ts", System.currentTimeMillis())
            put("tracking", TrackerState.isTracking.value && !TrackerState.isPaused.value)
            val totals = StepStore.totals()
            put("stepsToday", totals.first)
            put("stepsWeek", totals.second)
            put("stepsMonth", totals.third)
            put("code", myCode.value)
            put("deviceId", myId)
            put("ts", System.currentTimeMillis())
        }
        // Konum DB'ye yayımlanır; kodumu giren herkes yoklamayla anında görür (onay gerekmez)
        executor.execute {
            try { runBlocking { AccountSync.dbPost("location_report", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "location_report failed", e) }
        }
    }

    /** Kodunu girdiğim kişiye "arkadaş eklendi" onayı yollar (çift kanalına). */
    private fun publishFriendAdded(code: String) {
        val payload = JSONObject().apply {
            put("from_code", myCode.value)
            put("to_code", code)
            put("deviceId", myId)
            put("name", myDisplayName())
            put("text", "")
            put("kind", "friend_added")
            put("ts", System.currentTimeMillis())
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("chat_post", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "friend_added post failed — kuyruğa alındı", e); enqueuePending(payload) }
        }
    }

    private fun postFriendNotification(senderName: String, senderId: String) {
        val ctx = appCtx ?: return
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            ensureMessageChannel(nm)
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open_tab", "friends")
                putExtra("open_peer", senderId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 79, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val title = "👥 $senderName seni ekledi"
            val text = "Kodunu girip arkadaş olarak ekledi — haritada birbirinizi göreceksiniz."
            val notif = NotificationCompat.Builder(ctx, MSG_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text).setBigContentTitle(title))
                .setWhen(System.currentTimeMillis())
                .setNumber(1)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(2002, notif)
        } catch (_: Exception) {
        }
    }

    fun sendChat(text: String, toPeerId: String) {
        val clean = text.trim().take(500)
        if (clean.isEmpty()) return
        val peerCode = friends.value[toPeerId]?.code?.ifEmpty { peerCodes[toPeerId] ?: "" } ?: peerCodes[toPeerId] ?: ""
        if (peerCode.isEmpty()) return
        val msg = ChatMessage(myId, myDisplayName(), clean, System.currentTimeMillis(), mine = true, peerId = toPeerId, read = true)
        messages.value = (messages.value + msg).takeLast(200)
        persistChat()
        AccountSync.enqueueSaveMessage(peerCode, clean, msg.tsMs, mine = true, senderName = myDisplayName())
        val payload = JSONObject().apply {
            put("from_code", myCode.value)
            put("to_code", peerCode)
            put("deviceId", myId)
            put("name", myDisplayName())
            put("text", clean)
            put("ts", msg.tsMs)
            put("kind", "chat")
        }
        executor.execute {
            try { runBlocking { AccountSync.dbPost("chat_post", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "chat_post failed — kuyruğa alındı", e); enqueuePending(payload) }
        }
    }

    /** Arkadaşa "📍 Buradayım" bildirimi: güncel konumu mesaj + bildirim olarak gönderir. */
    fun sendBuradayim(toPeerId: String, onDone: (String?) -> Unit) {
        val peerCode = friends.value[toPeerId]?.code?.ifEmpty { peerCodes[toPeerId] ?: "" } ?: peerCodes[toPeerId] ?: ""
        if (peerCode.isEmpty()) { onDone("Bu kişinin kodu henüz yok"); return }
        val ctx = appCtx ?: run { onDone("Uygulama hazır değil"); return }
        executor.execute {
            // Taze, hassas GPS düzeltmesi al (ağ konumu yanlış gösterebilir)
            val best = fetchFreshFix(ctx)
            if (best == null) {
                onDone("Konum bulunamadı — GPS'in açık olduğundan emin olup tekrar deneyin")
                return@execute
            }
            val accText = if (best.accuracy > 0) " (±${best.accuracy.toInt()} m)" else ""
            val link = "https://www.google.com/maps/search/?api=1&query=%.6f,%.6f".format(best.latitude, best.longitude)
            val clean = "📍 Buradayım! Konumum$accText: $link".take(500)
            val msg = ChatMessage(myId, myDisplayName(), clean, System.currentTimeMillis(), mine = true, peerId = toPeerId, read = true)
            messages.value = (messages.value + msg).takeLast(200)
            persistChat()
            AccountSync.enqueueSaveMessage(peerCode, clean, msg.tsMs, mine = true, senderName = myDisplayName())
            // Konumu da anında tazele
            publishLocation(TrackPoint(best.latitude, best.longitude, System.currentTimeMillis(), if (best.hasSpeed()) best.speed else -1f, if (best.hasAccuracy()) best.accuracy else -1f))
            val payload = JSONObject().apply {
                put("from_code", myCode.value)
                put("to_code", peerCode)
                put("deviceId", myId)
                put("name", myDisplayName())
                put("text", clean)
                put("ts", msg.tsMs)
                put("kind", "buradayim")
            }
            try { runBlocking { AccountSync.dbPost("chat_post", payload) } }
            catch (e: Exception) { android.util.Log.e("FriendsManager", "buradayim post failed — kuyruğa alındı", e); enqueuePending(payload) }
            onDone(null)
        }
    }

    /** GPS'ten taze ve hassas düzeltme bekler (en fazla ~10 sn); olmazsa en iyi bilinen konum. */
    private fun fetchFreshFix(ctx: Context): Location? {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return TrackerState.currentLocation.value?.let { TrackPoint(it.lat, it.lon, it.timeMs, it.speedMs, it.accuracyM).toLocation() }
        val bestRef = java.util.concurrent.atomic.AtomicReference<Location?>(null)
        var best: Location? = null
        run {
            val latch = java.util.concurrent.CountDownLatch(1)
            val thread = android.os.HandlerThread("ont-freshfix")
            thread.start()
            val handler = android.os.Handler(thread.looper)
            val listener = object : LocationListener {
                override fun onLocationChanged(loc: Location) {
                    val cur = bestRef.get()
                    if (cur == null || (loc.hasAccuracy() && (!cur.hasAccuracy() || loc.accuracy < cur.accuracy))) {
                        bestRef.set(loc)
                    }
                    val b = bestRef.get()
                    if (b != null && b.hasAccuracy() && b.accuracy <= 50f) latch.countDown()
                }
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            var requested = false
            for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                try {
                    lm.requestLocationUpdates(provider, 0L, 0f, listener, handler.looper)
                    requested = true
                } catch (_: Exception) {
                }
            }
            if (requested) latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
            try { lm.removeUpdates(listener) } catch (_: Exception) {}
            try { thread.quitSafely() } catch (_: Exception) {}
            best = bestRef.get()
        }
        if (best != null && best!!.hasAccuracy() && best!!.accuracy <= 100f) return best
        // En iyi bilinen konum (hassasiyetine göre)
        var fallback: Location? = best
        for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            try {
                val lk = lm.getLastKnownLocation(provider) ?: continue
                if (fallback == null || (lk.hasAccuracy() && (!fallback!!.hasAccuracy() || lk.accuracy < fallback!!.accuracy))) fallback = lk
            } catch (_: Exception) {
            }
        }
        if (fallback != null) return fallback
        val cur = TrackerState.currentLocation.value ?: return null
        return Location("current").apply {
            latitude = cur.lat; longitude = cur.lon
            time = cur.timeMs
            if (cur.accuracyM >= 0) accuracy = cur.accuracyM
            if (cur.speedMs >= 0) speed = cur.speedMs
        }
    }

    private fun TrackPoint.toLocation(): Location = Location("gps").apply {
        latitude = lat; longitude = lon; time = timeMs
        if (accuracyM >= 0) accuracy = accuracyM
        if (speedMs >= 0) speed = speedMs
    }

    private fun postToTopic(topic: String, body: String, retry: Int = 0) {
        executor.execute {
            try {
                val conn = (URL("https://ntfy.sh/$topic").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                // Hız sınırı (429) durumunda bir süre sonra tekrar dene (özellikle sohbet kaybolmasın)
                if (code == 429 && retry < 3) {
                    try { Thread.sleep(20_000) } catch (_: InterruptedException) { return@execute }
                    postToTopic(topic, body, retry + 1)
                }
            } catch (_: Exception) {
            }
        }
    }

    // ---------- Alma ----------

    private fun handleLine(line: String, sourceCode: String) {
        try {
            val outer = JSONObject(line)
            if (outer.optString("event") != "message") return
            val inner = JSONObject(outer.optString("message"))
            if (inner.optString("app") != APP_ID) return
            val sender = inner.optString("id")
            if (sender.isEmpty() || sender == myId) return
            val senderCode = inner.optString("from", sourceCode).ifEmpty { sourceCode }
            peerCodes[sender] = senderCode
            persistPeerCodes()
            if (inner.optString("kind") == "friend_added") {
                val senderName = inner.optString("name").ifBlank { "Arkadaş" }
                val sysMsg = ChatMessage(
                    senderId = sender,
                    senderName = senderName,
                    text = "👥 $senderName kodunu girip seni ekledi — artık arkadaşsınız!",
                    tsMs = inner.optLong("ts", System.currentTimeMillis()),
                    mine = false,
                    peerId = sender,
                    read = true
                )
                messages.value = (messages.value + sysMsg).takeLast(200)
                persistChat()
                postFriendNotification(senderName, sender)
                return
            }
            if (inner.optString("kind") == "chat") {
                val to = inner.optString("to", "")
                if (to.isNotEmpty() && to != myId) return
                val isOpen = appForeground && openChatPeerId == sender
                val chat = ChatMessage(
                    senderId = sender,
                    senderName = inner.optString("name").ifBlank { "Arkadaş" },
                    text = inner.optString("text").take(500),
                    tsMs = inner.optLong("ts", System.currentTimeMillis()),
                    mine = false,
                    peerId = sender,
                    read = isOpen
                )
                if (chat.text.isNotEmpty()) {
                    messages.value = (messages.value + chat).takeLast(200)
                    recomputeUnread()
                    persistChat()
                    AccountSync.enqueueSaveMessage(sourceCode, chat.text, chat.tsMs, mine = false, senderName = chat.senderName)
                    if (!isOpen) postChatNotification(chat)
                }
                return
            }
            if (!inner.has("lat") || !inner.has("lon")) return
            val friend = Friend(
                id = sender,
                name = inner.optString("name").ifBlank { "Arkadaş" },
                lat = inner.getDouble("lat"),
                lon = inner.getDouble("lon"),
                accuracyM = inner.optDouble("acc", -1.0).toFloat(),
                tsMs = inner.optLong("ts", System.currentTimeMillis()),
                receivedMs = System.currentTimeMillis(),
                code = senderCode,
                stepsToday = inner.optInt("stepsToday", 0),
                stepsWeek = inner.optInt("stepsWeek", 0),
                stepsMonth = inner.optInt("stepsMonth", 0)
            )
            friends.value = friends.value + (friend.id to friend)
            persistKnown()
        } catch (_: Exception) {
        }
    }

    // ---------- Okundu / bildirim ----------

    fun markRead() {
        messages.value = messages.value.map { if (it.read) it else it.copy(read = true) }
        recomputeUnread()
        persistChat()
        refreshMessageNotification()
    }

    fun markPeerRead(peerId: String) {
        if (messages.value.none { it.peerId == peerId && !it.read }) return
        messages.value = messages.value.map {
            if (it.peerId == peerId && !it.read) it.copy(read = true) else it
        }
        recomputeUnread()
        persistChat()
        refreshMessageNotification()
    }

    fun unreadFor(peerId: String): Int = messages.value.count { it.peerId == peerId && !it.mine && !it.read }

    private fun recomputeUnread() {
        unread.value = messages.value.count { !it.mine && !it.read }
    }

    private fun refreshMessageNotification() {
        val ctx = appCtx ?: return
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (unread.value <= 0) {
                nm.cancel(MSG_NOTIF_ID)
                return
            }
            ensureMessageChannel(nm)
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open_tab", "friends")
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(ctx, 78, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val notif = NotificationCompat.Builder(ctx, MSG_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("ONT TAKİP")
                .setContentText("${unread.value} okunmamış mesajın var")
                .setNumber(unread.value)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(MSG_NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }

    private fun ensureMessageChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(MSG_CHANNEL) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val ch = NotificationChannel(MSG_CHANNEL, "Arkadaş Mesajları", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Arkadaşlardan gelen sohbet mesajları"
            setSound(sound, attrs)
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 250, 100, 250)
            setShowBadge(true)
            lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(ch)
    }

    private fun postChatNotification(msg: ChatMessage) {
        val ctx = appCtx ?: return
        try {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            ensureMessageChannel(nm)
            val openIntent = Intent(ctx, MainActivity::class.java).apply {
                putExtra("open_tab", "friends")
                putExtra("open_peer", msg.senderId)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(
                ctx, 77, openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(ctx, MSG_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(msg.senderName)
                .setContentText(msg.text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(msg.text).setBigContentTitle(msg.senderName))
                .setWhen(msg.tsMs)
                .setNumber(unread.value)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .build()
            nm.notify(MSG_NOTIF_ID, notif)
        } catch (_: Exception) {
        }
    }

    // ---------- Kalıcı kayıtlar ----------

    fun removeFriend(id: String) {
        val code = friends.value[id]?.code?.ifEmpty { peerCodes[id] ?: "" } ?: peerCodes[id] ?: ""
        friends.value = friends.value - id
        peerCodes.remove(id)
        messages.value = messages.value.filter { it.peerId != id }
        if (openChatPeerId == id) openChatPeerId = null
        if (code.isNotEmpty()) {
            val stillUsed = friends.value.values.any { it.code == code } || peerCodes.values.any { it == code }
            if (!stillUsed) removeSubscription(code) else {
                persistKnown(); persistChat(); persistPeerCodes(); recomputeUnread(); refreshMessageNotification()
            }
        } else {
            persistKnown(); persistChat(); persistPeerCodes(); recomputeUnread(); refreshMessageNotification()
        }
    }

    private fun persistKnown() {
        try {
            val arr = JSONArray()
            for (f in friends.value.values) {
                arr.put(JSONObject().apply {
                    put("id", f.id); put("name", f.name); put("lat", f.lat); put("lon", f.lon)
                    put("acc", f.accuracyM.toDouble()); put("ts", f.tsMs); put("recv", f.receivedMs)
                    put("code", f.code)
                    put("stepsToday", f.stepsToday); put("stepsWeek", f.stepsWeek); put("stepsMonth", f.stepsMonth)
                    put("vstat", f.vehicleStatus); put("vtotkm", f.vehicleTotalKm)
                    put("vmoving", f.vehicleMoving); put("vspeed", f.vehicleSpeedKmh)
                })
            }
            prefs().edit().putString(KEY_KNOWN, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun loadKnown(json: String) {
        if (json.isEmpty()) return
        try {
            val arr = JSONArray(json)
            val out = mutableMapOf<String, Friend>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isEmpty()) continue
                out[id] = Friend(
                    id = id,
                    name = o.optString("name").ifBlank { "Arkadaş" },
                    lat = o.getDouble("lat"),
                    lon = o.getDouble("lon"),
                    accuracyM = o.optDouble("acc", -1.0).toFloat(),
                    tsMs = o.optLong("ts", 0L),
                    receivedMs = o.optLong("recv", 0L),
                    code = o.optString("code", ""),
                    stepsToday = o.optInt("stepsToday", 0),
                    stepsWeek = o.optInt("stepsWeek", 0),
                    stepsMonth = o.optInt("stepsMonth", 0),
                    vehicleStatus = o.optString("vstat", ""),
                    vehicleTotalKm = o.optDouble("vtotkm", 0.0),
                    vehicleMoving = o.optBoolean("vmoving", false),
                    vehicleSpeedKmh = o.optDouble("vspeed", 0.0)
                )
            }
            friends.value = out
        } catch (_: Exception) {
        }
    }

    private fun persistPeerCodes() {
        try {
            val o = JSONObject()
            peerCodes.forEach { (k, v) -> o.put(k, v) }
            prefs().edit().putString(KEY_PEERCODES, o.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun loadPeerCodes(json: String) {
        if (json.isEmpty()) return
        try {
            val o = JSONObject(json)
            o.keys().forEach { k -> peerCodes[k] = o.optString(k) }
        } catch (_: Exception) {
        }
    }

    private fun persistChat() {
        try {
            val arr = JSONArray()
            for (m in messages.value.takeLast(100)) {
                arr.put(JSONObject().apply {
                    put("id", m.senderId); put("name", m.senderName); put("text", m.text); put("ts", m.tsMs); put("mine", m.mine)
                    put("peer", m.peerId); put("read", m.read)
                })
            }
            prefs().edit().putString(KEY_CHAT, arr.toString()).apply()
        } catch (_: Exception) {
        }
    }

    private fun loadChat(json: String) {
        if (json.isEmpty()) return
        try {
            val arr = JSONArray(json)
            val out = mutableListOf<ChatMessage>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val mine = o.optBoolean("mine", false)
                var peer = o.optString("peer", "")
                if (peer.isEmpty()) {
                    if (mine) continue
                    peer = o.optString("id")
                }
                if (peer.isEmpty()) continue
                out.add(
                    ChatMessage(
                        senderId = o.optString("id"),
                        senderName = o.optString("name").ifBlank { "Arkadaş" },
                        text = o.optString("text"),
                        tsMs = o.optLong("ts", 0L),
                        mine = mine,
                        peerId = peer,
                        read = if (mine) true else o.optBoolean("read", false)
                    )
                )
            }
            messages.value = out.takeLast(200)
            recomputeUnread()
        } catch (_: Exception) {
        }
    }
}

/** Kişisel kod paylaşımı (Gmail penceresi için konu/gövde). */
fun buildRoomCodeShare(code: String, myName: String): Pair<String, String> {
    val subject = "👥 ONT TAKİP Arkadaş Kodum"
    val body = buildString {
        append("Merhaba,\n\n")
        append("ONT TAKİP uygulamasında birbirimizi haritada görmek için kodum:\n\n")
        append("KODUM: $code\n\n")
        append("Uygulamada 👥 Arkadaşlar sekmesinde bu kodu girip beni eklersen konumlarımız karşılıklı görünür ve mesajlaşabiliriz.\n")
        if (myName.isNotBlank()) append("\nBenim görünen adım: $myName\n")
        append("\n— ONT TAKİP ile gönderildi")
    }
    return subject to body
}
