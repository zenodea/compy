package dev.compy.system

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import dev.compy.rex.SshKeyPair
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Compy's own SSH key, the one it signs in to SSH hosts with. It is made the first time it is
 * needed and never leaves the phone: the private half is kept in the app's own files, encrypted
 * with a key that Android's keystore holds and won't hand out. The public half is what a person
 * adds to `~/.ssh/authorized_keys` on a host.
 *
 * A key that can no longer be read, as after the app's data moved to another phone without the
 * keystore, is replaced by a new one, which hosts then have to be given.
 */
class SshKeys(private val context: Context) {
    private val folder get() = File(context.filesDir, "ssh")
    private val privateFile get() = File(folder, "id_ed25519.enc")
    private val publicFile get() = File(folder, "id_ed25519.pub")
    @Volatile private var cached: SshKeyPair? = null

    /** The key, made now if there is none. Slow the first time, so not for the main thread. */
    @Synchronized
    fun pair(): SshKeyPair {
        cached?.let { return it }
        val pair = read() ?: SshKeyPair.generate(comment()).also { write(it) }
        cached = pair
        return pair
    }

    private fun comment(): String = "compy@" + (Build.MODEL ?: "android").filter { it.isLetterOrDigit() || it == '-' || it == '_' }.take(32).ifEmpty { "android" }

    private fun read(): SshKeyPair? = runCatching {
        val sealed = privateFile.readBytes()
        val line = publicFile.readText().trim()
        if (sealed.size <= IV_BYTES || line.isEmpty()) return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        SshKeyPair(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES), line)
    }.getOrNull()

    private fun write(pair: SshKeyPair) {
        folder.mkdirs()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secret())
        // The keystore picks the nonce, which is kept in front of what it sealed.
        privateFile.writeBytes(cipher.iv + cipher.doFinal(pair.privateKey))
        publicFile.writeText(pair.publicLine + "\n")
    }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "compy-ssh-key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
