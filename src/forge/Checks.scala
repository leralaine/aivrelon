package forge

import com.google.gson.JsonParser
import java.nio.file.{Files, Path}
import java.util.concurrent.TimeUnit
import scala.jdk.CollectionConverters.*
import scala.util.Try
import CodeServer.{child, count, items, objects, word}

/** A program that runs to its end. The text comes back whole; `stop` ends it with everything it started. */
final class ToolRun(
  command: Vector[String],
  folder: Path,
  input: Option[String] = None,
  minutes: Int = 10,
  environment: Map[String, String] = Map.empty,
  scope: Option[(RunScope.Scope, RunScope.Sandbox)] = None
):
  private val builder = Processes.builder((PlatformTools.program(PlatformTools.inside(folder, command.head)).getOrElse(
    throw IllegalArgumentException(command.head + " was not found")
  ) +: command.tail)*).directory(folder.toFile)
  PlatformTools.putPath(builder.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
  (Map("NO_COLOR" -> "1", "FORCE_COLOR" -> "0") ++ environment).foreach((name, value) =>
    builder.environment().put(name, value)
  )
  // A run of a task stays inside its scope (aivrelon-178): in the sandbox, with the declared variables.
  scope.foreach((held, sandbox) =>
    RunScope.hold(builder, held, sandbox, environment.keySet ++ Set("NO_COLOR", "FORCE_COLOR"))
  )
  private val process = builder.start()
  @volatile private var ended = false
  def stopped: Boolean = ended
  def stop(): Unit =
    ended = true
    Processes.end(process, 0)

  /** Waits. Never call it on the thread of the window. */
  def result(): ToolRun.Result =
    val output = Collected(process.getInputStream)
    val error = Collected(process.getErrorStream)
    Threads.io(() =>
      Try(scala.util.Using.resource(process.getOutputStream)(out =>
        input.foreach(text => out.write(text.getBytes("UTF-8")))
      ))
    )
    Threads.io(() => if !process.waitFor(minutes, TimeUnit.MINUTES) then stop())
    val exit = process.waitFor()
    // A program may leave a helper behind that keeps its output open, as build tools do. Do not wait for that one.
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
    ToolRun.Result(exit, output.text(deadline), error.text(deadline))

  /** What a stream has said so far, read beside the program so that it is never stopped by a full pipe. */
  private final class Collected(stream: java.io.InputStream):
    private val bytes = java.io.ByteArrayOutputStream()
    private val reading = Threads.daemon(
      "reader",
      () =>
        Try {
          val part = new Array[Byte](8192)
          var count = stream.read(part)
          while count >= 0 do
            bytes.synchronized(bytes.write(part, 0, math.min(count, ToolRun.limit - bytes.size)))
            count = stream.read(part)
        }
    )
    def text(deadline: Long): String =
      reading.join(math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())))
      bytes.synchronized(bytes.toString("UTF-8"))
object ToolRun:
  private val limit = 32 * 1024 * 1024
  case class Result(exit: Int, output: String, error: String):
    def all: String =
      Vector(output, error).filter(_.nonEmpty).mkString("\n").replaceAll("\u001b\\[[0-9;?]*[A-Za-z]", "")

