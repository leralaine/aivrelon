package forge

import java.nio.file.{Files, Path}
import java.util.zip.ZipFile
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Classes of the libraries a project names, read from the jars already on this computer. Nothing is downloaded. */
object LibraryClasses:
  private[forge] final case class Dependency(group: String, artifact: String, version: Option[String])
  private val jarLimit = 400
  private val skipped = Set("target", "build", "out", "node_modules")
  private val buildNames = Set("pom.xml", "build.gradle", "build.gradle.kts", "libs.versions.toml")

  def of(root: Path, home: Path = Path.of(System.getProperty("user.home"))): Set[String] =
    jars(root, home).flatMap(classes).toSet

  private def list(folder: Path): Vector[Path] =
    if !Files.isDirectory(folder) then Vector.empty
    else Try(Using.resource(Files.list(folder))(_.iterator.asScala.toVector)).getOrElse(Vector.empty)
  private def name(path: Path): String = path.getFileName.toString
  private def read(path: Path): String = Try(Files.readString(path)).getOrElse("")

  private def buildFiles(folder: Path, depth: Int): Vector[Path] =
    list(folder).flatMap { item =>
      if buildNames(name(item)) && Files.isRegularFile(item) then Vector(item)
      else if depth > 0 && !name(item).startsWith(".") && !skipped(name(item)) then buildFiles(item, depth - 1)
      else Vector.empty
    }

  private def tag(text: String, label: String): Option[String] =
    s"<$label>\\s*([^<]*?)\\s*</$label>".r.findFirstMatchIn(text).map(_.group(1))

  private[forge] def fromPom(text: String, direct: Boolean): Vector[Dependency] =
    val properties =
      "<([\\w.\\-]+)>\\s*([^<$]+?)\\s*</\\1>".r.findAllMatchIn(text).map(m => m.group(1) -> m.group(2)).toMap
    def value(found: Option[String]): Option[String] = found.flatMap { raw =>
      if raw.startsWith("${") then properties.get(raw.stripPrefix("${").stripSuffix("}")) else Some(raw)
    }
    // What a parent only manages, or what a plugin runs on, is not on the class path.
    val own = text.replaceAll(
      "(?s)<!--.*?-->|<dependencyManagement>.*?</dependencyManagement>|<build>.*?</build>|<exclusions>.*?</exclusions>",
      ""
    )
    "(?s)<dependency>(.*?)</dependency>".r.findAllMatchIn(own).map(_.group(1)).filter { block =>
      direct ||
      !tag(block, "optional").contains("true") &&
      !tag(block, "scope").exists(Set("test", "provided", "system", "import"))
    }.flatMap { block =>
      for group <- value(tag(block, "groupId")); artifact <- tag(block, "artifactId")
      yield Dependency(group, artifact, value(tag(block, "version")))
    }.toVector

  private[forge] def fromGradle(text: String): Vector[Dependency] =
    val short = "[\"']([\\w\\-]+(?:\\.[\\w\\-]+)+):([\\w.\\-]+)(?::([\\w.\\-+]+))?[\"']".r.findAllMatchIn(text)
      .map(m => Dependency(m.group(1), m.group(2), Option(m.group(3)))).toVector
    val long = "group\\s*=\\s*\"([\\w.\\-]+)\"\\s*,\\s*name\\s*=\\s*\"([\\w.\\-]+)\"".r.findAllMatchIn(text)
      .map(m => Dependency(m.group(1), m.group(2), None)).toVector
    short ++ long

  /** Where Maven, Gradle and Coursier keep the versions of one library. */
  private def places(home: Path, item: Dependency): Vector[Path] =
    val nested = item.group.replace('.', '/') + "/" + item.artifact
    Vector(
      home.resolve(".m2/repository").resolve(nested),
      home.resolve(".gradle/caches/modules-2/files-2.1").resolve(item.group).resolve(item.artifact),
      home.resolve("Library/Caches/Coursier/v1/https/repo1.maven.org/maven2").resolve(nested),
      home.resolve(".cache/coursier/v1/https/repo1.maven.org/maven2").resolve(nested)
    )

  private def order(version: String): String =
    "\\d+".r.replaceAllIn(version, m => "0" * (10 - m.matched.length).max(0) + m.matched)

  /** The jar and the pom of the asked version, or of the newest one there is. */
  private def locate(home: Path, item: Dependency): Option[(Path, Option[Path])] =
    val versions = places(home, item).flatMap(list).filter(Files.isDirectory(_))
    val wanted = item.version.toVector.flatMap(version => versions.filter(name(_) == version))
    (if wanted.nonEmpty then wanted else versions.sortBy(folder => order(name(folder))).reverse).iterator.flatMap {
      folder =>
        // Gradle puts every file of a version into a folder of its own.
        val files = list(folder).flatMap(found => if Files.isDirectory(found) then list(found) else Vector(found))
        val base = item.artifact + "-" + name(folder)
        files.find(name(_) == base + ".jar").map(jar => jar -> files.find(name(_) == base + ".pom"))
    }.nextOption()

  private[forge] def jars(root: Path, home: Path): Vector[Path] =
    val declared = buildFiles(root, 3).flatMap { file =>
      if name(file) == "pom.xml" then fromPom(read(file), direct = true) else fromGradle(read(file))
    }
    val result = mutable.LinkedHashSet.empty[Path]
    result ++= Vector("lib", "libs").flatMap(folder => list(root.resolve(folder))).filter(name(_).endsWith(".jar"))
    val seen = mutable.HashSet.empty[(String, String)]
    val queue = mutable.Queue.from(declared)
    while queue.nonEmpty && result.size < jarLimit do
      val next = queue.dequeue()
      if seen.add(next.group -> next.artifact) then
        locate(home, next).foreach { (jar, pom) =>
          result += jar
          pom.foreach(file => queue ++= fromPom(read(file), direct = false))
        }
    result.toVector

  private[forge] def classes(jar: Path): Vector[String] =
    Try(Using.resource(ZipFile(jar.toFile)) { zip =>
      zip.entries.asScala.map(_.getName)
        .filter(entry =>
          entry.endsWith(".class") && !entry.startsWith("META-INF/") && !entry.contains('$') &&
            !entry.endsWith("-info.class") && entry.contains('/')
        )
        .map(_.stripSuffix(".class").replace('/', '.'))
        .filterNot(path => path.contains(".internal.") || path.contains(".shaded."))
        .toVector
    }).getOrElse(Vector.empty)
