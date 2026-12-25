package com.potpal.mirrortrack.ui.settings

import android.content.Context
import androidx.hilt.lifecycle.ViewModelComposables
import androidx.lifecycle.viewmodel.compose.viewModelScope
import androidx.room.Room
import com.potpal.mirrortrack.R
import com.potpal.mirrortrack.collector.Ingestor
import com.potpal.mirrortrack.collector.Registry
import com.potpal.mirrortrack.data.DatabaseHolder
import com.potpal.mirrortrack.data.DatabaseModule
import com.potpal.mirrortrack.data.CryptoManager
import com.potpal.mirrortrack.data.entities.DataPointEntity
import com.potpal.mirrortrack.data.utilities.ListDataAdapter
import com.potpal.mirrortrack.preferences.Preferences
import com.potpal.mirrortrack.scheduling.CollectionScheduler
import com.potpal.mirrortrack.scheduling.PolledCollectionWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: Preferences,
    private val scheduler: CollectionScheduler,
    private val registry: Registry,
    private val ingestor: Ingestor,
    private val databaseHolder: DatabaseHolder
) : ViewModel() {

    fun toggleCollector(collectorId: String, enabled: Boolean) {
        viewModelScope.launch {
            CollectorHealthTracker.clear(collectorId)
            prefs.setEnabled(collectorId, enabled)
            scheduler.refreshAll()
            // Backfill: immediately run the collector once when first enabled
            // so insights populate without waiting for the next poll cycle
            if (enabled) {
                val collector = registry.byId(collectorId)
                if (collector != null) {
                    try {
                        if (collector.isAvailable(context)) {
                            val points = withContext(Dispatchers.IO) {
                                collector.collect(context)
                            }
                            if (points.isNotEmpty()) {
                                ingestor.submitAll(points)
                                ingestor.flush()
                            }
                        }
                    } catch (_: Exception) {
                        // Best-effort; don't fail the toggle
                    }
                }
            }
        }
    }
.
.
.
EOF
