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
            case Some(found) => print(found, json, out, errors); 0
          })
      case _ => errors.println(usage); 2

  /** `partial` says that not the whole project was read, so there may be more than these rows. */
  private case class Found(rows: Vector[Row], partial: Boolean = false)

  private def print(found: Found, json: Boolean, out: PrintStream, errors: PrintStream): Unit =
    val rows = found.rows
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
      answer.addProperty("truncated", java.lang.Boolean.valueOf(rows.size > most || found.partial))
      out.println(GsonBuilder().disableHtmlEscaping().create().toJson(answer))
    else
      shown.foreach(row => out.println(row.text))
      if rows.size > most then errors.println(s"Only the first $most are shown.")
      if found.partial then errors.println("Not all files of the project were read, so the answer may be incomplete.")

  private def answer(project: Project, command: String, rest: Vector[String]): Option[Found] =
    // A file that is too large or cannot be read is left out, and the answer says that it is not whole.
    var unread = false
    def texts = project.files.iterator.flatMap(file => Try(file -> project.peek(file)).fold(_ => { unread = true; None }, Some(_)))
    command -> rest match
      case ("files", Vector()) =>
        // Pictures and files of unknown kinds are files of the project too.
        val all = project.files.map(file => file.name -> file.language.title) ++
          project.others.filterNot(_.split('/').exists(_.startsWith("."))).map(_ -> "")
        Some(Found(all.sortBy(_._1).map((name, language) => Row(name, Vector("file" -> name, "language" -> language))), project.truncated))
      case ("search", Vector(wanted)) if wanted.nonEmpty =>
        // One hit more than is shown tells whether something was left out.
        Some(Found(FindInFiles.search(texts.map((file, text) => file.name -> text), wanted, false, most + 1).map(hit =>
          Row(s"${hit.file}:${hit.line}:${hit.column}: ${hit.text}", Vector("file" -> hit.file, "line" -> hit.line, "column" -> hit.column, "text" -> hit.text))), project.truncated || unread))
      case ("symbols", _) if rest.size <= 1 =>
        val wanted = rest.headOption.getOrElse("").toLowerCase
        // A class named in a note is not a class of the project.
        val sources = project.files.filter(file => file.language == Language.Java || file.language == Language.Kotlin)
        val found = SymbolIndex(Int.MaxValue).read(sources.map(file => (file, None, project.paths.get(file))), project.peek)
        Some(Found(found.filter(_.name.toLowerCase.contains(wanted)).map { symbol =>
          val line = symbol.line + 1
          Row(s"${symbol.file}:$line: ${symbol.label}", Vector("file" -> symbol.file, "line" -> line, "name" -> symbol.label, "class" -> symbol.isClass))
        }, project.truncated || sources.exists(file => Try(project.peek(file)).isFailure)))
      case ("problems", Vector()) =>
        val read = texts.toVector
        val wanted = Set(Language.Java, Language.Kotlin, Language.Python, Language.JavaScript, Language.TypeScript)
        val found = Analyzer.find(read.collect { case (file, text) if wanted(file.language) || OpenInView.isSettings(file.name) => Analyzer.Source(file.name, file.language, text) }) ++
          read.flatMap((file, text) => Specs.problems(file.name, text))
        Some(Found(found.sortBy(one => (one.file.getOrElse(""), one.line, one.column)).map { one =>
          val file = one.file.getOrElse("")
          Row(s"$file:${one.line}:${one.column}: ${one.message}", Vector("file" -> file, "line" -> one.line, "column" -> one.column, "message" -> one.message, "warning" -> one.warning))
        }, project.truncated || unread))
      case ("status", Vector()) =>
        val state = repository(project.root).snapshot()
        Some(Found(Row("branch " + state.branch, Vector("branch" -> state.branch)) +: state.changes.filterNot(change => hidden(project.root, change.path)).map(change =>
          Row(s"${change.code}${if change.staged then " staged" else ""}  ${change.path}", Vector("file" -> change.path, "code" -> change.code, "staged" -> change.staged)))))
      case ("diff", Vector(file)) =>
        val vcs = repository(project.root)
        val changes = vcs.snapshot().changes.filter(change => change.path == file && !hidden(project.root, change.path))
        require(changes.nonEmpty, "No change in " + file)
        Some(Found(changes.flatMap(vcs.diff(_).linesIterator).map(line => Row(line, Vector("line" -> line)))))
      case _ => None

  /** Git still follows a file that was added before a rule left it out, so the rules are asked here too. */
  private def hidden(root: Path, path: String): Boolean = path.split('/').exists(_.startsWith(".")) || Ignore.leftOut(root, path)

  /** The repository of the folder. One that names programs to run is refused: nobody is here to be asked about it. */
  private def repository(folder: Path): VersionControl =
    val (root, kind) = VersionControl.locate(folder).getOrElse(throw IllegalArgumentException("No Git or Mercurial repository here"))
    require(VersionControl.ownPrograms(root, kind).isEmpty,
      "This repository names programs of its own, which its commands would start. Look at it in the window of aivrelon.")
    require(root == folder, "Name the top folder of the repository: " + root)
    VersionControl(root, kind)
