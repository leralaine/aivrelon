package forge

import java.nio.file.{Files, Path}
import scala.util.Try

/** The programs of a whole project, so that Run works whatever file is open. */
object FindMain:
  private val testPlace = """(?i)(^|/)(test|tests|__tests__|androidTest|jvmTest)/|[._](test|spec)\.\w+$|Tests?\.(java|kt|scala|swift)$""".r

  /** The files that start a program. Those of the language of the open file, when there are any. */
  def in(files: Vector[SourceFile], open: Option[Language], read: SourceFile => String = _.code): Vector[SourceFile] =
    val all = files.filter(file => testPlace.findFirstIn(file.name).isEmpty && starts(SourceFile(file.name, file.language, read(file)))).sortBy(file => (file.name.count(_ == '/'), file.name))
    val same = all.filter(file => open.contains(file.language))
    if same.nonEmpty then same else all

  private def starts(file: SourceFile): Boolean = file.language match
    // Almost every script runs, so only the usual names of a start count.
    case Language.JavaScript | Language.TypeScript => file.name.split('/').last.matches("(index|main|app|server)\\.[cm]?[jt]s") && EntryPoint.runnable(file)
    case _ => EntryPoint.runnable(file)
