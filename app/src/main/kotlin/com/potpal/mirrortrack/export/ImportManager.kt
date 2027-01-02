package com.potpal.mirrortrack.export

import android.content.Context
import android.net.Uri
import com.potpal.mirrortrack.data.CryptoManager
import com.potpal.mirrortrack.data.DatabaseHolder
import com.potpal.mirrortrack.util.Logger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton
import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * Imports a previously exported MirrorTrack backup (zip with DB + salt).
 * The import replaces the current database and salt.
 * The user must know the original passphrase — the imported DB is still
 * encrypted with that passphrase's derived key.
 *
 * Flow:
 *  1. Extract and validate archive structure.
 *  2. User provides passphrase.
 *  3. Validate imported DB can be opened with that passphrase + salt.
 *  4. Close current database and backup the current file.
 *  5. Replace the database file with the imported version.
 *  6. Restore salt if present in the archive.
 *  7. If validation fails at any point, restore the backup and keep
 *     the current data untouched. Never delete the current -wal before
 *     validation passes.
 */
@Singleton
class ImportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val databaseHolder: DatabaseHolder,
    private val cryptoManager: CryptoManager
) {
    sealed interface ImportResult {
        data object Success : ImportResult
        data class Error(val message: String) : ImportResult
    }

    /**
     * Validates the backup archive structure without requiring passphrase.
     * Returns the extracted salt (if present) for later passphrase validation.
     */
    suspend fun validateArchive(uri: Uri): Result<ByteArray?> = withContext(Dispatchers.IO) {
        Logger.i(TAG, "Validating import archive")

        val staging = File(context.cacheDir, "import_staging")
        staging.deleteRecursively()
        staging.mkdirs()

        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext Result.failure(Exception("Cannot open file"))

            val extractedFiles = mutableSetOf<String>()
            inputStream.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name.contains("..")) {
                            return@withContext Result.failure(Exception("Invalid archive: path traversal"))
                        }
                        val outFile = File(staging, name)
                        outFile.outputStream().use { zip.copyTo(it) }
                        extractedFiles.add(name)
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }

            // Validate: archive must contain the database file
            if (DB_NAME !in extractedFiles) {
                return@withContext Result.failure(Exception("Archive missing database file"))
            }

            val importedDb = File(staging, DB_NAME)
            if (importedDb.length() < 1024) {
                return@withContext Result.failure(Exception("Database file too small — corrupt?"))
            }

            // Read salt from archive if present
            val saltFile = File(staging, "salt.bin")
            val salt = if (saltFile.exists()) {
                val saltBytes = saltFile.readBytes()
                if (saltBytes.size == 16) saltBytes else null
            } else null

            Result.success(salt)

        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Performs the actual import using the validated archive and provided passphrase.
     * Validates the imported DB can be opened with the passphrase + salt before replacing current data.
     */
    suspend fun importValidated(uri: Uri, passphrase: CharArray): ImportResult = withContext(Dispatchers.IO) {
        Logger.i(TAG, "Starting validated import")

        val staging = File(context.cacheDir, "import_staging")
        staging.deleteRecursively()
        staging.mkdirs()

        try {
            // Extract zip
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext ImportResult.Error("Cannot open file")

            val extractedFiles = mutableSetOf<String>()
            inputStream.use { raw ->
                ZipInputStream(raw).use { zip ->
                    var entry = zip.nextEntry
                    while (entry != null) {
                        val name = entry.name
                        if (name.contains("..")) {
                            return@withContext ImportResult.Error("Invalid archive: path traversal")
                        }
                        val outFile = File(staging, name)
                        outFile.outputStream().use { zip.copyTo(it) }
                        extractedFiles.add(name)
                        zip.closeEntry()
                        entry = zip.nextEntry
                    }
                }
            }

            // Validate: archive must contain the database file
            if (DB_NAME !in extractedFiles) {
                return@withContext ImportResult.Error("Archive missing database file")
            }

            val importedDb = File(staging, DB_NAME)
            if (importedDb.length() < 1024) {
                return@withContext ImportResult.Error("Database file too small — corrupt?")
            }

            // Read salt from archive if present
            val saltFile = File(staging, "salt.bin")
            val salt = if (saltFile.exists()) {
                val saltBytes = saltFile.readBytes()
                if (saltBytes.size == 16) saltBytes else null
            } else null

            // Validate the imported DB can be opened with the provided passphrase + salt
            val validationKey = if (salt != null) {
                try {
                    cryptoManager.deriveKeyWithSalt(context, passphrase, salt)
                } catch (e: Exception) {
                    return@withContext ImportResult.Error("Failed to derive key with provided passphrase and archive salt: ${e.message}")
                }
            } else {
                // No salt in archive - try to derive with current salt (if any)
                try {
                    cryptoManager.deriveKey(context, passphrase)
                } catch (e: Exception) {
                    return@withContext ImportResult.Error("Failed to derive key with provided passphrase: ${e.message}")
                }
            }

            // Try to open the imported DB file directly with the derived key and run a test query
            val validationResult = try {
                // Open the staged import file directly with SQLCipher using the derived key (raw key as hex passphrase)
                val keyHex = "x'" + validationKey.joinToString("") { "%02x".format(it) } + "'"
                val db = net.zetetic.database.sqlcipher.SQLiteDatabase.openDatabase(
                    importedDb.absolutePath,
                    keyHex,
                    null,
                    net.zetetic.database.sqlcipher.SQLiteDatabase.OPEN_READWRITE,
                    null
                )
                try {
                    db.execSQL("SELECT 1")
                    true
                } catch (e: Exception) {
                    Logger.w(TAG, "Validation query failed on imported DB", e)
                    false
                } finally {
                    db.close()
                }
            } catch (e: Exception) {
                Logger.w(TAG, "Failed to open imported DB with provided passphrase", e)
                false
            }

            validationKey.fill(0)

            if (!validationResult) {
                return@withContext ImportResult.Error("Imported database cannot be opened with provided passphrase — wrong passphrase or corrupt archive")
            }

            // Close current DB and backup current file
            databaseHolder.close()

            val targetDb = context.getDatabasePath(DB_NAME)
            val backup = File(targetDb.path + ".bak")
            if (targetDb.exists()) {
                targetDb.copyTo(backup, overwrite = true)
            }

            try {
                // Replace DB file with imported version
                importedDb.copyTo(targetDb, overwrite = true)

                // Delete WAL/SHM from the OLD slot only after new DB is in place.
                // The new DB file should be self-contained after the export checkpoint.
                File(targetDb.path + "-shm").delete()
                File(targetDb.path + "-wal").delete()

                // Replace salt if present in archive
                if (salt != null) {
                    cryptoManager.setSalt(context, salt)
                    Logger.i(TAG, "Salt restored from archive")
                }

                Logger.i(TAG, "Import completed — user must re-enter passphrase")
                backup.delete()
                ImportResult.Success

            } catch (e: Exception) {
                // Restore backup on failure — keep current data untouched
                if (backup.exists()) {
                    backup.copyTo(targetDb, overwrite = true)
                }
                backup.delete()
                Logger.e(TAG, "Import failed, restored backup", e)
                ImportResult.Error("Import failed: ${e.message}")

            // Clean up backup even on success
            } finally {
                if (backup.exists()) backup.delete()
            }

        } finally {
            staging.deleteRecursively()
        }
    }

    companion object {
        private const val TAG = "ImportManager"
        private const val DB_NAME = "mirrortrack.db"
    }
}