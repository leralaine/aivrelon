package forge

import javafx.scene.control.{CheckBox, Labeled, RadioButton}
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
