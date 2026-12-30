package forge

import com.google.gson.{JsonObject, JsonParser}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The program that installs packages. The file with the exact versions tells which one a project uses. */
enum PackageManager(val program: String, val locks: String*):
  case Npm extends PackageManager("npm", "package-lock.json", "npm-shrinkwrap.json")
  case Pnpm extends PackageManager("pnpm", "pnpm-lock.yaml")
  case Yarn extends PackageManager("yarn", "yarn.lock")
  case Bun extends PackageManager("bun", "bun.lock", "bun.lockb")
  def install: Vector[String] = Vector(program, "install")
  def add(names: Vector[String], dev: Boolean): Vector[String] = this match
    case Npm => Vector(program, "install") ++ (if dev then Vector("--save-dev") else Vector.empty) ++ names
    case _   => Vector(program, "add") ++ (if dev then Vector("-D") else Vector.empty) ++ names
  def remove(name: String): Vector[String] = Vector(program, if this == Npm then "uninstall" else "remove", name)
  def script(name: String): Vector[String] = Vector(program, "run", name)

enum WebLibrary(val title: String, val packages: String*):
  case Next extends WebLibrary("Next.js", "next")
  case React extends WebLibrary("React", "react")
  case Angular extends WebLibrary("Angular", "@angular/core")
  case Nest extends WebLibrary("NestJS", "@nestjs/core")
  case Express extends WebLibrary("Express", "express")
  case Vite extends WebLibrary("Vite", "vite")
  case TypeScript extends WebLibrary("TypeScript", "typescript")

enum TestRunner(val title: String):
  case Vitest extends TestRunner("Vitest")
  case Jest extends TestRunner("Jest")
  case Angular extends TestRunner("Angular")
  case Node extends TestRunner("Node.js")

/** What package.json says. Nothing in the project is started to learn it. */
case class NodeProject(
  folder: Path,
  name: String,
  scripts: Vector[(String, String)],
  packages: Vector[NodeProject.Package],
  manager: PackageManager
):
  private val names = packages.map(_.name).toSet
  val libraries: Vector[WebLibrary] = WebLibrary.values.filter(_.packages.exists(names)).toVector
  def has(library: WebLibrary): Boolean = libraries.contains(library)
  def installed: Boolean = packages.isEmpty || Files.isDirectory(folder.resolve("node_modules")) ||
    Files.exists(folder.resolve(".pnp.cjs"))
  def tests: TestRunner = if has(WebLibrary.Angular) && names("@angular/build") && !names("jest") then
    TestRunner.Angular
  else if names("vitest") then TestRunner.Vitest
  else if names("jest") || names("@angular-builders/jest") then TestRunner.Jest
  else if has(WebLibrary.Angular) then TestRunner.Angular else TestRunner.Node

  /** A program that a package of the project brought. It starts with Node.js on every system. */
  def tool(packageName: String, program: String): Option[Path] = NodeProject.tool(folder, packageName, program)
  def typescript: Option[(Path, String)] = NodeProject.parents(folder).map(_.resolve("node_modules/typescript")).find(
    at => Files.isRegularFile(at.resolve("package.json"))
  )
    .flatMap(at =>
      NodeProject.read(at.resolve("package.json")).flatMap(json =>
        Option(json.get("version")).map(version => at -> version.getAsString)
      )
    )

