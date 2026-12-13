package com.doodle.takip

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * InfinityFree backend senkronu: hesap (giriş/kayıt), kişisel kod bağlama,
 * arkadaş kodları, adım geçmişi ve sohbet yedeği.
 * Sunucuya ulaşılamazsa uygulama yerel modda çalışmaya devam eder.
 */
object AccountSync {
    private const val PREFS = "ont_account"
    private val BASES = listOf(
        "http://bekon.rf.gd/api/api.php",
        "https://bekon.rf.gd/api/api.php",
        "http://ont-takip.infinityfreeapp.com/api/api.php",
        "https://ont-takip.infinityfreeapp.com/api/api.php"
    )

    @Volatile var base: String = BASES[0]
    @Volatile var available: Boolean? = null
    @Volatile var token: String = ""
    @Volatile var email: String = ""
    val loggedIn = MutableStateFlow(false)
    val accountEmail = MutableStateFlow("")

    private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stepsJob: kotlinx.coroutines.Job? = null
    private var lastStepsSyncMs = 0L

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        token = p.getString("token", "") ?: ""
        email = p.getString("email", "") ?: ""
        loggedIn.value = token.isNotEmpty()
        accountEmail.value = email
        if (token.isNotEmpty()) {
            scope.launch {
                try {
                    if (probe()) {
                        val d = call("me", JSONObject(), true)
                        applyBundle(d, bind = true)
                    }
                } catch (_: Exception) {
                }
            }
        }
    }

    fun isLoggedIn(): Boolean = token.isNotEmpty()

    private fun persistToken() {
        appCtx?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()
            ?.putString("token", token)?.putString("email", email)?.apply()
        loggedIn.value = token.isNotEmpty()
        accountEmail.value = email
    }

    fun logout() {
        token = ""
        email = ""
        persistToken()
    }

    suspend fun probe(): Boolean {
        if (available == true) return true
        for (cand in BASES) {
            try {
                val d = rawCall(cand, "action=ping", JSONObject(), false)
                if (d.optBoolean("ok")) {
                    base = cand
                    available = true
                    return true
                }
            } catch (e: Exception) {
                android.util.Log.e("AccountSync", "probe failed $cand", e)
            }
        }
        available = false
        return false
    }

    // InfinityFree'nin JS çerez sınavı (__test) için çözülmüş değer (6 saat geçerli)
    private var testCookie: String = ""
    private var testCookieExpiry: Long = 0

    private fun solveTestCookie(html: String, usePkcs5: Boolean): String? {
        return try {
            val hexes = Regex("""toNumbers\("([0-9a-fA-F]+)"\)""").findAll(html).map { it.groupValues[1] }.toList()
            if (hexes.size < 3) return null
            fun bytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
                hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
            }
            val key = bytes(hexes[0])
            val iv = bytes(hexes[1])
            val ct = bytes(hexes[2])
            val cipher = javax.crypto.Cipher.getInstance(if (usePkcs5) "AES/CBC/PKCS5Padding" else "AES/CBC/NoPadding")
            cipher.init(
                javax.crypto.Cipher.DECRYPT_MODE,
                javax.crypto.spec.SecretKeySpec(key, "AES"),
                javax.crypto.spec.IvParameterSpec(iv)
            )
            val plain = cipher.doFinal(ct)
            plain.joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            android.util.Log.e("AccountSync", "JS challenge solve failed pkcs5=$usePkcs5", e)
            null
        }
    }

    private suspend fun rawCall(baseUrl: String, actionParam: String, payload: JSONObject?, auth: Boolean, method: String = "POST"): JSONObject =
        withContext(Dispatchers.IO) {
            val bodyBytes = if (method == "POST") (payload ?: JSONObject()).toString().toByteArray(Charsets.UTF_8) else null
            val origin = try { URL(baseUrl).let { "${it.protocol}://${it.host}" } } catch (_: Exception) { baseUrl }
            var result: JSONObject? = null
            var attempt = 0
            while (true) {
                val conn = (URL("$baseUrl?$actionParam").openConnection() as HttpURLConnection).apply {
                    requestMethod = method
                    doOutput = method == "POST"
                    connectTimeout = 20_000
                    readTimeout = 25_000
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json, text/plain, */*")
                    setRequestProperty("Accept-Language", "tr-TR,tr;q=0.9,en-US;q=0.8")
                    setRequestProperty("Origin", origin)
                    setRequestProperty("Referer", "$origin/")
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36")
                    if (auth && token.isNotEmpty()) setRequestProperty("Authorization", "Bearer $token")
                    if (testCookie.isNotEmpty() && System.currentTimeMillis() < testCookieExpiry) {
                        setRequestProperty("Cookie", "__test=$testCookie")
                    }
                    if (bodyBytes != null) setFixedLengthStreamingMode(bodyBytes.size)
                }
                if (bodyBytes != null) {
                    conn.outputStream.use { it.write(bodyBytes) }
                }
                val code = conn.responseCode
                val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader()?.readText() ?: ""
                conn.disconnect()
                if (text.contains("__test=") && text.contains("slowAES") && attempt < 2) {
                    val solved = solveTestCookie(text, usePkcs5 = attempt == 1)
                    if (solved != null) {
                        testCookie = solved
                        testCookieExpiry = System.currentTimeMillis() + 6L * 3600 * 1000
                        android.util.Log.d("AccountSync", "JS challenge solved variant=$attempt, retrying")
                        attempt++
                        continue
                    }
                }
                val obj = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
                if (code !in 200..299 || !obj.optBoolean("ok")) {
                    android.util.Log.e("AccountSync", "$actionParam HTTP $code: $text")
                    throw IllegalStateException(obj.optString("error").ifEmpty { "HTTP $code" })
                }
                result = obj
                break
            }
            result!!
        }

    suspend fun call(action: String, payload: JSONObject, auth: Boolean): JSONObject {
        if (available == false) throw IllegalStateException("Sunucuya ulaşılamadı")
        try {
            return rawCall(base, "action=$action", payload, auth)
        } catch (e: Exception) {
            val other = BASES.first { it != base }
            try {
                val d = rawCall(other, "action=$action", payload, auth)
                base = other
                available = true
                return d
            } catch (_: Exception) {
            }
            throw e
        }
    }

    /** Herkese açık DB uçları (konum/sohbet taşıma) için POST. */
    suspend fun dbPost(action: String, payload: JSONObject): JSONObject = call(action, payload, false)

    /** Herkese açık DB uçları için GET (konum/sohbet yoklama). */
    suspend fun dbGet(action: String, query: String): JSONObject {
        val param = if (query.isEmpty()) "action=$action" else "action=$action&$query"
        try {
            return rawCall(base, param, null, false, "GET")
        } catch (e: Exception) {
            val other = BASES.first { it != base }
            val d = rawCall(other, param, null, false, "GET")
            base = other
            available = true
            return d
        }
    }

    suspend fun login(emailIn: String, pass: String): JSONObject {
        if (!probe()) throw IllegalStateException("Sunucuya ulaşılamadı")
        val d = call("login", JSONObject().put("email", emailIn.trim()).put("password", pass), false)
        applyBundle(d, bind = true)
        return d
    }

    suspend fun register(name: String, emailIn: String, pass: String): JSONObject {
        if (!probe()) throw IllegalStateException("Sunucuya ulaşılamadı")
        val p = JSONObject().put("email", emailIn.trim()).put("password", pass)
        if (name.isNotBlank()) p.put("name", name.trim())
        val d = call("register", p, false)
        applyBundle(d, bind = true)
        return d
    }

    suspend fun regenerate(): String {
        val d = call("regenerate_code", JSONObject(), true)
        applyBundle(d, bind = false)
        return FriendsManager.myCode.value
    }

    suspend fun applyBundle(d: JSONObject, bind: Boolean) {
        val user = d.optJSONObject("user") ?: return
        val newToken = d.optString("token", "")
        if (newToken.isNotEmpty()) token = newToken
        email = user.optString("email", email)
        persistToken()

        val serverName = user.optString("name", "")
        if (serverName.isNotBlank() && serverName != FriendsManager.myName.value) {
            FriendsManager.saveName(serverName)
        }

        val serverCode = user.optString("my_code", "")
        val localCode = FriendsManager.myCode.value
        // Kod KALICI: yerel kod asla değişmez; sunucudakini bu koda bağlamayı deneriz (başarısızsa yereldeki kalır)
        if (serverCode.isNotEmpty() && serverCode != localCode && localCode.isNotEmpty()) {
            try {
                val sd = call("set_code", JSONObject().put("code", localCode), true)
                val sc = sd.optJSONObject("user")?.optString("my_code", "") ?: ""
                android.util.Log.d("AccountSync", "set_code bind result: $sc (local=$localCode)")
            } catch (e: Exception) {
                android.util.Log.e("AccountSync", "set_code failed (yerel kod korunuyor)", e)
            }
        }

        val serverSubs = mutableListOf<String>()
        d.optJSONArray("subs")?.let { arr ->
            for (i in 0 until arr.length()) serverSubs.add(arr.optString(i))
        }
        val merged = (serverSubs + FriendsManager.subscriptions.value)
            .map { FriendsManager.normalizeCode(it) }
            .filter { it.isNotEmpty() && it != FriendsManager.myCode.value }
            .distinct()
        FriendsManager.applySubscriptions(merged)
        // Yerel kodları sunucuya da işle
        val localOnly = FriendsManager.subscriptions.value.filter { !serverSubs.contains(it) }
        localOnly.forEach { code ->
            scope.launch { try { call("friends_add", JSONObject().put("code", code), true) } catch (_: Exception) {} }
        }

        d.optJSONObject("steps")?.optJSONObject("daily")?.let { dailyObj ->
            val m = mutableMapOf<String, Int>()
            dailyObj.keys().forEach { k -> m[k] = dailyObj.optInt(k, 0) }
            StepStore.mergeDaily(m)
        }

        d.optJSONArray("friends")?.let { FriendsManager.updateStepsFromServer(it) }
    }

    fun queueStepsSync() {
        if (!isLoggedIn()) return
        val now = System.currentTimeMillis()
        if (now - lastStepsSyncMs < 15_000) return
        stepsJob?.cancel()
        stepsJob = scope.launch {
            delay(15_000)
            lastStepsSyncMs = System.currentTimeMillis()
            if (!probe()) return@launch
            try {
                val today = StepStore.todayKey()
                val d = call("steps_sync", JSONObject().put("day", today).put("steps", StepStore.daily.value[today] ?: 0), true)
                d.optJSONArray("friends")?.let { FriendsManager.updateStepsFromServer(it) }
            } catch (_: Exception) {
            }
        }
    }

    fun enqueueSaveMessage(peerCode: String, text: String, ts: Long, mine: Boolean, senderName: String) {
        if (!isLoggedIn() || peerCode.isEmpty()) return
        scope.launch {
            try {
                if (!probe()) return@launch
                call(
                    "messages_save",
                    JSONObject().put("peer_code", peerCode).put("text", text).put("ts", ts).put("mine", mine).put("sender_name", senderName),
                    true
                )
            } catch (_: Exception) {
            }
        }
    }

    fun enqueueFriendAdd(code: String) {
        if (!isLoggedIn()) return
        scope.launch { try { if (probe()) call("friends_add", JSONObject().put("code", code), true) } catch (_: Exception) {} }
    }

    fun enqueueFriendRemove(code: String) {
        if (!isLoggedIn()) return
        scope.launch { try { if (probe()) call("friends_remove", JSONObject().put("code", code), true) } catch (_: Exception) {} }
    }

    fun enqueueProfile(name: String) {
        if (!isLoggedIn()) return
        scope.launch { try { if (probe()) call("profile", JSONObject().put("name", name), true) } catch (_: Exception) {} }
    }

    suspend fun fetchAndMergeChat(peerId: String) {
        if (!isLoggedIn()) return
        val peerCode = FriendsManager.peerCodeOf(peerId)
        if (peerCode.isEmpty()) return
        try {
            if (!probe()) return
            val d = call("messages_get", JSONObject().put("peer_code", peerCode), true)
            d.optJSONArray("messages")?.let { FriendsManager.mergeServerChat(peerId, it) }
        } catch (_: Exception) {
        }
    }
}
