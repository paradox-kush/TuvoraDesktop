package com.nuvio.app.features.iptv.content

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.nuvio.app.features.iptv.desktopDatabasePath
import java.nio.file.Files
import java.nio.file.Paths

internal actual object IptvContentDbDriver {

    private const val FILE_NAME = "iptv_content.db"

    /** SQLite's companion files: whatever a crashed or torn session left beside the database goes with it. */
    private val SIDE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")

    /** Unit tests install a bundled in-memory driver here (mobile's android-actual idiom). */
    internal var openForTests: (() -> SQLiteConnection)? = null

    /** Unit tests observe the reset here. While [openForTests] is set the real file is never touched. */
    internal var deleteForTests: (() -> Unit)? = null

    /** Unit tests may replace the in-memory fallback here. */
    internal var openInMemoryForTests: (() -> SQLiteConnection)? = null

    actual fun openConnection(): SQLiteConnection =
        openForTests?.invoke()
            ?: BundledSQLiteDriver().open(desktopDatabasePath(FILE_NAME))

    actual fun deleteDatabaseFiles() {
        deleteForTests?.let { it(); return }
        if (openForTests != null) return
        runCatching {
            val db = Paths.get(desktopDatabasePath(FILE_NAME))
            for (suffix in SIDE_SUFFIXES) {
                runCatching { Files.deleteIfExists(db.resolveSibling(db.fileName.toString() + suffix)) }
            }
        }
    }

    actual fun openInMemory(): SQLiteConnection =
        openInMemoryForTests?.invoke() ?: BundledSQLiteDriver().open(":memory:")
}
