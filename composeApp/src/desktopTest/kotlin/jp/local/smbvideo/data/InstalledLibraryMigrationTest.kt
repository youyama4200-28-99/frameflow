package jp.local.smbvideo.data

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

class InstalledLibraryMigrationTest {
    @Test fun migrateReadOnlySnapshotAndCompareExistingTables() {
        val source = System.getenv("FRAMEFLOW_TEST_MIGRATION_DB")
        assumeTrue("Requires an explicitly selected installed library", !source.isNullOrBlank())
        val dir = Files.createTempDirectory("frameflow-migration-acceptance-").toFile()
        try {
            val snapshot = dir.resolve("snapshot.db")
            DriverManager.getConnection("jdbc:sqlite:${File(requireNotNull(source)).toURI()}?mode=ro").use { db ->
                db.prepareStatement("VACUUM INTO ?").use { it.setString(1, snapshot.absolutePath); it.execute() }
            }
            val before = dir.resolve("before.db")
            snapshot.copyTo(before)
            JdbcLibraryStore(snapshot.absolutePath)
            DriverManager.getConnection("jdbc:sqlite:${snapshot.toURI()}?mode=ro").use { db ->
                db.prepareStatement("ATTACH DATABASE ? AS old").use {
                    it.setString(1, "${before.toURI()}?mode=ro")
                    it.execute()
                }
                db.createStatement().use { s ->
                    val version = s.executeQuery("PRAGMA old.user_version").use { it.next(); it.getInt(1) }
                    assumeTrue("Snapshot comparison covers schema 5 or 6 to 7", version in 5..6)
                    val tables = s.executeQuery("SELECT name FROM old.sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'").use {
                        buildList { while (it.next()) add(it.getString(1)) }
                    }
                    for (table in tables) {
                        val name = "\"" + table.replace("\"", "\"\"") + "\""
                        for ((left, right) in listOf("main" to "old", "old" to "main")) {
                            s.executeQuery("SELECT * FROM $left.$name EXCEPT SELECT * FROM $right.$name LIMIT 1").use {
                                assertFalse(it.next(), "Migration changed existing table rows")
                            }
                        }
                    }
                    assertEquals(7, s.executeQuery("PRAGMA main.user_version").use { it.next(); it.getInt(1) })
                    assertFalse(s.executeQuery("PRAGMA main.foreign_key_check").use { it.next() })
                    assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("snapshot.db.before-v7-") })
                    println("INSTALLED_LIBRARY_MIGRATION schema=$version->7 unchangedTables=${tables.size} foreignKeyErrors=0")
                }
            }
        } finally {
            check(dir.deleteRecursively()) { "Could not clean up migration snapshots" }
        }
    }
}
