# 3. Плагин со скриптом

Скрипт нужен, если плагин должен сам что-то считать, следить за файлом, менять текст или показывать панель. Подойдёт любой язык. Здесь — Python.

## Как это работает

aivrelon запускает скрипт и присылает ему события, по одному в строке. Скрипт печатает действия, тоже по одному в строке. И то и другое — JSON.

```text
aivrelon → {"event":"command","command":"count","file":"src/a.py","text":"...", ...}
скрипт   → {"do":"message","text":"12 words"}
скрипт   → {"do":"done"}
```

**Главное правило: после каждого события напечатайте `{"do":"done"}`.** Только тогда придёт следующее. Если ждать дольше 10 секунд, скрипт остановится.

## Счётчик слов

`plugin.json`:

```json
{
  "$schema": "./plugin.schema.json",
  "id": "word-count",
  "name": "Word count",
  "version": "1.0.0",
  "api": 1,
  "description": "Counts words while you type.",
  "main": "main.py",
  "events": ["opened", "changed"],
  "permissions": ["files.read"],
  "commands": [
    { "id": "count", "title": "Count words", "show": ["toolbar", "search"] }
  ]
}
```

`main.py`:

```python
import json
import sys


def send(**action):
    print(json.dumps(action), flush=True)


for line in sys.stdin:
    event = json.loads(line)
    words = len(event["text"].split())
    send(do="panel", title="Word count", show=event["event"] == "command", items=[
        {"type": "text", "style": "title", "text": f"{words} words"},
        {"type": "text", "style": "muted", "text": event.get("file", "No file")},
    ])
    send(do="done")
```

Установите папку. Слева появится кнопка панели, а число будет меняться, пока вы печатаете.

## Что важно знать

- **Разрешения.** Текст файла приходит, только если в `permissions` есть `files.read`. Чтобы менять текст, нужен `files.write`, спрашивать ИИ — `ai`, запускать программы — `run`.
- **События.** О командах и панели скрипт узнаёт всегда. Об открытии, изменении, сохранении файла и о выделении — если перечислить их в `events`.
- **Панель.** Присылайте её целиком каждый раз. То, что человек печатает в поле, не пропадёт.
- **Правка файла.** Вместе с новым текстом верните `version` из события: `send(do="edit", text=new, version=event["version"])`. Если за это время напечатали что-то ещё, правка пропустится.
- **Ответы.** Добавьте к действию `id`, и результат придёт событием `answer` с тем же `id`. Так приходит ответ ИИ.
- **Вопросы к ИИ.** Только после действия человека, по одному и не больше пяти подряд.
- **Ошибки.** Всё, что скрипт печатает не в JSON, попадает во вкладку **Logs**. После второго сбоя за 10 минут плагин выключается, причина видна в **Settings → Plugins**.

## Проверка

Проверка запускает скрипт на пробном файле и по разу нажимает все его кнопки. Программы и ИИ она не запускает.

```bash
/Applications/aivrelon.app/Contents/MacOS/aivrelon --check-plugin ~/my-plugin
```

На Windows укажите папку, которую выбрали при установке aivrelon. Результат появится в файле `check.txt`:

```powershell
Start-Process -Wait "C:\путь\к\aivrelon\aivrelon.exe" -ArgumentList "--check-plugin", ".", "check.txt"; Get-Content check.txt
```

Если всё в порядке, последняя строка — `OK`.

Дальше посмотрите примеры [todo-list](../../examples/plugins/todo-list/main.py) на Python и [tidy-text](../../examples/plugins/tidy-text/main.js) на JavaScript. Все события и действия — в [справочнике](reference.md).
