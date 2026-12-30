package forge

import javafx.scene.Node
import scala.jdk.CollectionConverters.*

/** Sizes of the window and of its small parts (aivrelon-137). */
class AppWindowTest extends AppSuite:
  override protected def files = Map(
    "src/shop/Shop.java" -> "class Shop {}\n",
    "src/shop/AVeryLongNameOfARepositoryThatGoesOnAndOnCrudRepository.java" -> "class A {}\n"
  )

  private def statusBar: Node = on(nodes(ide.root).find(_.getStyleClass.contains("statusbar")).get)

  test("nothing is cut at the smallest window") {
    on {
      stage.setWidth(stage.getMinWidth)
      stage.setHeight(stage.getMinHeight)
    }
    waitFor("the window is small")(stage.getHeight <= stage.getMinHeight + 1)
    on(ide.root.getScene.getRoot.layout())
    val bar = statusBar
    val (bottom, scene) = on((bar.localToScene(bar.getBoundsInLocal).getMaxY, ide.root.getScene.getHeight))
    assert(bottom <= scene + 0.5, s"the status bar ends at $bottom, the window's content at $scene")
    assert(on(bar.getBoundsInLocal.getHeight) >= 27, on(bar.getBoundsInLocal.getHeight).toString)
  }

  test("the close button of a tab is a target of 24 by 24") {
    // A single tab cannot be closed: two have their crosses.
    open("src/shop/Shop.java")
    open("src/shop/AVeryLongNameOfARepositoryThatGoesOnAndOnCrudRepository.java")
    def closes = ide.editorTabs.lookupAll(".tab-close-button").asScala.toVector.filter(_.isVisible)
    waitFor("the tab has its close button laid out")(closes.exists(_.getLayoutBounds.getWidth > 0))
    val close = on(closes.find(_.getLayoutBounds.getWidth > 0).get)
    val bounds = on(close.getLayoutBounds)
    assert(bounds.getWidth >= 24 && bounds.getHeight >= 24, bounds.toString)
    // A region drawn as a shape is hit only on the shape: the cross of 8 by 9 was the whole target.
    assert(on(close.isPickOnBounds), "the whole square takes the click")
  }

  /** How many marks stand apart in a picture of the text: the dots of an ellipsis, when it is only dots. */
  private def marks(label: javafx.scene.control.Label): Int = on {
    label.setStyle("-fx-text-fill: black; -fx-background-color: white; -fx-font-size: 13px;")
    javafx.scene.Scene(javafx.scene.layout.StackPane(label), 120, 40)
    label.applyCss()
    label.layout()
    // As a Retina screen draws it: at one pixel a point the dots of "..." touch.
    val twice = javafx.scene.SnapshotParameters()
    twice.setTransform(javafx.scene.transform.Transform.scale(2, 2))
    val image = label.snapshot(twice, null)
    val reader = image.getPixelReader
    val dark = (0 until image.getWidth.toInt).map(x =>
      (0 until image.getHeight.toInt).exists(y => reader.getColor(x, y).getBrightness < .5)
    )
    dark.zip(false +: dark).count((now, before) => now && !before)
  }

  test("an ellipsis is drawn as three dots") {
    // The fonts of Linux draw both; on a Mac "…" came out as two dots.
    if PlatformTools.mac then assertEquals(marks(Ui.label("…")), 3, "the text of the window")
    assertEquals(on(Ui.label("Rename…").getText), "Rename...")
    val cut = Ui.label("x")
    on {
      javafx.scene.Scene(javafx.scene.layout.StackPane(cut)).getStylesheets.add(Stylesheet.address)
      cut.applyCss()
    }
    assertEquals(on(cut.getEllipsisString), "...", "the end of a text that is cut")
  }

  test("a long name in the tree keeps its end and says its path") {
    on(ide.refreshFileTree("AVery"))
    def cell = ide.fileTree.lookupAll(".tree-cell").asScala.collectFirst {
      case cell: FileTreeCell if Option(cell.getText).exists(_.startsWith("AVery")) => cell
    }
    waitFor("the row is shown") { ide.fileTree.layout(); cell.nonEmpty }
    val row = on(cell.get)
    assertEquals(on(row.getTextOverrun), javafx.scene.control.OverrunStyle.CENTER_ELLIPSIS)
    assertEquals(
      on(row.getTooltip.getText),
      "src/shop/AVeryLongNameOfARepositoryThatGoesOnAndOnCrudRepository.java"
    )
    on(ide.refreshFileTree(""))
  }
