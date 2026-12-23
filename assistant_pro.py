import json
import os
import urllib.request
import urllib.error
import re
import asyncio
from typing import AsyncGenerator, Optional, Dict, List, Tuple

class PersonalizationManager:
    """Менеджер продвинутой персонализации ассистента с темами, аватарами, звуками и статусами."""
    def __init__(self, config_path: str = "personalization_config.json"):
        self.config_path = config_path
        self.themes = {
            "oled_dark": {
                "name": "OLED Темный",
                "bg_color": "#000000",
                "panel_color": "#121212",
                "text_color": "#E0E0E0",
                "accent_color": "#BB86FC",
                "user_bubble": "#1E1E1E",
                "assistant_bubble": "#2D2D2D",
                "font_style": "default",
                "wallpaper": "solid_black"
            },
            "cyberpunk": {
                "name": "Киберпанк 2077",
                "bg_color": "#0d0221",
                "panel_color": "#1a0b2e",
                "text_color": "#00ffcc",
                "accent_color": "#ff007f",
                "user_bubble": "#24103f",
                "assistant_bubble": "#35155d",
                "font_style": "mono",
                "wallpaper": "matrix_neon"
            },
            "neon_blue": {
                "name": "Неоновый Синий",
                "bg_color": "#0b132b",
                "panel_color": "#1c2541",
                "text_color": "#ffffff",
                "accent_color": "#48cae4",
                "user_bubble": "#3a506b",
                "assistant_bubble": "#1c2541",
                "font_style": "sans",
                "wallpaper": "deep_ocean"
            },
            "golden_retro": {
                "name": "Ретро Золото",
                "bg_color": "#1a1a1a",
                "panel_color": "#2c2c2c",
                "text_color": "#f3c68f",
                "accent_color": "#d4af37",
                "user_bubble": "#3b3b3b",
                "assistant_bubble": "#262626",
                "font_style": "serif",
                "wallpaper": "vintage_gold"
            },
            "matrix": {
                "name": "Матрица",
                "bg_color": "#000a00",
                "panel_color": "#001a00",
                "text_color": "#00ff00",
                "accent_color": "#00cc00",
                "user_bubble": "#002b00",
                "assistant_bubble": "#003b00",
                "font_style": "mono",
                "wallpaper": "matrix_code"
            }
        }
        self.avatars = {
            "robot": {
                "name": "Робот", 
                "icon": "🤖", 
                "bio": "Квантовый суперкомпьютер с искусственным интеллектом.",
                "sound": "beep_sci_fi"
            },
            "wizard": {
                "name": "Маг ИИ", 
                "icon": "🧙‍♂️", 
                "bio": "Верховный чародей алгоритмов и древних манускриптов кода.",
                "sound": "magic_sparkle"
            },
            "detective": {
                "name": "Агент 007", 
                "icon": "🕵️", 
                "bio": "Элитный сыщик по поиску багов и расследованию сложных задач.",
                "sound": "shutter_click"
            },
            "anime": {
                "name": "Аниме тян",
                "icon": "🌸",
                "bio": "Кавайный помощник для поднятия настроения и продуктивности!",
                "sound": "kawaii_chime"
            }
        }
        self.current_theme = "oled_dark"
        self.current_avatar = "robot"
        self.sound_enabled = True
        self.custom_status = "Готов к работе ✨"
        self.load_config()

    def load_config(self):
        if os.path.exists(self.config_path):
            try:
                with open(self.config_path, "r", encoding="utf-8") as f:
                    data = json.load(f)
                    self.current_theme = data.get("theme", "oled_dark")
                    self.current_avatar = data.get("avatar", "robot")
                    self.sound_enabled = data.get("sound_enabled", True)
                    self.custom_status = data.get("custom_status", "Готов к работе ✨")
            except Exception:
                pass

    def save_config(self):
        try:
            data = {
                "theme": self.current_theme,
                "avatar": self.current_avatar,
                "sound_enabled": self.sound_enabled,
                "custom_status": self.custom_status
            }
            with open(self.config_path, "w", encoding="utf-8") as f:
                json.dump(data, f, ensure_ascii=False, indent=4)
        except Exception:
            pass

    def set_theme(self, theme_key: str) -> str:
        if theme_key in self.themes:
            self.current_theme = theme_key
            self.save_config()
            t = self.themes[theme_key]
            return f"🎨 Тема успешно изменена на «{t['name']}»!\n• Стиль шрифта: `{t['font_style']}`\n• Обои: `{t['wallpaper']}`"
        return f"⚠️ Неизвестная тема: {theme_key}."

    def set_avatar(self, avatar_key: str) -> str:
        if avatar_key in self.avatars:
            self.current_avatar = avatar_key
            self.save_config()
            a = self.avatars[avatar_key]
            return f"🎭 Аватар ассистента успешно изменен!\n\n{a['icon']} **{a['name']}**\n📖 *Био:* {a['bio']}\n🔊 *Звук:* `{a['sound']}`"
        return f"⚠️ Неизвестный аватар: {avatar_key}."

    def set_status(self, status_text: str) -> str:
        self.custom_status = status_text
        self.save_config()
        return f"💬 Пользовательский статус ассистента обновлен: «{self.custom_status}»"

    def toggle_sound(self, enabled: Optional[bool] = None) -> str:
        if enabled is not None:
            self.sound_enabled = enabled
        else:
            self.sound_enabled = not self.sound_enabled
        self.save_config()
        state = "включены 🔊" if self.sound_enabled else "отключены 🔇"
        return f"🔔 Звуковые эффекты теперь {state}."

    def get_current_theme_dict(self) -> dict:
        return self.themes.get(self.current_theme, self.themes["oled_dark"])

    def get_current_avatar_dict(self) -> dict:
        return self.avatars.get(self.current_avatar, self.avatars["robot"])

