package com.potpal.mirrortrack.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import net.zetetic.database.sqlcipher.SQLiteDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {

    @Test
    fun testRawKeyRekeySyntax() {
        // Test that the raw-key rekey syntax is correct by executing it against a temp DB
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val testFile = File(context.cacheDir, "test_rekey_${UUID.randomUUID()}.db")
        if (testFile.exists()) testFile.delete()

        val zeroKey = ByteArray(32)
        val rawKey = "test-passphrase-1234567890123456".toByteArray()
        val newKeyHex = rawKey.joinToString("") { "%02x".format(it) }

        // 1. Create zero-key DB
        var db = SQLiteDatabase.openDatabase(
            testFile.absolutePath,
            "x'" + zeroKey.joinToString("") { "%02x".format(it) } + "'",
            null,
            SQLiteDatabase.CREATE_IF_NECESSARY
        )
        db.execSQL("CREATE TABLE test (id INTEGER PRIMARY KEY, value TEXT)")
        db.execSQL("INSERT INTO test (value) VALUES ('migrated')")
        db.close()

        // 2. Verify opens with zero key
        db = SQLiteDatabase.openDatabase(
            testFile.absolutePath,
            "x'" + zeroKey.joinToString("") { "%02x".format(it) } + "'",
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        db.execSQL("SELECT 1")
        db.close()

        // 3. Rekey using raw-key form: PRAGMA rekey = x'<hex>'
        db = SQLiteDatabase.openDatabase(
            testFile.absolutePath,
            "x'" + zeroKey.joinToString("") { "%02x".format(it) } + "'",
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        val newKeyHex = rawKey.joinToString("") { "%02x".format(it) }
        db.execSQL("PRAGMA rekey = x'$newKeyHex'")
        db.close()

        // 4. Verify opens with new raw key
        db = SQLiteDatabase.openDatabase(
            testFile.absolutePath,
            "x'$newKeyHex'",
            null,
            SQLiteDatabase.OPEN_READWRITE
        )
        val cursor = db.rawQuery("SELECT value FROM test", null)
        assertNotNull(cursor)
        cursor.moveToFirst()
        assertEquals("migrated", cursor.getString(0))
        cursor.close()
        db.close()

        // 5. Verify rejects zero key
        val ex = assertThrows(Exception::class.java) {
            val badDb = SQLiteDatabase.openDatabase(
                testFile.absolutePath,
                "x'" + zeroKey.joinToString("") { "%02x".format(it) } + "'",
                null,
                SQLiteDatabase.OPEN_READWRITE
            )
            badDb.execSQL("SELECT 1")
            badDb.close()
        }
        assertNotNull(ex)

        // Cleanup
        testFile.delete()
    }
}