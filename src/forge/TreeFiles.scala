package forge

import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What the menu of the project tree does with files. Everything stays inside the project folder. */
object TreeFiles:
  private val jvm = Set("java", "kt", "scala")
  private val skipped = Set(".git", "node_modules", "target", "build", "out", "dist")

  def extension(name: String): String = if name.lastIndexOf('.') > 0 then name.substring(name.lastIndexOf('.') + 1).toLowerCase else ""
  private def stem(name: String): String = if name.lastIndexOf('.') > 0 then name.substring(0, name.lastIndexOf('.')) else name
  def slashed(path: Path): String = path.toString.replace('\\', '/')

  /** Why this cannot be the name of one file or folder. Names that begin with a dot are fine. */
  def badName(name: String): Option[String] =
    if name.isBlank || name == "." || name == ".." then Some("Write a name.")
    else if name.exists(char => char < ' ' || "/\\:*?\"<>|".contains(char)) then Some("A name cannot contain / \\ : * ? \" < > |")
    else if name.endsWith(".") || name.endsWith(" ") then Some("A name cannot end with a dot or a space.")
    else None

  /** The folder itself or something in it, also when it does not exist yet. Links that lead out do not count. */
  private def inside(root: Path, path: Path): Boolean =
    val existing = Iterator.iterate(path)(_.getParent).takeWhile(_ != null).find(Files.exists(_, LinkOption.NOFOLLOW_LINKS))
    path.normalize() == path && path.startsWith(root) && existing.exists(at => Try(at.toRealPath().startsWith(root.toRealPath())).getOrElse(false))

  private def attempt[A](what: String)(work: => A): Either[String, A] =
    Try(work).toEither.left.map(error => what + ": " + error.getMessage)

  private def target(root: Path, folder: Path, name: String): Either[String, Path] =
    val parts = name.trim.split("/", -1).toVector
    parts.flatMap(badName).headOption.toLeft(parts.foldLeft(folder)(_.resolve(_))).flatMap { path =>
      if !inside(root, path) then Left("This folder is outside the project.")
      else if Files.exists(path, LinkOption.NOFOLLOW_LINKS) then Left(s"\"$name\" exists already.")
      else Right(path)
    }

  /** `name` may name folders too, like web/index.html. */
  def createFile(root: Path, folder: Path, name: String, text: String = ""): Either[String, Path] =
    target(root, folder, name).flatMap(path => attempt("The file cannot be created") {
      Files.createDirectories(path.getParent)
      Files.writeString(path, text, StandardOpenOption.CREATE_NEW)
      path
    })

  def createFolder(root: Path, folder: Path, name: String): Either[String, Path] =
    target(root, folder, name).flatMap(path => attempt("The folder cannot be created")(Files.createDirectories(path)))

  /** Renames or moves. Nothing is ever written over. */
  def move(root: Path, from: Path, to: Path): Either[String, Path] =
    if from == root then Left("The project folder itself stays where it is.")
    else if from == to then Right(to)
    else if !inside(root, from.getParent) || !inside(root, to.getParent) then Left("This folder is outside the project.")
    else if to.startsWith(from) then Left("A folder cannot be moved into itself.")
    // On Mac and Windows a.txt and A.txt are one file, and changing the letters is a rename.
    else if Files.exists(to, LinkOption.NOFOLLOW_LINKS) && !Try(Files.isSameFile(from, to)).getOrElse(false) then Left(s"\"${to.getFileName}\" exists already.")
    else attempt("It cannot be moved") {
      Files.createDirectories(to.getParent)
      Files.move(from, to)
      to
    }

  /** A name that is free in this folder: Main.java, Main copy.java, Main copy 2.java. */
  def freeName(folder: Path, name: String, isFolder: Boolean): String =
    val (base, end) = if isFolder || name.lastIndexOf('.') <= 0 then (name, "") else (stem(name), name.substring(name.lastIndexOf('.')))
    (Iterator(name, s"$base copy$end") ++ Iterator.from(2).map(n => s"$base copy $n$end"))
      .find(candidate => !Files.exists(folder.resolve(candidate), LinkOption.NOFOLLOW_LINKS)).get

  def copy(root: Path, from: Path, into: Path, name: String): Either[String, Path] =
    target(root, into, name).flatMap { to =>
      if to.startsWith(from) then Left("A folder cannot be copied into itself.")
      else attempt("It cannot be copied") {
        Files.walkFileTree(from, new SimpleFileVisitor[Path]:
          override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
            Files.createDirectory(to.resolve(from.relativize(dir)))
            FileVisitResult.CONTINUE
          override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult =
            Files.copy(file, to.resolve(from.relativize(file)), LinkOption.NOFOLLOW_LINKS)
            FileVisitResult.CONTINUE
        )
        to
      }
    }

  /** Removes for good. A link is removed, never what it leads to. */
  def erase(path: Path): Unit =
    Files.walkFileTree(path, new SimpleFileVisitor[Path]:
      override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult =
        Files.delete(file)
        FileVisitResult.CONTINUE
      override def postVisitDirectory(dir: Path, error: java.io.IOException): FileVisitResult =
        Files.delete(dir)
        FileVisitResult.CONTINUE
    )

  /** True when the file is now in the Trash of the computer. */
  def trash(path: Path): Boolean = Try {
    import java.awt.Desktop
    if Desktop.isDesktopSupported && Desktop.getDesktop.isSupported(Desktop.Action.MOVE_TO_TRASH) then Desktop.getDesktop.moveToTrash(path.toFile)
    else new ProcessBuilder("gio", "trash", path.toString).start().waitFor() == 0
  }.getOrElse(false)

  private val packageLine = """(?m)^[ \t]*package[ \t]+([\w.]+)""".r
  private def declaredPackage(file: Path): Option[String] =
    Try(Files.readString(file)).toOption.flatMap(packageLine.findFirstMatchIn(_)).map(_.group(1))

  /** The folder where packages begin, for this folder or file. */
  def sourceRoot(root: Path, path: Path): Path =
    val parts = root.relativize(path).iterator.asScala.map(_.toString).toVector
    def under(count: Int) = parts.take(count).foldLeft(root)(_.resolve(_))
    // src/main/java and its relatives, the usual layout of Maven and Gradle.
    val usual = parts.indices.collectFirst { case i if i + 2 < parts.size && parts(i) == "src" && Set("java", "kotlin", "scala", "resources", "groovy")(parts(i + 2)) => under(i + 3) }
    usual.orElse {
      // Otherwise the files nearby tell: their package line matches the end of their folder.
      Iterator.iterate(if Files.isDirectory(path) then path else path.getParent)(_.getParent)
        .takeWhile(folder => folder != null && folder.startsWith(root))
        .flatMap(folder => Project.list(folder).collect { case (file, false) if jvm(extension(file.getFileName.toString)) => file })
        .flatMap(file => declaredPackage(file).flatMap { name =>
          val folders = name.split('.').toVector
          val at = root.relativize(file.getParent).iterator.asScala.map(_.toString).toVector.filter(_.nonEmpty)
          Option.when(at.endsWith(folders))(at.dropRight(folders.size).foldLeft(root)(_.resolve(_)))
        }).nextOption()
    }.getOrElse(if parts.headOption.contains("src") then root.resolve("src") else root)

  /** The path as the program sees it on the class path, like com/example/Main.java. */
  def classPath(root: Path, path: Path): String = slashed(sourceRoot(root, path).relativize(path))

  /** The package of a folder, like com.example. Empty at the top. */
  def packageOf(root: Path, folder: Path): String =
    val from = sourceRoot(root, folder)
    if folder == from || !folder.startsWith(from) then "" else slashed(from.relativize(folder)).replace('/', '.')

  private def joined(pack: String, name: String) = if pack.isEmpty then name else pack + "." + name

  /** The full name that code uses, like com.example.Main. None when the file has no such name. */
  def qualifiedName(root: Path, path: Path): Option[String] =
    val name = path.getFileName.toString
    if Files.isDirectory(path) then Some(packageOf(root, path)).filter(_.nonEmpty)
    else extension(name) match
      case kind if jvm(kind) || kind == "cs" => Some(joined(declaredPackage(path).getOrElse(packageOf(root, path.getParent)), stem(name)))
      case "py" =>
        val parts = root.relativize(path).iterator.asScala.map(_.toString).toVector.dropWhile(_ == "src")
        Some((parts.init :+ stem(name)).filter(_ != "__init__").mkString(".")).filter(_.nonEmpty)
      case _ => None

  /** New kinds of types the menu offers. Name → the start of the declaration. */
  def kinds(extension: String): Vector[(String, String => String)] = extension match
    case "java" => Vector("Class" -> (n => s"public class $n {\n}\n"), "Interface" -> (n => s"public interface $n {\n}\n"), "Record" -> (n => s"public record $n() {\n}\n"), "Enum" -> (n => s"public enum $n {\n}\n"), "Annotation" -> (n => s"public @interface $n {\n}\n"))
    case "kt" => Vector("Class" -> (n => s"class $n {\n}\n"), "Data class" -> (n => s"data class $n(val id: Int)\n"), "Interface" -> (n => s"interface $n {\n}\n"), "Object" -> (n => s"object $n {\n}\n"), "Enum" -> (n => s"enum class $n {\n}\n"), "File" -> (_ => ""))
    case "scala" => Vector("Class" -> (n => s"class $n\n"), "Case class" -> (n => s"case class $n()\n"), "Object" -> (n => s"object $n\n"), "Trait" -> (n => s"trait $n\n"), "Enum" -> (n => s"enum $n:\n  case First\n"))
    case "cs" => Vector("Class" -> (n => s"public class $n\n{\n}\n"), "Interface" -> (n => s"public interface $n\n{\n}\n"), "Record" -> (n => s"public record $n();\n"), "Enum" -> (n => s"public enum $n\n{\n}\n"))
    case _ => Vector.empty

  /** Makes Name.java and its relatives with the right package. `name` may begin with more packages: web.UserController. */
  def createType(root: Path, folder: Path, extension: String, kind: String, name: String): Either[String, Path] =
    val pieces = name.trim.stripSuffix("." + extension).split("\\.", -1).toVector
    if !pieces.forall(TextTools.isName) then Left(s"\"$name\" cannot be a name.")
    else
      val into = pieces.init.foldLeft(folder)(_.resolve(_))
      val pack = joined(packageOf(root, folder), pieces.init.mkString(".")).stripSuffix(".")
      val header = if pack.isEmpty then "" else extension match
        case "java" => s"package $pack;\n\n"
        case "cs" => s"namespace $pack;\n\n"
        case _ => s"package $pack\n\n"
      val body = kinds(extension).find(_._1 == kind).fold("")(_._2(pieces.last))
      createFile(root, into, pieces.last + "." + extension, header + body)

  /** A change of one other file that goes with a rename or a move. */
  final case class Change(file: Path, text: String)

  private def sources(root: Path): Vector[Path] =
    val found = Vector.newBuilder[Path]
    Files.walkFileTree(root, new SimpleFileVisitor[Path]:
      override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
        if dir != root && skipped(dir.getFileName.toString) then FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE
      override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult =
        if attrs.isRegularFile && attrs.size <= 1024 * 1024 && jvm(extension(file.getFileName.toString)) then found += file
        FileVisitResult.CONTINUE
      override def visitFileFailed(file: Path, error: java.io.IOException): FileVisitResult = FileVisitResult.CONTINUE
    )
    found.result()

  private def word(text: String) = "(?<![\\p{L}\\p{N}_$])" + java.util.regex.Pattern.quote(text) + "(?![\\p{L}\\p{N}_$])"
  /** `com.example.Old` as a whole, not the end of `my.com.example.Old`. */
  private def full(name: String) = "(?<![\\p{L}\\p{N}_$.])" + java.util.regex.Pattern.quote(name) + "(?![\\p{L}\\p{N}_$])"
  private def replaced(text: String, pattern: String, to: String) = text.replaceAll(pattern, java.util.regex.Matcher.quoteReplacement(to))

  /** What else must change in Java, Kotlin and Scala when `from` becomes `to`. Read before the move, written after it:
    * the files of the result already have their new places.
    */
  def references(root: Path, from: Path, to: Path): Vector[Change] =
    def moved(path: Path) = if path.startsWith(from) then to.resolve(from.relativize(path)).normalize() else path
    Try {
      if Files.isDirectory(from) then folderReferences(root, from, to, moved) else fileReferences(root, from, to, moved)
    }.getOrElse(Vector.empty)

  private def folderReferences(root: Path, from: Path, to: Path, moved: Path => Path): Vector[Change] =
    val source = sourceRoot(root, from)
    if !sources(from).nonEmpty || from == source || !to.startsWith(source) then Vector.empty
    else
      val (before, after) = (packageOf(root, from), slashed(source.relativize(to)).replace('/', '.'))
      sources(root).flatMap { file =>
        val text = Files.readString(file)
        val result = replaced(text, full(before), after)
        Option.when(result != text)(Change(moved(file), result))
      }

  private def fileReferences(root: Path, from: Path, to: Path, moved: Path => Path): Vector[Change] =
    val kind = extension(from.getFileName.toString)
    if !jvm(kind) || extension(to.getFileName.toString) != kind then Vector.empty
    else
      val (oldName, newName) = (stem(from.getFileName.toString), stem(to.getFileName.toString))
      val oldPack = declaredPackage(from).getOrElse("")
      // The package follows the folder only when it matched the folder before.
      val follows = from.getParent != to.getParent && oldPack == packageOf(root, from.getParent) && to.startsWith(sourceRoot(root, from))
      val newPack = if follows then slashed(sourceRoot(root, from).relativize(to.getParent)).replace('/', '.') else oldPack
      val declares = s"(?<![\\p{L}\\p{N}_$$])(?:class|interface|record|enum|object|trait|@interface)\\s+${word(oldName)}".r
      sources(root).flatMap { file =>
        val text = Files.readString(file)
        val result =
          if file == from then
            var own = if oldName != newName && declares.findFirstIn(text).nonEmpty then replaced(text, word(oldName), newName) else text
            if newPack != oldPack then
              own =
                if oldPack.isEmpty then s"package $newPack${if kind == "java" then ";" else ""}\n\n" + own
                else if newPack.isEmpty then own.replaceFirst("(?m)^[ \\t]*package[ \\t]+[\\w.]+[ \\t]*;?[ \\t]*\\r?\\n(\\r?\\n)?", "")
                else own.replaceFirst("(?m)^([ \\t]*package[ \\t]+)" + java.util.regex.Pattern.quote(oldPack), "$1" + newPack)
            own
          else
            val pack = declaredPackage(file).getOrElse("")
            val imported = oldPack.nonEmpty && full(joined(oldPack, oldName)).r.findFirstIn(text).nonEmpty
            val star = oldPack.nonEmpty && text.contains(s"import $oldPack.*")
            // Another class of the same name, imported from somewhere else, is left alone.
            val another = !imported && s"(?m)^[ \\t]*import[ \\t]+[\\w.]+\\.${java.util.regex.Pattern.quote(oldName)}[ \\t]*;?[ \\t]*$$".r.findFirstIn(text).nonEmpty
            val uses = !another && (imported || star || pack == oldPack) && word(oldName).r.findFirstIn(text).nonEmpty
            if !uses then text
            else
              var changed = if imported then replaced(text, full(joined(oldPack, oldName)), joined(newPack, newName)) else text
              if oldName != newName then changed = replaced(changed, word(oldName), newName)
              // It saw the class without an import before, or through a star, and no longer does.
              if newPack != oldPack && !imported && pack != newPack && newPack.nonEmpty then
                val line = s"import $newPack.$newName${if extension(file.getFileName.toString) == "java" then ";" else ""}\n"
                changed = "(?m)^[ \\t]*(import|package)[ \\t].*\\n".r.findAllMatchIn(changed).toVector.lastOption
                  .fold(line + changed)(last => changed.substring(0, last.end) + (if last.group(1) == "package" then "\n" else "") + line + changed.substring(last.end))
              changed
        Option.when(result != text)(Change(moved(file), result))
      }

  /** Shows the file in Finder or Explorer. */
  def reveal(path: Path): Unit =
    val command =
      if PlatformTools.mac then Vector("open", "-R", path.toString)
      else if PlatformTools.windows then Vector("explorer.exe", "/select,", path.toString)
      else Vector("xdg-open", (if Files.isDirectory(path) then path else path.getParent).toString)
    new ProcessBuilder(command.asJava).start()
    ()

  def terminal(folder: Path): Unit =
    val command =
      if PlatformTools.mac then Vector("open", "-a", "Terminal", folder.toString)
      else if PlatformTools.windows then Vector("cmd", "/c", "start", "cmd")
      else Vector("x-terminal-emulator")
    new ProcessBuilder(command.asJava).directory(folder.toFile).start()
    ()
