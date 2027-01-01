package forge

import scala.util.Using
import scala.util.matching.Regex

/** Code without what is written in comments and strings. Everything keeps its place. */
object CodeText:
  /** The name tells .ts from .tsx. */
  def mask(file: String, language: Language, code: String): String =
    WebKind.of(file).fold(mask(language, code))(WebCode.mask(_, code))
  def mask(language: Language, code: String): String = LanguageSupport.of(language).masker match
    case Some(masker) => masker(code)
    case None         => WebKind.of(language).fold(Lexer.mask(code, Lexer.read(language, code)))(WebCode.mask(_, code))

/** Where the imports of a file are, counted in lines from 0; `last` is included. */
case class ImportBlock(first: Int, last: Int, count: Int):
  def lines: Int = last - first + 1

/** An import of one class, `import a.b.C`. */
case class ClassImport(path: String, static: Boolean = false, alias: Option[String] = None):
  val name: String = path.split('.').last
  val owner: String = path.stripSuffix("." + name)
  def star: Boolean = name == "*"
  def write(language: Language): String =
    "import " + (if static then "static " else "") + path + alias.fold("")(" as " + _) +
      (if LanguageSupport.of(language).importing.semicolon then ";" else "")

object Imports:
  private val line = """^\s*import\s+(static\s+)?([\w.]+(?:\.\*)?|`?[\w.`]+`?)(?:\s+as\s+(\w+))?\s*;?\s*(?://.*)?$""".r
  def parse(text: String): Option[ClassImport] = text match
    case line(static, path, alias) if path.contains('.') => Some(ClassImport(path, static != null, Option(alias)))
    case _                                               => None

  private def starts(language: Language, text: String): Boolean = LanguageSupport.of(language).imports(text)

  /** The imports at the top. An import further down, inside of a function for example, does not belong to them. */
  def block(language: Language, code: String): Option[ImportBlock] =
    if LanguageSupport.of(language).importing.written then within(language, code) else None
  private def within(language: Language, code: String): Option[ImportBlock] =
    val rules = LanguageSupport.of(language).importing
    val lines = code.split("\n", -1)
    val masked = CodeText.mask(language, code).split("\n", -1)

    /** The last line of an import that starts in this one: brackets and backslashes carry it on. */
    def finish(from: Int): Int =
      def text(index: Int) = masked(index)
      val opening = text(from).indexWhere("({".contains(_))
      if opening >= 0 && rules.brackets then
        var depth = 0
        var index = from
        while {
          depth += text(index).count("({".contains(_)) - text(index).count(")}".contains(_));
          depth > 0 && index + 1 < lines.length
        } do index += 1
        index
      else if rules.ending == ImportEnd.Backslash && text(from).trim.endsWith("\\") && from + 1 < lines.length then
        finish(from + 1)
      else if rules.ending == ImportEnd.Semicolon && !text(from).contains(';') && from + 1 < lines.length then
        lines.indices.drop(from).find(text(_).contains(';')).getOrElse(from)
      else from
    def begins(index: Int) = masked(index).headOption.exists(!_.isWhitespace) && starts(language, lines(index).trim)
    val first = lines.indices.find(begins).filter(from =>
      masked.take(from).forall(text =>
        text.isBlank || text.trim == ";" ||
          text.matches("(?s)\\s*(package\\b.*|#.*|@.*|pub\\s+mod.*|mod\\s.*|'''|\"\"\")")
      )
    )
    first.map { from =>
      var last = finish(from)
      var count = 1
      var index = last + 1
      while index < lines.length && (begins(index) || masked(index).isBlank) do
        if begins(index) then
          index = finish(index)
          last = index
          count += 1
        index += 1
      ImportBlock(from, last, count)
    }

  /** Sorts the imports and writes a star only from the chosen number on. Stars that are there already stay. */
  def organize(language: Language, code: String, limits: StarLimits = StarLimits()): String =
    val lines = code.split("\n", -1).toVector
    block(language, code) match
      case None        => code
      case Some(found) =>
        val inside = lines.slice(found.first, found.last + 1)
        val rules = LanguageSupport.of(language).importing
        if rules.classImports then
          val parsed = inside.filter(_.trim.nonEmpty).map(text => text -> parse(text))
          // A comment between the imports belongs to one of them, so such a block stays in its order.
          if parsed.exists((text, item) => item.isEmpty || text.contains("//")) then code
          else
            (lines.take(found.first) ++ write(language, parsed.flatMap(_._2), limits) ++
              lines.drop(found.last + 1)).mkString("\n")
        else
          // Only imports of one line can change places, and only with their neighbours.
          val result = Vector.newBuilder[String]
          var group = Vector.empty[String]
          def flush(): Unit =
            result ++= group.distinct.sortBy(rules.order)
            group = Vector.empty
          var open = 0
          inside.zip(CodeText.mask(language, inside.mkString("\n")).split("\n", -1)).foreach { (text, masked) =>
            val before = open
            open += masked.count("({".contains(_)) - masked.count(")}".contains(_))
            val listed = rules.lists && before == 1 && open == 1 && text.trim.nonEmpty && !text.trim.startsWith("//")
            if listed ||
              before == 0 && open == 0 && starts(language, text.trim) && !text.trim.endsWith("\\") && !rules.stays(text)
            then group :+= text
            else
              flush()
              result += text
          }
          flush()
          (lines.take(found.first) ++ result.result() ++ lines.drop(found.last + 1)).mkString("\n")

  private def write(language: Language, all: Vector[ClassImport], limits: StarLimits): Vector[String] =
    def shorten(items: Vector[ClassImport], limit: Int): Vector[ClassImport] =
      items.groupBy(_.owner).toVector.flatMap { (owner, group) =>
        val plain = group.filter(item => !item.star && item.alias.isEmpty)
        if plain.size >= limit.max(1) && owner.nonEmpty then
          ClassImport(owner + ".*", group.head.static) +: group.filter(_.alias.nonEmpty)
        else group
      }.sortBy(_.write(language).stripSuffix(";"))
    val (statics, classes) = all.distinct.partition(_.static)
    val (above, below) = (shorten(classes, limits.classes), shorten(statics, limits.statics))
    above.map(_.write(language)) ++ (if above.nonEmpty && below.nonEmpty then Vector("") else Vector.empty) ++
      below.map(_.write(language))

  /** Adds one import where it belongs. The others stay as they are, unless this one makes the package large enough for
    * a star.
    */
  def add(language: Language, code: String, path: String, limits: StarLimits = StarLimits()): String =
    val lines = code.split("\n", -1).toVector
    val item = ClassImport(path)
    val text = item.write(language)
    val present = lines.flatMap(parse)
    if present.exists(found => found == item || found.path == item.owner + ".*" && !found.static) then code
    else if present.count(found => found.owner == item.owner && !found.static && !found.star && found.alias.isEmpty) +
        1 >= limits.classes.max(1)
    then
      organize(language, insert(language, lines, text), limits)
    else insert(language, lines, text)

  private def insert(language: Language, lines: Vector[String], text: String): String =
    val code = lines.mkString("\n")
    val rules = LanguageSupport.of(language).importing
    block(language, code) match
      case Some(found) =>
        val candidates = (found.first to found.last).filter(index =>
          parse(lines(index)).exists(!_.static) || !rules.classImports && starts(language, lines(index).trim)
        )
        val at = candidates.find(index => rules.order(lines(index)) > rules.order(text)).orElse(
          if rules.classImports then candidates.lastOption.map(_ + 1) else Some(found.last + 1)
        ).getOrElse(found.first)
        (lines.take(at) ++ Vector(text) ++ lines.drop(at)).mkString("\n")
      case None =>
        val masked = CodeText.mask(language, code).split("\n", -1).toVector
        val head = masked.indexWhere(_.trim.startsWith("package ")) match
          case -1 =>
            masked.indexWhere(line => !line.isBlank && !line.trim.startsWith("#!")) match
              case -1 => 0
              // A comment right above the first code belongs to that code, one at the very top to the file.
              case first =>
                if rules.commentsAbove then
                  (first - 1 to 0 by -1).find(index => lines(index).isBlank && index > 0).map(
                    _ + 1
                  ).getOrElse(if lines.head.startsWith("#") then first else 0)
                else 0
          case value => value + 1
        val rest = lines.drop(head)
        val gap = if rest.headOption.exists(_.isBlank) then rest else "" +: rest
        val before = lines.take(head)
        (before ++ (if before.lastOption.exists(!_.isBlank) then Vector("") else Vector.empty) ++ Vector(text) ++
          gap).mkString("\n")

  /** Replaces a star by the classes that are really used. None when the package is unknown or nothing of it is used. */
  def expand(language: Language, code: String, index: ClassIndex): (String, Vector[String]) =
    val words = "\\b\\w+\\b".r.findAllIn(withoutImports(language, code)).toSet
    val lines = code.split("\n", -1).toVector
    var unknown = Vector.empty[String]
    val present = lines.flatMap(parse).map(_.path).toSet
    val result = lines.flatMap { text =>
      parse(text) match
        case Some(item) if item.star && !item.static =>
          val used = index.classes(item.owner).filter(words).toVector.sorted
          if used.isEmpty then
            unknown :+= item.owner
            Vector(text)
          else used.map(item.owner + "." + _).filterNot(present).map(ClassImport(_).write(language))
        case _ => Vector(text)
    }
    (result.mkString("\n"), unknown)

  def removeUnused(language: Language, code: String): String = LanguageSupport.of(language).importing.removeUnused(code)

  /** Imports of one class that nothing uses. */
  def removeUnusedClasses(code: String): String =
    val lines = code.split("\n", -1).toVector
    // A comment may point to a class too, so comments count as a use.
    val used = "\\b\\w+\\b".r.findAllIn(lines.filter(parse(_).isEmpty).mkString("\n")).toSet
    lines.filter(text =>
      parse(text).forall(item => item.star || item.path.startsWith("kotlin.") || used(item.alias.getOrElse(item.name)))
    ).mkString("\n")

  /** Imports of packages of the standard library, `"path/name"`, whose `name.` the code does not use. */
  def removeUnusedPackages(language: Language, code: String): String =
    val lines = code.split("\n", -1).toVector
    val plain = "(?:import\\s+)?\"([\\w./-]+)\"".r
    block(language, code).fold(code) { found =>
      val body = CodeText.mask(language, lines.drop(found.last + 1).mkString("\n"))
      lines.zipWithIndex.filter { (text, index) =>
        text.trim match
          // The name of a package from another place may differ from its path, so only known packages go.
          case plain(path) if index >= found.first && index <= found.last && ImportTables.isGo(path) =>
            s"\\b${Regex.quote(path.split('/').last)}\\s*\\.".r.findFirstIn(body).nonEmpty
          case _ => true
      }.map(_._1).mkString("\n")
    }

  /** The imports of one class whose name the code uses, comments too. Stars are not counted: it is not known what they
    * bring.
    */
  def inUse(language: Language, code: String): Set[String] =
    if !LanguageSupport.of(language).importing.classImports then Set.empty
    else
      val lines = code.split("\n", -1).toVector
      val words = "\\b\\w+\\b".r.findAllIn(lines.filter(parse(_).isEmpty).mkString("\n")).toSet
      lines.flatMap(parse).filter(item => !item.star && words(item.alias.getOrElse(item.name))).map(_.path).toSet

  /** The code without the imports of these classes. */
  def drop(code: String, paths: Set[String]): String =
    var removed = false
    code.split("\n", -1).foldLeft(Vector.empty[String]) { (kept, line) =>
      if parse(line).exists(item => !item.star && paths(item.path)) then
        removed = true
        kept
      // Without the import two empty lines would meet: one is enough.
      else if removed && line.isBlank && kept.lastOption.exists(_.isBlank) then kept
      else
        removed = false
        kept :+ line
    }.mkString("\n")

  private[forge] def withoutImports(language: Language, code: String): String =
    CodeText.mask(language, code).split("\n", -1).filterNot(text =>
      text.trim.startsWith("import ") || text.trim.startsWith("package ")
    ).mkString("\n")

  // What is missing

  case class Missing(name: String, choices: Vector[String])

  /** Names that are used but come from nowhere, with the places where they could come from. */
  def missing(
    language: Language,
    code: String,
    index: ClassIndex,
    only: String => Boolean = _ => true
  ): Vector[Missing] = LanguageSupport.of(language).importing.missing(code, index, only)

  /** Classes that are used but imported neither by name nor by a star, nor declared in the file or its package. */
  def missingClasses(language: Language, code: String, index: ClassIndex, only: String => Boolean): Vector[Missing] =
    val body = withoutImports(language, code)
    val present = code.split("\n", -1).toVector.flatMap(parse)
    val known = present.filterNot(_.star).map(item => item.alias.getOrElse(item.name)).toSet
    val own = "(?m)^\\s*package\\s+([\\w.]+)".r.findFirstMatchIn(code).fold("")(_.group(1))
    val stars = present.filter(_.star).filterNot(_.static).map(_.owner)
    val declared = "\\b(?:class|interface|enum|record|object|typealias|@interface)\\s+(\\w+)".r.findAllMatchIn(
      body
    ).map(_.group(1)).toSet ++
      "<\\s*(\\w+)\\s*(?:extends|:|,|>)".r.findAllMatchIn(body).map(_.group(1)).filter(name =>
        name.length == 1 ||
          s"\\b(?:class|interface|fun|record|public|static)\\b[^;{=]*<[^>]*\\b$name\\b".r.findFirstIn(
            body
          ).nonEmpty && index.find(name).isEmpty
      )
    val names = "(?<![\\w.@$])@?([A-Z]\\w*)\\b".r.findAllMatchIn(body).map(_.group(1)).distinct
      .filter(name => name.length > 1 && only(name) && !known(name) && !declared(name)).toVector
    names.flatMap { name =>
      val found = index.find(name)
      val here = found.exists(path => path == own + "." + name || stars.exists(star => path == star + "." + name))
      if here || index.builtIn(language, name) then None
      else Option.when(found.nonEmpty)(Missing(name, index.likely(found, present.map(_.owner))))
    }

  /** Whether something may be added without a question. A star of an unknown library may bring the name already. */
  def sure(language: Language, code: String, item: Missing, index: ClassIndex): Boolean =
    item.choices.size == 1 &&
      (!LanguageSupport.of(language).importing.classImports ||
        code.split("\n", -1).flatMap(parse).filter(found => found.star && !found.static).forall(star =>
          index.classes(star.owner).nonEmpty
        ))

  def put(language: Language, code: String, path: String, limits: StarLimits): String =
    LanguageSupport.of(language).importing.put(code, path, limits)
  private[forge] def insertLine(language: Language, code: String, text: String): String =
    insert(language, code.split("\n", -1).toVector, text)

