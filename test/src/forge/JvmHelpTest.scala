package forge

import java.nio.file.{Files, Path}

class JvmHelpTest extends munit.FunSuite:
  private def archive(): Path =
    val from = Files.createTempDirectory("jvm-help-from")
    Files.createDirectories(from.resolve("plugins"))
    Files.writeString(from.resolve("plugins/org.eclipse.equinox.launcher_1.0.jar"), "jar")
    val file = from.resolve("../" + from.getFileName + ".tar.gz").normalize
    assertEquals(ToolRun(Vector("tar", "-czf", file.toString, "-C", from.toString, "plugins"), from).result().exit, 0)
    file

  test("A download is unpacked only when its checksum is the published one") {
    val base = Files.createTempDirectory("jvm-help")
    val file = archive()
    val copy = (_: String, target: Path, _: Long => Unit) => { Files.copy(file, target); () }
    val wrong = JvmHelp.javaServer.copy(sha256 = "0" * 64)
    intercept[java.io.IOException](JvmHelp.install(wrong, _ => (), base, copy))
    assert(!JvmHelp.installed(Language.Java, base))
    JvmHelp.install(JvmHelp.javaServer.copy(sha256 = JvmHelp.checksum(file)), _ => (), base, copy)
    assert(JvmHelp.installed(Language.Java, base))
    // Nothing of the download stays behind.
    assertEquals(base.toFile.list().toVector, Vector("java-server"))
  }

  test("Source folders of a project without a build are found from its packages") {
    val root = Files.createTempDirectory("jvm-help-roots")
    Files.writeString(
      Files.createDirectories(root.resolve("src/shop/cart")).resolve("Cart.java"),
      "package shop.cart;\nclass Cart {}"
    )
    Files.writeString(root.resolve("Main.java"), "class Main {}")
    assertEquals(JvmHelp.sourceRoots(root).sorted, Vector("", "src"))
  }

  test("The Maven inside IntelliJ serves only when none is installed") {
    val bundled = Files.createTempDirectory("jvm-help-maven")
    val name = if PlatformTools.windows then "mvn.cmd" else "mvn"
    Files.writeString(Files.createDirectories(bundled.resolve("bin")).resolve(name), "")
    val nothing = Files.createTempDirectory("jvm-help-path").toString
    assertEquals(JvmHelp.mavenEnvironment(Vector(nothing), bundled).get("MAVEN_HOME"), Some(bundled.toString))
    assertEquals(JvmHelp.mavenEnvironment(Vector(bundled.resolve("bin").toString), bundled).get("MAVEN_HOME"), None)
  }

  test("Every system has its own Kotlin server, and a project with a build asks first") {
    val all =
      for mac <- Vector(true, false); windows <- Vector(true, false) if !(mac && windows); arm <- Vector(true, false)
      yield JvmHelp.kotlin(windows, mac, arm)
    assertEquals(all.map(_.url).distinct.size, 6)
    assert(all.forall(_.sha256.matches("[0-9a-f]{64}")))
    val root = Files.createTempDirectory("jvm-help-root")
    assert(!JvmHelp.hasBuild(root))
    Files.writeString(root.resolve("pom.xml"), "<project/>")
    assert(JvmHelp.hasBuild(root))
  }
