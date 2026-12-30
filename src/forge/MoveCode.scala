package forge

import java.nio.ByteBuffer
import java.nio.charset.{Charset, StandardCharsets}
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.util.regex.{Matcher, Pattern}
import scala.util.Try

/** Java, Kotlin and Scala code follows its file: the package, the imports and the names. It reads words, not types, so
  * it leaves alone what it cannot be sure about.
  */
object MoveCode:
  private val kinds = Set("java", "kt", "scala")
  private val skipped = Set(".git", "node_modules", "target", "build", "out", "dist")

  /** A file with the bytes it had, so that what cannot be read as UTF-8 is still written back the same. */
  final class Source(val path: Path, val bytes: Array[Byte]):
    val charset: Charset = if Try(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))).isSuccess then
      StandardCharsets.UTF_8
    else StandardCharsets.ISO_8859_1
    private val whole = String(bytes, charset)
    private val mark = if whole.startsWith("\ufeff") then "\ufeff" else ""
    val text: String = whole.stripPrefix(mark)
    val kind: String = TreeFiles.extension(path.getFileName.toString)
    val pack: String = packageLine.findFirstMatchIn(text).fold("")(_.group(1))
    val eol: String = if text.contains("\r\n") then "\r\n" else "\n"
    def encoded(changed: String): Array[Byte] =
      require(
        charset.newEncoder().canEncode(changed),
        s"${path.getFileName} is not UTF-8 and cannot hold the new name."
      )
      (mark + changed).getBytes(charset)

  /** `source` is where the file is now, `file` where it is after the move. */
  final case class Change(source: Path, file: Path, before: Array[Byte], after: Array[Byte])

  private val packageLine = """(?m)^[ \t]*package[ \t]+(?!object\b)([\w.]+)""".r
  def packageOf(file: Path): Option[String] =
    Try(Source(file, Files.readAllBytes(file)).pack).toOption.filter(_.nonEmpty)

  private def sources(root: Path): Vector[Source] =
    val found = Vector.newBuilder[Source]
    Files.walkFileTree(
      root,
      new SimpleFileVisitor[Path]:
        override def preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
          if dir != root && (skipped(dir.getFileName.toString) || TreeFiles.leadsAway(dir, attrs)) then
            FileVisitResult.SKIP_SUBTREE
          else FileVisitResult.CONTINUE
        override def visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult =
          if attrs.isRegularFile && attrs.size <= 1024 * 1024 && kinds(TreeFiles.extension(file.getFileName.toString))
          then
            val bytes = Files.readAllBytes(file)
            if !bytes.contains(0.toByte) then found += Source(file, bytes)
          FileVisitResult.CONTINUE
    )
    found.result()

  private val part = "[\\p{L}\\p{N}_$]"

  /** The name alone: not `other.User`, but the end of a range like `1..User.MAX` counts. */
  private def simple(name: String) = Pattern.compile(s"(?<!$part)(?<!(?<!\\.)\\.)" + Pattern.quote(name) + s"(?!$part)")

  /** `com.example.Old` as a whole, not the end of `my.com.example.Old`. */
  private def full(name: String) = Pattern.compile(s"(?<!$part)(?<!\\.)" + Pattern.quote(name) + s"(?!$part)")
  private def replaced(text: String, pattern: Pattern, to: String) =
    pattern.matcher(text).replaceAll(Matcher.quoteReplacement(to))

  /** A full name changes in code only: a string such as "p.User" is data, not a reference. */
  private def replacedInCode(text: String, kind: String, pattern: Pattern, to: String): String =
    pieces(text, kind).map((piece, quoted) => if quoted then piece else replaced(piece, pattern, to)).mkString

  /** Pieces of the text and whether each is the inside of a string. Code within "${…}" is code. */
  private[forge] def pieces(text: String, kind: String): Vector[(String, Boolean)] =
    val result = Vector.newBuilder[(String, Boolean)]
    var start = 0
    var at = 0
    def cut(quoted: Boolean): Unit =
      if at > start then result += text.substring(start, at) -> quoted
      start = at
    def string(): Unit =
      val filled = kind == "kt" || kind == "scala" && at > 0 && text(at - 1).isLetter
      cut(false)
      val close = if text.startsWith("\"\"\"", at) then "\"\"\"" else "\""
      at += close.length
      var open = true
      while open && at < text.length do
        if text.startsWith(close, at) then
          at += close.length
          open = false
        else if close.length == 1 && text(at) == '\n' then open = false
        else if text(at) == '\\' && (close.length == 1 || kind == "java") then at = (at + 2).min(text.length)
        else if filled && text.startsWith("${", at) then
          at += 2
          cut(true)
          code(inside = true)
        else at += 1
      cut(true)
    def code(inside: Boolean): Unit =
      var depth = 0
      var open = true
      while open && at < text.length do
        if text.startsWith("//", at) then at = Some(text.indexOf('\n', at)).filter(_ >= 0).getOrElse(text.length)
        else if text.startsWith("/*", at) then
          at = Some(text.indexOf("*/", at + 2)).filter(_ >= 0).fold(text.length)(_ + 2)
        else if text(at) == '"' then string()
        else if text(at) == '\'' && text.startsWith("'", at + 2) then at += 3
        else if text.startsWith("'\\", at) && text.startsWith("'", at + 3) then at += 4
        else if inside && text(at) == '}' && depth == 0 then open = false
        else
          if text(at) == '{' then depth += 1 else if text(at) == '}' then depth -= 1
          at += 1
      cut(false)
    code(inside = false)
    result.result()
  private def renamed(text: String, kind: String, from: String, to: String): String =
    pieces(text, kind).map((piece, quoted) => if quoted then piece else replaced(piece, simple(from), to)).mkString
  private def uses(source: Source, name: String): Boolean =
    source.text.contains(name) &&
      pieces(source.text, source.kind).exists((piece, quoted) => !quoted && simple(name).matcher(piece).find())

  private val before =
    "(?:(?:@\\w+(?:\\([^)\\r\\n]*\\))?|public|protected|private|abstract|final|sealed|non-sealed|static|strictfp|data|open|internal|inline|value|enum|annotation|case|implicit|lazy|opaque|fun|expect|actual|suspend|const|override|transparent|infix|operator|tailrec)[ \\t]+)*"
  private val typeLine = s"(?m)^$before(?:class|interface|@interface|record|enum|object|trait)[ \\t]+([\\w$$]+)".r
  private val valueLine =
    s"(?m)^$before(?:(?:fun(?:[ \\t]*<[^>\\r\\n]*>)?[ \\t]+(?:[\\w<>?]+\\.)?)|(?:def|val|var|type|typealias)[ \\t]+)(\\w+)".r
  private def types(source: Source): Set[String] = typeLine.findAllMatchIn(source.text).map(_.group(1)).toSet

  /** Functions and values outside of any class. Only code of the same language can import them. */
  private def values(source: Source): Set[String] =
    if source.kind == "java" then Set.empty else valueLine.findAllMatchIn(source.text).map(_.group(1)).toSet

  private def joined(pack: String, name: String) = if pack.isEmpty then name else pack + "." + name
  private def selectors(pack: String) =
    Pattern.compile("(?m)^([ \\t]*import[ \\t]+)" + Pattern.quote(pack) + "\\.\\{([^}]*)\\}")
  private def first(selector: String) =
    selector.trim.takeWhile(char => char.isLetterOrDigit || char == '_' || char == '$')

  private def imports(text: String, pack: String): Set[String] =
    val single = ("(?m)^[ \\t]*import[ \\t]+" + Pattern.quote(pack) + "\\.([\\w$]+)[ \\t]*;?[ \\t]*$").r.findAllMatchIn(
      text
    ).map(_.group(1)).toSet
    single ++ selectors(pack).toRegex.findAllMatchIn(text).flatMap(_.group(2).split(',').map(first))
  extension (pattern: Pattern) private def toRegex = pattern.pattern.r
  private def star(text: String, pack: String) = pack.nonEmpty &&
    ("(?m)^[ \\t]*import[ \\t]+" + Pattern.quote(pack) + "\\.(?:[*_]|\\{[^}]*[*_][ \\t]*\\})").r.findFirstIn(
      text
    ).nonEmpty

  /** The name comes from some other package here. */
  private def another(text: String, pack: String, name: String): Boolean =
    val quoted = Pattern.quote(name)
    val single =
      s"(?m)^[ \\t]*import[ \\t]+([\\w.]+)\\.$quoted[ \\t]*;?[ \\t]*$$".r.findAllMatchIn(text).exists(_.group(1) !=
        pack)
    single || "(?m)^[ \\t]*import[ \\t]+([\\w.]+)\\.\\{([^}]*)\\}".r.findAllMatchIn(text).exists(found =>
      found.group(1) != pack && found.group(2).split(',').exists(first(_) == name)
    )

  /** Lines that must stay at the very top. */
  private def head(text: String): Int =
    "\\A(?:(?:@file|#!|//)[^\\r\\n]*\\r?\\n)*".r.findFirstMatchIn(text).fold(0)(_.end)
  private def withImports(text: String, names: Vector[String], kind: String, eol: String): String =
    if names.isEmpty then text
    else
      val lines = names.distinct.sorted.map(name => s"import $name${if kind == "java" then ";" else ""}$eol").mkString
      "(?m)^import[ \\t]".r.findFirstMatchIn(text).map(found =>
        text.substring(0, found.start) + lines + text.substring(found.start)
      )
        .orElse("(?m)^[ \\t]*package[ \\t][^\\r\\n]*\\r?\\n".r.findFirstMatchIn(text).map(found =>
          text.substring(0, found.end) + eol + lines + text.substring(found.end)
        ))
        .getOrElse(text.substring(0, head(text)) + lines + text.substring(head(text)))

  /** What must change when `from` becomes `to`. Nothing is written. */
  def plan(root: Path, from: Path, to: Path): Either[String, Vector[Change]] =
    val texts = Try {
      if Files.isDirectory(from) then ofFolder(root, from, to)
      else if !kinds(TreeFiles.extension(from.getFileName.toString)) ||
        TreeFiles.extension(to.getFileName.toString) != TreeFiles.extension(from.getFileName.toString)
      then Vector.empty
      else ofFile(root, from, to)
    }
    texts.flatMap(found =>
      Try(found.collect {
        case (source, text) if text != source.text =>
          val place =
            if source.path.startsWith(from) then to.resolve(from.relativize(source.path)).normalize() else source.path
          Change(source.path, place, source.bytes, source.encoded(text))
      })
    ).toEither.left.map(InBackground.message)

  private def ofFolder(root: Path, from: Path, to: Path): Vector[(Source, String)] =
    val source = TreeFiles.sourceRoot(root, from)
    if from == source || !to.startsWith(source) then Vector.empty
    else
      val (old, next) = (TreeFiles.packageOf(root, from), TreeFiles.slashed(source.relativize(to)).replace('/', '.'))
      val all = sources(root)
      // A folder is a package only when the code in it says so.
      def under(pack: String) = pack == old || pack.startsWith(old + ".")
      val (moved, others) = all.partition(_.path.startsWith(from))
      if !moved.exists(file => under(file.pack)) then Vector.empty
      else
        val lines = Pattern.compile("(?m)^([ \\t]*(?:package|import(?:[ \\t]+static)?)[ \\t]+)" + Pattern.quote(old) +
          s"(?!$part)")
        // Only the directives themselves: a text block may hold a line that looks like one.
        def directives(text: String, kind: String) =
          pieces(text, kind).map((piece, quoted) =>
            if quoted then piece else lines.matcher(piece).replaceAll("$1" + Matcher.quoteReplacement(next))
          ).mkString
        // One word like `demo` may be a variable too, so elsewhere a class must follow it.
        val elsewhere = if old.contains('.') then full(old) else Pattern.compile(full(old).pattern + "(?=\\.\\p{Lu})")
        val staying = others.filter(file => under(file.pack))
        if staying.isEmpty then
          all.map(file => file -> replacedInCode(directives(file.text, file.kind), file.kind, elsewhere, next))
        else
          // The package goes on elsewhere, for example with the tests: only what was moved gets the new name.
          def declared(files: Vector[Source]) = files.groupMap(_.pack)(file =>
            file -> (types(file) ++ values(file))
          ).map((pack, found) => pack -> found.flatMap(_._2).toSet)
          val gone = declared(moved.filter(file => under(file.pack)))
          val kept = declared(staying)
          def renamedPack(pack: String) = next + pack.stripPrefix(old)
          val outside = others.map { file =>
            val text = gone.foldLeft(file.text) { case (text, (pack, names)) =>
              follow(Source(file.path, file.encoded(text)), pack, renamedPack(pack), names, identity)
            }
            file -> text
          }
          val inside = moved.map { file =>
            var text = file.text
            if under(file.pack) then
              text = text.replaceFirst(
                "(?m)^([ \\t]*package[ \\t]+)" + Pattern.quote(old) + s"(?!$part)",
                "$1" + Matcher.quoteReplacement(next)
              )
            for (pack, names) <- gone; name <- names do
              text = replacedInCode(text, file.kind, full(joined(pack, name)), joined(renamedPack(pack), name))
            // What stayed in the old package needs an import now.
            val needed = if !under(file.pack) then Vector.empty
            else
              kept.getOrElse(file.pack, Set.empty).filter(name =>
                uses(file, name) && !another(file.text, file.pack, name) && !imports(file.text, file.pack)(name)
              ).toVector.map(joined(file.pack, _))
            file -> withImports(text, needed, file.kind, file.eol)
          }
          outside ++ inside

  private def ofFile(root: Path, from: Path, to: Path): Vector[(Source, String)] =
    def stem(path: Path) = path.getFileName.toString.take(path.getFileName.toString.lastIndexOf('.'))
    val (oldName, newName) = (stem(from), stem(to))
    val all = sources(root)
    all.find(_.path == from).fold(Vector.empty) { own =>
      val old = own.pack
      // The package follows the folder only when it matched the folder before.
      val follows = from.getParent != to.getParent && old == TreeFiles.packageOf(root, from.getParent) &&
        to.startsWith(TreeFiles.sourceRoot(root, from))
      val next = if follows then
        TreeFiles.slashed(TreeFiles.sourceRoot(root, from).relativize(to.getParent)).replace('/', '.')
      else old
      val renames = oldName != newName && TextTools.isName(newName) && types(own)(oldName)
      def after(name: String) = if renames && name == oldName then newName else name
      val moves = old != next
      if !moves && !renames then Vector.empty
      else
        val (ownTypes, ownValues) = (types(own), values(own))
        val others = all.filter(_.path != from).map(file =>
          file -> follow(file, old, next, if file.kind == own.kind then ownTypes ++ ownValues else ownTypes, after)
        )
        require(
          next.nonEmpty || !moves || others.forall((file, text) => file.text == text),
          "Code in the top folder has no package, so other packages could not import it."
        )
        // What stood beside it in the old package needs an import now.
        val left = if !moves || old.isEmpty then Set.empty
        else
          all.filter(file => file.path != from && file.pack == old).flatMap(file =>
            types(file) ++ (if file.kind == own.kind then values(file) else Set.empty)
          ).toSet -- ownTypes -- ownValues
        var text = own.text
        if old.nonEmpty then
          for name <- ownTypes ++ ownValues do
            text = replacedInCode(text, own.kind, full(joined(old, name)), joined(next, after(name)))
        if renames then text = renamed(text, own.kind, oldName, newName)
        if moves then
          text =
            if old.isEmpty then
              text.substring(0, head(text)) +
                s"package $next${if own.kind == "java" then ";" else ""}${own.eol}${own.eol}" +
                text.substring(head(text))
            else if next.isEmpty then
              text.replaceFirst("(?m)^[ \\t]*package[ \\t]+[\\w.]+[ \\t]*;?[ \\t]*\\r?\\n(\\r?\\n)?", "")
            else
              text.replaceFirst(
                "(?m)^([ \\t]*package[ \\t]+)" + Pattern.quote(old),
                "$1" + Matcher.quoteReplacement(next)
              )
        val needed = left.filter(name =>
          uses(own, name) && !another(own.text, old, name) && !imports(own.text, old)(name)
        ).toVector.map(joined(old, _))
        others :+ (own -> withImports(text, if star(own.text, old) then Vector.empty else needed, own.kind, own.eol))
    }

  /** One other file that may name what moved. */
  private def follow(file: Source, old: String, next: String, names: Set[String], after: String => String): String =
    val moves = old != next
    val byName = if old.isEmpty then Set.empty else imports(file.text, old)
    val near = file.pack == old || star(file.text, old)
    val seen =
      names.filter(name => file.text.contains(name) && (byName(name) || near && !another(file.text, old, name)))
    var text = file.text
    if old.nonEmpty then
      text = selectors(old).matcher(text).replaceAll { found =>
        val (gone, stay) = found.group(2).split(',').toVector.partition(item => names(first(item)))
        def shown(items: Vector[String]) = items.map(item =>
          item.trim.replaceFirst("^[\\w$]+", Matcher.quoteReplacement(after(first(item))))
        ).mkString("{", ", ", "}")
        val line =
          if gone.isEmpty then found.group()
          else if !moves then found.group(1) + old + "." + shown(gone ++ stay)
          else
            (if stay.isEmpty then "" else found.group(1) + old + ".{" + stay.mkString(",").trim + "}" + file.eol) +
              found.group(1) + next + "." + shown(gone)
        Matcher.quoteReplacement(line)
      }
      for name <- names do text = replacedInCode(text, file.kind, full(joined(old, name)), joined(next, after(name)))
    for name <- seen if after(name) != name do text = renamed(text, file.kind, name, after(name))
    val missing = if !moves || next.isEmpty || file.pack == next then Vector.empty
    else seen.filter(name => !byName(name) && uses(file, name)).toVector
    // A changed text here tells ofFile that this move would break other code.
    if moves && next.isEmpty && seen.exists(uses(file, _)) then text + " "
    else withImports(text, missing.map(name => joined(next, after(name))), file.kind, file.eol)

  /** Moves and then changes the code. When anything fails, everything is as it was. */
  def run(root: Path, from: Path, to: Path, changes: Vector[Change]): Either[String, Path] =
    if changes.exists(change =>
        !Try(java.util.Arrays.equals(Files.readAllBytes(change.source), change.before)).getOrElse(false)
      )
    then Left("The code changed meanwhile. Try again.")
    else
      TreeFiles.move(root, from, to).flatMap { _ =>
        var written = Vector.empty[Change]
        Try(changes.foreach { change =>
          write(change.file, change.after)
          written :+= change
        }).toEither.left.map { error =>
          val undone = written.map(change => Try(write(change.file, change.before))) :+
            Try(TreeFiles.move(root, to, from).fold(reason => throw java.io.IOException(reason), identity))
          "The code cannot be updated: " + InBackground.message(error) +
            (if undone.forall(_.isSuccess) then "\n\nNothing was changed."
             else "\n\nNot everything could be put back. Look at the files before you go on.")
        }.map(_ => to)
      }

  /** The old text stays whole until the new one is complete. */
  private def write(path: Path, bytes: Array[Byte]): Unit =
    if !Files.isWritable(path) then throw java.io.IOException(s"${path.getFileName} is read-only.")
    val temp = Files.createTempFile(path.getParent, ".aivrelon-", ".tmp")
    try
      if !PlatformTools.windows then Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(path))
      Files.write(temp, bytes)
      Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    finally Files.deleteIfExists(temp)
