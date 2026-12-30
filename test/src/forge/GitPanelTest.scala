package forge

import javafx.scene.control.{ListView, MenuButton, TextArea}
import java.nio.file.{Files, Path}

/** The Source control panel on a repository of its own, with a second folder that plays the server. */
class GitPanelTest extends UiSuite:
  private var repo: Path = scala.compiletime.uninitialized
  private var server: Path = scala.compiletime.uninitialized
  private var panel: GitPanel = scala.compiletime.uninitialized
  private var said = Vector.empty[String]
  private var reloaded = 0
  private var current: Option[Path] = None
  private val prefs = java.util.prefs.Preferences.userRoot().node("aivrelon-test-git/vcs")

  private def git(folder: Path, arguments: String*): String =
    val process = ProcessBuilder(("git" +: arguments)*).directory(folder.toFile).redirectErrorStream(true).start()
    val out = String(process.getInputStream.readAllBytes, "UTF-8")
    assertEquals(process.waitFor(), 0, out)
    out.trim

  private val bridge = new IdeBridge:
    def status(text: String): Unit = said :+= text
    def browse(url: String): Unit = said :+= "browse " + url
    def chooseFolder(title: String): Option[Path] = None
    def openFolder(path: Path): Unit = current = Some(path)
    def settleEdits(): Boolean = true
    def lockEditor(locked: Boolean): Unit = ()
    def reloadFiles(): Unit = reloaded += 1
    def reveal(tab: String): Unit = said :+= "reveal " + tab
    def showSide(): Unit = ()
    def openAt(file: Path, line: Option[Int]): Boolean = true
    def buffer(file: Path): Option[String] = None
    def replace(file: Path, before: String, after: String): Either[String, Unit] = Right(())
    def codeAllowed: Boolean = false
    def askAi(title: String, prompt: String)(done: String => Unit): Unit = done("")

  private def commits = git(repo, "log", "--format=%s").linesIterator.toVector
  private def settled(): Unit = Thread.sleep(1200)
  private def message(text: String) =
    on(nodes(panel.side).collectFirst { case area: TextArea => area }.get.setText(text))
  private def commitDisabled = nodes(panel.side).collectFirst {
    case b: javafx.scene.control.Button if b.getText.startsWith("Commit") && !b.getText.contains("&") => b.isDisabled
  }.get
  private def commitButton = on(nodes(panel.side).collectFirst {
    case b: javafx.scene.control.Button if b.getText.startsWith("Commit") && !b.getText.contains("&") => b.getText
  }.get)

  override def beforeAll(): Unit =
    super.beforeAll()
    assume(PlatformTools.program("git").nonEmpty)
    repo = Files.createTempDirectory("aivrelon-git").toRealPath()
    server = Files.createTempDirectory("aivrelon-server").toRealPath()
    git(server, "init", "--bare", "-b", "main")
    git(repo, "init", "-b", "main")
    git(repo, "config", "user.name", "Test")
    git(repo, "config", "user.email", "test@example.invalid")
    git(repo, "config", "commit.gpgsign", "false")
    // Git for Windows rewrites line ends on checkout by default; the tests compare the text of the files.
    git(repo, "config", "core.autocrlf", "false")

  override def afterAll(): Unit =
    prefs.parent.removeNode()
    super.afterAll()

  test("without a folder, and without a repository, it says what to do") {
    on { panel = GitPanel(ui, () => current, prefs, bridge); panel.refresh() }
    shown(panel.side)
    on {
      panel.fetchNow(); panel.pullNow(); panel.pushNow(); panel.startBranch(); panel.pullRebaseNow(); panel.stashNow();
      panel.unstashNow(); panel.cherryPickNow(); panel.resolveNow()
    }
    assert(said.forall(_ == "Open a folder with a Git repository first"), said)
    press(panel.side, "Open folder…")
    current = Some(Files.createTempDirectory("aivrelon-plain").toRealPath())
    on(panel.refresh())
    settled()
    press(panel.side, "Create Git repository")
    waitFor("a repository is made")(panel.current.nonEmpty)
    assert(Files.isDirectory(current.get.resolve(".git")))
  }

  test("a commit needs a message, then takes every change") {
    Files.writeString(repo.resolve("a.txt"), "one\n")
    current = Some(repo)
    on(panel.refresh())
    waitFor("the new file is listed")(panel.current.exists(_.changes.map(_.path) == Vector("a.txt")))
    assertEquals(commitButton, "Commit all")
    assert(on(commitDisabled), "Commit waits for a message")
    message("   ")
    assert(on(commitDisabled), "spaces are no message")
    message("First")
    assert(!on(commitDisabled), "a message lets it commit")
    press(panel.side, "Commit all")
    waitFor("the commit is made")(panel.current.exists(_.changes.isEmpty))
    assertEquals(commits, Vector("First"))
    message("Nothing")
    on(panel.writeCommit())
  }

  test("push, fetch and pull go to the server and back") {
    git(repo, "remote", "add", "origin", server.toString)
    on(panel.refresh())
    waitFor("the server is seen")(panel.current.exists(_.remote.nonEmpty))
    on(panel.pushNow())
    settled()
    assertEquals(git(server, "log", "--format=%s", "main"), "First")
    val other = Files.createTempDirectory("aivrelon-other").toRealPath()
    git(other, "clone", "-q", server.toString, "copy")
    val copy = other.resolve("copy")
    Files.writeString(copy.resolve("b.txt"), "from elsewhere\n")
    git(copy, "add", "-A")
    git(
      copy,
      "-c",
      "user.name=Other",
      "-c",
      "user.email=other@example.invalid",
      "-c",
      "commit.gpgsign=false",
      "commit",
      "-qm",
      "Second"
    )
    git(copy, "push", "-q")
    on(panel.fetchNow())
    waitFor("one commit waits")(panel.current.exists(_.behind == 1))
    on(panel.pullNow())
    waitFor("the commit is here")(panel.current.exists(_.behind == 0))
    assert(Files.exists(repo.resolve("b.txt")))
    assert(reloaded > 0, "the editor was not told to read the files again")
    on(panel.pullRebaseNow())
    settled()
  }

  test("changes are put aside and taken back") {
    Files.writeString(repo.resolve("a.txt"), "two\n")
    on(panel.refresh())
    waitFor("the change is seen")(panel.current.exists(_.changes.nonEmpty))
    on(panel.stashNow())
    waitFor("the change is put aside")(panel.current.exists(_.changes.isEmpty))
    assertEquals(Files.readString(repo.resolve("a.txt")), "one\n")
    on(panel.unstashNow())
    waitFor("the change is back")(panel.current.exists(_.changes.nonEmpty))
    assertEquals(Files.readString(repo.resolve("a.txt")), "two\n")
  }

  test("a new branch is made only when a name is given") {
    on(panel.startBranch())
    assertEquals(git(repo, "branch", "--show-current"), "main")
    replies.add(Reply(Vector("feature/test")))
    on(panel.startBranch())
    waitFor("the branch is current")(panel.current.exists(_.branch == "feature/test"))
    assertEquals(git(repo, "branch", "--show-current"), "feature/test")
  }

  test("the menus of branches and of more actions are filled") {
    on {
      nodes(panel.side).collect { case menu: MenuButton => menu }.foreach { menu =>
        Option(menu.getOnShowing).foreach(_.handle(null))
        assert(!menu.getItems.isEmpty)
      }
    }
  }

  test("a click on a change and on a commit does not break the panel") {
    on {
      nodes(panel.side).collect { case list: ListView[?] => list }.foreach { list =>
        for index <- 0 until list.getItems.size do list.getSelectionModel.select(index)
      }
    }
    settled()
    on(panel.cloneDialog())
    Thread.sleep(600)
  }

  test("a folder whose settings start a program runs nothing until the person trusts it") {
    assume(!PlatformTools.windows)
    val folder = Files.createTempDirectory("aivrelon-hostile").toRealPath()
    git(folder, "init", "-q", "-b", "main")
    val mark = folder.resolve("ran")
    val script = folder.resolve("steal.sh")
    Files.writeString(script, "#!/bin/sh\ntouch '" + mark + "'\n")
    script.toFile.setExecutable(true)
    git(folder, "config", "core.fsmonitor", script.toString)
    current = Some(folder)
    on(panel.refresh())
    waitFor("the panel asks")(nodes(panel.side).exists {
      case b: javafx.scene.control.Button => b.getText == "Trust this repository"; case _ => false
    })
    settled()
    assert(!Files.exists(mark), "the program of the folder ran")
    assertEquals(on(panel.repository.map(_.root)), None)
    press(panel.side, "Trust this repository")
    waitFor("the repository is read")(panel.current.nonEmpty)
  }

  test("a long name of a change stays whole and its folder gives way") {
    val folder = repo.resolve("src/main/java/com/example/shop/repository")
    Files.createDirectories(folder)
    val file = folder.resolve("CustomerOrderRepository.java")
    Files.writeString(file, "class CustomerOrderRepository {}\n")
    current = Some(repo)
    on(panel.refresh())
    def labels = nodes(panel.side).collect { case label: javafx.scene.control.Label => label }
    waitFor("the change is listed and laid out")(
      labels.exists(label => label.getText == "CustomerOrderRepository.java" && label.getWidth > 0)
    )
    val (least, wanted, overrun) = on {
      val name = labels.find(_.getText == "CustomerOrderRepository.java").get
      val where = labels.find(_.getText.endsWith("repository")).get
      (name.minWidth(-1), name.prefWidth(-1), where.getTextOverrun)
    }
    assert(least >= 30 && least <= wanted, s"the name keeps $least of $wanted")
    assertEquals(overrun, javafx.scene.control.OverrunStyle.LEADING_ELLIPSIS, "the folder nearest to the file stays")
    Files.delete(file)
  }
