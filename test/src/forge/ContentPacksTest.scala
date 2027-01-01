package forge

import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipFile, ZipOutputStream}
import scala.jdk.CollectionConverters.*
import scala.util.Using

/** A parent that holds what the base of a release holds: the packs' libraries and the glue are not there, as in the jar
  * that `BaseSplit` leaves.
  */
final class WithoutPacks(parent: ClassLoader, hidden: Vector[String], jars: Set[String]) extends ClassLoader(parent):
  override protected def loadClass(name: String, resolve: Boolean): Class[?] =
    if hidden.exists(name.startsWith) then throw ClassNotFoundException(name) else super.loadClass(name, resolve)
  private def kept(url: java.net.URL) = !jars.exists(jar => url.toString.contains("/" + jar))
  override def getResource(name: String): java.net.URL = Option(super.getResource(name)).filter(kept).orNull
  override def getResources(name: String): java.util.Enumeration[java.net.URL] =
    java.util.Collections.enumeration(super.getResources(name).asScala.filter(kept).toVector.asJava)

class ContentPacksTest extends munit.FunSuite:
  private val folders =
    FunFixture[Path](_ => Files.createTempDirectory("aivrelon-packs"), PluginRepositories.deleteTree)
  private val path = ContentPacks.classPath()
  private def jars(pack: ContentPack) = ContentPacks.files(pack, path).toOption.get.collect {
    case (name, file) if name.startsWith("lib/") => file
  }
  private val hiddenKotlin =
    Vector(
      "org.jetbrains.kotlin.",
      "kotlin.",
      "kotlinx.",
      "org.jetbrains.annotations.",
      "org.intellij.",
      "forge.packs."
    )
  private val hiddenJava = Vector(
    "com.google.googlejavaformat.",
    "com.google.common.",
    "com.google.errorprone.",
    "com.google.j2objc.",
    "org.commonmark.",
    "org.jspecify.",
    "forge.packs."
  )
  private def base(pack: ContentPack, hidden: Vector[String]) =
    WithoutPacks(getClass.getClassLoader, hidden, jars(pack).map(_.getFileName.toString).toSet)

  /** Runs `work` with the loader of the thread that a release gives: the base's. */
  private def within[A](loader: ClassLoader)(work: => A): A =
    val thread = Thread.currentThread
    val before = thread.getContextClassLoader
    thread.setContextClassLoader(loader)
    try work
    finally thread.setContextClassLoader(before)

  private def kotlinSources =
    val folder = Path.of("examples/spring-hibernate-kotlin/src/main/kotlin/shop")
    Using.resource(Files.list(folder))(_.iterator.asScala.toVector).sortBy(_.toString).map(file =>
      Analyzer.Source(file.getFileName.toString, Language.Kotlin, Files.readString(file))
    )

  test("every jar of the class path belongs to the base, to a pack or to the tests alone") {
    val baseLibraries = Vector(
      "scala3-library_3",
      "scala-library",
      "javafx-controls",
      "javafx-graphics",
      "javafx-base",
      "richtextfx",
      "reactfx",
      "undofx",
      "flowless",
      "wellbehavedfx",
      "gson"
    )
    // munit and what it needs: not in `scala-cli compile --print-class-path`, so not in the app.
    val testLibraries = Vector(
      "munit_3",
      "munit-diff_3",
      "portable-scala-reflect_2.13",
      "asm",
      "scala-collection-compat_3",
      "junit-interface",
      "junit",
      "hamcrest-core",
      "test-interface"
    )
    val names = path.filter(Files.isRegularFile(_)).map(_.getFileName.toString).filter(_.endsWith(".jar"))
    def known(libraries: Vector[String], jar: String) = libraries.exists(ContentPack.named(_, jar))
    val unknown = names.filterNot(jar =>
      ContentPacks.of(jar).nonEmpty || known(baseLibraries, jar) || known(testLibraries, jar) ||
        // scala-cli's own runner of tests
        jar.startsWith("scala-cli-") || jar.startsWith("test-runner")
    )
    assertEquals(unknown, Vector.empty, "a new dependency: add it to a pack in ContentPacks or to the base here")
    ContentPacks.all.foreach(pack => assert(ContentPacks.files(pack, path).isRight, ContentPacks.files(pack, path)))
  }

  test("packs.json is what scripts/catalog.sh writes from the class path") {
    val written = Files.readString(Path.of(PluginPublish.packsFile)).replace("\r\n", "\n")
    val made = PluginPublish.packs().fold(problems => fail(problems.mkString("\n")), identity)
    assertEquals(made.map(_.pack.id), Vector("kotlin", "java"))
    assert(
      written == PluginPublish.packsCatalog(made, written),
      "packs.json is out of date with the libraries: run scripts/catalog.sh, raise the version in ContentPacks if asked"
    )
    made.foreach(found => assert(found.url.startsWith(PluginCatalog.packages) && found.bytes.length < (200 << 20)))
  }

  test("a changed pack under an unchanged version stops publishing; older versions stay listed") {
    val written = Files.readString(Path.of(PluginPublish.packsFile)).replace("\r\n", "\n")
    val java = com.google.gson.JsonParser.parseString(written).getAsJsonArray.asScala.map(_.getAsJsonObject)
      .find(_.get("id").getAsString == "java").get
    val sha = java.getAsJsonObject("package").get("sha256").getAsString
    val changed = written.replace(sha, "0" * 64)
    assertEquals(PluginPublish.unchangedPacks(written, written), Vector.empty)
    val named = PluginPublish.unchangedPacks(written, changed)
    assert(named.size == 1 && named.head.contains("java") && named.head.contains("raise"), named)
    // An older version published before stays in the list, for the aivrelon that fits it.
    val older = written.replaceFirst("\"version\": \"1.0.0\"", "\"version\": \"0.9.0\"")
    val made = PluginPublish.packs().toOption.get
    val again = PluginPublish.packsCatalog(made, older)
    assert(again.contains("\"version\": \"0.9.0\"") && again.contains("\"version\": \"1.0.0\""), again)
  }

  folders.test("the base leaves out exactly what only the packs hold") { folder =>
    def jar(name: String, entries: (String, String)*): Path =
      val file = folder.resolve(name)
      Using.resource(ZipOutputStream(Files.newOutputStream(file))) { zip =>
        entries.foreach { (entry, text) =>
          zip.putNextEntry(ZipEntry(entry))
          zip.write(text.getBytes(UTF_8))
          zip.closeEntry()
        }
      }
      file
    val gson = jar("gson-2.15.0.jar", "com/google/gson/Gson.class" -> "g", "META-INF/LICENSE" -> "l")
    val stdlib = jar("kotlin-stdlib-2.5.0.jar", "kotlin/Unit.class" -> "u", "META-INF/LICENSE" -> "l")
    val assembly = jar(
      "whole.jar",
      "META-INF/MANIFEST.MF" -> "m",
      "com/google/gson/Gson.class" -> "g",
      "META-INF/LICENSE" -> "l",
      "kotlin/Unit.class" -> "u",
      "ktfmt/ktfmt.jar.bin" -> "k",
      "kotlin/" -> "",
      "com/" -> "",
      "forge/packs/kotlinpack/KotlinGlue$.class" -> "glue"
    )
    val left = ContentPacks.packOnly(Vector(gson, stdlib, folder))
    assertEquals(left, Set("kotlin/Unit.class", "ktfmt/ktfmt.jar.bin"))
    val base = folder.resolve("base.jar")
    // The folder kotlin/ is left empty and goes too; com/ still holds gson.
    assertEquals(BaseSplit.split(assembly, base, left), 3)
    val kept = Using.resource(ZipFile(base.toFile))(_.entries().asScala.map(_.getName).toVector)
    assertEquals(
      kept,
      Vector(
        "META-INF/MANIFEST.MF",
        "com/google/gson/Gson.class",
        "META-INF/LICENSE",
        "com/",
        "forge/packs/kotlinpack/KotlinGlue$.class"
      )
    )
    // A class path without a pack's library makes no base: the build would ship a broken app.
    assertEquals(BaseSplit.main(Seq(assembly.toString, base.toString, gson.toString)), 1)
  }

  test("the Kotlin glue runs from the pack's jars on a base that has no Kotlin") {
    val pack = ContentPacks.kotlin
    val parent = base(pack, hiddenKotlin)
    intercept[ClassNotFoundException](parent.loadClass(pack.probe))
    val loader = GlueLoader(jars(pack), parent, pack.glue)
    val code = within(parent)(PackLoader.entry(pack, loader))
    assert(code.getClass.getClassLoader eq loader)
    val fromPack = within(parent)(code.asInstanceOf[KotlinPackCode].find(kotlinSources, false))
    val direct = forge.packs.kotlinpack.KotlinGlue.find(kotlinSources, false)
    assert(fromPack.exists(_.nonEmpty), fromPack)
    assertEquals(fromPack, direct)
  }

  test("the Java glue runs from the pack's jars on a base that has no google-java-format") {
    val pack = ContentPacks.javaFormat
    val parent = base(pack, hiddenJava)
    intercept[ClassNotFoundException](parent.loadClass(pack.probe))
    val code = within(parent)(PackLoader.entry(pack, GlueLoader(jars(pack), parent, pack.glue)))
    val layout = within(parent)(code.asInstanceOf[JavaPackCode].layout("class A{int f(){return 1;}}"))
    assertEquals(layout, Right("class A {\n    int f() {\n        return 1;\n    }\n}\n"))
    assert(within(parent)(code.asInstanceOf[JavaPackCode].layout("class B { void f( {")).left.exists(
      _.startsWith("Fix the mistake")
    ))
  }

  test("packs.json names the package of the version this aivrelon fits, from the release \"plugins\" only") {
    val written = Files.readString(Path.of(PluginPublish.packsFile))
    val download = ToolRecipes.content(written, ContentPacks.kotlin).toOption.get
    assertEquals(download.kind, Some(Archives.Kind.Package))
    assertEquals(download.version, ContentPacks.kotlin.version)
    assert(download.url.startsWith(PluginCatalog.packages), download.url)
    val other = ToolRecipes.content(written, ContentPacks.kotlin.copy(version = "9.9.9"))
    assert(other.left.exists(_.contains("has no Kotlin code pack 9.9.9")), other)
    val elsewhere =
      ToolRecipes.content(written.replace(PluginCatalog.packages, "https://example.com/"), ContentPacks.kotlin)
    assert(elsewhere.left.exists(_.contains("A package comes only from")), elsewhere)
    assert(ToolRecipes.content("not json", ContentPacks.kotlin).isLeft)
  }

  folders.test("a pack comes from packs.json into aivrelon's folder, even when tools go to the system") { folder =>
    ToolFolder.using(folder) {
      val pack = ContentPacks.javaFormat
      val bytes = ContentPacks.build(pack).fold(fail(_), identity)
      val published = PluginPublish.PackPublished(pack, bytes)
      val list = PluginPublish.packsCatalog(Vector(published))
      val network = SavedNetwork(Map(ContentPacks.catalog -> list), Map(published.url -> bytes))
      // The tests carry the pack; this one acts as a base without it.
      val tool = Toolchain.javaFormat.copy(need = Need(pack.title, "https://example.com", () => false))
      assert(!tool.found)
      val plan = ToolPlan.make(Vector(tool), Where.System, Platform.here, network, _ => None)
      assertEquals(plan.problems, Vector.empty)
      assert(plan.text(folder).contains(published.url), plan.text(folder))
      assertEquals(ToolInstall.run(plan, _ => (), network = network, platform = Platform.here), Right(()))
      assert(tool.found)
      val installed = PackLoader.installed(pack).get
      assert(PackLoader.jars(installed).exists(_.getFileName.toString.startsWith("google-java-format-")))
      val parent = base(pack, hiddenJava)
      val code = within(parent)(PackLoader.entry(pack, GlueLoader(PackLoader.jars(installed), parent, pack.glue)))
      assert(within(parent)(code.asInstanceOf[JavaPackCode].layout("class A{}")).isRight)
      // Another version does not fit this base, and is offered again.
      val record = ToolFolder.find(pack.tool).get
      ToolFolder.writeRecord(installed, record.copy(version = "0.1.0"))
      ToolFolder.refresh()
      assertEquals(PackLoader.installed(pack), None)
      assert(!tool.found)
      // Removing it lets go of its jars first and says so only when the folder is gone.
      assertEquals(ToolFolder.remove(pack.tool), Right(()))
      assert(!java.nio.file.Files.exists(installed))
    }
  }

  test("ktfmt lets go of its jar and loads it again when it is next used") {
    assert(Ktfmt.format("fun a()  {}").isRight)
    PackLoader.release(ContentPacks.kotlin.tool)
    assertEquals(Ktfmt.format("fun a()  {}").map(_.trim), Right("fun a() {}"))
  }

  folders.test("a package that is not the pack it claims to be is refused") { folder =>
    ToolFolder.using(folder) {
      val pack = ContentPacks.javaFormat
      val bytes = ContentPacks.build(pack.copy(id = "other")).fold(fail(_), identity)
      val published = PluginPublish.PackPublished(pack, bytes)
      val network = SavedNetwork(
        Map(ContentPacks.catalog -> PluginPublish.packsCatalog(Vector(published))),
        Map(published.url -> bytes)
      )
      val tool = Toolchain.javaFormat.copy(need = Need(pack.title, "https://example.com", () => false))
      val plan = ToolPlan.make(Vector(tool), Where.Own, Platform.here, network, _ => None)
      val result = ToolInstall.run(plan, _ => (), network = network, platform = Platform.here)
      assert(result.left.exists(_.contains("not Java formatting")), result)
      assertEquals(ToolFolder.find(pack.tool), None)
    }
  }

  test("a feature of a missing pack names the pack") {
    assert(PackLoader.missing(ContentPacks.kotlin).contains("Kotlin code pack"))
    assert(PackLoader.carries(ContentPacks.kotlin) && PackLoader.carries(ContentPacks.javaFormat))
    assert(PackLoader.kotlin.nonEmpty && PackLoader.javaFormat.nonEmpty)
    assert(Packs.tools(Set("kotlin")).contains(Toolchain.kotlinCode))
    assert(Packs.tools(Set("java")).contains(Toolchain.javaFormat))
  }

  test("only the glue names the packs' libraries, and nothing names the glue") {
    val libraries =
      "import org.jetbrains.kotlin|org\\.jetbrains\\.kotlin\\.|com\\.google\\.googlejavaformat|com\\.google\\.common".r
    val glue = "packs\\.(kotlinpack|javapack)\\.|kotlinpack\\.|javapack\\.".r
    val sources = Using.resource(Files.walk(Path.of("src")))(_.iterator.asScala.toVector).filter(
      _.toString.endsWith(".scala")
    )
    val outside = sources.filterNot(_.startsWith(Path.of("src/forge/packs")))
    val named = outside.filter(file => libraries.findFirstIn(Files.readString(file)).nonEmpty)
    // KotlinHome starts kotlinc by its class name in a process of its own; ContentPacks names the classes it probes.
    val allowed = Set("src/forge/KotlinHome.scala", "src/forge/ContentPacks.scala")
    assertEquals(named.map(_.toString).filterNot(allowed), Vector.empty)
    val glued = outside.filter(file =>
      file.toString != "src/forge/ContentPacks.scala" && glue.findFirstIn(Files.readString(file)).nonEmpty
    )
    assertEquals(glued.map(_.toString), Vector.empty)
  }
