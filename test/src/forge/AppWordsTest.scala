package forge

import javafx.scene.control.Label
import scala.jdk.CollectionConverters.*

/** Words, names and menus of the window (aivrelon-137, stage 6). */
class AppWordsTest extends AppSuite:
  override protected def files = Map("src/shop/Shop.java" -> "class Shop {}\n")

  private def texts(node: javafx.scene.Node, style: String = "") = nodes(node).collect {
    case label: Label if style.isEmpty || label.getStyleClass.contains(style) => label.getText
  }

  test("every record of the log is a line of its own") {
    val before = on(ide.logsOutput.getText.linesIterator.size)
    on {
      ide.appendLog("INFO", "one")
      ide.appendLog("WARN", "two")
    }
    val lines = on(ide.logsOutput.getText.linesIterator.toVector)
    assertEquals(lines.size, before + 2, lines.mkString("\n"))
    assert(lines.last.endsWith("WARN  two") && lines.init.last.endsWith("INFO  one"), lines.takeRight(2).toString)
  }

  test("the start page says whether the assistant is on, and its cards have a title and a line") {
    def page(): Vector[String] =
      on(ide.showStartPage())
      on(texts(ide.startPage.get))
    on(ide.state.aiEnabled.set(false))
    assert(page().exists(_.contains("The assistant stays off until you turn it on")), page())
    on(ide.state.aiEnabled.set(true))
    val on_ = page()
    assert(on_.exists(_.contains("The assistant is on")), on_)
    assert(!on_.exists(_.contains("stays off")), on_)
    // A button shows its graphic once it has its skin.
    on(ide.startPage.get.applyCss())
    val titles = on(texts(ide.startPage.get, "start-card-title"))
    assertEquals(titles, Vector("Open Project", "New Project", "Clone Repository"))
    assert(on(texts(ide.startPage.get, "muted")).contains("Choose a folder"))
    on(ide.hideStartPage())
  }

  test("the window of settings has one name everywhere") {
    val file = on(ide.menus.find(_._1 == "File").get._2.collect { case item: MenuEntry.Item => item.title })
    assert(file.contains("Open Project…") && !file.contains("Open Folder…"), file)
    assert(file.contains("Settings…"), file)
    val named = on(nodes(ide.root).collect {
      case button: javafx.scene.control.ButtonBase => Option(button.getAccessibleText).getOrElse(button.getText)
    })
    assert(!named.exists(name => name == "Configure" || name == "Modules & Settings"), named)
    assert(named.count(_ == "Settings") >= 1, named)
    on(ide.openConstructor())
    waitFor("the window is open")(ide.settingsStage != null && ide.settingsStage.isShowing)
    assertEquals(on(ide.settingsStage.getTitle), "aivrelon · Settings")
    on(ide.settingsStage.close())
  }

  test("Appearance has one heading for one thing and says what its sliders change") {
    val page = on(ide.constructorAppearance())
    val headings = on(texts(page, "section-title"))
    assertEquals(headings.distinct, headings, "no heading twice")
    assert(!headings.contains("Theme"), headings)
    assert(headings.contains("Liquid Glass"), headings)
    val words = on(texts(page, "muted"))
    assert(words.exists(_.startsWith("How light or dark")), words)
    assert(words.exists(_.startsWith("How much colour")), words)
  }

  test("a preset makes the tree once") {
    val chosen = Vector("python", "java-web").flatMap(Preset.find)
    val before = on(ide.treeBuilds)
    on(ide.state.setup = Preset.setup(chosen))
    assertEquals(on(ide.treeBuilds) - before, 1)
    on(ide.state.setup = Setup.simple)
  }

  test("keys are written as a Mac writes them") {
    val shown = AppMenu.shown("Meta+Back_Space")
    if PlatformTools.mac then assertEquals(shown, "⌘⌫")
    else assert(!shown.contains("Back_Space"), shown)
    assertEquals(AppMenu.Shown("Meta+Back_Space").getDisplayText, shown, "what a menu in the window draws")
    assert(
      !AppMenu.Shown("Meta+Back_Space").`match`(
        javafx.scene.input.KeyEvent(
          javafx.scene.input.KeyEvent.KEY_PRESSED,
          "",
          "",
          javafx.scene.input.KeyCode.BACK_SPACE,
          false,
          false,
          false,
          true
        )
      ),
      "the tree reacts to the key itself"
    )
  }

  test("About and Settings are in the menu of the app on a Mac") {
    // The window puts them there itself; AWT's handlers were set before and the menu stayed without them.
    if !PlatformTools.mac then assert(!on(MacAppMenu.install(() => (), () => ())), "only a Mac has that menu")
    else
      waitFor("the menu of the app has About and Settings")(
        MacAppMenu.titles.take(2) == Vector(MacAppMenu.about, MacAppMenu.settings)
      )
      assert(on(MacAppMenu.install(() => (), () => ())), "a second time adds nothing")
      assertEquals(on(MacAppMenu.titles.count(_ == MacAppMenu.about)), 1)
  }

  test("the tools of a task stand apart at the bottom of the rail") {
    on(ide.refreshNavigation())
    val rail = on(ide.navRail.getChildren.asScala.toVector.map {
      case _: javafx.scene.control.Separator       => "line"
      case button: javafx.scene.control.ButtonBase => Option(button.getAccessibleText).getOrElse(button.getText)
      case _                                       => "space"
    })
    val tools = Vector("Agents and Battle", "Flight Recorder", "Live Backend Map", "Workflows")
    val at = rail.indexOf("line")
    assert(at > rail.indexOf("space") && rail.indexOf("Project") < rail.indexOf("space"), rail)
    assertEquals(rail.slice(at + 1, at + 5).map(_.linesIterator.next()), tools, rail.toString)
    assert(rail.last.startsWith("Settings"), rail)
    assertNotEquals(on(Ui.icon("map").getContent), on(Ui.icon("workflow").getContent))
  }
