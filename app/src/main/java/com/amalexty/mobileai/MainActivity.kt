package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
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
    
    private lateinit var messagesContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var webView: WebView
    private lateinit var statusLabel: TextView
    private lateinit var attachmentLabel: TextView
    private lateinit var btnSend: Button
    
    private var attachedFileUri: Uri? = null
    private var attachedFileName: String? = null
    private var attachedMimeType: String? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val repo = "amalexty/amalexty-s-mobile-ai"
    private var currentJob: Job? = null

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            folderUri = uri
            getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("folder", uri.toString()).apply()
            updateStatus()
        }
    }

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            attachedFileUri = uri
            attachedMimeType = contentResolver.getType(uri) ?: "application/octet-stream"
            attachedFileName = DocumentFile.fromSingleUri(this, uri)?.name ?: "file"
            attachmentLabel.text = "📎 $attachedFileName (нажмите для отмены)"
            attachmentLabel.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }

        val root = LinearLayout(this).apply { 
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF121212.toInt()) 
        }
        
        val topBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 20, 24, 20)
            setBackgroundColor(0xFF161618.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleLabel = TextView(this).apply {
            setText("Mobile AI • Xiaomi Dark (Turbo)")
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 17f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        statusLabel = TextView(this).apply {
            setTextColor(0xFF9E9E9E.toInt())
            textSize = 12f
        }
        updateStatus()
        titleContainer.addView(titleLabel)
        titleContainer.addView(statusLabel)

        val btnMenu = Button(this).apply {
            setText("⋮")
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(110, 110)
            setOnClickListener { view ->
                val popup = PopupMenu(this@MainActivity, view)
                popup.menu.add("Новый чат")
                popup.menu.add("Выбрать папку")
                popup.menu.add("Предпросмотр (Тест)")
                popup.menu.add("Ключи доступа")
                popup.menu.add("Обновить приложение")
                popup.setOnMenuItemClickListener { item ->
                    when (item.title) {
                        "Новый чат" -> {
                            while (history.length() > 0) history.remove(0)
                            messagesContainer.removeAllViews()
                            appendMessage("Система", "Чат очищен. Новый диалог начат.", false, null, null)
                            true
                        }
                        "Выбрать папку" -> { pickFolder.launch(null); true }
                        "Предпросмотр (Тест)" -> { togglePreview(); true }
                        "Ключи доступа" -> { showKeysDialog(); true }
                        "Обновить приложение" -> { downloadAndInstallUpdate(); true }
                        else -> false
                    }
                }
                popup.show()
            }
        }

        topBar.addView(titleContainer)
        topBar.addView(btnMenu)

        messagesContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 20)
        }
        scrollView = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(0xFF161618.toInt())
            addView(messagesContainer)
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        attachmentLabel = TextView(this).apply {
            setTextColor(0xFF4CD964.toInt())
            setBackgroundColor(0xFF242426.toInt())
            setPadding(24, 16, 24, 16)
            textSize = 13f
            visibility = View.GONE
            setOnClickListener {
                attachedFileUri = null
                attachedFileName = null
                attachedMimeType = null
                attachmentLabel.visibility = View.GONE
            }
        }

        val bottomBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 14, 16, 14)
            setBackgroundColor(0xFF161618.toInt())
            gravity = Gravity.CENTER_VERTICAL 
        }

        val btnAttach = Button(this).apply {
            setText("📎")
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(110, 110)
            setOnClickListener { pickFileLauncher.launch("*/*") }
        }

        val inputBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(0xFF2C2C2E.toInt())
        }
        
        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(8, 0, 8, 0)
            }
            hint = "Сообщение..."
            setHintTextColor(0xFF767678.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            background = inputBg
            setPadding(24, 16, 24, 16)
            textSize = 15f
        }

        btnSend = Button(this).apply {
            setText("▶")
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(0xFF3A3A3C.toInt())
            }
            layoutParams = LinearLayout.LayoutParams(110, 110)
            setOnClickListener { 
                val job = currentJob
                if (job != null && job.isActive) {
                    job.cancel()
                    currentJob = null
                    cleanupHistoryOnError()
                    appendMessage("Система", "[Запрос отменен]", false, null, null)
                    setSendButtonState(false)
                } else {
                    sendMessage(inputEdit.text.toString().trim(), attachedFileUri, attachedMimeType)
                }
            } 
        }

        bottomBar.addView(btnAttach)
        bottomBar.addView(inputEdit)
        bottomBar.addView(btnSend)

        root.addView(topBar)
        root.addView(scrollView)
        root.addView(webView)
        root.addView(attachmentLabel)
        root.addView(bottomBar)
        setContentView(root)

        appendMessage("ИИ", "⚡ Turbo-режим активирован!", false, null, null)
    }

    private fun setSendButtonState(isRunning: Boolean) {
        val bg = btnSend.background as? GradientDrawable
        if (isRunning) {
            btnSend.text = "⏹"
            bg?.setColor(0xFFFF453A.toInt())
        } else {
            btnSend.text = "▶"
            bg?.setColor(0xFF3A3A3C.toInt())
        }
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Папка не выбрана"
        statusLabel.text = fName
    }

    private fun appendMessage(sender: String, text: String, isUser: Boolean, mediaUri: Uri?, mimeType: String?): View {
        val msgWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 8, 0, 8)
            }
            gravity = if (isUser) Gravity.END else Gravity.START
        }

        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 16, 20, 16)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                width = LinearLayout.LayoutParams.WRAP_CONTENT
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f
                setColor(if (isUser) 0xFF2C2C2E.toInt() else 0xFF1E1E20.toInt())
            }
        }

        if (mediaUri != null && mimeType != null) {
            if (mediaUri.toString().isNotEmpty()) {
                if (mimeType.startsWith("image")) {
                    val imgView = ImageView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(500, 500).apply { setMargins(0, 0, 0, 8) }
                        setImageURI(mediaUri)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                    }
                    bubble.addView(imgView)
                } else if (mimeType.startsWith("video")) {
                    val videoView = VideoView(this).apply {
                        layoutParams = LinearLayout.LayoutParams(500, 350).apply { setMargins(0, 0, 0, 8) }
                        setVideoURI(mediaUri)
                        setOnPreparedListener { mp -> mp.setLooping(true); start() }
                    }
                    bubble.addView(videoView)
                    val hint = TextView(this).apply {
                        setText("▶ Видеозапись (нажмите для воспроизведения)")
                        setTextColor(0xFFAAAAAA.toInt())
                        textSize = 11f
                        setOnClickListener { videoView.start() }
                    }
                    bubble.addView(hint)
                } else if (mimeType.startsWith("audio")) {
                    val audioCard = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        setPadding(12, 12, 12, 12)
                        gravity = Gravity.CENTER_VERTICAL
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 12f
                            setColor(0xFF333336.toInt())
                        }
                    }
                    val btnPlay = Button(this).apply {
                        setText("▶")
                        textSize = 14f
                        setTextColor(0xFFFFFFFF.toInt())
                        layoutParams = LinearLayout.LayoutParams(80, 80)
                        setBackgroundColor(Color.TRANSPARENT)
                        setOnClickListener {
                            try {
                                val mp = MediaPlayer.create(this@MainActivity, mediaUri)
                                mp.start()
                                mp.setOnCompletionListener { it.release() }
                            } catch (_: Exception) {}
                        }
                    }
                    val audioName = TextView(this).apply {
                        setText("🎵 Аудиозапись")
                        setTextColor(0xFFFFFFFF.toInt())
                        textSize = 13f
                        setPadding(12, 0, 0, 0)
                    }
                    audioCard.addView(btnPlay)
                    audioCard.addView(audioName)
                    bubble.addView(audioCard)
                }
            }
        }

        if (text.isNotEmpty()) {
            val tv = TextView(this).apply {
                this.text = text
                setTextColor(0xFFEEEEEE.toInt())
                textSize = 15f
            }
            bubble.addView(tv)
        }

        msgWrapper.addView(bubble)
        messagesContainer.addView(msgWrapper)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        return msgWrapper
    }

    private fun showKeysDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 24); setBackgroundColor(0xFF1B1B1D.toInt()) }
        val edGemini = EditText(this).apply { setText(prefs.getString("api_key", "")); hint = "Gemini API Key"; setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF767678.toInt()) }
        val edGit = EditText(this).apply { setText(prefs.getString("gh_token", "")); hint = "GitHub Token"; setTextColor(0xFFFFFFFF.toInt()); setHintTextColor(0xFF767678.toInt()) }
        box.addView(edGemini); box.addView(edGit)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle("Ключи доступа").setView(box)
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
        val mediaFile = files.filter { 
            val name = it.name?.lowercase() ?: ""
            name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".mp4")
        }.maxByOrNull { it.lastModified() }

        if (mediaFile != null) {
            val mime = contentResolver.getType(mediaFile.uri) ?: if (mediaFile.name?.lowercase()?.endsWith(".mp4") == true) "video/mp4" else "image/*"
            val html = if (mime.startsWith("image")) {
                "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><img src='${mediaFile.uri}' style='max-width:100%;max-height:100%;object-fit:contain;'/></body></html>"
            } else {
                "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><video controls autoplay src='${mediaFile.uri}' style='max-width:100%;max-height:100%;object-fit:contain;'></video></body></html>"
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
        val html = "<html><body style='background:#121212;color:#eee;font-family:sans-serif;padding:20px;'><h3р>Файлы в рабочей папке:</h3><p>$fileListStr</p></body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun getLatestBuildError(): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return ""
        try {
            val conn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return ""
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val runs = json.getJSONArray("workflow_runs")
            if (runs.length() == 0) return ""
            val run = runs.getJSONObject(0)
            if (run.getString("conclusion") == "failure") {
                val jobsUrl = run.getString("jobs_url")
                val jConn = (URL(jobsUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (jConn.responseCode in 200..299) {
                    val jobsObj = JSONObject(jConn.inputStream.bufferedReader().use { it.readText() })
                    val jobs = jobsObj.getJSONArray("jobs")
                    for (i in 0 until jobs.length()) {
                        val job = jobs.getJSONObject(i)
                        val steps = job.getJSONArray("steps")
                        for (s in 0 until steps.length()) {
                            val step = steps.getJSONObject(s)
                            if (step.getString("conclusion") == "failure") {
                                return "Ошибка сборки в шаге '${step.getString("name")}'"
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return ""
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        appendMessage("Система", "Проверка обновлений на GitHub...", false, null, null)
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val err = getLatestBuildError()
                    if (err.isNotEmpty()) throw Exception(err)
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    if (arr.length() == 0) throw Exception("Сборка еще не готова, подождите 2-3 минуты")
                    val json = arr.getJSONObject(0)
                    val assets = json.getJSONArray("assets")
                    if (assets.length() == 0) throw Exception("Сборка еще не готова, подождите 2-3 минуты")
                    val assetUrl = assets.getJSONObject(0).getString("url")

                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/octet-stream")
                    }
                    val file = File(cacheDir, "update.apk")
                    dlConn.inputStream.use { inp -> file.outputStream().use { inp.copyTo(it) } }
                    file
                }
                appendMessage("Система", "Обновление скачано! Запускаю установку...", false, null, null)
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                appendMessage("Система", "Ошибка обновления: ${e.message}", false, null, null)
            }
        }
    }

    private fun watchBuildAndNotify() {
        scope.launch(Dispatchers.IO) {
            val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return@launch
            if (ghToken.isEmpty()) return@launch

            withContext(Dispatchers.Main) {
                appendMessage("Система", "⚡ Турбо-сборка запущенна. Ожидайте...", false, null, null)
            }

            var attempts = 0
            while (attempts < 30) {
                delay(8000)
                attempts++
                try {
                    val conn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode in 200..299) {
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val runs = json.getJSONArray("workflow_runs")
                        val run = if (runs.length() > 0) runs.getJSONObject(0) else null
                        val status = run?.optString("status", "") ?: ""
                        val conclusion = run?.optString("conclusion", "") ?: ""
                        
                        if (status == "completed") {
                            if (conclusion == "success") {
                                withContext(Dispatchers.Main) {
                                    val builder = AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                                    builder.setTitle("✨ Турбо-обновление готово!")
                                    builder.setMessage("Новый APK успешно собран на GitHub. Установить обновление сейчас?")
                                    builder.setPositiveButton("Установить") { _, _ ->
                                        downloadAndInstallUpdate()
                                    }
                                    builder.setNegativeButton("Позже", null)
                                    builder.show()
                                }
                            } else {
                                val err = getLatestBuildError()
                                withContext(Dispatchers.Main) {
                                    appendMessage("Система", "❌ Ошибка сборки:\n$err", false, null, null)
                                }
                            }
                            break
                        }
                    }
                } catch (_: Exception) {}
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
        val getConn = (apiUrl.openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        var sha = ""
        if (getConn.responseCode == 200) {
            sha = JSONObject(getConn.inputStream.bufferedReader().use { it.readText() }).getString("sha")
        }
        val putConn = (apiUrl.openConnection() as HttpURLConnection).apply {
            requestMethod = "PUT"
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
        }
        val body = JSONObject().put("message", commitMsg)
            .put("content", Base64.encodeToString(newContent.toByteArray(), Base64.NO_WRAP))
        if (sha.isNotEmpty()) body.put("sha", sha)
        putConn.outputStream.use { it.write(body.toString().toByteArray()) }
        if (putConn.responseCode !in 200..299) return "Ошибка отправки: HTTP ${putConn.responseCode}"
        
        watchBuildAndNotify()

        return "Турбо-обновление отправлено."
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
        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/imagen-3.0-generate-002:predict")
        val payload = JSONObject().put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
            .put("parameters", JSONObject().put("sampleCount", 1).put("aspectRatio", "1:1"))

        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
            doOutput = true
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        if (conn.responseCode !in 200..299) {
            val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            throw Exception("HTTP ${conn.responseCode}: $err")
        }
        val resp = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        val b64 = resp.getJSONArray("predictions").getJSONObject(0).getString("bytesBase64Encoded")
        val bytes = Base64.decode(b64, Base64.DEFAULT)

        dir.findFile(filename)?.delete()
        val f = dir.createFile("image/png", filename) ?: return "Ошибка сохранения файла"
        contentResolver.openOutputStream(f.uri)?.use { it.write(bytes) }
        return "Картинка создана: $filename"
    }

    private fun runFfmpeg(cmd: String, inputFile: String, outputFile: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val srcFile = dir.findFile(inputFile) ?: return "Входной файл не найден"
        val cacheIn = File(cacheDir, inputFile)
        val cacheOut = File(cacheDir, outputFile)

        contentResolver.openInputStream(srcFile.uri)?.use { inp -> cacheIn.outputStream().use { inp.copyTo(it) } }
        if (cacheOut.exists()) cacheOut.delete()

        val finalCmd = cmd.replace("{in}", cacheIn.absolutePath).replace("{out}", cacheOut.absolutePath)
        val session = FFmpegKit.execute(finalCmd)
        if (session.returnCode.isValueSuccess) {
            if (!cacheOut.exists()) return "Файл не создан"
            dir.findFile(outputFile)?.delete()
            val destDoc = dir.createFile("video/mp4", outputFile) ?: return "Ошибка сохранения"
            cacheOut.inputStream().use { inp -> contentResolver.openOutputStream(destDoc.uri)?.use { out -> inp.copyTo(out) } }
            return "Видеомонтаж выполнен: $outputFile"
        } else {
            return "Ошибка FFmpeg: ${session.failStackTrace}"
        }
    }

    private fun buildExternalApk(repoName: String, filesJsonStr: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        
        try {
            val createRepoUrl = URL("https://$h/user/repos")
            val createConn = (createRepoUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val repoBody = JSONObject().put("name", repoName).put("private", true)
            createConn.outputStream.use { it.write(repoBody.toString().toByteArray()) }
            
            val filesObj = JSONObject(filesJsonStr)
            val keys = filesObj.keys()
            val owner = getUserLogin(ghToken)

            while (keys.hasNext()) {
                val path = keys.next()
                val content = filesObj.getString(path)
                
                val putUrl = URL("https://$h/repos/$owner/$repoName/contents/$path")
                var sha = ""
                val getC = (putUrl.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (getC.responseCode == 200) {
                    sha = JSONObject(getC.inputStream.bufferedReader().use { it.readText() }).getString("sha")
                }

                val putC = (putUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val putBody = JSONObject().put("message", "Add $path").put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
                if (sha.isNotEmpty()) putBody.put("sha", sha)
                putC.outputStream.use { it.write(putBody.toString().toByteArray()) }
                putC.inputStream.close()
            }

            val workflowYml = StringBuilder().apply {
                append("name: Build Android APK\n")
                append("on: [push]\n")
                append("jobs:\n")
                append("  build:\n")
                append("    runs-on: ubuntu-latest\n")
                append("    steps:\n")
                append("      - uses: actions/checkout@v4\n")
                append("      - name: Set up JDK 17\n")
                append("        uses: actions/setup-java@v4\n")
                append("        with:\n")
                append("          distribution: 'temurin'\n")
                append("          java-version: '17'\n")
                append("      - name: Setup Gradle\n")
                append("        uses: gradle/actions/setup-gradle@v3\n")
                append("      - name: Create debug.keystore\n")
                append("        run: |\n")
                append("          mkdir -p app\n")
                append("          keytool -genkey -v -keystore app/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname \"CN=Android Debug,O=Android,C=US\"\n")
                append("      - name: Build debug APK\n")
                append("        run: ./gradlew assembleDebug\n")
                append("      - name: Upload APK Release\n")
                append("        uses: softprops/action-gh-release@v2\n")
                append("        with:\n")
                append("          files: app/build/outputs/apk/debug/app-debug.apk\n")
            }.toString()

            val wfUrl = URL("https://$h/repos/$owner/$repoName/contents/.github/workflows/build.yml")
            val putWf = (wfUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val wfBody = JSONObject().put("message", "Add workflow").put("content", Base64.encodeToString(workflowYml.toByteArray(), Base64.NO_WRAP))
            putWf.outputStream.use { it.write(wfBody.toString().toByteArray()) }
            putWf.inputStream.close()

            return "Репозиторий создан, сборка APK запущена!"
        } catch (e: Exception) {
            return "Ошибка: ${e.message}"
        }
    }

    private fun getUserLogin(ghToken: String): String {
        try {
            val h = "api.github" + ".com"
            val conn = (URL("https://$h/user").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode == 200) {
                return JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getString("login")
            }
        } catch (_: Exception) {}
        return "amalexty"
    }

    private fun sendMessage(text: String, uUri: Uri?, uMime: String?) {
        if (text.isEmpty() && uUri == null) return

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) { showKeysDialog(); return }

        inputEdit.setText("")
        val capturedUri = uUri
        val capturedMime = uMime

        attachedFileUri = null
        attachedFileName = null
        attachedMimeType = null
        attachmentLabel.visibility = View.GONE

        appendMessage("Вы", text, true, capturedUri, capturedMime)

        val parts = JSONArray()
        if (text.isNotEmpty()) {
            parts.put(JSONObject().put("text", text))
        }
        if (capturedUri != null && capturedMime != null) {
            try {
                val bytes = contentResolver.openInputStream(capturedUri)?.use { it.readBytes() }
                if (bytes != null) {
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", capturedMime).put("data", b64)))
                }
            } catch (e: Exception) {
                appendMessage("Система", "Ошибка прикрепления: ${e.message}", false, null, null)
            }
        }
        history.put(JSONObject().put("role", "user").put("parts", parts))

        setSendButtonState(true)

        currentJob = scope.launch {
            try {
                while (true) {
                    val res = withContext(Dispatchers.IO) { callGeminiWithRetry(apiKey) }
                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    history.put(candidate)
                    val rParts = candidate.getJSONArray("parts")
                    val funcResponses = JSONArray()
                    var hasFunc = false

                    for (i in 0 until rParts.length()) {
                        val part = rParts.getJSONObject(i)
                        if (part.has("functionCall")) {
                            hasFunc = true
                            val fc = part.getJSONObject("functionCall")
                            val fn = fc.getString("name")
                            val args = fc.optJSONObject("args") ?: JSONObject()
                            
                            var actionView: View? = null
                            withContext(Dispatchers.Main) {
                                actionView = appendMessage("Система", "⚡ Выполняю: $fn...", false, null, null)
                            }

                            val result = withContext(Dispatchers.IO) {
                                try {
                                    when (fn) {
                                        "list_files" -> listFiles()
                                        "read_file" -> readFile(args.getString("filename"))
                                        "write_file" -> writeFile(args.getString("filename"), args.getString("content"))
                                        "read_self_code" -> readSelfCode(args.getString("path"))
                                        "update_self_code" -> updateSelfCode(args.getString("path"), args.getString("content"), args.getString("message"))
                                        "generate_image" -> generateImage(args.getString("prompt"), args.getString("filename"), apiKey)
                                        "run_ffmpeg" -> runFfmpeg(args.getString("cmd"), args.getString("input_file"), args.getString("output_file"))
                                        "build_external_apk" -> buildExternalApk(args.getString("repo_name"), args.getString("files_json"))
                                        else -> "Неизвестно"
                                    }
                                } catch (e: Exception) {
                                    "Ошибка: ${e.message}"
                                }
                            }

                            withContext(Dispatchers.Main) {
                                actionView?.let { messagesContainer.removeView(it) }
                            }

                            funcResponses.put(JSONObject().put("functionResponse", JSONObject().put("name", fn).put("response", JSONObject().put("result", result))))
                        } else if (part.has("text")) {
                            appendMessage("ИИ", part.getString("text"), false, null, null)
                        }
                    }
                    if (!hasFunc) break
                    history.historyPush(JSONObject().put("role", "user").put("parts", funcResponses))
                }
                setSendButtonState(false)
                currentJob = null
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    appendMessage("Система", "Ошибка: ${e.message}", false, null, null)
                    cleanupHistoryOnError()
                }
                setSendButtonState(false)
                currentJob = null
            }
        }
    }

    private suspend fun callGeminiWithRetry(apiKey: String): JSONObject {
        var attempts = 0
        while (true) {
            try {
                return callGemini(apiKey)
            } catch (e: Exception) {
                val msg = e.message ?: ""
                if ((msg.contains("503") || msg.contains("429")) && attempts < 3) {
                    attempts++
                    delay(3000)
                    continue
                }
                throw e
            }
        }
    }

    private fun cleanupHistoryOnError() {
        var lastUserIndex = -1
        for (i in 0 until history.length()) {
            val obj = history.optJSONObject(i)
            if (obj != null && obj.optString("role") == "user") {
                val parts = obj.optJSONArray("parts")
                if (parts != null) {
                    var hasText = false
                    for (p in 0 until parts.length()) {
                        if (parts.optJSONObject(p)?.has("text") == true) {
                            hasText = true
                            break
                        }
                    }
                    if (hasText) lastUserIndex = i
                }
            }
        }
        if (lastUserIndex != -1 && lastUserIndex < history.length() - 1) {
            val newHistory = JSONArray()
            for (i in 0..lastUserIndex) newHistory.put(history.get(i))
            while (history.length() > 0) history.remove(0)
            for (i in 0 until newHistory.length()) history.put(newHistory.get(i))
        }
    }

    private fun callGemini(apiKey: String): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "list_files").put("description", "Список файлов в рабочей папке"))
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Записать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой исходный код на GitHub и запустить пересборку APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("content").put("message"))))
            .put(JSONObject().put("name", "generate_image").put("description", "Генерация изображения по промпту").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("prompt", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("prompt").put("filename"))))
            .put(JSONObjects.createRunFfmpegDecl())
            .put(JSONObject().put("name", "build_external_apk").put("description", "Создание внешнего APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("files_json", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("files_json"))))

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val modelName = prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Все ошибки компиляции полностью устранены. Новая стабильная версия собирается."))))
            .put("contents", history)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/$modelName:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); setRequestProperty("x-goog-api-key", apiKey); doOutput = true
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val responseText = stream.bufferedReader().use { it.readText() }
        if (conn.responseCode !in 200..299) throwException(Exception("HTTP ${conn.responseCode}: $responseText"))
        return JSONObject(responseText)
    }

    private fun dexlsSafe(d: JSONArray): JSONArray = d
    private fun throwException(e: Exception) { throw e }
}

private fun JSONArray.historyPush(obj: Any) {
    this.put(obj)
}

object JSONObjects {
    fun createRunFfmpegDispatch(): String = "ok"
    fun createRunFfmpegDecl(): JSONObject {
        return JSONObject().put("name", "run_ffmpeg")
            .put("description", "Монтаж видео через ffmpeg")
            .put("parameters", JSONObject().put("type", "OBJECT")
                .put("properties", JSONObject()
                    .put("cmd", JSONObject().put("type", "STRING"))
                    .put("input_file", JSONObject().put("type", "STRING"))
                    .put("output_file", JSONObject().put("type", "STRING"))
                )
                .put("required", JSONArray().put("cmd").put("input_file").put("output_file"))
            )
    }
}
