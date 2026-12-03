package com.starucation.app.platform

import android.content.Context
import com.google.crypto.tink.Aead
import com.google.crypto.tink.KeyTemplates
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.integration.android.AndroidKeysetManager
import com.starucation.core.demo.DemoProgressStore
import com.starucation.core.session.TokenStore
import java.io.File
import java.security.GeneralSecurityException
import kotlin.io.encoding.Base64

/**
 * Encrypted key-value storage. Values are sealed with an AES-256-GCM key that is itself
 * wrapped by an Android Keystore key, so nothing readable is ever written to disk.
 * Each entry is bound to its name (associated data), so entries cannot be swapped.
 * Not backed up (see data_extraction_rules.xml).
 */
class SecureStore(context: Context, private val fileName: String) {
    private val dir = File(context.noBackupFilesDir, "secure").apply { mkdirs() }
    private val aead: Aead

    init {
        AeadConfig.register()
        aead = AndroidKeysetManager.Builder()
            .withSharedPref(context, "star_keyset_$fileName", "star_keyset_prefs")
            .withKeyTemplate(KeyTemplates.get("AES256_GCM"))
            .withMasterKeyUri("android-keystore://star_master_$fileName")
            .build()
            .keysetHandle
            .getPrimitive(Aead::class.java)
    }

    private fun file(name: String) = File(dir, "$fileName-" + com.starucation.core.session.stableHash(name))

    fun read(name: String): String? {
        val f = file(name)
        if (!f.exists()) return null
        return try {
            aead.decrypt(f.readBytes(), name.toByteArray()).decodeToString()
        } catch (e: GeneralSecurityException) {
            f.delete(); null
        }
    }

    fun write(name: String, value: String) {
        val tmp = File(dir, file(name).name + ".tmp")
        tmp.writeBytes(aead.encrypt(value.toByteArray(), name.toByteArray()))
        if (!tmp.renameTo(file(name))) { tmp.delete(); error("could not save") }
    }

    fun delete(name: String) { file(name).delete() }

    /** Removes every entry of this store (sign-out of the last school, Reset demo). */
    fun clear() {
        dir.listFiles()?.filter { it.name.startsWith("$fileName-") }?.forEach { it.delete() }
    }
}

class KeystoreTokenStore(private val store: SecureStore) : TokenStore {
    override fun read(schoolKey: String) = store.read("token:$schoolKey")
    override fun write(schoolKey: String, token: String) = store.write("token:$schoolKey", token)
    override fun delete(schoolKey: String) = store.delete("token:$schoolKey")
}

class EncryptedDemoProgressStore(private val store: SecureStore) : DemoProgressStore {
    override fun load() = store.read("demo-progress")
    override fun save(json: String) = store.write("demo-progress", json)
    override fun clear() = store.delete("demo-progress")
}

@OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
fun parsePinnedKeys(config: String): Map<String, ByteArray> =
    config.split(',').map { it.trim() }.filter { it.isNotEmpty() }.associate { entry ->
        val id = entry.substringBefore(':')
        id to Base64.decode(entry.substringAfter(':'))
    }
