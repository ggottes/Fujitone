package app.fujitone.playback

import android.content.SharedPreferences
import app.fujitone.data.model.QueueTier
import app.fujitone.data.model.Song
import app.fujitone.data.settings.AppSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class QueueShufflePersistenceTest {

    private lateinit var prefs: FakeSharedPreferences
    private var previousAppPrefs: SharedPreferences? = null
    private var previousShuffle = false

    @Before
    fun setUp() {
        previousShuffle = AppSettings.shuffleEnabled.value
        val field = AppSettings::class.java.getDeclaredField("prefs")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        previousAppPrefs = field.get(AppSettings) as SharedPreferences?
        field.set(AppSettings, FakeSharedPreferences())
        prefs = FakeSharedPreferences()
        QueueShuffle.initForTesting(prefs)
        QueueShuffle.setEnabled(false)
        QueueShuffle.canonicalContext = emptyList()
    }

    @After
    fun tearDown() {
        val field = AppSettings::class.java.getDeclaredField("prefs")
        field.isAccessible = true
        field.set(AppSettings, previousAppPrefs)
        AppSettings.shuffleEnabled.value = previousShuffle
    }

    private fun song(id: String, tier: QueueTier) = Song(
        videoId = id,
        title = id,
        artist = "Artist",
        thumbnailUrl = null,
        queueTier = tier,
        queueEntryId = "entry-$id",
    )

    @Test
    fun `pre-shuffle order survives a process restart`() {
        val songs = listOf(
            song("a", QueueTier.CONTEXT),
            song("b", QueueTier.CONTEXT),
            song("c", QueueTier.CONTEXT),
            song("u", QueueTier.USER_QUEUE),
        )
        val expected = songs.map { "${it.queueEntryId}_${it.queueTier.name}" }
        QueueShuffle.startingOrder(songs, 0)
        assertEquals(expected, QueueShuffle.originalOrder)

        // Re-reading the same store is what a fresh process does at startup.
        QueueShuffle.initForTesting(prefs)
        assertEquals(expected, QueueShuffle.originalOrder)
        assertTrue(prefs.contains("original"))

        // Turning shuffle off clears the saved order as well as the memory.
        QueueShuffle.disableForNextQueue()
        assertTrue(QueueShuffle.originalOrder.isEmpty())
        QueueShuffle.initForTesting(prefs)
        assertTrue(QueueShuffle.originalOrder.isEmpty())
    }

    @Test
    fun `starting a shuffled queue replaces the stored order`() {
        val first = listOf(song("a", QueueTier.CONTEXT), song("b", QueueTier.CONTEXT))
        QueueShuffle.startingOrder(first, 0)
        val second = listOf(
            song("x", QueueTier.AUTOPLAY),
            song("y", QueueTier.AUTOPLAY),
        )
        QueueShuffle.startingOrder(second, 1)
        val expected = second.map { "${it.queueEntryId}_${it.queueTier.name}" }
        QueueShuffle.initForTesting(prefs)
        assertEquals(expected, QueueShuffle.originalOrder)
    }
}

private class FakeSharedPreferences : SharedPreferences {
    private val data = mutableMapOf<String, Any?>()

    override fun getAll(): Map<String, *> = HashMap(data)
    override fun getString(key: String?, defValue: String?): String? =
        data[key] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: Set<String>?): Set<String>? =
        data[key] as? Set<String> ?: defValues

    override fun getInt(key: String?, defValue: Int): Int =
        (data[key] as? Number)?.toInt() ?: defValue

    override fun getLong(key: String?, defValue: Long): Long =
        (data[key] as? Number)?.toLong() ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float =
        (data[key] as? Number)?.toFloat() ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        data[key] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = data.containsKey(key)

    override fun edit(): SharedPreferences.Editor = FakeEditor(this)

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {}

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) {}

    private class FakeEditor(private val prefs: FakeSharedPreferences) : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clearAll = false

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putStringSet(key: String?, values: Set<String>?): SharedPreferences.Editor {
            if (key != null) pending[key] = values
            return this
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor {
            if (key != null) pending[key] = value
            return this
        }

        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) removed.add(key)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            clearAll = true
            return this
        }

        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clearAll) {
                prefs.data.clear()
            }
            for (key in removed) {
                prefs.data.remove(key)
            }
            prefs.data.putAll(pending)
        }
    }
}
