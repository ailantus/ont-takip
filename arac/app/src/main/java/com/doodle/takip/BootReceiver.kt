package com.doodle.takip

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Telefon açılışında izleme servisini geri başlatır (giriş yapılmışsa). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == Intent.ACTION_BOOT_COMPLETED) {
            try {
                AccountSync.init(context.applicationContext)
                if (AccountSync.token.isNotEmpty()) {
                    VehicleWatchService.start(context)
                }
            } catch (_: Exception) {}
        }
    }
}
