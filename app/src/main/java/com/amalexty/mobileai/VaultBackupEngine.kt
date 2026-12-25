package com.amalexty.mobileai

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream
import java.io.FileInputStream

object VaultBackupEngine {
    fun exportBackup(context: Context, dataJson: String): Boolean {
        return try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) downloadsDir.mkdirs()
            val file = File(downloadsDir, "MobileAI_Backup.json")
            FileOutputStream(file).use { fos ->
                fos.write(dataJson.toByteArray(Charsets.UTF_8))
            }
            true
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun importBackup(context: Context): String? {
        return try {
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val file = File(downloadsDir, "MobileAI_Backup.json")
            if (!file.exists()) return null
            FileInputStream(file).use { fis ->
                fis.readBytes().toString(Charsets.UTF_8)
            }
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }
}