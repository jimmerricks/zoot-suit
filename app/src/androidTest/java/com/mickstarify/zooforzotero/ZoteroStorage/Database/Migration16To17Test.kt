package com.mickstarify.zooforzotero.ZoteroStorage.Database

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class Migration16To17Test {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        ZoteroRoomDatabase::class.java
    )

    @Test
    fun dropsRecentlyOpenedAttachmentAndKeepsTheRest() {
        helper.createDatabase("migration-test-17", 16).apply {
            execSQL("INSERT INTO RecentlyOpenedAttachment (itemKey, version) VALUES ('PDF1', 3)")
            execSQL("INSERT INTO AttachmentBase (itemKey, `group`, md5, recordedAt) VALUES ('PDF1', -1, 'abc', 1)")
            close()
        }
        // validates against schema 17, which has no such table
        val db = helper.runMigrationsAndValidate("migration-test-17", 17, true, MIGRATION_16_17)
        assertEquals(0, db.query("SELECT COUNT(*) FROM sqlite_master WHERE name = 'RecentlyOpenedAttachment'").use { it.moveToFirst(); it.getInt(0) })
        assertEquals(1, db.query("SELECT COUNT(*) FROM AttachmentBase").use { it.moveToFirst(); it.getInt(0) })
    }
}
