package forge

import com.google.gson.{JsonElement, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import java.util.zip.ZipFile
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}
import CodeServer.{items, objects, word}

/** Hints in `application.properties` and `application.yml`. Spring Boot's own jars say which settings exist: they are
  * read from the Maven and Gradle folders of this computer. Nothing of the project is run.
  */
object SpringSettings:
  final case class Setting(
    name: String,
    kind: String = "",
    about: String = "",
    usual: String = "",
    values: Vector[String] = Vector.empty
  )

  def isFile(name: String): Boolean =
    name.substring(name.lastIndexOf('/') + 1).matches("(application|bootstrap)(-[\\w.-]+)?\\.(properties|yml|yaml)")

  /** The version of Spring Boot that the build file of the project names. */
  def version(root: Path): Option[String] =
    def text(name: String) = Try(Files.readString(root.resolve(name))).getOrElse("")
    val pom = text("pom.xml")
    val gradle = text("build.gradle.kts") + "\n" + text("build.gradle") + "\n" + text("gradle/libs.versions.toml")
    Vector(
      "<artifactId>spring-boot-(?:starter-parent|dependencies)</artifactId>\\s*<version>([\\w.-]+)</version>".r.findFirstMatchIn(
        pom
      ),
      "<spring-boot\\.version>([\\w.-]+)</spring-boot\\.version>".r.findFirstMatchIn(pom),
      "org\\.springframework\\.boot[\"'\\)]*\\s*version\\s*[=(]?\\s*[\"']([\\w.-]+)[\"']".r.findFirstMatchIn(gradle),
      "(?m)^\\s*spring-?[bB]oot\\s*=\\s*\"([\\w.-]+)\"".r.findFirstMatchIn(gradle)
    ).flatten.headOption.map(_.group(1))

  private def folders(path: Path): Vector[Path] =
    Try(
      Using.resource(Files.list(path))(_.iterator.asScala.filter(Files.isDirectory(_)).toVector)
    ).getOrElse(Vector.empty)

  private def number(version: Path): String = "\\d+".r.replaceAllIn(
    version.getFileName.toString,
    found => "0" * (6 - found.matched.length).max(0) + found.matched
  )

  /** One jar of every Spring Boot library: of the project's version where it is here, else of the newest. */
  def jars(version: Option[String], home: Path): Vector[Path] =
    val maven = home.resolve(".m2/repository/org/springframework/boot")
    val gradle = home.resolve(".gradle/caches/modules-2/files-2.1/org.springframework.boot")
    val found = (folders(maven) ++ folders(gradle)).groupBy(_.getFileName.toString).toVector.sortBy(_._1)
    found.flatMap { (artifact, places) =>
      val versions = places.flatMap(folders).filter { folder =>
        val name = s"$artifact-${folder.getFileName}.jar"
        Files.isRegularFile(folder.resolve(name)) ||
        folders(folder).exists(hash => Files.isRegularFile(hash.resolve(name)))
      }
      versions.find(folder => version.contains(folder.getFileName.toString)).orElse(versions.maxByOption(number)).map {
        folder =>
          val name = s"$artifact-${folder.getFileName}.jar"
          Some(folder.resolve(name)).filter(Files.isRegularFile(_)).getOrElse(folders(
            folder
          ).map(_.resolve(name)).find(Files.isRegularFile(_)).get)
      }
    }

  private def plain(element: JsonElement): String =
    if element.isJsonPrimitive then element.getAsString
    else if element.isJsonArray then element.getAsJsonArray.asScala.map(plain).mkString(",")
    else ""

  /** The content of `spring-configuration-metadata.json`. */
  def read(json: String): Vector[Setting] = Try {
    val top = JsonParser.parseString(json).getAsJsonObject
    val values = top.items("hints").flatMap(_.objects).flatMap(hint =>
      hint.word("name").map(_ ->
        hint.items("values").flatMap(_.objects).flatMap(value => Option(value.get("value")).map(plain)))
    ).toMap
    top.items("properties").flatMap(_.objects).filterNot(_.has("deprecation")).flatMap(item =>
      item.word("name").map { name =>
        val kind = item.word("type").getOrElse("").takeWhile(_ != '<').split("[.$]").lastOption.getOrElse("")
        Setting(
          name,
          kind,
          item.word("description").getOrElse(""),
          Option(item.get("defaultValue")).fold("")(plain),
          values.getOrElse(name, if kind == "Boolean" then Vector("true", "false") else Vector.empty)
        )
      }
    )
  }.getOrElse(Vector.empty)

  private def ofJar(jar: Path): Vector[Setting] = Try(Using.resource(ZipFile(jar.toFile)) { zip =>
    Option(zip.getEntry("META-INF/spring-configuration-metadata.json")).filter(_.getSize <= 8 * 1024 * 1024)
      .map(entry => read(String(Using.resource(zip.getInputStream(entry))(_.readAllBytes()), UTF_8))).getOrElse(
        Vector.empty
      )
  }).getOrElse(Vector.empty)

  /** Every setting the project may write, its own among them. Empty when this is not a Spring Boot project. */
  def of(root: Path, home: Path = Path.of(System.getProperty("user.home"))): Vector[Setting] =
    val boot = version(root)
    if boot.isEmpty && !Vector("pom.xml", "build.gradle", "build.gradle.kts").exists(name =>
        Try(Files.readString(root.resolve(name)).contains("org.springframework.boot")).getOrElse(false)
      )
    then Vector.empty
    else
      val own = Vector("target/classes", "build/classes/java/main", "build/tmp/kapt3/classes/main")
        .map(folder => root.resolve(folder).resolve("META-INF/spring-configuration-metadata.json"))
        .flatMap(file => Try(read(Files.readString(file))).getOrElse(Vector.empty))
      (own ++ jars(boot, home).flatMap(ofJar)).distinctBy(_.name).sortBy(_.name)

  private def about(setting: Setting): String =
    val usual = if setting.usual.isEmpty then "" else " = " + setting.usual
    val words = setting.about.takeWhile(_ != '.')
    Vector(setting.kind + usual, words).filter(_.nonEmpty).mkString(" · ").take(90)

  /** What may be written at the cursor, and where the word starts that it replaces. */
  def complete(settings: Vector[Setting], file: String, text: String, caret: Int): Option[(Int, Vector[Completion])] =
    val start = text.lastIndexOf('\n', caret - 1) + 1
    val line = text.substring(if caret == 0 then 0 else start, caret)
    if line.trim.startsWith("#") then None
    else if file.endsWith(".properties") then properties(settings, line, caret)
    else yaml(settings, text.substring(0, if caret == 0 then 0 else start), line, caret)

  private def values(
    settings: Vector[Setting],
    name: String,
    typed: String,
    caret: Int
  ): Option[(Int, Vector[Completion])] =
    settings.find(_.name == name).map(setting =>
      (
        caret - typed.length,
        (setting.values ++ Some(setting.usual).filter(_.nonEmpty)).distinct.map(value =>
          Completion(value, value, if value == setting.usual then "the usual value" else "")
        )
      )
    )

  private def properties(settings: Vector[Setting], line: String, caret: Int): Option[(Int, Vector[Completion])] =
    val value = "\\s*([\\w.\\-\\[\\]]+)\\s*[=:]\\s*([^\\s=:]*)".r
    val key = "\\s*([\\w.\\-]*)".r
    line match
      case value(name, typed) => values(settings, name, typed, caret)
      case key(typed)         => Some((
          caret - typed.length,
          settings.map(setting => Completion(setting.name, setting.name + "=", about(setting)))
        ))
      case _ => None

  /** In YAML a name is written in steps: the lines above with a smaller indent say where the cursor is. */
  private def yaml(
    settings: Vector[Setting],
    above: String,
    line: String,
    caret: Int
  ): Option[(Int, Vector[Completion])] =
    val entry = "^( *)([\\w.\\-\\[\\]]+):\\s*(?:#.*)?$".r
    def parent(indent: Int): String =
      var within = indent
      var names = List.empty[String]
      val lines = above.split("\n").reverseIterator.takeWhile(_.trim != "---")
      while within > 0 && lines.hasNext do
        lines.next() match
          case entry(spaces, name) if spaces.length < within =>
            names = name :: names
            within = spaces.length
          case _ => ()
      names.mkString(".")
    def under(indent: Int): String = Some(parent(indent)).filter(_.nonEmpty).fold("")(_ + ".")
    val value = "( *)([\\w.\\-\\[\\]]+):\\s+([^\\s:]*)".r
    val key = "( *)([\\w.\\-]*)".r
    line match
      case value(spaces, name, typed) => values(settings, under(spaces.length) + name, typed, caret)
      case key(spaces, typed)         =>
        val before = under(spaces.length)
        // `server.port` may be written on one line: what stands before the last dot is a part of the address.
        val written = typed.substring(0, typed.lastIndexOf('.') + 1)
        val here = before + written
        val words = settings.filter(_.name.startsWith(here)).map { setting =>
          val rest = setting.name.substring(here.length)
          val step = rest.takeWhile(_ != '.')
          if step == rest then Completion(step, step + ": ", about(setting)) else Completion(step, step + ":", "group")
        }.distinctBy(_.label).sortBy(_.label)
        Some((caret - (typed.length - written.length), words))
      case _ => None
