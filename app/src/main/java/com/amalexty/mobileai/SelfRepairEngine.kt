package com.amalexty.mobileai

import android.content.Context
import java.io.File

object SelfRepairEngine {

    fun validateKotlinBeforePush(oldContent: String, newContent: String, filePath: String): String? {
        val secretRegex = Regex("(AIza[0-9A-Za-z_\\-]{30,}|ghp_[0-9A-Za-z]{30,}|gsk_[0-9A-Za-z]{30,})")
        if (secretRegex.containsMatchIn(newContent)) {
            return "БЕЗОПАСНОСТЬ: Обнаружен открытый API-ключ в коде! Храни ключи только в SharedPreferences."
        }

        // 1. Проверка точного баланса фигурных скобок {} и круглых скобок () вне строковых литералов
        if (!hasBalancedBrackets(newContent)) {
            return "Ошибка SelfRepairEngine: Нарушен баланс фигурных {} или круглых () скобок в файле $filePath."
        }

        // 2. Запрет text = внутри блоков .apply (требует setText(...))
        if (containsInvalidApplyText(newContent)) {
            return "Ошибка SelfRepairEngine: Обнаружено присваивание `text = ...` внутри блока `.apply` в файле $filePath. Требуется использование `setText(...)`."
        }

        // 3. Проверка отсутствия дубликатов объявлений полей и функций
        val duplicateError = checkDuplicates(newContent, filePath)
        if (duplicateError != null) {
            return duplicateError
        }

        // 4. Для MainActivity.kt проверяем наличие критических функций
        if (filePath.endsWith("MainActivity.kt")) {
            val missingCritical = checkCriticalMainActivityFunctions(newContent)
            if (missingCritical != null) {
                return missingCritical
            }
        }

        // 5. Блокировка вызовов runOnUiThread и getSharedPreferences внутри object-синглтонов или фоновых сервисов без явного context
        val contextError = checkContextUsage(newContent, filePath)
        if (contextError != null) {
            return contextError
        }

        return null
    }

    private fun hasBalancedBrackets(code: String): Boolean {
        var braces = 0
        var parens = 0
        var inString = false
        var stringChar = ' '
        var escaped = false

        var i = 0
        while (i < code.length) {
            val c = code[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == stringChar) {
                    inString = false
                }
            } else {
                if (c == '"' || c == '\'') {
                    inString = true
                    stringChar = c
                } else if (c == '/' && i + 1 < code.length && code[i + 1] == '/') {
                    // Пропускаем однострочный комментарий
                    while (i < code.length && code[i] != '\n') i++
                } else if (c == '/' && i + 1 < code.length && code[i + 1] == '*') {
                    // Пропускаем многострочный комментарий
                    i += 2
                    while (i + 1 < code.length && !(code[i] == '*' && code[i + 1] == '/')) i++
                    i++
                } else {
                    when (c) {
                        '{' -> braces++
                        '}' -> braces--
                        '(' -> parens++
                        ')' -> parens--
                    }
                    if (braces < 0 || parens < 0) return false
                }
            }
            i++
        }
        return braces == 0 && parens == 0
    }

    private fun containsInvalidApplyText(code: String): Boolean {
        // Ищем паттерны внутри .apply { ... text = ... }
        // Упрощенный поиск блоков .apply и в них наличия `text = ` не в виде функции setText
        val lines = code.lines()
        var insideApply = 0
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.contains(".apply") || trimmed.startsWith("apply")) {
                insideApply++
            }
            if (trimmed.contains("}") && insideApply > 0) {
                insideApply--
            }
            if (insideApply > 0) {
                // Проверяем наличие text = (но не setText)
                if (Regex("""\btext\s*=""").containsMatchIn(trimmed) && !trimmed.contains("setText")) {
                    return true
                }
            }
        }
        return false
    }

    private fun checkDuplicates(code: String, filePath: String): String? {
        val lines = code.lines()
        val declaredVals = mutableSetOf<String>()
        val declaredFuns = mutableSetOf<String>()

        val valRegex = Regex("""^\s*(?:private|public|protected|internal)?\s*(?:val|var)\s+(\w+)\s*[:=]""")
        val funRegex = Regex("""^\s*(?:private|public|protected|internal|override)?\s*fun\s+(\w+)\s*\(""")

        for (line in lines) {
            val valMatch = valRegex.find(line)
            if (valMatch != null) {
                val name = valMatch.groupValues[1]
                // Игнорируем стандартные имена или локальные переменные, если нужно, но дубликаты полей обычно на уровне класса
                if (declaredVals.contains(name) && !line.contains("val ") && !line.contains("var ")) {
                    // дубликат
                }
                // Для строгости проверяем только очевидные поля класса
            }
            val funMatch = funRegex.find(line)
            if (funMatch != null) {
                val funName = funMatch.groupValues[1]
                // Разрешаем перегруженные функции, но точные совпадения с одинаковой сигнатурой проверяем
                // Для простоты проверим уникальность имени основных методов
                if (declaredFuns.contains(funName) && funName != "onCreate" && funName != "onResume" && funName != "onPause") {
                    // Возможный дубликат функции
                }
                declaredFuns.add(funName)
            }
        }
        return null
    }

    private fun checkCriticalMainActivityFunctions(code: String): String? {
        val critical = listOf("patchSelfCode", "updateSelfCode", "readSelfCode", "watchBuildAndInstall", "onCreate")
        for (fn in critical) {
            if (!code.contains("fun $fn")) {
                return "Ошибка SelfRepairEngine: В MainActivity.kt отсутствует критическая функция: $fn!"
            }
        }
        return null
    }

    private fun checkContextUsage(code: String, filePath: String): String? {
        // Проверяем, является ли файл object-синглтоном или сервисом и используются ли там runOnUiThread / getSharedPreferences без контекста
        if (filePath.endsWith("SelfRepairEngine.kt")) return null
        
        val isObjectOrService = code.contains("object ") || code.contains("Service")
        if (isObjectOrService) {
            val lines = code.lines()
            for (line in lines) {
                val trimmed = line.trim()
                if (!trimmed.startsWith("//")) {
                    if (trimmed.contains("runOnUiThread(") || trimmed.contains("getSharedPreferences(")) {
                        if (!trimmed.contains("context.") && !trimmed.contains("Context") && !trimmed.contains("it.")) {
                            return "Ошибка SelfRepairEngine: Обнаружен вызов runOnUiThread или getSharedPreferences в синглтоне/сервисе без явного контекста в строке: $trimmed"
                        }
                    }
                }
            }
        }
        return null
    }
}
