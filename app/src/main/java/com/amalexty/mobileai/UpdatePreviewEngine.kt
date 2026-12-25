package com.amalexty.mobileai

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CompletableDeferred

object UpdatePreviewEngine {

    fun showUpdatePreviewDialog(
        context: Context,
        prompt: String,
        diffSummary: String,
        deferred: CompletableDeferred<Boolean>
    ) {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 36, 36, 36)
            setBackgroundColor(0xFF161B22.toInt())
        }

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                1100
            )
            addView(root)
        }

        // Заголовок
        root.addView(TextView(context).apply {
            setText("👁 Предпроскром обновления до сборки APK")
            setTextColor(0xFF58A6FF.toInt())
            textSize = 16f
            setPadding(0, 0, 0, 16)
        })

        // Промпт
        root.addView(TextView(context).apply {
            setText("Запрос пользователя:\n\"$prompt\"")
            setTextColor(0xFF8B949E.toInt())
            textSize = 13f
            setPadding(0, 0, 0, 24)
        })

        // Секция Visual Diff
        root.addView(TextView(context).apply {
            setText("📝 Изменения (Visual Diff):")
            setTextColor(0xFFF0F6FC.toInt())
            textSize = 14f
            setPadding(0, 0, 0, 8)
        })

        root.addView(TextView(context).apply {
            setText(if (diffSummary.isNotBlank()) diffSummary else "Изменены файлы Kotlin / ресурсы проекта.")
            setTextColor(0xFF3FB950.toInt())
            textSize = 12f
            setPadding(16, 16, 16, 16)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f
                setColor(0xFF0D1117.toInt())
                setStroke(1, 0xFF30363D.toInt())
            }
        })

        // Интерактивный Live Preview макет
        root.addView(TextView(context).apply {
            setText("🎨 Live Preview (Эмуляция интерфейса):")
            setTextColor(0xFFF0F6FC.toInt())
            textSize = 14f
            setPadding(0, 24, 0, 8)
        })

        val livePreviewCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 24, 24, 24)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f
                setColor(0xFF21262D.toInt())
                setStroke(1, 0xFF58A6FF.toInt())
            }
            addView(TextView(context).apply {
                setText("✨ Модельный ответ подготовлен к отправке")
                setTextColor(0xFFC9D1D9.toInt())
                textSize = 13f
            })
            addView(Button(context).apply {
                setText("Тестовая кнопка интерфейса")
                setTextColor(0xFFFFFFFF.toInt())
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 20f
                    setColor(0xFF238636.toInt())
                }
                setOnClickListener {
                    android.widget.Toast.makeText(context, "Интерактивный макет работает!", android.widget.Toast.LENGTH_SHORT).show()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 16 }
            })
        }
        root.addView(livePreviewCard)

        val dialog = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar)
            .setView(scroll)
            .setCancelable(false)
            .create()

        // Кнопки управления внизу
        val buttonsLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(24, 16, 24, 24)
            setBackgroundColor(0xFF161B22.toInt())
            gravity = Gravity.END
        }

        val btnReject = Button(context).apply {
            setText("❌ Отклонить")
            setTextColor(0xFFFF7B72.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f
                setColor(0xFF30363D.toInt())
            }
            setOnClickListener {
                dialog.dismiss()
                deferred.complete(false)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = 12
            }
        }

        val btnApprove = Button(context).apply {
            setText("✅ Одобрить и собрать APK")
            setTextColor(0xFFFFFFFF.toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f
                setColor(0xFF238636.toInt())
            }
            setOnClickListener {
                dialog.dismiss()
                deferred.complete(true)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(scroll)
            addView(buttonsLayout.apply {
                addView(btnReject)
                addView(btnApprove)
            })
            setBackgroundColor(0xFF161B22.toInt())
        }

        dialog.setView(container)
        dialog.show()
    }
}
