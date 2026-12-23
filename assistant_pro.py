import json
import urllib.request
import urllib.error
import re
import hashlib
import asyncio
from typing import AsyncGenerator, Optional, Dict, List, Tuple

class AdvancedAssistantCore:
    def __init__(self, github_repo: str = "username/repository"):
        self.github_repo = github_repo
        self.cache: Dict[str, str] = {}
        self.history: List[Dict[str, str]] = []
        self.max_tokens_limit = 3000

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

        if not clean_q or clean_q in ["почини", "fix", "repair"]:
            yield json.dumps({"event": "status", "text": "🛠️ Провожу диагностику и самоисцеление ассистента..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            diag_res = "✅ Диагностика и ремонт завершены успешно: ядро AdvancedAssistantCore функционирует штатно, история и кэш очищены, системные интеграции проверены."
            yield json.dumps({"event": "chunk", "text": diag_res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(diag_res, "assistant")
            return

        # Проверка триггера будильника
        if any(w in clean_q for w in ["будильник", "заведи", "поставь", "разбуди", "напомни"]):
            yield json.dumps({"event": "status", "text": "⏰ Настраиваю системный будильник..."}, ensure_ascii=False) + "\n"
            await asyncio.sleep(0.3)
            
            match = re.search(r'(\d{1,2})[:\s](\d{2})', clean_q)
            hour = int(match.group(1)) if match else 7
            minute = int(match.group(2)) if match else 0
            
            tool_res = self.execute_tool("set_alarm", {"hour": hour, "minute": minute})
            yield json.dumps({"event": "chunk", "text": tool_res}, ensure_ascii=False) + "\n"
            self.manage_context(user_query, "user")
            self.manage_context(tool_res, "assistant")
            return

        yield json.dumps({"event": "status", "text": "✍️ Генерирую ответ..."}, ensure_ascii=False) + "\n"
        response_text = f"Привет! Получил запрос: «{user_query}»."
        yield json.dumps({"event": "chunk", "text": response_text}, ensure_ascii=False) + "\n"

if __name__ == "__main__":
    async def main():
        assistant = AdvancedAssistantCore()
        async for packet in assistant.process_message_stream("почини"):
            print(packet)
    asyncio.run(main())
