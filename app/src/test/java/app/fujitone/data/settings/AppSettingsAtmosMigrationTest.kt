package app.fujitone.data.settings

import android.content.SharedPreferences
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The old `dolby_atmos` boolean and the new [AtmosMode] must not drift apart:
 * an installation or backup written before the mode existed keeps hearing the
 * same rendering, and a newer build writes both keys so an older one still
 * reads what it knows.
 */
class AppSettingsAtmosMigrationTest {

    private lateinit var fake: FakePrefs
    private var previousPrefs: SharedPreferences? = null
    private var previousAtmosMode = AppSettings.atmosMode.value
    private var previousDolbyAtmos = AppSettings.dolbyAtmos.value

    @Before
    fun setUp() {
        val field = AppSettings::class.java.getDeclaredField("prefs")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val holder = field.get(AppSettings) as SharedPreferences?
        previousPrefs = holder
        fake = FakePrefs()
        field.set(AppSettings, fake)
    }

    @After
    fun tearDown() {
        val field = AppSettings::class.java.getDeclaredField("prefs")
        field.isAccessible = true
        field.set(AppSettings, previousPrefs)
        AppSettings.atmosMode.value = previousAtmosMode
        AppSettings.dolbyAtmos.value = previousDolbyAtmos
    }

    @Test
    fun legacyDolbyAtmosTrueBecomesHeadphones() {
        fake.values["dolby_atmos"] = true
        AppSettings.migrateAtmosMode()
        assertEquals(AtmosMode.HEADPHONES.name, fake.values["atmos_mode"])
    }

    @Test
    fun legacyDolbyAtmosFalseBecomesOff() {
        fake.values["dolby_atmos"] = false
        AppSettings.migrateAtmosMode()
        assertEquals(AtmosMode.OFF.name, fake.values["atmos_mode"])
    }

    @Test
    fun missingLegacyKeyKeepsTheOldDefaultOn() {
        AppSettings.migrateAtmosMode()
        assertEquals(AtmosMode.HEADPHONES.name, fake.values["atmos_mode"])
    }

    @Test
    fun existingAtmosModeIsNeverOverwritten() {
        fake.values["atmos_mode"] = AtmosMode.SPEAKERS.name
        fake.values["dolby_atmos"] = false
        AppSettings.migrateAtmosMode()
        assertEquals(AtmosMode.SPEAKERS.name, fake.values["atmos_mode"])
    }

    @Test
    fun setAtmosModeKeepsLegacyBooleanInSync() {
        AppSettings.setAtmosMode(AtmosMode.HEADPHONES)
        assertEquals("HEADPHONES", fake.values["atmos_mode"])
        assertEquals(true, fake.values["dolby_atmos"])
        assertEquals(AtmosMode.HEADPHONES, AppSettings.atmosMode.value)
        assertTrue(AppSettings.dolbyAtmos.value)

        AppSettings.setAtmosMode(AtmosMode.DOLBY_ATMOS)
        assertEquals("DOLBY_ATMOS", fake.values["atmos_mode"])
        assertEquals(true, fake.values["dolby_atmos"])
        assertEquals(AtmosMode.DOLBY_ATMOS, AppSettings.atmosMode.value)

        AppSettings.setAtmosMode(AtmosMode.OFF)
        assertEquals("OFF", fake.values["atmos_mode"])
        assertEquals(false, fake.values["dolby_atmos"])
        assertEquals(AtmosMode.OFF, AppSettings.atmosMode.value)
        assertFalse(AppSettings.dolbyAtmos.value)
    }

    @Test
    fun setDolbyAtmosMapsBooleanOntoMode() {
        AppSettings.setAtmosMode(AtmosMode.SPEAKERS)
        AppSettings.setDolbyAtmos(true)
        assertEquals(AtmosMode.SPEAKERS, AppSettings.atmosMode.value)

        AppSettings.setDolbyAtmos(false)
        assertEquals(AtmosMode.OFF, AppSettings.atmosMode.value)
        assertEquals(false, fake.values["dolby_atmos"])

        AppSettings.setDolbyAtmos(true)
        assertEquals(AtmosMode.HEADPHONES, AppSettings.atmosMode.value)
        assertEquals(true, fake.values["dolby_atmos"])
    }

    private class FakePrefs : SharedPreferences {
        val values = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()

        override fun getString(key: String, defValue: String?): String? =
            (values[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
            (values[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String, defValue: Int): Int =
            (values[key] as? Int) ?: defValue

        override fun getLong(key: String, defValue: Long): Long =
            (values[key] as? Long) ?: defValue

        override fun getFloat(key: String, defValue: Float): Float =
            (values[key] as? Float) ?: defValue

        override fun getBoolean(key: String, defValue: Boolean): Boolean =
            (values[key] as? Boolean) ?: defValue

        override fun contains(key: String): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = Editor()

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener,
        ) = Unit

        private inner class Editor : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor {
                pending[key] = values
                return this
            }

            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putFloat(key: String, value: Float): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor {
                pending[key] = value
                return this
            }

            override fun remove(key: String): SharedPreferences.Editor {
                pending[key] = null
                return this
            }

            override fun clear(): SharedPreferences.Editor {
                clear = true
                return this
            }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clear) values.clear()
                pending.forEach { (key, value) ->
                    if (value == null) values.remove(key) else values[key] = value
                }
            }
        }
    }
}
