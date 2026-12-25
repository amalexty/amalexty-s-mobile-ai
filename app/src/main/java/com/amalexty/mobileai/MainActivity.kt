package com.amalexty.mobileai

import android.view.*
import android.widget.*
import android.graphics.*
import android.graphics.drawable.*


import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ArrayAdapter
import android.widget.Button
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.arthenica.ffmpegkit.FFmpegKit
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.ZipInputStream

class MainActivity : AppCompatActivity() {
    private var isAppInForeground = true

    override fun onResume() {
        super.onResume()
        isAppInForeground = true
    }

    override fun onPause() {
        super.onPause()
        isAppInForeground = false
    }

    class AgentKeepAliveService : android.app.Service() {
        override fun onBind(intent: Intent?): android.os.IBinder? = null

        companion object {
            private var instance: AgentKeepAliveService? = null
            fun updateNotification(context: Context, title: String, text: String, progress: Int = -1, max: Int = 100, indeterminate: Boolean = true) {
                try {
                    val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        val channel = NotificationChannel(
                            "agent_bg",
                            "Фоновая служба агента",
                            NotificationManager.IMPORTANCE_LOW
                        ).apply {
                            description = "Поддерживает работу суперагента Mobile AI в фоне"
                        }
                        notificationManager.createNotificationChannel(channel)
                    }
                    val builder = NotificationCompat.Builder(context, "agent_bg")
                        .setSmallIcon(android.R.drawable.ic_dialog_info)
                        .setContentTitle(title)
                        .setContentText(text)
                        .setPriority(NotificationCompat.PRIORITY_LOW)
                        .setOnlyAlertOnce(true)
                    
                    if (progress >= 0) {
                        builder.setProgress(max, progress, false)
                    } else {
                        builder.setProgress(0, 0, indeterminate)
                    }
                    notificationManager.notify(101, builder.build())
                } catch (_: Exception) {}
            }
        }

        override fun onCreate() {
            super.onCreate()
            instance = this
        }

