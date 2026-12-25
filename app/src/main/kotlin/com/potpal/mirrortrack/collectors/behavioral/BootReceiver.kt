package com.potpal.mirrortrack.collectors.behavioral

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.potpal.mirrortrack.scheduling.CollectionForegroundService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        // Guard: don't let a denied foreground-service start crash the app
        try {
            CollectionForegroundService.startIfEnabled(context)
        } catch (e: Exception) {
            // Foreground service start failed (e.g., not allowed, not installed);
            // log and continue silently so the app doesn't crash on boot
            val logger = android.util.Log.getLogger("BootReceiver")
            logger.e("Foreground service start failed", e)
        }
    }
}
