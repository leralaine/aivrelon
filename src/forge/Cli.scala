package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonObject}
import java.io.PrintStream
import java.nio.file.{Path, Paths}
import scala.util.Try

/** Questions about a project without the window, for scripts and agents. It only reads, and answers from what is on the
  * disk. Hidden files and what `.gitignore` leaves out are never shown.
  */
object Cli:
  val usage: String = """aivrelon --cli <folder> <command> [--json]
    |  files           files of the project
    |  search <text>   lines that have the text, in either case of letters
    |  symbols [name]  classes and methods of Java and Kotlin
    |  problems        what the analyzer and the specification checks find
    |  status          branch and changed files
    |  diff <file>     change of one file""".stripMargin

  /** Lines of one answer at most, so that a huge project does not flood whoever asks. */
  val most = 2000

  private case class Row(text: String, fields: Vector[(String, Any)])

  def main(args: Vector[String], out: PrintStream = System.out, errors: PrintStream = System.err): Int =
    val json = args.contains("--json")
    args.filterNot(_ == "--json") match
      case folder +: command +: rest =>
        Try(answer(Project.scan(Paths.get(folder).toAbsolutePath), command, rest)).fold(
          problem => { errors.println(Problems.text(problem)); 1 },
          {
            case None => errors.println(usage); 2
            case Some(rows) => print(rows, json, out, errors); 0
          })
      case _ => errors.println(usage); 2

  private def print(rows: Vector[Row], json: Boolean, out: PrintStream, errors: PrintStream): Unit =
    val shown = rows.take(most)
    if json then
      val answer = JsonObject()
      val list = JsonArray()
      shown.foreach { row =>
        val one = JsonObject()
        row.fields.foreach {
          case (name, number: Int) => one.addProperty(name, Integer.valueOf(number))
          case (name, flag: Boolean) => one.addProperty(name, java.lang.Boolean.valueOf(flag))
          case (name, other) => one.addProperty(name, other.toString)
        }
        list.add(one)
      }
      answer.add("results", list)
      answer.addProperty("truncated", java.lang.Boolean.valueOf(rows.size > most))
      out.println(GsonBuilder().disableHtmlEscaping().create().toJson(answer))
    else
      shown.foreach(row => out.println(row.text))
      if rows.size > most then errors.println(s"Only the first $most of ${rows.size} are shown.")

  private def answer(project: Project, command: String, rest: Vector[String]): Option[Vector[Row]] =
    def texts = project.files.iterator.flatMap(file => Try(file -> project.peek(file)).toOption)
    command -> rest match
      case ("files", Vector()) =>
        if project.truncated then System.err.println("The project has more files than are read.")
        Some(project.files.map(file => Row(file.name, Vector("file" -> file.name, "language" -> file.language.title))))
      case ("search", Vector(wanted)) if wanted.nonEmpty =>
        Some(FindInFiles.search(texts.map((file, text) => file.name -> text), wanted, false).map(hit =>
          Row(s"${hit.file}:${hit.line}:${hit.column}: ${hit.text}", Vector("file" -> hit.file, "line" -> hit.line, "column" -> hit.column, "text" -> hit.text))))
      case ("symbols", _) if rest.size <= 1 =>
        val wanted = rest.headOption.getOrElse("").toLowerCase
        val found = SymbolIndex().read(project.files.map(file => (file, None, project.paths.get(file))), project.peek)
        Some(found.filter(_.name.toLowerCase.contains(wanted)).map { symbol =>
          val line = symbol.line + 1
          Row(s"${symbol.file}:$line: ${symbol.label}", Vector("file" -> symbol.file, "line" -> line, "name" -> symbol.label, "class" -> symbol.isClass))
        })
      case ("problems", Vector()) =>
        val read = texts.toVector
        val wanted = Set(Language.Java, Language.Kotlin, Language.Python, Language.JavaScript, Language.TypeScript)
        val found = Analyzer.find(read.collect { case (file, text) if wanted(file.language) || OpenInView.isSettings(file.name) => Analyzer.Source(file.name, file.language, text) }) ++
          read.flatMap((file, text) => Specs.problems(file.name, text))
        Some(found.sortBy(one => (one.file.getOrElse(""), one.line, one.column)).map { one =>
          val file = one.file.getOrElse("")
          Row(s"$file:${one.line}:${one.column}: ${one.message}", Vector("file" -> file, "line" -> one.line, "column" -> one.column, "message" -> one.message, "warning" -> one.warning))
        })
      case ("status", Vector()) =>
        val state = repository(project.root).snapshot()
        Some(Row("branch " + state.branch, Vector("branch" -> state.branch)) +: state.changes.filterNot(change => hidden(change.path)).map(change =>
          Row(s"${change.code}${if change.staged then " staged" else ""}  ${change.path}", Vector("file" -> change.path, "code" -> change.code, "staged" -> change.staged))))
      case ("diff", Vector(file)) =>
        val vcs = repository(project.root)
        val changes = vcs.snapshot().changes.filter(change => change.path == file && !hidden(change.path))
        require(changes.nonEmpty, "No change in " + file)
        Some(changes.flatMap(vcs.diff(_).linesIterator).map(line => Row(line, Vector("line" -> line))))
      case _ => None

  private def hidden(path: String): Boolean = path.split('/').exists(_.startsWith("."))

  /** The repository of the folder. One that names programs to run is refused: nobody is here to be asked about it. */
  private def repository(folder: Path): VersionControl =
    val (root, kind) = VersionControl.locate(folder).getOrElse(throw IllegalArgumentException("No Git or Mercurial repository here"))
    require(VersionControl.ownPrograms(root, kind).isEmpty,
      "This repository names programs of its own, which its commands would start. Look at it in the window of aivrelon.")
    require(root == folder, "Name the top folder of the repository: " + root)
    VersionControl(root, kind)
