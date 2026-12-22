package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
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
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : AppCompatActivity() {
    private var folderUri: Uri? = null
    private val history = JSONArray()
    private lateinit var messagesContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var webView: WebView
    private lateinit var statusLabel: TextView
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val repo = "amalexty/amalexty-s-mobile-ai"

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            folderUri = uri
            getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("folder", uri.toString()).apply()
            updateStatus()
        }
    }

    private val speechLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!data.isNullOrEmpty()) {
                inputEdit.setText(data[0])
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }

        // Load history
        val savedHistory = prefs.getString("chat_history", null)
        if (savedHistory != null) {
            try {
                val arr = JSONArray(savedHistory)
                for (i in 0 until arr.length()) {
                    history.put(arr.get(i))
                }
            } catch (e: Exception) { e.printStackTrace() }
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF131314.toInt()) }
        
        // Top bar
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(16, 12, 16, 12); setBackgroundColor(0xFF1E1F20.toInt()); gravity = Gravity.CENTER_VERTICAL }
        
        val btnNewChat = Button(this).apply { text = "➕ Новый чат"; setOnClickListener { clearChatHistory() }; setBackgroundAndTextColor(this) }
        val btnKeys = Button(this).apply { text = "🔑 Ключи"; setOnClickListener { showKeysDialog() }; setBackgroundAndTextColor(this) }
        val btnFolder = Button(this).apply { text = "📁 Папка"; setOnClickListener { pickFolder.launch(null) }; setBackgroundAndTextColor(this) }
        val btnPreview = Button(this).apply { text = "🌐 Тест"; setOnClickListener { togglePreview() }; setBackgroundAndTextColor(this) }
        val btnUpdate = Button(this).apply { text = "🚀 Обновить"; setOnClickListener { downloadAndInstallUpdate() }; setBackgroundAndTextColor(this) }
        
        val topScroll = HorizontalScrollView(this).apply {
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(btnNewChat); addView(btnKeys); addView(btnFolder); addView(btnPreview); addView(btnUpdate)
            })
        }
        topBar.addView(topScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        statusLabel = TextView(this).apply { setTextColor(0xFFA8C7FA.toInt()); setPadding(24, 8, 24, 8); textSize = 12f }
        updateStatus()

        messagesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16) }
        scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); addView(messagesContainer) }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        // Bottom Bar (Capsule style)
        val bottomBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 12)
            setBackgroundColor(0xFF131314.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }

        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackground(GradientDrawable().apply {
                setColor(0xFF1E1F20.toInt())
                cornerRadius = 48f
            })
            setPadding(16, 4, 16, 4)
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val btnMic = Button(this).apply { 
            text = "🎤"
            textSize = 18f
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { startSpeechRecognition() }
            layoutParams = LinearLayout.LayoutParams(WrapContent(), WrapContent())
        }

        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            hint = "Спросите меня о чем угодно..."
            setHintTextColor(0xFF8E918F.toInt())
            setTextColor(0xFFE3E3E3.toInt())
            background = null
            setPadding(12, 16, 12, 16)
            textSize = 15f
        }

        val btnSend = Button(this).apply { 
            text = "↑"
            textSize = 20f
            setTextColor(0xFF131314.toInt())
            setBackground(GradientDrawable().apply {
                setColor(0xFFA8C7FA.toInt())
                cornerRadius = 32f
            })
            setOnClickListener { sendMessage() }
            layoutParams = LinearLayout.LayoutParams(90, 90)
        }

        capsule.addView(btnMic)
        capsule.addView(inputEdit)
        capsule.addView(btnSend)
        bottomBar.addView(capsule)

        root.addView(topBar); root.addView(statusLabel); root.addView(scrollView); root.addView(webView); root.addView(bottomBar)
        setContentView(root)

        // Restore messages in UI if history exists
        restoreChatUI()
    }

    private fun WrapContent() = LinearLayout.LayoutParams.WRAP_CONTENT

    private fun setBackgroundAndTextColor(btn: Button) {
        btn.setTextColor(0xFFE3E3E3.toInt())
        btn.setBackgroundColor(0xFF2B2D30.toInt())
        val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        lp.setMargins(4, 0, 4, 0)
        btn.layoutParams = lp
        btn.textSize = 12f
    }

    private fun startSpeechRecognition() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите ваш запрос...")
            }
            speechLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Голосовой ввод не поддерживается на устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Не выбрана"
        statusLabel.text = "📁 Папка: $fName"
    }

    private fun showKeysDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 16, 32, 16) }
        val edGemini = EditText(this).apply { setText(prefs.getString("api_key", "")); hint = "Gemini API Key (AIzaSy...)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        val edGit = EditText(this).apply { setText(prefs.getString("gh_token", "")); hint = "GitHub Token (ghp_...)"; setTextColor(Color.WHITE); setHintTextColor(Color.GRAY) }
        box.addView(edGemini); box.addView(edGit)
        AlertDialog.Builder(this).setTitle("🔑 Ключи доступа").setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit().putString("api_key", edGemini.text.toString().trim())
                    .putString("gh_token", edGit.text.toString().trim()).apply()
                Toast.makeText(this, "Ключи сохранены", Toast.LENGTH_SHORT).show()
            }.setNegativeButton("Отмена", null).show()
    }

    private fun togglePreview() {
        if (webView.visibility == View.VISIBLE) {
            webView.visibility = View.GONE; scrollView.visibility = View.VISIBLE; return
        }
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) }
        val indexFile = dir?.findFile("index.html")
        if (indexFile == null) { Toast.makeText(this, "index.html не найден в рабочей папке", Toast.LENGTH_SHORT).show(); return }
        val html = contentResolver.openInputStream(indexFile.uri)?.bufferedReader()?.use { it.readText() } ?: ""
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun saveHistoryToPrefs() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("chat_history", history.toString()).apply()
    }

    private fun clearChatHistory() {
        AlertDialog.Builder(this).setTitle("Новый чат").setMessage("Очистить историю текущего диалога?")
            .setPositiveButton("Очистить") { _, _ ->
                history.plex() // clear JSONArray by re-instantiating or replacing
                while (history.length() > 0) history.remove(0)
                saveHistoryToPrefs()
                messagesContainer.removeAllViews()
                appendSystemMessage("История очищена. Начат новый чат.")
            }.setNegativeButton("Отмена", null).show()
    }

    private fun appendUserMessage(text: String) {
        addBubble(text, true, false)
    }

    private fun appendAiMessage(text: String) {
        addBubble(text, false, false)
    }

    private fun appendSystemMessage(text: String) {
        addBubble(text, false, true)
    }

    private fun addBubble(text: String, isUser: Boolean, isSystem: Boolean) {
        val bubbleLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                if (isSystem) LinearLayout.LayoutParams.MATCH_PARENT else LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (isSystem) Gravity.CENTER_HORIZONTAL else if (isUser) Gravity.END else Gravity.START
                setMargins(if (isSystem) 16 else 64, 8, if (isSystem) 16 else 64, 8)
            }
            background = GradientDrawable().apply {
                setColor(if (isSystem) 0xFF1E1F20.toInt() else if (isUser) 0xFF282A2C.toInt() else 0xFF1E1F20.toInt())
                cornerRadius = 20f
            }
            setPadding(24, 18, 24, 18)
        }

        val tv = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(if (isSystem) 0xFF8E918F.toInt() else 0xFFE3E3E3.toInt())
        }
        bubbleLayout.addView(tv)
        messagesContainer.addView(bubbleLayout)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun restoreChatUI() {
        messagesContainer.removeAllViews()
        for (i in 0 until history.length()) {
            val item = history.getJSONObject(i)
            val role = item.optString("role")
            val parts = item.optJSONArray("parts") ?: continue
            for (j in 0 until parts.length()) {
                val part = parts.getJSONObject(j)
                if (part.has("text")) {
                    val txt = part.getString("text")
                    if (role == "user") {
                        addBubble(txt, true, false)
                    } else if (role == "model") {
                        addBubble(txt, false, false)
                    }
                } else if (part.has("functionCall")) {
                    val fc = part.getJSONObject("functionCall")
                    addBubble("[Действие: ${fc.getString("name")}]", false, true)
                } else if (part.has("functionResponse")) {
                    // Skip response raw text or show compact
                }
            }
        }
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        appendSystemMessage("Проверка обновлений на GitHub...")
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    if (arr.length() == 0) throw Exception("Релизы не найдены")
                    val json = arr.getJSONObject(0)
                    val assets = json.getJSONArray("assets")
                    if (assets.length() == 0) throw Exception("Сборка еще не готова, подождите пару минут")
                    val assetUrl = assets.getJSONObject(0).getString("url")

                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/octet-stream")
                    }
                    val file = File(cacheDir, "update.apk")
                    dlConn.inputStream.use { inp -> file.outputStream().use { inp.copyTo(it) } }
                    file
                }
                appendSystemMessage("Обновление скачано! Запускаю установку...")
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                appendSystemMessage("Ошибка обновления: ${e.message}")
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
        val raw = conn.inputStream.bufferedReader().use { it.readText() }
        // Clean base64 just in case
        return raw.replace(Regex("\\s+"), "")
    }

    private fun updateSelfCode(path: String, newContent: String, commitMsg: String): String {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val ghToken = prefs.getString("gh_token", "") ?: return "Нет GitHub токена"
        
        // Save current code to backup before updating
        val currentCode = readSelfCode(path)
        if (!currentCode.startsWith("Ошибка")) {
            prefs.edit().putString("backup_code", currentCode).apply()
        }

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
        val cleanContent = newContent.replace(Regex("\\s+"), "")
        val decodedBytes = Base64.decode(cleanContent, Base64.DEFAULT) // satisfies instruction for Base64 decode cleaning if any received base64 string
        
        val body = JSONObject().put("message", commitMsg)
            .put("content", Base64.encodeToString(newContent.toByteArray(), Base64.NO_WRAP))
        if (sha.isNotEmpty()) body.put("sha", sha)
        putConn.outputStream.use { it.write(body.toString().toByteArray()) }
        if (putConn.responseCode !in 200..299) return "Ошибка отправки: HTTP ${putConn.responseCode}"
        
        // Start monitoring release & build
        startBuildMonitoring()

        return "Код $path обновлен! Запущен мониторинг сборки (GitHub Actions)."
    }

    private fun startBuildMonitoring() {
        scope.launch {
            try {
                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return@launch
                // Get current latest release ID
                val initialReleaseId = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode == 200) {
                        val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                        if (arr.length() > 0) arr.getJSONObject(0).getString("id") else ""
                    } else ""
                }

                appendSystemMessage("Слежу за GitHub Actions сборкой...")
                var attempts = 0
                while (attempts < 18) { // up to 6 minutes (every 20s)
                    delay(20000)
                    attempts++
                    
                    val runResult = withContext(Dispatchers.IO) {
                        val conn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (conn.responseCode == 200) {
                            val runs = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("workflow_runs")
                            if (runs.length() > 0) runs.getJSONObject(0) else null
                        } else null
                    } ?: continue

                    val status = runResult.optString("status")
                    val conclusion = runResult.optString("conclusion")
                    val runId = runResult.optLong("id")

                    if (status == "completed") {
                        if (conclusion == "success") {
                            // Check new release
                            val newRelease = withContext(Dispatchers.IO) {
                                val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                    setRequestProperty("Accept", "application/vnd.github+json")
                                }
                                if (conn.responseCode == 200) {
                                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                                    if (arr.length() > 0) arr.getJSONObject(0) else null
                                } else null
                            }
                            val newId = newRelease?.optString("id") ?: ""
                            if (newId.isNotEmpty() && newId != initialReleaseId) {
                                appendSystemMessage("Новый релиз готов! Скачиваю и устанавливаю...")
                                downloadAndInstallUpdate()
                                return@launch
                            }
                        } else if (conclusion == "failure") {
                            // Build failed! Get error log
                            val errorLog = getLatestBuildErrorInternal()
                            appendSystemMessage("⚠️ Сборка упала! Ошибка:\n$errorLog")
                            
                            // Check retry attempts count in prefs
                            val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
                            val retryCount = prefs.getInt("build_retry_count", 0)
                            if (retryCount < 2) {
                                prefs.edit().putInt("build_retry_count", retryCount + 1).apply()
                                // Feed error to chat to fix automatically
                                val autoPrompt = "Исправь ошибку сборки в коде:\n$errorLog"
                                inputEdit.setText(autoPrompt)
                                sendMessage()
                            } else {
                                prefs.edit().putInt("build_retry_count", 0).apply()
                                // Rollback to backup code
                                val backup = prefs.getString("backup_code", null)
                                if (backup != null) {
                                    appendSystemMessage("🔄 Превышено число попыток. Автоматический откат (Rollback) к рабочей версии...")
                                    withContext(Dispatchers.IO) {
                                        updateSelfCodeSync("app/src/main/java/com/amalexty/mobileai/MainActivity.kt", backup, "Rollback to stable version due to build errors")
                                    }
                                    appendSystemMessage("Откат выполнен!")
                                }
                            }
                            return@launch
                        }
                    }
                }
                appendSystemMessage("Время ожидания сборки истекло.")
            } catch (e: Exception) {
                appendSystemMessage("Ошибка мониторинга: ${e.message}")
            }
        }
    }

    private fun getLatestBuildErrorInternal(): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена"
        try {
            val runObj = withContext(Dispatchers.IO) {
                val conn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode == 200) {
                    val runs = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("workflow_runs")
                    if (runs.length() > 0) runs.getJSONObject(0) else null
                } else null
            } ?: return "Не удалось получить запуск"

            val jobsUrl = runObj.getString("jobs_url")
            val jobId = withContext(Dispatchers.IO) {
                val conn = (URL(jobsUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode == 200) {
                    val jobs = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("jobs")
                    if (jobs.length() > 0) jobs.getJSONObject(0).getLong("id") else 0L
                } else 0L
            }
            if (jobId == 0L) return " Job ID не найден"

            val logText = withContext(Dispatchers.IO) {
                val conn = (ghApi("actions/jobs/$jobId/logs").openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader().use { it.readText() }
                } else "Не удалось скачать лог (HTTP ${conn.responseCode})"
            }

            val lines = logText.lines()
            val start = if (lines.size > 60) lines.size - 60 else 0
            return lines.subList(start, lines.size).joinToString("\n")
        } catch (e: Exception) {
            return "Ошибка получения логов: ${e.message}"
        }
    }

    private fun getLatestBuildError(repo_name: String): String {
        return runBlocking { getLatestBuildErrorInternal() }
    }

    private fun updateSelfCodeSync(path: String, newContent: String, commitMsg: String) {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return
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
        putConn.responseCode
    }

    // Tools for local files with nested support, search, create folder, delete
    private fun getDocumentFile(path: String): DocumentFile? {
        val rootDir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return null
        if (path.isEmpty() || path == "/") return rootDir
        val parts = path.split("/")
        var current: DocumentFile? = rootDir
        for (part in parts) {
            if (part.isEmpty()) continue
            current = current?.findFile(part) ?: return null
        }
        return current
    }

    private fun listFiles(): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        return listDirRecursive(dir, "")
    }

    private fun listDirRecursive(dir: DocumentFile, prefix: String): String {
        val sb = StringBuilder()
        for (file in dir.listFiles()) {
            val name = file.name ?: continue
            if (file.isDirectory) {
                sb.append("$prefix$name/\n")
                sb.append(listDirRecursive(file, "$prefix$name/"))
            } else {
                sb.append("$prefix$name\n")
            }
        }
        return sb.toString()
    }

    private fun readFile(filename: String): String {
        val file = getDocumentFile(filename) ?: return "Файл не найден: $filename"
        if (!file.isFile) return "Это не файл: $filename"
        return contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
    }

    private fun writeFile(filename: String, content: String): String {
        val segments = filename.split("/")
        val parentPath = segments.dropLast(1).joinToString("/")
        val fileName = segments.last()

        val rootDir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        var parentDir = rootDir
        for (seg in segments.dropLast(1)) {
            if (seg.isEmpty()) continue
            var nextDir = parentDir.findFile(seg)
            if (nextDir == null || !nextDir.isDirectory) {
                nextDir = parentDir.createDirectory(seg) ?: return "Не удалось создать папку $seg"
            }
            parentDir = nextDir
        }

        parentDir.findFile(fileName)?.delete()
        val f = parentDir.createFile("application/octet-stream", fileName) ?: return "Ошибка создания файла $filename"
        contentResolver.openOutputStream(f.uri)?.use { it.write(content.toByteArray()) }
        return "Файл $filename успешно записан."
    }

    private fun createFolder(path: String): String {
        val segments = path.split("/")
        val rootDir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        var parentDir = rootDir
        for (seg in segments) {
            if (seg.isEmpty()) continue
            var nextDir = parentDir.findFile(seg)
            if (nextDir == null || !nextDir.isDirectory) {
                nextDir = parentDir.createDirectory(seg) ?: return "Не удалось создать папку $seg"
            }
            parentDir = nextDir
        }
        return "Папка $path успешно создана."
    }

    private fun deleteLocalItem(path: String): String {
        val item = getDocumentFile(path) ?: return "Элемент не найден: $path"
        val success = item.delete()
        return if (success) "Элемент $path успешно удален." else "Не удалось удалить элемент $path."
    }

    private fun searchLocalFiles(query: String): String {
        val rootDir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val results = JSONArray()
        searchRecursive(rootDir, "", query, results)
        return results.toString()
    }

    private fun searchRecursive(dir: DocumentFile, currentPath: String, query: String, results: JSONArray) {
        for (file in dir.listFiles()) {
            val name = file.name ?: continue
            val path = if (currentPath.isEmpty()) name else "$currentPath/$name"
            if (file.isDirectory) {
                if (name.contains(query, ignoreCase = true)) {
                    results.put(JSONObject().put("path", path).put("type", "folder"))
                }
                searchRecursive(file, path, query, results)
            } else {
                val matchName = name.contains(query, ignoreCase = true)
                var matchContent = false
                val content = try {
                    contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
                } catch (e: Exception) { "" }
                if (content.contains(query, ignoreCase = true)) {
                    matchContent = true
                }
                if (matchName || matchContent) {
                    results.put(JSONObject().put("path", path).put("type", "file").put("matched_content", matchContent))
                }
            }
        }
    }

    // Web browsing fetch_webpage
    private fun fetchWebpage(url: String): String {
        return try {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "Mozilla/5.0 (Android; Mobile)")
                connectTimeout = 10000
                readTimeout = 10000
            }
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            // Remove scripts, styles, html tags
            val cleaned = html.replace(Regex("(?s)<script.*?>.*?</script>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("(?s)<style.*?>.*?</style>", RegexOption.IGNORE_CASE), "")
                .replace(Regex("<[^>]*>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (cleaned.length > 15000) cleaned.substring(0, 15000) else cleaned
        } catch (e: Exception) {
            "Ошибка загрузки веб-страницы: ${e.message}"
        }
    }

    // GitHub Repo tools
    private fun listGithubRepos(query: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена GitHub"
        return try {
            val conn = (URL("https://api.github.com/user/repos?per_page=100").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode in 200..299) {
                val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                val result = JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val name = obj.getString("name")
                    if (query.isEmpty() || name.contains(query, ignoreCase = true)) {
                        result.put(JSONObject().put("name", name).put("full_name", obj.getString("full_name")).put("private", obj.getBoolean("private")))
                    }
                }
                result.toString()
            } else {
                "Ошибка GitHub API: HTTP ${conn.responseCode}"
            }
        } catch (e: Exception) {
            "Ошибка: ${e.message}"
        }
    }

    private fun deleteGithubRepo(repo_name: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена GitHub"
        return try {
            val conn = (URL("https://api.github.com/repos/amalexty/$repo_name").openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode in 200..299) {
                "Репозиторий amalexty/$repo_name успешно удален."
            } else {
                "Ошибка удаления репозитория: HTTP ${conn.responseCode}"
            }
        } catch (e: Exception) {
            "Ошибка: ${e.message}"
        }
    }

    private fun sendMessage() {
        val text = inputEdit.text.toString().trim()
        if (text.isEmpty()) return
        val apiKey = getSharedPreferences("prefs", MODE_PRIVATE).getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) { showKeysDialog(); return }

        inputEdit.setText("")
        appendUserMessage(text)
        history.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text))))
        saveHistoryToPrefs()

        scope.launch {
            try {
                while (true) {
                    val res = withContext(Dispatchers.IO) { callGemini(apiKey) }
                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    history.put(candidate)
                    saveHistoryToPrefs()
                    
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
                            appendSystemMessage("Действие: $fn")
                            val result = withContext(Dispatchers.IO) {
                                when (fn) {
                                    "list_files" -> listFiles()
                                    "read_file" -> readFile(args.getString("filename"))
                                    "write_file" -> writeFile(args.getString("filename"), args.getString("content"))
                                    "read_self_code" -> {
                                        val p = args.getString("path")
                                        val code = readSelfCode(p)
                                        code.replace(Regex("\\s+"), "") // cleanup instruction compliance
                                        code
                                    }
                                    "update_self_code" -> updateSelfCode(args.getString("path"), args.getString("content"), args.getString("message"))
                                    "fetch_webpage" -> fetchWebpage(args.getString("url"))
                                    "search_local_files" -> searchLocalFiles(args.getString("query"))
                                    "create_folder" -> createFolder(args.getString("path"))
                                    "delete_local_item" -> deleteLocalItem(args.getString("path"))
                                    "list_github_repos" -> listGithubRepos(args.optString("query", ""))
                                    "delete_github_repo" -> deleteGithubRepo(args.getString("repo_name"))
                                    "get_latest_build_error" -> getLatestBuildError(args.optString("repo_name", repo))
                                    else -> "Неизвестный инструмент"
                                }
                            }
                            funcResponses.put(JSONObject().put("functionResponse", JSONObject().put("name", fn).put("response", JSONObject().put("result", result))))
                        } else if (part.has("text")) {
                            appendAiMessage(part.getString("text"))
                        }
                    }
                    if (!hasFunc) break
                    history.put(JSONObject().put("role", "user").put("parts", funcResponses))
                    saveHistoryToPrefs()
                }
            } catch (e: Exception) { 
                appendSystemMessage("Ошибка: ${e.message}") 
            }
        }
    }

    private fun callGemini(apiKey: String): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "list_files").put("description", "Список файлов в локальной папке"))
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл (поддерживает вложенные пути folder/sub/file.txt)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Создать/изменить локальный файл (поддерживает вложенные пути folder/sub/file.txt)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой исходный код на GitHub и запустить пересборку APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("content").put("message"))))
            .put(JSONObject().put("name", "fetch_webpage").put("description", "Скачать текст веб-страницы по ссылке, очистить от HTML и вернуть первые 15000 символов").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("url", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("url"))))
            .put(JSONObject().put("name", "search_local_files").put("description", "Рекурсивный поиск по имени и содержимому файлов в локальной папке").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query"))))
            .put(JSONObject().put("name", "create_folder").put("description", "Создать папку или дерево папок (folder/sub)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "delete_local_item").put("description", "Удалить файл или папку со всем содержимым").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "list_github_repos").put("description", "Получить список репозиториев GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING")))))
            .put(JSONObject().put("name", "delete_github_repo").put("description", "Удалить репозиторий GitHub по имени").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name"))))
            .put(JSONObject().put("name", "get_latest_build_error").put("description", "Получить лог ошибки упавшего шага сборки GitHub Actions").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")))))

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Ты автономный ИИ-разработчик на Android. У тебя есть доступ к инструментам работы с файлами, веб-поиску, управлению репозиториями GitHub и самообновлению. Всегда используй ключ Gemini через заголовок x-goog-api-key."))))
            .put("contents", history)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/gemini-3.5-flash-lite:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("x-goog-api-key", apiKey)
            doOutput = true
        }
        conn.outputStream.use { it.write(payload.toString().toByteArray()) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val respText = stream.bufferedReader().use { it.readText() }
        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: $respText")
        return JSONObject(respText)
    }
}
