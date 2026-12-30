package forge

import javafx.application.Platform
import javafx.stage.Stage
import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.util.Try

/** The whole program, started where nobody sees it, with a home folder and settings of its own: nothing of the person
  * who runs the tests is read or changed.
  */
abstract class AppSuite extends UiSuite:
  protected var ide: ForgeIde = scala.compiletime.uninitialized
  protected var folder: Path = scala.compiletime.uninitialized
  private var home = ""
  private var realHome = ""
  private val node = "aivrelon-test-app-" + ProcessHandle.current.pid + "-" + getClass.getSimpleName

  /** Files of the project that is opened at the start. */
  protected def files: Map[String, String] = Map.empty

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
    // Not a first start: its welcome window would stand in front and take the commands of the menu.
    prefs.put("setup.asked", "yes")
    // No question to the internet about new versions.
    prefs.putBoolean("updates.automatic", false)
    on {
      watchWindows()
      ide = ForgeIde()
      stage = Stage()
      stage.setOpacity(0)
      ide.start(stage)
    }
    waitFor("the project is opened")(ide.project.nonEmpty)

  override def afterAll(): Unit =
    Try(on {
      ide.shutdown()
    })
    super.afterAll()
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

  protected def open(name: String): Unit =
    on(ide.openFile(ide.project.get.at(folder.resolve(name)).fold(reason => fail(reason), identity)))
    waitFor(name + " is shown")(ide.currentFile.name == name && ide.codeArea.getText.nonEmpty)
