package com.doodle.takip

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * GPS + ağ sağlayıcısından konum dinler, noktaları [TrackerState]'e yazar.
 * Hem ön plan servisi hem de (servis başlatılamazsa) arayüz tarafından kullanılır.
 */
object LocationEngine {
    private var manager: LocationManager? = null
    private var listener: LocationListener? = null
    private var sensorManager: SensorManager? = null
    private var stepListener: SensorEventListener? = null

    private fun registerStepSensor(context: Context) {
        // Adım sensörü StepStore tarafından yönetilir (günlük toplam + takip oturumu adımları)
        StepStore.register(context)
    }

    fun start(context: Context, onUpdate: (() -> Unit)? = null, dense: Boolean = true) {
        stop()
        registerStepSensor(context)
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        manager = lm
        val l = object : LocationListener {
            override fun onLocationChanged(locations: MutableList<Location>) {
                for (loc in locations) {
                    TrackerState.onLocation(loc)
                    onUpdate?.invoke()
                }
            }
            override fun onLocationChanged(loc: Location) {
                TrackerState.onLocation(loc)
                onUpdate?.invoke()
            }
            override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        listener = l

        val hasFine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        // Hassas izin + GPS varsa yalnızca GPS: ağ sağlayıcısı ile dönüşümlü noktalar
        // yerinden oynamayan cihazda bile sahte mesafe üretir.
        val gpsUsable = try { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) } catch (_: Exception) { false }
        val netUsable = try { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) } catch (_: Exception) { false }
        val providers = when {
            // GPS varsa bile GSM/ağ sağlayıcıyı da dinle: kapalı alanda GPS yokken GSM'e düşülür
            gpsUsable && netUsable -> listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            hasFine && gpsUsable -> listOf(LocationManager.GPS_PROVIDER)
            gpsUsable -> listOf(LocationManager.GPS_PROVIDER)
            netUsable -> listOf(LocationManager.NETWORK_PROVIDER)
            hasFine -> listOf(LocationManager.GPS_PROVIDER)
            else -> listOf(LocationManager.NETWORK_PROVIDER)
        }
        // Son bilinen konumu anında göster
        for (p in providers) {
            try {
                lm.getLastKnownLocation(p)?.let { TrackerState.onLocation(it) }
            } catch (_: SecurityException) {
            }
        }
        for (p in providers) {
            try {
                if (hasFine || p == LocationManager.NETWORK_PROVIDER) {
                    // Rota kaydında sık, yalnızca paylaşımda seyrek (pil tasarrufu)
                    if (dense) lm.requestLocationUpdates(p, 1000L, 3f, l, Looper.getMainLooper())
                    else lm.requestLocationUpdates(p, 10000L, 15f, l, Looper.getMainLooper())
                }
            } catch (_: SecurityException) {
                // İzin yoksa bu sağlayıcıyı atla
            } catch (_: IllegalArgumentException) {
                // Sağlayıcı kapalıysa atla
            }
        }
    }

    fun stop() {
        try {
            listener?.let { manager?.removeUpdates(it) }
        } catch (_: Exception) {
        }
        try {
            stepListener?.let { sensorManager?.unregisterListener(it) }
        } catch (_: Exception) {
        }
        listener = null
        manager = null
        stepListener = null
        sensorManager = null
    }
}

/** Ekran kapalıyken bile takibin sürmesi için ön plan servis. */
class TrackingService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopTracking(save = true)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                TrackerState.pause()
                updateNotification()
                return START_STICKY
            }
            ACTION_RESUME -> {
                TrackerState.resume()
                updateNotification()
                return START_STICKY
            }
            else -> { // ACTION_START (veya null başlatma)
                createChannel()
                try {
                    if (Build.VERSION.SDK_INT >= 29) {
                        startForeground(NOTIF_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                    } else {
                        startForeground(NOTIF_ID, buildNotification())
                    }
                } catch (_: Exception) {
                    // startForeground reddedilirse servis yine de çalışmaya devam etsin;
                    // arayüz LocationEngine'i ayrıca başlatmış olur.
                    try { startForeground(NOTIF_ID, buildNotification()) } catch (_: Exception) {}
                }
                LocationEngine.start(applicationContext, { updateNotification() }, dense = TrackerState.isTracking.value)
                // Not: Rota kaydı (TrackerState.start) yalnızca kullanıcı başlatınca olur;
                // servis arka planda konum + mesaj yoklamasının yaşaması için çalışır.
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        LocationEngine.stop()
        super.onDestroy()
    }

    private fun stopTracking(save: Boolean) {
        if (save) {
            // Arayüz "Bitir"e bastıysa kaydı zaten o yazar; finish() ikinci kez null döner.
            TrackerState.finish()?.let { TrackStore.save(applicationContext, it); FriendsManager.syncTrackToDb(it) }
        } else {
            TrackerState.finish()
        }
        LocationEngine.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(CHANNEL_ID, "Konum Takibi", NotificationManager.IMPORTANCE_LOW)
                ch.description = "ONT Takip ön plan servisi bildirimi"
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun updateNotification() {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val paused = TrackerState.isPaused.value
        val pauseIntent = PendingIntent.getService(
            this, 1,
            Intent(this, TrackingService::class.java).setAction(if (paused) ACTION_RESUME else ACTION_PAUSE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 2,
            Intent(this, TrackingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stepText = TrackerState.steps.value.takeIf { it > 0 }?.let { " • 👣 ${formatSteps(it)} adım" } ?: ""
        val text = "${formatDistance(TrackerState.distanceMeters.value)} • ${formatDuration(TrackerState.elapsedMs())}$stepText" +
            if (paused) " • Duraklatıldı" else ""
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("📍 ONT TAKİP")
            .setContentText(text)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(0, if (paused) "▶ Devam Et" else "⏸ Duraklat", pauseIntent)
            .addAction(0, "■ Bitir", stopIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.doodle.takip.START"
        const val ACTION_STOP = "com.doodle.takip.STOP"
        const val ACTION_PAUSE = "com.doodle.takip.PAUSE"
        const val ACTION_RESUME = "com.doodle.takip.RESUME"
        private const val CHANNEL_ID = "doodle_tracking"
        private const val NOTIF_ID = 42

        fun start(context: Context) {
            val intent = Intent(context, TrackingService::class.java).setAction(ACTION_START)
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_PAUSE))
        }

        fun resume(context: Context) {
            context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_RESUME))
        }

        fun stop(context: Context) {
            try {
                context.startService(Intent(context, TrackingService::class.java).setAction(ACTION_STOP))
            } catch (_: Exception) {
            }
        }
    }
}
