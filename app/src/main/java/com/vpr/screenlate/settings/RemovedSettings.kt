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
 * Deletes what the online translators and AI services stored before the app dropped them: their settings and the API
 * keys, a file encrypted with an Android Keystore key.
 */
object RemovedSettings {
    private const val TAG = "RemovedSettings"
    private const val SECRETS_FILE = "ai_secrets.bin"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "screenlate_ai_secrets_v1"

    /** Full names, so that a later setting that starts the same way is never deleted. */
    private val names = setOf(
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
        val stored = dataStore.data.first().asMap().keys.any { it.name in names }
        if (files.isEmpty() && !stored) return
        files.forEach { if (!it.delete()) Log.w(TAG, "Could not delete ${it.name}") }
        try {
            deleteKey()
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        } catch (e: ProviderException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        } catch (e: IOException) {
            Log.w(TAG, "Deleting the Keystore key failed: ${e.javaClass.simpleName}")
        }
        if (stored) {
            dataStore.edit { prefs -> prefs.asMap().keys.filter { it.name in names }.forEach { prefs.remove(it) } }
        }
    }

    private fun deleteKeystoreKey() {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) keyStore.deleteEntry(KEY_ALIAS)
    }
}
