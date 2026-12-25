package com.potpal.mirrortrack.data

import android.content.Context
import com.potpal.mirrortrack.collectors.Ingestor
import com.potpal.mirrortrack.scheduling.RetentionWorker
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import net.zetetic.database.sqlcipher.SQLiteCursor
import net.zetetic.database.sqlcipher.SQLiteDatabase

/** 
 * Lifecycle:
 *  - DatabaseHolder starts CLOSED. Hilt graph still builds — Ingestor and
 *    DAOs are injected lazily via DatabaseHolder.dao().
 *  - User enters passphrase → UnlockViewModel calls CryptoManager.deriveKey →
 *    passes the key to DatabaseHolder.open(key). The key is zeroed after
 *    the database is closed.
 *  - All DAO access goes through DatabaseHolder, which throws if the DB is
 *    still locked. This is intentional: no collector should ever run before
 *    the user unlocks.
 *  - On app close (or panic-lock), DatabaseHolder.close() drops the reference
 *    and SQLCipher wipes its in-memory key material.
 *  - open() validates the passphrase with a test query; wrong passphrase throws
 *    IllegalArgumentException with "Incorrect passphrase".
 */
@Singleton
class DatabaseHolder @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()
    @Volatile private var db: MirrorDatabase? = null
    @Volatile private var rawKeyCopy: ByteArray? = null

    suspend fun open(rawKey: ByteArray) = mutex.withLock {
        if (db != null) return@withLock
        # Give the factory its own copy; do NOT wipe yet — SQLCipher needs the key
        # while the database is open. SupportOpenHelperFactory will consume it.
        db = MirrorDatabase.build(context, rawKey.copyOf())
        # Store a copy we can safely zero later
        rawKeyCopy = rawKey.copyOf()
        # --- CRITICAL: Validate passphrase with a test query ---
        # If the passphrase is wrong (or key is 32 zero bytes), SQLCipher will
        # throw an exception here rather than letting the DB open with zeros.
        try {
            val cursor: SQLiteCursor? = db?.dataPointDao().db?.rawQuery("SELECT 1", null) as? SQLiteCursor
            cursor?.close()
        } catch (e: Exception) {
            # Wipe the key copy before re-throwing so it doesn't linger
            rawKeyCopy?.fill(0)
            rawKeyCopy = null
            db = null
            throw IllegalArgumentException("Incorrect passphrase")
        }
        # -----------------------------------------------------
        # Schedule daily retention purge now that DB is open
        RetentionWorker.schedule(context)
    }

    fun isOpen(): Boolean = db != null

    fun requireDb(): MirrorDatabase =
        db ?: throw IllegalStateException("Database not unlocked")

    suspend fun close() = mutex.withLock {
        db?.close()
        # Now safe to wipe the key copy after DB is closed
        rawKeyCopy?.fill(0)
        rawKeyCopy = null
        db = null
    }
}
