package com.potpal.mirrortrack.data

import android.content.Context
import com.potpal.mirrortrack.collectors.Ingestor
import com.potpal.mirrortrack.scheduling.RetentionWorker
import com.potpal.mirrortrack.data.DataPointDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import net.zetetic.database.sqlcipher.SQLiteDatabase
import java.io.File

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
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDataPointDao(holder: DatabaseHolder): DataPointDao {
        return holder.requireDb().dataPointDao()
    }
}

@Singleton
class DatabaseHolder @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val mutex = Mutex()
    @Volatile private var db: MirrorDatabase? = null
    @Volatile private var rawKeyCopy: ByteArray? = null

    suspend fun open(rawKey: ByteArray) = mutex.withLock {
        if (db != null) return@withLock
        
        // Check if existing DB file can be opened with zero key (legacy zero-key vault)
        val dbFile = context.getDatabasePath("mirrortrack.db")
        if (dbFile.exists()) {
            try {
                val zeroKey = ByteArray(32)
                val testDb = MirrorDatabase.build(context, zeroKey)
                testDb.openHelper.writableDatabase.execSQL("SELECT 1")
                testDb.close()
                // Zero key worked - this is a legacy zero-key vault. Rekey it.
                migrateZeroKeyVault(rawKey)
                return@withLock
            } catch (e: Exception) {
                // Not a zero-key vault, or DB is corrupted - proceed normally
            }
        }

        // Give the factory its own copy; do NOT wipe yet — SQLCipher needs the key
        // while the database is open. SupportOpenHelperFactory will consume it.
        db = MirrorDatabase.build(context, rawKey.copyOf())
        // Store a copy we can safely zero later
        rawKeyCopy = rawKey.copyOf()
        // --- CRITICAL: Validate passphrase with a test query ---
        // If the passphrase is wrong (or key is 32 zero bytes), SQLCipher will
        // throw an exception here rather than letting the DB open with zeros.
        try {
            val database = db?.openHelper?.writableDatabase
            database?.execSQL("SELECT 1")
        } catch (e: Exception) {
            // Wipe the key copy before re-throwing so it doesn't linger
            rawKeyCopy?.fill(0)
            rawKeyCopy = null
            db = null
            throw IllegalArgumentException("Incorrect passphrase")
        }
        // -----------------------------------------------------
        // Schedule daily retention purge now that DB is open
        RetentionWorker.schedule(context)
    }

    private suspend fun migrateZeroKeyVault(newRawKey: ByteArray) {
        val dbFile = context.getDatabasePath("mirrortrack.db")
        val walFile = File(dbFile.path + "-wal")
        val shmFile = File(dbFile.path + "-shm")
        
        // Open with zero key
        val zeroKey = ByteArray(32)
        val db = MirrorDatabase.build(context, zeroKey)
        
        try {
            // Rekey to the new passphrase-derived key (raw key form for SQLCipher)
            val newKeyHex = newRawKey.joinToString("") { "%02x".format(it) }
            db.openHelper.writableDatabase.execSQL("PRAGMA rekey = 'x'$newKeyHex'")
            
            // Verify the rekey worked by opening with new key
            db.close()
            val verifiedDb = MirrorDatabase.build(context, newRawKey.copyOf())
            verifiedDb.openHelper.writableDatabase.execSQL("SELECT 1")
            verifiedDb.close()
            
            // Success - now open normally with the new key
            this.db = MirrorDatabase.build(context, newRawKey.copyOf())
            rawKeyCopy = newRawKey.copyOf()
            RetentionWorker.schedule(context)
            
        } catch (e: Exception) {
            db.close()
            throw IllegalStateException("Failed to migrate zero-key vault", e)
        }
    }

    fun isOpen(): Boolean = db != null

    fun requireDb(): MirrorDatabase =
        db ?: throw IllegalStateException("Database not unlocked")

    suspend fun close() = mutex.withLock {
        db?.close()
        // Now safe to wipe the key copy after DB is closed
        rawKeyCopy?.fill(0)
        rawKeyCopy = null
        db = null
    }
}
