package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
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

    private val speechResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!matches.isNullOrEmpty()) {
                inputEdit.setText(matches[0])
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }

        // Загрузка истории чата
        prefs.getString("chat_history", null)?.let {
            try {
                val savedArray = JSONArray(it)
                for (i in 0 until savedArray.length()) {
                    history.put(savedArray.get(i))
                }
            } catch (_: Exception) {}
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(0xFF131314.toInt()) }
        
        // Верхнее меню в стиле Google Gemini
        val topBar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(12, 12, 12, 12); setBackgroundColor(0xFF1E1F20.toInt()); gravity = Gravity.CENTER_VERTICAL }

        val btnKeys = Button(this).apply { text = "Ключи"; setOnClickListener { showKeysDialog() } }
        val btnFolder = Button(this).apply { text = "Папка"; setOnClickListener { pickFolder.launch(null) } }
        val btnPreview = Button(this).apply { text = "Тест"; setOnClickListener { togglePreview() } }
        val btnNewChat = Button(this).apply { text = "Новый чат"; setOnClickListener { clearChatHistory() } }
        val btnUpdate = Button(this).apply { text = "Обновить"; setOnClickListener { downloadAndInstallUpdate() } }
        
        topBar.addView(btnKeys); topBar.addView(btnFolder); topBar.addView(btnPreview); topBar.addView(btnNewChat); topBar.addView(btnUpdate)

        statusLabel = TextView(this).apply { setTextColor(0xFFAAAAAA.toInt()); setPadding(20, 6, 20, 6); textSize = 12f }
        updateStatus()

        // Лента сообщений
        messagesContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 16, 16, 16) }
        scrollView = ScrollView(this).apply { layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f); addView(messagesContainer) }

        // Восстановление отображения истории в ленте
        rebuildChatUI()

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        // Нижняя панель ввода в виде скругленной капсулы
        val bottomBarWrapper = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 12, 16, 16); setBackgroundColor(0xFF131314.toInt()) }
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundDrawable(GradientDrawable().apply {
                setColor(0xFF1E1F20.toInt())
                cornerRadius = 32f * resources.displayMetrics.density
            })
            setPadding(12, 6, 12, 6)
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnMic = Button(this).apply {
            text = "🎤"
            textSize = 18f
            background = null
            setOnClickListener { startVoiceInput() }
        }

        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            hint = "Спросите меня о чем угодно..."
            setHintTextColor(0xFF8E918F.toInt())
            setTextColor(0xFFE3E3E3.toInt())
            background = null
            setPadding(12, 12, 12, 12)
            textSize = 16f
        }

        val btnSend = Button(this).apply {
            text = "↑"
            textSize = 20f
            setTextColor(0xFF131314.toInt())
            background = GradientDrawable().apply {
                setColor(0xFFA8C7FA.toInt())
                shape = GradientDrawable.OVAL
            }
            layoutParams = LinearLayout.LayoutParams(40, 40).apply { width = 100; height = 100 }
            setOnClickListener { sendMessage() }
        }

        capsule.addView(btnMic)
        capsule.addView(inputEdit)
        capsule.addView(btnSend)
        bottomBarWrapper.addView(capsule)

        root.addView(topBar)
        root.addView(statusLabel)
        root.addView(scrollView)
        root.addView(webView)
        root.addView(bottomBarWrapper)
        setContentView(root)
    }

    private fun startVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите ваш запрос...")
        }
        try {
            speechResultLauncher.launch(intent)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Голосовой ввод недоступен на этом устройстве", Toast.LENGTH_SHORT).show()
        }
    }

    private fun saveChatHistory() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("chat_history", history.toString()).apply()
    }

    private fun clearChatHistory() {
        history.put(JSONArray()) // очищаем структуру
        // Пересоздаем JSONArray заново
        while (history.length() > 0) history.remove(0)
        getSharedPreferences("prefs", MODE_PRIVATE).edit().remove("chat_history").apply()
        messagesContainer.removeAllViews()
        appendMessageUI("Готов! История очищена.", "system")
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
        val indexFile = dir?.findFile("index.html")
        if (indexFile == null) { Toast.makeText(this, "index.html не найден", Toast.LENGTH_SHORT).show(); return }
        val html = contentResolver.openInputStream(indexFile.uri)?.bufferedReader()?.use { it.readText() } ?: ""
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun appendMessageUI(text: String, sender: String) {
        val bubble = TextView(this).apply {
            this.text = text
            textSize = 15f
            setPadding(28, 20, 28, 20)
            val params = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            params.setMargins(0, 8, 0, 8)

            val bg = GradientDrawable().apply { cornerRadius = 20f * resources.displayMetrics.density }

            when (sender) {
                "user" -> {
                    bg.setColor(0xFF282A2C.toInt())
                    setTextColor(0xFFE3E3E3.toInt())
                    params.gravity = Gravity.END
                }
                "ai" -> {
                    bg.setColor(0xFF1E1F20.toInt())
                    setTextColor(0xFFE3E3E3.toInt())
                    params.gravity = Gravity.START
                }
                else -> { // system / action
                    bg.setColor(0xFF222426.toInt())
                    setTextColor(0xFFA8C7FA.toInt())
                    params.gravity = Gravity.CENTER_HORIZONTAL
                    textSize = 13f
                }
            }
            background = bg
            layoutParams = params
        }
        messagesContainer.addView(bubble)
        scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun rebuildChatUI() {
        messagesContainer.removeAllViews()
        for (i in 0 until history.length()) {
            try {
                val item = history.getJSONObject(i)
                val role = item.optString("role")
                val parts = item.optJSONArray("parts") ?: continue
                for (j in 0 until parts.length()) {
                    val p = parts.getJSONObject(j)
                    if (p.has("text")) {
                        val txt = p.getString("text")
                        if (role == "user") appendMessageUI(txt, "user")
                        else appendMessageUI(txt, "ai")
                    } else if (p.has("functionCall")) {
                        val fc = p.getJSONObject("functionCall")
                        appendMessageUI("[Действие: ${fc.getString("name")}]", "system")
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        appendMessageUI("[Проверка обновлений на GitHub...]", "system")
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                    if (arr.length() == 0) throwException("Релизы не найдены")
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
                appendMessageUI("[Обновление скачано! Запускаю установку...]", "system")
                val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            } catch (e: Exception) {
                appendMessageUI("Ошибка обновления: ${e.message}", "system")
            }
        }
    }

    private fun throwException(msg: String): Nothing = throw Exception(msg)

    // ИНСТРУМЕНТЫ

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
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val ghToken = prefs.getString("gh_token", "") ?: return "Нет GitHub токена"

        // Сохранение бэкапа перед обновлением
        try {
            val currentCode = readSelfCode(path)
            if (!currentCode.startsWith("Ошибка чтения")) {
                prefs.edit().putString("backup_code", currentCode).apply()
            }
        } catch (_: Exception) {}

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
        
        // Запуск мониторинга автообновления и саморемонта
        startReleaseWatcher()

        return "Код $path обновлен! Запущен мониторинг сборки (автоматическая проверка каждые 20 сек)."
    }

    private fun startReleaseWatcher() {
        scope.launch(Dispatchers.IO) {
            try {
                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return@launch
                // 1. Получаем текущий ID верхнего релиза до сборки
                var initialReleaseId = ""
                try {
                    val conn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode == 200) {
                        val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                        if (arr.length() > 0) initialReleaseId = arr.getJSONObject(0).getString("id")
                    }
                } catch (_: Exception) {}

                withContext(Dispatchers.Main) { appendMessageUI("[Мониторинг сборки: ожидание запуска Actions...]", "system") }

                var attemptCount = 0
                val maxAttempts = 18 // 18 * 20 сек = 6 минут

                for (attempt in 1..maxAttempts) {
                    delay(20000) // 20 секунд
                    try {
                        val runsConn = (ghApi("actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (runsConn.responseCode != 200) continue
                        val runsJson = JSONObject(runsConn.inputStream.bufferedReader().use { it.readText() })
                        val runsArr = runsJson.getJSONArray("workflow_runs")
                        if (runsArr.length() == 0) continue
                        val runObj = runsArr.getJSONObject(0)
                        val status = runObj.optString("status") // queued, in_progress, completed
                        val conclusion = runObj.optString("conclusion") // success, failure, etc.

                        if (status == "completed") {
                            if (conclusion == "success") {
                                // Проверяем появился ли новый релиз
                                val relConn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                    setRequestProperty("Accept", "application/vnd.github+json")
                                }
                                if (relConn.responseCode == 200) {
                                    val relArr = JSONArray(relConn.inputStream.bufferedReader().use { it.readText() })
                                    if (relArr.length() > 0) {
                                        val latestRel = relArr.getJSONObject(0)
                                        val newId = latestRel.getString("id")
                                        if (newId != initialReleaseId) {
                                            // Новый релиз готов! Скачиваем и устанавливаем
                                            withContext(Dispatchers.Main) { appendMessageUI("[Сборка успешна! Загрузка нового APK...]", "system") }
                                            val assets = latestRel.getJSONArray("assets")
                                            if (assets.length() > 0) {
                                                val assetUrl = assets.getJSONObject(0).getString("url")
                                                val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                                    setRequestProperty("Accept", "application/octet-stream")
                                                }
                                                val apkFile = File(cacheDir, "update.apk")
                                                dlConn.inputStream.use { inp -> apkFile.outputStream().use { inp.copyTo(it) } }
                                                
                                                withContext(Dispatchers.Main) {
                                                    val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.provider", apkFile)
                                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                                        setDataAndType(uri, "application/vnd.android.package-archive")
                                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                                                    }
                                                    startActivity(intent)
                                                }
                                                return@launch
                                            }
                                        }
                                    }
                                }
                            } else if (conclusion == "failure") {
                                attemptCount++
                                val errorLog = getLatestBuildError(repo)
                                withContext(Dispatchers.Main) {
                                    appendMessageUI("[Сборка упала (попытка $attemptCount/2)! Ошибка:\n$errorLog]", "system")
                                }
                                if (attemptCount <= 2) {
                                    // Автоматически отправляем ошибку в чат для саморемонта
                                    withContext(Dispatchers.Main) {
                                        inputEdit.setText("Сборка APK упала на GitHub Actions с ошибкой:\n$errorLog\nИсправь код в MainActivity.kt, чтобы исправить ошибку.")
                                        sendMessage()
                                    }
                                    return@launch
                                } else {
                                    // Откат (Rollback)
                                    val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
                                    val backup = prefs.getString("backup_code", null)
                                    if (backup != null) {
                                        withContext(Dispatchers.Main) { appendMessageUI("[Превышено число попыток. Выполняю откат к стабильной версии (Rollback)...]", "system") }
                                        updateSelfCode("app/src/main/java/com/amalexty/mobileai/MainActivity.kt", backup, "Auto-rollback to stable version")
                                    }
                                    return@launch
                                }
                            }
                        }
                    } catch (_: Exception) {}
                }
            } catch (_: Exception) {}
        }
    }

    private fun getLatestBuildError(repoName: String): String {
        try {
            val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена"
            val runsConn = (URL("https://api.github.com/repos/$repoName/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (runsConn.responseCode != 200) return "Не удалось получить список runs"
            val runObj = JSONArray(JSONObject(runsConn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("workflow_runs")).getJSONObject(0)
            val jobsUrl = runObj.getString("jobs_url")

            val jobsConn = (URL(jobsUrl).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (jobsConn.responseCode != 200) return "Не удалось получить jobs"
            val jobsArr = JSONObject(jobsConn.inputStream.bufferedReader().use { it.readText() }).getJSONArray("jobs")
            if (jobsArr.length() == 0) return "Jobs пусты"
            
            // Ищем упавший шаг или берем первый
            var jobId = ""
            for (i in 0 until jobsArr.length()) {
                val j = jobsArr.getJSONObject(i)
                if (j.optString("conclusion") == "failure") {
                    jobId = j.getString("id")
                    break
                }
            }
            if (jobId.isEmpty()) jobId = jobsArr.getJSONObject(0).getString("id")

            val logConn = (URL("https://api.github.com/repos/$repoName/actions/jobs/$jobId/logs").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (logConn.responseCode !in 200..299) return "Не удалось скачать лог (HTTP ${logConn.responseCode})"
            val logText = logConn.inputStream.bufferedReader().use { it.readText() }
            val lines = logText.lines()
            return lines.takeLast(60).joinToString("\n")
        } catch (e: Exception) {
            return "Ошибка при чтении лога: ${e.message}"
        }
    }

    private fun fetchWebpage(urlStr: String): String {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "Mozilla/5.0")
                connectTimeout = 8000
                readTimeout = 8000
            }
            val html = conn.inputStream.bufferedReader().use { it.readText() }
            // Очистка от HTML тегов
            val clean = html.replace(Regex("<script[^>]*?>[\\s\\S]*?</script>|<style[^>]*?>[\\s\\S]*?</style>|<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            return if (clean.length > 15000) clean.substring(0, 15000) else clean
        } catch (e: Exception) {
            return "Ошибка загрузки веб-страницы: ${e.message}"
        }
    }

    private fun searchLocalFiles(query: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val results = mutableListOf<String>()
        searchRecursive(dir, "", query.lowercase(), results)
        return if (results.isEmpty()) "Ничего не найдено" else results.take(30).joinToString("\n")
    }

    private fun searchRecursive(currDir: DocumentFile, path: String, query: String, results: MutableList<String>) {
        for (f in currDir.listFiles()) {
            val name = f.name ?: continue
            val relPath = if (path.isEmpty()) name else "$path/$name"
            if (f.isDirectory) {
                if (name.lowercase().contains(query)) results.add("Dir: $relPath")
                searchRecursive(f, relPath, query, results)
            } else {
                var matched = name.lowercase().contains(query)
                if (!matched) {
                    try {
                        val content = contentResolver.openInputStream(f.uri)?.bufferedReader()?.use { it.readText() } ?: ""
                        if (content.lowercase().contains(query)) matched = true
                    } catch (_: Exception) {}
                }
                if (matched) results.add("File: $relPath")
            }
        }
    }

    private fun createFolder(path: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val parts = path.split("/")
        var curr = dir
        for (p in parts) {
            if (p.isEmpty()) continue
            var found = curr.findFile(p)
            if (found == null || !found.isDirectory) {
                found = curr.createDirectory(p) ?: return "Не удалось создать папку $p"
            }
            curr = found
        }
        return "Папка $path успешно создана."
    }

    private fun deleteLocalItem(path: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val parts = path.split("/")
        var curr: DocumentFile? = dir
        for (i in 0 until parts.size - 1) {
            curr = curr?.findFile(parts[i])
            if (curr == null || !curr.isDirectory) return "Путь не найден"
        }
        val target = curr?.findFile(parts.last()) ?: return "Элемент не найден"
        val success = target.delete()
        return if (success) "Элемент $path успешно удален." else "Не удалось удалить элемент $path."
    }

    private fun listFiles(): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val list = mutableListOf<String>()
        listRecursive(dir, "", list)
        return if (list.isEmpty()) "Папка пуста" else list.take(50).joinToString(", ")
    }

    private fun listRecursive(currDir: DocumentFile, path: String, list: MutableList<String>) {
        for (f in currDir.listFiles()) {
            val name = f.name ?: continue
            val relPath = if (path.isEmpty()) name else "$path/$name"
            if (f.isDirectory) {
                listRecursive(f, relPath, list)
            } else {
                list.add(relPath)
            }
        }
    }

    private fun readFile(path: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val parts = path.split("/")
        var curr: DocumentFile? = dir
        for (i in 0 until parts.size - 1) {
            curr = curr?.findFile(parts[i])
            if (curr == null || !curr.isDirectory) return "Путь не найден"
        }
        val file = curr?.findFile(parts.last()) ?: return "Файл не найден"
        return contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
    }

    private fun writeFile(path: String, content: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val parts = path.split("/")
        var curr = dir
        for (i in 0 until parts.size - 1) {
            val p = parts[i]
            if (p.isNotEmpty()) {
                var found = curr.findFile(p)
                if (found == null || !found.isDirectory) {
                    found = curr.createDirectory(p) ?: return "Не удалось создать папку $p"
                }
                curr = found
            }
        }
        val fileName = parts.last()
        curr.findFile(fileName)?.delete()
        val f = curr.createFile("application/octet-stream", fileName) ?: return "Ошибка записи файла"
        contentResolver.openOutputStream(f.uri)?.use { it.write(content.toByteArray()) }
        return "Файл $path сохранен."
    }

    private fun listGithubRepos(query: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена"
        val conn = (URL("https://api.github.com/user/repos?per_page=100").openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        if (conn.responseCode != 200) return "Ошибка GitHub API: HTTP ${conn.responseCode}"
        val arr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
        val res = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val name = r.getString("name")
            if (query.isEmpty() || name.lowercase().contains(query.lowercase())) {
                res.add(name)
            }
        }
        return if (res.isEmpty()) "Репозитории не найдены" else res.joinToString(", ")
    }

    private fun deleteGithubRepo(repoName: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет токена"
        val conn = (URL("https://api.github.com/repos/amalexty/$repoName").openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            setRequestProperty("Authorization", "Bearer $ghToken")
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        if (conn.responseCode in 200..299) return "Репозиторий amalexty/$repoName успешно удален."
        return "Не удалось удалить репозиторий: HTTP ${conn.responseCode}"
    }

    private fun sendMessage() {
        val text = inputEdit.text.toString().trim()
        if (text.isEmpty()) return
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val apiKey = prefs.getString("api_key", "") ?: ""
        if (apiKey.isEmpty()) { showKeysDialog(); return }

        inputEdit.setText("")
        appendMessageUI(text, "user")
        
        val userMsgObj = JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))
        history.put(userMsgObj)
        saveChatHistory()

        scope.launch {
            try {
                while (true) {
                    val res = withContext(Dispatchers.IO) { callGemini(apiKey) }
                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    history.put(candidate)
                    saveChatHistory()
                    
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
                            appendMessageUI("[Действие: $fn]", "system")
                            
                            val result = withContext(Dispatchers.IO) {
                                when (fn) {
                                    "fetch_webpage" -> fetchWebpage(args.getString("url"))
                                    "search_local_files" -> searchLocalFiles(args.getString("query"))
                                    "create_folder" -> createFolder(args.getString("path"))
                                    "delete_local_item" -> deleteLocalItem(args.getString("path"))
                                    "list_files" -> listFiles()
                                    "read_file" -> readFile(args.getString("filename"))
                                    "write_file" -> writeFile(args.getString("filename"), args.getString("content"))
                                    "read_self_code" -> readSelfCode(args.getString("path"))
                                    "update_self_code" -> updateSelfCode(args.getString("path"), args.getString("content"), args.getString("message"))
                                    "list_github_repos" -> listGithubRepos(args.optString("query", ""))
                                    "delete_github_repo" -> deleteGithubRepo(args.getString("repo_name"))
                                    "get_latest_build_error" -> getLatestBuildError(args.getString("repo_name"))
                                    else -> "Неизвестная функция"
                                }
                            }
                            funcResponses.put(JSONObject().put("functionResponse", JSONObject().put("name", fn).put("response", JSONObject().put("result", result))))
                        } else if (part.has("text")) {
                            val aiText = part.getString("text")
                            appendMessageUI(aiText, "ai")
                        }
                    }
                    if (!hasFunc) break
                    val funcRespMsg = JSONObject().put("role", "user").put("parts", funcResponses)
                    history.put(funcRespMsg)
                    saveChatHistory()
                }
            } catch (e: Exception) {
                appendMessageUI("Ошибка: ${e.message}", "system")
            }
        }
    }

    private fun callGemini(apiKey: String): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "fetch_webpage").put("description", "Скачать текст веб-страницы по ссылке (очищенный от HTML, первые 15000 символов)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("url", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("url"))))
            .put(JSONObject().put("name", "search_local_files").put("description", "Рекурсивный поиск по имени и тексту внутри файлов рабочей папки").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query"))))
            .put(JSONObject().put("name", "create_folder").put("description", "Создать папку (поддерживает вложенные пути вроде folder/sub)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "delete_local_item").put("description", "Удалить файл или папку со всем содержимым по пути").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "list_files").put("description", "Список всех файлов в локальной папке (включая вложенные)"))
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл (поддерживает вложенные пути)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Создать/изменить локальный файл (поддерживает вложенные пути)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub. Главный файл: app/src/main/java/com/amalexty/mobileai/MainActivity.kt, конфиг сборки: app/build.gradle.kts").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой исходный код на GitHub и запустить пересборку APK").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("content").put("message"))))
            .put(JSONObject().put("name", "list_github_repos").put("description", "Список репозиториев на GitHub с фильтром по query").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING")))))
            .put(JSONObject().put("name", "delete_github_repo").put("description", "Удалить репозиторий на GitHub по имени (amalexty/repo_name)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name"))))
            .put(JSONObject().put("name", "get_latest_build_error").put("description", "Получить последние 60 строк лога упавшей сборки GitHub Actions").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name"))))

        val payload = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", "Ты автономный ИИ-разработчик на Android. Ты можешь работать с локальными файлами, веб-страницами и репозиториями GitHub, а также улучшать и переписывать сам себя через read_self_code и update_self_code. Для всех запросов к generativelanguage.googleapis.com ключ передается строго в заголовок x-goog-api-key. Будь внимателен к деталям и структуре кода."))))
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
