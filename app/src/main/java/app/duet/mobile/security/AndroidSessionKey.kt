package app.duet.mobile.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.duet.mobile.core.Source
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

internal class AndroidSessionKey(service: Source) : SessionKey {
    private val alias = "duet.session.v1.${service.name}"
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    override fun get(create: Boolean): SecretKey {
        val existing = store().getKey(alias, null)
        if (existing != null) return existing as SecretKey
        check(create)
        val spec = KeyGenParameterSpec.Builder(
            alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    override fun delete() {
        val keys = store()
        if (keys.containsAlias(alias)) keys.deleteEntry(alias)
        check(!keys.containsAlias(alias))
    }
}
