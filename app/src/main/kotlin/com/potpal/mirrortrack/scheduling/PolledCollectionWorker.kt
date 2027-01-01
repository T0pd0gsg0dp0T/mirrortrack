package com.potpal.mirrortrack.scheduling

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.potpal.mirrortrack.collectors.CollectorRegistry
import com.potpal.mirrortrack.collectors.Ingestor
import com.potpal.mirrortrack.data.DatabaseHolder
import com.potpal.mirrortrack.settings.CollectorPreferences
import com.potpal.mirrortrack.util.Logger
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

@HiltWorker
class PolledCollectionWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val registry: CollectorRegistry,
    private val ingestor: Ingestor,
    private val databaseHolder: DatabaseHolder,
    private val prefs: CollectorPreferences
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!databaseHolder.isOpen()) {
            Logger.d(TAG, "DB not open, skipping polled collection")
            return Result.retry()
        }

        // FIX: Only the stored preference is authoritative.
        // defaultEnabled no longer overrides it.
        val collectorId = inputData.getString(KEY_COLLECTOR_ID) ?: return Result.failure()
        if (!prefs.isEnabledSync(collectorId)) {
            Logger.d(TAG, "Collector not enabled, skipping")
            return Result.success()
        }

        val collector = registry.byId(collectorId) ?: return Result.failure()

        if (!collector.isAvailable(applicationContext)) {
            Logger.d(TAG, "Collector $collectorId not available, skipping")
            return Result.success()
        }

        // FIX: Run collector.collect() on IO dispatcher so network calls
        // (e.g. IpCollector) don't block the main thread.
        return try {
            val points = withContext(Dispatchers.IO) {
                collector.collect(applicationContext)
            }
            if (points.isNotEmpty()) {
                ingestor.submitAll(points)
                Logger.d(TAG, "Collected ${points.size} points from $collectorId")
            }
            CollectorHealthTracker.recordSuccess(collectorId)
            Result.success()
        } catch (e: Exception) {
            Logger.e(TAG, "Collector $collectorId failed", e)
            CollectorHealthTracker.recordFailure(collectorId, e.message ?: "unknown")
            Result.success() // Don't retry individual collector failures
        }
    }

    companion object {
        private const val TAG = "PolledWorker"
        const val KEY_COLLECTOR_ID = "collector_id"
    }
}
