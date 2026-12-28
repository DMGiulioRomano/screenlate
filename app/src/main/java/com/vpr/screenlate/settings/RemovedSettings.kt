package com.vpr.screenlate.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import com.vpr.screenlate.core.common.log.Log
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import kotlinx.coroutines.flow.first

/**
 * Deletes what the online translators and AI services stored before the app dropped them, their settings and the API
 * keys (a file encrypted with an Android Keystore key), the switches of the popup's dropped links, and the settings of
 * what used the network.
 */
object RemovedSettings {
    private const val TAG = "RemovedSettings"
    private const val SECRETS_FILE = "ai_secrets.bin"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "screenlate_ai_secrets_v1"

    /** Full names, so that a later setting that starts the same way is never deleted. */
    private val services = setOf(
        "translation_button",
        "translation_anki",
        "translation_services",
        "translation_language",
        "translation_favorites",
        "translation_external_app",
        "ai_profiles",
        "ai_active_profile",
        "ai_external_apps",
        "ai_default_target",
        "ai_answer_language",
        "ai_scenarios",
        "ai_translation_default",
        "ai_anki_auto_translate",
        "ai_anki_timeout_sec",
    )

    private val links = setOf(
        "popup_external_google_images",
        "popup_external_jpdb",
        "popup_external_nadeshiko",
        "popup_external_immersion_kit",
    )

    private val network = setOf(
        "audio_sources_chosen",
        "download_source",
        "offline_mode",
        "update_announce",
        "update_announced_tag",
        "update_last_check",
        "update_pending",
    )

    /** Whether a preference is one of the dropped ones, which older backups still hold. */
    fun contains(name: String): Boolean = name in services || name in links || name in network

    /**
     * [directory] is the app's no-backup directory. The settings go last: while they are there, an interrupted run
     * starts again. An install without any of this is only read.
     */
    suspend fun clear(
        dataStore: DataStore<Preferences>,
        directory: File,
        deleteKey: () -> Unit = ::deleteKeystoreKey,
    ) {
        val files = listOf(File(directory, SECRETS_FILE), File(directory, "$SECRETS_FILE.tmp")).filter { it.exists() }
        val stored = dataStore.data.first().asMap().keys.map { it.name }.filter(::contains)
        if (files.isEmpty() && stored.isEmpty()) return
        files.forEach { if (!it.delete()) Log.w(TAG, "Could not delete ${it.name}") }
        if (files.isNotEmpty() || stored.any { it in services }) tryDeleteKey(deleteKey)
        if (stored.isNotEmpty()) {
            dataStore.edit { prefs -> prefs.asMap().keys.filter { contains(it.name) }.forEach { prefs.remove(it) } }
        }
    }

    private fun tryDeleteKey(deleteKey: () -> Unit) {
        try {
            deleteKey()
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        } catch (e: ProviderException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        } catch (e: IOException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        }
    }

    private fun deleteKeystoreKey() {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }
}
