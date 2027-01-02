package forge

import javafx.scene.control.{Button, CheckBox}
import scala.jdk.CollectionConverters.*

/** Settings → Appearance puts the names of the tools next to their icons on the left rail (aivrelon-169). */
class AppRailNamesTest extends AppSuite:
  override protected def files: Map[String, String] = Map("Main.java" -> "class Main {}\n")

  /** On the thread of the window only. */
  private def rail = ide.navRail.getChildren.asScala.toVector.collect { case button: Button => button }
  private def texts = on(rail.map(_.getText))
  private def width = on {
    ide.navRail.applyCss()
    ide.navRail.prefWidth(-1)
  }

  test("the rail shows names only when the setting is on, and the setting is kept at once") {
    assert(!on(ide.state.railNames.get()), "off by default")
    assert(texts.forall(_.isEmpty), texts)
    val narrow = width
    val flight = on(rail.find(_.getAccessibleText == "Flight Recorder").get)
    assertEquals(
      on(flight.getTooltip.getText),
      "Flight Recorder\nSee the history of proposals, changes, checks and commits"
    )

    // The box of the Appearance page turns it on.
    val page = on(ide.settings.appearancePage())
    val box = on(nodes(page).collect { case check: CheckBox => check }
      .find(_.getText == SettingsPages.railNames).get)
    on(box.fire())
    assert(on(ide.state.railNames.get()))
    assert(on(Settings.railNames(ide.preferences)), "written as soon as it changed")

    val named = texts
    assert(named.forall(_.nonEmpty), named)
    Vector("Project", "Tasks", "Agents and Battle", "Flight Recorder", "Live Backend Map", "Workflows", "Settings")
      .foreach(name => assert(named.contains(name), s"$name in $named"))
    assert(on(ide.navRail.getStyleClass.contains("named")))
    assert(width > narrow + 50, s"$width after $narrow")
    // The selected tool's name stands on the accent and takes the colour its icon takes, not the usual text colour.
    val (selected, usual) = on {
      ide.navRail.applyCss()
      val all = rail
      (
        all.find(_.getStyleClass.contains("selected")).get.getTextFill,
        all.find(!_.getStyleClass.contains("selected")).get.getTextFill
      )
    }
    assertNotEquals(selected, usual)

    // Read back from the preferences, as the next start does.
    val again = IdeState()
    again.load(ide.preferences)
    assert(again.railNames.get())

    on(ide.state.railNames.set(false))
    assert(texts.forall(_.isEmpty), texts)
    assert(!on(ide.navRail.getStyleClass.contains("named")))
    assert(!on(Settings.railNames(ide.preferences)))
  }
