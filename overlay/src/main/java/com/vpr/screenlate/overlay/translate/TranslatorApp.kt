package com.vpr.screenlate.overlay.translate

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import android.os.PatternMatcher
import androidx.core.content.ContextCompat
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn

/** Whether Offline Translator is on the phone, and whether it is the real one. */
enum class TranslatorAppState {
    /** Not installed, or turned off in the phone's settings. */
    MISSING,

    /** An app with its package name, signed by somebody else: it must not get any sentence. */
    UNTRUSTED,

    TRUSTED,
}

/** The Offline Translator app on this phone (https://github.com/DavidVentura/offline-translator). */
interface TranslatorApp {
    /** The state now. Asks the system, so not on the main thread. */
    fun state(): TranslatorAppState

    /** The state, again each time the app is installed, updated, turned off or removed. */
    val states: Flow<TranslatorAppState>

    companion object {
        const val PACKAGE = "dev.davidv.translator"

        /** SHA-256 of the certificate its author signs it with, the one F-Droid accepts for this package. */
        const val CERTIFICATE = "2b3806e745d809018a51be58d0635ffc74cc9733439407ab1ed0424a4db3e1fb"

        /** What an installed app with [PACKAGE] is, from the certificates it is signed with now. */
        internal fun stateOf(certificates: List<ByteArray>, known: String = CERTIFICATE): TranslatorAppState =
            if (certificates.size == 1 && sha256(certificates.single()) == known) {
                TranslatorAppState.TRUSTED
            } else {
                TranslatorAppState.UNTRUSTED
            }

        private fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

@Singleton
internal class InstalledTranslatorApp @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : TranslatorApp {
    override fun state(): TranslatorAppState = try {
        val installed = context.packageManager.getApplicationInfo(TranslatorApp.PACKAGE, 0)
        if (installed.enabled) TranslatorApp.stateOf(certificates()) else TranslatorAppState.MISSING
    } catch (_: PackageManager.NameNotFoundException) {
        TranslatorAppState.MISSING
    } catch (e: RuntimeException) {
        // The system could not answer: without a checked signature nothing may be sent.
        Log.w(TAG, "The translator's signature could not be read", e.redacted())
        TranslatorAppState.UNTRUSTED
    }

    /**
     * Every certificate the app is signed with now. Before Android 9 the old list is the only one: it is safe because
     * [TranslatorApp.stateOf] looks at all of it instead of at the first certificate it knows.
     */
    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private fun certificates(): List<ByteArray> {
        val packages = context.packageManager
        val signatures: Array<Signature>? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            packages.getPackageInfo(TranslatorApp.PACKAGE, PackageManager.GET_SIGNING_CERTIFICATES)
                .signingInfo?.apkContentsSigners
        } else {
            packages.getPackageInfo(TranslatorApp.PACKAGE, PackageManager.GET_SIGNATURES).signatures
        }
        return signatures.orEmpty().map { it.toByteArray() }
    }

    override val states: Flow<TranslatorAppState> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                trySend(Unit)
            }
        }
        val changes = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
            addDataSchemeSpecificPart(TranslatorApp.PACKAGE, PatternMatcher.PATTERN_LITERAL)
        }
        ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
        // After registering, so that no change falls between the two.
        trySend(Unit)
        awaitClose { context.unregisterReceiver(receiver) }
    }
        .conflate()
        .map { state() }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)
        .shareIn(
            CoroutineScope(SupervisorJob() + Dispatchers.Default),
            // Without a listener the last state is forgotten: it may be old by the time somebody asks again.
            SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            replay = 1,
        )

    private companion object {
        const val TAG = "TranslatorApp"
    }
}
