package forge

import javafx.scene.control.{Button, CheckBox, Labeled, RadioButton}
import javafx.stage.{Stage, Window}
import scala.jdk.CollectionConverters.*

/** The window of packs in the whole program, without the network: the four choices, the checkboxes and what Use does.
  */
class AppPackWindowTest extends AppSuite:
  override protected def keeps(opened: Stage): Boolean =
    Option(opened.getTitle).exists(title =>
      title.endsWith("Welcome") || title.endsWith("Packs") || title.endsWith("Presets")
    )

  private def window: Option[Stage] =
    Window.getWindows.asScala.collectFirst { case found: Stage if found.isShowing && keeps(found) => found }
  private def root = window.get.getScene.getRoot
  private def texts: Vector[String] = window.toVector.flatMap(found => nodes(found.getScene.getRoot)).collect {
    case shown: Labeled => shown.getText
  }
  private def ticked: Set[String] = nodes(root).collect {
    case box: CheckBox if box.isSelected && Packs.all.exists(_.title == box.getText) =>
      Packs.all.find(_.title == box.getText).get.id
  }.toSet
  private def choice: Option[String] = nodes(root).collectFirst {
    case radio: RadioButton if radio.isSelected && radio.getUserData.isInstanceOf[PackChoice] => radio.getAccessibleText
  }

  override def beforeAll(): Unit =
    super.beforeAll()
    on {
      ide.packs.network = SavedNetwork(Map.empty)
      ide.packs.find = _ => None
    }

  test("the first start shows the four choices; a choice ticks its packs and Use takes them") {
    on(ide.packs.show(first = true))
    waitFor("the window is shown")(window.nonEmpty && texts.contains("Welcome to aivrelon"))
    PackChoice.values.foreach(choice => assert(on(texts).contains(choice.title), choice.title))
    press(on(root), PackChoice.Essentials.title)
    assertEquals(on(ticked), Set("git", "terminal", "ai"))
    assertEquals(on(choice), Some(PackChoice.Essentials.title))
    // Ticking one more makes it Custom.
    press(on(root), Packs.find("python").map(pack => pack.title + ". " + pack.detail).get)
    assertEquals(on(choice), Some(PackChoice.Custom.title))
    waitFor("the tools of the packs are checked")(texts.exists(_.contains("Python")) &&
      !texts.exists(_.startsWith("…")))
    press(on(root), "Use these packs")
    waitFor("the window is closed")(window.isEmpty)
    on {
      assert(ide.state.setup.languages.contains(Language.Python))
      assert(ide.state.setup.panels.contains("vcs"))
      assert(ide.state.aiEnabled.get())
      assertEquals(Settings.packs(ide.preferences), "git,terminal,ai,python")
      assertEquals(Settings.setupAsked(ide.preferences), "yes")
    }
  }

  test("Settings → Packs… opens it again with the packs of last time; Editor only is the Notepad profile") {
    on(ide.packs.show())
    waitFor("the window is shown")(window.nonEmpty && texts.contains("Packs"))
    assertEquals(on(ticked), Set("git", "terminal", "ai", "python"))
    press(on(root), PackChoice.EditorOnly.title)
    assertEquals(on(ticked), Set.empty[String])
    waitFor("nothing more is needed")(texts.contains("The chosen packs need nothing more on this computer."))
    press(on(root), "Use these packs")
    waitFor("the window is closed")(window.isEmpty)
    on {
      assertEquals(ide.state.mode, PerformanceMode.Notepad)
      assert(!ide.state.aiEnabled.get())
      assertEquals(Settings.packs(ide.preferences), "-")
    }
    on(ide.packs.show())
    waitFor("the window is shown")(window.nonEmpty)
    assertEquals(on(choice), Some(PackChoice.EditorOnly.title))
    press(on(root), "Cancel")
    waitFor("the window is closed")(window.isEmpty)
  }

  test("a tool that cannot be brought names its site, and nothing is downloaded without a yes") {
    on(ide.packs.show())
    waitFor("the window is shown")(window.nonEmpty)
    press(on(root), PackChoice.Full.title)
    waitFor("the tools are checked")(!texts.exists(_.startsWith("…")))
    val shown = on(texts)
    assert(shown.exists(_.contains("Git")) && shown.exists(_.contains("JDK 25")), shown)
    assert(shown.exists(_.startsWith("Where missing tools go")) || shown.contains("Where missing tools go"), shown)
    press(on(root), "Cancel")
    waitFor("the window is closed")(window.isEmpty)
    assertEquals(on(ide.state.mode), PerformanceMode.Notepad)
  }

  test("Undo after packs puts back the setup and whether AI was on") {
    on {
      ide.state.aiEnabled.set(false)
      ide.packs.show()
    }
    waitFor("the window is shown")(window.exists(_.getTitle.endsWith("Packs")))
    press(on(root), PackChoice.Essentials.title)
    press(on(root), "Use these packs")
    waitFor("the window is closed")(window.isEmpty)
    assert(on(ide.state.aiEnabled.get()))
    on(ide.setup.presets())
    waitFor("the presets are shown")(window.exists(_.getTitle.endsWith("Presets")))
    press(on(root), "Undo last preset")
    waitFor("the window is closed")(window.isEmpty)
    on {
      assert(!ide.state.aiEnabled.get())
      assertEquals(Settings.aiBefore(ide.preferences), "")
    }
  }

  test("every command the import knows is a command of aivrelon's menus") {
    def titles(entry: MenuEntry): Vector[String] = entry match
      case item: MenuEntry.Item     => Vector(item.title)
      case MenuEntry.Sub(_, inside) => inside.flatMap(titles)
      case MenuEntry.Line           => Vector.empty
    val all = on(ide.usualMenus).flatMap(_._2).flatMap(titles).toSet
    val unknown = (EditorImport.vscodeCommands.values ++ EditorImport.jetbrainsActions.values).toSet -- all
    assertEquals(unknown, Set.empty[String])
  }

  test("a read that ends after the choice changed is dropped: Nothing stays nothing") {
    val home = java.nio.file.Files.createTempDirectory("aivrelon-editors")
    java.nio.file.Files.createDirectories(home.resolve("Library/Application Support/Code/User"))
    val places = EditorImport.Places(AiSetup.System.Mac, home, None, None)
    val slow = java.util.concurrent.CountDownLatch(1)
    val finished = java.util.concurrent.CountDownLatch(1)
    val panel = on(ImportPanel(
      () => places,
      (_, _) => fail("nothing is brought"),
      (editor, _) =>
        try
          slow.await()
          Imported(editor.title, fontSize = Some(15))
        finally finished.countDown()
    ))
    try
      on(panel.load())
      waitFor("the editor is offered")(nodes(panel.node).exists {
        case radio: RadioButton => radio.getText == "Visual Studio Code"
        case _                  => false
      })
      press(panel.node, "From Visual Studio Code")
      press(panel.node, "From no other editor")
      slow.countDown()
      assert(finished.await(10, java.util.concurrent.TimeUnit.SECONDS))
      // The result is handed to the window thread just after the read ends; a moment later it has been there.
      Thread.sleep(300)
      on(())
      on {
        assert(!nodes(panel.node).exists(_.isInstanceOf[CheckBox]), "no part of the editor is offered")
        val bring = nodes(panel.node).collectFirst { case button: Button if button.getText == "Bring these" => button }
        assert(bring.exists(_.isDisabled))
      }
    finally PluginRepositories.deleteTree(home)
  }

  test("what VS Code has comes along: the ticked parts only, and the window says what was brought") {
    val home = java.nio.file.Files.createTempDirectory("aivrelon-editors")
    val user = home.resolve("Library/Application Support/Code/User")
    java.nio.file.Files.createDirectories(user.resolve("globalStorage"))
    java.nio.file.Files.writeString(user.resolve("settings.json"), """{"editor.fontSize": 15}""")
    java.nio.file.Files.writeString(
      user.resolve("keybindings.json"),
      """[{"key": "cmd+alt+l", "command": "editor.action.formatDocument"}]"""
    )
    val project = java.nio.file.Files.createDirectories(home.resolve("work/shop")).toRealPath()
    java.nio.file.Files.writeString(
      user.resolve("globalStorage/storage.json"),
      s"""{"openedPathsList": {"entries": [{"folderUri": "${project.toUri}"}]}}"""
    )
    val themeBefore = on(ide.state.theme.get())
    try
      on {
        ide.packs.places = () => EditorImport.Places(AiSetup.System.Mac, home, None, None)
        ide.packs.show()
      }
      waitFor("the other editor is offered")(window.nonEmpty && texts.contains("Bring from another editor") &&
        texts.contains("Visual Studio Code"))
      press(on(root), "From Visual Studio Code")
      waitFor("its parts are read")(texts.exists(_.startsWith("Keys: the VS Code set")))
      val shown = on(texts)
      assert(shown.contains("Settings: text size 15"), shown)
      assert(shown.exists(_.startsWith("Recent projects: 1 (shop)")), shown)
      // Its theme is not among its extensions here: aivrelon's nearest is offered; this test leaves it out.
      on(nodes(root).collect { case box: CheckBox if box.getText.startsWith("Theme ") => box }.foreach(_.fire()))
      press(on(root), "Bring these")
      waitFor("it says what was brought")(texts.exists(_.startsWith("From Visual Studio Code:")))
      on {
        assertEquals(ide.state.keymap.get(), Keymap.VSCode.title)
        assertEquals(ide.state.fontSize.get(), "15")
        assertEquals(ide.state.theme.get(), themeBefore)
        assertEquals(ide.recent.entries.headOption, Some(project))
        assertEquals(Settings.keysSet(ide.preferences), Keymap.VSCode.title)
        val reformat = ide.menus.flatMap(_._2).collectFirst {
          case item: MenuEntry.Item if item.title == "Reformat Code" => item.keys
        }
        // The keys are read as a Mac writes them: the places of this test are those of a Mac.
        assertEquals(reformat, Some("Shortcut+Alt+L"))
      }
      press(on(root), "Cancel")
      waitFor("the window is closed")(window.isEmpty)
    finally
      on {
        ide.packs.places = () => EditorImport.Places.here
        Settings.keysOwn.remove(ide.preferences)
        ide.state.keymap.set(Keymap.Aivrelon.title)
        ide.state.fontSize.set("13")
      }
      PluginRepositories.deleteTree(home)
  }
