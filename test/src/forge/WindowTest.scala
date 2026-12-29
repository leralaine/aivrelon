package forge

import javafx.application.Platform
import javafx.scene.{Node, Parent, Scene}
import javafx.scene.control.*
import javafx.scene.layout.Region
import java.nio.file.Path
import java.util.concurrent.{CompletableFuture, TimeUnit}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Parts of the window, built and laid out without showing them: names for screen readers and nothing pushed out of
  * sight.
  */
class WindowTest extends munit.FunSuite:
  private def onWindowThread[A](work: => A): A =
    Try(Platform.startup(() => ()))
    Platform.setImplicitExit(false)
    val done = CompletableFuture[A]()
    Platform.runLater(() =>
      try done.complete(work)
      catch case error: (Exception | AssertionError) => done.completeExceptionally(error)
    )
    done.get(30, TimeUnit.SECONDS)

  /** Content of scroll and split panes is found too, which is not a child before the pane has a skin. */
  private def all(node: Node): Vector[Node] = node +:
    (node match
      case scroll: ScrollPane => Option(scroll.getContent).toVector.flatMap(all)
      case split: SplitPane   => split.getItems.asScala.toVector.flatMap(all)
      case parent: Parent     => parent.getChildrenUnmodifiable.asScala.toVector.flatMap(all)
      case _                  => Vector.empty)

  private def named(control: Control): Boolean =
    def said(text: String) = text != null && text.trim.nonEmpty
    said(control.getAccessibleText) || Option(control.getTooltip).exists(tip => said(tip.getText)) ||
    (control match
      case labeled: Labeled        => said(labeled.getText)
      case field: TextInputControl => said(field.getPromptText)
      case _                       => false)

  private def check(pane: => Region, width: Double, height: Double): Unit = onWindowThread {
    val built = pane
    Scene(built, width, height)
    built.applyCss()
    built.layout()
    val controls = all(built).collect { case control @ (_: ButtonBase | _: TextInputControl | _: ComboBoxBase[?]) =>
      control.asInstanceOf[Control]
    }
    val nameless = controls.filterNot(control =>
      named(control) || control.isInstanceOf[TextInputControl] && !control.asInstanceOf[TextInputControl].isEditable
    )
    assertEquals(nameless.map(_.toString), Vector.empty[String])
    val outside = controls.collect {
      case button: ButtonBase
          if button.isVisible && button.getParent != null &&
            button.localToScene(button.getBoundsInLocal).getMaxX > width + 1 => button.getText
    }
    assertEquals(outside, Vector.empty[String])
  }

  private def ui = Ui(() => javafx.scene.layout.StackPane())

  test("the side panels name their controls and fit a narrow side") {
    val memory = java.util.prefs.Preferences.userRoot().node("aivrelon-test-window")
    try
      check(
        DatabasePanel(new DatabasePanel.Ide:
          def root = None
          def names = Vector.empty
          def memory = java.util.prefs.Preferences.userRoot().node("aivrelon-test-window")
          def ui = WindowTest.this.ui
          def log(text: String) = ()).view(),
        320,
        700
      )
      check(
        DockerPanel(new DockerPanel.Ide:
          def root = None
          def ui = WindowTest.this.ui
          def log(text: String) = ()).view(),
        320,
        700
      )
    finally memory.removeNode()
  }

  test("the JVM and Debug tabs name their controls and fit the window") {
    check(
      JvmPanel(new JvmPanel.Ide:
        def recording = Path.of("x.jfr")
        def show() = ()
        def analyze() = ()
        def status(text: String) = ()).view(),
      1000,
      260
    )
    check(
      DebugPanel(new DebugPanel.Ide:
        def points = Map.empty
        def conditions = Map.empty
        def stand(place: Option[(Path, Int)]) = ()
        def status(text: String) = ()).pane,
      1000,
      260
    )
  }

  test("the console never pushes the bar at the bottom out of the window") {
    val memory = java.util.prefs.Preferences.userRoot().node("aivrelon-test-docks")
    try
      onWindowThread {
        memory.putDouble("dock.console", 2000)
        val root = javafx.scene.layout.BorderPane()
        val tabs = TabPane(Tab("Terminal"))
        val docks = Docks(root, javafx.scene.layout.VBox(), javafx.scene.layout.VBox(), tabs, memory)
        val bar = Label("status")
        root.setCenter(javafx.scene.layout.Region())
        root.setBottom(javafx.scene.layout.VBox(docks.console, bar))
        val scene = Scene(root, 1200, 700)
        // Not 700 first: the scene gave that height before the bar had its look.
        for height <- Vector(720.0, 900.0, 600.0) do
          // The look first: the real window settles its docks only after it was laid out once.
          root.applyCss()
          root.resize(1200, height)
          root.layout()
          val bottom = bar.localToScene(bar.getBoundsInLocal).getMaxY
          assert(bottom <= height + 1, s"the bar ends at $bottom in a window of $height")
      }
    finally memory.removeNode()
  }

  test("macOS is told whether buttons are enabled") {
    assume(System.getProperty("os.name", "").startsWith("Mac"), "only macOS asks this way")
    // False would mean that this JavaFX answers by itself and the workaround can go.
    assert(onWindowThread(MacAccessibility.install()))
  }
