package com.amalexty.mobileai

import android.content.Context
import androidx.work.*
import java.util.concurrent.TimeUnit

class TaskSchedulerEngine(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val title = inputData.getString("title") ?: "Фоновая задача"
        val prompt = inputData.getString("prompt") ?: ""
        
        try {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                val channel = android.app.NotificationChannel(
                    "scheduled_tasks",
                    "Регулярные задачи",
                    android.app.NotificationManager.IMPORTANCE_DEFAULT
                )
                nm.createNotificationChannel(channel)
            }
            val notification = androidx.core.app.NotificationCompat.Builder(applicationContext, "scheduled_tasks")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("Выполнение задачи: $title")
                .setContentText(prompt)
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_DEFAULT)
                .build()
            nm.notify(System.currentTimeMillis().toInt(), notification)
            return Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            return Result.retry()
        }
    }

    companion object {
        fun scheduleTask(context: Context, tag: String, title: String, prompt: String, intervalHours: Long) {
            val data = workDataOf("title" to title, "prompt" to prompt)
            val effectiveHours = if (intervalHours < 1L) 1L else intervalHours
            val request = PeriodicWorkRequestBuilder<TaskSchedulerEngine>(effectiveHours, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(data)
                .addTag(tag)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                tag,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }
}
