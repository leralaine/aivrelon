package forge

import scala.util.{Failure, Success, Try}

/** Replace in the whole project, without the window: what would change, and writing it only where nothing changed
  * since.
  */
object Replacement:
  /** `before` is the text the places were counted in. */
  final case class Change(file: SourceFile, before: String, after: String, places: Int)
  final case class Plan(changes: Vector[Change], unread: Vector[String]):
    def places: Int = changes.map(_.places).sum

  /** `files` come with the text the editor holds, taken on the interface thread. The others are read from the disk. */
  def plan(
    open: Project,
    files: Vector[(SourceFile, Option[String])],
    query: String,
    replacement: String,
    matchCase: Boolean,
    structural: Boolean = false
  ): Plan =
    val exact = FindInFiles.replacer(query, replacement, matchCase)
    def replace(file: SourceFile, text: String): (String, Int) =
      if structural then
        Structural.replace(text, query, replacement, hash = LanguageSupport.of(file.language).lexing.hashComments)
      else exact(text)
    val results = files.map { (file, held) =>
      held.map(Success(_)).getOrElse(Try(open.peek(file))) match
        case Success(before) =>
          val (after, places) = replace(file, before)
          Right(Option.when(places > 0)(Change(file, before, after, places)))
        case Failure(_) => Left(file.name)
    }
    Plan(results.collect { case Right(Some(change)) => change }, results.collect { case Left(name) => name })

  /** Writes files the editor does not hold. Returns those that were left alone, with the reason. */
  def write(open: Project, changes: Vector[Change]): Vector[(SourceFile, String)] =
    changes.flatMap { change =>
      Try(open.rewrite(change.file, change.before, change.after)).failed.toOption
        .map(error => change.file -> Problems.text(error))
    }
