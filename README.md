# aivrelon для Linux

Редактор кода и IDE. Эта версия — для Arch и систем на его основе (Manjaro, EndeavourOS, CachyOS). Для остальных Linux есть архив.

## Установка на Arch

Скачайте файл `aivrelon-<версия>-x86_64.pkg.tar.zst` со страницы Releases и выполните в папке с ним:

```bash
sudo pacman -U aivrelon-*.pkg.tar.zst
```

Программа появится в меню приложений, команда — `aivrelon`. Своя Java внутри. Удаление: `sudo pacman -R aivrelon`. Настройки остаются.

## Другие Linux

Распакуйте `aivrelon-<версия>-linux-x86_64.tar.gz` и запустите `aivrelon/bin/aivrelon`.

## Что знать заранее

- На Wayland программа работает через XWayland (пакет `xorg-xwayland`). При масштабе 125% или 150% текст может быть размытым.
- Чтобы вход в GitHub запоминался: `git config --global credential.helper /usr/lib/git-core/git-credential-libsecret`.
- Голосовой ввод (кнопка Voice): русский и английский, распознаёт Whisper на этом компьютере. При первом нажатии aivrelon предложит поставить `whisper-cpp` через pacman и скачать модель (574 МБ).
- Центра загрузок здесь нет: программы на Arch ставит `pacman`.

## Сборка из исходников

Одна команда: она скачает JDK 25 и Scala CLI в папку `.tools`, если их нет, и соберёт программу.

```bash
./setup.sh
```

Без экрана (на сервере) нужен пакет `xorg-server-xvfb`. Если всё уже установлено, можно собрать напрямую:

```bash
./build-linux.sh
```

```bash
./run.sh
```

## Python checks

**Code → Install Python Checks** puts [Ruff](https://docs.astral.sh/ruff/) and basedpyright into `~/.aivrelon/python`. Mistakes then show while you type and before a run, with fixes where the programs have them.

**Finding your way** — **Edit → Find in Files** (Ctrl/⌘+Shift+F) searches and replaces across the project. **Navigate** has Recent Files (Ctrl/⌘+E) and bookmarks, **Git → Annotate Lines** shows who changed each line.

**.editorconfig** — Tab and Shift+Tab use the indentation of the project, and saving follows its rules for line ends, the last line and spaces at the ends of lines.

**Local history** — every save keeps what the file had. **File → Local History** shows the versions and brings one back, without Git. They stay in `~/.aivrelon/history`, up to 50 for a file and 30 days.

**Spring settings** — `application.properties` and `application.yml` suggest the settings of Spring Boot and their values, read from the jars that Maven or Gradle downloaded. Nothing of the project is run.

**HTTP requests** — write requests in a `.http` file, as in IntelliJ IDEA, put the cursor on one and choose **Run → Send HTTP Request** (Ctrl/⌘+Enter). The answer opens beside the code.

**Tests tree** — **Run → Run Tests** shows the tests of Maven, Gradle and pytest in the Tests tab, with the failures first; a double click opens the place.
**Two files** — **View → Split Editor** (Ctrl/⌘+\\) puts the file beside the editor. A click in either side works there.
**Several cursors** — Ctrl/⌘+Alt+N selects the next occurrence of the word, Ctrl/⌘+Alt+Up and Down add a cursor above or below, Alt+click adds one anywhere. Esc leaves one.
**Conflicts** — **Git → Resolve Conflicts** shows yours, theirs and the result side by side, one difference at a time.

**Debugging Java and Kotlin** — click a line number, open the file with `main` and press the bug button: stop at lines and at errors, step over, into and out, look into variables. Works with plain files, Maven and Gradle.
