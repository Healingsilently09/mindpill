package com.mindpill.app.security

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferencesSerializer
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Buffer
import okio.buffer
import okio.source
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Preferences DataStore whose file is AES-256-GCM sealed with the Keystore-wrapped data key. The
 * standard Preferences protobuf is encrypted as a whole, so neither keys nor values can be read
 * from the file. One store per name for the whole process (DataStore requires a single instance).
 */
object SecurePreferences {
    private val stores = ConcurrentHashMap<String, DataStore<Preferences>>()

    fun get(context: Context, name: String): DataStore<Preferences> = stores.getOrPut(name) {
        val app = context.applicationContext
        DataStoreFactory.create(
            serializer = SealedPreferencesSerializer(app, name),
            // A file that can't be decrypted (key lost after a backup restore onto another phone,
            // or tampering) starts again from defaults instead of crashing the app.
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            migrations = listOf(PlaintextPreferencesMigration(app.dataStoreFile("$name.preferences_pb"))),
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob()),
            produceFile = { app.dataStoreFile("$name.sealed_pb") },
        )
    }
}

private class SealedPreferencesSerializer(private val context: Context, name: String) : Serializer<Preferences> {
    private val label = "datastore:$name".toByteArray()
    override val defaultValue: Preferences = emptyPreferences()

    override suspend fun readFrom(input: InputStream): Preferences {
        val sealed = input.readBytes()
        if (sealed.isEmpty()) return emptyPreferences()
        val plain = try {
            KeyVault.open(context, sealed, label)
        } catch (e: TamperedException) {
            throw CorruptionException("Settings could not be decrypted", e)
        }
        return PreferencesSerializer.readFrom(Buffer().write(plain))
    }

    override suspend fun writeTo(t: Preferences, output: OutputStream) {
        val buffer = Buffer()
        PreferencesSerializer.writeTo(t, buffer)
        output.write(KeyVault.seal(context, buffer.readByteArray(), label))
    }
}

/** Moves the settings an older MindPill kept in a plain DataStore file into the sealed one. */
private class PlaintextPreferencesMigration(private val legacy: File) : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean = legacy.exists()

    override suspend fun migrate(currentData: Preferences): Preferences {
        val old = runCatching { legacy.source().buffer().use { PreferencesSerializer.readFrom(it) } }.getOrNull() ?: return currentData
        return old.toMutablePreferences().apply { plusAssign(currentData) }.toPreferences()
    }

    override suspend fun cleanUp() {
        legacy.delete()
    }
}
