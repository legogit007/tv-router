package io.github.legogit007.tvrouter

import android.content.SharedPreferences
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * The settings files: what the last SharedPreferences release stored must
 * come over whole, and what is written must read back after a restart.
 */
class SettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()

    @After fun closeAll() = runBlocking { scopes.forEach { it.coroutineContext[Job]!!.cancelAndJoin() } }

    /** Opens [name] the way Settings does, migrating from [old] when given. */
    private fun open(
        name: String,
        old: SharedPreferences? = null,
        onCorrupt: () -> Unit = {},
        onLoadFailed: (Exception) -> Unit = {}
    ): SettingsFile {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        return SettingsFile.create(
            file = file(name),
            migrations = listOfNotNull(old?.let { p -> SharedPreferencesMigration({ p }) }),
            scope = scope,
            onCorrupt = onCorrupt,
            onLoadFailed = onLoadFailed
        )
    }

    private fun file(name: String) = File(tmp.root, "datastore/$name.preferences_pb")

    /** Ends every open instance, as a process restart would. */
    private fun restart() = closeAll().also { scopes.clear() }

    /** Every key each file held in the last SharedPreferences release, with its type. */
    private val lastRelease = mapOf(
        AdJump.FILE to mapOf("on" to false),
        Blocking.FILE to mapOf(
            "on" to false,
            "finder" to true,
            "listsVersion" to 55,
            "autoUpdate" to true,
            "autoUpdateOk" to 1_765_000_000_000L,
            "autoUpdateTry" to 1_765_000_100_000L,
            "level:com.example.routed" to Blocking.Level.ADS.code,
            "homeLevel:com.example.home" to Blocking.Level.TRACKERS.code,
            "pause:com.example.paused" to 1_765_000_200_000L
        ),
        LocationCheck.FILE to mapOf("on" to true, "proxycheck_key" to "abc-123"),
        AppCatalog.FILE to mapOf("show_all" to true),
        Updater.FILE to mapOf("daily" to true, "checkedOk" to 1_765_000_300_000L, "checkedTry" to 1_765_000_400_000L)
    )

    /** Reads every setting through the app's own keys, keyed by the names above. */
    private fun readAll(files: Map<String, SettingsFile>): Map<String, Map<String, Any?>> {
        val b = files.getValue(Blocking.FILE)
        val l = files.getValue(LocationCheck.FILE)
        val u = files.getValue(Updater.FILE)
        return mapOf(
            AdJump.FILE to mapOf("on" to files.getValue(AdJump.FILE)[AdJump.KEY_ON]),
            Blocking.FILE to mapOf(
                "on" to b[Blocking.KEY_ON],
                "finder" to b[Blocking.KEY_FINDER],
                "listsVersion" to b[Blocking.KEY_VERSION],
                "autoUpdate" to b[Blocking.KEY_AUTO],
                "autoUpdateOk" to b[Blocking.KEY_AUTO_OK],
                "autoUpdateTry" to b[Blocking.KEY_AUTO_TRY],
                "level:com.example.routed" to b[Blocking.levelKey("com.example.routed")],
                "homeLevel:com.example.home" to b[Blocking.homeLevelKey("com.example.home")],
                "pause:com.example.paused" to b[Blocking.pauseKey("com.example.paused")]
            ),
            LocationCheck.FILE to mapOf("on" to l[LocationCheck.KEY_ON], "proxycheck_key" to l[LocationCheck.KEY_PROXYCHECK]),
            AppCatalog.FILE to mapOf("show_all" to files.getValue(AppCatalog.FILE)[AppCatalog.KEY_SHOW_ALL]),
            Updater.FILE to mapOf("daily" to u[Updater.KEY_DAILY], "checkedOk" to u[Updater.KEY_OK], "checkedTry" to u[Updater.KEY_TRY])
        )
    }

    @Test fun migrationBringsOverEveryKeyWithItsType() {
        val old = lastRelease.mapValues { FakePrefs(it.value) }
        val files = old.mapValues { (name, p) -> open(name, p) }
        assertEquals(lastRelease, readAll(files))
        // Every key's file holds no more than the old one did.
        for ((name, f) in files) assertEquals(name, lastRelease.getValue(name).keys, f.current().asMap().keys.map { it.name }.toSet())
        // The old files are emptied once copied (the context version then deletes them).
        for ((name, p) in old) assertTrue(name, p.all.isEmpty())
    }

    @Test fun migratedSettingsSurviveARestart() {
        lastRelease.forEach { (name, values) -> open(name, FakePrefs(values)).current() }
        restart()
        // After the restart the old files are empty: everything comes from DataStore.
        val files = lastRelease.keys.associateWith { open(it, FakePrefs(emptyMap())) }
        assertEquals(lastRelease, readAll(files))
    }

    @Test fun freshInstallHasNoValuesSoDefaultsApply() {
        val f = open(AdJump.FILE, FakePrefs(emptyMap()))
        assertNull(f[AdJump.KEY_ON])
        assertTrue(f.current().asMap().isEmpty())
    }

    @Test fun writesReadBackAtOnceAndAfterARestart() {
        val f = open(LocationCheck.FILE)
        f.edit { it[LocationCheck.KEY_ON] = true }
        f.edit { it[LocationCheck.KEY_PROXYCHECK] = "key-1" }
        assertEquals(true, f[LocationCheck.KEY_ON])
        assertEquals("key-1", f[LocationCheck.KEY_PROXYCHECK])
        f.edit { it.remove(LocationCheck.KEY_PROXYCHECK) }
        restart()
        val again = open(LocationCheck.FILE)
        assertEquals(true, again[LocationCheck.KEY_ON])
        assertNull(again[LocationCheck.KEY_PROXYCHECK])
    }

    @Test fun aValueAlreadyInDataStoreIsNotOverwrittenByTheOldFile() {
        open(AdJump.FILE).edit { it[AdJump.KEY_ON] = true }
        restart()
        // An old file that somehow came back (a downgrade and upgrade) loses to what's stored.
        assertEquals(true, open(AdJump.FILE, FakePrefs(mapOf("on" to false)))[AdJump.KEY_ON])
    }

    @Test fun aDamagedFileStartsAgainFromTheDefaults() {
        file(Blocking.FILE).apply { parentFile!!.mkdirs() }.writeBytes(byteArrayOf(0x7f, 0x01, 0x02, 0x03))
        var reported = false
        val f = open(Blocking.FILE, onCorrupt = { reported = true })
        assertNull(f[Blocking.KEY_ON])
        assertTrue(reported)
        f.edit { it[Blocking.KEY_ON] = false }
        assertEquals(false, f[Blocking.KEY_ON])
    }

    @Test fun aFileThatCantOpenServesDefaultsAndTriesAgain() {
        // The old file can't be emptied, so the migration fails and DataStore throws.
        val old = FakePrefs(mapOf("on" to false), commits = false)
        var failures = 0
        val f = open(AdJump.FILE, old, onLoadFailed = { failures++ })
        assertNull(f[AdJump.KEY_ON])
        assertEquals(1, failures)
        old.commits = true
        assertEquals("the next read opens it", false, f[AdJump.KEY_ON])
    }

    @Test fun blockLevelsGoToABackupAndComeBack() {
        val p = mutablePreferencesOf()
        p[Blocking.KEY_ON] = true
        p[Blocking.levelKey("a.routed")] = Blocking.Level.ADS.code
        p[Blocking.homeLevelKey("b.home")] = Blocking.Level.OFF.code
        p[Blocking.pauseKey("a.routed")] = 1L
        val (levels, home) = Blocking.levelsIn(p)
        assertEquals(mapOf("a.routed" to 2), levels)
        assertEquals(mapOf("b.home" to 0), home)

        Blocking.replaceLevels(p, mapOf("c.new" to 1, "d.bad" to 9), mapOf("e.home" to 2))
        assertEquals(mapOf("c.new" to 1) to mapOf("e.home" to 2), Blocking.levelsIn(p))
        assertNull("a restore ends every pause", p[Blocking.pauseKey("a.routed")])
        assertEquals("other settings stay", true, p[Blocking.KEY_ON])
    }

    @Test fun levelsIgnoreAKeyOfAnotherType() {
        val p = mutablePreferencesOf()
        p[stringPreferencesKey("level:x")] = "2"
        assertTrue(Blocking.levelsIn(p).first.isEmpty())
    }

    /** SharedPreferences in memory, holding what a release wrote. */
    private class FakePrefs(initial: Map<String, Any>, var commits: Boolean = true) : SharedPreferences {
        private val map = initial.toMutableMap()

        override fun getAll(): Map<String, *> = map.toMap()
        override fun getString(key: String, defValue: String?) = map[key] as String? ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?) = map[key] as Set<String>? ?: defValues
        override fun getInt(key: String, defValue: Int) = map[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as Boolean? ?: defValue
        override fun contains(key: String) = key in map
        override fun edit(): SharedPreferences.Editor = Editor()
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val puts = mutableMapOf<String, Any>()
            private val removes = mutableSetOf<String>()
            private var clear = false

            override fun putString(key: String, value: String?) = put(key, value)
            override fun putStringSet(key: String, values: Set<String>?) = put(key, values)
            override fun putInt(key: String, value: Int) = apply { puts[key] = value }
            override fun putLong(key: String, value: Long) = apply { puts[key] = value }
            override fun putFloat(key: String, value: Float) = apply { puts[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { puts[key] = value }
            override fun remove(key: String) = apply { removes += key }
            override fun clear() = apply { clear = true }

            /** SharedPreferences: putting null removes the key. */
            private fun put(key: String, value: Any?) = apply {
                if (value == null) {
                    removes += key
                } else {
                    puts[key] = value
                }
            }

            override fun commit(): Boolean {
                if (!commits) return false
                if (clear) map.clear()
                map -= removes
                map += puts
                return true
            }
            override fun apply() {
                commit()
            }
        }
    }
}
