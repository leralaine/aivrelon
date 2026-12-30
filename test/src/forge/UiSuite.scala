package forge

import javafx.application.Platform
import javafx.scene.{Node, Parent, Scene}
import javafx.scene.control.*
import javafx.scene.layout.StackPane
import javafx.stage.{Stage, Window}
import java.util.concurrent.{CompletableFuture, ConcurrentLinkedQueue, TimeUnit}
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What the person does with a question: types these words, one for each field, and presses the button that agrees, or
  * presses the named button.
  */
final case class Reply(texts: Vector[String] = Vector.empty, button: Option[String] = None)

/** Tests of parts of the window. Nothing is seen: windows are invisible and every question is answered by the test. A
  * question that no reply waits for is closed at once, which answers "Cancel".
  */
abstract class UiSuite extends munit.FunSuite:
  override val munitTimeout = 5.minutes

  /** Titles of the windows that were opened. */
  protected var asked = Vector.empty[String]
  protected val replies = ConcurrentLinkedQueue[Reply]()
  protected var stage: Stage = scala.compiletime.uninitialized
  protected var host: StackPane = scala.compiletime.uninitialized
  private var thrown = Vector.empty[Throwable]

  protected def on[A](work: => A): A =
    val done = CompletableFuture[A]()
    Platform.runLater(() =>
      try done.complete(work)
      catch case scala.util.control.NonFatal(error) => done.completeExceptionally(error)
    )
    done.get(90, TimeUnit.SECONDS)

  protected def waitFor(what: => String, seconds: Int = 30)(found: => Boolean): Unit =
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while !on(found) do
      if System.nanoTime() > end then fail("did not happen: " + what)
      Thread.sleep(100)

  protected def nodes(node: Node): Vector[Node] = node +:
    (node match
      case pane: TitledPane   => Option(pane.getContent).toVector.flatMap(nodes)
      case scroll: ScrollPane => Option(scroll.getContent).toVector.flatMap(nodes)
      case split: SplitPane   => split.getItems.asScala.toVector.flatMap(nodes)
      case tabs: TabPane => tabs.getTabs.asScala.toVector.flatMap(tab => Option(tab.getContent).toVector.flatMap(nodes))
      case parent: Parent => parent.getChildrenUnmodifiable.asScala.toVector.flatMap(nodes)
      case _              => Vector.empty)

  /** The button of a part of the window by what is written on it, or what a screen reader says of it. */
  protected def press(root: Node, title: String): Unit = on {
    val found = nodes(root).collectFirst {
      // The window writes "..." where the menu of a Mac writes "…" (Ui.shown).
      case button: ButtonBase
          if button.getText == title || button.getText == Ui.shown(title) || button.getAccessibleText == title =>
        button
    }.getOrElse(fail("no button " + title + " among " + nodes(root).collect { case button: ButtonBase =>
      button.getText
    }))
    assert(!found.isDisabled, title + " is disabled")
    found.fire()
  }

  /** Windows the test works with itself. Every other one is answered or closed. */
  protected def keeps(opened: Stage): Boolean = false

  private def answer(opened: Stage): Unit =
    asked :+= Option(opened.getTitle).getOrElse("")
    Option(replies.poll()) match
      case None        => opened.hide()
      case Some(reply) =>
        opened.getScene.getRoot match
          case pane: DialogPane =>
            val fields = nodes(pane.getContent).collect { case field: TextInputControl => field }
            fields.zip(reply.texts).foreach((field, text) => field.setText(text))
            val kind = pane.getButtonTypes.asScala.find(kind =>
              reply.button match
                case Some(name) => kind.getText == name
                case None       => kind.getButtonData.isDefaultButton
            )
            kind match
              case Some(found) => pane.lookupButton(found).asInstanceOf[Button].fire()
              case None        => opened.hide()
          case _ => opened.hide()

  private val watcher: javafx.collections.ListChangeListener[Window] = change =>
    while change.next() do
      change.getAddedSubList.asScala.toVector.foreach {
        case opened: Stage if opened ne stage =>
          opened.setOpacity(0)
          val later = javafx.animation.PauseTransition(javafx.util.Duration.millis(250))
          later.setOnFinished(_ => if opened.isShowing && !keeps(opened) then answer(opened))
          later.play()
        case _ =>
      }

  protected def watchWindows(): Unit =
    Thread.currentThread.setUncaughtExceptionHandler((_, error) => thrown :+= error)
    Window.getWindows.addListener(watcher)

  override def beforeAll(): Unit =
    Try(Platform.startup(() => ()))
    Platform.setImplicitExit(false)
    on {
      watchWindows()
      host = StackPane()
      // Colours as the program gives them; without them every button warns that it has none.
      host.getStyleClass.add("app-root")
      host.setStyle(Theme.Tokens(Theme.palettes("Graphite"), "#9b8afb", .5, .5).style("13"))
      stage = Stage()
      stage.setOpacity(0)
      stage.setScene(Scene(host, 1000, 700))
      stage.getScene.getStylesheets.add(Stylesheet.address)
      stage.show()
    }

  override def afterAll(): Unit =
    Try(on {
      Window.getWindows.removeListener(watcher)
      Window.getWindows.asScala.toVector.foreach(_.hide())
    })

  override def beforeEach(context: BeforeEach): Unit =
    replies.clear()
    asked = Vector.empty

  /** Errors that nobody caught on the thread of the window fail the test that caused them. */
  override def afterEach(context: AfterEach): Unit =
    val found = thrown
    thrown = Vector.empty
    found.headOption.foreach { error =>
      val ours = error.getStackTrace.filter(line =>
        line.toString.startsWith("forge.") || line.toString.startsWith("org.fxmisc.")
      )
      fail("an error on the window thread: " + error + "\n" + ours.take(30).mkString("\n"))
    }

  protected def ui: Ui = Ui(() => host)

  /** Puts a part of the window into the invisible window, so that it has its look and size. */
  protected def shown[A <: Node](part: => A): A = on {
    val made = part
    host.getChildren.setAll(made)
    host.applyCss()
    host.layout()
    made
  }