/** Classes by their short name. */
final class ClassIndex(found: Map[String, Vector[String]], seen: Set[String] = Set.empty):
  private lazy val packages: Map[String, Set[String]] = found.toVector.flatMap((name, paths) =>
    paths.map(path => path.stripSuffix("." + name) -> name)
  ).groupMap(_._1)(_._2).view.mapValues(_.toSet).toMap
  def find(name: String): Vector[String] = found.getOrElse(name, Vector.empty)

  /** A namespace that every file sees. */
  def everywhere(owner: String): Boolean = seen(owner + ".*")
  def classes(owner: String): Set[String] = packages.getOrElse(owner, Set.empty)

  /** Classes whose name fits what was typed. Those in `own`, the project itself, come first. */
  def matching(typed: String, limit: Int, own: Set[String] = Set.empty): Vector[(String, String)] =
    val all = found.keysIterator.flatMap(name => CompletionEngine.rank(name, typed).map(name -> _)).toVector
    val sure = all.filter(_._2 < CompletionEngine.guess)
    (if sure.isEmpty then all else sure)
      .sortBy((name, fit) => (!own(name), fit, name.length, name)).take(limit).flatMap { (name, _) =>
        val paths = find(name); val first = likely(paths, Vector.empty); (first ++ paths.diff(first)).map(name -> _)
      }
  def builtIn(language: Language, name: String): Boolean =
    find(name).exists(_ == "java.lang." + name) || LanguageSupport.of(language).importing.builtIn(name)

  /** `List` means java.util.List, unless the project works with java.awt. */
  def likely(paths: Vector[String], used: Vector[String]): Vector[String] =
    def rare(path: String) = ClassIndex.rare.exists(path.startsWith) &&
      !used.exists(owner => path.startsWith(owner + ".")) && !seen(path)
    // What this project imports elsewhere is what is meant here too.
    val before = paths.filter(seen)
    if before.size == 1 then before else paths.filterNot(rare) match { case Vector() => paths; case common => common }
  def ++(more: ClassIndex.Found): ClassIndex =
    ClassIndex(
      (found.toVector ++ more.classes.map(path => path.split('.').last -> Vector(path))).groupMapReduce(_._1)(_._2)(_ ++
        _).view.mapValues(_.distinct.sorted).toMap,
      seen ++ more.imported
    )

