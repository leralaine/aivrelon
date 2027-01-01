package forge

import com.google.gson.{JsonElement, JsonParser}
import java.nio.file.{Files, Path}
import scala.util.Try
import CodeServer.{child, count, items, obj, objects, word}

/** Errors of Python before it runs, by two programs that aivrelon installs for itself: basedpyright knows the language
  * exactly (names, types, calls), Ruff knows the usual mistakes and mends many of them.
  */
object PythonHelp:
  /** Its own copy, so no program of a project is started to check that project. */
  val home: Path = Path.of(System.getProperty("user.home"), ".aivrelon", "python")

  private def inside(folder: Path, name: String): Path =
    if PlatformTools.windows then folder.resolve("Scripts").resolve(name + ".exe")
    else folder.resolve("bin").resolve(name)
  def tool(name: String, from: Path = home): Option[Path] = Some(inside(from, name)).filter(Files.isExecutable(_))
  def installed: Boolean = tool("ruff").nonEmpty && tool("basedpyright-langserver").nonEmpty

  /** One command after another, shown in the panel while they run. */
  def install: Vector[Vector[String]] = Vector(
    Vector(PythonHome.name, "-m", "venv", home.toString),
    Vector(inside(home, "python").toString, "-m", "pip", "install", "--upgrade", "ruff", "basedpyright")
  )

  /** The Python that runs the tests of a project: its `.venv`, else the Python of the computer when it has pytest, else
    * aivrelon's environment, which the Python pack sets up with pytest. Waits for Python: never on the window's thread.
    */
  def forTests(folder: Path, has: String => Boolean = python => pytestIn(python)): String =
    Some(PythonHome.inside(folder)).filter(Files.isExecutable(_)).map(_.toString).getOrElse {
      val mine = tool("python").filter(_ => tool("pytest").nonEmpty).map(_.toString)
      mine.filterNot(_ => has(PythonHome.name)).getOrElse(PythonHome.name)
    }

  private def pytestIn(python: String): Boolean =
    Try(ToolRun(Vector(python, "-c", "import pytest"), home.getParent, minutes = 1).result().exit == 0).getOrElse(false)

  /** Packages of the project are read from its `.venv`; its Python is run only for a project that is trusted. */
  private def interpreter(root: Path, trusted: Boolean): Option[String] =
    Some(PythonHome.inside(root)).filter(path => trusted && Files.isExecutable(path)).map(_.toString)

  def server(root: Path, trusted: Boolean): Option[HelpProgram] = tool("basedpyright-langserver").map { program =>
    HelpProgram(
      "python " + trusted,
      "basedpyright",
      false,
      () =>
        Try {
          val python = interpreter(root, trusted).fold(obj())(path => obj("pythonPath" -> path))
          val analysis = obj("typeCheckingMode" -> "standard", "diagnosticMode" -> "openFilesOnly")
          LanguageServer(
            Vector(program.toString, "--stdio"),
            root,
            _ => "python",
            settings = Map[String, JsonElement](
              "python" -> python,
              "basedpyright.analysis" -> analysis,
              "basedpyright" -> obj("analysis" -> analysis)
            )
          )
        }.toEither.left.map(error => "basedpyright did not start: " + Problems.text(error))
    )
  }

  private def configured(root: Path): Boolean =
    Vector("ruff.toml", ".ruff.toml").exists(name => Files.isRegularFile(root.resolve(name))) ||
      Try(Files.readString(root.resolve("pyproject.toml")).contains("[tool.ruff")).getOrElse(false)

  /** Without settings of the project: mistakes, not taste. FastAPI puts Depends(…) into the defaults on purpose. */
  private def rules(root: Path): Vector[String] =
    if configured(root) then Vector.empty else Vector("--select", "E4,E7,E9,F,B,ASYNC,SIM115", "--ignore", "B008")

  private def ruffCommand(root: Path, program: Path): Vector[String] =
    Vector(program.toString, "check", "--output-format", "json", "--no-cache") ++ rules(root)

  /** What Ruff says about the text in the editor, with the text as it would be mended. */
  def lint(root: Path, file: Path, text: String): Vector[Diagnostic] = tool("ruff").toVector.flatMap { program =>
    val result = ToolRun(
      ruffCommand(root, program) ++ Vector("--stdin-filename", file.toString, "-"),
      root,
      Some(text),
      minutes = 1
    ).result()
    ruff(root, result.output, Some(text)).map(_.copy(file = None))
  }

  /** `text` is the checked file when there is only one; then a mistake carries its mended text. */
  def ruff(root: Path, output: String, text: Option[String] = None): Vector[Diagnostic] =
    Try(JsonParser.parseString(output).objects).getOrElse(Vector.empty).map { item =>
      val at = item.child("location")
      val code = item.word("code").getOrElse("syntax")
      val fix = item.child("fix")
      val mended =
        for
          before <- text
          found <- fix
        yield TextEdit(
          before,
          found.items("edits").flatMap(_.objects).flatMap { edit =>
            def spot(name: String) = edit.child(name).map(place =>
              Spot(place.count("row").getOrElse(1) - 1, place.count("column").getOrElse(1) - 1)
            )
            for from <- spot("location"); until <- spot("end_location")
            yield forge.TextEdit(from, until, edit.word("content").getOrElse(""))
          }
        )
      val advice = fix.flatMap(_.word("message")).map(message =>
        message +
          (if fix.flatMap(_.word("applicability")).contains("safe") then ""
           else " (check the result: it may change what the code does)")
      )
      Diagnostic(
        at.flatMap(_.count("row")).getOrElse(1),
        at.flatMap(_.count("column")).getOrElse(1),
        item.word("message").getOrElse(""),
        advice.getOrElse(""),
        mended,
        "Ruff " + code,
        warning = !(code == "F821" || code.startsWith("E9") || code == "syntax"),
        item.word("filename").map(relative(root, _))
      )
    }

  private def relative(root: Path, file: String): String =
    Try {
      val real = Path.of(file).toRealPath()
      val base = root.toRealPath()
      if real.startsWith(base) then base.relativize(real).toString.replace('\\', '/') else file
    }.getOrElse(file)

  /** Errors only, and a coroutine that nobody waits for: the rest of what basedpyright says is taste. */
  def pyright(root: Path, output: String): Vector[Diagnostic] =
    Try(
      JsonParser.parseString(output.substring(output.indexOf('{'))).getAsJsonObject
    ).toOption.toVector.flatMap(_.items("generalDiagnostics")).flatMap(_.objects)
      .filter(item =>
        item.word("severity").contains("error") || item.word("rule").contains("reportUnusedCoroutine")
      ).map { item =>
        val at = item.child("range").flatMap(_.child("start"))
        Diagnostic(
          at.flatMap(_.count("line")).getOrElse(0) + 1,
          at.flatMap(_.count("character")).getOrElse(0) + 1,
          item.word("message").getOrElse("").linesIterator.nextOption().getOrElse(""),
          "",
          None,
          ("basedpyright " + item.word("rule").getOrElse("")).trim,
          warning = !item.word("severity").contains("error"),
          item.word("file").map(relative(root, _))
        )
      }

  /** Where both say the same, basedpyright speaks: it knows the whole project. */
  def merge(exact: Vector[Diagnostic], lint: Vector[Diagnostic]): Vector[Diagnostic] =
    val places = exact.map(found => (found.file, found.line)).toSet
    exact ++ lint.filterNot(found => repeats(found.source) && places((found.file, found.line)))
  def repeats(source: String): Boolean = source == "Ruff F821" || source.startsWith("Ruff E9") ||
    source == "Ruff syntax" || source == "Ruff invalid-syntax"

  /** The whole project, before a run or when asked. Never call it on the thread of the window. */
  def check(root: Path, trusted: Boolean): Vector[Diagnostic] =
    val exact = tool("basedpyright").toVector.flatMap { program =>
      val command = Vector(program.toString, "--outputjson") ++
        interpreter(root, trusted).toVector.flatMap(Vector("--pythonpath", _))
      pyright(root, ToolRun(command, root, minutes = 3).result().output)
    }
    val lint = tool("ruff").toVector.flatMap(program =>
      ruff(root, ToolRun(ruffCommand(root, program) :+ ".", root, minutes = 3).result().output)
    )
    merge(exact, lint)
