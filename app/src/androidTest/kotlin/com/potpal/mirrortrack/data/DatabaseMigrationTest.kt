package com.potpal.mirrortrack.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.potpal.mirrortrack.data.MirrorDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {

    private lateinit var context: Context
    private lateinit var dbFile: File
    private val rawKey = "test-passphrase-1234567890123456".toByteArray()

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext<Context>()
        val uniqueName = "test_migration_${UUID.randomUUID()}.db"
        dbFile = File(context.cacheDir, uniqueName)
        // Clean up if exists
        if (dbFile.exists()) dbFile.delete()
    }

    @Test
    fun testZeroKeyVaultMigrationAndReopen() {
        // 1. Create a zero-key vault (legacy)
        val zeroKey = ByteArray(32)
        var db = MirrorDatabase.build(dbFile.absolutePath, zeroKey)
        db.openHelper.writableDatabase.execSQL("CREATE TABLE test (id INTEGER PRIMARY KEY, value TEXT)")
        db.openHelper.writableDatabase.execSQL("INSERT INTO test (value) VALUES ('migrated')")
        db.close()

        // 2. Verify it opens with zero key
        db = MirrorDatabase.build(dbFile.absolutePath, zeroKey)
        db.openHelper.writableDatabase.execSQL("SELECT 1")
        db.close()

        // 3. Run migration via DatabaseHolder.migrateZeroKeyVault
        val holder = DatabaseHolder(context)
        val method = DatabaseHolder::class.java.getDeclaredMethod("migrateZeroKeyVault", ByteArray::class.java)
        method.isAccessible = true
        method.invoke(holder, rawKey)

        // 4. Verify it now opens with the new raw key
        db = MirrorDatabase.build(dbFile.absolutePath, rawKey)
        val cursor = db.openHelper.writableDatabase.rawQuery("SELECT value FROM test", null)
        assertNotNull(cursor)
        cursor.moveToFirst()
        assertEquals("migrated", cursor.getString(0))
        cursor.close()
        db.close()

        // 5. Verify it rejects zero key now
        val ex = assertThrows(Exception::class.java) {
            val badDb = MirrorDatabase.build(dbFile.absolutePath, zeroKey)
            badDb.openHelper.writableDatabase.execSQL("SELECT 1")
            badDb.close()
        }
        assertNotNull(ex)
    }
}