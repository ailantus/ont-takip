package com.doodle.takip

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.location.Location
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Kontak (ACC) açma/kapama değişimlerini izler; değişince uygulama bildirimi gönderir (SMS yerine). */
object IgnitionWatcher {
    const val CHANNEL_ID = "vehicle_events"

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val ch = NotificationChannel(CHANNEL_ID, "Araç Olayları", NotificationManager.IMPORTANCE_HIGH)
                    ch.description = "Kontak açma/kapama bildirimleri"
                    nm.createNotificationChannel(ch)
                }
            } catch (_: Exception) {}
        }
    }

    fun check(ctx: Context, deviceId: String, plate: String, ignition: Boolean) {
        try {
            val p = ctx.getSharedPreferences("vehicle_watch", Context.MODE_PRIVATE)
            val key = "ign_$deviceId"
            val prevStr = p.getString(key, null)
            if (prevStr == null) {
                p.edit().putString(key, if (ignition) "1" else "0").apply()
                return
            }
            val prev = prevStr == "1"
            if (prev == ignition) return
            p.edit().putString(key, if (ignition) "1" else "0").apply()
            notifyEvent(ctx, deviceId, plate, ignition)
        } catch (_: Exception) {}
    }

    fun notifyEvent(ctx: Context, deviceId: String, plate: String, opened: Boolean) {
        ensureChannel(ctx)
        val timeStr = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date())
        val notif = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(if (opened) "🔑 Kontak açıldı" else "🔒 Kontak kapandı")
            .setContentText("$plate • $timeStr")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .build()
        val nid = (deviceId.hashCode() and 0x7fffffff).takeIf { it != 0 } ?: 1
        try {
            NotificationManagerCompat.from(ctx).notify(nid, notif)
        } catch (_: Exception) {}
    }
}

/** Çember (alan) izleme: araç yarıçap dışına çıkınca bildirim; geri girince sessizce yeniden hazır. */
object GeofenceWatcher {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("vehicle_watch", Context.MODE_PRIVATE)

    fun seed(ctx: Context, deviceId: String, inside: Boolean) {
        try { prefs(ctx).edit().putString("fence_$deviceId", if (inside) "in" else "out").apply() } catch (_: Exception) {}
    }

    fun check(ctx: Context, deviceId: String, plate: String, enabled: Boolean, cLat: Double, cLon: Double, radiusM: Int, vLat: Double, vLon: Double) {
        if (!enabled || cLat == 0.0 || cLon == 0.0 || radiusM <= 0) return
        try {
            val res = FloatArray(1)
            Location.distanceBetween(cLat, cLon, vLat, vLon, res)
            val inside = res[0] <= radiusM.toFloat()
            val p = prefs(ctx)
            val key = "fence_$deviceId"
            val prev = p.getString(key, null)
            if (prev == null) {
                p.edit().putString(key, if (inside) "in" else "out").apply()
                return
            }
            if (prev == "in" && !inside) {
                p.edit().putString(key, "out").apply()
                IgnitionWatcher.ensureChannel(ctx)
                val timeStr = SimpleDateFormat("HH:mm", Locale("tr", "TR")).format(Date())
                val notif = NotificationCompat.Builder(ctx, IgnitionWatcher.CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                    .setContentTitle("🚨 Araç çemberden çıktı!")
                    .setContentText("$plate • merkezden " + formatDistance(res[0].toDouble()) + " • $timeStr")
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .setAutoCancel(true)
                    .build()
                val nid = ((deviceId + "fence").hashCode() and 0x7fffffff).takeIf { it != 0 } ?: 2
                try { NotificationManagerCompat.from(ctx).notify(nid, notif) } catch (_: Exception) {}
            } else if (prev == "out" && inside) {
                p.edit().putString(key, "in").apply()
            }
        } catch (_: Exception) {}
    }
}


class VehicleWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        AccountSync.init(applicationContext)
        IgnitionWatcher.ensureChannel(this)
        startForegroundCompat()
        if (!running) {
            running = true
            scope.launch { watchLoop() }
        }
    }

    private fun startForegroundCompat() {
        val notif = NotificationCompat.Builder(this, IgnitionWatcher.CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("ONT ARAÇ takibi açık")
            .setContentText("Kontak açma/kapama bildirimleri izleniyor")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(1, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            } else {
                startForeground(1, notif)
            }
        } catch (_: Exception) {
            try { startForeground(1, notif) } catch (_: Exception) {}
        }
    }

    private suspend fun watchLoop() {
        while (true) {
            try {
                if (AccountSync.token.isNotEmpty()) {
                    val resp = AccountSync.dbGetAuth("my_vehicles", "")
                    val arr = resp.optJSONArray("vehicles")
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val devId = o.optString("deviceId", "")
                            if (devId.isEmpty()) continue
                            val pos = AccountSync.dbGetAuth("vehicle_get", "code=${AccountSync.savedMyCode()}&deviceid=$devId")
                            if (!pos.optBoolean("linked", false)) continue
                            val statusTxt = pos.optString("status", "")
                            val ign = pos.optBoolean("ignition", statusTxt.contains("Açık") || statusTxt.contains("ACC On"))
                            val plate = pos.optString("name", o.optString("name", devId)).removePrefix("🚗 ").trim()
                            IgnitionWatcher.check(this, devId, plate.ifBlank { devId }, ign)
                            GeofenceWatcher.check(
                                this, devId, plate.ifBlank { devId },
                                o.optBoolean("fenceEnabled", false),
                                o.optDouble("fenceLat", 0.0), o.optDouble("fenceLon", 0.0),
                                o.optInt("fenceRadius", 0),
                                pos.optDouble("lat", 0.0), pos.optDouble("lon", 0.0)
                            )
                        }
                    }
                }
            } catch (_: Exception) {}
            delay(20_000)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, VehicleWatchService::class.java))
            } catch (_: Exception) {}
        }

        fun stop(ctx: Context) {
            try {
                ctx.stopService(Intent(ctx, VehicleWatchService::class.java))
            } catch (_: Exception) {}
        }
    }
}
