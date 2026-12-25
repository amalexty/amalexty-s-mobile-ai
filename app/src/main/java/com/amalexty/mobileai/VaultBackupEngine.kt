package com.amalexty.mobileai

import android.content.Context
import android.os.Environment
import org.json.JSONObject
import java.io.File

object VaultBackupEngine {
    fun exportBackup(context: Context): String {
        try {
            val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val allEntries = prefs.all
            val json = JSONObject()
            for ((key, value) in allEntries) {
                json.put(key, value)
            }
            
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadDir.exists()) {
                downloadDir.mkdirs()
            }
            val backupFile = File(downloadDir, "MobileAI_Backup.json")
            backupFile.writeText(json.toString(4))
            return "Резервная копия успешно сохранена в ${backupFile.absolutePath}"
        } catch (e: Exception) {
            return "Ошибка экспорта бэкапа: ${e.message}"
        }
    }

    fun importBackup(context: Context): String {
        try {
            val downloadDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val backupFile = File(downloadDir, "MobileAI_Backup.json")
            if (!backupFile.exists()) {
                return "Файл бэкапа ${backupFile.absolutePath} не найден!"
            }
            
            val jsonStr = backupFile.readText()
            val json = JSONObject(jsonStr)
            val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val editor = prefs.edit()
            
            val keys = json.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = json.get(key)
                when (value) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    is Long -> editor.putLong(key, value)
                    is Float -> editor.putFloat(key, value)
                }
            }
            editor.apply()
            return "Настройки успешно импортированы из ${backupFile.absolutePath}"
        } catch (e: Exception) {
            return "Ошибка импорта бэкапа: ${e.message}"
        }
    }
}