/** Problems that compilers and ESLint print. */
object Checks:
  private def inside(root: Path, file: String): String =
    Try(root.resolve(file).normalize()).map(path =>
      if path.startsWith(root) then root.relativize(path).toString.replace('\\', '/') else file
    ).getOrElse(file)
  private val line =
    """^\s*(.+?)\((\d+),(\d+)(?:,\d+,\d+)?\)\s*:\s*(error|warning)\s+(\w+)\s*:\s*(.*?)(?:\s\[[^\]]+\])?$""".r

  /** `src/a.ts(3,5): error TS2322: …`, the way TypeScript and .NET write it. */
  def compiler(root: Path, folder: Path, output: String): Vector[Diagnostic] = output.linesIterator.collect {
    case line(file, row, column, level, code, message) =>
      Diagnostic(
        row.toInt,
        column.toInt,
        message.trim,
        "",
        None,
        code.replaceFirst("^(TS)(\\d)", "$1 $2"),
        level == "warning",
        Some(inside(root, folder.resolve(file).toString))
      )
  }.toVector.distinct

  // A path ends where its place begins, not at a space: a project in "my project" gave no problems (Codex on
  // aivrelon-137).
  private val mavenPlace =
    """^\[(ERROR|WARNING)\]\s+(?:file:)?(.+?\.(?:java|kt|kts|groovy)):\[(\d+),(\d+)\]\s*(.*)$""".r
  private val javacPlace = """^(.+?\.java):(\d+):\s*(error|warning):\s*(.*)$""".r
  private val kotlinPlace = """^([ew]):\s+(file://)?(.+?\.kts?):(\d+):(\d+)\s+(.*)$""".r
  private val kotlinOld = """^([ew]):\s+(.+?\.kts?):\s*\((\d+),\s*(\d+)\):\s*(.*)$""".r

  /** A file address (`file:///C:/my%20project/A.kt`) as a path of this system. */
  private def unaddressed(path: String): String =
    Try(Path.of(java.net.URI("file://" + path.replace(" ", "%20"))).toString).getOrElse(path)

  /** What Maven, javac (also through Gradle) and kotlinc print about a file that does not compile:
    * `[ERROR] /src/A.java:[16,38] ';' expected`, `/src/A.java:16: error: ';' expected`,
    * `e: file:///src/A.kt:16:38 Unresolved reference: x`. Paths become relative to `root` where they lie inside it.
    */
  def jvm(root: Path, output: String): Vector[Diagnostic] =
    def made(file: String, row: String, column: String, words: String, warning: Boolean, source: String) =
      Diagnostic(row.toInt, column.toInt.max(1), words.trim, "", None, source, warning, Some(inside(root, file)))
    output.replaceAll("\u001b\\[[0-9;]*m", "").linesIterator.map(_.trim).collect {
      case mavenPlace(level, file, row, column, words) => made(file, row, column, words, level == "WARNING", "Maven")
      case javacPlace(file, row, level, words)         => made(file, row, "1", words, level == "warning", "javac")
      case kotlinPlace(level, address, file, row, column, words) =>
        made(if address == null then file else unaddressed(file), row, column, words, level == "w", "kotlinc")
      case kotlinOld(level, file, row, column, words) => made(file, row, column, words, level == "w", "kotlinc")
    }.toVector.filter(_.message.nonEmpty).distinctBy(item => (item.file, item.line, item.message))

  /** `[error] ./src/Main.scala:3:5` with the words on the next lines (scala-cli), or
    * `[error] /src/Main.scala:3:5: words` on one line (sbt). The code and the marks under it that follow are not part
    * of the words.
    */
  private val scalaPlace = """^\[(error|warn)\]\s+(\S+?\.(?:scala|sc|java)):(\d+):(\d+)\s*$""".r
  private val sbtPlace = """^\[(error|warn)\]\s+(\S+?\.(?:scala|sc|java)):(\d+):(\d+):\s*(.+)$""".r

  /** `-- [E007] Type Mismatch Error: /src/Main.scala:2:18` and the words after the marks, as Scala 3 itself writes. */
  private val dottyPlace = """^-- (?:\[E\d+\] )?(.*?)\s*(Error|Warning): (\S+?\.(?:scala|sc|java)):(\d+):(\d+)\s*$""".r

  def scalac(root: Path, folder: Path, output: String): Vector[Diagnostic] =
    val lines = output.replaceAll("\u001b\\[[0-9;]*m", "").linesIterator.toVector
    def made(level: String, file: String, row: String, column: String, words: String) = Diagnostic(
      row.toInt,
      column.toInt,
      words.trim,
      "",
      None,
      "Scala compiler",
      level == "warn",
      Some(inside(root, folder.resolve(file.stripPrefix("./")).toString))
    )
    lines.zipWithIndex.collect {
      case (sbtPlace(level, file, row, column, words), _)   => made(level, file, row, column, words)
      case (dottyPlace(kind, level, file, row, column), at) =>
        val block =
          lines.drop(at + 1).takeWhile(next => next.trim.nonEmpty && !next.startsWith("--") && next.contains("|"))
            .map(next => next.substring(next.indexOf('|') + 1))
        val marks = block.indexWhere(_.trim.matches("\\^+"))
        val words = (if marks >= 0 then block.drop(marks + 1) else block).map(_.trim).takeWhile(_.nonEmpty)
          .filterNot(_.startsWith("longer explanation available"))
        made(
          if level == "Warning" then "warn" else "error",
          file,
          row,
          column,
          if words.isEmpty then kind else words.mkString(" ")
        )
      case (scalaPlace(level, file, row, column), at) =>
        val prefix = s"[$level]"
        val block = lines.drop(at + 1).takeWhile(next => next.startsWith(prefix) && !scalaPlace.matches(next))
          .map(_.stripPrefix(prefix).stripPrefix(" "))
        // The line of code stands right above the marks ^^^ under it, indented or not.
        val marks = block.indexWhere(_.trim.matches("\\^+"))
        val words = (if marks > 0 then block.take(marks - 1) else block).takeWhile(_.trim.nonEmpty)
        made(level, file, row, column, if words.isEmpty then "Compilation problem" else words.mkString(" "))
    }.distinct

  /** How a Scala project is compiled: scala-cli for a folder with project.scala or files that name their dependencies,
    * sbt for build.sbt. Compiling may download the dependencies the project names.
    */
  def scalaCommands(
    root: Path,
    locate: String => Option[String] = PlatformTools.program
  ): Vector[(String, Vector[String])] =
    val sbt = Files.isRegularFile(root.resolve("build.sbt"))
    val cli = Files.isRegularFile(root.resolve("project.scala")) || Try(
      scala.util.Using.resource(Files.walk(root, 3))(_.iterator.asScala.filter(path =>
        val name = path.toString
        (name.endsWith(".scala") || name.endsWith(".sc")) && !name.contains("/.") && Files.size(path) < 1_000_000 &&
        Files.readString(path).linesIterator.take(20).exists(_.startsWith("//> using"))
      ).take(1).nonEmpty)
    ).getOrElse(false)
    if sbt && locate("sbt").nonEmpty then Vector("sbt" -> Vector("sbt", "-batch", "-no-colors", "compile"))
    else if (cli || !sbt) && locate(ScalaHome.name).nonEmpty then
      Vector("Scala" -> Vector(ScalaHome.name, "compile", ".", "--suppress-outdated-dependency-warning"))
    else Vector.empty

  def eslint(root: Path, output: String): Vector[Diagnostic] =
    Try(JsonParser.parseString(output.substring(output.indexOf('[')))).toOption.toVector.flatMap(_.objects).flatMap {
      file =>
        val name = file.word("filePath").map(inside(root, _))
        file.items("messages").flatMap(_.objects).map(item =>
          Diagnostic(
            item.count("line").getOrElse(1),
            item.count("column").getOrElse(1),
            item.word("message").getOrElse(""),
            "",
            None,
            "ESLint " + item.word("ruleId").getOrElse(""),
            item.count("severity").contains(1),
            name
          )
        )
    }

  /** The commands that check a whole project. Only programs that lie in the project itself. */
  def commands(project: NodeProject): Vector[(String, Vector[String])] =
    val node = "node"
    val config = project.folder.resolve("tsconfig.json")
    val types = project.typescript.filter(_ => Files.isRegularFile(config)).flatMap(_ =>
      project.tool("typescript", "tsc").map { tsc =>
        val parts = Try(Files.readString(config)).getOrElse("").contains("\"references\"")
        "TypeScript" ->
          (Vector(node, tsc.toString) ++ (if parts then Vector("-b", "--noEmit") else Vector("--noEmit")) ++
            Vector("--pretty", "false"))
      }
    )
    val lint = Option.when(linted(project.folder))(project.tool("eslint", "eslint")).flatten.map(program =>
      "ESLint" -> Vector(node, program.toString, ".", "--format", "json")
    )
    types.toVector ++ lint
  def linted(folder: Path): Boolean =
    (Vector("js", "mjs", "cjs", "ts", "mts").map("eslint.config." + _) ++
      Vector(".eslintrc.json", ".eslintrc.js", ".eslintrc.cjs", ".eslintrc.yml")).exists(name =>
      Files.isRegularFile(folder.resolve(name))
    )

