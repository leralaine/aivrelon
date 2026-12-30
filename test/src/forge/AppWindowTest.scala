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

  test("the window fits screens of 16:10, 16:9, 21:9 and small ones") {
    val sizes = Vector(
      "1024×576 netbook" -> (1024.0, 576.0),
      "1920×1080 at 150 %" -> (1280.0, 680.0),
      "smallest Mac" -> (1100.0, 700.0),
      "16:10" -> (1440.0, 875.0),
      "16:9" -> (1920.0, 1040.0),
      "21:9" -> (2560.0, 1040.0),
      "21:9 large" -> (3440.0, 1400.0),
      "upright" -> (1080.0, 1500.0)
    )
    // A Mac keeps a window inside its screen, so the content is laid out at each size in place of the window: a
    // screen of 3440 can be checked on a screen of 1920.
    val problems = sizes.flatMap { case (name, (width, height)) =>
      on {
        val root = ide.root
        root.resize(width, height)
        root.applyCss()
        root.layout()
        // Then a pass of CSS at the same size, as when the focus moves: it took the gaps of the rail back to those of
        // the stylesheet, and on Linux the last button ended under the status bar (aivrelon-140).
        ide.navRail.getStyleClass.add("restyled")
        ide.navRail.getStyleClass.remove("restyled")
        root.applyCss()
        root.layout()
        val (sceneWidth, sceneHeight) = (width, height)
        def box(node: Node) = node.localToScene(node.getLayoutBounds)
        val found = Vector.newBuilder[String]
        val bar = box(nodes(ide.root).find(_.getStyleClass.contains("statusbar")).get)
        if bar.getMaxY > sceneHeight + 0.5 then found += s"$name: the status bar ends at ${bar.getMaxY} of $sceneHeight"
        val top = nodes(ide.root).find(_.getStyleClass.contains("topbar")).get
        val parts = top.asInstanceOf[javafx.scene.Parent].getChildrenUnmodifiable.asScala.toVector
          .filter(part => part.isVisible && part.getLayoutBounds.getWidth > 0 && !part.getStyleClass.contains("spacer"))
          .map(box)
          .filter(_.getWidth > 1)
        for part <- parts if part.getMinX < -0.5 || part.getMaxX > sceneWidth + 0.5 do
          found += s"$name: a part of the top bar stands at ${part.getMinX}..${part.getMaxX} of $sceneWidth"
        for (one, other) <- parts.zip(parts.drop(1)) if one.getMaxX > other.getMinX + 0.5 do
          found += s"$name: parts of the top bar overlap at ${other.getMinX}"
        val rail = nodes(ide.root).find(_.getStyleClass.contains("nav-rail")).get.asInstanceOf[javafx.scene.Parent]
        val last = rail.getChildrenUnmodifiable.asScala.filter(_.isManaged).last
        // From 700 on every button of the rail is seen; a shorter window scrolls it.
        if sceneHeight >= 700 && box(last).getMaxY > bar.getMinY + 0.5 then
          found +=
            s"$name: the last button of the rail ends at ${box(last).getMaxY}, under the status bar at ${bar.getMinY}"
        val editor = box(ide.codeArea)
        System.err.println(
          s"SIZE $name editor ${editor.getWidth}x${editor.getHeight} bar ${bar.getMaxY} top ${parts.map(p =>
              p.getMinX.toInt -> p.getMaxX.toInt
            )}"
        )
        if editor.getWidth < 300 || editor.getHeight < 120 then
          found += s"$name: the editor is ${editor.getWidth}×${editor.getHeight}"
        if editor.getWidth < sceneWidth * 0.35 then
          found += s"$name: the editor takes ${editor.getWidth} of $sceneWidth"
        found.result()
      }
    }
    on(ide.root.resize(ide.root.getScene.getWidth, ide.root.getScene.getHeight))
    assert(problems.isEmpty, problems.mkString("\n"))
  }

  test("a press in the square of 24 around a cross closes that tab") {
    // A single tab cannot be closed: two have their crosses.
    open("src/shop/Shop.java")
    open("src/shop/AVeryLongNameOfARepositoryThatGoesOnAndOnCrudRepository.java")
    def closes = ide.editorTabs.lookupAll(".tab-close-button").asScala.toVector.filter(_.isVisible)
    waitFor("both tabs have their crosses laid out")(closes.count(_.getLayoutBounds.getWidth > 0) == 2)
    // The later tab: in the window its cross was the whole target, 8 by 9 points, and a press next to it missed.
    val (x, y) = on {
      val close = closes.maxBy(close => close.localToScene(close.getLayoutBounds).getMinX)
      val box = close.localToScene(close.getLayoutBounds)
      (box.getCenterX + 4, box.getCenterY + 8)
    }
    import javafx.scene.input.{MouseButton, MouseEvent}
    def press(kind: javafx.event.EventType[MouseEvent]) = MouseEvent(
      kind,
      x,
      y,
      x,
      y,
      MouseButton.PRIMARY,
      1,
      false,
      false,
      false,
      false,
      true,
      false,
      false,
      false,
      false,
      true,
      null
    )
    on {
      val target = ide.editorTabs.lookup(".tab-header-area")
      javafx.event.Event.fireEvent(target, press(MouseEvent.MOUSE_PRESSED))
      javafx.event.Event.fireEvent(target, press(MouseEvent.MOUSE_RELEASED))
    }
    assertEquals(on(ide.editorTabs.getTabs.asScala.map(_.getText).toVector), Vector("Shop.java"))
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

  test("a long name in the tree keeps its start and says its path") {
    on(ide.refreshFileTree("AVery"))
    def cell = ide.fileTree.lookupAll(".tree-cell").asScala.collectFirst {
      case cell: FileTreeCell if Option(cell.getText).exists(_.startsWith("AVery")) => cell
    }
    waitFor("the row is shown") { ide.fileTree.layout(); cell.nonEmpty }
    val row = on(cell.get)
    assertEquals(on(row.getTextOverrun), javafx.scene.control.OverrunStyle.ELLIPSIS)
    assertEquals(
      on(row.getTooltip.getText),
      "src/shop/AVeryLongNameOfARepositoryThatGoesOnAndOnCrudRepository.java"
    )
    on(ide.refreshFileTree(""))
  }
