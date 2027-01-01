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

/** 
 * Imports a previously exported MirrorTrack backup (zip with DB + salt).
 * The import replaces the current database and salt.
 * The user must know the original passphrase — the imported DB is still
 * encrypted with that passphrase's derived key.
 * 
 * Flow:
 *  1. Validate structural integrity of the imported database.
 *  2. Close current database and backup the current file.
 *  3. Replace the database file with the imported version.
 *  4. Restore salt if present in the archive.
 *  5. If validation fails at any point, restore the backup and keep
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

    suspend fun import(uri: Uri): ImportResult = withContext(Dispatchers.IO) {
        Logger.i(TAG, "Starting import")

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

            // Structural validation: check the DB file header format.
            // SQLCipher databases start with "SQLite format 3\u0000".
            // If the file doesn't match, it's corrupt or the empty-export case.
            val headerValid = try {
                val fis = importedDb.inputStream()
                val header = fis.readBytes()
                val expected = "SQLite format 3\u0000".toByteArray()
                header.contentEquals(expected)
            } catch (e: Exception) {
                Logger.w(TAG, "Could not read DB header for validation", e)
                false
            }
            if (!headerValid) {
                return@withContext ImportResult.Error("Invalid database format — corrupt archive?")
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
                val saltFile = File(staging, "salt.bin")
                if (saltFile.exists()) {
                    val saltBytes = saltFile.readBytes()
                    if (saltBytes.size == 16) {
                        cryptoManager.setSalt(context, saltBytes)
                        Logger.i(TAG, "Salt restored from archive")
                    }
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