/** One test after a run. `line` counts from 1 and shows the place that failed, or the test itself. */
case class TestResult(
  file: Option[Path],
  name: String,
  state: TestState,
  millis: Long,
  message: String,
  line: Option[Int]
)
enum TestState:
  case Passed, Failed, Skipped

/** How the tests of a project are started and where their report lies. */
case class TestPlan(
  title: String,
  command: Vector[String],
  folder: Path,
  environment: Map[String, String],
  read: ToolRun.Result => Vector[TestResult],
  cover: Option[ToolRun.Result => Either[String, Map[Path, FileCoverage]]] = None
)

object Tests:
  private def report(): Path =
    val folder = Files.createTempDirectory("aivrelon-tests-")
    folder.toFile.deleteOnExit()
    folder
  private def take(folder: Path, name: String): String =
    val file = folder.resolve(name)
    val text = Try(Files.readString(file)).getOrElse("")
    Try(
      scala.util.Using.resource(Files.walk(folder))(_.iterator.asScala.toVector.reverse.foreach(Files.deleteIfExists))
    )
    text
  private def quoted(name: String): String = name.replaceAll("[.*+?^${}()|\\[\\]\\\\]", "\\\\$0")
  def plan(project: NodeProject, file: Option[Path], test: Option[String]): Either[String, TestPlan] =
    val folder = report()
    // The programs know files by their path inside of the project.
    val names = file.toVector.map(path =>
      Try(project.folder.relativize(path).toString.replace('\\', '/')).getOrElse(path.toString)
    )
    def lost(what: String) = Left(s"$what is not installed. Install the packages first")
    project.tests match
      case TestRunner.Vitest => project.tool("vitest", "vitest").fold(lost("Vitest"))(program =>
          Right(TestPlan(
            "Vitest",
            Vector("node", program.toString, "run") ++ names ++
              test.toVector.flatMap(name => Vector("-t", quoted(name))) ++
              Vector("--reporter=json", "--outputFile=" + folder.resolve("report.json"), "--includeTaskLocation"),
            project.folder,
            Map.empty,
            _ => jest(take(folder, "report.json"))
          ))
        )
      case TestRunner.Jest => project.tool("jest", "jest").fold(lost("Jest"))(program =>
          Right(TestPlan(
            "Jest",
            Vector("node", program.toString) ++ names.map(quoted) ++
              test.toVector.flatMap(name => Vector("-t", quoted(name))) ++
              Vector("--json", "--outputFile=" + folder.resolve("report.json"), "--testLocationInResults"),
            project.folder,
            Map("CI" -> "1"),
            _ => jest(take(folder, "report.json"))
          ))
        )
      case TestRunner.Angular => project.tool("@angular/cli", "ng").fold(lost("Angular"))(program =>
          // Newer versions run Vitest themselves, because only they can build the tests. Older ones use Karma, which has no such report.
          val vitest = project.packages.exists(_.name == "vitest")
          val more = if vitest then
            Vector("--reporters=json", "--output-file=" + folder.resolve("report.json")) ++
              file.toVector.map(path => "--include=**/" + path.getFileName) ++
              test.map(name => "--filter=" + quoted(name))
          else Vector.empty
          Right(TestPlan(
            "Angular",
            Vector("node", program.toString, "test", "--watch=false") ++ more,
            project.folder,
            Map("CI" -> "1", "NG_CLI_ANALYTICS" -> "false"),
            result =>
              jest(take(folder, "report.json")) match
                case Vector() => Vector(TestResult(
                    None,
                    "ng test",
                    if result.exit == 0 then TestState.Passed else TestState.Failed,
                    0,
                    result.all.takeRight(20000),
                    None
                  ))
                case found => found
          ))
        )
      case TestRunner.Node =>
        val reporter = folder.resolve("reporter.mjs")
        Files.writeString(reporter, nodeReporter)
        Right(TestPlan(
          "Node.js",
          Vector(
            "node",
            "--test",
            "--test-reporter=" + reporter.toUri.toASCIIString,
            "--test-reporter-destination=" + folder.resolve("report.jsonl")
          ) ++ test.toVector.flatMap(name => Vector("--test-name-pattern=" + quoted(name.split(" > ").last))) ++ names,
          project.folder,
          Map.empty,
          _ => node(take(folder, "report.jsonl"))
        ))

  /** Vitest writes the same report as Jest. */
  def jest(text: String): Vector[TestResult] = Try(
    JsonParser.parseString(text).getAsJsonObject
  ).toOption.toVector.flatMap(_.items("testResults")).flatMap(_.objects).flatMap { group =>
    val file = group.word("name").flatMap(name => Try(Path.of(name)).toOption)
    val tests = group.items("assertionResults").flatMap(_.objects).map { test =>
      val message =
        test.items("failureMessages").map(_.getAsString).mkString("\n\n").replaceAll("\u001b\\[[0-9;]*m", "")
      val state = test.word("status") match {
        case Some("passed") => TestState.Passed; case Some("failed") => TestState.Failed; case _ => TestState.Skipped
      }
      TestResult(
        file,
        (test.items("ancestorTitles").map(_.getAsString).filter(_.nonEmpty) :+
          test.word("title").getOrElse("")).mkString(" > "),
        state,
        test.word("duration").flatMap(_.toDoubleOption).fold(0L)(_.toLong),
        message,
        file.flatMap(failed(message, _)).orElse(test.child("location").flatMap(_.count("line")))
      )
    }
    // A file that cannot start has no tests, only a reason.
    if tests.isEmpty && group.word("status").contains("failed") then
      val message = group.word("message").getOrElse("").replaceAll("\u001b\\[[0-9;]*m", "")
      Vector(TestResult(
        file,
        "The file does not start",
        TestState.Failed,
        0,
        message,
        file.flatMap(failed(message, _))
      ))
    else tests
  }

  /** The first line of the test file in the trace of an error. */
  private def failed(message: String, file: Path): Option[Int] =
    (java.util.regex.Pattern.quote(file.getFileName.toString) + ":(\\d+):\\d+").r.findFirstMatchIn(
      message
    ).flatMap(_.group(1).toIntOption)
  private val nodeReporter =
    """import { fileURLToPath } from "node:url";
    |export default async function* (source) {
    |  const names = [];
    |  for await (const event of source) {
    |    const d = event.data;
    |    if (event.type === "test:start") { names.length = d.nesting; names[d.nesting] = d.name; }
    |    if (event.type !== "test:pass" && event.type !== "test:fail") continue;
    |    const error = d.details?.error;
    |    const cause = error?.cause ?? error;
    |    yield JSON.stringify({ kind: d.details?.type, name: [...names.slice(0, d.nesting), d.name], file: d.file?.startsWith("file:") ? fileURLToPath(d.file) : d.file, line: d.line,
    |      state: d.skip !== undefined || d.todo !== undefined ? "skipped" : event.type === "test:pass" ? "passed" : "failed", millis: d.details?.duration_ms ?? 0,
    |      part: error?.failureType === "subtestsFailed", message: error ? String(cause?.stack ?? cause?.message ?? cause) : "" }) + "\n";
    |  }
    |}
    |""".stripMargin
  def node(text: String): Vector[TestResult] = text.linesIterator.flatMap(line =>
    Try(JsonParser.parseString(line).getAsJsonObject).toOption
  ).filterNot(item => item.word("kind").contains("suite") || item.word("part").contains("true")).map { item =>
    val file = item.word("file").flatMap(name => Try(Path.of(name)).toOption)
    val message = item.word("message").getOrElse("")
    TestResult(
      file,
      item.items("name").map(_.getAsString).mkString(" > "),
      item.word("state") match {
        case Some("passed") => TestState.Passed; case Some("skipped") => TestState.Skipped; case _ => TestState.Failed
      },
      item.word("millis").flatMap(_.toDoubleOption).fold(0L)(_.toLong),
      message,
      file.flatMap(failed(message, _)).orElse(item.count("line"))
    )
  }.toVector

  /** Whether a file holds tests, by its name. */
  def file(name: String): Boolean = name.matches("(?i).*[._-](test|spec)\\.[cm]?[jt]sx?") ||
    name.matches("(.*/)?[^/]*Tests?\\.cs") || name.matches("(?i)(.*/)?([^/]*\\.)?tests?/.*\\.cs") ||
    name.matches("(?i)(.*/)?(__tests__|test|tests)/.*\\.[cm]?[jt]sx?")
