package forge

import com.google.gson.JsonParser
import org.w3c.dom.{Document, Element, Node}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}
import CodeServer.{items, objects, word}

/** What a .csproj file says. Nothing in the project is started to learn it. */
case class DotnetProject(
  file: Path,
  name: String,
  frameworks: Vector[String],
  sdk: String,
  output: String,
  packages: Vector[DotnetProject.Package],
  references: Vector[Path],
  testing: Boolean,
  ownUsings: Boolean
):
  def folder: Path = file.getParent
  def web: Boolean = Set("Microsoft.NET.Sdk.Web", "Microsoft.NET.Sdk.BlazorWebAssembly")(sdk)
  def tests: Boolean = testing || packages.exists(item =>
    Set("microsoft.net.test.sdk", "xunit.v3", "mstest", "tunit", "nunit3testadapter")(item.name.toLowerCase)
  )

  /** Something that starts by itself. */
  def runs: Boolean = !tests && (web || sdk == "Microsoft.NET.Sdk.Worker" || Set("exe", "winexe")(output.toLowerCase))
  def kinds: Vector[String] = (if web then Vector("ASP.NET Core") else Vector.empty) ++
    (if tests then Vector("Tests") else if runs then Vector.empty else Vector("Library")) ++
    Vector(
      "Microsoft.EntityFrameworkCore" -> "EF Core",
      "Microsoft.Maui.Controls" -> "MAUI",
      "Avalonia" -> "Avalonia"
    ).collect { case (id, title) if packages.exists(_.name.startsWith(id)) => title }

object DotnetProject:
  case class Package(name: String, version: String)
  private def children(node: Node)
    : Vector[Element] = (0 until node.getChildNodes.getLength).toVector.map(node.getChildNodes.item).collect {
    case item: Element => item
  }
  private def named(document: Document, name: String): Vector[Element] =
    children(document.getDocumentElement).flatMap(children).filter(_.getNodeName == name)
  def read(file: Path): Option[Document] = Try {
    require(Files.size(file) <= 4 * 1024 * 1024)
    val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
    factory.setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true)
    // Nothing outside of the file is ever read.
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    val builder = factory.newDocumentBuilder()
    builder.setErrorHandler(null)
    Using.resource(Files.newInputStream(file))(builder.parse)
  }.toOption
  private def above(folder: Path, name: String): Option[Path] =
    Iterator.iterate(folder)(_.getParent).takeWhile(_ != null).take(8).map(_.resolve(name)).find(Files.isRegularFile(_))
  def open(file: Path): Option[DotnetProject] = read(file).map { document =>
    val shared = above(file.getParent, "Directory.Build.props").flatMap(read)
    def value(
      name: String
    ) = (named(document, name) ++ shared.toVector.flatMap(named(_, name))).map(_.getTextContent.trim).find(_.nonEmpty)
    // Versions of all projects may lie in one file.
    val central =
      above(file.getParent, "Directory.Packages.props").flatMap(read).toVector.flatMap(named(_, "PackageVersion")).map(
        item => item.getAttribute("Include").toLowerCase -> item.getAttribute("Version")
      ).toMap
    val packages = named(document, "PackageReference").filter(_.getAttribute("Include").nonEmpty).map { item =>
      val id = item.getAttribute("Include")
      Package(
        id,
        Option(item.getAttribute("Version")).filter(_.nonEmpty).orElse(children(item).find(_.getNodeName ==
          "Version").map(_.getTextContent.trim)).orElse(central.get(id.toLowerCase)).getOrElse("")
      )
    }
    val references = named(document, "ProjectReference").flatMap(item =>
      Try(file.getParent.resolve(item.getAttribute("Include").replace('\\', '/')).normalize()).toOption
    )
    DotnetProject(
      file,
      file.getFileName.toString.replaceFirst("\\.[a-z]+proj$", ""),
      value(
        "TargetFrameworks"
      ).orElse(value("TargetFramework")).toVector.flatMap(_.split(';')).map(_.trim).filter(_.nonEmpty),
      document.getDocumentElement.getAttribute("Sdk").split('/').head,
      value("OutputType").getOrElse(""),
      packages,
      references,
      value("IsTestProject").exists(_.equalsIgnoreCase("true")),
      value("ImplicitUsings").exists(text => Set("enable", "true")(text.toLowerCase))
    )
  }

