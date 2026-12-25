package com.amalexty.mobileai

import android.content.Context
import android.speech.tts.TextToSpeech
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

object AssistantToolsEngine {

    private var ttsInstance: TextToSpeech? = null

    fun executeHttpRequest(urlStr: String, method: String, headersJson: String?, body: String?): String {
        return try {
            val url = URL(urlStr)
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = method.uppercase(Locale.ROOT)
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doInput = true

            // Парсинг заголовков если есть
            if (!headersJson.isNullOrBlank()) {
                try {
                    val jsonObj = org.json.JSONObject(headersJson)
                    val keys = jsonObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        connection.setRequestProperty(key, jsonObj.getString(key))
                    }
                } catch (_: Exception) {}
            }

            if ((method.equals("POST", true) || method.equals("PUT", true) || method.equals("PATCH", true)) && !body.isNullOrBlank()) {
                connection.doOutput = true
                val writer = OutputStreamWriter(connection.outputStream, "UTF-8")
                writer.write(body)
                writer.flush()
                writer.close()
            }

            val responseCode = connection.responseCode
            val stream = if (responseCode in 200..299) {
                connection.inputStream
            } else {
                connection.errorStream ?: connection.inputStream
            }

            val reader = BufferedReader(InputStreamReader(stream, "UTF-8"))
            val responseBuilder = StringBuilder()
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                responseBuilder.append(line).append("\n")
            }
            reader.close()

            "HTTP Status: $responseCode\nResponse Body:\n${responseBuilder.toString().trim()}"
        } catch (e: Exception) {
            "Error executing HTTP request: ${e.message}"
        }
    }

    fun speakTextIfEnabled(context: Context, text: String) {
        try {
            val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val ttsEnabled = prefs.getBoolean("tts_enabled", false)
            if (!ttsEnabled) return

            // Очистка markdown символов *, `, #
            val cleanText = text.replace(Regex("[*`#_~-]"), "").trim()
            if (cleanText.isEmpty()) return

            if (ttsInstance == null) {
                ttsInstance = TextToSpeech(context.applicationContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        ttsInstance?.language = Locale("ru", "RU")
                        ttsInstance?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, null)
                    }
                }
            } else {
                ttsInstance?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, null)
            }
        } catch (_: Exception) {}
    }
}
