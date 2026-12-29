package com.vpr.screenlate.overlay.translate

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import com.vpr.screenlate.core.common.log.Log
import com.vpr.screenlate.core.common.redacted
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.davidv.translator.ITranslationService
import javax.inject.Inject

/** Connects to Offline Translator's service; a seam for tests. */
internal interface TranslatorConnector {
    /** Asks for a connection and tells [listener], on any thread, how it goes; null when the system refuses it. */
    fun connect(listener: Listener): Connection?

    interface Listener {
        fun onConnected(service: ITranslationService)

        /** The service died, or there is none. Its answers no longer come. */
        fun onLost()
    }

    fun interface Connection {
        fun close()
    }
}

/** Binds to the service of [TranslatorApp.PACKAGE] and of no other app. */
internal class ServiceTranslatorConnector @Inject constructor(
    @param:ApplicationContext private val context: Context,
) : TranslatorConnector {
    override fun connect(listener: TranslatorConnector.Listener): TranslatorConnector.Connection? {
        val events = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder?) {
                val service = binder?.let(ITranslationService.Stub::asInterface)
                if (service != null) listener.onConnected(service) else listener.onLost()
            }

            override fun onServiceDisconnected(name: ComponentName) = listener.onLost()

            override fun onBindingDied(name: ComponentName) = listener.onLost()

            override fun onNullBinding(name: ComponentName) = listener.onLost()
        }
        val service = Intent(ACTION).setPackage(TranslatorApp.PACKAGE)
        val accepted = try {
            context.bindService(service, events, Context.BIND_AUTO_CREATE)
        } catch (e: SecurityException) {
            Log.w(TAG, "The system refused the connection", e.redacted())
            false
        }
        if (accepted) return TranslatorConnector.Connection { unbind(events) }
        // A refused connection is still registered until it is given back.
        unbind(events)
        return null
    }

    private fun unbind(events: ServiceConnection) {
        try {
            context.unbindService(events)
        } catch (_: IllegalArgumentException) {
            // It was never registered.
        }
    }

    private companion object {
        const val ACTION = "dev.davidv.translator.ITranslationService"
        const val TAG = "TranslatorConnector"
    }
}
