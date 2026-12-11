package io.github.legogit007.tvrouter

import android.content.Context
import androidx.annotation.WorkerThread
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/**
 * The app's switches and small state (ad jump, blocking, location check,
 * "Show all apps", updates): one Preferences DataStore file per area, under
 * files/datastore, which data_extraction_rules.xml keeps out of every backup
 * like the rest of the app's storage.
 *
 * Each file is opened once for the whole process: two DataStore instances on
 * one file break each other. Only the main process opens them; the ":guard"
 * process reads none of them (AutoStart keeps its flags in plain files), so
 * the single-process DataStore is the right one.
 *
 * The first time a file is opened it takes over the SharedPreferences file of
 * the same name that earlier releases wrote, with every key and type as it
 * was, and that old file is deleted once it has been copied. Nothing to do
 * for the user: settings survive the upgrade.
 */
internal object Settings {
    private val files = ConcurrentHashMap<String, SettingsFile>()

    /** The settings file [name] (also the old SharedPreferences name). */
    fun file(ctx: Context, name: String): SettingsFile = files.computeIfAbsent(name) {
        val app = ctx.applicationContext
        SettingsFile.create(
            file = app.preferencesDataStoreFile(name),
            migrations = listOf(SharedPreferencesMigration(app, name)),
            onCorrupt = { RoutingState.log("Settings file $name couldn't be read; its settings are back to their defaults.") },
            onLoadFailed = { e ->
                RoutingState.log("Settings file $name couldn't be opened (${e.message}); using defaults for now.")
            }
        )
    }
}

/**
 * One settings file with synchronous access, because every reader is
 * synchronous: the VPN service and its threads, ad jump's media callbacks and
 * the screen's state builder. The first read loads the file (running the
 * migration), as the first SharedPreferences read did; later reads are served
 * from memory. This instance is the file's only writer, so what it last wrote
 * is what the file holds.
 */
internal class SettingsFile(private val store: DataStore<Preferences>, private val onLoadFailed: (Exception) -> Unit = {}) {
    private val lock = Any()

    @Volatile private var cached: Preferences? = null

    /**
     * Every value as stored now. If the file can't be opened (the migration
     * couldn't finish, storage failing), the defaults are served and the next
     * read tries again: a SharedPreferences read never threw, and callers
     * such as ad jump's callbacks and the VPN service rely on that.
     */
    fun current(): Preferences = cached ?: synchronized(lock) {
        cached ?: try {
            runBlocking { store.data.first() }.also { cached = it }
        } catch (e: IOException) {
            onLoadFailed(e)
            emptyPreferences()
        }
    }

    operator fun <T> get(key: Preferences.Key<T>): T? = current()[key]

    /**
     * Changes values and returns once they are on disk (unlike
     * SharedPreferences.apply), so a later read, here or after a crash, sees
     * them. Waits for storage: never on the main thread.
     */
    @WorkerThread
    fun edit(change: (MutablePreferences) -> Unit) {
        synchronized(lock) {
            cached = runBlocking { store.edit(change) }
        }
    }

    companion object {
        fun create(
            file: File,
            migrations: List<DataMigration<Preferences>>,
            scope: CoroutineScope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            onCorrupt: () -> Unit = {},
            onLoadFailed: (Exception) -> Unit = {}
        ): SettingsFile = SettingsFile(
            PreferenceDataStoreFactory.create(
                // A damaged file starts again from the defaults, as a damaged
                // SharedPreferences file did, rather than failing every read
                // and with it routing.
                corruptionHandler = ReplaceFileCorruptionHandler {
                    onCorrupt()
                    emptyPreferences()
                },
                migrations = migrations,
                scope = scope,
                produceFile = { file }
            ),
            onLoadFailed
        )
    }
}
