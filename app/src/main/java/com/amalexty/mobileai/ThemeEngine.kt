package com.amalexty.mobileai

import android.content.Context
import android.graphics.*
import android.graphics.drawable.*
import android.view.*
import android.widget.*
import android.app.AlertDialog

object ThemeEngine {
    data class ThemePreset(
        val name: String,
        val bg: Int,
        val topBarBg: Int,
        val accent: Int,
        val userBubble: Int,
        val aiBubble: Int,
        val textColor: Int
    )

    val themePresets = mapOf(
        "Midnight Carbon" to ThemePreset("Midnight Carbon", 0xFF0E1117.toInt(), 0xFF161B22.toInt(), 0xFF3B82F6.toInt(), 0xFF1F2937.toInt(), 0xFF111827.toInt(), 0xFFF3F4F6.toInt()),
        "AMOLED Pure Black" to ThemePreset("AMOLED Pure Black", 0xFF000000.toInt(), 0xFF0D1117.toInt(), 0xFF10B981.toInt(), 0xFF161B22.toInt(), 0xFF0A0F1D.toInt(), 0xFFFFFFFF.toInt()),
        "Cyberpunk Neon" to ThemePreset("Cyberpunk Neon", 0xFF120D24.toInt(), 0xFF1A1333.toInt(), 0xFFA855F7.toInt(), 0xFF2D1B4E.toInt(), 0xFF1E1138.toInt(), 0xFFFCE7F3.toInt()),
        "Forest Emerald" to ThemePreset("Forest Emerald", 0xFF0B1914.toInt(), 0xFF11221B.toInt(), 0xFF34D399.toInt(), 0xFF132E24.toInt(), 0xFF0E221B.toInt(), 0xFFECFDF5.toInt()),
        "Sunset Amber" to ThemePreset("Sunset Amber", 0xFF18120E.toInt(), 0xFF241A14.toInt(), 0xFFF59E0B.toInt(), 0xFF332219.toInt(), 0xFF211712.toInt(), 0xFFFEF3C7.toInt()),
        "Light Frost" to ThemePreset("Light Frost", 0xFFF3F4F6.toInt(), 0xFFE5E7EB.toInt(), 0xFF2563EB.toInt(), 0xFFDBEAFE.toInt(), 0xFFFFFFFF.toInt(), 0xFF111827.toInt())
    )

    fun applyCurrentTheme(context: Context, messagesContainer: LinearLayout, scrollView: ScrollView, btnSend: Button) {
        try {
            val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
            val presetName = prefs.getString("theme_preset", "Midnight Carbon") ?: "Midnight Carbon"
            val preset = themePresets[presetName] ?: themePresets["Midnight Carbon"]!!
            
            val accentColor = prefs.getInt("theme_accent", preset.accent)
            val bgCol = prefs.getInt("theme_bg", preset.bg)
            val topCol = prefs.getInt("theme_top", preset.topBarBg)
            
            val root = messagesContainer.parent?.parent as? LinearLayout ?: return
            root.setBackgroundColor(bgCol)
            
            val topBar = root.getChildAt(0) as? LinearLayout
            topBar?.setBackgroundColor(topCol)
            
            scrollView.setBackgroundColor(bgCol)
            
            val bottomBar = root.getChildAt(root.childCount - 1) as? LinearLayout
            bottomBar?.setBackgroundColor(topCol)
            
            btnSend.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f
                setColor(accentColor)
            }
        } catch (_: Exception) {}
    }

    fun showPersonalizationDialog(context: android.app.Activity, onThemeChanged: () -> Unit) {
        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 36, 24)
            setBackgroundColor(0xFF1B1B1D.toInt())
        }

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1200)
            addView(box)
        }

        val tvTitleTheme = TextView(context).apply {
            setText("🎨 Пресеты тем оформления:")
            setTextColor(0xFF8AB4F8.toInt())
            textSize = 15f
            setPadding(0, 0, 0, 16)
        }
        box.addView(tvTitleTheme)

        for ((name, preset) in themePresets) {
            val btn = Button(context).apply {
                setText(name)
                setTextColor(Color.WHITE)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f
                    setColor(preset.accent)
                }
                setOnClickListener {
                    prefs.edit().putString("theme_preset", name)
                        .putInt("theme_bg", preset.bg)
                        .putInt("theme_top", preset.topBarBg)
                        .putInt("theme_accent", preset.accent)
                        .apply()
                    onThemeChanged()
                    Toast.makeText(context, "Тема применена: $name", Toast.LENGTH_SHORT).show()
                }
            }
            box.addView(btn)
        }

        AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Персонализация и дизайн")
            .setView(scroll)
            .setPositiveButton("Готово", null)
            .show()
    }
}
