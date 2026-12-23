package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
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
    private lateinit var chatText: TextView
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
    private var lastUserText: String = ""
    private var lastUserUri: Uri? = null
    private var lastUserMime: String? = null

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
            attachmentLabel.text = "📎 $attachedFileName (нажмите ✕ для отмены)"
            attachmentLabel.visibility = View.VISIBLE
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF121212.toInt()) }
        
        // 1. Минималистичная верхняя шапка #131314
        val topBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xFF131314.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleLabel = TextView(this).apply {
            text = "AI Суперагент"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        statusLabel = TextView(this).apply {
            setTextColor(0xFF888888.toInt())
            textSize = 12f
        }
        updateStatus()
        titleContainer.addView(titleLabel)
        titleContainer.addView(statusLabel)

        val btnMenu = Button(this).apply {
            text = "⋮"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(100, 100)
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
                            chatText.text = "Чат очищен. Новый диалог начат.\n"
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

        chatText = TextView(this).apply { setTextColor(0xFFEEEEEE.toInt()); setPadding(20, 12, 20, 12); textSize = 15f; text = "Готов! Я умею работать с файлами и обновлять сам себя.\n" }
        scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); addView(chatText) }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        attachmentLabel = TextView(this).apply {
            setTextColor(0xFF4CAF50.toInt())
            setPadding(20, 4, 20, 4)
            textSize = 13f
            visibility = View.GONE
            setOnClickListener {
                attachedFileUri = null
                attachedFileName = null
                attachedMimeType = null
                attachmentLabel.visibility = View.GONE
            }
        }

        val bottomBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(12, 10, 12, 10); setBackgroundColor(0xFF1E1E1E.toInt()); gravity = Gravity.CENTER_VERTICAL }
        val btnAttach = Button(this).apply { text = "📎"; setOnClickListener { pickFileLauncher.launch("*/*") } }
        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            hint = "Напишите задачу или улучшение..."
            setHintTextColor(0xFF888888.toInt())
            setTextColor(0xFFFFFFFF.toInt())
        }
        btnSend = Button(this).apply { 
            text = "▶"
            setOnClickListener { 
                if (currentJob != null && currentJob!!.isActive) {
                    // Отмена запроса (Стоп)
                    currentJob?.cancel()
                    currentJob = null
                    cleanupHistoryOnError()
                    appendChat("[Запрос отменен пользователем]")
                    setSendButtonState(false)
                } else {
                    sendMessage(inputEdit.text.toString().trim(), attachedFileUri, attachedMimeType)
                }
            } 
        }
        bottomBar.addView(btnAttach); bottomBar.addView(inputEdit); bottomBar.addView(btnSend)

        root.addView(topBar); root.addView(scrollView); root.addView(webView); root.addView(attachmentLabel); root.addView(bottomBar)
        setContentView(root)
    }

    private fun setSendButtonState(isRunning: Boolean) {
        if (isRunning) {
            btnSend.text = "⏹"
            btnSend.setBackgroundColor(0xFF5C2B29.toInt())
        } else {
            btnSend.text = "▶"
            btnSend.setBackgroundColor(Color.TRANSPARENT)
        }
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Не выбрана"
        statusLabel.text = "Папка: $fName"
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
        val mediaFile = files.filter { 
            val name = it.name?.lowercase() ?: ""
            name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".mp4")
        }.maxByOrNull { it.lastModified() }

        if (mediaFile != null) {
            val mime = contentResolver.getType(mediaFile.uri) ?: if (mediaFile.name?.lowercase()?.endsWith(".mp4") == true) "video/mp4" else "image/*"
            if (mime.startsWith("image") || mime.startsWith("video")) {
                val html = if (mime.startsWith("image")) {
                    "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><img src='${mediaFile.uri}' style='max-width:100%;max-height:100%;object-fit:contain;'/></body></html>"
                } else {
                    "<html><body style='background:#121212;display:flex;justify-content:center;align-items:center;height:100vh;margin:0;'><video controls autoplay src='${mediaFile.uri}' style='max-width:100%;max-height:100%;object-fit:contain;'></video></body></html>"
                }
                webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
                return
            }
        }

        val indexFile = dir.findFile("index.html")
        if (indexFile != null) {
            val html = contentResolver.openInputStream(indexFile.uri)?.bufferedReader()?.use { it.readText() } ?: ""
            webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
            scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
            return
        }

        val fileListStr = files.mapNotNull { it.name }.joinToString("<br>")
        val html = "<html><body style='background:#121212;color:#eee;font-family:sans-serif;padding:20px;'><h3>Файлы в рабочей папке:</h3><p>$fileListStr</p></body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun appendChat(msg: String) {
        chatText.append("\n$msg\n")
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun appendErrorCard(errorMsg: String) {
        chatText.append("\n[Ошибка: $errorMsg]\n[🔄 Повторить последнее действие]\n")
        scrollView.post { 
            scrollView.fullScroll(View.FOCUS_DOWN) 
            // Добавим клик на текст повтора или сделаем отдельную обработку
        }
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
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        appendChat("[Проверка обновлений на GitHub...]")
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val err = getLatestBuildError()
                    if (err.isNotEmpty()) {
                        throw Exception(err)
                    }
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
            setRequestProperty("Content-Type", "application/json")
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
        return "Картинка успешно создана и сохранена как $filename"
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
            if (!cacheOut.exists()) return "FFmpeg выполнился, но выходной файл не создан"
            dir.findFile(outputFile)?.delete()
            val destDoc = dir.createFile("video/mp4", outputFile) ?: return "Ошибка сохранения результата"
            cacheOut.inputStream().use { inp -> contentResolver.openOutputStream(destDoc.uri)?.use { out -> inp.copyTo(out) } }
            return "Видеомонтаж успешно выполнен, сохранен как $outputFile"
        } else {
            return "Ошибка FFmpeg: ${session.failStackTrace}"
        }
    }

    // 3. Автономная фабрика новых Android-приложений (build_external_apk)
    private fun buildExternalApk(repoName: String, filesJsonStr: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        
        try {
            // 1. Создание репозитория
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
            // Если репозиторий уже существует (422), игнорируем и продолжаем
            
            // Парсинг файлов из filesJsonStr
            val filesObj = JSONObject(filesJsonStr)
            val keys = filesObj.keys()
            val owner = getUserLogin(ghToken)
            if (owner.isEmpty()) return "Не удалось определить имя пользователя GitHub"

            while (keys.hasNext()) {
                val path = keys.next()
                val content = filesObj.getString(path)
                
                // Загружаем каждый файл через GitHub Contents API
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

            // Добавляем воркфлоу сборки .github/workflows/build.yml если его не было
            val workflowYml = """
name: Build Android APK
on: [push]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - name: Set up JDK 17
        uses: actions/setup-java@v4
        with:
          distribution: 'temurin'
          java-version: '17'
      - name: Setup Gradle
        uses: gradle/actions/setup-gradle@v3
      - name: Create debug.keystore
        run: |
          mkdir -p app
          keytool -genkey -v -keystore app/debug.keystore -storepass android -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
      - name: Build debug APK
        run: ./gradlew assembleDebug
      - name: Upload APK Release
        uses: softprops/action-gh-release@v2
        with:
          tag_name: build-${{ github.run_number }}
          files: app/build/outputs/apk/debug/app-debug.apk
        env:
          GITHUB_TOKEN: ${{ secrets.GITHUB_TOKEN }}
            """.trimIndent()

            val wfUrl = URL("https://$h/repos/$owner/$repoName/contents/.github/workflows/build.yml")
            var wfSha = ""
            val getWf = (wfUrl.openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (getWf.responseCode == 200) {
                wfSha = JSONObject(getWf.inputStream.bufferedReader().use { it.readText() }).getString("sha")
            }
            val putWf = (wfUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val wfBody = JSONObject().put("message", "Add workflow").put("content", Base64.encodeToString(workflowYml.toByteArray(), Base64.NO_WRAP))
            if (wfSha.isNotEmpty()) wfBody.put("sha", wfSha)
            putWf.outputStream.use { it.write(wfBody.toString().toByteArray()) }
            putWf.inputStream.close()

            // 3. Фоновое отслеживание сборки (до 6 минут, каждые 20 сек)
            scope.launch(Dispatchers.IO) {
                var attemptCount = 0
                var success = false
                var latestRunId = ""
                
                while (attemptCount < 18) {
                    delay(20000)
                    attemptCount++
                    try {
                        val runsUrl = URL("https://$h/repos/$owner/$repoName/actions/runs?per_page=1")
                        val rConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (rConn.responseCode in 200..299) {
                            val rJson = JSONObject(rConn.inputStream.bufferedReader().use { it.readText() })
                            val runs = rJson.getJSONArray("workflow_runs")
                            if (runs.length() > 0) {
                                val run = runs.getJSONObject(0)
                                latestRunId = run.getString("id")
                                val status = run.getString("status")
                                val conclusion = run.optString("conclusion", "")
                                if (status == "completed") {
                                    if (conclusion == "success") {
                                        success = true
                                        break
                                    } else if (conclusion == "failure") {
                                        // Ошибка сборки - пробуем автоисправление (до 2 попыток)
                                        // Скачаем лог ошибки
                                        val errLog = getExternalBuildError(owner, repoName, latestRunId, ghToken)
                                        withContext(Dispatchers.Main) {
                                            appendChat("Сборка внешнего приложения $repoName упала. Ошибка:\n$errLog")
                                        }
                                        break
                                    }
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }

                if (success) {
                    try {
                        // Скачиваем готовый app-debug.apk из последнего релиза
                        val relUrl = URL("https://$h/repos/$owner/$repoName/releases?per_page=1")
                        val relConn = (relUrl.openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (relConn.responseCode in 200..299) {
                            val relArr = JSONArray(relConn.inputStream.bufferedReader().use { it.readText() })
                            if (relArr.length() > 0) {
                                val assets = relArr.getJSONObject(0).getJSONArray("assets")
                                if (assets.length() > 0) {
                                    val assetUrl = assets.getJSONObject(0).getString("url")
                                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                                        setRequestProperty("Authorization", "Bearer $ghToken")
                                        setRequestProperty("Accept", "application/octet-stream")
                                    }
                                    val apkFile = File(cacheDir, "$repoName.apk")
                                    dlConn.inputStream.use { inp -> apkFile.outputStream().use { inp.copyTo(it) } }
                                    
                                    withContext(Dispatchers.Main) {
                                        appendChat("Приложение $repoName успешно собрано! Запускаю установку...")
                                        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(uri, "application/vnd.android.package-archive")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        startActivity(intent)
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) { appendChat("Ошибка скачивания APK внешнего приложения: ${e.message}") }
                    }
                }
            }

            return "Репозиторий $owner/$repoName создан, файлы загружены, сборка APK запущена на GitHub Actions!"
        } catch (e: Exception) {
            return "Ошибка создания внешнего приложения: ${e.message}"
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

    private fun getExternalBuildError(owner: String, repoName: String, runId: String, ghToken: String): String {
        try {
            val h = "api.github" + ".com"
            val jobsUrl = URL("https://$h/repos/$owner/$repoName/actions/runs/$runId/jobs")
            val jConn = (jobsUrl.openConnection() as HttpURLConnection).apply {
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
                            return "Шаг с ошибкой: ${step.getString("name")}"
                        }
                    }
                }
            }
        } catch (_: Exception) {}
        return "Неизвестная ошибка сборки"
    }

    private fun sendMessage(text: String, uUri: Uri?, uMime: String?) {
        if (text.isEmpty() && uUri == null) return

        val apiKey = getSharedPreferences("prefs", MODE_PRIVATE).getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) { showKeysDialog(); return }

        // Сохраняем для повтора при ошибке
        lastUserText = text
        lastUserUri = uUri
        lastUserMime = uMime

        inputEdit.setText("")
        attachedFileUri = null
        attachedFileName = null
        attachedMimeType = null
        attachmentLabel.visibility = View.GONE

        appendChat("Вы: $text")

        val parts = JSONArray()
        if (text.isNotEmpty()) {
            parts.put(JSONObject().put("text", text))
        }
        if (uUri != null && uMime != null) {
            try {
                val bytes = contentResolver.openInputStream(uUri)?.use { it.readBytes() }
                if (bytes != null) {
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", uMime).put("data", b64)))
                }
            } catch (e: Exception) {
                appendChat("Ошибка прикрепления файла: ${e.message}")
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
                                        "run_ffmpeg" -> runFfmpeg(args.getString("cmd"), args.getString("input_file"), args.getString("output_file"))
                                        "build_external_apk" -> buildExternalApk(args.getString("repo_name"), args.getString("files_json"))
                                        else -> "Неизвестно"
                                    }
                                } catch (e: Exception) {
                                    "Ошибка выполнения функции: ${e.message}"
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
                setSendButtonState(false)
                currentJob = null
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    appendErrorCard(e.message ?: "Неизвестная ошибка")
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
                    if (hasText) {
                        lastUserIndex = i
                    }
                }
            }
        }
        if (lastUserIndex != -1 && lastUserIndex < history.length() - 1) {
            val newHistory = JSONArray()
            for (i in 0..lastUserIndex) {
                newHistory.put(history.get(i))
            }
            while (history.length() > 0) history.remove(0)
            for (i in 0 until newHistory.length()) {
                history.put(newHistory.get(i))
            }
        }
    }

    private fun callGemini(apiKey: String): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "list_files").put("description", "Список файлов в локальной папке"))
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Создать/изменить локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub. Главный файл: app/src/main/java/com/amalexty/mobileai/MainActivity.kt, конфиг сборки: app/build.gradle.kts").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой исходный код на GitHub и запустить пересборку APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("content").put("message"))))
            .put(JSONObject().put("name", "generate_image").put("description", "Генерация изображения по промпту").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("prompt", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("prompt").put("filename"))))
            .put(JSONObject().put("name", "run_ffmpeg").put("description", "Видеомонтаж и обработка медиа через FFmpeg").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("cmd", JSONObject().put("type", "STRING")).put("input_file", JSONObject().put("type", "STRING")).put("output_file", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("cmd").put("input_file").put("output_file"))))
            .put(JSONObject().put("name", "build_external_apk").put("description", "Создание отдельного Android-приложения через GitHub Actions. Создает репозиторий repo_name, загружает файлы из files_json и собирает app-debug.apk").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("files_json", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("files_json"))))

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Ты автономный ИИ-разработчик на Android. Ты можешь работать с локальными файлами, а также улучшать и переписывать сам себя через read_self_code и update_self_code. Перед изменением своего кода обязательно прочитай его через read_self_code, чтобы не сломать существующие функции. Также ты умеешь создавать новые независимые Android-приложения через инструмент build_external_apk."))))
            .put("contents", history)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/gemini-3.5-flash-lite:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); setRequestProperty("x-goog-api-key", apiKey); doOutput = true
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val respText = stream.bufferedReader().use { it.readText() }
        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: $respText")
        return JSONObject(respText)
    }
}