object ClassIndex:
  /** What the files of a project declare and what they import. */
  case class Found(classes: Set[String], imported: Set[String])
  private val rare = Vector(
    "java.awt.",
    "javax.",
    "org.w3c.",
    "org.xml.",
    "org.ietf.",
    "java.rmi.",
    "java.beans.",
    "java.applet.",
    "java.lang.foreign.",
    "java.lang.classfile.",
    "java.lang.constant.",
    "java.lang.module."
  )

  val empty: ClassIndex = ClassIndex(Map.empty)
  private[forge] lazy val jdk: ClassIndex = ClassIndex(
    Using.resource(getClass.getResourceAsStream("/classes/java.txt"))(input =>
      String(input.readAllBytes(), "UTF-8")
    ).linesIterator
      .flatMap { line =>
        val parts = line.split(' '); parts.tail.map(name => name -> (parts.head + "." + name))
      }.toVector.groupMap(_._1)(_._2)
  )
  def standard(language: Language): ClassIndex = LanguageSupport.of(language).importing.standard

  private val top =
    "(?m)^(?:(?:public|internal|abstract|final|open|sealed|data|strictfp|non-sealed|value|inline|annotation|fun|enum|expect|actual)\\s+)*(?:class|interface|enum|record|object|@interface|typealias)\\s+([A-Z]\\w*)".r
  def scan(language: Language, code: String): Found = LanguageSupport.of(language).importing.scan(code)

  /** The classes a file of one-class imports declares in its package, and those it imports. */
  def scanClasses(language: Language, code: String): Found =
    val owner = "(?m)^\\s*package\\s+([\\w.]+)".r.findFirstMatchIn(code).map(_.group(1) + ".")
    val own = owner.toVector.flatMap(prefix =>
      top.findAllMatchIn(CodeText.mask(language, code)).map(prefix + _.group(1))
    ).toSet
    val imported = code.linesIterator.takeWhile(line => !line.contains('{')).flatMap(Imports.parse).filter(item =>
      !item.star && !item.static && item.name.headOption.exists(_.isUpper)
    ).map(_.path).toSet
    Found(own ++ imported, imported)

