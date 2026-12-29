package forge

import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What the menu of the project tree does with files. Everything stays inside the project folder. */
object TreeFiles:
  private val jvm = Set("java", "kt", "scala")
  private val reserved = "(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?"

  def extension(name: String): String =
    if name.lastIndexOf('.') > 0 then name.substring(name.lastIndexOf('.') + 1).toLowerCase else ""
  private def stem(name: String): String =
    if name.lastIndexOf('.') > 0 then name.substring(0, name.lastIndexOf('.')) else name
  def slashed(path: Path): String = path.toString.replace('\\', '/')

  /** Why this cannot be the name of one file or folder. Names that begin with a dot are fine. */
  def badName(name: String): Option[String] =
    if name.isBlank || name == "." || name == ".." then Some("Write a name.")
    else if name.exists(char => char < ' ' || "/\\:*?\"<>|".contains(char)) then
      Some("A name cannot contain / \\ : * ? \" < > |")
    else if name.matches(reserved) then Some(s"Windows keeps the name \"$name\" for itself.")
    else if name.endsWith(".") || name.endsWith(" ") then Some("A name cannot end with a dot or a space.")
    else None

  /** The folder itself or something in it, also when it does not exist yet. Links that lead out do not count. */
  private def inside(root: Path, path: Path): Boolean =
    val existing =
      Iterator.iterate(path)(_.getParent).takeWhile(_ != null).find(Files.exists(_, LinkOption.NOFOLLOW_LINKS))
    path.normalize() == path && path.startsWith(root) &&
    existing.exists(at => Try(at.toRealPath().startsWith(root.toRealPath())).getOrElse(false))

  /** What stands in a folder of the project, and not behind a link that leads out of it. */
  def within(root: Path, path: Path): Boolean = path != root && inside(root, path.getParent)

  /** A junction of Windows: Java takes it for a usual folder, but what is in it belongs to another place. */
  def leadsAway(folder: Path, attrs: BasicFileAttributes): Boolean =
    attrs.isSymbolicLink || attrs.isOther && Try(folder.toRealPath() !=
      folder.getParent.toRealPath().resolve(folder.getFileName)).getOrElse(true)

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
    target(root, folder, name).flatMap(path =>
      attempt("The file cannot be created") {
        Files.createDirectories(path.getParent)
        Files.writeString(path, text, StandardOpenOption.CREATE_NEW)
        path
      }
    )

  def createFolder(root: Path, folder: Path, name: String): Either[String, Path] =
    target(root, folder, name).flatMap(path => attempt("The folder cannot be created")(Files.createDirectories(path)))

  /** Renames or moves. Nothing is ever written over. */
  def move(root: Path, from: Path, to: Path): Either[String, Path] =
    if from == root then Left("The project folder itself stays where it is.")
    // As text: for Windows a.txt and A.txt are equal paths.
    else if from.toString == to.toString then Right(to)
    else if !inside(root, from.getParent) || !inside(root, to.getParent) then
      Left("This folder is outside the project.")
    else if to.startsWith(from) && !letters(from, to) then Left("A folder cannot be moved into itself.")
    else if letters(from, to) then
      attempt("It cannot be renamed") {
        // Java does nothing when both names are one file, so it goes through another name.
        val between = Iterator.from(1).map(n => from.resolveSibling(s".aivrelon-rename-$n")).find(!Files.exists(
          _,
          LinkOption.NOFOLLOW_LINKS
        )).get
        Files.move(from, between)
        try Files.move(between, to)
        catch
          case error: Exception =>
            Files.move(between, from)
            throw error
        to
      }
    else if Files.exists(to, LinkOption.NOFOLLOW_LINKS) then Left(s"\"${to.getFileName}\" exists already.")
    else
      attempt("It cannot be moved") {
        Files.createDirectories(to.getParent)
        Files.move(from, to)
        to
      }

  /** On Mac and Windows a.txt and A.txt are one file, and changing the letters is a rename. */
  private def letters(from: Path, to: Path): Boolean =
    from.getParent == to.getParent && from.getFileName.toString.equalsIgnoreCase(to.getFileName.toString) &&
      Try(Files.isSameFile(from, to)).getOrElse(false)

  /** A name that is free in this folder: Main.java, Main copy.java, Main copy 2.java. */
  def freeName(folder: Path, name: String, isFolder: Boolean): String =
    val (base, end) =
      if isFolder || name.lastIndexOf('.') <= 0 then (name, "") else (stem(name), name.substring(name.lastIndexOf('.')))
    (Iterator(name, s"$base copy$end") ++ Iterator.from(2).map(n => s"$base copy $n$end"))
      .find(candidate => !Files.exists(folder.resolve(candidate), LinkOption.NOFOLLOW_LINKS)).get

  def copy(root: Path, from: Path, into: Path, name: String): Either[String, Path] =
    target(root, into, name).flatMap { to =>
      if to.startsWith(from) then Left("A folder cannot be copied into itself.")
      else
        attempt("It cannot be copied") {
          // The name is taken here, not checked before: if another program made it meanwhile, the copy fails and nothing is removed.
          if Files.isDirectory(from, LinkOption.NOFOLLOW_LINKS) then
            Files.createDirectory(to)
            // Only what this copy has made is removed after a failure.
            try
              Files.walkFileTree(
                from,
                new SimpleFileVisitor[Path]:
                  override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                    if leadsAway(dir, attrs) then
                      throw java.io.IOException(s"${dir.getFileName} is a link to another folder.")
                    if dir != from then Files.createDirectory(to.resolve(from.relativize(dir)))
                    FileVisitResult.CONTINUE
                  override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult =
                    Files.copy(file, to.resolve(from.relativize(file)), LinkOption.NOFOLLOW_LINKS)
                    FileVisitResult.CONTINUE
              )
            catch
              case error: Exception =>
                // Half of a folder looks like a whole one.
                Problems.ignore("What was half copied is removed when it can be")(erase(to))
                throw error
          else Files.copy(from, to, LinkOption.NOFOLLOW_LINKS)
          to
        }
    }

  /** Removes for good. A link is removed, never what it leads to. */
  def erase(path: Path): Unit =
    Files.walkFileTree(
      path,
      new SimpleFileVisitor[Path]:
        override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
          if leadsAway(dir, attrs) then
            Files.delete(dir)
            FileVisitResult.SKIP_SUBTREE
          else FileVisitResult.CONTINUE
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
    if Desktop.isDesktopSupported && Desktop.getDesktop.isSupported(Desktop.Action.MOVE_TO_TRASH) then
      Desktop.getDesktop.moveToTrash(path.toFile)
    else new ProcessBuilder("gio", "trash", path.toString).start().waitFor() == 0
  }.getOrElse(false)

  private def declaredPackage(file: Path): Option[String] = MoveCode.packageOf(file)

  /** The folder where packages begin, for this folder or file. */
  def sourceRoot(root: Path, path: Path): Path =
    val parts = root.relativize(path).iterator.asScala.map(_.toString).toVector
    def under(count: Int) = parts.take(count).foldLeft(root)(_.resolve(_))
    // src/main/java and its relatives, the usual layout of Maven and Gradle.
    val usual = parts.indices.collectFirst {
      case i
          if i + 2 < parts.size && parts(i) == "src" &&
            Set("java", "kotlin", "scala", "resources", "groovy")(parts(i + 2)) => under(i + 3)
    }
    usual.orElse {
      // Otherwise the files nearby tell: their package line matches the end of their folder.
      Iterator.iterate(if Files.isDirectory(path) then path else path.getParent)(_.getParent)
        .takeWhile(folder => folder != null && folder.startsWith(root))
        .flatMap(folder =>
          Project.list(folder).collect { case (file, false) if jvm(extension(file.getFileName.toString)) => file }
        )
        .flatMap(file =>
          declaredPackage(file).flatMap { name =>
            val folders = name.split('.').toVector
            val at = root.relativize(file.getParent).iterator.asScala.map(_.toString).toVector.filter(_.nonEmpty)
            Option.when(at.endsWith(folders))(at.dropRight(folders.size).foldLeft(root)(_.resolve(_)))
          }
        ).nextOption()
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
    else
      `extension`(name) match
        case kind if jvm(kind) || kind == "cs" =>
          Some(joined(declaredPackage(path).getOrElse(packageOf(root, path.getParent)), stem(name)))
        case "py" =>
          val parts = root.relativize(path).iterator.asScala.map(_.toString).toVector.dropWhile(_ == "src")
          Some((parts.init :+ stem(name)).filter(_ != "__init__").mkString(".")).filter(_.nonEmpty)
        case _ => None

  /** New kinds of types the menu offers. Name → the start of the declaration. */
  def kinds(extension: String): Vector[(String, String => String)] = extension match
    case "java" => Vector(
        "Class" -> (n => s"public class $n {\n}\n"),
        "Interface" -> (n => s"public interface $n {\n}\n"),
        "Record" -> (n => s"public record $n() {\n}\n"),
        "Enum" -> (n => s"public enum $n {\n}\n"),
        "Annotation" -> (n => s"public @interface $n {\n}\n")
      )
    case "kt" => Vector(
        "Class" -> (n => s"class $n {\n}\n"),
        "Data class" -> (n => s"data class $n(val id: Int)\n"),
        "Interface" -> (n => s"interface $n {\n}\n"),
        "Object" -> (n => s"object $n {\n}\n"),
        "Enum" -> (n => s"enum class $n {\n}\n"),
        "File" -> (_ => "")
      )
    case "scala" => Vector(
        "Class" -> (n => s"class $n\n"),
        "Case class" -> (n => s"case class $n()\n"),
        "Object" -> (n => s"object $n\n"),
        "Trait" -> (n => s"trait $n\n"),
        "Enum" -> (n => s"enum $n:\n  case First\n")
      )
    case "cs" => Vector(
        "Class" -> (n => s"public class $n\n{\n}\n"),
        "Interface" -> (n => s"public interface $n\n{\n}\n"),
        "Record" -> (n => s"public record $n();\n"),
        "Enum" -> (n => s"public enum $n\n{\n}\n")
      )
    case _ => Vector.empty

  /** Makes Name.java and its relatives with the right package. `name` may begin with more packages: web.UserController.
    */
  def createType(root: Path, folder: Path, extension: String, kind: String, name: String): Either[String, Path] =
    val pieces = name.trim.stripSuffix("." + extension).split("\\.", -1).toVector
    if !pieces.forall(TextTools.isName) then Left(s"\"$name\" cannot be a name.")
    else
      val into = pieces.init.foldLeft(folder)(_.resolve(_))
      val pack = joined(packageOf(root, folder), pieces.init.mkString(".")).stripSuffix(".")
      val header = if pack.isEmpty then ""
      else
        extension match
          case "java" => s"package $pack;\n\n"
          case "cs"   => s"namespace $pack;\n\n"
          case _      => s"package $pack\n\n"
      val body = kinds(extension).find(_._1 == kind).fold("")(_._2(pieces.last))
      createFile(root, into, pieces.last + "." + extension, header + body)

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
