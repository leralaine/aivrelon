# 4. Полный доступ

Такой плагин работает внутри aivrelon и может менять любую часть окна: добавлять панели, инструменты и свой редактор, раскрашивать новые языки, менять стили. Пишется на Java, а при желании на Scala или Kotlin.

**Сначала подумайте о [скрипте](3-script.md).** Скрипт проще, а его сбой не мешает программе. Полный доступ нужен, когда не хватает готовых элементов панели или надо изменить само окно.

## Первый плагин

Папка плагина:

```text
my-plugin/
  plugin.json
  src/example/Hello.java
```

`plugin.json`:

```json
{
  "$schema": "./plugin.schema.json",
  "id": "hello-panel",
  "name": "Hello panel",
  "version": "1.0.0",
  "api": 1,
  "description": "Counts the lines of the open file in a panel of its own.",
  "jar": "plugin.jar",
  "class": "example.Hello",
  "commands": [
    { "id": "show", "title": "Show hello", "show": ["toolbar", "search"] }
  ]
}
```

`src/example/Hello.java`:

```java
package example;

import aivrelon.plugin.EditorState;
import aivrelon.plugin.Plugin;
import aivrelon.plugin.PluginContext;
import javafx.scene.control.Label;
import javafx.scene.layout.VBox;

public class Hello implements Plugin {
    private final Label lines = new Label();

    @Override
    public void start(PluginContext context) {
        VBox box = new VBox(lines);
        box.getStyleClass().add("side-view");
        context.addPanel("hello", "Hello", box);
        context.onCommand("show", () -> context.showPanel("hello"));
        context.onEvent("opened", this::count);
        context.onEvent("changed", this::count);
        count(context.current());
    }

    private void count(EditorState state) {
        lines.setText(state.text().lines().count() + " lines");
    }
}
```

Установите папку: **Settings → Plugins → Install folder…**. Файл `plugin.jar` делать не нужно: aivrelon сама соберёт его из папки `src`. Отдельно ставить Java тоже не нужно.

Плагин на Scala или Kotlin соберите сами и положите готовый jar в папку. Для сборки нужен `aivrelon.jar` из программы: на Mac он лежит в `aivrelon.app/Contents/app`, на Windows — в папке `app` рядом с `aivrelon.exe`.

## Что умеет `context`

| Метод | Что делает |
|---|---|
| `addPanel(id, title, node)` | Панель слева со своей кнопкой |
| `showPanel(id)` | Открывает панель |
| `showInEditor(node)` | Закрывает редактор вашим содержимым |
| `addToolbarItem(node)`, `addStatusItem(node)` | Элемент сверху или в строке состояния |
| `addMenuItem(item)` | Пункт меню редактора |
| `addStyle(css)` | Стили JavaFX CSS. Цвета темы: `-forge-text`, `-forge-accent` и другие |
| `addSyntax(extension, rules)` | Раскраска файлов с этим расширением. Ключ — регулярное выражение, значение — `keyword`, `string`, `comment`, `number`, `type-name` или `call`. Файлы с новым расширением появятся в списке, когда проект откроют снова |
| `onCommand(id, action)` | Команда из `plugin.json`, у которой нет `ask`, `insert` и `run` |
| `onEvent(name, action)` | События `opened`, `changed`, `saved`, `selection` |
| `onStop(action)` | Выполнить при выключении |
| `current()` | Открытый файл, его текст, выделение и папка проекта |
| `files()`, `read(file)`, `open(file, line)` | Файлы проекта |
| `replaceText(text)`, `replaceSelection(text)` | Правка открытого файла, её можно отменить |
| `saveAll()` | Сохраняет изменённые файлы, спросив человека; `false` — он отказался |
| `filesChanged()` | Плагин сам записал файлы: открытые перечитываются с диска |
| `run(command)` | Запустить программу |
| `ask(text)` | Спросить ИИ. Настройки AI Access действуют и здесь |
| `message(text)`, `log(text)` | Строка внизу окна и запись во вкладке Logs |
| `folder()` | Папка установленного плагина. При обновлении она заменяется |
| `stage()`, `root()`, `editor()` | Само окно, его содержимое и редактор |

Методы, которые что-то добавляют, возвращают `Runnable`: вызовите его, чтобы убрать добавленное раньше.

## Что важно знать

- **Выключение.** Всё, что добавлено через `context`, aivrelon уберёт сама. То, что вы изменили напрямую через `root()`, `stage()` или `editor()`, верните в методе `stop()`.
- **Окно не ждёт.** `start`, события и кнопки работают в потоке окна. Долгую работу запускайте в отдельном потоке, а окно меняйте через `Platform.runLater`.
- **Ошибки.** Плагин, который не смог запуститься, выключается сразу, остальные — после второй ошибки за 10 минут. Причина видна в **Settings → Plugins**.
- **Если aivrelon не запустилась.** Если программа закрылась в первые 10 секунд после старта плагинов, в следующий раз она откроется без них и предложит решить, что с ними делать.
- **Библиотеки.** Каждый плагин загружается отдельно, поэтому разные версии одной библиотеки не мешают друг другу. Чужие библиотеки надо положить внутрь готового jar.
- **Названия частей окна** (`.ai-panel`, `.bottom-tabs` и другие) могут поменяться в новых версиях aivrelon. Проверяйте, что часть нашлась.

## Примеры

- [markdown-view](../../examples/plugins/markdown-view/src/example/MarkdownView.java) — панель, которая рисует Markdown, и раскраска файлов `.md`.
- [focus-mode](../../examples/plugins/focus-mode/src/example/FocusMode.java) — прячет всё, кроме кода, и возвращает обратно.