/** The .NET part of the open folder. `solution` is what one command builds as a whole. */
case class Dotnet(root: Path, solution: Option[Path], projects: Vector[DotnetProject]):
  def of(file: Path): Option[DotnetProject] =
    projects.filter(item => file.startsWith(item.folder)).maxByOption(_.folder.getNameCount)

  /** What Build and Test take: the solution, or the only project. */
  def whole: Option[Path] = solution.orElse(projects.headOption.filter(_ => projects.size == 1).map(_.file))

  /** Microsoft.Testing.Platform is chosen in global.json and has words of its own. */
  def newTests: Boolean = Iterator.iterate(root)(_.getParent).takeWhile(_ != null).take(8).map(_.resolve(
    "global.json"
  )).find(Files.isRegularFile(_))
    .flatMap(file => Try(JsonParser.parseString(Files.readString(file)).getAsJsonObject).toOption).exists(json =>
      Option(json.getAsJsonObject("test")).flatMap(_.word("runner")).contains("Microsoft.Testing.Platform")
    )

object Dotnet:
  val site = "https://dotnet.microsoft.com/download"
  val environment: Map[String, String] =
    Map("DOTNET_NOLOGO" -> "1", "DOTNET_CLI_UI_LANGUAGE" -> "en", "MSBUILDTERMINALLOGGER" -> "off")
  private val skipped = Set("bin", "obj", "node_modules", "packages", "artifacts")
  private def solutions(folder: Path) = files(folder).filter(file => Set("sln", "slnx")(extension(file)))
  private def files(folder: Path): Vector[Path] =
    Try(Using.resource(Files.list(folder))(_.iterator.asScala.toVector.sorted)).getOrElse(Vector.empty)
  private def extension(file: Path): String = file.getFileName.toString.split('.').last.toLowerCase
  def find(root: Path): Option[Dotnet] =
    def look(folder: Path, depth: Int): Vector[Path] =
      val inside = files(folder)
      inside.filter(file => extension(file) == "csproj" && Files.isRegularFile(file)) ++
        (if depth == 0 then Vector.empty
         else
           inside.filter(item =>
             Files.isDirectory(item, java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
               !item.getFileName.toString.startsWith(".") && !skipped(item.getFileName.toString)
           ).flatMap(look(_, depth - 1)))
    val projects = look(root, 5).take(200).flatMap(DotnetProject.open)
    val solution =
      solutions(root).headOption.orElse(files(root).filter(Files.isDirectory(_)).flatMap(solutions).headOption)
    Option.when(projects.nonEmpty || solution.nonEmpty)(Dotnet(root, solution, projects))

  def packageName(name: String): Boolean = name.matches("[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}(@[0-9][A-Za-z0-9.*+-]*)?")
  def add(project: DotnetProject, item: String): Vector[String] =
    val parts = item.split('@')
    Vector("dotnet", "add", project.file.toString, "package", parts.head) ++
      parts.lift(1).toVector.flatMap(version => Vector("--version", version))
  def remove(project: DotnetProject, name: String): Vector[String] =
    Vector("dotnet", "remove", project.file.toString, "package", name)
  def refer(project: DotnetProject, other: DotnetProject): Vector[String] =
    Vector("dotnet", "add", project.file.toString, "reference", other.file.toString)

  /** Name, the version now and the newest one, from `dotnet list package --outdated --format json`. */
  def outdated(text: String): Vector[(String, String, String)] = Try(
    JsonParser.parseString(text.substring(text.indexOf('{'))).getAsJsonObject
  ).toOption.toVector.flatMap(_.items("projects")).flatMap(_.objects)
    .flatMap(_.items("frameworks")).flatMap(_.objects).flatMap(_.items("topLevelPackages")).flatMap(_.objects)
    .flatMap(item =>
      for
        id <- item.word("id"); now <- item.word("resolvedVersion"); latest <- item.word("latestVersion")
        if latest.headOption.exists(_.isDigit)
      yield (id, now, latest)
    ).distinctBy(_._1)

  /** Tests write their report as .trx files into `folder`. */
  def tests(all: Dotnet, target: Path, file: Option[Path], test: Option[String]): Either[String, TestPlan] =
    val report = Files.createTempDirectory("aivrelon-tests-")
    val classes = file.toVector.flatMap(path => Try(Files.readString(path)).toOption).flatMap(text =>
      "\\bclass\\s+(\\w+)".r.findAllMatchIn(CSharp.mask(text)).map(_.group(1))
    )
    if all.newTests && classes.nonEmpty then Left("Microsoft.Testing.Platform runs whole projects here. Use Run all")
    else
      val filter = test.map("FullyQualifiedName=" + _).orElse(Option.when(classes.nonEmpty)(classes.map(name =>
        s"FullyQualifiedName~.$name."
      ).mkString("|")))
      val command = if all.newTests then
        Vector(
          "dotnet",
          "test",
          if Set("sln", "slnx")(extension(target)) then "--solution" else "--project",
          target.toString,
          "--report-trx",
          "--results-directory",
          report.toString
        )
      else
        Vector("dotnet", "test", target.toString, "--logger", "trx", "--results-directory", report.toString) ++
          filter.toVector.flatMap(text => Vector("--filter", text))
      Right(TestPlan(".NET", command, all.root, environment, _ => trx(report, all.projects.filter(_.tests))))
  private def trx(folder: Path, projects: Vector[DotnetProject]): Vector[TestResult] =
    val reports = Try(Using.resource(Files.walk(folder))(_.iterator.asScala.filter(file =>
      `extension`(file) == "trx"
    ).toVector.sorted)).getOrElse(Vector.empty)
    lazy val sources = projects.flatMap(project =>
      Try(Using.resource(Files.walk(project.folder, 8))(_.iterator.asScala.filter(file =>
        `extension`(file) == "cs" &&
          !project.folder.relativize(file).iterator.asScala.exists(part => skipped(part.toString))
      ).take(3000).toVector)).getOrElse(Vector.empty)
    )
      .flatMap(file =>
        Try(Files.readString(file)).toOption.toVector.flatMap(text =>
          "\\bclass\\s+(\\w+)".r.findAllMatchIn(text).map(_.group(1) -> file)
        )
      ).toMap
    val found = reports.flatMap(DotnetProject.read).flatMap(results(_, sources.get))
    Problems.ignore("A temporary folder that stays is emptied by the system")(
      Using.resource(Files.walk(folder))(_.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists))
    )
    found
  def results(report: Document, source: String => Option[Path]): Vector[TestResult] =
    def all(name: String, from: Element = report.getDocumentElement): Vector[Element] = {
      val found = from.getElementsByTagNameNS("*", name) match {
        case list if list.getLength > 0 => list; case _ => from.getElementsByTagName(name)
      };
      (0 until found.getLength).toVector.map(found.item).collect { case item: Element => item }
    }
    val classes = all("UnitTest").flatMap(item =>
      all("TestMethod", item).headOption.map(method =>
        item.getAttribute("id") -> method.getAttribute("className").split(',').head
      )
    ).toMap
    all("UnitTestResult").map { item =>
      val owner = classes.getOrElse(item.getAttribute("testId"), "")
      val message = Vector("Message", "StackTrace").flatMap(name =>
        all(name, item).headOption.map(_.getTextContent.trim)
      ).mkString("\n\n")
      val place = "(?m) in (.+):line (\\d+)".r.findAllMatchIn(message).flatMap(found =>
        Try(Path.of(found.group(1).trim)).toOption.filter(Files.isRegularFile(_)).map(_ -> found.group(2).toInt)
      ).toVector
      val file = source(owner.split("[.+]").last).orElse(place.headOption.map(_._1))
      val full = item.getAttribute("testName")
      val state = item.getAttribute("outcome") match {
        case "Passed" => TestState.Passed; case "NotExecuted" | "Skipped" | "Inconclusive" => TestState.Skipped;
        case _        => TestState.Failed
      }
      TestResult(
        file,
        full.stripPrefix(owner + "."),
        state,
        Try((java.time.LocalTime.parse(item.getAttribute("duration").take(16)).toNanoOfDay / 1000000)).getOrElse(0L),
        message,
        place.find((path, _) => file.contains(path)).orElse(place.headOption).map(_._2)
      )
    }.sortBy(result => (result.file.fold("")(_.toString), result.name))

  /** Problems of a build. Those of a whole project have no line. */
  private val general =
    """^\s*(.+?\.(?:\w*proj|slnx?|props|targets))\s*:\s*(error|warning)\s+(\w+)\s*:\s*(.*?)(?:\s\[[^\]]+\])?$""".r
  def problems(root: Path, output: String): Vector[Diagnostic] =
    (Checks.compiler(root, root, output) ++ output.linesIterator.collect { case general(file, level, code, message) =>
      val path = Try(root.resolve(file).normalize()).toOption
      Diagnostic(
        1,
        1,
        message.trim,
        "",
        None,
        code,
        level == "warning",
        path.map(place => if place.startsWith(root) then root.relativize(place).toString.replace('\\', '/') else file)
      )
    }).distinct

  // The program that knows C# exactly

  val serverPackage = "roslyn-language-server"

  /** Microsoft's own program, or csharp-ls when somebody has it. */
  def server: Option[(String, Vector[String])] =
    PlatformTools.program(serverPackage).map(path =>
      "the C# language server of Microsoft" -> Vector(path, "--stdio", "--autoLoadProjects", "--logLevel", "Warning")
    )
      .orElse(PlatformTools.program("csharp-ls").map(path => "csharp-ls" -> Vector(path)))
  val installServer: Vector[String] = Vector("dotnet", "tool", "install", "--global", serverPackage, "--prerelease")
  def startServer(root: Path, command: Vector[String]): Either[String, CodeServer] = Try {
    val home = PlatformTools.program("dotnet").flatMap(path =>
      Try(Path.of(path).toRealPath().getParent.toString).toOption
    ).filter(folder => Files.isDirectory(Path.of(folder).resolve("shared")))
    val one = LanguageServer(
      command,
      root,
      _ => "csharp",
      environment = home.filter(_ => System.getenv("DOTNET_ROOT") == null).map("DOTNET_ROOT" -> _).toMap
    )
    // Projects take their time to load, and only then are the answers right.
    one.notified = (method, _) => if method == "workspace/projectInitializationComplete" then one.changed()
    one
  }.toEither.left.map(error => "The C# language server did not start: " + Problems.text(error))

  // New projects

  private def one(title: String, detail: String, template: String, name: String): Starter =
    Starter(
      ".NET",
      title,
      detail,
      "dotnet",
      _ => Vector.empty,
      made => Vector(Vector("dotnet", "new", template, "-o", made)),
      inside = false,
      name
    )
  val starters: Vector[Starter] = Vector(
    one("Console program", "C# that runs in a terminal", "console", "MyApp"),
    one("Web service", "ASP.NET Core that answers with JSON", "webapi", "MyService"),
    one("Website", "ASP.NET Core with Razor pages", "webapp", "MySite"),
    one("Blazor", "Pages written in C#", "blazor", "MyBlazor"),
    Starter(
      ".NET",
      "Library with tests",
      "A solution with a library and xUnit tests",
      "dotnet",
      _ => Vector.empty,
      name =>
        Vector(
          Vector("dotnet", "new", "sln", "-o", name),
          Vector("dotnet", "new", "classlib", "-o", s"$name/src/$name"),
          Vector("dotnet", "new", "xunit", "-o", s"$name/test/$name.Tests"),
          // The reference comes last: newer versions add referenced projects themselves and stumble over a second time.
          Vector("dotnet", "sln", name, "add", s"$name/src/$name", s"$name/test/$name.Tests"),
          Vector("dotnet", "add", s"$name/test/$name.Tests", "reference", s"$name/src/$name")
        ),
      inside = false,
      "MyLibrary"
    )
  )
