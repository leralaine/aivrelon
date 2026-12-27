package forge

import javafx.application.Platform
import javafx.stage.{Stage, Window}
import java.nio.file.{Files, Path}
import java.util.concurrent.{CompletableFuture, TimeUnit}
import java.util.prefs.Preferences
import scala.concurrent.duration.DurationInt
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The whole program, started where nobody sees it, with a home folder and settings of its own: nothing of the person who
  * runs the tests is read or changed. Questions that it asks are closed at once, which answers "Cancel".
  */
abstract class AppSuite extends munit.FunSuite:
  override val munitTimeout = 5.minutes
  protected var ide: ForgeIde = scala.compiletime.uninitialized
  protected var stage: Stage = scala.compiletime.uninitialized
  protected var folder: Path = scala.compiletime.uninitialized
  /** Titles and texts of the windows that the program opened and the test closed. */
  protected var asked = Vector.empty[String]
  private var home = ""
  private var realHome = ""
  private val node = "aivrelon-test-app-" + ProcessHandle.current.pid + "-" + getClass.getSimpleName
  private var thrown = Vector.empty[Throwable]

  /** Files of the project that is opened at the start. */
  protected def files: Map[String, String] = Map.empty

  protected def on[A](work: => A): A =
    val done = CompletableFuture[A]()
    Platform.runLater(() => try done.complete(work) catch case error: Throwable => done.completeExceptionally(error))
    done.get(90, TimeUnit.SECONDS)

  protected def waitFor(what: String, seconds: Int = 30)(found: => Boolean): Unit =
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while !on(found) do
      if System.nanoTime() > end then fail("did not happen: " + what)
      Thread.sleep(100)

  private val closer: javafx.collections.ListChangeListener[Window] = change =>
    while change.next() do change.getAddedSubList.asScala.toVector.foreach {
      case opened: Stage if opened ne stage =>
        opened.setOpacity(0)
        val later = javafx.animation.PauseTransition(javafx.util.Duration.millis(250))
        later.setOnFinished { _ =>
          asked :+= Option(opened.getTitle).getOrElse("")
          opened.hide()
        }
        later.play()
      case _ =>
    }

  override def beforeAll(): Unit =
    Try(Platform.startup(() => ()))
    Platform.setImplicitExit(false)
    folder = Files.createTempDirectory("aivrelon-app").toRealPath()
    files.foreach { (name, text) =>
      val file = folder.resolve(name)
      Files.createDirectories(file.getParent)
      Files.writeString(file, text)
    }
    home = Files.createTempDirectory("aivrelon-home").toRealPath().toString
    realHome = System.getProperty("user.home")
    System.setProperty("user.home", home)
    System.setProperty("aivrelon.prefs", node)
    val prefs = Preferences.userRoot().node(node)
    prefs.node("session").put("project", folder.toString)
    // No question to the internet about new versions.
    prefs.putBoolean("updates.automatic", false)
    on {
      Thread.currentThread.setUncaughtExceptionHandler((_, error) => thrown :+= error)
      Window.getWindows.addListener(closer)
      ide = ForgeIde()
      stage = Stage()
      stage.setOpacity(0)
      ide.start(stage)
    }
    waitFor("the project is opened")(ide.project.nonEmpty)

  override def afterAll(): Unit =
    Try(on {
      ide.shutdown()
      Window.getWindows.removeListener(closer)
      Window.getWindows.asScala.toVector.foreach(_.hide())
    })
    System.setProperty("user.home", realHome)
    System.clearProperty("aivrelon.prefs")
    // Timers of the closed window may still ask for a setting: the settings go when the tests are over.
    val forget: Runnable = () =>
      Try {
        Preferences.userRoot().node(node).removeNode()
        Preferences.userRoot().flush()
      }
      ()
    Runtime.getRuntime.addShutdownHook(Thread(forget))

  /** Errors that nobody caught on the thread of the window fail the test that caused them. */
  override def afterEach(context: AfterEach): Unit =
    val found = thrown
    thrown = Vector.empty
    found.headOption.foreach(error => fail("an error on the window thread: " + error + "\n" + error.getStackTrace.filter(line => line.toString.startsWith("forge.") || line.toString.startsWith("org.fxmisc.")).take(30).mkString("\n")))

  protected def open(name: String): Unit =
    on(ide.openFile(ide.project.get.at(folder.resolve(name)).fold(reason => fail(reason), identity)))
    waitFor(name + " is shown")(ide.currentFile.name == name && ide.codeArea.getText.nonEmpty)
