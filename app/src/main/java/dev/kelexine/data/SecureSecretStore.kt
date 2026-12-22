// Author: kelexine <https://github.com/kelexine>
// Purpose: Android Keystore AES-256-GCM secret storage in app-private sandbox (never logs or exposes plaintext in UI state).

package dev.kelexine.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts API keys and access tokens using a non-exportable Android Keystore AES-256-GCM key
 * and writes ciphertext blobs (`[12-byte IV][ciphertext+tag]`) to `filesDir/secrets/`.
 */
class SecureSecretStore(context: Context) {
  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "phonon_pocket_secrets_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_BYTES = 12
    private const val SECRETS_DIR = "secrets"
  }

  private val secretsDir: File = File(context.applicationContext.filesDir, SECRETS_DIR).apply {
    if (!exists()) {
      mkdirs()
    }
    setReadable(false, false)
    setWritable(false, false)
    setExecutable(false, false)
    setReadable(true, true)
    setWritable(true, true)
    setExecutable(true, true)
  }

  fun save(name: String, secret: String) {
    val trimmed = secret.trim()
    val target = fileFor(name)
    if (trimmed.isEmpty()) {
      if (target.exists()) target.delete()
      return
    }
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
    val iv = cipher.iv
    require(iv.size == IV_BYTES) { "Unexpected GCM IV length: ${iv.size}" }
    val encrypted = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))

    val tmp = File(secretsDir, "${target.name}.tmp")
    tmp.outputStream().use { out ->
      out.write(iv)
      out.write(encrypted)
    }
    tmp.setReadable(false, false)
    tmp.setWritable(false, false)
    tmp.setReadable(true, true)
    tmp.setWritable(true, true)
    if (!tmp.renameTo(target)) {
      target.outputStream().use { out ->
        out.write(iv)
        out.write(encrypted)
      }
      tmp.delete()
    }
  }

  fun load(name: String): String {
    val target = fileFor(name)
    if (!target.exists() || target.length() <= IV_BYTES) return ""
    return runCatching {
      val blob = target.readBytes()
      val iv = blob.copyOfRange(0, IV_BYTES)
      val ciphertext = blob.copyOfRange(IV_BYTES, blob.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }.getOrDefault("")
  }

  fun exists(name: String): Boolean {
    val target = fileFor(name)
    return target.exists() && target.length() > IV_BYTES
  }

  fun delete(name: String) {
    val target = fileFor(name)
    if (target.exists()) {
      target.delete()
    }
  }

  private fun fileFor(name: String): File {
    val sanitized = name.lowercase().replace(Regex("[^a-z0-9._-]"), "_")
    require(sanitized.isNotEmpty() && !sanitized.contains("..")) { "Invalid secret name" }
    return File(secretsDir, "$sanitized.bin")
  }

  private fun getOrCreateKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null)
    if (existing is SecretKey) return existing

    val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    keyGen.init(
      KeyGenParameterSpec.Builder(
        KEY_ALIAS,
        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
      )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build(),
    )
    return keyGen.generateKey()
  }
}
