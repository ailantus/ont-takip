package com.doodle.takip

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Araç uygulaması için minimal sunucu istemcisi: ONT backend'inden
 * araç konumunu (vehicle_get / vehicle_history) çeker.
 */
object AccountSync {
    private val BASES = listOf(
        "http://bekon.rf.gd/api/api.php",
        "https://bekon.rf.gd/api/api.php",
        "http://ont-takip.infinityfreeapp.com/api/api.php",
        "https://ont-takip.infinityfreeapp.com/api/api.php"
    )

    @Volatile var base: String = BASES[0]
    @Volatile var available: Boolean? = null
    @Volatile var token: String = ""
    val loggedIn = MutableStateFlow(false)

    private var appCtx: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun init(context: Context) {
        if (appCtx != null) return
        appCtx = context.applicationContext
        val p = context.getSharedPreferences("ont_account", Context.MODE_PRIVATE)
        token = p.getString("token", "") ?: ""
        loggedIn.value = token.isNotEmpty()
        scope.launch { try { probe() } catch (_: Exception) {} }
    }

    fun savedMyCode(): String =
        appCtx?.getSharedPreferences("ont_account", Context.MODE_PRIVATE)?.getString("my_code", "") ?: ""

    fun savedEmail(): String =
        appCtx?.getSharedPreferences("ont_account", Context.MODE_PRIVATE)?.getString("email", "") ?: ""

    private fun persistAccount(tok: String, em: String, code: String) {
        token = tok
        appCtx?.getSharedPreferences("ont_account", Context.MODE_PRIVATE)?.edit()
            ?.putString("token", tok)?.putString("email", em)?.putString("my_code", code)?.apply()
        loggedIn.value = tok.isNotEmpty()
    }

    fun logout() {
        persistAccount("", "", "")
    }

    suspend fun login(email: String, password: String): JSONObject {
        if (!probe()) throw IllegalStateException("Sunucuya ulaşılamadı")
        val d = call("login", JSONObject().put("email", email.trim()).put("password", password), false)
        val u = d.optJSONObject("user")
        persistAccount(d.optString("token", ""), u?.optString("email", email) ?: email, u?.optString("my_code", "") ?: "")
        return d
    }

    suspend fun register(name: String, email: String, password: String): JSONObject {
        if (!probe()) throw IllegalStateException("Sunucuya ulaşılamadı")
        val d = call("register", JSONObject().put("name", name.trim()).put("email", email.trim()).put("password", password), false)
        val u = d.optJSONObject("user")
        persistAccount(d.optString("token", ""), u?.optString("email", email) ?: email, u?.optString("my_code", "") ?: "")
        return d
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

    suspend fun dbPost(action: String, payload: JSONObject): JSONObject = call(action, payload, false)

    suspend fun dbPostAuth(action: String, payload: JSONObject): JSONObject = call(action, payload, true)

    suspend fun dbGet(action: String, query: String): JSONObject = dbGetAuth(action, query, false)

    suspend fun dbGetAuth(action: String, query: String = ""): JSONObject = dbGetAuth(action, query, true)

    private suspend fun dbGetAuth(action: String, query: String, auth: Boolean): JSONObject {
        val param = if (query.isEmpty()) "action=$action" else "action=$action&$query"
        try {
            return rawCall(base, param, null, auth, "GET")
        } catch (e: Exception) {
            val other = BASES.first { it != base }
            val d = rawCall(other, param, null, auth, "GET")
            base = other
            available = true
            return d
        }
    }
}