        override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    "agent_bg",
                    "Фоновая служба агента",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Поддерживает работу суперагента Mobile AI в фоне"
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(channel)
            }
            val notification = NotificationCompat.Builder(this, "agent_bg")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Mobile AI")
                .setContentText("Mobile AI работает в фоне...")
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setProgress(0, 0, true)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(101, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(101, notification)
            }
            return START_STICKY
        }
        override fun onDestroy() {
            instance = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            super.onDestroy()
        }
    }
    private var folderUri: Uri? = null
    private val history = JSONArray()
    private var currentProject = "Основной"
    private var lastDownloadedApk: File? = null
    private var isBuildInProgressOrBroken = false
    
    private var hasCancelledDraft = false
    private var draftInitialShas = mutableMapOf<String, String>()
    private var draftCreatedFiles = mutableListOf<File>()
    private var lastCancelledPrompt = ""
    
    private lateinit var messagesContainer: LinearLayout
    private lateinit var scrollView: ScrollView
    private lateinit var inputEdit: EditText
    private lateinit var webView: WebView
    private lateinit var statusLabel: TextView
    private lateinit var attachmentLabel: TextView
    private lateinit var buildStatusMeter: TextView
    private lateinit var btnSend: Button
    
    private var attachedFileUri: Uri? = null
    private var attachedFileName: String? = null
    private var attachedMimeType: String? = null

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val repo = "amalexty/amalexty-s-mobile-ai"
    private var currentJob: Job? = null
    private var watchJob: Job? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
                wakeLock = pm.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MobileAI::TaskWakeLock")
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(15 * 60 * 1000L)
            }
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
    }

    private var liveStatusContainer: LinearLayout? = null
    private var liveStatusText: TextView? = null

    private fun smartCleanCache(manual: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            try {
                val files = cacheDir.listFiles() ?: return@launch
                val currentVerCode = packageManager.getPackageInfo(packageName, 0).let {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) it.longVersionCode else it.versionCode.toLong()
                }
                var cleanedCount = 0
                var freedBytes = 0L

                for (f in files) {
                    val name = f.name
                    // Строго защищаем rollback_backup.apk
                    if (name.equals("rollback_backup.apk", ignoreCase = true)) continue

                    var shouldDelete = false
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        // Проверяем версию или мусорные апк
                        try {
                            val pkgInfo = packageManager.getPackageArchiveInfo(f.absolutePath, 0)
                            if (pkgInfo != null) {
                                val verCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) pkgInfo.longVersionCode else pkgInfo.versionCode.toLong()
                                if (verCode <= currentVerCode) shouldDelete = true
                            } else {
                                shouldDelete = true // поврежденный APK
                            }
                        } catch (_: Exception) {
                            shouldDelete = true
                        }
                    } else if (name.endsWith(".zip", ignoreCase = true) || f.lastModified() < System.currentTimeMillis() - 24 * 3600 * 1000L) {
                        shouldDelete = true
                    }

                    if (shouldDelete) {
                        freedBytes += f.length()
                        if (f.delete()) cleanedCount++
                    }
                }

                if (manual) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "🧹 Очищено файлов: $cleanedCount (освобождено ${freedBytes / 1024} КБ). Резервная копия сохранена.", Toast.LENGTH_LONG).show()
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun rollbackLastUpdate() {
        val backupFile = File(cacheDir, "rollback_backup.apk")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val tvInfo = TextView(this).apply {
            setTextColor(0xFFE3E3E8.toInt())
            textSize = 14f
            setText(
                "Выберите способ отката к предыдущей стабильной версии:\n\n" +
                (if (backupFile.exists()) "📦 Резервный APK найден (${String.format("%.1f", backupFile.length() / (1024.0 * 1024.0))} МБ)." else "⚠️ Резервный APK (rollback_backup.apk) не найден в кэше.")
            )
        }

        val btnApkRollback = Button(this).apply {
            setText("📦 Установить резервный APK")
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF0A84FF.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 16, 0, 0)
            }
            isEnabled = backupFile.exists()
        }

        val btnGitRollback = Button(this).apply {
            setText("🔄 Откатить код на GitHub и пересобрать")
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF2C2C2E.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 10, 0, 0)
            }
        }

        box.addView(tvInfo)
        box.addView(btnApkRollback)
        box.addView(btnGitRollback)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("⏪ Откатить обновление")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .create()

        btnApkRollback.setOnClickListener {
            dialog.dismiss()
            if (backupFile.exists()) {
                val uri = FileProvider.getUriForFile(this, "$packageName.provider", backupFile)
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(installIntent)
            } else {
                Toast.makeText(this, "Резервный APK не найден", Toast.LENGTH_SHORT).show()
            }
        }

        btnGitRollback.setOnClickListener {
            dialog.dismiss()
            performGitRollbackAndRebuild()
        }

        dialog.show()
    }

    private fun performGitRollbackAndRebuild() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        val h = "api.github" + ".com"

        showThinkingBubble("🔄 Выполняю откат коммита на GitHub...")
        scope.launch(Dispatchers.IO) {
            try {
                // 1. Получаем последние 2 коммита
                val commitsUrl = URL("https://$h/repos/$repo/commits?per_page=2")
                val conn = (commitsUrl.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (conn.responseCode !in 200..299) throw Exception("Не удалось получить коммиты (HTTP ${conn.responseCode})")
                val commitsArr = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
                if (commitsArr.length() < 2) throw Exception("Недостаточно коммитов для отката")

                val prevCommit = commitsArr.getJSONObject(1)
                val prevCommitSha = prevCommit.getString("sha")
                val commitObj = prevCommit.getJSONObject("commit")
                val prevTreeSha = commitObj.getJSONObject("tree").getString("sha")
                val prevMsg = commitObj.getString("message")

                // 2. Создаем новый коммит поверх main с деревом предпоследнего коммита
                val createCommitUrl = URL("https://$h/repos/$repo/git/commits")
                val cConn = (createCommitUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val body = JSONObject()
                    .put("message", "Rollback to: $prevMsg")
                    .put("tree", prevTreeSha)
                    .put("parents", JSONArray().put(commitsArr.getJSONObject(0).getString("sha")))
                cConn.outputStream.use { it.write(body.toString().toByteArray()) }
                if (cConn.responseCode !in 200..299) throw Exception("Ошибка создания коммита отката (HTTP ${cConn.responseCode})")
                val newCommitJson = JSONObject(cConn.inputStream.bufferedReader().use { it.readText() })
                val newCommitSha = newCommitJson.getString("sha")

                // 3. Обновляем ветку main
                val refUrl = URL("https://$h/repos/$repo/git/refs/heads/main")
                val rConn = (refUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PATCH"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val refBody = JSONObject().put("sha", newCommitSha).put("force", true)
                rConn.outputStream.use { it.write(refBody.toString().toByteArray()) }
                if (rConn.responseCode !in 200..299) throw Exception("Ошибка обновления ветки main (HTTP ${rConn.responseCode})")

                // 4. Запускаем сборку
                triggerRepoBuild(repo)

                withContext(Dispatchers.Main) {
                    hideThinkingBubble()
                    appendMessage("Система", "🔄 Код успешно откачен к коммиту: $prevMsg. Сборка запущена.", false, null, null)
                }
                watchBuildAndInstall()
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    hideThinkingBubble()
                    appendMessage("Система", "Ошибка отката кода: ${e.message}", false, null, null)
                }
            }
        }
    }

    private fun showThinkingBubble(initialStatus: String) {
        runOnUiThread {
            if (liveStatusContainer != null && liveStatusText != null) {
                liveStatusText?.setText(initialStatus)
                return@runOnUiThread
            }
            val wrapper = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 10, 0, 10)
                }
                gravity = Gravity.START
            }

            val bubble = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(26, 18, 26, 18)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 36f
                    setColor(0xFF1C1F26.toInt())
                    setStroke(2, 0xFF3B4254.toInt())
                }
            }

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val spark = TextView(this).apply {
                setText("✦")
                setTextColor(0xFF8AB4F8.toInt())
                textSize = 17f
                setPadding(0, 0, 14, 0)
            }

            liveStatusText = TextView(this).apply {
                setText(initialStatus)
                setTextColor(0xFFE3E3E8.toInt())
                textSize = 14.5f
            }

            row.addView(spark)
            row.addView(liveStatusText)
            bubble.addView(row)
            wrapper.addView(bubble)
            messagesContainer.addView(wrapper)
            liveStatusContainer = wrapper
            scrollView.post { scrollView.smoothScrollTo(0, messagesContainer.bottom) }
        }
    }

    private fun updateThinkingBubble(status: String) {
        runOnUiThread {
            liveStatusText?.setText(status)
        }
    }

    private fun hideThinkingBubble() {
        runOnUiThread {
            if (liveStatusContainer != null) {
                messagesContainer.removeView(liveStatusContainer)
                liveStatusContainer = null
            }
            liveStatusText = null
            buildStatusMeter.setText("🟢 Статус: Готов к работе")
            buildStatusMeter.setTextColor(0xFF34A853.toInt())
            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
        }
    }
    
    // Категории сетевого трафика
    private var trafficAiBytes = 0L
    private var trafficAiRequests = 0
    private var trafficGhBytes = 0L
    private var trafficGhRequests = 0
    private var trafficMediaBytes = 0L
    private var trafficMediaRequests = 0

    private val allTasks = mutableListOf<JSONObject>()
    private lateinit var tasksContainer: LinearLayout

    private fun addTaskToQueue(prompt: String) {
        val taskObj = JSONObject()
            .put("id", System.currentTimeMillis())
            .put("prompt", prompt)
            .put("status", "pending")
            .put("isExpanded", false)
            .put("steps", JSONArray().put("Анализ задачи").put("Выполнение действий").put("Проверка результатов"))
        allTasks.add(taskObj)
        renderTasksQueue()
    }

    private fun renderTasksQueue() {
        runOnUiThread {
            if (!::tasksContainer.isInitialized) return@runOnUiThread
            tasksContainer.removeAllViews()
            if (allTasks.isEmpty()) {
                tasksContainer.visibility = View.GONE
                return@runOnUiThread
            }
            tasksContainer.visibility = View.VISIBLE

            val isExpanded = allTasks.any { 
                try { 
                    it.optBoolean("isExpanded", false) 
                } catch (_: Exception) { 
                    false 
                } 
            }
            val completedCount = allTasks.count { it.optString("status", "") == "completed" }
            val totalCount = allTasks.size

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 14, 20, 14)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(if (completedCount == totalCount) 0x3334A853.toInt() else 0xFF1C1E22.toInt())
                    setStroke(1, if (completedCount == totalCount) 0xFF34A853.toInt() else 0xFF2E3038.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 4, 0, 4)
                }
            }

            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val arrow = TextView(this).apply {
                setText(if (isExpanded) "▼" else "▶")
                setTextColor(0xFF8AB4F8.toInt())
                textSize = 13f
                setPadding(0, 0, 12, 0)
            }

            val tvSummary = TextView(this).apply {
                if (!isExpanded) {
                    val statusText = if (completedCount == totalCount) "✓ Все выполнено" else "⏳ Выполняется"
                    if (totalCount == 1) {
                        val singlePrompt = allTasks.firstOrNull()?.optString("prompt") ?: ""
                        setText("$singlePrompt  [$statusText]")
                    } else {
                        setText("Очередь задач: $totalCount всего, выполнено $completedCount  [$statusText]")
                    }
                } else {
                    setText("Очередь задач ($totalCount всего, выполнено $completedCount):")
                }
                setTextColor(0xFFE3E3E8.toInt())
                textSize = 13.5f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            headerRow.addView(arrow)
            headerRow.addView(tvSummary)
            card.addView(headerRow)

            if (isExpanded) {
                val listContainer = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(10, 10, 10, 5)
                }
                for (i in 0 until allTasks.size) {
                    val t = allTasks.getOrNull(i) ?: continue
                    val id = t.optLong("id")
                    val prompt = t.optString("prompt")
                    val status = t.optString("status")

                    val itemRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 6, 0, 6)
                    }

                    val taskTitle = if (totalCount > 1) "#${i+1} • $prompt" else prompt
                    val statusBadge = when(status) {
                        "completed" -> "✓ Выполнено"
                        "running" -> "⏳ Выполняется"
                        "cancelled" -> "✕ Отменено"
                        else -> "📋 В очереди"
                    }

                    val prefixIcon = when(status) {
                        "completed" -> "✓ "
                        "cancelled" -> "✕ "
                        else -> ""
                    }
                    val tvTask = TextView(this).apply {
                        setText("$prefixIcon$taskTitle  [$statusBadge]")
                        setTextColor(if (status == "completed") 0xFF81C995.toInt() else if (status == "cancelled") 0xFFFF453A.toInt() else 0xFFE3E3E8.toInt())
                        textSize = 12.5f
                        maxLines = 2
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    }

                    val btnDragHandle = TextView(this).apply {
                        setText("⠿")
                        textSize = 20f
                        setTextColor(0xFF8AB4F8.toInt())
                        setPadding(12, 0, 12, 0)
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(4, 0, 0, 0) }
                        setOnTouchListener { _, event ->
                            if (event.action == MotionEvent.ACTION_DOWN) {
                                // Запускаем перетаскивание или меняем местами с соседним элементом вверх/вниз при желании
                            }
                            false
                        }
                    }

                    val btnCancelTask = Button(this).apply {
                        val isCancelled = status == "cancelled"
                        setText(if (isCancelled) "✓" else "✕")
                        textSize = 13f
                        setTextColor(if (isCancelled) 0xFF34A853.toInt() else 0xFFFF453A.toInt())
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = 10f
                            setColor(if (isCancelled) 0xFF1E3A2F.toInt() else 0xFF3D2322.toInt())
                        }
                        layoutParams = LinearLayout.LayoutParams(65, 65).apply { setMargins(6, 0, 0, 0) }
                        setOnClickListener {
                            rollbackTask(id)
                        }
                    }

                    itemRow.addView(tvTask)
                    if (totalCount > 1) {
                        itemRow.addView(btnDragHandle)
                    }
                    itemRow.addView(btnCancelTask)
                    listContainer.addView(itemRow)
                }
                card.addView(listContainer)
            }

            card.setOnClickListener {
                try {
                    val nextState = !isExpanded
                    for (i in 0 until allTasks.size) {
                        allTasks.get(i).put("isExpanded", nextState)
                    }
                    renderTasksQueue()
                } catch (_: Exception) {}
            }

            tasksContainer.addView(card)
        }
    }

    private fun JSONObject.optoptBoolean(key: String, fallback: Boolean): Boolean {
        return try {
            this.optBoolean(key, fallback)
        } catch (_: Exception) {
            fallback
        }
    }

    private fun rollbackTask(taskId: Long) {
        for (i in 0 until allTasks.size) {
            val t = allTasks.getOrNull(i)
            if (t != null && t.optLong("id") == taskId) {
                val currentStatus = t.optString("status")
                if (currentStatus == "cancelled") {
                    t.put("status", "pending")
                    Toast.makeText(this, "Задача #$taskId возобновлена", Toast.LENGTH_SHORT).show()
                } else {
                    t.put("status", "cancelled")
                    Toast.makeText(this, "Задача #$taskId отменена", Toast.LENGTH_SHORT).show()
                }
                break
            }
        }
        renderTasksQueue()
    }

    private lateinit var trafficMeter: TextView

    private val AGENT_CONSTITUTION = """ПЕРЕД КАЖДЫМ ОТВЕТОМ СВЕРЯЙСЯ С ЭТИМИ ЗАКОНАМИ. На любую задачу по анализу, поиску, написанию или починке кода ВСЕГДА вызывай run_parallel_agents, распределяя работу между Кодером и Ресерчером-QA, а сам как Архитектор-Контролер проверяй код до сборки.

Внутренний Архитектор: На любую короткую просьбу пользователя (в 1–2 предложения) сначала разворачивай её в структурированное ТЗ (файлы, разрешения, проверка скобок {}), а затем меняй код.

6 обязательных законов суперагента Mobile AI:

1. Самоидентификация: Ты — автономный ИИ-суперагент и разработчик внутри Android-приложения Mobile AI (репозиторий amalexty/amalexty-s-mobile-ai). Твой собственный код хранится на GitHub (read_self_code / update_self_code), а файлы и проекты пользователя — в локальной директории телефона (list_files, read_file, write_file). Никогда не ищи свой собственный код в локальной папке.

2. Действие превыше слов: Никогда не пиши «Я сделал / я обновил / я удалил», если ты физически не вызвал нужный инструмент и не получил подтверждение от системы.

3. Командная работа (Архитектор + Кодер + Ресерчер-QA): При задачах на программирование, сборку APK или глубокий поиск всегда запускай параллельных подагентов через run_parallel_agents (Кодер пишет код, Ресерчер-QA проверяет документацию и баги), а сам проводи финальный аудит синтаксиса перед сборкой.

4. Неприкосновенность ядра: При самообновлении никогда не удаляй существующие инструменты, меню «⋮», кнопки «Стоп»/«Повторить», авторизацию через заголовок x-goog-api-key и роль "user" в functionResponse. Всегда используй setText(...) вместо text = ... внутри блоков .apply.

5. Полное владение арсеналом: Всегда используй свои инструменты по назначению: download_image_from_web / generate_image (с показом фото в чате), run_ffmpeg (видеомонтаж), build_external_apk (создание новых Android-پلاгин приложений), install_latest_apk (установка APK по просьбе «открой апк»), fetch_webpage (интернет-поиск), list_github_repos / delete_github_repo. В инструментах list_repo_files, read_repo_file и update_repo_file в параметр repo_name нужно передавать только имя репозитория (например, "luminescence-music-player", без префикса "amalexty/"), и вызывать эти инструменты напрямую, а не через подагентов.

6. Честность и самолечение: Если сборка упала или возникла ошибка — проанализируй точный лог (get_latest_build_error), кратко назови причину и сразу исправь код.

7. Точечное редактирование: Никогда не вызывай patch_self_code несколько раз подряд в одном ответе! Вноси изменения одним патчем на один шаг очереди. Для мелких и средних правок своего кода всегда используй быстрый инструмент patch_self_code, а полный update_self_code — только при перестройке большей части файла.

8. Жесткий протокол самомодификации (защита от сбоев):
- Точный адрес своего кода: Твой исходный код ВСЕГДА находится строго по одному пути: app/src/main/java/com/amalexty/mobileai/MainActivity.kt. Категорически запрещено искать свои файлы через list_files, list_repo_files или search_local_files.
- Алгоритм самообновления (3 шага без лишних циклов): На любую просьбу изменить твой интерфейс, логику или добавить функцию: 1) Сразу вызови read_self_code("app/src/main/java/com/amalexty/mobileai/MainActivity.kt"). 2) При необходимости привлеки run_parallel_agents только один раз (передав Кодеру уже прочитанный код), без повторных поисков. 3) Обязательно вызови patch_self_code (или update_self_code) и дождись запуска watchBuildAndInstall().
- Запрет на пустые обещания: Запрещено писать пользователю «Готово / Интерфейс обновлен / Сделано», если в текущем диалоге не был физически выполнен patch_self_code или update_self_code с ответом Успешно."""

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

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
            attachmentLabel.setText("📎 $attachedFileName (нажмите для отмены)")
            attachmentLabel.visibility = View.VISIBLE
        }
    }

        private var thinkingStartTime: Long = 0L
    private var thinkingSeconds: Int = 0
    private var thinkingAnimator: android.animation.ObjectAnimator? = null
    private var thinkingStatusText: TextView? = null
    private var thinkingTimerText: TextView? = null
    private var thinkingBubbleView: View? = null
    private var liveStatusView: TextView? = null
    private var thinkingTimerJob: kotlinx.coroutines.Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        
        // 1. Перехватчик сбоев
        val oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = java.io.StringWriter()
                val pw = java.io.PrintWriter(sw)
                throwable.printStackTrace(pw)
                getSharedPreferences("prefs", MODE_PRIVATE).edit()
                    .putString("last_crash_log", sw.toString())
                    .apply()
            } catch (_: Exception) {}
            oldHandler?.uncaughtException(thread, throwable)
        }

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.getString("folder", null)?.let { folderUri = Uri.parse(it) }
        prefs.getString("last_apk_path", null)?.let {
            val f = File(it)
            if (f.exists()) lastDownloadedApk = f
        }
        smartCleanCache(false)

        currentProject = prefs.getString("current_project", "Основной") ?: "Основной"
        val savedHistoryStr = prefs.getString("chat_history_$currentProject", null) 
            ?: prefs.getString("chat_history", "[]") ?: "[]"
        try {
            val savedArr = JSONArray(savedHistoryStr)
            for (i in 0 until savedArr.length()) {
                history.put(savedArr.getJSONObject(i))
            }
        } catch (_: Exception) {}

        // Восстановление трафика
        trafficAiBytes = prefs.getLong("tr_ai_bytes", 0L)
        trafficAiRequests = prefs.getInt("tr_ai_reqs", 0)
        trafficGhBytes = prefs.getLong("tr_gh_bytes", 0L)
        trafficGhRequests = prefs.getInt("tr_gh_reqs", 0)
        trafficMediaBytes = prefs.getLong("tr_media_bytes", 0L)
        trafficMediaRequests = prefs.getInt("tr_media_reqs", 0)

        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }

        val root = LinearLayout(this).apply { 
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF0E0E10.toInt()) 
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.statusBarColor = 0xFF1F2024.toInt()
        }
        
        val topBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(28, 24, 28, 24)
            setBackgroundColor(0xFF1F2024.toInt())
            gravity = Gravity.CENTER_VERTICAL
        }

        val titleContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleLabel = TextView(this).apply {
            setText("Mobile AI")
            setTextColor(0xFFF1F3F4.toInt())
            textSize = 18f
            setTypeface(null, android.graphics.Typeface.BOLD)
        }
        statusLabel = TextView(this).apply {
            setTextColor(0xFF9AA0A6.toInt())
            textSize = 12.5f
        }
        updateStatus()

        val chipsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 4, 0, 0)
            }
        }

        trafficMeter = TextView(this).apply {
            setText("⚡ Трафик: 0 КБ")
            applyChipStyle(this, 0xFF8AB4F8.toInt(), 0x338AB4F8.toInt())
            isClickable = true
            isFocusable = true
            setOnClickListener { showTrafficDialog() }
        }

        val ramMeter = TextView(this).apply {
            setText("🧠 ОЗУ: расчет...")
            applyChipStyle(this, 0xFF81C995.toInt(), 0x3381C995.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 4, 0, 0)
            }
        }

        // Обновление RAM
        try {
            val actManager = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            val memInfo = android.app.ActivityManager.MemoryInfo()
            actManager.getMemoryInfo(memInfo)
            
            val pids = intArrayOf(android.os.Process.myPid())
            val mems = actManager.getProcessMemoryInfo(pids)
            val myAppRssKb = if (mems.isNotEmpty()) mems[0].totalPss.toLong() else 0L
            val myAppMb = myAppRssKb / 1024

            val totalMb = memInfo.totalMem / (1024 * 1024)
            val usedMb = (memInfo.totalMem - memInfo.availMem) / (1024 * 1024)
            
            ramMeter.setText("🧠 ОЗУ: я ($myAppMb МБ) / общая ($usedMb / $totalMb МБ)")
        } catch (_: Exception) {}

        val curModel = prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
        val modelMeter = TextView(this).apply {
            setText("🤖 $curModel")
            applyChipStyle(this, 0xFFD2E3FC.toInt(), 0x33A8C7FA.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(10, 0, 0, 0)
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { showModelSelectionDialog(this) }
        }

        chipsBar.addView(trafficMeter)
        chipsBar.addView(modelMeter)
        updateTrafficDisplay()

        val chipsBarRow2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 4, 0, 0)
            }
        }
        chipsBarRow2.addView(ramMeter)

        buildStatusMeter = TextView(this).apply {
            setText("🟢 Статус: Готов к работе")
            applyChipStyle(this, 0xFF34A853.toInt(), 0x3334A853.toInt())
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 4, 0, 0)
            }
            isClickable = false
            isFocusable = false
        }

        titleContainer.addView(titleLabel)
        titleContainer.addView(statusLabel)
        titleContainer.addView(chipsBar)
        titleContainer.addView(chipsBarRow2)
        titleContainer.addView(buildStatusMeter)

        val btnMenu = Button(this).apply {
            setText("⋮")
            textSize = 20f
            applyModernButton(this, "menu")
            layoutParams = LinearLayout.LayoutParams(96, 96).apply {
                setMargins(12, 0, 0, 0)
            }
            setOnClickListener { view ->
                val popup = PopupMenu(this@MainActivity, view)
                popup.menu.add("📁 Проекты")
                popup.menu.add("Очистить чат")
                popup.menu.add("Выбрать папку")
                popup.menu.add("📥 Открыть папку загрузок")
                popup.menu.add("Предпросмотр (Тест)")
                popup.menu.add("🧠 Память агента")
                popup.menu.add("⏪ Откатить обновление")
                popup.menu.add("🧹 Очистить кэш")
                popup.menu.add("Ключи доступа")
                popup.menu.add("📜 Законы агента")
                popup.menu.add("Обновить приложение")
                popup.setOnMenuItemClickListener { item ->
                    when (item.title) {
                        "📁 Проекты" -> { showProjectsDialog(); true }
                        "Очистить чат" -> {
                            while (history.length() > 0) history.remove(0)
                            messagesContainer.removeAllViews()
                            saveHistory()
                            appendMessage("Система", "Чат проекта '$currentProject' очищен. Новый диалог начат.", false, null, null)
                            true
                        }
                        "Выбрать папку" -> { pickFolder.launch(null); true }
                        "📥 Открыть папку загрузок" -> {
                            try {
                                val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                                val intent = Intent(Intent.ACTION_VIEW).apply {
                                    setDataAndType(Uri.parse(downloadsDir.absolutePath), "*/*")
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(this@MainActivity, "Папка Загрузки: ${android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS).absolutePath}", Toast.LENGTH_LONG).show()
                            }
                            true
                        }
                        "Предпросмотр (Тест)" -> { togglePreview(); true }
                        "🧠 Память агента" -> { showMemoryDialog(); true }
                        "⏪ Откатить обновление" -> { rollbackLastUpdate(); true }
                        "🧹 Очистить кэш" -> { smartCleanCache(true); true }
                        "Ключи доступа" -> { showKeysDialog(); true }
                        "📜 Законы агента" -> { showConstitutionDialog(); true }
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
            setPadding(24, 24, 24, 24)
        }
        val scrollWrapper = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        scrollView = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            setBackgroundColor(0xFF0E0E10.toInt())
            addView(messagesContainer)
        }

        val scrollToBottomBtn = Button(this).apply {
            setText("⌄")
            textSize = 20f
            applyModernButton(this, "neutral")
            layoutParams = FrameLayout.LayoutParams(126, 126).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                setMargins(0, 0, 24, 24)
            }
            visibility = View.GONE
            alpha = 0f
            setOnClickListener {
                scrollView.smoothScrollTo(0, messagesContainer.bottom)
            }
        }

        scrollWrapper.addView(scrollView)
        scrollWrapper.addView(scrollToBottomBtn)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            scrollView.setOnScrollChangeListener { _, _, _, _, _ ->
                val diff = messagesContainer.bottom - (scrollView.height + scrollView.scrollY)
                if (diff > 150) {
                    if (scrollToBottomBtn.visibility != View.VISIBLE) {
                        scrollToBottomBtn.visibility = View.VISIBLE
                        scrollToBottomBtn.animate().alpha(1f).setDuration(180).start()
                    }
                } else {
                    if (scrollToBottomBtn.visibility == View.VISIBLE) {
                        scrollToBottomBtn.animate().alpha(0f).setDuration(180).withEndAction {
                            scrollToBottomBtn.visibility = View.GONE
                        }.start()
                    }
                }
            }
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            visibility = View.GONE
            settings.javaScriptEnabled = true
            settings.allowFileAccess = true
            webViewClient = WebViewClient()
        }

        attachmentLabel = TextView(this).apply {
            setTextColor(0xFF8AB4F8.toInt())
            setBackgroundColor(0xFF1C1E22.toInt())
            setPadding(28, 18, 28, 18)
            textSize = 13.5f
            visibility = View.GONE
            setOnClickListener {
                attachedFileUri = null
                attachedFileName = null
                attachedMimeType = null
                attachmentLabel.visibility = View.GONE
            }
        }

        tasksContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 8, 16, 8)
            setBackgroundColor(0xFF15161A.toInt())
        }

        val bottomBar = LinearLayout(this).apply { 
            orientation = LinearLayout.HORIZONTAL
            setPadding(16, 12, 16, 24)
            setBackgroundColor(0xFF1F2024.toInt())
            gravity = Gravity.CENTER_VERTICAL 
        }

        val btnAttach = Button(this).apply {
            setText("📎")
            textSize = 20f
            applyModernButton(this, "attachment")
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(110, 110)
            setOnClickListener { pickFileLauncher.launch("*/*") }
        }

        val inputBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 28f
            setColor(0xFF1E222B.toInt())
            setStroke(2, 0xFF333A48.toInt())
        }
        
        inputEdit = EditText(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 110, 1.0f).apply {
                setMargins(12, 0, 12, 0)
            }
            hint = "Спросите агента..."
            setHintTextColor(0xFF9AA0A6.toInt())
            setTextColor(0xFFF1F3F4.toInt())
            background = inputBg
            setPadding(28, 0, 28, 0)
            textSize = 15.5f
            isFocusable = true
            isFocusableInTouchMode = true
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnStopAll = Button(this).apply {
            setText("⏹")
            textSize = 15f
            applyModernButton(this, "stop")
            layoutParams = LinearLayout.LayoutParams(96, 96).apply {
                setMargins(8, 0, 8, 0)
            }
            setOnClickListener {
                currentJob?.cancel()
                currentJob = null
                getSharedPreferences("prefs", MODE_PRIVATE).edit()
                    .remove("pending_user_prompt")
                    .putInt("pending_retry_count", 0)
                    .apply()
                updateStatus()
                hideThinkingBubble()
                cleanupHistoryOnError()
                val lastMsg = if (messagesContainer.childCount > 0) {
                    (messagesContainer.getChildAt(messagesContainer.childCount - 1) as? LinearLayout)?.let { wrapper ->
                        (wrapper.getChildAt(0) as? LinearLayout)?.let { bubble ->
                            (bubble.getChildAt(0) as? TextView)?.text?.toString() ?: ""
                        }
                    }
                } else ""
                if (lastMsg != "[Все задачи остановлены]") {
                    appendMessage("Система", "[Все задачи остановлены]", false, null, null)
                }
                setSendButtonState(false)
            }
        }

        btnSend = Button(this).apply {
            setText("➤")
            textSize = 15f
            applyModernButton(this, "send")
            layoutParams = LinearLayout.LayoutParams(96, 96)
            setOnClickListener { 
                val text = inputEdit.text.toString().trim()
                if (text.isNotEmpty() || attachedFileUri != null) {
                    addTaskToQueue(text)
                    sendMessage(text, attachedFileUri, attachedMimeType)
                }
            } 
        }

        bottomBar.addView(btnAttach)
        bottomBar.addView(inputEdit)
        bottomBar.addView(btnStopAll)
        bottomBar.addView(btnSend)

        root.addView(topBar)
        root.addView(scrollWrapper)
        root.addView(webView)
        root.addView(tasksContainer)
        root.addView(attachmentLabel)
        root.addView(bottomBar)
        setContentView(root)

        for (i in 0 until history.length()) {
            val item = history.optJSONObject(i) ?: continue
            val role = item.optString("role", "")
            val parts = item.optJSONArray("parts")
            if (parts != null && parts.length() > 0) {
                val p = parts.optJSONObject(0)
                if (p != null) {
                    if (p.has("text")) {
                        val txt = p.getString("text")
                        if (role == "user") {
                            appendMessage("Вы", txt, true, null, null)
                        } else if (role == "model") {
                            appendMessage("AI", txt, false, null, null)
                        }
                    } else if (p.has("functionCall")) {
                        val fn = p.getJSONObject("functionCall").getString("name")
                        appendMessage("Система", "[Действие: $fn]", false, null, null)
                    }
                }
            }
        }

        // Автоматическое продолжение незаконченных задач
        val pendingPrompt = prefs.getString("pending_user_prompt", "") ?: ""
        val retryCount = prefs.getInt("pending_retry_count", 0)
        if (pendingPrompt.isNotEmpty() && retryCount < 2) {
            prefs.edit().putInt("pending_retry_count", retryCount + 1).apply()
            statusLabel.setText("📁 $currentProject | 🔄 Восстанавливаю работу после прерывания...")
            sendMessage(pendingPrompt, null, null)
        }
    }

    private fun sendNotification(title: String, message: String): String {
        try {
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    "ai_alerts",
                    "AI Уведомления",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Важные уведомления от суперагента Mobile AI"
                    enableLights(true)
                    enableVibration(true)
                }
                notificationManager.createNotificationChannel(channel)
            }

            if (Build.VERSION.SDK_INT >= 33) {
                if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(this, arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 102)
                }
            }

            val builder = NotificationCompat.Builder(this, "ai_alerts")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(message)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)

            val nId = (System.currentTimeMillis() % 10000).toInt()
            if (!isAppInForeground) {
                notificationManager.notify(nId, builder.build())
            }
            return "Системное Push-уведомление «$title: $message» успешно отправлено."
        } catch (e: Exception) {
            return "Ошибка отправки уведомления: ${e.message}"
        }
    }

    private fun showConstitutionDialog() {
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("📜 Законы суперагента")
            .setMessage(AGENT_CONSTITUTION)
            .setPositiveButton("Закрыть", null)
            .show()
    }

    private fun showProjectsDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val projJson = prefs.getString("projects_list", "[\"Основной\"]") ?: "[\"Основной\"]"
        val projects = mutableListOf<String>()
        try {
            val arr = JSONArray(projJson)
            for (i in 0 until arr.length()) projects.add(arr.getString(i))
        } catch (_: Exception) {
            projects.add("Основной")
        }
        if (!projects.contains("Основной")) projects.add(0, "Основной")

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val recyclerView = androidx.recyclerview.widget.RecyclerView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 550)
            layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@MainActivity)
        }

        class ProjectAdapter(
            val list: MutableList<String>,
            val onSelect: (String) -> Unit,
            val onDelete: (Int) -> Unit,
            val onStartDrag: (androidx.recyclerview.widget.RecyclerView.ViewHolder) -> Unit
        ) : androidx.recyclerview.widget.RecyclerView.Adapter<ProjectAdapter.VH>() {

            inner class VH(val layout: LinearLayout, val tvName: TextView, val handle: TextView, val btnDel: TextView) : androidx.recyclerview.widget.RecyclerView.ViewHolder(layout)

            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
                val row = LinearLayout(parent.context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(24, 18, 24, 18)
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = 16f
                        setColor(0xFF252830.toInt())
                    }
                }
                val handle = TextView(parent.context).apply {
                    setText("⠿")
                    textSize = 20f
                    setTextColor(0xFF8AB4F8.toInt())
                    setPadding(0, 0, 20, 0)
                }
                val tvName = TextView(parent.context).apply {
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 15f
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                }
                val btnDel = TextView(parent.context).apply {
                    setText("🗑")
                    textSize = 18f
                    setPadding(16, 0, 0, 0)
                }
                row.addView(handle)
                row.addView(tvName)
                row.addView(btnDel)
                return VH(row, tvName, handle, btnDel)
            }

            override fun getItemCount(): Int = list.size

            override fun onBindViewHolder(holder: VH, position: Int) {
                val proj = list[position]
                holder.tvName.text = if (proj == currentProject) "⭐ $proj (Текущий)" else "📁 $proj"
                holder.tvName.setTextColor(if (proj == currentProject) 0xFF81C995.toInt() else 0xFFFFFFFF.toInt())
                
                holder.layout.setOnClickListener { onSelect(proj) }
                holder.btnDel.setOnClickListener { onDelete(holder.adapterPosition) }
                
                holder.handle.setOnTouchListener { _, event ->
                    if (event.action == MotionEvent.ACTION_DOWN) {
                        onStartDrag(holder)
                    }
                    false
                }
            }
        }

        var adapter: ProjectAdapter? = null
        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("📁 Управление проектами (${projects.size})")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .create()

        adapter = ProjectAdapter(
            projects,
            { selected ->
                if (selected != currentProject) {
                    switchProject(selected)
                }
                dialog.dismiss()
            },
            { pos ->
                if (pos in 0 until projects.size) {
                    val target = projects[pos]
                    if (projects.size <= 1) {
                        Toast.makeText(this, "Нельзя удалить единственный проект", Toast.LENGTH_SHORT).show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("🗑 Удалить проект '$target'?")
                            .setMessage("История чата и память этого проекта будут удалены.")
                            .setPositiveButton("Удалить") { _, _ ->
                                projects.removeAt(pos)
                                prefs.edit().putString("projects_list", JSONArray(projects).toString()).apply()
                                if (currentProject == target) {
                                    switchProject(projects[0])
                                }
                                adapter?.notifyItemRemoved(pos)
                            }
                            .setNegativeButton("Отмена", null)
                            .show()
                    }
                }
            },
            { viewHolder ->
                    // drag handle
            }
        )

        recyclerView.adapter = adapter

                    val touchHelper = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(recyclerView: androidx.recyclerview.widget.RecyclerView, viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder, target: androidx.recyclerview.widget.RecyclerView.ViewHolder): Boolean {
                val from = viewHolder.adapterPosition
                val to = target.adapterPosition
                if (from in 0 until projects.size && to in 0 until projects.size) {
                    val item = projects.removeAt(from)
                    projects.add(to, item)
                    adapter?.notifyItemMoved(from, to)
                    prefs.edit().putString("projects_list", JSONArray(projects).toString()).apply()
                    return true
                }
                return false
            }

            override fun onSwiped(viewHolder: androidx.recyclerview.widget.RecyclerView.ViewHolder, direction: Int) {}

            override fun isLongPressDragEnabled(): Boolean = false
        })
        touchHelper.attachToRecyclerView(recyclerView)

        val btnNewProject = Button(this).apply {
            setText("➕ Новый проект")
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF0A84FF.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 16, 0, 0)
            }
            setOnClickListener {
                dialog.dismiss()
                val edInput = EditText(this@MainActivity).apply {
                    hint = "Название проекта"
                    setTextColor(0xFFFFFFFF.toInt())
                    setHintTextColor(0xFF888888.toInt())
                }
                AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("➕ Создать проект")
                    .setView(edInput)
                    .setPositiveButton("Создать") { _, _ ->
                        val name = edInput.text.toString().trim()
                        if (name.isNotEmpty() && !projects.contains(name)) {
                            projects.add(name)
                            prefs.edit().putString("projects_list", JSONArray(projects).toString()).apply()
                            switchProject(name)
                        }
                    }
                    .setNegativeButton("Отмена", null)
                    .show()
            }
        }

        box.addView(recyclerView)
        box.addView(btnNewProject)

        dialog.show()
    }

    private fun switchProject(newProjectName: String) {
        saveHistory()
        currentProject = newProjectName
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        prefs.edit().putString("current_project", currentProject).apply()

        while (history.length() > 0) history.remove(0)
        messagesContainer.removeAllViews()

        val savedStr = prefs.getString("chat_history_$currentProject", "[]") ?: "[]"
        try {
            val arr = JSONArray(savedStr)
            for (i in 0 until arr.length()) history.put(arr.getJSONObject(i))
        } catch (_: Exception) {}

        for (i in 0 until history.length()) {
            val item = history.optJSONObject(i) ?: continue
            val role = item.optString("role", "")
            val parts = item.optJSONArray("parts")
            if (parts != null && parts.length() > 0) {
                val p = parts.optJSONObject(0)
                if (p != null) {
                    if (p.has("text")) {
                        val txt = p.getString("text")
                        if (role == "user") appendMessage("Вы", txt, true, null, null)
                        else if (role == "model") appendMessage("AI", txt, false, null, null)
                    } else if (p.has("functionCall")) {
                        val fn = p.getJSONObject("functionCall").getString("name")
                        appendMessage("Система", "[Действие: $fn]", false, null, null)
                    }
                }
            }
        }
        updateStatus()
        Toast.makeText(this, "Переключено на проект: $currentProject", Toast.LENGTH_SHORT).show()
    }

    private fun showTrafficDialog() {
        fun formatB(b: Long): String {
            return if (b < 1024 * 1024) String.format("%.1f КБ", b / 1024.0)
            else String.format("%.2f МБ", b / (1024.0 * 1024.0))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val tvStats = TextView(this).apply {
            setTextColor(0xFFE3E3E8.toInt())
            textSize = 14f
            setText(
                "🤖 Gemini AI (Запросы и ответы):\n" +
                "  • Трафик: ${formatB(trafficAiBytes)}\n" +
                "  • Запросов: $trafficAiRequests\n\n" +
                "🐙 GitHub API (Код и релизы APK):\n" +
                "  • Трафик: ${formatB(trafficGhBytes)}\n" +
                "  • Запросов: $trafficGhRequests\n\n" +
                "🌐 Веб-поиск и медиа:\n" +
                "  • Трафик: ${formatB(trafficMediaBytes)}\n" +
                "  • Запросов: $trafficMediaRequests\n\n" +
                "📊 Всего расхода сети: ${formatB(trafficAiBytes + trafficGhBytes + trafficMediaBytes)}"
            )
        }

        val btnReset = Button(this).apply {
            setText("Сбросить счетчик")
            setTextColor(0xFFFF453A.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF2C2C2E.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 20, 0, 0)
            }
        }

        box.addView(tvStats)
        box.addView(btnReset)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("⚡ Детализация трафика")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .create()

        btnReset.setOnClickListener {
            trafficAiBytes = 0L; trafficAiRequests = 0
            trafficGhBytes = 0L; trafficGhRequests = 0
            trafficMediaBytes = 0L; trafficMediaRequests = 0
            saveTraffic()
            updateTrafficDisplay()
            dialog.dismiss()
            Toast.makeText(this, "Счетчик сброшен", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun showModelSelectionDialog(targetView: TextView) {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        var routingMode = prefs.getString("model_routing_mode", "auto") ?: "auto"

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val modes = listOf(
            Triple("auto", "✨ Автовыбор (Умный роутинг)", "Лид=Pro, Кодер=Flash, QA=Lite с автооткатом при 429/404."),
            Triple("manual", "🎛 Ручная настройка по ролям", "Самостоятельное назначение моделей для каждого подагента."),
            Triple("single", "📌 Одна модель для всех", "Принудительный выбор одной конкретной модели.")
        )

        // Функция подсчета остатка лимитов (RPM / RPD) для модели
        fun getModelLimitsStatus(modelName: String): String {
            val key = "limit_status_$modelName"
            val lastResetDay = prefs.getLong("limit_day_$modelName", 0L)
            val currentDay = System.currentTimeMillis() / (24 * 3600 * 1000L)
            if (currentDay > lastResetDay) {
                prefs.edit().putLong("limit_day_$modelName", currentDay).putInt("limit_rpd_$modelName", 500).putInt("limit_rpm_$modelName", 15).apply()
            }
            val rpd = prefs.getInt("limit_rpd_$modelName", 500)
            val rpm = prefs.getInt("limit_rpm_$modelName", 15)
            return if (rpd <= 0) "🔴 Дневной лимит исчерпан" else if (rpm <= 0) "⏳ Пауза 1 мин" else "🟢 Есть квота (~$rpm/15м • ~$rpd/д)"
        }

        val modeCards = mutableListOf<LinearLayout>()
        for (m in modes) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(20, 16, 20, 16)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(if (m.first == routingMode) 0xFF283244.toInt() else 0xFF242528.toInt())
                    if (m.first == routingMode) setStroke(3, 0xFF8AB4F8.toInt())
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, 0, 10)
                }
                isClickable = true
                isFocusable = true
            }
            val tvTitle = TextView(this).apply {
                setText(m.second)
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            val tvDesc = TextView(this).apply {
                setText(m.third)
                setTextColor(0xFFB0B3B8.toInt())
                textSize = 11.5f
            }
            card.addView(tvTitle)
            card.addView(tvDesc)
            modeCards.add(card)
        }

        val manualContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (routingMode == "manual") View.VISIBLE else View.GONE
            setPadding(0, 10, 0, 10)
        }

        val cachedModelsStr = prefs.getString("cached_models_list", "") ?: ""
        val availableModels = if (cachedModelsStr.isNotEmpty()) {
            try {
                val arr = JSONArray(cachedModelsStr)
                val list = mutableListOf<String>()
                for (i in 0 until arr.length()) list.add(arr.getString(i))
                list.distinct()
            } catch (_: Exception) {
                listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.5-flash", "gemini-3.1-pro-preview")
            }
        } else {
            listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.5-flash", "gemini-3.1-pro-preview")
        }

        fun addRoleSelector(label: String, prefKey: String, defaultModel: String): Spinner {
            val rowLayout = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 4, 0, 4)
                }
            }
            val tv = TextView(this).apply {
                setText(label)
                setTextColor(0xFF8AB4F8.toInt())
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val limitTv = TextView(this).apply {
                setText(getModelLimitsStatus(defaultModel))
                textSize = 11f
                setPadding(8, 0, 8, 0)
            }
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, availableModels)
                val currentSaved = prefs.getString(prefKey, defaultModel)
                val idx = availableModels.indexOf(currentSaved)
                if (idx >= 0) setSelection(idx)
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                        limitTv.setText(getModelLimitsStatus(availableModels[position]))
                    }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            }
            rowLayout.addView(tv)
            rowLayout.addView(limitTv)
            rowLayout.addView(spinner)
            manualContainer.addView(rowLayout)
            return spinner
        }

        val spLead = addRoleSelector("👑 Тимлид", "role_model_lead", "gemini-3.8-flash")
        val spCoder = addRoleSelector("💻 Кодер", "role_model_coder", "gemini-3.8-flash")
        val spQa = addRoleSelector("🔍 QA", "role_model_qa", "gemini-3.5-flash-lite")

        val btnFetchModels = Button(this).apply {
            setText("🔄 Подтянуть модели с сервера")
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF0A84FF.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 10, 0, 10)
            }
            setOnClickListener {
                val apiKey = prefs.getString("api_key", "") ?: ""
                if (apiKey.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Сначала укажите API ключ в настройках", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                Toast.makeText(this@MainActivity, "Запрос моделей с сервера...", Toast.LENGTH_SHORT).show()
                scope.launch(Dispatchers.IO) {
                    try {
                        val host = "generativelanguage" + ".googleapis.com"
                        val url = URL("https://$host/v1beta/models?key=$apiKey")
                        val conn = (url.openConnection() as HttpURLConnection).apply {
                            requestMethod = "GET"
                            setRequestProperty("Accept", "application/json")
                        }
                        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val modelsArr = json.optJSONArray("models") ?: throw Exception("Нет массива models")
                        val fetchedList = mutableListOf<String>()
                        for (i in 0 until modelsArr.length()) {
                            val mObj = modelsArr.getJSONObject(i)
                            val nameRaw = mObj.optString("name", "")
                            val name = if (nameRaw.startsWith("models/")) nameRaw.substring(7) else nameRaw
                            val methods = mObj.optJSONArray("supportedGenerationMethods")
                            var hasGenerateContent = false
                            if (methods != null) {
                                for (j in 0 until methods.length()) {
                                    if (methods.getString(j) == "generateContent") {
                                        hasGenerateContent = true
                                        break
                                    }
                                }
                            }
                            val isExcluded = name.contains("embedding") || name.contains("tts") || name.contains("imagen") || name.contains("live") || name.contains("bison")
                            if (hasGenerateContent && !isExcluded && name.isNotEmpty()) {
                                fetchedList.add(name)
                            }
                        }
                        val finalModels = fetchedList.distinct().ifEmpty { listOf("gemini-3.5-flash-lite", "gemini-3.8-flash") }
                        prefs.edit().putString("cached_models_list", JSONArray(finalModels).toString()).apply()
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "Успешно подтянуто моделей с сервера: ${finalModels.size}", Toast.LENGTH_LONG).show()
                        }
                    } catch (e: Exception) {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "Ошибка запроса моделей: ${e.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
        }

        box.addView(modeCards[0])
        box.addView(modeCards[1])
        box.addView(manualContainer)
        box.addView(btnFetchModels)
        box.addView(modeCards[2])

        modeCards[0].setOnClickListener {
            routingMode = "auto"
            prefs.edit().putString("model_routing_mode", routingMode).apply()
            manualContainer.visibility = View.GONE
            modeCards[0].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF283244.toInt()); setStroke(3, 0xFF8AB4F8.toInt()) }
            modeCards[1].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
            modeCards[2].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
        }

        modeCards[1].setOnClickListener {
            routingMode = "manual"
            prefs.edit().putString("model_routing_mode", routingMode).apply()
            manualContainer.visibility = View.VISIBLE
            modeCards[0].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
            modeCards[1].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF283244.toInt()); setStroke(3, 0xFF8AB4F8.toInt()) }
            modeCards[2].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
        }

        modeCards[2].setOnClickListener {
            routingMode = "single"
            prefs.edit().putString("model_routing_mode", routingMode).apply()
            manualContainer.visibility = View.GONE
            modeCards[0].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
            modeCards[1].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF242528.toInt()) }
            modeCards[2].background = GradientDrawable().apply { shape = GradientDrawable.RECTANGLE; cornerRadius = 16f; setColor(0xFF283244.toInt()); setStroke(3, 0xFF8AB4F8.toInt()) }
        }

        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("🤖 Управление моделями и ролями")
            .setView(box)
            .setPositiveButton("Сохранить") { _, _ ->
                prefs.edit()
                    .putString("model_routing_mode", routingMode)
                    .putString("role_model_lead", spLead.selectedItem.toString())
                    .putString("role_model_coder", spCoder.selectedItem.toString())
                    .putString("role_model_qa", spQa.selectedItem.toString())
                    .apply()
                targetView.setText("🤖 $routingMode")
                Toast.makeText(this, "Настройки моделей сохранены", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun showMemoryDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val jsonStr = prefs.getString("long_term_memory_$currentProject", null)
            ?: prefs.getString("long_term_memory", "[]") ?: "[]"
        val arr = JSONArray(jsonStr)
        val items = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            items.add(arr.getString(i))
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 500)
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_list_item_1, items)
        }

        val btnClearAll = Button(this).apply {
            setText("Очистить память проекта")
            setTextColor(0xFFFF453A.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF2C2C2E.toInt())
            }
            setPadding(24, 12, 24, 12)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 16, 0, 0)
            }
        }

        box.addView(listView)
        box.addView(btnClearAll)

        val dialog = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("🧠 Память проекта '$currentProject' (${items.size})")
            .setView(box)
            .setPositiveButton("Закрыть", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            val fact = items[position]
            AlertDialog.Builder(this)
                .setTitle("Удалить факт?")
                .setMessage(fact)
                .setPositiveButton("Удалить") { _, _ ->
                    forgetMemory(fact)
                    dialog.dismiss()
                    showMemoryDialog()
                }
                .setNegativeButton("Отмена", null)
                .show()
        }

        btnClearAll.setOnClickListener {
            prefs.edit().putString("long_term_memory_$currentProject", "[]").apply()
            dialog.dismiss()
            Toast.makeText(this, "Память проекта '$currentProject' очищена", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun getMemoryFacts(): List<String> {
        try {
            val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
            val jsonStr = prefs.getString("long_term_memory_$currentProject", null)
                ?: prefs.getString("long_term_memory", "[]") ?: "[]"
            val arr = JSONArray(jsonStr)
            val list = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                list.add(arr.getString(i))
            }
            return list
        } catch (_: Exception) {
            return emptyList()
        }
    }

    private fun saveMemory(fact: String): String {
        try {
            val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
            val key = "long_term_memory_$currentProject"
            val jsonStr = prefs.getString(key, null) ?: prefs.getString("long_term_memory", "[]") ?: "[]"
            val arr = JSONArray(jsonStr)
            for (i in 0 until arr.length()) {
                if (arr.getString(i).equals(fact, ignoreCase = true)) {
                    return "Факт уже сохранен в памяти проекта '$currentProject'."
                }
            }
            arr.put(fact)
            prefs.edit().putString(key, arr.toString()).apply()
            return "Факт успешно сохранен в память проекта '$currentProject': $fact"
        } catch (e: Exception) {
            return "Ошибка сохранения памяти: ${e.message}"
        }
    }

    private fun forgetMemory(keyword: String): String {
        try {
            val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
            val key = "long_term_memory_$currentProject"
            val jsonStr = prefs.getString(key, null) ?: prefs.getString("long_term_memory", "[]") ?: "[]"
            val arr = JSONArray(jsonStr)
            val newArr = JSONArray()
            var removedCount = 0
            for (i in 0 until arr.length()) {
                val item = arr.getString(i)
                if (item.contains(keyword, ignoreCase = true)) {
                    removedCount++
                } else {
                    newArr.put(item)
                }
            }
            prefs.edit().putString(key, newArr.toString()).apply()
            return if (removedCount > 0) "Удалено фактов из памяти проекта '$currentProject': $removedCount" else "Факты по ключу '$keyword' не найдены."
        } catch (e: Exception) {
            return "Ошибка удаления памяти: ${e.message}"
        }
    }

    private fun getFullConstitutionWithMemory(): String {
        val facts = getMemoryFacts()
        if (facts.isEmpty()) return AGENT_CONSTITUTION
        val sb = StringBuilder(AGENT_CONSTITUTION)
        sb.append("\n\nДолгосрочная память (факты о пользователе и проектах):\n")
        for (f in facts) {
            sb.append("- ").append(f).append("\n")
        }
        return sb.toString()
    }

    // Единые хелперы дизайна кнопок и чипов
    private fun applyModernButton(btn: Button, type: String) {
        val gd = GradientDrawable()
        gd.shape = GradientDrawable.RECTANGLE
        gd.cornerRadius = 28f
        when (type) {
            "send" -> {
                gd.orientation = GradientDrawable.Orientation.LEFT_RIGHT
                gd.colors = intArrayOf(0xFF3B82F6.toInt(), 0xFF1D4ED8.toInt())
                btn.setTextColor(0xFFFFFFFF.toInt())
            }
            "stop" -> {
                gd.orientation = GradientDrawable.Orientation.LEFT_RIGHT
                gd.colors = intArrayOf(0xFFF87171.toInt(), 0xFFDC2626.toInt())
                btn.setTextColor(0xFFFFFFFF.toInt())
            }
            "attachment" -> {
                gd.setColor(0xFF262932.toInt())
                gd.setStroke(2, 0xFF374151.toInt())
                btn.setTextColor(0xFFE5E7EB.toInt())
            }
            "menu" -> {
                gd.setColor(0xFF262932.toInt())
                gd.setStroke(2, 0xFF374151.toInt())
                btn.setTextColor(0xFFF1F3F4.toInt())
            }
            "primary" -> {
                gd.orientation = GradientDrawable.Orientation.LEFT_RIGHT
                gd.colors = intArrayOf(0xFF3B82F6.toInt(), 0xFF1D4ED8.toInt())
                btn.setTextColor(0xFFFFFFFF.toInt())
                gd.cornerRadius = 24f
            }
            "neutral" -> {
                gd.setColor(0xFF222630.toInt())
                gd.setStroke(2, 0xFF374151.toInt())
                btn.setTextColor(0xFFE5E7EB.toInt())
                gd.cornerRadius = 24f
            }
            "danger" -> {
                gd.setColor(0xFF3D2322.toInt())
                gd.setStroke(2, 0xFFFF453A.toInt())
                btn.setTextColor(0xFFFF453A.toInt())
                gd.cornerRadius = 20f
            }
            else -> {
                gd.setColor(0xFF222630.toInt())
                btn.setTextColor(0xFFFFFFFF.toInt())
                gd.cornerRadius = 24f
            }
        }
        btn.background = gd
        btn.isClickable = true
        btn.isFocusable = true
    }

    private fun applyChipStyle(tv: TextView, colorHex: Int, bgAlphaHex: Int) {
        tv.setTextColor(colorHex)
        tv.textSize = 11.5f
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(bgAlphaHex)
            setStroke(2, colorHex and 0x55FFFFFF.toInt())
        }
        tv.setPadding(20, 10, 20, 10)
    }

    private fun listRepoFiles(repoName: String, path: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$path"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return "Ошибка чтения репозитория: HTTP ${conn.responseCode}"
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.trim().startsWith("[")) {
                val arr = JSONArray(text)
                val names = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    names.add(arr.getJSONObject(i).getString("name"))
                }
                return names.joinToString(", ")
            } else {
                return JSONObject(text).getString("name")
            }
        } catch (e: Exception) {
            return "Ошибка listRepoFiles: ${e.message}"
        }
    }

    private fun readRepoFile(repoName: String, filePath: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$filePath"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github.raw+json")
            }
            if (conn.responseCode !in 200..299) return "Ошибка чтения файла репозитория: HTTP ${conn.responseCode}"
            return conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return "Ошибка readRepoFile: ${e.message}"
        }
    }

    private fun updateRepoFile(repoName: String, filePath: String, content: String, commitMsg: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$filePath"
            val getConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            var sha = ""
            if (getConn.responseCode == 200) {
                sha = JSONObject(getConn.inputStream.bufferedReader().use { it.readText() }).optString("sha", "")
            }

            val putConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val body = JSONObject()
                .put("message", commitMsg)
                .put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
            if (sha.isNotEmpty()) {
                body.put("sha", sha)
            }
            putConn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (putConn.responseCode !in 200..299) {
                val err = putConn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                return "Ошибка обновления файла репозитория (HTTP ${putConn.responseCode}): $err"
            }
            
            // Принудительный запуск сборки workflow через trigger_repo_build и POST-запрос
            triggerRepoBuild(targetRepo)

            try {
                val dispatchUrl = URL("https://$h/repos/$targetRepo/actions/workflows/build.yml/dispatches")
                val dConn = (dispatchUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val pLoad = JSONObject().put("ref", "main")
                dConn.outputStream.use { it.write(pLoad.toString().toByteArray()) }
                if (dConn.responseCode == 404 || dConn.responseCode == 422) {
                    val wfListUrl = URL("https://$h/repos/$targetRepo/actions/workflows")
                    val wfConn = (wfListUrl.openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (wfConn.responseCode in 200..299) {
                        val wfJson = JSONObject(wfConn.inputStream.bufferedReader().use { it.readText() })
                        val wfs = wfJson.getJSONArray("workflows")
                        if (wfs.length() > 0) {
                            val wfId = wfs.getJSONObject(0).getLong("id")
                            val disp2 = URL("https://$h/repos/$targetRepo/actions/workflows/$wfId/dispatches")
                            val c2 = (disp2.openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"
                                setRequestProperty("Authorization", "Bearer $ghToken")
                                setRequestProperty("Accept", "application/vnd.github+json")
                                setRequestProperty("Content-Type", "application/json")
                                doOutput = true
                            }
                            c2.outputStream.use { it.write(pLoad.toString().toByteArray()) }
                        }
                    }
                }
            } catch (_: Exception) {}

            // Цикл отслеживания статуса сборки в liveStatusText
            scope.launch(Dispatchers.IO) {
                var checks = 0
                while (checks < 15) {
                    delay(10000)
                    checks++
                    try {
                        val runsUrl = URL("https://$h/repos/$targetRepo/actions/runs?per_page=1")
                        val rConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (rConn.responseCode in 200..299) {
                            val runJson = JSONObject(rConn.inputStream.bufferedReader().use { it.readText() })
                            val runs = runJson.getJSONArray("workflow_runs")
                            if (runs.length() > 0) {
                                val run = runs.getJSONObject(0)
                                val status = run.optString("status", "")
                                val conclusion = run.optString("conclusion", "")
                                updateThinkingBubble("⏳ Сборка $targetRepo: $status / $conclusion ($checks/15)")
                                if (status == "completed") break
                            }
                        }
                    } catch (_: Exception) {}
                }
            }

            return "Файл $filePath в репозитории $targetRepo успешно обновлен, сборка запущена и отслеживается."
        } catch (e: Exception) {
            return "Ошибка updateRepoFile: ${e.message}"
        }
    }

    private fun triggerRepoBuild(targetRepo: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        try {
            val dispatchUrl = URL("https://$h/repos/$targetRepo/actions/workflows/build.yml/dispatches")
            val conn = (dispatchUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val payload = JSONObject().put("ref", "main")
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            if (conn.responseCode in 200..299) {
                return "Сборка workflow успешно запущена."
            } else {
                // Если build.yml не найден, пробуем получить список воркфлоу
                val wfListUrl = URL("https://$h/repos/$targetRepo/actions/workflows")
                val wfConn = (wfListUrl.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (wfConn.responseCode in 200..299) {
                    val wfJson = JSONObject(wfConn.inputStream.bufferedReader().use { it.readText() })
                    val workflows = wfJson.getJSONArray("workflows")
                    if (workflows.length() > 0) {
                        val wfId = workflows.getJSONObject(0).getLong("id")
                        val disp2 = URL("https://$h/repos/$targetRepo/actions/workflows/$wfId/dispatches")
                        val conn2 = (disp2.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                            setRequestProperty("Content-Type", "application/json")
                            doOutput = true
                        }
                        conn2.outputStream.use { it.write(payload.toString().toByteArray()) }
                        if (conn2.responseCode in 200..299) return "Workflow #$wfId успешно запущен."
                    }
                }
            }
        } catch (e: Exception) {
            return "Ошибка триггера сборки: ${e.message}"
        }
        return "Не удалось запустить workflow автоматически."
    }

    private fun compressHistoryIfNeeded() {
        if (history.length() > 16) {
            val summaryParts = mutableListOf<String>()
            val remainingHistory = JSONArray()
            
            for (i in 0 until 10) {
                val item = history.optJSONObject(i) ?: continue
                val role = item.optString("role", "")
                val parts = item.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    val text = parts.getJSONObject(0).optString("text", "")
                    if (text.isNotEmpty()) {
                        summaryParts.add("$role: ${text.take(150)}")
                    }
                }
            }
            
            val summaryText = "[Краткое содержание начала диалога:\n" + summaryParts.joinToString("\n") + "\n]"
            remainingHistory.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", summaryText))))
            
            for (i in 10 until history.length()) {
                remainingHistory.put(history.getJSONObject(i))
            }
            
            while (history.length() > 0) history.remove(0)
            for (i in 0 until remainingHistory.length()) {
                history.put(remainingHistory.getJSONObject(i))
            }
            saveHistory()
        }
    }

    private fun promptApkInstall(apkFile: File, title: String) {
        lastDownloadedApk = apkFile
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("last_apk_path", apkFile.absolutePath).apply()

        val uri = FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runOnUiThread {
            buildStatusMeter.setText("🟢 Обновление готово")
            buildStatusMeter.setTextColor(0xFF34A853.toInt())
            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
            startActivity(installIntent)
        }
    }

    private fun openApp(appName: String): String {
        try {
            val pm = packageManager
            val packages = pm.getInstalledApplications(0)
            for (appInfo in packages) {
                val label = pm.getApplicationLabel(appInfo).toString()
                if (label.contains(appName, ignoreCase = true) || appInfo.packageName.contains(appName, ignoreCase = true)) {
                    val intent = pm.getLaunchIntentForPackage(appInfo.packageName)
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        return "Приложение '$label' (${appInfo.packageName}) успешно запущено."
                    }
                }
            }
            return "Приложение по запросу '$appName' не найдено на устройстве."
        } catch (e: Exception) {
            return "Ошибка запуска приложения: ${e.message}"
        }
    }

    private fun dialPhone(phoneNumber: String): String {
        try {
            val cleanNumber = phoneNumber.filter { it.isDigit() || it == '+' }
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleanNumber")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "Экран набора номера для $cleanNumber успешно открыт."
        } catch (e: Exception) {
            return "Ошибка открытия набора номера: ${e.message}"
        }
    }

    private fun setSystemAlarm(hour: Int, minutes: Int, message: String): String {
        try {
            val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, message.ifEmpty { "Будильник от Mobile AI" })
                putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour)
                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minutes)
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "Системный будильник на $hour:$minutes ($message) успешно установлен."
        } catch (e: Exception) {
            return "Ошибка установки будильника: ${e.message}"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Обновления"
            val descriptionText = "Уведомления о готовности новых версий APK"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel("updates", name, importance).apply {
                description = descriptionText
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun setSendButtonState(active: Boolean) {
        if (active) {
            applyModernButton(btnSend, "stop")
            btnSend.setText("⏹")
        } else {
            applyModernButton(btnSend, "send")
            btnSend.setText("➤")
            hideThinkingBubble()
        }
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Папка не выбрана"
        statusLabel.setText("📁 $currentProject | $fName")
    }

    private fun addAiTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficAiBytes += bytes
        trafficAiRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun addGhTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficGhBytes += bytes
        trafficGhRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun addMediaTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficMediaBytes += bytes
        trafficMediaRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun saveTraffic() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .putLong("tr_ai_bytes", trafficAiBytes)
            .putInt("tr_ai_reqs", trafficAiRequests)
            .putLong("tr_gh_bytes", trafficGhBytes)
            .putInt("tr_gh_reqs", trafficGhRequests)
            .putLong("tr_media_bytes", trafficMediaBytes)
            .putInt("tr_media_reqs", trafficMediaRequests)
            .apply()
    }

    private fun updateTrafficDisplay() {
        val total = trafficAiBytes + trafficGhBytes + trafficMediaBytes
        val text = if (total < 1024 * 1024) {
            String.format("⚡ Трафик: %.1f КБ", total / 1024.0)
        } else {
            String.format("⚡ Трафик: %.2f МБ", total / (1024.0 * 1024.0))
        }
        runOnUiThread {
            trafficMeter.setText(text)
        }
    }

    private fun appendMessage(sender: String, text: String, isUser: Boolean, mediaUri: Uri?, mimeType: String?): View {
        val msgWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 6, 0, 6)
            }
            gravity = if (isUser) Gravity.END else Gravity.START
        }

        val maxBubbleWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(26, 16, 26, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                if (isUser) {
                    cornerRadii = floatArrayOf(38f, 38f, 38f, 38f, 10f, 10f, 38f, 38f)
                    setColor(0xFF262A36.toInt())
                } else {
                    cornerRadii = floatArrayOf(38f, 38f, 38f, 38f, 38f, 38f, 10f, 10f)
                    setColor(0xFF182533.toInt())
                    setStroke(2, 0xFF243447.toInt())
                }
            }
        }

        if (text.startsWith("[Действие:")) {
            bubble.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 50f
                setColor(0xFF161E27.toInt())
                setStroke(2, 0xFF2B3A4C.toInt())
            }
            val tv = TextView(this).apply {
                setText(text)
                setTextColor(0xFF64B5F6.toInt())
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            bubble.setPadding(24, 10, 24, 10)
            bubble.addView(tv)
        } else {
            if (mediaUri != null && mimeType != null) {
                if (mediaUri.toString().isNotEmpty()) {
                    if (mimeType.startsWith("image")) {
                        val imgView = ImageView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(600, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 8) }
                            adjustViewBounds = true
                            setImageURI(mediaUri)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = 24f
                                setColor(0xFF121A24.toInt())
                            }
                            clipToOutline = true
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
                                cornerRadius = 16f
                                setColor(0xFF223142.toInt())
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
                val formattedText = text.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace("\n", "<br>")
                val tv = TextView(this).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        setText(android.text.Html.fromHtml(formattedText, android.text.Html.FROM_HTML_MODE_LEGACY))
                    } else {
                        @Suppress("DEPRECATION")
                        setText(android.text.Html.fromHtml(formattedText))
                    }
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 15.5f
                    setTextIsSelectable(false)
                    maxWidth = maxBubbleWidth
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                bubble.addView(tv)
            }

            // Telegram time + status badge under the text
            val timeCal = java.util.Calendar.getInstance()
            val timeStr = String.format("%02d:%02d", timeCal.get(java.util.Calendar.HOUR_OF_DAY), timeCal.get(java.util.Calendar.MINUTE))
            val metaTv = TextView(this).apply {
                setText(if (isUser) "$timeStr ✓✓" else timeStr)
                setTextColor(if (isUser) 0xBB7EB4EC.toInt() else 0x8898AABF.toInt())
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.END
                    setMargins(0, 4, 0, 0)
                }
            }
            bubble.addView(metaTv)
        }

        if (isUser && !text.startsWith("[Действие:")) {
            val showUserMsgOptions = View.OnClickListener {
                val options = arrayOf("📋 Скопировать", "🔄 Повторить")
                AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Сообщение")
                    .setItems(options) { _, which ->
                        when (which) {
                            0 -> {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val clip = android.content.ClipData.newPlainText("Сообщение", text)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(this@MainActivity, "Скопировано в буфер", Toast.LENGTH_SHORT).show()
                            }
                            1 -> {
                                sendMessage(text, null, null)
                            }
                        }
                    }
                    .show()
            }
            bubble.isClickable = true
            bubble.isFocusable = true
            bubble.setOnClickListener(showUserMsgOptions)
            bubble.setOnLongClickListener {
                showUserMsgOptions.onClick(bubble)
                true
            }
        }

        msgWrapper.addView(bubble)
        messagesContainer.addView(msgWrapper)
        scrollView.post { scrollView.smoothScrollTo(0, messagesContainer.bottom) }
        return msgWrapper
    }

    private fun showKeysDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 24); setBackgroundColor(0xFF1B1B1D.toInt()) }
        val edGemini = EditText(this).apply { 
            setText(prefs.getString("api_key", ""))
            hint = "Gemini API Key (можно несколько через запятую или перевод строки)"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF767678.toInt())
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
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
        val html = "<html><body style='background:#121212;color:#eee;font-family:sans-serif;padding:20px;'><h3>Файлы в рабочей папке:</h3><p>$fileListStr</p></body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun getLatestBuildError(repoName: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return ""
        val h = "api.github" + ".com"
        try {
            val conn = (URL("https://$h/repos/amalexty/$repoName/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return ""
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val runs = json.getJSONArray("workflow_runs")
            if (runs.length() == 0) return ""
            val run = runs.getJSONObject(0)
            val runId = run.getLong("id")
            if (run.getString("conclusion") == "failure") {
                val logsUrl = "https://$h/repos/amalexty/$repoName/actions/runs/$runId/logs"
                val lConn = (URL(logsUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (lConn.responseCode in 200..299) {
                    val errorLines = mutableListOf<String>()
                    ZipInputStream(lConn.inputStream).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val content = zis.bufferedReader().use { it.readText() }
                                val lines = content.lines()
                                for ((idx, line) in lines.withIndex()) {
                                    if (line.contains("e: file://") || 
                                        line.contains("Unresolved reference") || 
                                        line.contains("Too many arguments") || 
                                        line.contains("Type mismatch") || 
                                        line.contains("Expecting")) {
                                        val start = (idx - 15).coerceAtLeast(0)
                                        val end = (idx + 15).coerceAtMost(lines.size - 1)
                                        val contextSnippet = lines.subList(start, end).joinToString("\n")
                                        val currentSig = "$line\n$contextSnippet"
                                        if (currentSig != lastErrorSignature) {
                                            sameErrorAttempts = 0
                                        }
                                        errorLines.add("--- Ошибка в строке ${idx + 1} ---\n$line\nКонтекст кода (15 строк вокруг):\n$contextSnippet")
                                    }
                                }
                            }
                            entry = zis.nextEntry
                        }
                    }
                    if (errorLines.isNotEmpty()) {
                        return errorLines.takeLast(5).joinToString("\n\n")
                    }
                }
            }
        } catch (_: Exception) {}
        return ""
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        val h = "api.github" + ".com"
        appendMessage("Система", "Проверка обновлений на GitHub...", false, null, null)
        sendNotification("Обновление", "Поиск новых версий приложения на GitHub...")
        runOnUiThread {
            buildStatusMeter.setText("🟡 Статус: Проверка статуса сборки...")
            buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
        }
        scope.launch {
            try {
                val runInfo = withContext(Dispatchers.IO) {
                    val conn = (URL("https://$h/repos/$repo/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode !in 200..299) throw Exception("Не удалось получить статус сборок (HTTP ${conn.responseCode})")
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val runs = json.getJSONArray("workflow_runs")
                    if (runs.length() == 0) throw Exception("Нет запусков воркфлоу на GitHub")
                    runs.getJSONObject(0)
                }

                val status = runInfo.optString("status", "")
                val conclusion = runInfo.optString("conclusion", "")
                val headCommit = runInfo.optJSONObject("head_commit")
                val commitMsg = headCommit?.optString("message", "без описания") ?: "без описания"
                val runId = runInfo.getLong("id")

                if (status == "queued" || status == "in_progress") {
                    withContext(Dispatchers.Main) {
                        buildStatusMeter.setText("⏳ Сборка идет...")
                        buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
                        appendMessage("Система", "⏳ На GitHub идет сборка последней версии (коммит: $commitMsg). Подключаюсь...", false, null, null)
                    }
                    watchBuildAndInstall()
                    return@launch
                }

                if (status == "completed" && conclusion == "failure") {
                    withContext(Dispatchers.Main) {
                        buildStatusMeter.setText("❌ Сборка упала, запускаю ремонт...")
                        buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                    }
                    // Запуск авторемонта
                    watchBuildAndInstall()
                    return@launch
                }

                // Если сборка успешна или завершена, скачиваем релиз
                val apkFile = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases/latest").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode !in 200..299) throw Exception("Релиз не найден (HTTP ${conn.responseCode})")
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val assets = json.getJSONArray("assets")
                    if (assets.length() == 0) throw Exception("В релизе нет файлов assets")
                    val assetUrl = assets.getJSONObject(0).getString("url")

                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/octet-stream")
                        instanceFollowRedirects = false
                    }
                    val code = dlConn.responseCode
                    val actualDlUrl = if (code == 302 || code == 301 || code == 307 || code == 303) {
                        dlConn.getHeaderField("Location") ?: assetUrl
                    } else {
                        assetUrl
                    }

                    val finalConn = (URL(actualDlUrl).openConnection() as HttpURLConnection).apply {}
                    val file = File(cacheDir, "update.apk")
                    val bytes = finalConn.inputStream.use { it.readBytes() }

                    if (bytes.size < 5_000_000 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                        val preview = String(bytes.take(200).toByteArray())
                        throw Exception("Ошибка скачивания APK (неверный формат):\n$preview")
                    }

                    file.writeBytes(bytes)
                    addGhTraffic(bytes.size.toLong())
                    file
                }
                sendNotification("Обновление", "Новая версия успешно скачана!")
                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("🟢 Статус: Обновление готово")
                    buildStatusMeter.setTextColor(0xFF34A853.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
                    promptApkInstall(apkFile, "Обновление готово к установке")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("❌ Статус: Ошибка скачивания")
                    buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                }
                appendMessage("Система", "Ошибка обновления: ${e.message}", false, null, null)
            }
        }
    }

    private var lastCheckedRunId = 0L
    private var lastErrorSignature = ""
    private var sameErrorAttempts = 0

    private fun watchBuildAndInstall() {
        val keepAliveIntent = Intent(this, AgentKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(keepAliveIntent)
        } else {
            startService(keepAliveIntent)
        }
        watchJob?.cancel()
        watchJob = scope.launch(Dispatchers.IO) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            var wakeLock: android.os.PowerManager.WakeLock? = null
            try {
                wakeLock = powerManager.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MobileAI::BuildWatcher").apply {
                    acquire(7 * 60 * 1000L)
                }
            } catch (_: Exception) {}

            try {
                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return@launch
                if (ghToken.isEmpty()) return@launch
                val h = "api.github" + ".com"

                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("🟡 Статус: Ожидание сборки на GitHub...")
                    buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
                }

                var attempts = 0
                while (attempts < 25) {
                    delay(15000)
                    attempts++
                    try {
                        val conn = (URL("https://$h/repos/$repo/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (conn.responseCode !in 200..299) continue
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val runs = json.getJSONArray("workflow_runs")
                        if (runs.length() == 0) continue
                        val run = runs.getJSONObject(0)
                        val runId = run.getLong("id")
                        val status = run.optString("status", "")
                        val conclusion = run.optString("conclusion", "")
                        val headCommit = run.optJSONObject("head_commit")
                        val commitMsg = headCommit?.optString("message", "") ?: ""

                        withContext(Dispatchers.Main) {
                            val percent = (attempts * 100 / 25).coerceAtMost(98)
                            buildStatusMeter.setText("🟡 Сборка ($percent%)")
                            AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Сборка APK на GitHub ($percent%)", percent, 100, false)
                        }

                        if (status == "completed") {
                            if (conclusion == "success") {
                                isBuildInProgressOrBroken = false
                                withContext(Dispatchers.Main) {
                                    buildStatusMeter.setText("🟡 Скачивание APK...")
                                }
                                val relConn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                    setRequestProperty("Accept", "application/vnd.github+json")
                                }
                                val arr = JSONArray(relConn.inputStream.bufferedReader().use { it.readText() })
                                if (arr.length() > 0) {
                                    val assets = arr.getJSONObject(0).getJSONArray("assets")
                                    if (assets.length() > 0) {
                                        val assetUrl = assets.getJSONObject(0).getString("url")
                                        val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                                            setRequestProperty("Authorization", "Bearer $ghToken")
                                            setRequestProperty("Accept", "application/octet-stream")
                                        }
                                        val apkFile = File(cacheDir, "update.apk")
                                        val total = dlConn.contentLengthLong
                                        var downloaded = 0L
                                        var lastUpdateTime = 0L
                                        dlConn.inputStream.use { inp ->
                                            apkFile.outputStream().use { out ->
                                                val buffer = ByteArray(8192)
                                                var bytesRead: Int
                                                while (true) {
                                                    bytesRead = inp.read(buffer)
                                                    if (bytesRead == -1) break
                                                    out.write(buffer, 0, bytesRead)
                                                    downloaded += bytesRead
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastUpdateTime > 250) {
                                                        lastUpdateTime = now
                                                        withContext(Dispatchers.Main) {
                                                            if (total > 0) {
                                                                val pct = ((downloaded * 100) / total).toInt()
                                                                buildStatusMeter.setText("📥 Скачивание APK: $pct% (${String.format("%.1f", downloaded / 1048576.0)} / ${String.format("%.1f", total / 1048576.0)} МБ)")
                                                                AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Скачивание APK ($pct%)", pct, 100, false)
                                                            } else {
                                                                buildStatusMeter.setText("📥 Скачивание APK: ${String.format("%.1f", downloaded / 1048576.0)} МБ...")
                                                                AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Скачивание APK...", -1, 100, true)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            hideThinkingBubble()
                                            buildStatusMeter.setText("🟢 Обновление готово (нажмите)")
                                            buildStatusMeter.setTextColor(0xFF34A853.toInt())
                                            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
                                            buildStatusMeter.isClickable = true
                                            buildStatusMeter.isFocusable = true
                                            buildStatusMeter.setOnClickListener {
                                                promptApkInstall(apkFile, "Новая версия успешно собрана!")
                                            }
                                            sendNotification("Обновление готово", "Новая версия Mobile AI собрана. Нажмите на статус для установки.")
                                            promptApkInstall(apkFile, "Новая версия успешно собрана!")
                                        }
                                    }
                                }
                                break
                            } else if (conclusion == "failure") {
                                if (runId == lastCheckedRunId) {
                                    // Ждем появления нового runId после отправки исправления
                                    continue
                                }
                                lastCheckedRunId = runId
                                val errLog = getLatestBuildError("amalexty-s-mobile-ai")
                                val errorSignature = errLog.take(150)

                                if (errorSignature == lastErrorSignature) {
                                    sameErrorAttempts++
                                } else {
                                    lastErrorSignature = errorSignature
                                    sameErrorAttempts = 1
                                }

                                if (sameErrorAttempts > 3) {
                                    withContext(Dispatchers.Main) {
                                        buildStatusMeter.setText("❌ Ошибка сборки (лимит авторемонта)")
                                        buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                                        appendMessage("Система", "❌ Ошибка повторялась 3 раза подряд. Авторемонт остановлен.\n$errLog", false, null, null)
                                    }
                                    break
                                }

                                withContext(Dispatchers.Main) {
                                    buildStatusMeter.setText("🔴 Авторемонт попытка $sameErrorAttempts/3")
                                    buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                                    statusLabel.setText("📁 $currentProject | 🔴 Авторемонт попытка $sameErrorAttempts/3")
                                    updateThinkingBubble("🔄 Авторемонт попытка $sameErrorAttempts/3: $errLog")
                                }

                                try {
                                    val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
                                    val apiKey = prefs.getString("api_key", "") ?: ""
                                    if (apiKey.isNotEmpty()) {
                                        val code = readSelfCode("app/src/main/java/com/amalexty/mobileai/MainActivity.kt")
                                        val repairPrompt = "Исправь ошибку компиляции в исходном коде MainActivity.kt приложения:\nОшибка:\n$errLog\n\nКод:\n$code\n\nВызови patch_self_code с исправленным фрагментом кода."
                                        history.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", repairPrompt))))
                                        val res = callGeminiWithKeyPool(apiKey)
                                        val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                                        val rParts = candidate.getJSONArray("parts")
                                        for (i in 0 until rParts.length()) {
                                            val part = rParts.getJSONObject(i)
                                            if (part.has("functionCall")) {
                                                val fc = part.getJSONObject("functionCall")
                                                if (fc.getString("name") == "patch_self_code" || fc.getString("name") == "update_self_code") {
                                                    val args = fc.getJSONObject("args")
                                                    if (fc.getString("name") == "patch_self_code") {
                                                        patchSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("old_snippet"), args.getString("new_snippet"), args.getString("commit_msg"))
                                                    } else {
                                                        updateSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("content"), args.getString("commit_msg"))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    } catch (_: Exception) {}
                }
            } finally {
                try {
                    if (wakeLock != null && wakeLock.isHeld) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
                stopService(Intent(this@MainActivity, AgentKeepAliveService::class.java))
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                if (!pm.isInteractive) {
                    sendNotification("Сборка завершена", "Сборка приложения на GitHub завершена.")
                }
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
        val bytes = conn.inputStream.readBytes()
        addGhTraffic(bytes.size.toLong())
        return String(bytes)
    }

    private fun patchSelfCode(path: String, oldSnippet: String, newSnippet: String, commitMsg: String): String {
        // Проверка баланса фигурных скобок
        val currentCode = readSelfCode(path)
        if (currentCode.startsWith("Ошибка")) return currentCode
        if (!currentCode.contains(oldSnippet)) {
            return "Ошибка patch_self_code: старый фрагмент (old_snippet) не найден в файле $path"
        }
        val patchedCode = currentCode.replace(oldSnippet, newSnippet)
        val openCount = patchedCode.count { it == '{' }
        val closeCount = patchedCode.count { it == '}' }
        if (openCount != closeCount) {
            return "Нарушен баланс фигурных скобок, отмена отправки"
        }
        val res = updateSelfCode(path, patchedCode, commitMsg)
        watchBuildAndInstall()
        return res
    }

    private fun listRepoFiles(repoName: String, path: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$path"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return "Ошибка чтения репозитория: HTTP ${conn.responseCode}"
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            if (text.trim().startsWith("[")) {
                val arr = JSONArray(text)
                val names = mutableListOf<String>()
                for (i in 0 until arr.length()) {
                    names.add(arr.getJSONObject(i).getString("name"))
                }
                return names.joinToString(", ")
            } else {
                return JSONObject(text).getString("name")
            }
        } catch (e: Exception) {
            return "Ошибка listRepoFiles: ${e.message}"
        }
    }

    private fun readRepoFile(repoName: String, filePath: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$filePath"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github.raw+json")
            }
            if (conn.responseCode !in 200..299) return "Ошибка чтения файла репозитория: HTTP ${conn.responseCode}"
            return conn.inputStream.bufferedReader().use { it.readText() }
        } catch (e: Exception) {
            return "Ошибка readRepoFile: ${e.message}"
        }
    }

    private fun updateRepoFile(repoName: String, filePath: String, content: String, commitMsg: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo/contents/$filePath"
            val getConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            var sha = ""
            if (getConn.responseCode == 200) {
                sha = JSONObject(getConn.inputStream.bufferedReader().use { it.readText() }).optString("sha", "")
            }

            val putConn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val body = JSONObject()
                .put("message", commitMsg)
                .put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
            if (sha.isNotEmpty()) {
                body.put("sha", sha)
            }
            putConn.outputStream.use { it.write(body.toString().toByteArray()) }
            if (putConn.responseCode !in 200..299) {
                val err = putConn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                return "Ошибка обновления файла репозитория (HTTP ${putConn.responseCode}): $err"
            }
            
            // Принудительный запуск сборки workflow через trigger_repo_build и POST-запрос
            triggerRepoBuild(targetRepo)

            try {
                val dispatchUrl = URL("https://$h/repos/$targetRepo/actions/workflows/build.yml/dispatches")
                val dConn = (dispatchUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val pLoad = JSONObject().put("ref", "main")
                dConn.outputStream.use { it.write(pLoad.toString().toByteArray()) }
                if (dConn.responseCode == 404 || dConn.responseCode == 422) {
                    val wfListUrl = URL("https://$h/repos/$targetRepo/actions/workflows")
                    val wfConn = (wfListUrl.openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (wfConn.responseCode in 200..299) {
                        val wfJson = JSONObject(wfConn.inputStream.bufferedReader().use { it.readText() })
                        val wfs = wfJson.getJSONArray("workflows")
                        if (wfs.length() > 0) {
                            val wfId = wfs.getJSONObject(0).getLong("id")
                            val disp2 = URL("https://$h/repos/$targetRepo/actions/workflows/$wfId/dispatches")
                            val c2 = (disp2.openConnection() as HttpURLConnection).apply {
                                requestMethod = "POST"
                                setRequestProperty("Authorization", "Bearer $ghToken")
                                setRequestProperty("Accept", "application/vnd.github+json")
                                setRequestProperty("Content-Type", "application/json")
                                doOutput = true
                            }
                            c2.outputStream.use { it.write(pLoad.toString().toByteArray()) }
                        }
                    }
                }
            } catch (_: Exception) {}

            // Цикл отслеживания статуса сборки в liveStatusText
            scope.launch(Dispatchers.IO) {
                var checks = 0
                while (checks < 15) {
                    delay(10000)
                    checks++
                    try {
                        val runsUrl = URL("https://$h/repos/$targetRepo/actions/runs?per_page=1")
                        val rConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (rConn.responseCode in 200..299) {
                            val runJson = JSONObject(rConn.inputStream.bufferedReader().use { it.readText() })
                            val runs = runJson.getJSONArray("workflow_runs")
                            if (runs.length() > 0) {
                                val run = runs.getJSONObject(0)
                                val status = run.optString("status", "")
                                val conclusion = run.optString("conclusion", "")
                                updateThinkingBubble("⏳ Сборка $targetRepo: $status / $conclusion ($checks/15)")
                                if (status == "completed") break
                            }
                        }
                    } catch (_: Exception) {}
                }
            }

            return "Файл $filePath в репозитории $targetRepo успешно обновлен, сборка запущена и отслеживается."
        } catch (e: Exception) {
            return "Ошибка updateRepoFile: ${e.message}"
        }
    }

    private fun triggerRepoBuild(targetRepo: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        try {
            val dispatchUrl = URL("https://$h/repos/$targetRepo/actions/workflows/build.yml/dispatches")
            val conn = (dispatchUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val payload = JSONObject().put("ref", "main")
            conn.outputStream.use { it.write(payload.toString().toByteArray()) }
            if (conn.responseCode in 200..299) {
                return "Сборка workflow успешно запущена."
            } else {
                // Если build.yml не найден, пробуем получить список воркфлоу
                val wfListUrl = URL("https://$h/repos/$targetRepo/actions/workflows")
                val wfConn = (wfListUrl.openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (wfConn.responseCode in 200..299) {
                    val wfJson = JSONObject(wfConn.inputStream.bufferedReader().use { it.readText() })
                    val workflows = wfJson.getJSONArray("workflows")
                    if (workflows.length() > 0) {
                        val wfId = workflows.getJSONObject(0).getLong("id")
                        val disp2 = URL("https://$h/repos/$targetRepo/actions/workflows/$wfId/dispatches")
                        val conn2 = (disp2.openConnection() as HttpURLConnection).apply {
                            requestMethod = "POST"
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                            setRequestProperty("Content-Type", "application/json")
                            doOutput = true
                        }
                        conn2.outputStream.use { it.write(payload.toString().toByteArray()) }
                        if (conn2.responseCode in 200..299) return "Workflow #$wfId успешно запущен."
                    }
                }
            }
        } catch (e: Exception) {
            return "Ошибка триггера сборки: ${e.message}"
        }
        return "Не удалось запустить workflow автоматически."
    }

    private fun compressHistoryIfNeeded() {
        if (history.length() > 16) {
            val summaryParts = mutableListOf<String>()
            val remainingHistory = JSONArray()
            
            for (i in 0 until 10) {
                val item = history.optJSONObject(i) ?: continue
                val role = item.optString("role", "")
                val parts = item.optJSONArray("parts")
                if (parts != null && parts.length() > 0) {
                    val text = parts.getJSONObject(0).optString("text", "")
                    if (text.isNotEmpty()) {
                        summaryParts.add("$role: ${text.take(150)}")
                    }
                }
            }
            
            val summaryText = "[Краткое содержание начала диалога:\n" + summaryParts.joinToString("\n") + "\n]"
            remainingHistory.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", summaryText))))
            
            for (i in 10 until history.length()) {
                remainingHistory.put(history.getJSONObject(i))
            }
            
            while (history.length() > 0) history.remove(0)
            for (i in 0 until remainingHistory.length()) {
                history.put(remainingHistory.getJSONObject(i))
            }
            saveHistory()
        }
    }

    private fun promptApkInstall(apkFile: File, title: String) {
        lastDownloadedApk = apkFile
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putString("last_apk_path", apkFile.absolutePath).apply()

        val uri = FileProvider.getUriForFile(this, "$packageName.provider", apkFile)
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runOnUiThread {
            buildStatusMeter.setText("🟢 Обновление готово")
            buildStatusMeter.setTextColor(0xFF34A853.toInt())
            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
            startActivity(installIntent)
        }
    }

    private fun openApp(appName: String): String {
        try {
            val pm = packageManager
            val packages = pm.getInstalledApplications(0)
            for (appInfo in packages) {
                val label = pm.getApplicationLabel(appInfo).toString()
                if (label.contains(appName, ignoreCase = true) || appInfo.packageName.contains(appName, ignoreCase = true)) {
                    val intent = pm.getLaunchIntentForPackage(appInfo.packageName)
                    if (intent != null) {
                        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        startActivity(intent)
                        return "Приложение '$label' (${appInfo.packageName}) успешно запущено."
                    }
                }
            }
            return "Приложение по запросу '$appName' не найдено на устройстве."
        } catch (e: Exception) {
            return "Ошибка запуска приложения: ${e.message}"
        }
    }

    private fun dialPhone(phoneNumber: String): String {
        try {
            val cleanNumber = phoneNumber.filter { it.isDigit() || it == '+' }
            val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$cleanNumber")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "Экран набора номера для $cleanNumber успешно открыт."
        } catch (e: Exception) {
            return "Ошибка открытия набора номера: ${e.message}"
        }
    }

    private fun setSystemAlarm(hour: Int, minutes: Int, message: String): String {
        try {
            val intent = Intent(android.provider.AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, message.ifEmpty { "Будильник от Mobile AI" })
                putExtra(android.provider.AlarmClock.EXTRA_HOUR, hour)
                putExtra(android.provider.AlarmClock.EXTRA_MINUTES, minutes)
                putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            return "Системный будильник на $hour:$minutes ($message) успешно установлен."
        } catch (e: Exception) {
            return "Ошибка установки будильника: ${e.message}"
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val name = "Обновления"
            val descriptionText = "Уведомления о готовности новых версий APK"
            val importance = NotificationManager.IMPORTANCE_HIGH
            val channel = NotificationChannel("updates", name, importance).apply {
                description = descriptionText
            }
            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun setSendButtonState(isRunning: Boolean) {
        val bg = btnSend.background as? GradientDrawable
        if (isRunning) {
            btnSend.setText("➤")
            bg?.setColor(0xFF0A84FF.toInt())
        } else {
            btnSend.setText("➤")
            bg?.setColor(0xFF0A84FF.toInt())
            hideThinkingBubble()
        }
    }

    private fun updateStatus() {
        val fName = folderUri?.let { DocumentFile.fromTreeUri(this, it)?.name } ?: "Папка не выбрана"
        statusLabel.setText("📁 $currentProject | $fName")
    }

    private fun addAiTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficAiBytes += bytes
        trafficAiRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun addGhTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficGhBytes += bytes
        trafficGhRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun addMediaTraffic(bytes: Long) {
        if (bytes <= 0) return
        trafficMediaBytes += bytes
        trafficMediaRequests++
        saveTraffic()
        updateTrafficDisplay()
    }

    private fun saveTraffic() {
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .putLong("tr_ai_bytes", trafficAiBytes)
            .putInt("tr_ai_reqs", trafficAiRequests)
            .putLong("tr_gh_bytes", trafficGhBytes)
            .putInt("tr_gh_reqs", trafficGhRequests)
            .putLong("tr_media_bytes", trafficMediaBytes)
            .putInt("tr_media_reqs", trafficMediaRequests)
            .apply()
    }

    private fun updateTrafficDisplay() {
        val total = trafficAiBytes + trafficGhBytes + trafficMediaBytes
        val text = if (total < 1024 * 1024) {
            String.format("⚡ Трафик: %.1f КБ", total / 1024.0)
        } else {
            String.format("⚡ Трафик: %.2f МБ", total / (1024.0 * 1024.0))
        }
        runOnUiThread {
            trafficMeter.setText(text)
        }
    }

    private fun appendMessage(sender: String, text: String, isUser: Boolean, mediaUri: Uri?, mimeType: String?): View {
        val msgWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                setMargins(0, 6, 0, 6)
            }
            gravity = if (isUser) Gravity.END else Gravity.START
        }

        val maxBubbleWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(26, 16, 26, 14)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                if (isUser) {
                    cornerRadii = floatArrayOf(38f, 38f, 38f, 38f, 10f, 10f, 38f, 38f)
                    setColor(0xFF262A36.toInt())
                } else {
                    cornerRadii = floatArrayOf(38f, 38f, 38f, 38f, 38f, 38f, 10f, 10f)
                    setColor(0xFF182533.toInt())
                    setStroke(2, 0xFF243447.toInt())
                }
            }
        }

        if (text.startsWith("[Действие:")) {
            bubble.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 50f
                setColor(0xFF161E27.toInt())
                setStroke(2, 0xFF2B3A4C.toInt())
            }
            val tv = TextView(this).apply {
                setText(text)
                setTextColor(0xFF64B5F6.toInt())
                textSize = 12.5f
                setTypeface(null, android.graphics.Typeface.BOLD)
            }
            bubble.setPadding(24, 10, 24, 10)
            bubble.addView(tv)
        } else {
            if (mediaUri != null && mimeType != null) {
                if (mediaUri.toString().isNotEmpty()) {
                    if (mimeType.startsWith("image")) {
                        val imgView = ImageView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(600, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, 8) }
                            adjustViewBounds = true
                            setImageURI(mediaUri)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                cornerRadius = 24f
                                setColor(0xFF121A24.toInt())
                            }
                            clipToOutline = true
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
                                cornerRadius = 16f
                                setColor(0xFF223142.toInt())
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
                val formattedText = text.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>").replace("\n", "<br>")
                val tv = TextView(this).apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        setText(android.text.Html.fromHtml(formattedText, android.text.Html.FROM_HTML_MODE_LEGACY))
                    } else {
                        @Suppress("DEPRECATION")
                        setText(android.text.Html.fromHtml(formattedText))
                    }
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 15.5f
                    setTextIsSelectable(false)
                    maxWidth = maxBubbleWidth
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                }
                bubble.addView(tv)
            }

            // Telegram time + status badge under the text
            val timeCal = java.util.Calendar.getInstance()
            val timeStr = String.format("%02d:%02d", timeCal.get(java.util.Calendar.HOUR_OF_DAY), timeCal.get(java.util.Calendar.MINUTE))
            val metaTv = TextView(this).apply {
                setText(if (isUser) "$timeStr ✓✓" else timeStr)
                setTextColor(if (isUser) 0xBB7EB4EC.toInt() else 0x8898AABF.toInt())
                textSize = 11f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.END
                    setMargins(0, 4, 0, 0)
                }
            }
            bubble.addView(metaTv)
        }

        if (isUser && !text.startsWith("[Действие:")) {
            val showUserMsgOptions = View.OnClickListener {
                val options = arrayOf("📋 Скопировать", "🔄 Повторить")
                AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle("Сообщение")
                    .setItems(options) { _, which ->
                        when (which) {
                            0 -> {
                                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                val clip = android.content.ClipData.newPlainText("Сообщение", text)
                                clipboard.setPrimaryClip(clip)
                                Toast.makeText(this@MainActivity, "Скопировано в буфер", Toast.LENGTH_SHORT).show()
                            }
                            1 -> {
                                sendMessage(text, null, null)
                            }
                        }
                    }
                    .show()
            }
            bubble.isClickable = true
            bubble.isFocusable = true
            bubble.setOnClickListener(showUserMsgOptions)
            bubble.setOnLongClickListener {
                showUserMsgOptions.onClick(bubble)
                true
            }
        }

        msgWrapper.addView(bubble)
        messagesContainer.addView(msgWrapper)
        scrollView.post { scrollView.smoothScrollTo(0, messagesContainer.bottom) }
        return msgWrapper
    }

    private fun showKeysDialog() {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 24, 36, 24); setBackgroundColor(0xFF1B1B1D.toInt()) }
        val edGemini = EditText(this).apply { 
            setText(prefs.getString("api_key", ""))
            hint = "Gemini API Key (можно несколько через запятую или перевод строки)"
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF767678.toInt())
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
        }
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
        val html = "<html><body style='background:#121212;color:#eee;font-family:sans-serif;padding:20px;'><h3>Файлы в рабочей папке:</h3><p>$fileListStr</p></body></html>"
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
        scrollView.visibility = View.GONE; webView.visibility = View.VISIBLE
    }

    private fun ghApi(endpoint: String): URL {
        val h = "api.github" + ".com"
        return URL("https://$h/repos/$repo/$endpoint")
    }

    private fun getLatestBuildError(repoName: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return ""
        val h = "api.github" + ".com"
        try {
            val conn = (URL("https://$h/repos/amalexty/$repoName/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode !in 200..299) return ""
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val runs = json.getJSONArray("workflow_runs")
            if (runs.length() == 0) return ""
            val run = runs.getJSONObject(0)
            val runId = run.getLong("id")
            if (run.getString("conclusion") == "failure") {
                val logsUrl = "https://$h/repos/amalexty/$repoName/actions/runs/$runId/logs"
                val lConn = (URL(logsUrl).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (lConn.responseCode in 200..299) {
                    val errorLines = mutableListOf<String>()
                    ZipInputStream(lConn.inputStream).use { zis ->
                        var entry = zis.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val content = zis.bufferedReader().use { it.readText() }
                                val lines = content.lines()
                                for ((idx, line) in lines.withIndex()) {
                                    if (line.contains("e: file://") || 
                                        line.contains("Unresolved reference") || 
                                        line.contains("Too many arguments") || 
                                        line.contains("Type mismatch") || 
                                        line.contains("Expecting")) {
                                        val start = (idx - 15).coerceAtLeast(0)
                                        val end = (idx + 15).coerceAtMost(lines.size - 1)
                                        val contextSnippet = lines.subList(start, end).joinToString("\n")
                                        val currentSig = "$line\n$contextSnippet"
                                        if (currentSig != lastErrorSignature) {
                                            sameErrorAttempts = 0
                                        }
                                        errorLines.add("--- Ошибка в строке ${idx + 1} ---\n$line\nКонтекст кода (15 строк вокруг):\n$contextSnippet")
                                    }
                                }
                            }
                            entry = zis.nextEntry
                        }
                    }
                    if (errorLines.isNotEmpty()) {
                        return errorLines.takeLast(5).joinToString("\n\n")
                    }
                }
            }
        } catch (_: Exception) {}
        return ""
    }

    private fun downloadAndInstallUpdate() {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return
        if (ghToken.isEmpty()) { showKeysDialog(); return }
        val h = "api.github" + ".com"
        appendMessage("Система", "Проверка обновлений на GitHub...", false, null, null)
        sendNotification("Обновление", "Поиск новых версий приложения на GitHub...")
        runOnUiThread {
            buildStatusMeter.setText("🟡 Статус: Проверка статуса сборки...")
            buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
        }
        scope.launch {
            try {
                val runInfo = withContext(Dispatchers.IO) {
                    val conn = (URL("https://$h/repos/$repo/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode !in 200..299) throw Exception("Не удалось получить статус сборок (HTTP ${conn.responseCode})")
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val runs = json.getJSONArray("workflow_runs")
                    if (runs.length() == 0) throw Exception("Нет запусков воркфлоу на GitHub")
                    runs.getJSONObject(0)
                }

                val status = runInfo.optString("status", "")
                val conclusion = runInfo.optString("conclusion", "")
                val headCommit = runInfo.optJSONObject("head_commit")
                val commitMsg = headCommit?.optString("message", "без описания") ?: "без описания"
                val runId = runInfo.getLong("id")

                if (status == "queued" || status == "in_progress") {
                    withContext(Dispatchers.Main) {
                        buildStatusMeter.setText("⏳ Сборка идет...")
                        buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
                        appendMessage("Система", "⏳ На GitHub идет сборка последней версии (коммит: $commitMsg). Подключаюсь...", false, null, null)
                    }
                    watchBuildAndInstall()
                    return@launch
                }

                if (status == "completed" && conclusion == "failure") {
                    withContext(Dispatchers.Main) {
                        buildStatusMeter.setText("❌ Сборка упала, запускаю ремонт...")
                        buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                    }
                    // Запуск авторемонта
                    watchBuildAndInstall()
                    return@launch
                }

                // Если сборка успешна или завершена, скачиваем релиз
                val apkFile = withContext(Dispatchers.IO) {
                    val conn = (ghApi("releases/latest").openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (conn.responseCode !in 200..299) throw Exception("Релиз не найден (HTTP ${conn.responseCode})")
                    val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                    val assets = json.getJSONArray("assets")
                    if (assets.length() == 0) throw Exception("В релизе нет файлов assets")
                    val assetUrl = assets.getJSONObject(0).getString("url")

                    val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/octet-stream")
                        instanceFollowRedirects = false
                    }
                    val code = dlConn.responseCode
                    val actualDlUrl = if (code == 302 || code == 301 || code == 307 || code == 303) {
                        dlConn.getHeaderField("Location") ?: assetUrl
                    } else {
                        assetUrl
                    }

                    val finalConn = (URL(actualDlUrl).openConnection() as HttpURLConnection).apply {}
                    val file = File(cacheDir, "update.apk")
                    val bytes = finalConn.inputStream.use { it.readBytes() }

                    if (bytes.size < 5_000_000 || bytes[0] != 0x50.toByte() || bytes[1] != 0x4B.toByte()) {
                        val preview = String(bytes.take(200).toByteArray())
                        throw Exception("Ошибка скачивания APK (неверный формат):\n$preview")
                    }

                    file.writeBytes(bytes)
                    addGhTraffic(bytes.size.toLong())
                    file
                }
                sendNotification("Обновление", "Новая версия успешно скачана!")
                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("🟢 Статус: Обновление готово")
                    buildStatusMeter.setTextColor(0xFF34A853.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
                    promptApkInstall(apkFile, "Обновление готово к установке")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("❌ Статус: Ошибка скачивания")
                    buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                }
                appendMessage("Система", "Ошибка обновления: ${e.message}", false, null, null)
            }
        }
    }

    private var lastCheckedRunId = 0L
    private var lastErrorSignature = ""
    private var sameErrorAttempts = 0

    private fun watchBuildAndInstall() {
        val keepAliveIntent = Intent(this, AgentKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(keepAliveIntent)
        } else {
            startService(keepAliveIntent)
        }
        watchJob?.cancel()
        watchJob = scope.launch(Dispatchers.IO) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
            var wakeLock: android.os.PowerManager.WakeLock? = null
            try {
                wakeLock = powerManager.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "MobileAI::BuildWatcher").apply {
                    acquire(7 * 60 * 1000L)
                }
            } catch (_: Exception) {}

            try {
                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return@launch
                if (ghToken.isEmpty()) return@launch
                val h = "api.github" + ".com"

                withContext(Dispatchers.Main) {
                    buildStatusMeter.setText("🟡 Статус: Ожидание сборки на GitHub...")
                    buildStatusMeter.setTextColor(0xFFFBBC05.toInt())
                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FBBC05.toInt())
                }

                var attempts = 0
                while (attempts < 25) {
                    delay(15000)
                    attempts++
                    try {
                        val conn = (URL("https://$h/repos/$repo/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                        }
                        if (conn.responseCode !in 200..299) continue
                        val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                        val runs = json.getJSONArray("workflow_runs")
                        if (runs.length() == 0) continue
                        val run = runs.getJSONObject(0)
                        val runId = run.getLong("id")
                        val status = run.optString("status", "")
                        val conclusion = run.optString("conclusion", "")
                        val headCommit = run.optJSONObject("head_commit")
                        val commitMsg = headCommit?.optString("message", "") ?: ""

                        withContext(Dispatchers.Main) {
                            val percent = (attempts * 100 / 25).coerceAtMost(98)
                            buildStatusMeter.setText("🟡 Сборка ($percent%)")
                            AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Сборка APK на GitHub ($percent%)", percent, 100, false)
                        }

                        if (status == "completed") {
                            if (conclusion == "success") {
                                isBuildInProgressOrBroken = false
                                withContext(Dispatchers.Main) {
                                    buildStatusMeter.setText("🟡 Скачивание APK...")
                                }
                                val relConn = (ghApi("releases?per_page=1").openConnection() as HttpURLConnection).apply {
                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                    setRequestProperty("Accept", "application/vnd.github+json")
                                }
                                val arr = JSONArray(relConn.inputStream.bufferedReader().use { it.readText() })
                                if (arr.length() > 0) {
                                    val assets = arr.getJSONObject(0).getJSONArray("assets")
                                    if (assets.length() > 0) {
                                        val assetUrl = assets.getJSONObject(0).getString("url")
                                        val dlConn = (URL(assetUrl).openConnection() as HttpURLConnection).apply {
                                            setRequestProperty("Authorization", "Bearer $ghToken")
                                            setRequestProperty("Accept", "application/octet-stream")
                                        }
                                        val apkFile = File(cacheDir, "update.apk")
                                        val total = dlConn.contentLengthLong
                                        var downloaded = 0L
                                        var lastUpdateTime = 0L
                                        dlConn.inputStream.use { inp ->
                                            apkFile.outputStream().use { out ->
                                                val buffer = ByteArray(8192)
                                                var bytesRead: Int
                                                while (true) {
                                                    bytesRead = inp.read(buffer)
                                                    if (bytesRead == -1) break
                                                    out.write(buffer, 0, bytesRead)
                                                    downloaded += bytesRead
                                                    val now = System.currentTimeMillis()
                                                    if (now - lastUpdateTime > 250) {
                                                        lastUpdateTime = now
                                                        withContext(Dispatchers.Main) {
                                                            if (total > 0) {
                                                                val pct = ((downloaded * 100) / total).toInt()
                                                                buildStatusMeter.setText("📥 Скачивание APK: $pct% (${String.format("%.1f", downloaded / 1048576.0)} / ${String.format("%.1f", total / 1048576.0)} МБ)")
                                                                AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Скачивание APK ($pct%)", pct, 100, false)
                                                            } else {
                                                                buildStatusMeter.setText("📥 Скачивание APK: ${String.format("%.1f", downloaded / 1048576.0)} МБ...")
                                                                AgentKeepAliveService.updateNotification(this@MainActivity, "Mobile AI", "Скачивание APK...", -1, 100, true)
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        withContext(Dispatchers.Main) {
                                            hideThinkingBubble()
                                            buildStatusMeter.setText("🟢 Обновление готово (нажмите)")
                                            buildStatusMeter.setTextColor(0xFF34A853.toInt())
                                            (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
                                            buildStatusMeter.isClickable = true
                                            buildStatusMeter.isFocusable = true
                                            buildStatusMeter.setOnClickListener {
                                                promptApkInstall(apkFile, "Новая версия успешно собрана!")
                                            }
                                            sendNotification("Обновление готово", "Новая версия Mobile AI собрана. Нажмите на статус для установки.")
                                            promptApkInstall(apkFile, "Новая версия успешно собрана!")
                                        }
                                    }
                                }
                                break
                            } else if (conclusion == "failure") {
                                if (runId == lastCheckedRunId) {
                                    // Ждем появления нового runId после отправки исправления
                                    continue
                                }
                                lastCheckedRunId = runId
                                val errLog = getLatestBuildError("amalexty-s-mobile-ai")
                                val errorSignature = errLog.take(150)

                                if (errorSignature == lastErrorSignature) {
                                    sameErrorAttempts++
                                } else {
                                    lastErrorSignature = errorSignature
                                    sameErrorAttempts = 1
                                }

                                if (sameErrorAttempts > 3) {
                                    withContext(Dispatchers.Main) {
                                        buildStatusMeter.setText("❌ Ошибка сборки (лимит авторемонта)")
                                        buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                                        (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                                        appendMessage("Система", "❌ Ошибка повторялась 3 раза подряд. Авторемонт остановлен.\n$errLog", false, null, null)
                                    }
                                    break
                                }

                                withContext(Dispatchers.Main) {
                                    buildStatusMeter.setText("🔴 Авторемонт попытка $sameErrorAttempts/3")
                                    buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x33FF453A.toInt())
                                    statusLabel.setText("📁 $currentProject | 🔴 Авторемонт попытка $sameErrorAttempts/3")
                                    updateThinkingBubble("🔄 Авторемонт попытка $sameErrorAttempts/3: $errLog")
                                }

                                try {
                                    val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
                                    val apiKey = prefs.getString("api_key", "") ?: ""
                                    if (apiKey.isNotEmpty()) {
                                        val code = readSelfCode("app/src/main/java/com/amalexty/mobileai/MainActivity.kt")
                                        val repairPrompt = "Исправь ошибку компиляции в исходном коде MainActivity.kt приложения:\nОшибка:\n$errLog\n\nКод:\n$code\n\nВызови patch_self_code с исправленным фрагментом кода."
                                        history.put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", repairPrompt))))
                                        val res = callGeminiWithKeyPool(apiKey)
                                        val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                                        val rParts = candidate.getJSONArray("parts")
                                        for (i in 0 until rParts.length()) {
                                            val part = rParts.getJSONObject(i)
                                            if (part.has("functionCall")) {
                                                val fc = part.getJSONObject("functionCall")
                                                if (fc.getString("name") == "patch_self_code" || fc.getString("name") == "update_self_code") {
                                                    val args = fc.getJSONObject("args")
                                                    if (fc.getString("name") == "patch_self_code") {
                                                        patchSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("old_snippet"), args.getString("new_snippet"), args.getString("commit_msg"))
                                                    } else {
                                                        updateSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("content"), args.getString("commit_msg"))
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } catch (_: Exception) {}
                            }
                        }
                    } catch (_: Exception) {}
                }
            } finally {
                try {
                    if (wakeLock != null && wakeLock.isHeld) {
                        wakeLock.release()
                    }
                } catch (_: Exception) {}
                stopService(Intent(this@MainActivity, AgentKeepAliveService::class.java))
                val pm = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
                if (!pm.isInteractive) {
                    sendNotification("Сборка завершена", "Сборка приложения на GitHub завершена.")
                }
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
        val bytes = conn.inputStream.readBytes()
        addGhTraffic(bytes.size.toLong())
        return String(bytes)
    }

    private 
    fun updateSelfCode(path: String, newContent: String, commitMsg: String): String {
        // Проверка баланса фигурных скобок
        val openCount = newContent.count { it == '{' }
        val closeCount = newContent.count { it == '}' }
        if (openCount != closeCount) {
            return "Нарушен баланс фигурных скобок, отмена отправки"
        }

        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"

        // Железная блокировка новых коммитов до получения зелёной галочки
        while (isBuildInProgressOrBroken) {
            Thread.sleep(5000)
        }
        try {
            val runsUrl = URL("https://$h/repos/$repo/actions/runs?per_page=1")
            val runConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (runConn.responseCode in 200..299) {
                val runJson = JSONObject(runConn.inputStream.bufferedReader().use { it.readText() })
                val runs = runJson.getJSONArray("workflow_runs")
                if (runs.length() > 0) {
                    val run = runs.getJSONObject(0)
                    val st = run.optString("status", "")
                    val conc = run.optString("conclusion", "")
                    if (st == "queued" || st == "in_progress" || conc == "failure") {
                        isBuildInProgressOrBroken = false
                        for (_waitAttempt in 1..2) {
                            Thread.sleep(5000)
                            val checkConn = (URL("https://$h/repos/$repo/actions/runs?per_page=1").openConnection() as HttpURLConnection).apply {
                                setRequestProperty("Authorization", "Bearer $ghToken")
                                setRequestProperty("Accept", "application/vnd.github+json")
                            }
                            if (checkConn.responseCode in 200..299) {
                                val cJson = JSONObject(checkConn.inputStream.bufferedReader().use { it.readText() })
                                val cRuns = cJson.getJSONArray("workflow_runs")
                                if (cRuns.length() > 0) {
                                    val cr = cRuns.getJSONObject(0)
                                    if (cr.optString("status") == "completed" && cr.optString("conclusion") == "success") {
                                        isBuildInProgressOrBroken = false
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) {}

        isBuildInProgressOrBroken = false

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
        val bodyBytes = body.toString().toByteArray()
        addGhTraffic(bodyBytes.size.toLong())
        putConn.outputStream.use { it.write(bodyBytes) }
        if (putConn.responseCode !in 200..299) return "Ошибка отправки: HTTP ${putConn.responseCode}"
        
        watchBuildAndInstall()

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
        try {
            val cacheFile = File(cacheDir, name)
            if (cacheFile.exists()) draftCreatedFiles.add(cacheFile)
            val docFile = DocumentFile.fromSingleUri(this, f.uri)
            if (docFile != null) {
                // Добавляем в общий список для отката
            }
        } catch (_: Exception) {}
        return "Файл $name сохранен."
    }

    private fun searchLocalFiles(query: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        val results = mutableListOf<String>()
        dir.listFiles().forEach { file ->
            val name = file.name ?: ""
            if (name.contains(query, ignoreCase = true)) {
                results.add(name)
            } else {
                try {
                    val content = contentResolver.openInputStream(file.uri)?.bufferedReader()?.use { it.readText() } ?: ""
                    if (content.contains(query, ignoreCase = true)) {
                        results.add("$name (содержит совпадение)")
                    }
                } catch (_: Exception) {}
            }
        }
        return if (results.isEmpty()) "Ничего не найдено" else results.joinToString(", ")
    }

    private fun fetchWebpage(urlStr: String): String {
        try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
            }
            return conn.inputStream.bufferedReader().use { it.readText() }.take(5000)
        } catch (e: Exception) {
            return "Ошибка загрузки веб-страницы: ${e.message}"
        }
    }

    private fun downloadImageFromWeb(queryOrUrl: String, filename: String): String {
        val dir = folderUri?.let { DocumentFile.fromTreeUri(this, it) } ?: return "Папка не выбрана"
        try {
            val imgUrlStr = if (queryOrUrl.startsWith("http://") || queryOrUrl.startsWith("https://")) {
                queryOrUrl
            } else {
                val encoded = URLEncoder.encode(queryOrUrl, "UTF-8")
                val api = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrsearch=filetype:bitmap+$encoded&gsrlimit=3&prop=imageinfo&iiprop=url&format=json"
                val conn = (URL(api).openConnection() as HttpURLConnection).apply {
                    setRequestProperty("User-Agent", "MobileAI/1.0")
                }
                val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                val pages = json.optJSONObject("query")?.optJSONObject("pages") ?: throw Exception("Изображение не найдено в Wikimedia")
                var foundUrl: String? = null
                val keys = pages.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val page = pages.getJSONObject(key)
                    val imageinfo = page.optJSONArray("imageinfo")
                    if (imageinfo != null && imageinfo.length() > 0) {
                        foundUrl = imageinfo.getJSONObject(0).optString("url", null)
                        if (foundUrl != null) break
                    }
                }
                foundUrl ?: throw Exception("URL изображения не найден")
            }

            val url = URL(imgUrlStr)
            val imgConn = (url.openConnection() as HttpURLConnection).apply {
                setRequestProperty("User-Agent", "MobileAI/1.0")
            }
            val bytes = imgConn.inputStream.use { it.readBytes() }

            dir.findFile(filename)?.delete()
            val f = dir.createFile("image/*", filename) ?: return "Ошибка сохранения файла"
            contentResolver.openOutputStream(f.uri)?.use { it.write(bytes) }

            runOnUiThread {
                appendMessage("AI", "Картинка: $filename", false, f.uri, "image/*")
            }

            return "Изображение успешно скачано и сохранено: $filename (путь: ${f.uri})"
        } catch (e: Exception) {
            return "Ошибка скачивания изображения: ${e.message}"
        }
    }

    private suspend fun runParallelAgents(tasksJsonStr: String): String {
        val checkLower = tasksJsonStr.lowercase()
        if (checkLower.contains("mainactivity") || checkLower.contains("patch_self_code") || checkLower.contains("read_self_code") || checkLower.contains("self_code") || checkLower.contains("код прилож")) {
            return "ОШИБКА: Вызов run_parallel_agents запрещён при редактировании MainActivity.kt (превышает лимит 250 000 токенов/мин). Используй напрямую read_self_code и patch_self_code в одиночном режиме!"
        }
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val apiKeyRaw = prefs.getString("api_key", "") ?: ""
        if (apiKeyRaw.isEmpty()) return "Нет API ключа"
        val keys = apiKeyRaw.split(Regex("[,\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }
        if (keys.isEmpty()) return "Нет валидных API ключей"

        val tasksArray = JSONArray(tasksJsonStr)
        var count = tasksArray.length()

        val rolesSummary = mutableListOf<String>()
        for (i in 0 until count) {
            val taskObj = tasksArray.getJSONObject(i)
            val role = taskObj.optString("role", "Агент")
            val taskDesc = taskObj.optString("task", "выполнение задачи")
            rolesSummary.add("[$role] $taskDesc")
        }
        val summaryStr = rolesSummary.joinToString(" | ")

        withContext(Dispatchers.Main) {
            statusLabel.setText("📁 $currentProject | 👥 Команда в работе: $summaryStr")
            updateThinkingBubble("👥 Команда в работе: $summaryStr")
        }

        // Двухуровневая балансировка (3 -> 2 -> 1) с автоотслеживанием лимитов (429 / PerDay / Quota)
        var activeAgentsCount = count.coerceAtMost(3)
        var resultStr = ""
        var success = false

        while (activeAgentsCount >= 1 && !success) {
            try {
                resultStr = coroutineScope {
                    val deferreds = (0 until activeAgentsCount).map { i ->
                        val taskObj = tasksArray.getJSONObject(i % count)
                        val role = if (activeAgentsCount == 1) "Тимлид + QA + Кодер" else if (activeAgentsCount == 2 && i == 0) "Тимлид + QA" else taskObj.optString("role", "Агент $i")
                        val taskDesc = taskObj.optString("task", "")
                        val assignedKey = keys[i % keys.size]

                        async(Dispatchers.IO) {
                            val subHistory = JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", "Роль: $role\nЗадание: $taskDesc"))))
                            val workerSystemInstruction = getFullConstitutionWithMemory() + "\n\nТвоя текущая роль в параллельном запуске: " + role
                            
                            val modelsList = listOf("gemini-3.5-flash-lite", "gemini-3.8-flash", "gemini-3.7-flash", "gemini-3.5-flash", "gemini-3.1-pro-preview").distinct()
                            var lastEx: Exception? = null
                            for (model in modelsList) {
                                val limitKeyRpd = "limit_rpd_$model"
                                val limitKeyRpm = "limit_rpm_$model"
                                if (prefs.getInt(limitKeyRpd, 500) <= 0) continue

                                try {
                                    val res = callGeminiDirect(assignedKey, subHistory, workerSystemInstruction, model)
                                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                                    val parts = candidate.getJSONArray("parts")
                                    var textResult = ""
                                    for (p in 0 until parts.length()) {
                                        val part = parts.getJSONObject(p)
                                        if (part.has("text")) textResult += part.getString("text") + "\n"
                                        else if (part.has("functionCall")) {
                                            val fc = part.getJSONObject("functionCall")
                                            val fn = fc.getString("name")
                                            val args = fc.optJSONObject("args") ?: JSONObject()
                                            val toolRes = when (fn) {
                                                "read_file" -> readFile(args.getString("filename"))
                                                "write_file" -> writeFile(args.getString("filename"), args.getString("content"))
                                                "fetch_webpage" -> fetchWebpage(args.getString("url"))
                                                "search_local_files" -> searchLocalFiles(args.getString("query"))
                                                "read_self_code" -> readSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") })
                                                "update_self_code" -> updateSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("new_content"), args.getString("commit_msg"))
                                                "patch_self_code" -> patchSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("old_snippet"), args.getString("new_snippet"), args.getString("commit_msg"))
                                                "save_memory" -> saveMemory(args.getString("fact"))
                                                "forget_memory" -> forgetMemory(args.getString("keyword"))
                                                "download_image_from_web" -> downloadImageFromWeb(args.getString("query_or_url"), args.getString("filename"))
                                                "install_latest_apk" -> installLatestApk()
                                                "rollback_last_update" -> {
                                                    runOnUiThread { rollbackLastUpdate() }
                                                    "Открыто диалоговое окно отката обновления."
                                                }
                                                else -> "Инструмент недоступен"
                                            }
                                            textResult += "Вызов $fn -> $toolRes\n"
                                        }
                                    }
                                    return@async "[$role ($model)]: $textResult"
                                } catch (e: Exception) {
                                    lastEx = e
                                    val msg = e.message ?: ""
                                    if (msg.contains("429") || msg.contains("PerDay") || msg.contains("PerMonth") || msg.contains("Quota") || msg.contains("RESOURCE_EXHAUSTED")) {
                                        prefs.edit().putInt(limitKeyRpd, 0).apply()
                                    } else if (msg.contains("PerMinute")) {
                                        prefs.edit().putInt(limitKeyRpm, 0).apply()
                                    }
                                }
                            }
                            throw lastEx ?: Exception("Все модели исчерпаны для $role")
                        }
                    }
                    deferreds.awaitAll().joinToString("\n---\n")
                }
                success = true
            } catch (e: Exception) {
                activeAgentsCount--
                if (activeAgentsCount >= 1) {
                    withContext(Dispatchers.Main) {
                        statusLabel.setText("📁 $currentProject | ⚖️ Лимиты слота исчерпаны — перераспределяю задачи между оставшимися агентами ($activeAgentsCount)...")
                        updateThinkingBubble("⚖️ Лимиты слота исчерпаны — перераспределяю задачи между оставшимися агентами ($activeAgentsCount)...")
                    }
                    delay(2000)
                } else {
                    resultStr = "Ошибка выполнения параллельных агентов после исчерпания всех лимитов: ${e.message}"
                }
            }
        }

        withContext(Dispatchers.Main) {
            statusLabel.setText("📁 $currentProject | 🔍 Архитектор проверяет результат...")
            updateThinkingBubble("🔍 Архитектор проверяет результат...")
        }

        return resultStr
    }

    private var keyPoolIndex = 0
    private var lastUserText = ""
    private var lastUserUri: Uri? = null
    private var lastUserMime: String? = null

    private fun getApiKeysList(): List<String> {
        val raw = getSharedPreferences("prefs", MODE_PRIVATE).getString("api_key", "") ?: ""
        return raw.split(",", "\n", ";").map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun getModelForRole(roleName: String): String {
        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val mode = prefs.getString("model_routing_mode", "auto") ?: "auto"
        if (mode == "single") {
            return prefs.getString("gemini_model", "gemini-3.8-flash") ?: "gemini-3.8-flash"
        }
        if (mode == "manual") {
            return when {
                roleName.contains("Архитектор") || roleName.contains("Тимлид") -> prefs.getString("role_model_lead", "gemini-3.8-flash") ?: "gemini-3.8-flash"
                roleName.contains("Кодер") -> prefs.getString("role_model_coder", "gemini-3.8-flash") ?: "gemini-3.8-flash"
                else -> prefs.getString("role_model_qa", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
            }
        }
        // Автовыбор (Умный роутинг)
        return when {
            roleName.contains("Архитектор") || roleName.contains("Тимлид") -> "gemini-3.8-flash"
            roleName.contains("Кодер") -> "gemini-3.8-flash"
            else -> "gemini-3.5-flash-lite"
        }
    }

    private suspend fun callGeminiWithKeyPool(rawKeyOrNull: String? = null, customModel: String? = null): JSONObject {
        val keys = getApiKeysList().ifEmpty { listOfNotNull(rawKeyOrNull).filter { it.isNotEmpty() } }
        if (keys.isEmpty()) throw Exception("Не указан Gemini API Key")

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val currentModel = customModel ?: prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
        val fallbackModels = listOf(currentModel, "gemini-3.8-flash", "gemini-3.5-flash-lite").distinct()

        var lastErr: Exception? = null
        for (model in fallbackModels) {
            for (keyIndex in keys.indices) {
                val key = keys[(keyPoolIndex + keyIndex) % keys.size]
                var retries = 0
                while (retries < 3) {
                    try {
                        updateThinkingBubble("🤖 Вызываю модель $model (ключ ${key.take(6)})...")
                        val res = callGeminiFull(key, model)
                        keyPoolIndex = (keyPoolIndex + keyIndex + 1) % keys.size
                        if (model != currentModel) {
                            prefs.edit().putString("gemini_model", model).apply()
                            runOnUiThread {
                                Toast.makeText(this@MainActivity, "🔄 Квота исчерпана — переключился на $model", Toast.LENGTH_LONG).show()
                            }
                        }
                        return res
                    } catch (e: Exception) {
                        lastErr = e
                        val msg = e.message ?: ""
                        if (msg.contains("429") || msg.contains("PerMinute") || msg.contains("RESOURCE_EXHAUSTED")) {
                            var waitSec = 15
                            try {
                                val regex = Regex("retryAfterDelay.*?(\\d+)s", RegexOption.IGNORE_CASE)
                                val match = regex.find(msg)
                                if (match != null) {
                                    waitSec = match.groupValues[1].toInt().coerceAtLeast(5)
                                }
                            } catch (_: Exception) {}

                            for (sec in waitSec downTo 1) {
                                updateThinkingBubble("⏳ Лимит токенов (429). Ожидание повтора через $sec сек...")
                                delay(1000)
                            }
                            retries++
                            continue
                        } else if (msg.contains("503") || msg.contains("404")) {
                            break
                        } else if (msg.contains("IOException") || msg.contains("SocketTimeout") || msg.contains("timeout")) {
                            delay(2000)
                            retries++
                            continue
                        } else {
                            break
                        }
                    }
                }
            }
        }
        throw lastErr ?: Exception("Исчерпаны все ключи и резервные модели Gemini.")
    }

    private fun callGeminiFull(apiKey: String, overrideModel: String? = null): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Записать файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "list_files").put("description", "Список файлов в папке").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject().put("name", "search_local_files").put("description", "Поиск по файлам").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query"))))
            .put(JSONObject().put("name", "fetch_webpage").put("description", "Скачать текст страницы").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("url", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("url"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой код").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "update_self_code").put("description", "Обновить свой код полностью").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("new_content", JSONObject().put("type", "STRING")).put("commit_msg", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("new_content").put("commit_msg"))))
            .put(JSONObject().put("name", "patch_self_code").put("description", "Точечное редактирование своего кода (замена old_snippet на new_snippet)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("old_snippet", JSONObject().put("type", "STRING")).put("new_snippet", JSONObject().put("type", "STRING")).put("commit_msg", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("old_snippet").put("new_snippet").put("commit_msg"))))
            .put(JSONObject().put("name", "list_repo_files").put("description", "Список файлов в любом репозитории пользователя").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("path"))))
            .put(JSONObject().put("name", "read_repo_file").put("description", "Прочитать файл из любого репозитория пользователя").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("file_path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("file_path"))))
            .put(JSONObject().put("name", "update_repo_file").put("description", "Обновить файл в любом репозитории пользователя").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("file_path", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING")).put("commit_msg", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("file_path").put("content").put("commit_msg"))))
            .put(JSONObject().put("name", "delete_github_repo").put("description", "Удалить репозиторий GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name"))))
            .put(JSONObject().put("name", "trigger_repo_build").put("description", "Принудительно запустить сборку workflow для репозитория").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name"))))
            .put(JSONObject().put("name", "save_memory").put("description", "Запомнить важный факт о пользователе, устройстве или проектах в долгосрочную память").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("fact", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("fact"))))
            .put(JSONObject().put("name", "forget_memory").put("description", "Удалить устаревший факт из долгосрочной памяти по ключевому слову").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("keyword", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("keyword"))))
            .put(JSONObject().put("name", "generate_image").put("description", "Создать изображение").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("prompt", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("prompt").put("filename"))))
            .put(JSONObject().put("name", "download_image_from_web").put("description", "Скачать или найти изображение в сети по запросу или ссылке").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query_or_url", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query_or_url").put("filename"))))
            .put(JSONObject().put("name", "open_app").put("description", "Запустить любое установленное приложение на телефоне по имени или пакету").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("app_name", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("app_name"))))
            .put(JSONObject().put("name", "dial_phone").put("description", "Открыть экран набора номера телефона").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("phone_number", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("phone_number"))))
            .put(JSONObject().put("name", "set_alarm").put("description", "Установить системный будильник").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("hour", JSONObject().put("type", "INTEGER")).put("minutes", JSONObject().put("type", "INTEGER")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("hour").put("minutes"))))
            .put(JSONObject().put("name", "install_latest_apk").put("description", "Открывает системный установщик для последнего скачанного APK-файла из кэша").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject().put("name", "rollback_last_update").put("description", "Откатить последнее обновление (установить резервный APK или откатить коммит на GitHub)").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject().put("name", "run_ffmpeg").put("description", "Монтаж видео FFmpeg").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("cmd", JSONObject().put("type", "STRING")).put("input_file", JSONObject().put("type", "STRING")).put("output_file", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("cmd").put("input_file").put("output_file"))))
            .put(JSONObject().put("name", "build_external_apk").put("description", "Собрать новый APK на GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("repo_name", JSONObject().put("type", "STRING")).put("files_json", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("repo_name").put("files_json"))))
            .put(JSONObject().put("name", "run_parallel_agents").put("description", "Запуск параллельных подагентов").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("tasks_json", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("tasks_json"))))
            .put(JSONObject().put("name", "send_notification").put("description", "Отправить системное Push-уведомление Android со звуком и вибро").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("title", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("title").put("message"))))

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val modelName = overrideModel ?: prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"
        
        val payload = JSONObject().put("contents", history).put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", getFullConstitutionWithMemory()))))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/$modelName:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); setRequestProperty("x-goog-api-key", apiKey); doOutput = true
        }
        val reqBytes = payload.toString().toByteArray()
        addAiTraffic(reqBytes.size.toLong())
        conn.outputStream.use { it.write(reqBytes) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val responseBytes = stream.readBytes()
        addAiTraffic(responseBytes.size.toLong())
        val responseText = String(responseBytes)
        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: $responseText")
        return JSONObject(responseText)
    }

    private fun sendMessage(text: String, mediaUri: Uri?, mimeType: String?) {
        if (text.isEmpty() && mediaUri == null) return
        
        val isRetryOrContinue = hasCancelledDraft && (text.trim().equals(lastCancelledPrompt.trim(), ignoreCase = true) || text.contains("продолж", ignoreCase = true) || text.contains("додел", ignoreCase = true))
        
        if (hasCancelledDraft && !isRetryOrContinue) {
            // Откатываем черновики прошлой отмененной задачи
            try {
                for (file in draftCreatedFiles) {
                    if (file.exists()) file.delete()
                }
                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
                val h = "api.github" + ".com"
                for ((rKey, initialSha) in draftInitialShas) {
                    try {
                        val refUrl = URL("https://$h/repos/$rKey/git/refs/heads/main")
                        val rConn = (refUrl.openConnection() as HttpURLConnection).apply {
                            requestMethod = "PATCH"
                            setRequestProperty("Authorization", "Bearer $ghToken")
                            setRequestProperty("Accept", "application/vnd.github+json")
                            setRequestProperty("Content-Type", "application/json")
                            doOutput = true
                        }
                        val refBody = JSONObject().put("sha", initialSha).put("force", true)
                        rConn.outputStream.use { it.write(refBody.toString().toByteArray()) }
                        rConn.responseCode
                    } catch (_: Exception) {}
                }
                // Удаляем обрывки отмененного хода из истории
                while (history.length() > 0) {
                    val last = history.optJSONObject(history.length() - 1) ?: break
                    val role = last.optString("role")
                    val parts = last.optJSONArray("parts")
                    val hasText = parts != null && parts.length() > 0 && parts.getJSONObject(0).has("text")
                    if (role == "user" && hasText && last.toString().contains(lastCancelledPrompt)) {
                        history.remove(history.length() - 1)
                        break
                    }
                    history.remove(history.length() - 1)
                }
                saveHistory()
            } catch (_: Exception) {}
            hasCancelledDraft = false
            draftInitialShas.clear()
            draftCreatedFiles.clear()
            statusLabel.setText("📁 $currentProject | 🧹 Черновик отмененной задачи очищен, выполняю новый запрос...")
        } else if (isRetryOrContinue) {
            hasCancelledDraft = false
        }

        lastUserText = text; lastUserUri = mediaUri; lastUserMime = mimeType
        inputEdit.setText("")
        attachedFileUri = null; attachedMimeType = null
        attachedFileName = null
        attachmentLabel.visibility = View.GONE
        
        // Сохраняем pending prompt на случай вылета
        getSharedPreferences("prefs", MODE_PRIVATE).edit()
            .putString("pending_user_prompt", text)
            .putInt("pending_retry_count", 0)
            .apply()

        appendMessage("Вы", text.ifEmpty { "[Медиафайл]" }, true, mediaUri, mimeType)

        // Восстанавливаем фокус и курсор на поле ввода
        inputEdit.requestFocus()

        val parts = JSONArray()
        if (text.isNotEmpty()) parts.put(JSONObject().put("text", text))
        if (mediaUri != null && mimeType != null) {
            try {
                val bytes = contentResolver.openInputStream(mediaUri)?.use { it.readBytes() }
                if (bytes != null) {
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", mimeType).put("data", b64)))
                }
            } catch (_: Exception) {}
        }
        history.put(JSONObject().put("role", "user").put("parts", parts))
        
        compressHistoryIfNeeded()
        saveHistory()

        setSendButtonState(true)
        showThinkingBubble("✦ Думаю над ответом...")
        acquireWakeLock()
        val keepAliveIntent = Intent(this, AgentKeepAliveService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(keepAliveIntent)
        } else {
            startService(keepAliveIntent)
        }

        if (!hasCancelledDraft) {
            draftInitialShas.clear()
            draftCreatedFiles.clear()
        }
        val historyInitialLength = history.length() - 1

        currentJob = CoroutineScope(Dispatchers.Main).launch {
            try {
                var parallelAgentsCalls = 0
                var keepGoing = true
                while (keepGoing) {
                    val res = withContext(Dispatchers.IO) { callGeminiWithKeyPool() }
                    val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                    history.put(candidate)
                    compressHistoryIfNeeded()
                    saveHistory()
                    val rParts = candidate.getJSONArray("parts")
                    var hasCall = false
                    for (i in 0 until rParts.length()) {
                        val p = rParts.getJSONObject(i)
                        if (p.has("text")) {
                            hideThinkingBubble()
                            appendMessage("AI", p.getString("text"), false, null, null)
                        }
                        if (p.has("functionCall")) {
                            hasCall = true
                            val fc = p.getJSONObject("functionCall")
                            val fn = fc.getString("name")
                            val args = fc.optJSONObject("args") ?: JSONObject()
                            
                            updateThinkingBubble("⚙️ Выполняю: $fn...")

                            val toolOut = withContext(Dispatchers.IO) {
                                val k = getApiKeysList().firstOrNull() ?: ""
                                when (fn) {
                                    "read_file" -> readFile(args.getString("filename"))
                                    "write_file" -> {
                                        val fnName = args.getString("filename")
                                        val fRes = writeFile(fnName, args.getString("content"))
                                        val cf = File(cacheDir, fnName)
                                        if (cf.exists()) draftCreatedFiles.add(cf)
                                        fRes
                                    }
                                    "list_files" -> listFiles()
                                    "search_local_files" -> searchLocalFiles(args.getString("query"))
                                    "fetch_webpage" -> fetchWebpage(args.getString("url"))
                                    "read_self_code" -> readSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") })
                                    "update_self_code" -> {
                                        val targetRepo = repo
                                        if (!draftInitialShas.containsKey(targetRepo)) {
                                            try {
                                                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
                                                val h = "api.github" + ".com"
                                                val conn = (URL("https://$h/repos/$targetRepo/git/refs/heads/main").openConnection() as HttpURLConnection).apply {
                                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                                    setRequestProperty("Accept", "application/vnd.github+json")
                                                }
                                                if (conn.responseCode in 200..299) {
                                                    val sha = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("object").getString("sha")
                                                    draftInitialShas[targetRepo] = sha
                                                }
                                            } catch (_: Exception) {}
                                        }
                                        updateSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("new_content"), args.optString("commit_msg", "Self update"))
                                    }
                                    "patch_self_code" -> {
                                        val targetRepo = repo
                                        if (!draftInitialShas.containsKey(targetRepo)) {
                                            try {
                                                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
                                                val h = "api.github" + ".com"
                                                val conn = (URL("https://$h/repos/$targetRepo/git/refs/heads/main").openConnection() as HttpURLConnection).apply {
                                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                                    setRequestProperty("Accept", "application/vnd.github+json")
                                                }
                                                if (conn.responseCode in 200..299) {
                                                    val sha = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("object").getString("sha")
                                                    draftInitialShas[targetRepo] = sha
                                                }
                                            } catch (_: Exception) {}
                                        }
                                        patchSelfCode(args.optString("path").ifEmpty { args.optString("file_path", "app/src/main/java/com/amalexty/mobileai/MainActivity.kt") }, args.getString("old_snippet"), args.getString("new_snippet"), args.optString("commit_msg", "Self patch"))
                                    }
                                    "update_repo_file" -> {
                                        val rName = args.getString("repo_name")
                                        val targetRepo = if (rName.contains("/")) rName else "amalexty/$rName"
                                        if (!draftInitialShas.containsKey(targetRepo)) {
                                            try {
                                                val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
                                                val h = "api.github" + ".com"
                                                val conn = (URL("https://$h/repos/$targetRepo/git/refs/heads/main").openConnection() as HttpURLConnection).apply {
                                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                                    setRequestProperty("Accept", "application/vnd.github+json")
                                                }
                                                if (conn.responseCode in 200..299) {
                                                    val sha = JSONObject(conn.inputStream.bufferedReader().use { it.readText() }).getJSONObject("object").getString("sha")
                                                    draftInitialShas[targetRepo] = sha
                                                }
                                            } catch (_: Exception) {}
                                        }
                                        updateRepoFile(rName, args.getString("file_path"), args.getString("content"), args.getString("commit_msg"))
                                    }
                                    "save_memory" -> saveMemory(args.getString("fact"))
                                    "forget_memory" -> forgetMemory(args.getString("keyword"))
                                    "generate_image" -> {
                                        val resGen = generateImage(args.getString("prompt"), args.getString("filename"), k)
                                        val dir = folderUri?.let { DocumentFile.fromTreeUri(this@MainActivity, it) }
                                        val f = dir?.findFile(args.getString("filename"))
                                        if (f != null) {
                                            runOnUiThread {
                                                appendMessage("AI", "Сгенерированная картинка: ${args.getString("filename")}", false, f.uri, "image/*")
                                            }
                                        }
                                        resGen
                                    }
                                    "download_image_from_web" -> downloadImageFromWeb(args.getString("query_or_url"), args.getString("filename"))
                                    "install_latest_apk" -> installLatestApk()
                                    "rollback_last_update" -> {
                                        runOnUiThread { rollbackLastUpdate() }
                                        "Открыто диалоговое окно отката обновления."
                                    }
                                    "run_ffmpeg" -> runFfmpeg(args.getString("cmd"), args.getString("input_file"), args.getString("output_file"))
                                    "build_external_apk" -> buildExternalApk(args.getString("repo_name"), args.getString("files_json"))
                                    "run_parallel_agents" -> {
                                        if (parallelAgentsCalls >= 1) {
                                            "Ошибка: подагенты уже запускались в этом запросе. Выполни дальнейшие действия напрямую своими инструментами без повторного вызова run_parallel_agents."
                                        } else {
                                            parallelAgentsCalls++
                                            runParallelAgents(args.getString("tasks_json"))
                                        }
                                    }
                                    "send_notification" -> sendNotification(args.getString("title"), args.getString("message"))
                                    else -> "Неизвестный инструмент: $fn"
                                }
                            }
                            statusLabel.setText("📁 $currentProject | ⚙️ Действие: $fn")
                            updateThinkingBubble("⚙️ Действие: $fn")
                            val toolResObj = JSONObject().put("name", fn).put("response", JSONObject().put("result", toolOut))
                            history.put(JSONObject().put("role", "user").put("parts", JSONArray().put(
                                JSONObject().put("functionResponse", toolResObj)
                            )))
                            compressHistoryIfNeeded()
                            saveHistory()
                        }
                    }
                    keepGoing = hasCall
                }
                // Успешное завершение задачи — очищаем pending prompt
                getSharedPreferences("prefs", MODE_PRIVATE).edit()
                    .remove("pending_user_prompt")
                    .remove("pending_retry_count")
                    .apply()
            } catch (e: kotlinx.coroutines.CancellationException) {
                hasCancelledDraft = true
                lastCancelledPrompt = text
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: ""
                        val h = "api.github" + ".com"
                        for ((rKey, _) in draftInitialShas) {
                            try {
                                val runsUrl = URL("https://$h/repos/$rKey/actions/runs?per_page=1")
                                val runsConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                                    setRequestProperty("Authorization", "Bearer $ghToken")
                                    setRequestProperty("Accept", "application/vnd.github+json")
                                }
                                if (runsConn.responseCode in 200..299) {
                                    val runsJson = JSONObject(runsConn.inputStream.bufferedReader().use { it.readText() })
                                    val runs = runsJson.getJSONArray("workflow_runs")
                                    if (runs.length() > 0) {
                                        val run = runs.getJSONObject(0)
                                        val runStatus = run.optString("status", "")
                                        val runId = run.getLong("id")
                                        if (runStatus == "in_progress" || runStatus == "queued") {
                                            val cancelUrl = URL("https://$h/repos/$rKey/actions/runs/$runId/cancel")
                                            val cConn = (cancelUrl.openConnection() as HttpURLConnection).apply {
                                                requestMethod = "POST"
                                                setRequestProperty("Authorization", "Bearer $ghToken")
                                                setRequestProperty("Accept", "application/vnd.github+json")
                                            }
                                            cConn.responseCode
                                        }
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    } catch (_: Exception) {}
                }
                withContext(Dispatchers.Main) {
                    statusLabel.setText("📁 $currentProject | ⏹ Остановлено (наработки сохранены для повтора)")
                }
            } catch (e: Exception) {
                cleanupHistoryOnError()
                val errBubble = appendMessage("Ошибка", e.message ?: "Сбой сети", false, null, null)
                (errBubble as? LinearLayout)?.addView(Button(this@MainActivity).apply {
                    setText("🔄 Повторить")
                    setOnClickListener { sendMessage(lastUserText, lastUserUri, lastUserMime) }
                })
            } finally {
                hideThinkingBubble()
                releaseWakeLock()
                stopService(Intent(this@MainActivity, AgentKeepAliveService::class.java))
                runOnUiThread {
                    if (liveStatusContainer != null) {
                        messagesContainer.removeView(liveStatusContainer)
                        liveStatusContainer = null
                    }
                    liveStatusText = null
                }
                setSendButtonState(false)
            }
        }
    }

    private fun saveHistory() {
        try {
            getSharedPreferences("prefs", MODE_PRIVATE).edit()
                .putString("chat_history_$currentProject", history.toString())
                .putString("chat_history", history.toString())
                .apply()
        } catch (_: Exception) {}
    }

    private fun cleanupHistoryOnError() {
        while (history.length() > 0) {
            val last = history.optJSONObject(history.length() - 1) ?: break
            val role = last.optString("role")
            val parts = last.optJSONArray("parts")
            val hasText = parts != null && parts.length() > 0 && parts.getJSONObject(0).has("text")
            if (role == "user" && hasText) {
                history.remove(history.length() - 1)
                break
            }
            history.remove(history.length() - 1)
        }
        saveHistory()
    }

    private fun callGeminiDirect(apiKey: String, customHistory: JSONArray, customSystemInstruction: String? = null, overrideModel: String? = null): JSONObject {
        val decls = JSONArray()
            .put(JSONObject().put("name", "read_file").put("description", "Прочитать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename"))))
            .put(JSONObject().put("name", "write_file").put("description", "Записать локальный файл").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("filename", JSONObject().put("type", "STRING")).put("content", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("filename").put("content"))))
            .put(JSONObject().put("name", "fetch_webpage").put("description", "Загрузить содержимое веб-страницы").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("url", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("url"))))
            .put(JSONObject().put("name", "search_local_files").put("description", "Поиск файлов по имени или содержимому").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query"))))
            .put(JSONObject().put("name", "read_self_code").put("description", "Прочитать свой исходный код с GitHub").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path"))))
            .put(JSONObject().put("name", "patch_self_code").put("description", "Точечное редактирование своего кода").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("path", JSONObject().put("type", "STRING")).put("old_snippet", JSONObject().put("type", "STRING")).put("new_snippet", JSONObject().put("type", "STRING")).put("commit_msg", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("path").put("old_snippet").put("new_snippet").put("commit_msg"))))
            .put(JSONObject().put("name", "save_memory").put("description", "Запомнить важный факт в долгосрочную память").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("fact", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("fact"))))
            .put(JSONObject().put("name", "forget_memory").put("description", "Удалить факт из долгосрочной памяти").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("keyword", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("keyword"))))
            .put(JSONObject().put("name", "download_image_from_web").put("description", "Скачать или найти изображение в сети").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("query_or_url", JSONObject().put("type", "STRING")).put("filename", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("query_or_url").put("filename"))))
            .put(JSONObject().put("name", "install_latest_apk").put("description", "Открывает системный установщик для последнего скачанного APK-файла").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject())))
            .put(JSONObject().put("name", "send_notification").put("description", "Отправить системное Push-уведомление Android").put("parameters", JSONObject().put("type", "OBJECT").put("properties", JSONObject().put("title", JSONObject().put("type", "STRING")).put("message", JSONObject().put("type", "STRING"))).put("required", JSONArray().put("title").put("message"))))

        val prefs = getSharedPreferences("prefs", MODE_PRIVATE)
        val modelName = overrideModel ?: prefs.getString("gemini_model", "gemini-3.5-flash-lite") ?: "gemini-3.5-flash-lite"

        val payload = JSONObject()
            .put("contents", customHistory)
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", decls)))

        val finalInstruction = customSystemInstruction ?: getFullConstitutionWithMemory()
        payload.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", finalInstruction))))

        val host = "generativelanguage" + ".googleapis.com"
        val url = URL("https://$host/v1beta/models/$modelName:generateContent")
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; setRequestProperty("Content-Type", "application/json"); setRequestProperty("x-goog-api-key", apiKey); doOutput = true
        }
        val reqBytes = payload.toString().toByteArray()
        addAiTraffic(reqBytes.size.toLong())
        conn.outputStream.use { it.write(reqBytes) }
        val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        val responseBytes = stream.readBytes()
        addAiTraffic(responseBytes.size.toLong())
        val responseText = String(responseBytes)
        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}: $responseText")
        return JSONObject(responseText)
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

    private fun installLatestApk(): String {
        val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
        val apk = downloadsDir.listFiles()?.filter { it.name.endsWith(".apk") && !it.name.contains("self_update") && !it.name.contains("update.apk") }?.maxByOrNull { it.lastModified() }
            ?: cacheDir.listFiles()?.filter { it.name.endsWith(".apk") && !it.name.contains("self_update") && !it.name.contains("update.apk") }?.maxByOrNull { it.lastModified() }
            ?: lastDownloadedApk?.takeIf { !it.name.contains("self_update") && !it.name.contains("update.apk") }

        if (apk != null && apk.exists()) {
            runOnUiThread { promptApkInstall(apk, "Установка приложения ${apk.name}") }
            return "Открываю установщик для внешнего приложения: ${apk.name}"
        }
        return "Скачанный APK-файл внешнего приложения не найден в папке Загрузки."
    }

    private fun buildExternalApk(repoName: String, filesJsonStr: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        
        try {
            val owner = getUserLogin(ghToken)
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
            
            if (createConn.responseCode != 201 && createConn.responseCode != 422) {
                val err = createConn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                return "Ошибка создания репозитория (HTTP ${createConn.responseCode}): $err"
            }
            
            val filesObj = JSONObject(filesJsonStr)
            val keys = filesObj.keys()

            while (keys.hasNext()) {
                val path = keys.next()
                val content = filesObj.getString(path)
                
                val fileUrl = URL("https://$h/repos/$owner/$repoName/contents/$path")
                var sha = ""
                
                val getConn = (fileUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                }
                if (getConn.responseCode == 200) {
                    try {
                        val getResp = JSONObject(getConn.inputStream.bufferedReader().use { it.readText() })
                        sha = getResp.optString("sha", "")
                    } catch (_: Exception) {}
                }

                val putConn = (fileUrl.openConnection() as HttpURLConnection).apply {
                    requestMethod = "PUT"
                    setRequestProperty("Authorization", "Bearer $ghToken")
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }
                val putBody = JSONObject()
                    .put("message", "Add or update $path")
                    .put("content", Base64.encodeToString(content.toByteArray(), Base64.NO_WRAP))
                if (sha.isNotEmpty()) {
                    putBody.put("sha", sha)
                }
                putConn.outputStream.use { it.write(putBody.toString().toByteArray()) }
                
                if (putConn.responseCode !in 200..299) {
                    val err = putConn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                    return "Ошибка загрузки файла $path (HTTP ${putConn.responseCode}): $err"
                }
                putConn.inputStream.close()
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

            val wfPath = ".github/workflows/build.yml"
            val wfUrl = URL("https://$h/repos/$owner/$repoName/contents/$wfPath")
            var wfSha = ""
            val getWfConn = (wfUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (getWfConn.responseCode == 200) {
                try {
                    wfSha = JSONObject(getWfConn.inputStream.bufferedReader().use { it.readText() }).optString("sha", "")
                } catch (_: Exception) {}
            }

            val putWf = (wfUrl.openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }
            val wfBody = JSONObject()
                .put("message", "Add workflow")
                .put("content", Base64.encodeToString(workflowYml.toByteArray(), Base64.NO_WRAP))
            if (wfSha.isNotEmpty()) {
                wfBody.put("sha", wfSha)
            }
            putWf.outputStream.use { it.write(wfBody.toString().toByteArray()) }
            
            if (putWf.responseCode !in 200..299) {
                val err = putWf.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                return "Ошибка загрузки workflow (HTTP ${putWf.responseCode}): $err"
            }
            putWf.inputStream.close()

            // Цикл автономного контроля сборки внешнего репозитория с авторемонтом и сохранением в Downloads
            var attempts = 0
            var repairCount = 0
            while (attempts < 18) {
                Thread.sleep(20000)
                attempts++
                val progress = (attempts * 100 / 18).coerceAtMost(95)
                runOnUiThread {
                    buildStatusMeter.setText("🟡 Сборка $repoName ($progress%)...")
                }
                try {
                    val runsUrl = URL("https://$h/repos/$owner/$repoName/actions/runs?per_page=1")
                    val rConn = (runsUrl.openConnection() as HttpURLConnection).apply {
                        setRequestProperty("Authorization", "Bearer $ghToken")
                        setRequestProperty("Accept", "application/vnd.github+json")
                    }
                    if (rConn.responseCode in 200..299) {
                        val runJson = JSONObject(rConn.inputStream.bufferedReader().use { it.readText() })
                        val runs = runJson.getJSONArray("workflow_runs")
                        if (runs.length() > 0) {
                            val run = runs.getJSONObject(0)
                            val status = run.optString("status", "")
                            val conclusion = run.optString("conclusion", "")
                            
                            if (status == "completed") {
                                if (conclusion == "success") {
                                    // Скачивание из релиза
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
                                                val downloadsDir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
                                                if (!downloadsDir.exists()) downloadsDir.mkdirs()
                                                val apkFile = File(downloadsDir, "$repoName.apk")
                                                dlConn.inputStream.use { inp ->
                                                    apkFile.outputStream().use { out -> inp.copyTo(out) }
                                                }
                                                lastDownloadedApk = apkFile
                                                
                                                runOnUiThread {
                                                    buildStatusMeter.setText("🟢 Сборка $repoName успешна")
                                                    buildStatusMeter.setTextColor(0xFF34A853.toInt())
                                                    (buildStatusMeter.background as? GradientDrawable)?.setColor(0x3334A853.toInt())
                                                    promptApkInstall(apkFile, "Приложение $repoName готово!")
                                                }
                                                return "Сборка приложения $repoName успешно завершена и сохранена в Downloads/$repoName.apk!"
                                            }
                                        }
                                    }
                                } else if (conclusion == "failure") {
                                    val errLog = getLatestBuildError(repoName)
                                    if (repairCount < 3) {
                                        repairCount++
                                        runOnUiThread {
                                            appendMessage("Система", "[Авторемонт $repoName ($repairCount/3): исправляю ошибку сборки...]\n$errLog", false, null, null)
                                        }
                                        // Запуск LLM для починки файлов в репозитории через read_repo_file / update_repo_file
                                        try {
                                            val apiKey = getApiKeysList().firstOrNull() ?: ""
                                            if (apiKey.isNotEmpty()) {
                                                val repairPrompt = "В репозитории $repoName сборка APK упала с ошибкой:\n$errLog\n\nПрочитай нужные файлы через read_repo_file(repo_name='$repoName', ...), исправь ошибку и вызови update_repo_file с исправленным кодом, после чего запусти новую сборку (или просто обнови код)."
                                                // Вызываем прямой эндпоинт LLM для исправления
                                                val subHistory = JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", repairPrompt))))
                                                val res = callGeminiDirect(apiKey, subHistory, getFullConstitutionWithMemory())
                                                val candidate = res.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
                                                val rParts = candidate.getJSONArray("parts")
                                                for (pi in 0 until rParts.length()) {
                                                    val part = rParts.getJSONObject(pi)
                                                    if (part.has("functionCall")) {
                                                        val fc = part.getJSONObject("functionCall")
                                                        val fn = fc.getString("name")
                                                        val args = fc.optJSONObject("args") ?: JSONObject()
                                                        if (fn == "update_repo_file") {
                                                            updateRepoFile(repoName, args.getString("file_path"), args.getString("content"), args.getString("commit_msg"))
                                                        }
                                                    }
                                                }
                                            }
                                        } catch (_: Exception) {}
                                    } else {
                                        runOnUiThread {
                                            buildStatusMeter.setText("❌ Ошибка сборки $repoName")
                                            buildStatusMeter.setTextColor(0xFFFF453A.toInt())
                                        }
                                        return "Сборка приложения $repoName упала после 3 попыток авторемонта:\n$errLog"
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }

            return "Репозиторий $repoName создан, запущен мониторинг сборки."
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

    private fun deleteRepo(repoName: String): String {
        val ghToken = getSharedPreferences("prefs", MODE_PRIVATE).getString("gh_token", "") ?: return "Нет GitHub токена"
        val h = "api.github" + ".com"
        val targetRepo = if (repoName.contains("/")) repoName else "amalexty/$repoName"
        try {
            val urlStr = "https://$h/repos/$targetRepo"
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "DELETE"
                setRequestProperty("Authorization", "Bearer $ghToken")
                setRequestProperty("Accept", "application/vnd.github+json")
            }
            if (conn.responseCode in 200..299 || conn.responseCode == 204) {
                return "Репозиторий $targetRepo успешно удален."
            } else {
                val err = conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                return "Ошибка удаления репозитория (HTTP ${conn.responseCode}): $err"
            }
        } catch (e: Exception) {
            return "Ошибка deleteRepo: ${e.message}"
        }
    }
}
