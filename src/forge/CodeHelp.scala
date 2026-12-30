package forge

import javafx.animation.PauseTransition
import javafx.application.Platform
import javafx.util.Duration
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.prefs.Preferences
import scala.collection.mutable

/** How to start the program that knows a language. `ask` is there when it comes with the project: such a program is
  * code of other people.
  */
case class HelpProgram(key: String, title: String, ask: Boolean, start: () => Either[String, CodeServer])

/** Remembers the projects whose own programs may run. */
final class ProjectTrust(prefs: Preferences):
  private def key(root: Path): String = java.util.HexFormat.of().formatHex(
    java.security.MessageDigest.getInstance("SHA-256").digest(root.toString.getBytes("UTF-8"))
  ).take(40)

  /** None until the user answers. */
  def answer(root: Path): Option[Boolean] =
    prefs.get(key(root), "") match { case "yes" => Some(true); case "no" => Some(false); case _ => None }
  def trusted(root: Path): Boolean = answer(root).contains(true)
  def set(root: Path, yes: Boolean): Unit =
    prefs.put(key(root), if yes then "yes" else "no")
    Problems.ignore("Settings are written again with the next change")(prefs.flush())

/** Keeps the language programs of the open project and speaks with them for the editor. */
final class CodeHelp(ide: CodeHelp.Ide, trust: ProjectTrust):
  private val servers = mutable.Map.empty[String, Either[String, CodeServer]]

  /** Files whose text the program has. */
  private val shown = mutable.Map.empty[Path, CodeServer]
  private var ticket = 0
  private def path: Option[Path] = ide.path
  private def program: Option[HelpProgram] = path.flatMap(ide.program)

  /** The program for the open file; None while it may not run. */
  private def server: Option[CodeServer] = program.flatMap { wanted =>
    if wanted.ask && !ide.root.exists(trust.trusted) then None
    else
      val before = servers.get(wanted.key)
      // One that ended by itself is not started again and again.
      val now = before.getOrElse {
        val made = wanted.start()
        servers(wanted.key) = made
        made.left.foreach(reason => ide.status(reason))
        made.foreach {
          case one: LanguageServer => one.changed = () => Platform.runLater(() => again.playFromStart()); case _ => ()
        }
        made
      }
      now.toOption.filter(_.alive)
  }
  def active: Boolean = server.nonEmpty

  /** What to ask the user about: the title of the program that waits for a yes. */
  def question: Option[String] =
    program.filter(_.ask).filter(_ => ide.root.exists(root => trust.answer(root).isEmpty)).map(_.title)
  private def ready(text: String): Option[(CodeServer, Path)] =
    for one <- server; file <- path yield
      if !shown.contains(file) || last(file) != text then
        one.show(file, text)
        shown(file) = one
        last(file) = text
      one -> file
  private val last = mutable.Map.empty[Path, String]

  private val again = PauseTransition(Duration.millis(350))
  again.setOnFinished(_ => look())
  def changed(): Unit =
    ticket += 1
    again.playFromStart()

  /** Asks for the problems of the open file. */
  private def look(): Unit =
    val text = ide.text
    ready(text).foreach { (one, file) =>
      val mine = ticket
      one.problems(file).thenAccept(found =>
        Platform.runLater(() => if mine == ticket && path.contains(file) && ide.text == text then ide.problems(found))
      )
    }
  def closed(file: Path): Unit =
    last.remove(file)
    shown.remove(file).foreach(_.hide(file))

  /** Another program changed files, or a package came. */
  def restart(): Unit =
    close()
    changed()
  def close(): Unit =
    ticket += 1
    again.stop()
    servers.values.foreach(_.foreach(_.close()))
    servers.clear()
    shown.clear()
    last.clear()

  private def spot(text: String, at: Int) = TextEdit.spot(text, at)
  private def later[T](answer: CompletableFuture[T])(done: T => Unit): Unit =
    answer.whenComplete((value, error) => Platform.runLater(() => if error == null then done(value)))
  def complete(text: String, at: Int)(done: Vector[ServerCompletion] => Unit): Boolean =
    val found = ready(text)
    found.foreach((one, file) => later(one.complete(file, spot(text, at)))(done))
    found.nonEmpty
  def extra(text: String, at: Int, item: ServerCompletion)(done: Vector[TextEdit] => Unit): Unit =
    ready(text).foreach((one, file) => later(one.extra(file, spot(text, at), item))(done))
  def definition(at: Int)(done: Vector[ServerPlace] => Unit): Boolean = asked(at)(_.definition(_, _))(done)
  def references(at: Int)(done: Vector[ServerPlace] => Unit): Boolean = asked(at)(_.references(_, _))(done)
  def describe(at: Int)(done: String => Unit): Boolean = asked(at)(_.describe(_, _))(done)
  def rename(at: Int, name: String)(done: Either[String, Map[Path, Vector[TextEdit]]] => Unit): Boolean =
    asked(at)(_.rename(_, _, name))(done)
  private def asked[T](at: Int)(ask: (CodeServer, Path, Spot) => CompletableFuture[T])(done: T => Unit): Boolean =
    val text = ide.text
    val found = ready(text)
    found.foreach((one, file) => later(ask(one, file, spot(text, at)))(done))
    found.nonEmpty
  def fixes(problem: ServerProblem)(done: Vector[ServerFix] => Unit): Boolean =
    val found = ready(ide.text)
    found.foreach((one, file) =>
      later(one.fixes(file, problem))(fixes =>
        done(fixes.filter(fix => fix.edits.keySet == Set(file) && !CodeHelp.hides(fix.title)))
      )
    )
    found.nonEmpty

  def refactors(from: Int, until: Int)(done: Vector[ServerFix] => Unit): Boolean =
    val text = ide.text
    val found = ready(text)
    found.foreach((one, file) =>
      later(one.refactors(file, spot(text, from), spot(text, until)))(fixes =>
        done(fixes.filter(fix => fix.edits.keySet.subsetOf(Set(file))))
      )
    )
    found.nonEmpty

  /** The edits of a chosen change. Only one of the open file is made. */
  def perform(fix: ServerFix)(done: Option[Vector[TextEdit]] => Unit): Unit =
    ready(ide.text).foreach((one, file) =>
      later(one.perform(fix, file))(edits => done(edits.get(file).filter(_ => edits.size == 1)))
    )
  def hints(line: Int)(done: Vector[(Spot, String)] => Unit): Boolean =
    val found = ready(ide.text)
    found.foreach((one, file) => later(one.hints(file, line, line + 1))(done))
    found.nonEmpty
  def callers(at: Int)(done: Vector[(String, ServerPlace)] => Unit): Boolean = asked(at)(_.callers(_, _))(done)
  def relatives(at: Int)(done: Vector[(String, ServerPlace)] => Unit): Boolean = asked(at)(_.relatives(_, _))(done)

  /** Imports for names the program does not know. Every answer has the name and what may bring it. */
  def missing(text: String, only: String => Boolean): Option[CompletableFuture[Vector[(String, Vector[ServerFix])]]] =
    ready(text).map { (one, file) =>
      one.problems(file).thenCompose { found =>
        val wanted = found.filter(item => CodeHelp.unknown(item.code.stripPrefix("CS"))).map(item =>
          text.substring(TextEdit.offset(text, item.from), TextEdit.offset(text, item.until)).takeWhile(char =>
            char.isLetterOrDigit || char == '_' || char == '$'
          ) -> item
        )
          .filter((name, _) => name.nonEmpty && only(name)).distinctBy(_._1).take(20)
        val answers = wanted.map((name, item) =>
          one.fixes(file, item).thenApply(fixes =>
            name -> fixes.filter(fix => CodeHelp.brings(fix.title) && fix.edits.keySet == Set(file)).distinctBy(_.title)
          )
        )
        CompletableFuture.allOf(answers*).thenApply(_ => answers.map(_.join()).filter(_._2.nonEmpty))
      }
    }
  def organize(removeOnly: Boolean)(done: Vector[TextEdit] => Unit): Boolean =
    val found = ready(ide.text)
    found.foreach((one, file) => later(one.organize(file, removeOnly))(done))
    found.nonEmpty

object CodeHelp:
  trait Ide:
    def root: Option[Path]

    /** The open file, when it lies on the disk. */
    def path: Option[Path]
    def text: String
    def program(file: Path): Option[HelpProgram]
    def problems(found: Vector[ServerProblem]): Unit
    def status(text: String): Unit

  /** A name that nothing brings: TypeScript and, without its letters, C#. */
  private val unknown = Set("2304", "2552", "2503", "18004", "2686", "0103", "0246", "0234", "1061")

  /** Such an answer of basedpyright mends nothing: it only tells the program to keep quiet. */
  private def hides(title: String): Boolean = title.contains("# pyright: ignore")
  private def brings(title: String): Boolean = title.matches("(?i)(add import|import |update import|using ).*")

  /** Short words for the list: the module instead of the whole sentence. */
  def choice(title: String): String = title.replaceAll(
    "^(?i)(?:add import from|import '[^']*' from|update import from)\\s*",
    ""
  ).replaceAll("^\"(.*)\"$", "$1")
