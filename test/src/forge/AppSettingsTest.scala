package forge

import javafx.scene.control.{ComboBox, MenuButton, CheckMenuItem}
import scala.jdk.CollectionConverters.*

/** The pages of the settings as a component of the window: the first start and the settings window show its pages, and
  * its lists and choices change the settings.
  */
class AppSettingsTest extends AppSuite:
  private def pages(themes: () => Vector[ActiveTheme]) = on(SettingsPages(
    ide.state,
    ide.preferences,
    ide.appearance,
    ide.downloads,
    ide.updates,
    ide.ui,
    ide.setStatus,
    themes,
    nodes => ide.page(nodes*),
    ide.numberField,
    () => ide.root.getScene.getWindow,
    () => None,
    () => ide.inspections,
    () => (),
    SettingsPages.Ai(ide.choices, ide.sendButton.disableProperty(), () => (), () => (), () => ())
  ))

  test("the pages the first start shows are the component's, and Custom needs a made theme first") {
    val page = on(ide.constructorAppearance())
    val list = on(nodes(page)).collectFirst {
      case box: ComboBox[?] if box.getItems.asScala.contains("Graphite") => box.asInstanceOf[ComboBox[String]]
    }.get
    assert(on(list.getItems.asScala.toVector).containsSlice(Vector("aivrelon", "System")))
    val before = on(ide.state.theme.get())
    assume(on(ide.appearance.custom).isEmpty, "a made theme is kept in these settings")
    on(list.setValue("Custom"))
    on(list.getOnAction.handle(null))
    assertEquals(on(ide.state.theme.get()), before)
    assertEquals(on(ide.state.status.get), "Generate a custom theme with AI first")
  }

  test("the themes of plugins join the list when the plugins change") {
    var themes = Vector.empty[ActiveTheme]
    val settings = pages(() => themes)
    val list = on(settings.themeChoice())
    assert(!on(list.getItems.asScala.exists(_.startsWith("plugin"))))
    val made = ThemeDefinition("mine", "Mine", "dark", "#101218", "#181b24", "#f4f5f7", "#a9afbd", "#c6f45d", "#11141c")
    themes = Vector(ActiveTheme("plugin:mine", "Mine of a plugin", made))
    on(settings.refreshThemes())
    assert(on(list.getItems.contains("plugin:mine")))
    assertEquals(on(list.getConverter.toString("plugin:mine")), "Mine of a plugin")
  }

  test("a language chosen for Reformat on save is kept") {
    val page = on(ide.constructorEditor())
    val choice = on(nodes(page)).collectFirst {
      case menu: MenuButton if menu.getAccessibleText == "Languages for format on save" => menu
    }.get
    val java = on(choice.getItems.asScala.collectFirst {
      case item: CheckMenuItem if item.getText == "Java" => item
    }.get)
    def kept = Settings.onSave("format")(ide.preferences).split(",").toSet
    on { java.setSelected(true); java.fire() }
    assert(kept("Java"), kept.toString)
    assert(on(choice.getText).contains("Java"))
    on { java.setSelected(false); java.fire() }
    assert(!kept("Java"), kept.toString)
    assert(!on(choice.getText).contains("Java"))
  }
