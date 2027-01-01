package forge

import java.nio.file.{Files, Path}

/** What VS Code and the JetBrains IDEs leave on a computer, written into a home of the test, and what aivrelon takes
  * from it. The SQLite file was made by sqlite3 3.51 with pages of 512 bytes, so it has overflow and interior pages.
  */
class EditorImportTest extends munit.FunSuite:
  private val homes = FunFixture[Path](_ => Files.createTempDirectory("aivrelon-import"), PluginRepositories.deleteTree)
  private def mac(home: Path) = EditorImport.Places(AiSetup.System.Mac, home, None, None)
  private def write(file: Path, text: String): Path =
    Files.createDirectories(file.getParent)
    Files.writeString(file, text)

  test("the rows of a table come out of an SQLite file, with overflow pages and every kind of value") {
    val rows = SqliteRead.rows(Path.of("test/data/vscode-state.vscdb"), "ItemTable")
    assertEquals(rows.size, 85)
    val byKey = rows.map(row => row(0).asInstanceOf[String] -> row(1)).toMap
    assertEquals(byKey("setting.07"), "value 7")
    assertEquals(byKey("number"), 42L)
    assertEquals(byKey("negative"), -300000L)
    assertEquals(byKey("real"), 2.5)
    assertEquals(byKey("nothing"), null)
    val long = SqliteRead.text(byKey("history.recentlyOpenedPathsList")).get
    assertEquals(long.length, 1941)
    assert(long.startsWith("{\"entries\":[") && long.endsWith("]}"), long.takeRight(40))
    intercept[SqliteRead.SqliteError](SqliteRead.read(
      "not a database at all, not at all!".getBytes.padTo(200, 0.toByte),
      "x"
    ))
    intercept[SqliteRead.SqliteError](SqliteRead.rows(Path.of("test/data/vscode-state.vscdb"), "NoSuchTable"))
  }

  homes.test("the recent folders of VS Code come from its state file; files, workspaces and remote folders do not") {
    home =>
      val user = home.resolve("User")
      Files.createDirectories(user.resolve("globalStorage"))
      Files.copy(Path.of("test/data/vscode-state.vscdb"), user.resolve("globalStorage/state.vscdb"))
      val folders = EditorImport.recentFolders(user)
      assertEquals(folders.size, 40)
      assertEquals(folders.head, Path.of(java.net.URI.create("file:///home/dev/project-0")))
  }

  homes.test(
    "VS Code: its keys, its theme from an extension, its text size, no quick suggestions and its recent folders"
  ) {
    home =>
      val user = home.resolve("Library/Application Support/Code/User")
      write(
        user.resolve("settings.json"),
        """{
          |  // the person's comment
          |  "editor.fontSize": 15,
          |  "workbench.colorTheme": "Night Sea", /* a block comment */
          |  "editor.quickSuggestions": { "other": "off", "comments": "off", "strings": "off" },
          |  "url": "https://example.com/not//a/comment",
          |}""".stripMargin
      )
      write(
        user.resolve("keybindings.json"),
        """[
          |  { "key": "cmd+alt+l", "command": "editor.action.formatDocument", "when": "editorTextFocus" },
          |  { "key": "ctrl+k ctrl+c", "command": "editor.action.commentLine" },
          |  { "key": "shift+f12", "command": "workbench.action.quickOpen" },
          |  { "key": "cmd+u", "command": "some.extension.command" },
          |]""".stripMargin
      )
      val project = Files.createDirectories(home.resolve("work/shop"))
      write(
        user.resolve("globalStorage/storage.json"),
        s"""{"openedPathsList": {"entries": [{"folderUri": "${project.toUri}"}, {"folderUri": "file:///gone/away"}]}}"""
      )
      val theme = home.resolve(".vscode/extensions/sea.night-1.0.0")
      write(
        theme.resolve("package.json"),
        """{"contributes": {"themes": [{"label": "%night%", "uiTheme": "vs-dark", "path": "./themes/night.json"}]}}"""
      )
      write(theme.resolve("package.nls.json"), """{"night": "Night Sea"}""")
      write(
        theme.resolve("themes/base.json"),
        """{"colors": {"editor.background": "#101820", "editor.foreground": "#d0d8e0", "focusBorder": "#3fa0ffcc"},
          | "tokenColors": [{"scope": "comment", "settings": {"foreground": "#607080"}}]}""".stripMargin
      )
      write(
        theme.resolve("themes/night.json"),
        """{"include": "./base.json", "colors": {"sideBar.background": "#0c141c"},
          | "tokenColors": [{"scope": ["keyword", "storage.type"], "settings": {"foreground": "#ff7a90"}},
          |  {"scope": "string", "settings": {"foreground": "#a0e080"}}]}""".stripMargin
      )
      val found = EditorImport.found(mac(home))
      assertEquals(found.map(_.title), Vector("Visual Studio Code"))
      val read = EditorImport.read(found.head, mac(home))
      assertEquals(read.keymap, Some(Keymap.VSCode))
      // A chord of two presses and a command aivrelon does not have stay in VS Code.
      assertEquals(
        read.keys,
        Map("Reformat Code" -> "Shortcut+Alt+L", "Search Files and Commands…" -> "Shift+F12")
      )
      assertEquals(read.fontSize, Some(15))
      assertEquals(read.autoComplete, Some(false))
      assertEquals(read.recent, Vector(project))
      assertEquals(read.themeName, Some("Night Sea"))
      val made = read.theme.get.toOption.get
      assertEquals((made.name, made.base, made.codeBackground), ("Night Sea", "dark", "#101820"))
      assertEquals(made.code.get("keyword"), Some("#ff7a90"))
      assertEquals(made.code.get("string"), Some("#a0e080"))
      assertEquals(made.code.get("comment"), Some("#607080"))
      assertEquals(ThemeContract.validate(made), Right(made))
      assertEquals(
        read.lines.map(_._1),
        Vector(ImportPart.Keys, ImportPart.Theme, ImportPart.Settings, ImportPart.Recent)
      )
  }

  homes.test("a VS Code theme that is not among the extensions gives aivrelon's nearest theme, and says so") { home =>
    write(
      home.resolve("Library/Application Support/VSCodium/User/settings.json"),
      """{"workbench.colorTheme": "Quiet Light"}"""
    )
    val read = EditorImport.read(EditorImport.found(mac(home)).head, mac(home))
    assertEquals(read.from, "VSCodium")
    assertEquals(read.theme, Some(Left("Light")))
    assert(read.notes.exists(_.contains("Quiet Light")), read.notes)
    assertEquals(read.fontSize, None)
    assertEquals(read.recent, Vector.empty)
  }

  homes.test(
    "IntelliJ IDEA: the newest version, its keys, its own scheme, its text size, its habits and its projects"
  ) {
    home =>
      val base = home.resolve("Library/Application Support/JetBrains")
      write(base.resolve("IntelliJIdea2025.3/options/keymap.xml"), "<application/>")
      val idea = base.resolve("IntelliJIdea2026.1")
      write(
        idea.resolve("options/mac/keymap.xml"),
        """<application><component name="KeymapManager"><active_keymap name="Mine" /></component></application>"""
      )
      write(
        idea.resolve("keymaps/Mine.xml"),
        """<keymap version="1" name="Mine" parent="VSCode (macOS)">
          |  <action id="ReformatCode"><keyboard-shortcut first-keystroke="shift meta L" /></action>
          |  <action id="GotoDeclaration"><keyboard-shortcut first-keystroke="meta B" second-keystroke="D" /></action>
          |  <action id="RenameElement"><keyboard-shortcut first-keystroke="ctrl shift BACK_SPACE" /></action>
          |  <action id="NoSuchAction"><keyboard-shortcut first-keystroke="meta U" /></action>
          |</keymap>""".stripMargin
      )
      write(
        idea.resolve("options/editor-font.xml"),
        """<application><component name="DefaultFont"><option name="FONT_SIZE" value="16" /></component></application>"""
      )
      write(
        idea.resolve("options/editor.xml"),
        """<application><component name="CodeInsightSettings">
          |<option name="AUTO_POPUP_COMPLETION_LOOKUP" value="false" />
          |<option name="ADD_UNAMBIGIOUS_IMPORTS_ON_THE_FLY" value="true" />
          |</component></application>""".stripMargin
      )
      write(
        idea.resolve("options/colors.scheme.xml"),
        """<application><component name="EditorColorsManagerImpl"><global_color_scheme name="_@user_Deep" /></component></application>"""
      )
      write(
        idea.resolve("colors/Deep.icls"),
        """<scheme name="Deep" version="142" parent_scheme="Darcula">
          |  <attributes>
          |    <option name="DEFAULT_KEYWORD"><value><option name="FOREGROUND" value="ff8800" /></value></option>
          |  </attributes>
          |</scheme>""".stripMargin
      )
      val older = Files.createDirectories(home.resolve("IdeaProjects/older"))
      val newer = Files.createDirectories(home.resolve("IdeaProjects/newer"))
      write(
        idea.resolve("options/recentProjects.xml"),
        """<application><component name="RecentProjectsManager"><option name="additionalInfo"><map>
          |<entry key="$USER_HOME$/IdeaProjects/older"><value><RecentProjectMetaInfo>
          |  <option name="activationTimestamp" value="100" /></RecentProjectMetaInfo></value></entry>
          |<entry key="$USER_HOME$/IdeaProjects/newer"><value><RecentProjectMetaInfo>
          |  <option name="activationTimestamp" value="200" /></RecentProjectMetaInfo></value></entry>
          |<entry key="$USER_HOME$/IdeaProjects/gone"><value><RecentProjectMetaInfo /></value></entry>
          |</map></option></component></application>""".stripMargin
      )
      write(home.resolve("Library/Application Support/JetBrains/PyCharmCE2025.2/options/laf.xml"), "<application/>")
      write(home.resolve("Library/Application Support/JetBrains/consentOptions/accepted"), "")
      val found = EditorImport.found(mac(home))
      assertEquals(found.map(_.title), Vector("IntelliJ IDEA Ultimate 2026.1", "PyCharm Community 2025.2"))
      val read = EditorImport.read(found.head, mac(home))
      assertEquals(read.keymap, Some(Keymap.VSCode))
      assertEquals(read.keys, Map("Reformat Code" -> "Shortcut+Shift+L", "Rename…" -> "Ctrl+Shift+Backspace"))
      assertEquals(read.fontSize, Some(16))
      assertEquals(read.autoComplete, Some(false))
      assertEquals(read.autoImports, Some(true))
      assertEquals(read.recent, Vector(newer, older))
      assertEquals(read.themeName, Some("Deep"))
      val made = read.theme.get.toOption.get
      assertEquals(made.base, "dark")
      assertEquals(made.code.get("keyword"), Some("#ff8800"))
  }

  homes.test("a JetBrains IDE with its built-in scheme gives aivrelon's nearest theme and the IntelliJ keys") { home =>
    val idea = home.resolve(".config/JetBrains/IdeaIC2025.2")
    write(
      idea.resolve("options/colors.scheme.xml"),
      """<application><component name="EditorColorsManagerImpl"><global_color_scheme name="Darcula" /></component></application>"""
    )
    val linux = EditorImport.Places(AiSetup.System.Linux, home, None, None)
    val read = EditorImport.read(EditorImport.found(linux).head, linux)
    assertEquals(read.from, "IntelliJ IDEA Community 2025.2")
    assertEquals(read.keymap, Some(Keymap.IntelliJ))
    assertEquals(read.theme, Some(Left("Graphite")))
    assertEquals(read.fontSize, None)
  }

  homes.test("nothing is found on a computer without those editors, and broken files are only left out") { home =>
    assertEquals(EditorImport.found(mac(home)), Vector.empty)
    write(home.resolve("Library/Application Support/Code/User/settings.json"), "{ not json")
    write(home.resolve("Library/Application Support/Code/User/globalStorage/state.vscdb"), "not sqlite")
    val read = EditorImport.read(EditorImport.found(mac(home)).head, mac(home))
    assertEquals(read.keymap, Some(Keymap.VSCode))
    assertEquals((read.fontSize, read.recent), (None, Vector.empty))
  }

  test("colours of VS Code become #rrggbb") {
    assertEquals(EditorImport.colour("#abc"), Some("#aabbcc"))
    assertEquals(EditorImport.colour("#ABCD"), Some("#aabbcc"))
    assertEquals(EditorImport.colour("#112233"), Some("#112233"))
    assertEquals(EditorImport.colour("#11223344"), Some("#112233"))
    assertEquals(EditorImport.colour("red"), None)
    assertEquals(EditorImport.colour("#12345"), None)
  }

  test("keys of the two editors become keys of aivrelon's menus, on a Mac and elsewhere") {
    assertEquals(EditorImport.vscodeKeys("cmd+shift+r", mac = true), Some("Shortcut+Shift+R"))
    assertEquals(EditorImport.vscodeKeys("ctrl+shift+r", mac = true), Some("Ctrl+Shift+R"))
    assertEquals(EditorImport.vscodeKeys("ctrl+shift+r", mac = false), Some("Shortcut+Shift+R"))
    assertEquals(EditorImport.vscodeKeys("alt+[", mac = false), Some("Alt+Open Bracket"))
    assertEquals(EditorImport.vscodeKeys("f5", mac = false), Some("F5"))
    assertEquals(EditorImport.vscodeKeys("ctrl+k ctrl+s", mac = false), None)
    assertEquals(EditorImport.vscodeKeys("hyper+x", mac = false), None)
    assertEquals(EditorImport.jetbrainsKeys("alt ENTER", mac = true), Some("Alt+Enter"))
    assertEquals(EditorImport.jetbrainsKeys("control alt L", mac = false), Some("Shortcut+Alt+L"))
    assertEquals(EditorImport.jetbrainsKeys("meta OPEN_BRACKET", mac = true), Some("Shortcut+Open Bracket"))
    assertEquals(EditorImport.jetbrainsKeys("", mac = true), None)
  }

  test("keys of one's own go over the set, and the command that had them loses them") {
    val run = () => ()
    val menus = Vector(
      "Code" -> Vector(
        MenuEntry.Item("Reformat Code", "Ctrl+Shortcut+L", false, false, run),
        MenuEntry.Item("Go to Line…", "Shortcut+L", false, false, run),
        MenuEntry.Sub("More", Vector(MenuEntry.Item("Rename…", "Shift+F6", false, false, run)))
      )
    )
    val own = Keymap.own(Keymap.ownText(Map("Reformat Code" -> "Shortcut+L", "Rename…" -> "F2")))
    assertEquals(own, Map("Reformat Code" -> "Shortcut+L", "Rename…" -> "F2"))
    val changed = Keymap.withOwn(menus, own, mac = true).head._2
    def keys(entry: MenuEntry): Vector[(String, String)] = entry match
      case item: MenuEntry.Item     => Vector(item.title -> item.keys)
      case MenuEntry.Sub(_, inside) => inside.flatMap(keys)
      case MenuEntry.Line           => Vector.empty
    assertEquals(
      changed.flatMap(keys),
      Vector("Reformat Code" -> "Shortcut+L", "Go to Line…" -> "", "Rename…" -> "F2")
    )
    assertEquals(Keymap.withOwn(menus, Map.empty, mac = true), menus)
    // The same keys written another way: Ctrl is the Shortcut outside a Mac, Meta on a Mac.
    val ctrl = Vector(
      "Navigate" -> Vector(MenuEntry.Item("Go to Line…", "Ctrl+G", false, false, run)),
      "Code" -> Vector(MenuEntry.Item("Reformat Code", "Ctrl+Shortcut+L", false, false, run))
    )
    def all(menus: Vector[(String, Vector[MenuEntry])]) = menus.flatMap(_._2).flatMap(keys)
    assertEquals(
      all(Keymap.withOwn(ctrl, Map("Reformat Code" -> "Shortcut+G"), mac = false)),
      Vector("Go to Line…" -> "", "Reformat Code" -> "Shortcut+G")
    )
    assertEquals(
      all(Keymap.withOwn(ctrl, Map("Reformat Code" -> "Shortcut+G"), mac = true)),
      Vector("Go to Line…" -> "Ctrl+G", "Reformat Code" -> "Shortcut+G"),
      "on a Mac the Shortcut is the command key, not Ctrl"
    )
    assertEquals(
      all(Keymap.withOwn(ctrl, Map("Go to Line…" -> "Meta+L"), mac = true)),
      Vector("Go to Line…" -> "Meta+L", "Reformat Code" -> "Ctrl+Shortcut+L")
    )
  }
