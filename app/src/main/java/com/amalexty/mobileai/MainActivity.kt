package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.arthenica.ffmpegkit.FFmpegKit
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : AppCompatActivity() {
    private var folderUri: Uri? = null
    private val history = JSONArray()
    private lateinit var chatText: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var webView: WebView
    private lateinit var statusLabel: TextView
    private lateinit var attachmentContainer: LinearLayout
    private lateinit var attachmentLabel: TextView
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val repo = "amalexty/amalexty-s-mobile-ai"

    private var attachedFileUri: Uri? = null
    private var attachedFileName: String? = null
    private var attachedFileMime: String? = null

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            folderUri = uri
            getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("folder", uri.toString()).apply()
            updateStatus()
        }
    }

    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attachedFileUri = uri
            attachedFileMime = contentResolver.getType(uri) ?: "application/octet-stream"
            attachedFileName = DocumentFile.fromSingleUri(this, uri)?.name ?: uri.lastPathSegment ?: "file"
            attachmentLabel.text = "📎 $attachedFileName"
            attachmentContainer.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF121212.toInt()) }
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(8, 8, 8, 8); setBackgroundColor(0xFF1E1E1E.toInt()) }

        val btnKeys = Button(this).apply { text = "Ключи"; setOnClickListener { showKeysDialog() } }
        val btnFolder = Button(this).apply { text = "Папка"; setOnClickListener { pickFolder.launch(null) } }
        val btnPreview = Button(this).apply { text = "Тест"; setOnClickListener { togglePreview() } }
        val btnUpdate = Button(this).apply { text = "Обновить"; setOnClickListener { downloadAndInstallUpdate() } }
        topBar.addView(btnKeys); topBar.addView(btnFolder); topBar.addView(btnPreview); topBar.addView(btnUpdate)

        statusLabel = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); setPadding(20, 6, 20, 6); textSize = 12f }
        updateStatus()

        chatText = TextView(this).apply { setTextColor(0xFFEEEEEE.toInt()); setPadding(20, 12, 20, 12); textSize = 15f; text = "Готов! Я умею работать с файлами и обновлять сам себя.\n" }
        scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); addView(chatText) }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        val bottomRoot = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF1E1E1E.toInt()) }

        attachmentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 8, 16, 0)
            visibility = View.GONE
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        attachmentLabel = TextView(this).apply {
            setTextColor(0xFF00E676.toInt())
            textSize = 13f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnRemoveAttachment = Button(this).apply {
            text = "✕"
            textSize = 12f
            setOnClickListener { clearAttachment() }
        }
        attachmentContainer.addView(attachmentLabel)
        attachmentContainer.addView(btnRemoveAttachment)

        val bottomBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(12, 10, 12, 10) }
        val btnAttach = Button(this).apply { text = "📎"; setOnClickListener { pickFile.launch("*/*") } }
        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            hint = "Напишите задачу или улучшение для меня..."
            setHintTextColor(0xFF888888.toInt())
            setTextColor(0xFFFFFFFF.toInt())
        }
        val btnSend = Button(this).apply { text = "▶"; setOnClickListener { sendMessage() } }
        bottomBar.addView(btnAttach); bottomBar.addView(inputEdit); bottomBar.addView(btnSend)

        bottomRoot.addView(attachmentContainer)
        bottomRoot.addView(bottomBar)

        root.addView(topBar); root.addView(statusLabel); root.addView(scrollView); root.addView(webView); root.addView(bottomRoot)
        setContentView(root)
    }

    private fun clearAttachment() {
        attachedFileUri = null
        attachedFileName = null
        attachedFileMime = null
        attachmentContainer.visibility = View.GONE
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Не выбрана"
        statusLabel.text = "Рабочая папка: $fName"
    }

    private fun showKeysDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 16, 32, 16) }
        val edGemini = EditText(this).apply { setText(prefs.getString("api_key", "")); hint = "Gemini API Key (AIzaSy...)" }
        val edGit = EditText(this).apply { setText(prefs.getString("gh_token", "")); hint = "GitHub Token (ghp_...)" }
        box.addView(edGemini); box.addView(edGit)
        AlertDialog.Builder(this).setTitle("Ключи доступа").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", edGemini.text.toString().trim())
                    .putString("gh_token", edGit.text.toString().trim()).apply()
            }.setNegativeButton("Отмена", null).show()
    }

    private fun togglePreview() {
        if (webView.visibility == View.VISIBLE) {
            webView.visibility = View.GONE; scrollView.visibility = View.VISIBLE; return
        }
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) }
        if (dir == null) { Toast.makeText(this, "Папка не выбрана", Toast.LENGTH_SHORT).show(); return }

        val files = dir.listFiles()
        val mediaFile = files.firstOrNull {
            val name = it.name?.lowercase() ?: ""
            name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".mp4")
        }

        if (mediaFile != null) {
            val name = mediaFile.name!!.lowercase()
            val uri = mediaFile.uri
            val html = if (name.endsWith(".mp4")) {
                "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><video controls autoplay style='max-width:100%;max-height:100%;'><source src='$uri' type='video/mp4'></video></body></html>"
            } else {
                "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><img src='$uri' style='max-width:100%;max-height:100%;object-fit:contain;'/></body></html>"
            }
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
            return
        }

        val indexFile = dir.findFile("index.html")
        if (indexFile != null) {
            val html = contentResolver.openInputStream(indexFile.uri)?.bufferedReader()?.use { it.readText() } ?: ""
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
            return
        }

        val fileListStr = files.mapNotNull { it.name }.joinToString("<br>")
        val html = "<html><body style='background:#121212;color:#fff;font-family:sans-serif;padding:20px;'><h3>Файлы в папке:</h3><p>$fileListStr</p></body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun appendChat(msg: String) {
        chatText.append("\n$msg\n")
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun getLatestBuildError(): String {
        try {
            val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
            val conn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return "GitHub API error: ${conn.responseCode}"
            val rootObj = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val runs = rootObj.getJSONArray("workflow_runs")
            if (runs.length() == 0) return "Нет сборок"
            val run = runs.getJSONObject(0)
            val conclusion = run.optString("conclusion", "")
            val jobsUrl = run.getString("jobs_url")

            if (conclusion == "failure") {
                val jConn = (URL(jobsUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (jConn.responseCode in 200..299) {
                    val jobsRoot = JSONObject(jConn.inputStream.bufferedReader().use { it.readText() })
                    val jobs = jobsRoot.getJSONArray("jobs")
                    for (i in 0 until jobs.length()) {
                        val job = jobs.getJSONObject(i)
                        val steps = job.getJSONArray("steps")
                        for (s in 0 until steps.length()) {
                            val step = steps.getJSONObject(s)
                            if (step.optString("conclusion") == "failure") {
                                return "Ошибка в шаге: ${step.getString("name")}"
                            }
                        }
                    }
                }
                return "Сборка завершилась неудачно (failure)"
            }
            return "Последняя сборка статус: $conclusion"
        } catch (e: Exception) {
            return "Ошибка проверки логов: ${e.message}"
        }
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        appendChat("[Проверка обновлений на GitHub...]")
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val respStr = conn.inputStream.bufferedReader().use { it.readText() }
                    val arr = JSONArray(respStr)
                    if (arr.length() == 0) {
                        val errReason = getLatestBuildError()
                        throw Exception("Сборка еще не готова или упала. $errReason")
                    }
                    val json = arr.getJSONObject(0)
                    val assets = json.getJSONArray("assets")
                    if (assets.length() == 0) {
                        val errReason = getLatestBuildError()
                        throw Exception("Сборка еще не готова или упала. $errReason")
                    }
                    val assetUrl = assets.getJSONObject(0).getString("url")

                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/octet-stream")
                    }
                    val file = File(cacheDir, "update.apk")
                    dlConn.inputStream.use { inp -> file.outputStream().use { inp.copyTo(it) } }
                    file
                }
                appendChat("[Обновление скачано! Запускаю установку...]")
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                appendChat("Ошибка обновления: ${e.message}")
            }
        }
    }

    private fun readSelfCode(path: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val conn = (ghApi("contents/$path").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github.raw+json")
        }
        if (conn.responseCode !in 200..299) return "Ошибка чтения: HTTP ${conn.responseCode}"
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    private fun updateSelfCode(path: String, newContent: String, commitMsg: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val apiUrl = ghApi("contents/$path")
        var sha = ""
        val getConn = (apiUrl.openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        if (getConn.responseCode == 200) {
            sha = JSONObject(getConn.inputStream.bufferedReader().use { it.readText() }).getString("sha")
        }
        val putConn = (apiUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json"); 
            doOutput = true
        }
        val body = JSONObject().put("message", commitMsg)
            .put("content", Base64.encodeToString(newContent.toByteArray(), Base64.NO_WRAP))
        if (sha.isNotEmpty()) body.put("sha", sha)
        putConn.outputStream.use { it.write(body.toString().toByteArray()) }
        if (putConn.responseCode !in 200..299) return "Ошибка отправки: HTTP ${putConn.responseCode}"
        return "Код $path обновлен! Сборка нового APK займет ~3 минуты. Затем нажмите кнопку 'Обновить'."
    }

    private fun listFiles(): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        return dir.listFiles().mapNotNull { it.name }.joinToString(", ")
    }

    private fun readFile(name: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val file = dir.findFile(name) ?: return "Файл не найден"
        return contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
    }

    private fun writeFile(name: String, content: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        dir.findFile(name)?.delete()
        val f = dir.createFile("application/octet-stream", name) ?: return "Ошибка записи"
        contentResolver.openOutputStream(f.uri)?.use { it.write(content.toByteArray()) }
        return "Файл $name сохранен."
    }

    private fun generateImage(prompt: String, filename: String, apiKey: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val url = URL("https://generativelanguage.googleapis.com/v1beta/models/imagen-3.0-generate-002:predict")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
            doOutput = true
        }
        val payload = JSONObject().put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
            .put("parameters", JSONObject().put("sampleCount", 1).put("aspectRatio", "1:1"))
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        if (conn.responseCode !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            throw Exception("Imagen HTTP ${conn.responseCode}: $err")
        }
        val resp = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val predictions = resp.getJSONArray("predictions")
        val b64 = predictions.getJSONObject(0).getString("bytesBase64Encoded")
        val bytes = Base64.decode(b64, Base64.DEFAULT)

        dir.findFile(filename)?.delete()
        val f = dir.createFile("image/png", filename) ?: return "Ошибка создания файла изображения"
        contentResolver.openOutputStream(f.uri)?.use { it.write(bytes) }
        return "Изображение сохранено как $filename"
    }

    private fun runFFmpeg(cmd: String, inputFile: String, outputFile: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val srcFile = dir.findFile(inputFile) ?: return "Входной файл $inputFile не найден"
        val localIn = File(cacheDir, inputFile)
        val localOut = File(cacheDir, outputFile)

        contentResolver.openInputStream(srcFile.uri)?.use { inp -> localIn.outputStream().use { inp.copyTo(it) } }
        if (localOut.exists()) localOut.delete()

        val finalCmd = cmd.replace("{in}", localIn.absolutePath).replace("{out}", localOut.absolutePath)
        val session = FFmpegKit.execute(finalCmd)
        if (session.returnCode.isValueSuccess) {
            if (!localOut.exists()) return "FFmpeg выполнен, но выходной файл не создан"
            dir.findFile(outputFile)?.delete()
            val destDoc = dir.createFile("video/mp4", outputFile) ?: return "Ошибка создания целевого файла"
            contentResolver.openOutputStream(destDoc.uri)?.use { out -> localOut.inputStream().use { it.copyTo(out) } }
            return "FFmpeg успешно выполнен, файл $outputFile сохранен."
        } else {
            return "Ошибка FFmpeg: ${session.failStackTrace ?: session.allLogsAsString}"
        }
    }

    private fun sendMessage() {
        val text = inputEdit.text.toString().trim()
        if (text.isEmpty() && attachedFileUri == null) return
        val apiKey = getSharedPreferences("prefs", MODE_PRIVATE).getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) { showKeysDialog(); return }

        val currentUri = attachedFileUri
        val currentMime = attachedFileMime
        val currentName = attachedFileName

        inputEdit.setText("")
        clearAttachment()

        val partsArr = JSONArray()
        if (text.isNotEmpty()) {
            partsArr.put(JSONObject().put("text", text))
            appendChat("Вы: $text")
        }
        if (currentUri != null && currentMime != null) {
            val bytes = contentResolver.openInputStream(currentUri)?.use { it.readBytes() }
            if (bytes != null) {
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                partsArr.put(JSONObject().put("inlineData", JSONObject().put("mimeType", currentMime).put("data", b64)))
                appendChat("Вы [прикреплен файл: $currentName]")
            }
        }

        history.put(JSONObject().put("role", "user").put("parts", partsArr))

        scope.launch {
            try {
                while (true) {
                    val res = withContext(Dispatchers.IO) { callGemini(apiKey) }
                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    history.put(candidate)
                    val parts = candidate.getJSONArray("parts")
                    val funcResponses = JSONArray()
                    var hasFunc = false

                    for (i in 0 until parts.length()) {
                        val part = parts.getJSONObject(i)
                        if (part.has("functionCall")) {
                            hasFunc = true
                            val fc = part.getJSONObject("functionCall")
                            val fn = fc.getString("name")
                            val args = fc.optJSONObject("args") ?: JSONObject()
                            appendChat("[Действие: $fn]")
                            val result = withContext(Dispatchers.IO) {
                                try {
                                    when (fn) {
                                        "list_files" -> listFiles()
                                        "read_file" -> readFile(args.getString("filename"))
                                        "write_file" -> writeFile(args.getString("filename"), args.getString("content"))
                                        "read_self_code" -> readSelfCode(args.getString("path"))
                                        "update_self_code" -> updateSelfCode(args.getString("path"), args.getString("content"), args.getString("message"))
                                        "generate_image" -> generateImage(args.getString("prompt"), args.getString("filename"), apiKey)
                                        "run_ffmpeg" -> runFFmpeg(args.getString("cmd"), args.getString("input_file"), args.getString("output_file"))
                                        else -> "Неизвестно"
                                    }
                                } catch (ex: Exception) {
                                    "Ошибка выполнения $fn: ${ex.message}"
                                }
                            }
                            funcResponses.put(JSONObject().put("functionResponse", JSONObject().put("name", fn).put("response", JSONObject().put("result", result))))
                        } else if (part.has("text")) {
                            appendChat("ИИ: " + part.getString("text"))
                        }
                    }
                    if (!hasFunc) break
                    history.put(JSONObject().put("role", "user").put("parts", funcResponses))
                }
            } catch (e: Exception) {
                appendChat("Ошибка: ${e.message}")
                // Trim history to the last user message to avoid HTTP 400 function turn mismatch
                trimHistoryToLastUserMessage()
            }
        }
    }

    private fun trimHistoryToLastUserMessage() {
        while (history.length() > 0) {
            val lastObj = history.getJSONObject(history.length() - 1)
            val role = lastObj.optString("role")
            val parts = lastObj.optJSONArray("parts")
            if (role == "user") {
                var hasText = false
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        if (parts.getJSONObject(i).has("text")) {
                            hasText = true
                            break
                        }
                    }
                }
                if (hasText) break
            }
            // Remove last element
            val newArr = JSONArray()
            for (i in 0 until history.length() - 1) {
                newArr.put(history.get(i))
            }
            while (history.length() > 0) history.remove(0)
            for (i in 0 until newArr.length()) history.put(newArr.get(i))
        }
    }

    private suspend fun callGemini(apiKey: String): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "list_files").put("description", "Список файлов в локальной папке"))
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Создать/изменить локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub. Главный файл: app/src/main/java/com/amalexty/mobileai/MainActivity.kt, конфиг сборки: app/build.gradle.kts").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой исходный код на GitHub и запустить пересборку APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("content").put("message"))))
            .put(JSONObject().put("name", "generate_image").put("description", "Генерация изображения по текстовому промту через Imagen 3").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("prompt", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("prompt").put("filename"))))
            .put(JSONObject().put("name", "run_ffmpeg").put("description", "Выполнение команд FFmpeg для видео/аудиомонтажа. Используйте {in} и {out} для путей файлов").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("cmd", JSONObject().put("type", "STRING")).put("input_file", JSONObject().put("type", "STRING")).put("output_file", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("cmd").put("input_file").put("output_file"))))

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Ты автономный ИИ-разработчик на Android. Ты можешь работать с файлами, генерировать изображения (generate_image), монтировать видео через FFmpeg (run_ffmpeg) и обновлять сам себя через read_self_code и update_self_code."))))
            .put("contents", history)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/gemini-3.5-flash-lite:generateContent")

        var attempt = 0
        while (true) {
            attempt++
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); setRequestProperty("x-goog-api-key", apiKey); doOutput = true
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            val code = conn.responseCode
            if ((code == 503 || code == 429) && attempt < 3) {
                delay(3000)
                continue
            }
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) throw Exception("HTTP $code: $respText")
            return JSONObject(respText)
        }
    }
}