package com.vpr.screenlate.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.KeyStoreException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RemovedSettingsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val theme = stringPreferencesKey("theme_mode")
    private val keysFile get() = File(folder.root, "ai_secrets.bin")
    private var keystoreCalls = 0

    @Test
    fun `an upgrade loses the settings and API keys of the removed services and nothing else`() = runTest {
        val store = MemoryStore(
            mutablePreferencesOf(
                theme to "DARK",
                booleanPreferencesKey("translation_button") to true,
                stringPreferencesKey("translation_services") to "[]",
                stringPreferencesKey("ai_profiles") to "[]",
            ),
        )
        keysFile.writeText("encrypted")
        File(folder.root, "ai_secrets.bin.tmp").writeText("encrypted")
        val other = File(folder.root, "other.bin").apply { writeText("kept") }

        clear(store)

        assertThat(store.stored.value.asMap()).containsExactly(theme, "DARK")
        assertThat(folder.root.listFiles()).asList().containsExactly(other)
        assertThat(keystoreCalls).isEqualTo(1)
    }

    @Test
    fun `an upgrade loses the switches of the removed popup links without opening the Keystore`() = runTest {
        val size = intPreferencesKey("popup_font_size")
        val store = MemoryStore(
            mutablePreferencesOf(
                size to 18,
                booleanPreferencesKey("popup_external_google_images") to true,
                booleanPreferencesKey("popup_external_jpdb") to true,
                booleanPreferencesKey("popup_external_nadeshiko") to false,
                booleanPreferencesKey("popup_external_immersion_kit") to true,
            ),
        )
        clear(store)
        assertThat(store.stored.value.asMap()).containsExactly(size, 18)
        assertThat(keystoreCalls).isEqualTo(0)
    }

    @Test
    fun `an upgrade loses the settings of what used the network without opening the Keystore`() = runTest {
        val store = MemoryStore(
            mutablePreferencesOf(
                theme to "DARK",
                booleanPreferencesKey("update_announce") to false,
                stringPreferencesKey("update_announced_tag") to "v1.2.0",
                longPreferencesKey("update_last_check") to 5L,
                stringPreferencesKey("update_pending") to "{}",
                booleanPreferencesKey("audio_sources_chosen") to true,
                booleanPreferencesKey("offline_mode") to true,
                stringPreferencesKey("download_source") to "SCREENLATE_FIRST",
            ),
        )
        clear(store)
        assertThat(store.stored.value.asMap()).containsExactly(theme, "DARK")
        assertThat(keystoreCalls).isEqualTo(0)
    }

    @Test
    fun `an install without them is not written and does not open the Keystore`() = runTest {
        val store = MemoryStore(mutablePreferencesOf(theme to "DARK"))
        clear(store)
        assertThat(store.writes).isEqualTo(0)
        assertThat(keystoreCalls).isEqualTo(0)
    }

    @Test
    fun `API keys left without settings go too`() = runTest {
        val store = MemoryStore(mutablePreferencesOf(theme to "DARK"))
        keysFile.writeText("encrypted")
        clear(store)
        assertThat(keysFile.exists()).isFalse()
        assertThat(keystoreCalls).isEqualTo(1)
    }

    @Test
    fun `a broken Keystore does not keep the settings`() = runTest {
        val store = MemoryStore(mutablePreferencesOf(stringPreferencesKey("ai_profiles") to "[]"))
        RemovedSettings.clear(store, folder.root) { throw KeyStoreException() }
        assertThat(store.stored.value.asMap()).isEmpty()
    }

    private suspend fun clear(store: MemoryStore) = RemovedSettings.clear(store, folder.root) { keystoreCalls++ }

    private class MemoryStore(initial: Preferences) : DataStore<Preferences> {
        val stored = MutableStateFlow(initial)
        var writes = 0
        override val data: Flow<Preferences> = stored
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            writes++
            return transform(stored.value).also { stored.value = it }
        }
    }
}
