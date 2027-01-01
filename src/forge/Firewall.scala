package forge

import java.nio.file.{Files, LinkOption, Path}
import scala.util.Try

/** Rules about which parts of a program may use which, from `architecture.rules` of the project. Only what the code
  * writes is judged: imports and full names of Java and Kotlin, without comments and strings.
  *
  * {{{
  * layer web = shop.web
  * layer data = shop.data
  * web must not use data
  * web must not use java.sql
  * no cycles
  * allow shop.web.Report -> shop.data.Dao : reads only, until the service exists
  * }}}
  */
object Firewall:
  val file = "architecture.rules"

  case class Forbidden(from: String, to: String, line: Int)
  case class Allowed(from: String, to: String, reason: String, line: Int)
  case class Rules(
    layers: Vector[(String, Vector[String])],
    forbidden: Vector[Forbidden],
    cycles: Option[Int],
    allowed: Vector[Allowed],
    problems: Vector[Diagnostic]
  )

  /** A file uses a name of another part. */
  case class Use(file: String, line: Int, column: Int, from: String, to: String)

  private val layer = """layer\s+([\w-]+)\s*=\s*(.+)""".r
  private val mustNot = """([\w-]+)\s+must\s+not\s+use\s+([\w.-]+)""".r
  private val allow = """allow\s+([\w.]+)\s*->\s*([\w.]+)\s*(?::\s*(.*))?""".r

  private def problem(line: Int, message: String, suggestion: String, in: String = file) =
    Diagnostic(line, 1, message, suggestion, None, "architecture", warning = false, file = Some(in))

  def parse(text: String): Rules =
    var rules = Rules(Vector.empty, Vector.empty, None, Vector.empty, Vector.empty)
    def wrong(line: Int, message: String) =
      rules = rules.copy(problems = rules.problems :+ problem(line, message, "Correct the rule"))
    text.linesIterator.zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      row.takeWhile(_ != '#').trim match
        case ""                    => ()
        case layer(name, packages) => rules = rules.copy(layers =
            rules.layers :+ (name -> packages.split(",").map(_.trim.stripSuffix(".*")).filter(_.nonEmpty).toVector)
          )
        case mustNot(from, to) => rules = rules.copy(forbidden = rules.forbidden :+ Forbidden(from, to, line))
        case "no cycles"       => rules = rules.copy(cycles = Some(line))
        case allow(from, to, reason) if reason != null && reason.trim.nonEmpty =>
          rules = rules.copy(allowed = rules.allowed :+ Allowed(from, to, reason.trim, line))
        case other if ArchitectureChanges.known(other) => ()
        case allow(_, _, _)                            => wrong(line, "An exception needs its reason after a colon")
        case other                                     => wrong(line, "Not a rule: " + other)
    }
    val names = rules.layers.map(_._1).toSet
    rules.forbidden.foreach { rule =>
      if !names(rule.from) then wrong(rule.line, s"There is no layer ${rule.from}")
      if !names(rule.to) && !rule.to.contains('.') then wrong(rule.line, s"There is no layer ${rule.to}")
    }
    rules

  /** Kotlin also names functions and properties of a package in full. */
  private val fullKotlin = """(?<![\w.])(?:[a-z_]\w*\.)+[A-Za-z_]\w*""".r

  /** The code with comments and the text of strings blanked, lines and columns kept. With `kotlin` a block comment may
    * hold another, and the expressions of `${...}` in a string stay, since they are code.
    */
  def bare(code: String, kotlin: Boolean = false): String =
    val out = code.toCharArray
    var at = 0
    def blank(end: Int): Unit =
      (at until end.min(out.length)).foreach(i => if out(i) != '\n' then out(i) = ' ')
      at = end
    def comment(): Int =
      var depth = 1
      var i = at + 2
      while i < code.length && depth > 0 do
        if code.startsWith("*/", i) then
          depth -= 1
          i += 2
        else if kotlin && code.startsWith("/*", i) then
          depth += 1
          i += 2
        else i += 1
      i
    def character(): Int =
      var i = at + 1
      while i < code.length && code(i) != '\'' && code(i) != '\n' do i += (if code(i) == '\\' then 2 else 1)
      i + 1
    def string(): Unit =
      val mark = if code.startsWith("\"\"\"", at) then "\"\"\"" else "\""
      val raw = mark.length > 1
      blank(at + mark.length)
      var open = true
      while open && at < code.length do
        if code.startsWith(mark, at) then
          blank(at + mark.length)
          open = false
        else if !raw && code(at) == '\n' then open = false
        else if code(at) == '\\' && !(raw && kotlin) then blank(at + 2)
        else if kotlin && code.startsWith("${", at) then
          blank(at + 2)
          expression()
        else blank(at + 1)

    /** One comment, string or character of the code. */
    def step(): Unit =
      if code.startsWith("//", at) then
        blank(code.indexOf('\n', at) match { case -1 => code.length; case found => found })
      else if code.startsWith("/*", at) then blank(comment())
      else if code(at) == '"' then string()
      else if code(at) == '\'' then blank(character())
      else at += 1

    /** The code inside `${`, up to the brace that closes it. */
    def expression(): Unit =
      var depth = 0
      while at < code.length && depth >= 0 do
        if code(at) == '{' then depth += 1
        else if code(at) == '}' then depth -= 1
        // The closing brace goes as `${` went, or the braces of the code would not match.
        if depth < 0 then blank(at + 1) else step()
    while at < code.length do step()
    String(out)

  private val escaped = """`([A-Za-z_]\w*)`""".r

  /** `shop.`in`` is the package `shop.in`. The spaces that replace the marks go to the end of the line. */
  private def plain(code: String): String =
    code.split("\n", -1).map(row => escaped.replaceAllIn(row, "$1").padTo(row.length, ' ')).mkString("\n")

  private val dotted = """(?<!\w)\w+(?:\s*\.\s*(?:[A-Za-z_]\w*|\*))+""".r

  /** `shop . data.Dao` is `shop.data.Dao`. The space taken out goes after the name, so lines stay where they were. */
  private def joined(code: String): String = dotted.replaceAllIn(
    code,
    found =>
      scala.util.matching.Regex.quoteReplacement(found.matched.filterNot(_.isWhitespace) +
        found.matched.filter(_.isWhitespace))
  )

  private val packaged = """(?m)^\s*package\s+([\w.]+)""".r
  private val imported = """(?<![\w.])import\s+(?:static\s+)?([\w.]+)(\.\*)?""".r
  private val full = """(?<![\w.])(?:[a-z_]\w*\.)+[A-Z]\w*""".r

  /** What opens a declaration at the top of a file. */
  private val declaration =
    """(?<![\w.:])(class|interface|object|record|enum|fun|val|var|typealias)(?!\w)(?:\s+(?:class|interface)(?!\w))?(?:\s+([A-Za-z_]\w*))?""".r
  private val types = Set("class", "interface", "object", "record", "enum")

  private val modifiers =
    "public private protected internal abstract final static sealed non-sealed strictfp open data value inline annotation companion external expect actual const lateinit suspend override operator infix tailrec inner".split(
      ' '
    ).toSet

  /** Where the declaration whose keyword stands at `keyword` begins: its annotations and modifiers are part of it. */
  private def begin(code: String, keyword: Int): Int =
    var start = keyword
    var more = true
    while more do
      var at = start - 1
      def space(): Unit = while at >= 0 && code(at).isWhitespace do at -= 1
      space()
      val arguments = at >= 0 && code(at) == ')'
      if arguments then
        var depth = 0
        while at >= 0 && (depth > 0 || code(at) == ')') do
          if code(at) == ')' then depth += 1 else if code(at) == '(' then depth -= 1
          at -= 1
        space()
      val end = at + 1
      while at >= 0 && (code(at).isLetterOrDigit || "_.:@-".contains(code(at))) do at -= 1
      val word = code.substring(at + 1, end)
      more = if word.startsWith("@") then !word.startsWith("@file:") else !arguments && modifiers(word)
      if more then start = at + 1
    start

  /** Where each declaration of the top level begins and what it is called: a type by its own name, a function or a
    * value by the name of the file, under which it is compiled.
    */
  private def declarations(code: String, pack: String, file: String): Vector[(Int, String)] =
    var depth = 0
    var at = 0
    declaration.findAllMatchIn(code).flatMap { found =>
      while at < found.start do
        if code(at) == '{' || code(at) == '(' then depth += 1
        else if code(at) == '}' || code(at) == ')' then depth -= 1
        at += 1
      def kind = types(found.group(1)) || found.group(1) == "fun" && found.matched.contains("interface")
      Option.when(depth == 0)(begin(code, found.start) -> Option(found.group(2)).filter(_ => kind).fold(file)(pack + _))
    }.toVector

  private def within(name: String, prefix: String) = name == prefix || name.startsWith(prefix + ".")

  /** How the checks read a file of code; None for a file they do not read. */
  def syntax(name: String): Option[PackageSyntax] =
    val dot = name.lastIndexOf('.')
    Option.when(dot > name.lastIndexOf('/'))(name.substring(dot + 1)).flatMap(Language.of)
      .flatMap(LanguageSupport.of(_).diagnostics.packages)

  /** Whether the checks read a file as a source of the project: build scripts in the same language are not. */
  def source(name: String): Boolean =
    syntax(name).nonEmpty && Language.of(name.substring(name.lastIndexOf('.') + 1)).exists(
      LanguageSupport.of(_).running.compiled(name)
    )

  /** `files` are names and texts of the files of code that the checks read. */
  def check(rules: Rules, files: Vector[(String, String)]): Vector[Diagnostic] =
    if rules.layers.isEmpty then rules.problems
    else
      def layerOf(name: String) = rules.layers.flatMap((layer, prefixes) =>
        prefixes.filter(within(name, _)).map(layer -> _)
      ).maxByOption(_._2.length).map(_._1)
      var uses = Vector.empty[Use]
      var broken = Vector.empty[Diagnostic]
      files.foreach { (name, text) =>
        val lines = syntax(name).contains(PackageSyntax.Lines)
        val written = joined(if lines then plain(bare(text, lines)) else bare(text, lines))
        val declared = packaged.findFirstMatchIn(written)
        val own = declared.map(_.group(1)).getOrElse("")
        // Only the declaration is not a use; what stands after it on the same line is read.
        val code = declared.fold(written)(found =>
          written.patch(found.start, found.matched.map(c => if c == '\n' then c else ' '), found.matched.length)
        )
        val kind = own + (if own.isEmpty then "" else ".") +
          name.substring(name.lastIndexOf('/') + 1).takeWhile(_ != '.')
        layerOf(kind).foreach { from =>
          val parts = declarations(code, if own.isEmpty then "" else own + ".", kind)
          // What stands above every declaration, like an import, serves all of them.
          val all = Option(parts.map(_._2).distinct).filter(_.nonEmpty).getOrElse(Vector(kind))
          var start = 0
          code.linesWithSeparators.zipWithIndex.foreach { (raw, index) =>
            val row = raw.stripLineEnd
            val offset = start
            start += raw.length
            def allowed(target: String, column: Int): Boolean =
              val owners = parts.takeWhile(_._1 <= offset + column).lastOption.fold(all)(part => Vector(part._2))
              owners.forall(owner => rules.allowed.exists(one => within(owner, one.from) && within(target, one.to)))
            // Every import of the line, and the full names in what stands beside them.
            val imports = imported.findAllMatchIn(row).toVector
            val rest = imports.foldLeft(row)((left, found) =>
              left.patch(found.start, " " * found.matched.length, found.matched.length)
            )
            val named = imports.map(found => found.start(1) -> found.group(1)) ++
              (if lines then fullKotlin else full).findAllMatchIn(rest).map(found => found.start -> found.matched)
            named.foreach { (column, target) =>
              def report(message: String, rule: Int) =
                if !allowed(target, column) then
                  broken :+= Diagnostic(
                    index + 1,
                    column + 1,
                    s"$message: $target (${Firewall.file} line $rule)",
                    "Go through an allowed part, or write an exception with its reason",
                    None,
                    "architecture",
                    warning = false,
                    file = Some(name)
                  )
              val to = layerOf(target)
              rules.forbidden.filter(_.from == from).filter(rule =>
                to.contains(rule.to) || rule.to.contains('.') && within(target, rule.to)
              )
                .foreach(rule => report(s"$from must not use ${rule.to}", rule.line))
              to.filter(_ != from).foreach(other =>
                if !allowed(target, column) then uses :+= Use(name, index + 1, column + 1, from, other)
              )
            }
          }
        }
      }
      rules.problems ++ broken ++ rules.cycles.toVector.flatMap(cycles(_, uses))

  /** One report for each group of layers that use each other. */
  private def cycles(rule: Int, uses: Vector[Use]): Vector[Diagnostic] =
    val next = uses.groupMap(_.from)(_.to).view.mapValues(_.toSet).toMap
    def reach(from: String) =
      var seen = Set.empty[String]
      var open = next.getOrElse(from, Set.empty[String]).toVector
      while open.nonEmpty do
        val one = open.head
        open = open.tail
        if !seen(one) then
          seen += one
          open ++= next.getOrElse(one, Set.empty[String])
      seen
    val reached = next.keys.map(name => name -> reach(name)).toMap
    val groups = reached.toVector.filter((name, seen) => seen(name)).map((name, seen) =>
      seen.filter(other => reached.get(other).exists(_(name))) + name
    ).distinct
    groups.map { group =>
      val first = uses.filter(use => group(use.from) && group(use.to)).minBy(use => (use.file, use.line, use.column))
      Diagnostic(
        first.line,
        first.column,
        s"Layers use each other in a circle: ${group.toVector.sorted.mkString(", ")} (${Firewall.file} line $rule)",
        "Take one of the directions away",
        None,
        "architecture",
        warning = false,
        file = Some(first.file)
      )
    }.sortBy(_.message)

  /** The rules of the project against its files; nothing when it has none. `text` gives the code of a file. What could
    * not be read is told as broken: a check that skipped something must not pass for a clean one.
    */
  def of(
    root: Path,
    files: Vector[SourceFile],
    text: SourceFile => String,
    truncated: Boolean = false
  ): Vector[Diagnostic] =
    val rules = root.resolve(file)
    if !Files.exists(rules, LinkOption.NOFOLLOW_LINKS) then Vector.empty
    else if !Files.isRegularFile(rules, LinkOption.NOFOLLOW_LINKS) then
      Vector(problem(
        1,
        "The rules cannot be read: a link or a folder stands in their place",
        "Put the file itself there"
      ))
    else
      Try(Files.readString(rules)).fold(
        error => Vector(problem(1, "The rules cannot be read: " + Problems.text(error), "Save them as UTF-8 text")),
        written =>
          val read = files.filter(one => LanguageSupport.of(one.language).diagnostics.packages.nonEmpty).map(one =>
            one -> Try(one.name -> text(one))
          )
          val skipped = read.collect {
            case (one, result) if result.isFailure =>
              problem(
                1,
                "Not checked: " + Problems.text(result.failed.get),
                "Make the file readable, or smaller than 1 MiB",
                one.name
              )
          }
          val cut = Option.when(truncated)(problem(
            1,
            "The project has more files than are read, so not all of it is checked",
            "Check its parts one by one"
          ))
          var wrong = Vector.empty[Diagnostic]
          val changes =
            ArchitectureChanges.parse(written, (line, message) => wrong :+= problem(line, message, "Correct the rule"))
          val texts = files.map(one => one.name -> one).toMap
          val judged = ArchitectureChanges.check(
            root,
            changes,
            files.map(_.name).filter(name => source(name) || ArchitectureChanges.isBuildFile(name)),
            name => texts.get(name).flatMap(one => Try(text(one)).toOption)
          )
          check(parse(written), read.flatMap(_._2.toOption)) ++ wrong ++ judged ++ skipped ++ cut
      )

  /** The marks of a change, for the files it touches, as they will be after it: every rule of `architecture.rules`
    * except the circle of layers, which needs the whole project. `after` gives the new text of a file, None when the
    * change deletes it; the other files are read from the disk.
    */
  def marks(root: Path, after: Map[String, Option[String]]): Vector[Diagnostic] =
    val rules = root.resolve(file)
    if !Files.isRegularFile(rules, LinkOption.NOFOLLOW_LINKS) then Vector.empty
    else
      Try(Files.readString(rules)).toOption.toVector.flatMap { written =>
        val names = after.keys.toVector.sorted
        def text(name: String) = after.getOrElse(name, Try(Files.readString(root.resolve(name))).toOption)
        val code = names.filter(source).flatMap(name =>
          text(name).map(name -> _)
        )
        val layered = check(parse(written).copy(cycles = None), code)
        val changes = ArchitectureChanges.check(
          root,
          ArchitectureChanges.parse(written),
          names.filter(name => source(name) || ArchitectureChanges.isBuildFile(name)),
          text
        )
        (layered ++ changes).filter(_.file.exists(after.contains))
      }

  /** The marks as lines to stand above a diff. */
  def marked(found: Vector[Diagnostic]): String =
    if found.isEmpty then ""
    else
      found.map(one => s"! architecture: ${one.file.getOrElse("")}:${one.line} ${one.message}").mkString("\n") + "\n\n"
