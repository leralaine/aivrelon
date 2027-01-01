package forge

import javafx.scene.control.{Button, TextField}
import java.nio.file.{Files, Path}
import java.nio.file.attribute.PosixFilePermissions

/** The download center as a component of the window: the buttons of its settings page call it, and a script that stands
  * in for Scala CLI shows a download from start to end without the internet.
  */
class AppDownloadsTest extends AppSuite:
  private def scalaCli(lines: String*): Path =
    val script = Files.createTempFile("aivrelon-scala-cli", ".sh")
    Files.writeString(script, "#!/bin/sh\n" + lines.mkString("\n") + "\n")
    Files.setPosixFilePermissions(script, PosixFilePermissions.fromString("rwx------"))
    script

  private def downloads(tool: Path, said: StringBuilder, tasks: TaskQueue = TaskQueue()) = on(Downloads(
    ide.setStatus,
    text => { said.append(text + "\n"); () },
    () => (),
    tasks,
    () => Some(tool)
  ))

  test("the buttons of the download page call the window's download center") {
    val page = on(ide.constructorDownloads())
    val all = on(nodes(page))
    val resolve = all.collectFirst { case button: Button if button.getText == "Resolve library" => button }.get
    val target = all.collect { case field: TextField => field }
      .find(field => on(field.getText).endsWith("ForgeSDKs")).get
    on(target.setText("/"))
    on(resolve.fire())
    assertEquals(on(ide.state.status.get), "Choose a dedicated directory, not a filesystem root")
    assert(!on(ide.downloads.running))
  }

  test("a library is resolved step by step into the chosen folder, and the task list shows it") {
    assume(!PlatformTools.windows, "the stand-in program is a shell script")
    val said = StringBuilder()
    val tasks = TaskQueue()
    val center = downloads(scalaCli("echo Dependency ready"), said, tasks)
    val target = Files.createTempDirectory("aivrelon-sdks")
    on(center.resolveLibrary("org.example:tool:1.0", target.toString))
    waitFor("the library is ready")(!center.running)
    assertEquals(on(ide.state.status.get), "Maven library and transitive dependencies are ready")
    assert(said.toString.contains("Resolving org.example:tool:1.0 into " +
      target.toAbsolutePath.normalize().resolve("maven-cache")))
    assert(said.toString.contains("Dependency ready"), said.toString)
    assertEquals(
      tasks.now.map(entry => (entry.title, entry.state)),
      Vector(
        ("Download · step 1 of 1", TaskQueue.State.Done)
      )
    )
  }

  test("one download at a time, and Cancel stops the program") {
    assume(!PlatformTools.windows, "the stand-in program is a shell script")
    val said = StringBuilder()
    val center = downloads(scalaCli("sleep 30"), said)
    val target = Files.createTempDirectory("aivrelon-sdks").toString
    on(center.resolveLibrary("org.example:tool:1.0", target))
    assert(on(center.running))
    on(center.resolveLibrary("org.example:other:1.0", target))
    assertEquals(on(ide.state.status.get), "Another download is already running")
    on(center.cancel())
    waitFor("the download stops")(!center.running)
    assertEquals(on(ide.state.status.get), "Download cancelled; process stopped")
  }

  test("a folder that starts with ~ is in the home folder") {
    val home = System.getProperty("user.home")
    assertEquals(Downloads.userPath("~"), Path.of(home))
    assertEquals(Downloads.userPath(" ~/sdks "), Path.of(home, "sdks"))
    assertEquals(Downloads.userPath("/opt/sdks"), Path.of("/opt/sdks"))
  }