/** Parts of the standard libraries that are found by name in Go, Python and C++. */
object ImportTables:
  private val go = Vector(
    "bufio",
    "bytes",
    "cmp",
    "context",
    "errors",
    "flag",
    "fmt",
    "io",
    "log",
    "maps",
    "math",
    "os",
    "path",
    "reflect",
    "regexp",
    "runtime",
    "slices",
    "sort",
    "strconv",
    "strings",
    "sync",
    "testing",
    "time",
    "unicode",
    "compress/gzip",
    "container/heap",
    "container/list",
    "crypto/sha256",
    "database/sql",
    "encoding/base64",
    "encoding/binary",
    "encoding/csv",
    "encoding/hex",
    "encoding/json",
    "encoding/xml",
    "html/template",
    "io/fs",
    "log/slog",
    "math/big",
    "math/bits",
    "net",
    "net/http",
    "net/http/httptest",
    "net/url",
    "os/exec",
    "os/signal",
    "path/filepath",
    "sync/atomic",
    "text/tabwriter",
    "unicode/utf8"
  ).map(path => path.split('/').last -> path).toMap
  def isGo(path: String): Boolean = go.get(path.split('/').last).contains(path)
  private val python = Set(
    "abc",
    "argparse",
    "array",
    "ast",
    "asyncio",
    "base64",
    "bisect",
    "calendar",
    "collections",
    "concurrent",
    "configparser",
    "contextlib",
    "copy",
    "csv",
    "ctypes",
    "dataclasses",
    "datetime",
    "decimal",
    "difflib",
    "email",
    "enum",
    "fractions",
    "functools",
    "getpass",
    "glob",
    "gzip",
    "hashlib",
    "heapq",
    "html",
    "http",
    "importlib",
    "inspect",
    "io",
    "itertools",
    "json",
    "logging",
    "math",
    "multiprocessing",
    "operator",
    "os",
    "pathlib",
    "pickle",
    "platform",
    "pprint",
    "queue",
    "random",
    "re",
    "secrets",
    "shutil",
    "signal",
    "socket",
    "sqlite3",
    "statistics",
    "string",
    "struct",
    "subprocess",
    "sys",
    "tempfile",
    "textwrap",
    "threading",
    "time",
    "tomllib",
    "traceback",
    "types",
    "typing",
    "unittest",
    "urllib",
    "uuid",
    "warnings",
    "weakref",
    "xml",
    "zipfile",
    "zoneinfo"
  )
  private val pythonNames = Map(
    "Path" -> "pathlib",
    "dataclass" -> "dataclasses",
    "Enum" -> "enum",
    "Counter" -> "collections",
    "defaultdict" -> "collections",
    "OrderedDict" -> "collections",
    "namedtuple" -> "collections",
    "Decimal" -> "decimal",
    "Any" -> "typing",
    "Optional" -> "typing",
    "Callable" -> "typing",
    "Protocol" -> "typing",
    "TypedDict" -> "typing",
    "lru_cache" -> "functools",
    "contextmanager" -> "contextlib",
    "ABC" -> "abc",
    "abstractmethod" -> "abc",
    "timedelta" -> "datetime"
  )
  private val cpp: Map[String, String] = Vector(
    "algorithm" ->
      "sort find find_if transform accumulate_if max min max_element min_element copy copy_if reverse unique count count_if any_of all_of none_of clamp",
    "array" -> "array",
    "atomic" -> "atomic",
    "chrono" -> "chrono",
    "condition_variable" -> "condition_variable",
    "deque" -> "deque",
    "exception" -> "exception",
    "filesystem" -> "filesystem",
    "format" -> "format",
    "fstream" -> "ifstream ofstream fstream",
    "functional" -> "function bind hash",
    "future" -> "future async promise",
    "iomanip" -> "setw setprecision setfill",
    "iostream" -> "cout cin cerr endl",
    "list" -> "list",
    "map" -> "map multimap",
    "memory" -> "unique_ptr shared_ptr weak_ptr make_unique make_shared",
    "mutex" -> "mutex lock_guard unique_lock scoped_lock",
    "numeric" -> "accumulate iota gcd lcm",
    "optional" -> "optional nullopt make_optional",
    "print" -> "print println",
    "queue" -> "queue priority_queue",
    "random" -> "mt19937 random_device uniform_int_distribution uniform_real_distribution",
    "regex" -> "regex smatch regex_match regex_search",
    "set" -> "set multiset",
    "span" -> "span",
    "sstream" -> "stringstream ostringstream istringstream",
    "stack" -> "stack",
    "stdexcept" -> "runtime_error logic_error invalid_argument out_of_range",
    "string" -> "string to_string stoi stod getline",
    "string_view" -> "string_view",
    "thread" -> "thread this_thread jthread",
    "tuple" -> "tuple make_tuple tie",
    "unordered_map" -> "unordered_map",
    "unordered_set" -> "unordered_set",
    "utility" -> "pair make_pair move swap forward",
    "variant" -> "variant visit get_if",
    "vector" -> "vector"
  )
    .flatMap((header, names) => names.split(' ').map(_ -> header)).toMap

  /** The name is only used as `name.something`, so it is not a variable of the file. */
  private def isModule(masked: String, name: String) =
    s"(?<![\\w.])$name\\b(?!\\s*\\.\\s*\\w)".r.findFirstIn(masked.split("\n", -1).filterNot(line =>
      line.trim.startsWith("import ") || line.trim.startsWith("from ")
    ).mkString("\n")).isEmpty

  /** Packages of the standard library whose `name.Thing` the code uses without their import. */
  def packages(language: Language, code: String, only: String => Boolean): Vector[Imports.Missing] =
    val masked = CodeText.mask(language, code)
    val lines = code.split("\n", -1).toVector
    val present = "\"([\\w./-]+)\"".r.findAllMatchIn(Imports.block(language, code).fold("")(b =>
      lines.slice(b.first, b.last + 1).mkString("\n")
    )).map(_.group(1).split('/').last).toSet
    "(?<![\\w.])([a-z]\\w*)\\s*\\.\\s*[A-Z]".r.findAllMatchIn(masked).map(_.group(1)).distinct.filter(name =>
      only(name) && !present(name) && isModule(masked, name)
    ).flatMap(name => go.get(name).map(path => Imports.Missing(name, Vector(path)))).toVector

  /** Modules of the standard library and names from them that the code uses without their import. A choice is the whole
    * line of the import.
    */
  def modules(language: Language, code: String, only: String => Boolean): Vector[Imports.Missing] =
    val masked = CodeText.mask(language, code)
    val present = Imports.block(language, code).fold("")(b =>
      masked.split("\n", -1).slice(b.first, b.last + 1).mkString("\n")
    ) + masked.linesIterator.filter(_.trim.matches("(import|from)\\s.*")).mkString("\n")
    def absent(name: String) = only(name) && s"\\b$name\\b".r.findFirstIn(present).isEmpty
    val modules =
      "(?<![\\w.])([a-z]\\w*)\\s*\\.\\s*\\w".r.findAllMatchIn(masked).map(_.group(1)).distinct.filter(name =>
        python(name) && absent(name) && isModule(masked, name)
      ).map(name => Imports.Missing(name, Vector("import " + name)))
    val names = "(?<![\\w.])(\\w+)\\b(?!\\s*=[^=])".r.findAllMatchIn(masked).map(_.group(1)).distinct
      .filter(name =>
        pythonNames.contains(name) && absent(name) &&
          s"\\b(class|def)\\s+$name\\b|(?m)^\\s*$name\\s*=".r.findFirstIn(masked).isEmpty
      ).map(name => Imports.Missing(name, Vector(s"from ${pythonNames(name)} import $name")))
    (modules ++ names).toVector

  /** Headers of the standard library whose `std::name` the code uses without their `#include`. */
  def headers(language: Language, code: String, only: String => Boolean): Vector[Imports.Missing] =
    val masked = CodeText.mask(language, code)
    val present = "#\\s*include\\s*<([\\w/.]+)>".r.findAllMatchIn(code).map(_.group(1)).toSet
    "\\bstd::(\\w+)".r.findAllMatchIn(masked).map(_.group(1)).distinct.filter(only).flatMap(name =>
      cpp.get(name).filterNot(present).map(header => Imports.Missing(name, Vector(header)))
    ).toVector.distinctBy(_.choices)

  /** Adds the import of a package: into the list `import ( … )`, or a list is made of one import and this one. */
  def addPackage(language: Language, code: String, path: String): String =
    val lines = code.split("\n", -1).toVector
    Imports.block(language, code) match
      case Some(found) =>
        lines.indices.slice(found.first, found.last + 1).find(index =>
          lines(index).trim.matches("import\\s*\\(.*")
        ) match
          case Some(open) if !lines(open).contains(')') =>
            val end = lines.indexWhere(_.trim.startsWith(")"), open)
            val at = (open + 1 until end).find(index =>
              lines(index).trim > "\"" + path + "\"" && lines(index).trim.startsWith("\"")
            ).getOrElse(end)
            (lines.take(at) ++ Vector("\t\"" + path + "\"") ++ lines.drop(at)).mkString("\n")
          case _ if found.count == 1 && found.lines == 1 =>
            val old = lines(found.first).trim.stripPrefix("import").trim
            (lines.take(found.first) ++ Vector("import (") ++ Vector(old, "\"" + path + "\"").sorted.map("\t" + _) ++
              Vector(")") ++ lines.drop(found.first + 1)).mkString("\n")
          case _ => Imports.insertLine(language, code, "import \"" + path + "\"")
      case None => Imports.insertLine(language, code, "import \"" + path + "\"")
