package com.potpal.mirrortrack.scheduling

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.potpal.mirrortrack.collectors.CollectorRegistry
import com.potpal.mirrortrack.collectors.Ingestor
import com.potpal.mirrortrack.settings.CollectorPreferences
import com.potpal.mirrortrack.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CollectionScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val registry: CollectorRegistry,
    private val prefs: CollectorPreferences
) {
    suspend fun refreshAll() {
        // First-run seeding: if a collector's preference doesn't exist yet,
        // seed it from defaultEnabled so upgrades preserve the previous "on"
        // state for Battery/ScreenState (defaultEnabled=true). For new installs,
        // the preference defaults to false (opt-in and disabled by default).
        for (collector in registry.all()) {
            prefs.seedFirstRunIfNeeded(collector.id, collector.defaultEnabled)
        }

        val wm = WorkManager.getInstance(context)

        for (collector in registry.all()) {
            // FIX: Only the stored preference is authoritative.
            // defaultEnabled no longer overrides it — the preference was seeded
            // on first run and is now the sole determinant.
            val enabled = prefs.isEnabledSync(collector.id)

            if (!enabled || !collector.isAvailable(context)) {
                wm.cancelUniqueWork("poll_${collector.id}")
                continue
            }

            val overrideMinutes = prefs.getPollIntervalMinutesSync(collector.id)
            val intervalMinutes: Long = overrideMinutes?.toLong()
                ?: collector.defaultPollInterval?.inWholeMinutes?.coerceAtLeast(15)
                ?: 15L

            val request = PeriodicWorkRequestBuilder<PolledCollectionWorker>(
                intervalMinutes, TimeUnit.MINUTES
            )
                .setInputData(workDataOf(PolledCollectionWorker.KEY_COLLECTOR_ID to collector.id))
                .setConstraints(Constraints.Builder().build())
                .build()

            wm.enqueueUniquePeriodicWork(
                "poll_${collector.id}",
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
            Logger.d(TAG, "Scheduled ${collector.id} every ${intervalMinutes}m")
        }

        // Refresh streamed collectors in FGS
        CollectionForegroundService.refreshStreams(context)
    }

    fun cancelAll() {
        val wm = WorkManager.getInstance(context)
        for (collector in registry.all()) {
            wm.cancelUniqueWork("poll_${collector.id}")
        }
    }

    companion object {
        private const val TAG = "Scheduler"
    }
}
