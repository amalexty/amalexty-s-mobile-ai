package com.amalexty.mobileai

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import android.util.Base64

object VaultBackupEngine {
    private const val ALGORITHM = "AES/CBC/PKCS5Padding"
    private const val TRANSFORMATION_KEY = "AES"

    fun exportBackup(context: Context, destinationUri: Uri, secretPin: String, dataJson: String): Boolean {
        return try {
            val key = generateKey(secretPin)
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv

            val encryptedBytes = cipher.doFinal(dataJson.toByteArray(Charsets.UTF_8))
            val envelope = JSONObject().apply {
                put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
                put("data", Base64.encodeToString(encryptedBytes, Base64.NO_WRAP))
            }

            context.contentResolver.openOutputStream(destinationUri)?.use { outputStream ->
                BufferedWriter(OutputStreamWriter(outputStream, Charsets.UTF_8)).use { writer ->
                    writer.write(envelope.toString())
                }
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun importBackup(context: Context, sourceUri: Uri, secretPin: String): String? {
        return try {
            val envelopeStr = context.contentResolver.openInputStream(sourceUri)?.use { inputStream ->
                BufferedReader(InputStreamReader(inputStream, Charsets.UTF_8)).use { reader ->
                    reader.readText()
                }
            } ?: return null

            val envelope = JSONObject(envelopeStr)
            val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
            val encryptedBytes = Base64.decode(envelope.getString("data"), Base64.NO_WRAP)

            val key = generateKey(secretPin)
            val cipher = Cipher.getInstance(ALGORITHM)
            cipher.init(Cipher.DECRYPT_MODE, key, IvParameterSpec(iv))

            val decryptedBytes = cipher.doFinal(encryptedBytes)
            String(decryptedBytes, Charsets.UTF_8)
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    private fun generateKey(pin: String): SecretKeySpec {
        val padded = (pin + "0000000000000000").take(16)
        return SecretKeySpec(padded.toByteArray(Charsets.UTF_8), TRANSFORMATION_KEY)
    }
}
