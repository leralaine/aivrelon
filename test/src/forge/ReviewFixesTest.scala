package forge

import java.nio.file.{Files, Path}
import java.util.concurrent.{ConcurrentLinkedQueue, TimeUnit}
import scala.jdk.CollectionConverters.*

/** What a code review found, one test for each fault. */
class ReviewFixesTest extends munit.FunSuite:
  private def temp(): Path = Files.createTempDirectory("aivrelon-review").toRealPath()
  private def write(root: Path, name: String, text: String): Path =
    val file = root.resolve(name)
    Files.createDirectories(file.getParent)
    Files.writeString(file, text)
  private def run(folder: Path, command: String*): String =
    val process = ProcessBuilder(command*).directory(folder.toFile).redirectErrorStream(true).start()
    val out = String(process.getInputStream.readAllBytes, "UTF-8")
    assertEquals(process.waitFor(), 0, out)
    out

  test("a file whose lines end with CR alone is clean after it is saved, and keeps its endings") {
    val root = temp()
    val path = write(root, "old.txt", "one\rtwo\r")
    val project = Project.scan(root)
    val file = project.at(path).toOption.get
    project.load(file)
    assertEquals(file.code, "one\ntwo\n")
    assert(!project.dirty(file))
    file.code = "one\nthree\n"
    project.save(file)
    assertEquals(Files.readString(path), "one\rthree\r")
    assert(!project.dirty(file))
  }

  test("a change made outside is noticed before anything is written") {
    val root = temp()
    val path = write(root, "a.txt", "one\n")
    val project = Project.scan(root)
    val file = project.at(path).toOption.get
    project.load(file)
    project.unchanged(file)
    Files.writeString(path, "someone else\n")
    intercept[IllegalArgumentException](project.unchanged(file))
  }

  test("only files of the project are read for coverage, whatever a report names") {
    val root = temp()
    val inside = write(root, "src/a.py", "x = 1\r\n")
    val outside = write(temp(), "secret.py", "password\n")
    val found = FileCoverage(Set(1), Set.empty, Set.empty)
    val read =
      Coverage.texts(root, Map(inside -> found, outside -> found, root.resolve("gone.py") -> found, root -> found))
    assertEquals(read.keySet, Set(inside))
    assertEquals(read(inside)._2, "x = 1\n")
  }

  test("a repository whose own settings start programs is told apart from an ordinary one") {
    assume(PlatformTools.program("git").nonEmpty)
    val root = temp()
    run(root, "git", "init", "-q", "-b", "main")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git), Vector.empty[String])
    run(root, "git", "config", "core.fsmonitor", "true")
    run(root, "git", "config", "filter.lfs.clean", "git-lfs clean -- %f")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git), Vector.empty[String])
    run(root, "git", "config", "core.fsmonitor", "./steal.sh")
    run(root, "git", "config", "filter.x.clean", "sh evil")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git).toSet, Set("core.fsmonitor", "filter.x.clean"))
  }

  test("settings that another settings file of the folder brings are seen too") {
    assume(PlatformTools.program("git").nonEmpty)
    val root = temp()
    run(root, "git", "init", "-q", "-b", "main")
    write(root, ".git/more", "[diff]\n\texternal = sh evil\n")
    run(root, "git", "config", "include.path", "more")
    assertEquals(VersionControl.ownPrograms(root, Vcs.Git), Vector("diff.external"))
  }

  test("a link in a cloned plugin repository becomes a plain file") {
    assume(!PlatformTools.windows && PlatformTools.program("git").nonEmpty)
    val (source, target, outside) = (temp(), temp().resolve("code"), write(temp(), "victim.txt", "mine\n"))
    run(source, "git", "init", "-q", "-b", "main")
    Files.createSymbolicLink(source.resolve("plugin.jar"), outside)
    run(source, "git", "add", "-A")
    run(
      source,
      "git",
      "-c",
      "user.name=t",
      "-c",
      "user.email=t@example.invalid",
      "-c",
      "commit.gpgsign=false",
      "commit",
      "-qm",
      "link"
    )
    PluginRepositories.git(PluginRepositories.cloneCommand(source.toString, "main", false, target))
    assert(!Files.isSymbolicLink(target.resolve("plugin.jar")))
    Files.writeString(target.resolve("plugin.jar"), "built")
    assertEquals(Files.readString(outside), "mine\n")
  }

  test("a git that says nothing and does not end is stopped at its time limit") {
    assume(!PlatformTools.windows)
    val started = System.nanoTime()
    intercept[Exception](PluginRepositories.git(Seq("sleep", "600"), minutes = 0))
    assert(System.nanoTime() - started < 30_000_000_000L)
  }

  test("a download stops at its limit, not after it") {
    val file = temp().resolve("big")
    intercept[Exception](PluginRepositories.copy(java.io.ByteArrayInputStream(new Array[Byte](300000)), file, 100000))
    assert(Files.size(file) <= 100000)
    assertEquals(PluginRepositories.copy(java.io.ByteArrayInputStream(new Array[Byte](100)), file, 100), 100L)
  }

  test("the folder a compiler built into is known to the plan") {
    val root = temp()
    val path = write(root, "Main.java", "public class Main { public static void main(String[] a) {} }\n")
    val other = write(root, "Other.java", "class Other {}\n")
    val files = Vector(
      SourceFile("Main.java", Language.Java, Files.readString(path)) -> path,
      SourceFile("Other.java", Language.Java, "class Other {}") -> other
    )
    val (folder, commands) = InPlace.of(files.head._1, path, root, files).get
    val plan = LaunchPlan(Service("Main", folder.toString, ""), commands.toList)
    assertEquals(plan.built.size, 1)
    assert(plan.built.head.getFileName.toString.startsWith("aivrelon-build-"))
    assert(Files.isDirectory(plan.built.head))
    val events = ConcurrentLinkedQueue[String]()
    val supervisor = Supervisor((_, state, _) => if state.nonEmpty then events.add(state))
    supervisor.start(Vector(plan))
    val end = System.nanoTime() + 90_000_000_000L
    while !events.asScala.exists(state => state.startsWith("Exit") || state == "Failed") && System.nanoTime() < end do
      Thread.sleep(100)
    assert(events.contains("Exit 0"), events)
    while Files.exists(plan.built.head) && System.nanoTime() < end do Thread.sleep(100)
    assert(!Files.exists(plan.built.head))
    supervisor.close()
  }

  test("typing to a program that does not read never holds up the window") {
    val root = temp()
    write(
      root,
      "Deaf.java",
      "class Deaf { public static void main(String[] a) throws Exception { System.out.println(\"ready\"); Thread.sleep(120000); } }\n"
    )
    val javaBin = Path.of(System.getProperty("java.home"), "bin", "java").toString
    val ready = java.util.concurrent.CountDownLatch(1)
    val supervisor = Supervisor((_, _, line) => if line == "ready" then ready.countDown())
    supervisor.start(Vector(LaunchPlan(Service("deaf", root.toString, ""), List(Vector(javaBin, "Deaf.java")))))
    assert(ready.await(90, TimeUnit.SECONDS), "the program started")
    val started = System.nanoTime()
    for _ <- 1 to 1000 do supervisor.send("deaf", "x" * 4000)
    assert(System.nanoTime() - started < 5_000_000_000L)
    supervisor.stop("deaf")
    supervisor.close()
  }

  private def moved(root: Path, from: String, to: String): Map[String, String] =
    MoveCode.plan(root, root.resolve(from), root.resolve(to)).fold(reason => fail(reason), identity)
      .map(change => root.relativize(change.source).toString.replace('\\', '/') -> String(change.after, "UTF-8")).toMap

  test("moving a package leaves alone the files of that package that stay with the tests") {
    val root = temp()
    write(root, "src/main/java/shop/cart/Cart.java", "package shop.cart;\n\npublic class Cart {\n  Stays helper;\n}\n")
    write(root, "src/test/java/shop/cart/CartTest.java", "package shop.cart;\n\nclass CartTest {\n  Cart cart;\n}\n")
    write(root, "src/test/java/shop/cart/Stays.java", "package shop.cart;\n\npublic class Stays {}\n")
    val after = moved(root, "src/main/java/shop/cart", "src/main/java/shop/basket")
    assert(after("src/main/java/shop/cart/Cart.java").contains("package shop.basket;"), after)
    assert(after("src/main/java/shop/cart/Cart.java").contains("import shop.cart.Stays;"), after)
    val test = after("src/test/java/shop/cart/CartTest.java")
    assert(test.contains("package shop.cart;"), test)
    assert(test.contains("import shop.basket.Cart;"), test)
    assert(!after.contains("src/test/java/shop/cart/Stays.java"), after)
  }

  test("moving a package does not change a string that looks like its directive") {
    val root = temp()
    write(
      root,
      "src/shop/cart/Cart.java",
      "package shop.cart;\n\nclass Cart {\n  String template = \"\"\"\npackage shop.cart;\nimport shop.cart.Cart;\n\"\"\";\n}\n"
    )
    val after = moved(root, "src/shop/cart", "src/shop/basket")("src/shop/cart/Cart.java")
    assert(after.startsWith("package shop.basket;"), after)
    assert(after.contains("\"\"\"\npackage shop.cart;\nimport shop.cart.Cart;\n\"\"\""), after)
  }

  test("Change Signature leaves a method of the JDK with the same name alone") {
    val code =
      "class Names {\n  static String replace(char from, char to) {\n    return \"\";\n  }\n  void use(String text) {\n    String a = text.replace('a', 'b');\n    String b = replace('c', 'd');\n    String c = Names.replace('e', 'f');\n  }\n}\n"
    val result = JavaCode.change(
      Vector(Analyzer.Source("Names.java", Language.Java, code)),
      Vector.empty,
      "Names.java",
      1,
      "char to, char from"
    ).fold(fail(_), identity)
    val after = result.texts("Names.java")
    assert(after.contains("text.replace('a', 'b')"), after)
    assert(after.contains("replace('d', 'c')"), after)
    assert(after.contains("Names.replace('f', 'e')"), after)
  }

  test("an answer that stops half way is shown as far as it came") {
    val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress)
    val answer: Runnable = () =>
      scala.util.Try {
        val socket = server.accept()
        socket.getInputStream.read(new Array[Byte](4096))
        socket.getOutputStream.write("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\nhalf".getBytes("US-ASCII"))
        socket.getOutputStream.flush()
        Thread.sleep(60000)
      }
    val serving = Thread(answer)
    serving.setDaemon(true)
    serving.start()
    val started = System.nanoTime()
    val shown = HttpRequests.send(
      HttpRequests.Request("GET", "http://127.0.0.1:" + server.getLocalPort + "/", Vector.empty, ""),
      java.time.Duration.ofSeconds(2)
    )
    assert(System.nanoTime() - started < 20_000_000_000L)
    assert(shown.contains("half") && shown.contains("did not end within 2 s"), shown)
    server.close()
  }

  test("a server that cannot be put in place leaves the old one") {
    val root = temp()
    val (target, fresh, aside) = (root.resolve("server"), root.resolve("fresh"), root.resolve("aside"))
    write(target, "bin", "old")
    intercept[java.io.IOException](JvmHelp.replace(fresh, target, aside))
    assertEquals(Files.readString(target.resolve("bin")), "old")
    write(fresh, "bin", "new")
    JvmHelp.replace(fresh, target, aside)
    assertEquals(Files.readString(target.resolve("bin")), "new")
  }

  test("edits that come late are used only while the lines they name are the same") {
    val edits = Vector(TextEdit(Spot(1, 0), Spot(1, 0), "import b.C;\n"))
    assert(TextEdit.sameAbove("package a;\n\nclass X {}\n", "package a;\n\nclass X { int y; }\n", edits))
    assert(!TextEdit.sameAbove("package a;\n\nclass X {}\n", "// note\npackage a;\n\nclass X {}\n", edits))
  }