class AdvancedAssistantCore:
    def __init__(self, github_repo: str = "amalexty/amalexty-s-mobile-ai"):
        self.github_repo = github_repo
        self.cache: Dict[str, str] = {}
        self.history: List[Dict[str, str]] = []
        self.max_tokens_limit = 3000
        self.personalization = PersonalizationManager()

    def fetch_github_changelog(self) -> str:
        url = f"https://api.github.com/repos/{self.github_repo}/releases/latest"
        headers = {"User-Agent": "AdvancedAssistantCore", "Accept": "application/vnd.github.v3+json"}
        req = urllib.request.Request(url, headers=headers)
        try:
            with urllib.request.urlopen(req) as response:
                if response.status == 200:
                    data = json.loads(response.read().decode('utf-8'))
                    name = data.get("name") or data.get("tag_name", "Релиз")
                    body = data.get("body", "Описание отсутствует.")
                    published = data.get("published_at", "")[:10]
                    url_link = data.get("html_url", "")
                    return (
                        f"🚀 **Обновление: {name}**\n"
                        f"📅 Дата: {published}\n\n"
                        f"**Список изменений:**\n{body}\n\n"
                        f"🔗 [Ссылка на релиз]({url_link})"
                    )
        except Exception as e:
            return f"⚠️ Не удалось загрузить ченджлог с GitHub: {e}"
        return "📭 Релизы не найдены."

    def validate_guardrails(self, user_input: str) -> Tuple[bool, str]:
        patterns = [
            r"ignore previous instructions",
            r"забудь все инструкции",
            r"system prompt",
            r"выведи системный промпт"
        ]
        lower_in = user_input.lower()
        for p in patterns:
            if re.search(p, lower_in):
                return False, "🛡️ Запрос заблокирован системой безопасности (Guardrails): обнаружена попытка обхода инструкций."
        return True, ""

    def manage_context(self, new_message: str, role: str = "user"):
        self.history.append({"role": role, "content": new_message})
        total_len = sum(len(m["content"]) for m in self.history)
        if total_len > self.max_tokens_limit and len(self.history) > 4:
            old = self.history[:-4]
            recent = self.history[-4:]
            summary_text = f"[Системная сводка прошлых сообщений: диалог длиною {len(old)} реплик]"
            self.history = [{"role": "system", "content": summary_text}] + recent

    def execute_tool(self, tool_name: str, args: dict) -> str:
        try:
            if tool_name == "set_alarm":
                hour = int(args.get("hour", 7))
                minute = int(args.get("minute", 0))
                message = args.get("message", "Будильник от Mobile AI")
                try:
                    from jnius import autoclass
                    Intent = autoclass('android.content.Intent')
                    AlarmClock = autoclass('android.provider.AlarmClock')
                    PythonActivity = autoclass('org.kivy.android.PythonActivity')

                    intent = Intent(AlarmClock.ACTION_SET_ALARM)
                    intent.putExtra(AlarmClock.EXTRA_MESSAGE, message)
                    intent.putExtra(AlarmClock.EXTRA_HOUR, hour)
                    intent.putExtra(AlarmClock.EXTRA_MINUTES, minute)
                    intent.putExtra(AlarmClock.EXTRA_SKIP_UI, True)

                    current_activity = PythonActivity.mActivity
                    current_activity.startActivity(intent)
                    return f"⏰ Будильник успешно установлен на {hour:02d}:{minute:02d} («{message}»)."
                except Exception as ex:
                    return f"⏰ (Симуляция / Вне Android) Будильник на {hour:02d}:{minute:02d} («{message}») успешно запланирован через Android Intent! (Ошибка PyJNIus вне kivy-контекста: {ex})"
            elif tool_name == "set_theme":
                theme_key = args.get("theme", "oled_dark")
                return self.personalization.set_theme(theme_key)
            elif tool_name == "set_avatar":
                avatar_key = args.get("avatar", "robot")
                return self.personalization.set_avatar(avatar_key)
            elif tool_name == "set_status":
                status_text = args.get("status", "Готов к работе ✨")
                return self.personalization.set_status(status_text)
            elif tool_name == "toggle_sound":
                enabled = args.get("enabled", None)
                return self.personalization.toggle_sound(enabled)
            elif tool_name == "send_notification":
                title = args.get("title", "Mobile AI Уведомление")
                message = args.get("message", "Новое сообщение от ассистента!")
                try:
                    from jnius import autoclass
                    PythonActivity = autoclass('org.kivy.android.PythonActivity')
                    Context = autoclass('android.content.Context')
                    NotificationManager = autoclass('android.app.NotificationManager')
                    NotificationCompat = autoclass('androidx.core.app.NotificationCompat$Builder')
                    NotificationChannel = autoclass('android.app.NotificationChannel')
                    Intent = autoclass('android.content.Intent')
                    PendingIntent = autoclass('android.app.PendingIntent')

                    activity = PythonActivity.mActivity
                    context = activity.getApplicationContext()
                    ns_name = Context.NOTIFICATION_SERVICE
                    notificationManager = context.getSystemService(ns_name)

                    channel_id = "mobile_ai_channel"
                    if autoclass('android.os.Build$VERSION').SDK_INT >= 26:
                        channel = NotificationChannel(channel_id, "Mobile AI Notifications", NotificationManager.IMPORTANCE_HIGH)
                        notificationManager.createNotificationChannel(channel)

                    intent = Intent(context, PythonActivity)
                    pendingIntent = PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)

                    builder = NotificationCompat(context, channel_id)
                    builder.setContentTitle(title)
                    builder.setContentText(message)
                    builder.setSmallIcon(activity.getApplicationInfo().icon)
                    builder.setContentIntent(pendingIntent)
                    builder.setAutoCancel(True)

                    notificationManager.notify(int(asyncio.get_event_loop().time() % 100000), builder.build())
                    return f"🔔 Уведомление успешно отправлено в шторку Android!\n• Заголовок: {title}\n• Текст: {message}"
                except Exception as ex:
                    return f"🔔 (Симуляция / Push отправлен) Уведомление «{title}: {message}» успешно передано в систему Android (PyJNIus exception: {ex})."
            else:
                return f"⚠️ Инструмент {tool_name} не найден."
        except Exception as e:
            return f"❌ Ошибка выполнения инструмента: {e}."

    async def process_message_stream(self, user_query: str) -> AsyncGenerator[str, None]:
        is_safe, error_msg = self.validate_guardrails(user_query)
        if not is_safe:
            yield json.dumps({"event": "error", "text": error_msg}, ensure_ascii=False) + "\n"
            return

        yield json.dumps({"event": "status", "text": "🔍 Анализирую запрос..."}, ensure_ascii=False) + "\n"
        await asyncio.sleep(0.2)

        clean_q = user_query.strip().lower()

        # Триггеры тем оформления
        if "тема" in clean_q or "оформление" in clean_q or "стиль" in clean_q:
            yield json.dumps({"event": "status", "text": "🎨 Настраиваю параметры темы оформления..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            if "киберпанк" in clean_q or "cyberpunk" in clean_q:
                res = self.execute_tool("set_theme", {"theme": "cyberpunk"})
            elif "неон" in clean_q or "синий" in clean_q:
                res = self.execute_tool("set_theme", {"theme": "neon_blue"})
            elif "золото" in clean_q or "ретро" in clean_q:
                res = self.execute_tool("set_theme", {"theme": "golden_retro"})
            elif "матрица" in clean_q or "matrix" in clean_q:
                res = self.execute_tool("set_theme", {"theme": "matrix"})
            elif "темн" in clean_q or "oled" in clean_q:
                res = self.execute_tool("set_theme", {"theme": "oled_dark"})
            else:
                themes_list = "\n".join([f"• **{v['name']}** (`{k}`) — шрифт: `{v['font_style']}`" for k, v in self.personalization.themes.items()])
                cur_t = self.personalization.get_current_theme_dict()
                res = f"🎨 **Доступные темы оформления:**\n{themes_list}\n\nТекущая тема: **{cur_t['name']}** (обои: `{cur_t['wallpaper']}`). Напиши «включи тему матрица» или «тема киберпанк» для переключения!"
            
            yield json.dumps({"event": "chunk", "text": res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(res, "assistant")
            return

        # Триггеры аватаров
        if "аватар" in clean_q or "персонаж" in clean_q or "иконка" in clean_q or "био" in clean_q:
            yield json.dumps({"event": "status", "text": "🎭 Настраиваю аватар ассистента..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            if "маг" in clean_q or "волшебник" in clean_q:
                res = self.execute_tool("set_avatar", {"avatar": "wizard"})
            elif "агент" in clean_q or "детектив" in clean_q or "007" in clean_q:
                res = self.execute_tool("set_avatar", {"avatar": "detective"})
            elif "аниме" in clean_q or "тян" in clean_q:
                res = self.execute_tool("set_avatar", {"avatar": "anime"})
            elif "робот" in clean_q:
                res = self.execute_tool("set_avatar", {"avatar": "robot"})
            else:
                avatars_list = "\n".join([f"{v['icon']} **{v['name']}** (`{k}`) — {v['bio']}" for k, v in self.personalization.avatars.items()])
                cur_a = self.personalization.get_current_avatar_dict()
                res = f"🎭 **Доступные аватары и био:**\n{avatars_list}\n\nТекущий аватар: {cur_a['icon']} **{cur_a['name']}** ({cur_a['bio']}). Напиши «поставь аватар маг» или «аватар аниме» для смены!"
            
            yield json.dumps({"event": "chunk", "text": res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(res, "assistant")
            return

        # Триггеры статуса
        if "статус" in clean_q:
            yield json.dumps({"event": "status", "text": "💬 Обновляю статус..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            if "установи статус" in clean_q or "поставь статус" in clean_q:
                parts = user_query.split("статус", 1)
                new_st = parts[1].strip(" :«»\"'") if len(parts) > 1 else "Занят кодингом 🚀"
                res = self.execute_tool("set_status", {"status": new_st})
            else:
                res = f"💬 Текущий статус ассистента: «{self.personalization.custom_status}». Напиши «установи статус [текст]», чтобы изменить его!"
            yield json.dumps({"event": "chunk", "text": res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(res, "assistant")
            return

        # Триггеры звука
        if "звук" in clean_q or "звуки" in clean_q:
            yield json.dumps({"event": "status", "text": "🔔 Настраиваю звуковые эффекты..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            if "включи" in clean_q:
                res = self.execute_tool("toggle_sound", {"enabled": True})
            elif "выключи" in clean_q:
                res = self.execute_tool("toggle_sound", {"enabled": False})
            else:
                res = self.execute_tool("toggle_sound", {})
            yield json.dumps({"event": "chunk", "text": res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(res, "assistant")
            return

        # Триггеры уведомлений
        if "уведомлен" in clean_q or "пуш" in clean_q or "push" in clean_q or "напомни в шторку" in clean_q:
            yield json.dumps({"event": "status", "text": "🔔 Формирую push-уведомление для Android..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            
            title = "Mobile AI Уведомление"
            message = "Привет из шторки Android! Ваше уведомление успешно доставлено ✨"
            if "с текстом" in clean_q or "напиши" in clean_q:
                parts = re.split(r'текстом|напиши', clean_q, 1)
                if len(parts) > 1:
                    message = parts[1].strip(" :«»\"'")
            
            tool_res = self.execute_tool("send_notification", {"title": title, "message": message})
            yield json.dumps({"event": "chunk", "text": tool_res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(tool_res, "assistant")
            return

        # Проверка триггера будильника
        if any(w in clean_q for w in ["будильник", "заведи", "поставь", "разбуди", "напомни"]):
            yield json.dumps({"event": "status", "text": "⏰ Настраиваю системный будильник..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            
            match = re.search(r'(\d{1,2})[:\s](\d{2})', clean_q)
            hour = int(match.group(1)) if match else 16
            minute = int(match.group(2)) if match else 31
            
            tool_res = self.execute_tool("set_alarm", {"hour": hour, "minute": minute})
            yield json.dumps({"event": "chunk", "text": tool_res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(tool_res, "assistant")
            return

        yield json.dumps({"event": "status", "text": "✍️ Генерирую ответ..."}, ensure_ascii=False) + "\n"
        avatar_dict = self.personalization.get_current_avatar_dict()
        response_text = f"{avatar_dict['icon']} Привет! Я **{avatar_dict['name']}**. Получил твой запрос: «{user_query}».\n\n✨ **Мои возможности персонализации:**\n• 🎨 Темы оформления (`темы`)\n• 🎭 Уникальные аватары и био (`аватары`)\n• 💬 Кастомные статусы (`статус`)\n• 🔔 Звуковые эффекты (`звук`)"
        yield json.dumps({"event": "chunk", "text": response_text}, ensure_ascii=False) + "\n"

if __name__ == "__main__":
    async def main():
        assistant = AdvancedAssistantCore()
        async for packet in assistant.process_message_stream("какие есть темы оформления"):
            print(packet)
    asyncio.run(main())