object NodeProject:
  case class Package(name: String, version: String, dev: Boolean)
  val site = "https://nodejs.org/"
  private def read(file: Path): Option[JsonObject] = Try {
    require(Files.size(file) <= 2 * 1024 * 1024)
    JsonParser.parseString(Files.readString(file)).getAsJsonObject
  }.toOption
  private def parents(folder: Path): Vector[Path] =
    Iterator.iterate(folder)(_.getParent).takeWhile(_ != null).take(6).toVector

  /** Every package.json of the open folder, the outer one first. */
  def find(root: Path): Vector[NodeProject] =
    val inner = Try(scala.util.Using.resource(Files.list(root))(_.iterator.asScala.filter(folder =>
      Files.isDirectory(folder) && !folder.getFileName.toString.startsWith(".") &&
        folder.getFileName.toString != "node_modules"
    ).toVector.sorted)).getOrElse(Vector.empty)
    val deeper = inner.filter(folder =>
      Set("packages", "apps", "services").contains(folder.getFileName.toString)
    ).flatMap(folder =>
      Try(
        scala.util.Using.resource(Files.list(folder))(_.iterator.asScala.filter(Files.isDirectory(_)).toVector.sorted)
      ).getOrElse(Vector.empty)
    )
    (root +: (inner ++ deeper)).flatMap(open).take(40)
  def open(folder: Path): Option[NodeProject] = read(folder.resolve("package.json")).map { json =>
    def words(name: String): Vector[(String, String)] =
      Option(json.get(name)).filter(_.isJsonObject).toVector.flatMap(_.getAsJsonObject.entrySet.asScala)
        .collect { case entry if entry.getValue.isJsonPrimitive => entry.getKey -> entry.getValue.getAsString }
    val lock = parents(folder).iterator.flatMap(dir =>
      PackageManager.values.find(_.locks.exists(name => Files.isRegularFile(dir.resolve(name))))
    ).nextOption()
    val declared = Option(json.get("packageManager")).filter(_.isJsonPrimitive).flatMap(value =>
      PackageManager.values.find(kind => value.getAsString.startsWith(kind.program + "@"))
    )
    NodeProject(
      folder,
      Option(
        json.get("name")
      ).filter(_.isJsonPrimitive).fold(Option(folder.getFileName).fold("project")(_.toString))(_.getAsString),
      words("scripts"),
      words("dependencies").map(Package(_, _, false)) ++ words("devDependencies").map(Package(_, _, true)),
      declared.orElse(lock).getOrElse(PackageManager.Npm)
    )
  }
  def tool(folder: Path, packageName: String, program: String): Option[Path] =
    parents(folder).map(_.resolve("node_modules").resolve(packageName)).find(at =>
      Files.isRegularFile(at.resolve("package.json"))
    ).flatMap { at =>
      read(at.resolve("package.json")).flatMap { json =>
        val bin = json.get("bin")
        val file = if bin == null then None
        else if bin.isJsonPrimitive then Some(bin.getAsString)
        else Option(bin.getAsJsonObject.get(program)).map(_.getAsString)
        file.map(name => at.resolve(name).normalize()).filter(path => path.startsWith(at) && Files.isRegularFile(path))
      }
    }

  /** A name as npm allows it, with a version if wanted. Nothing else reaches the command line. */
  def packageName(text: String): Boolean =
    text.matches("(@[a-z0-9~-][a-z0-9._~-]*/)?[a-z0-9~-][a-z0-9._~-]*(@[A-Za-z0-9._~^<>=*-]{1,40})?") &&
      !text.startsWith("-")

  /** The nearest package.json above a file, not further than the open folder. */
  def of(projects: Vector[NodeProject], file: Path): Option[NodeProject] =
    projects.filter(item => file.startsWith(item.folder)).maxByOption(_.folder.getNameCount)

  /** What `outdated` of the package managers prints as JSON. */
  def outdated(text: String): Vector[(String, String, String)] =
    Try(JsonParser.parseString(text.substring(text.indexOf('{'))).getAsJsonObject.entrySet.asScala.toVector.flatMap {
      entry =>
        // One package may be listed once for every place that uses it.
        val value = if entry.getValue.isJsonArray then entry.getValue.getAsJsonArray.get(0) else entry.getValue
        Try((
          entry.getKey,
          Option(value.getAsJsonObject.get("current")).fold("—")(_.getAsString),
          value.getAsJsonObject.get("latest").getAsString
        )).toOption
    }.filter((_, now, latest) => now != latest)).getOrElse(Vector.empty)

/** Chooses the program that knows TypeScript and JavaScript. */
object TypeScript:
  enum Choice:
    /** Part of the project, so the user is asked first. */
    case Own(folder: Path, version: String)

    /** Installed on the computer by the user. */
    case Shared(program: String)
    case Missing
  private def major(version: String) = version.takeWhile(_.isDigit).toIntOption.getOrElse(0)
  def choose(project: Option[NodeProject], shared: Option[String]): Choice = project.flatMap(_.typescript) match
    case Some((folder, version)) if major(version) >= 4 => Choice.Own(folder, version)
    case _                                              => shared.fold(Choice.Missing)(Choice.Shared(_))

  /** The `tsc` of the computer, if it is new enough to answer an editor. */
  def shared(): Option[String] = PlatformTools.locate("tsc").filter { program =>
    Try {
      val process = Processes.builder(program, "--version").redirectErrorStream(true).start()
      process.getOutputStream.close()
      val done = process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
      if !done then process.destroyForcibly()
      done && major(String(process.getInputStream.readAllBytes()).replaceAll("[^\\d]*(.*)", "$1").trim) >= 7
    }.getOrElse(false)
  }
  private def kind(file: Path): String = file.toString.split('.').last match
    case "tsx"                => "typescriptreact"
    case "ts" | "mts" | "cts" => "typescript"
    case _                    => "javascriptreact"

  /** A new name goes to every place, also to the imports. */
  private val settings =
    val own = CodeServer.obj("preferences" -> CodeServer.obj("useAliasesForRenames" -> false))
    Vector("typescript", "javascript", "js/ts").map(_ -> own).toMap
  def start(choice: Choice, root: Path): Either[String, CodeServer] = choice match
    case Choice.Missing         => Left("Add TypeScript to the project to get exact help")
    case Choice.Shared(program) => Try(LanguageServer(
        Vector(program, "--lsp", "--stdio"),
        root,
        kind,
        settings = settings
      )).toEither.left.map(_.getMessage)
    case Choice.Own(folder, version) =>
      PlatformTools.locate("node") match
        case None       => Left("Node.js was not found")
        case Some(node) => Try {
            if major(version) >= 7 then
              LanguageServer(
                Vector(node, folder.resolve("bin/tsc").toString, "--lsp", "--stdio"),
                root,
                kind,
                settings = settings
              )
            else TypeScriptServer(node, folder.resolve("lib/tsserver.js"), root)
          }.toEither.left.map(_.getMessage)
