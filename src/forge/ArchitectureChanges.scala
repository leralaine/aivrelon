package forge

import java.nio.file.Path
import scala.util.Try

/** The rules of `architecture.rules` that judge a change, not only the code as it is: the public API of chosen
  * packages, new libraries, and calls that block inside reactive code. A change is what differs from the base of the
  * branch in Git (`compare with <ref>`, otherwise where the branch left main).
  *
  * {{{
  * public api = shop.api, shop.model
  * api changes need a reason
  * allow api shop.api.Pay.refund : the old name stays beside the new one
  * new dependencies need a reason
  * allow dependency com.squareup.okhttp3:okhttp : the HTTP client of the team
  * no blocking calls in reactive code
  * compare with origin/main
  * }}}
  */
object ArchitectureChanges:
  case class Rules(
    api: Vector[String] = Vector.empty,
    apiRule: Option[Int] = None,
    apiAllowed: Vector[(String, String)] = Vector.empty,
    dependencyRule: Option[Int] = None,
    dependencyAllowed: Vector[(String, String)] = Vector.empty,
    blockingRule: Option[Int] = None,
    base: Option[String] = None
  ):
    def judgesChanges: Boolean = apiRule.nonEmpty || dependencyRule.nonEmpty

  private val publicApi = """public\s+api\s*=\s*(.+)""".r
  private val allowApi = """allow\s+api\s+([\w.]+)\s*(?::\s*(.*))?""".r
  private val allowDependency = """allow\s+dependency\s+([\w.:@/-]+)\s*(?::\s*(.*))?""".r
  private val compare = """compare\s+with\s+([\w./-]+)""".r

  /** Reads its own lines of the rules; the others are left to Firewall. `wrong` tells a line that is not right. */
  def parse(text: String, wrong: (Int, String) => Unit = (_, _) => ()): Rules =
    var rules = Rules()
    text.linesIterator.zipWithIndex.foreach { (row, index) =>
      val line = index + 1
      row.takeWhile(_ != '#').trim match
        case publicApi(packages) =>
          rules = rules.copy(api = rules.api ++ packages.split(",").map(_.trim.stripSuffix(".*")).filter(_.nonEmpty))
        case "api changes need a reason"          => rules = rules.copy(apiRule = Some(line))
        case "new dependencies need a reason"     => rules = rules.copy(dependencyRule = Some(line))
        case "no blocking calls in reactive code" => rules = rules.copy(blockingRule = Some(line))
        case allowApi(name, reason)               =>
          if reason == null || reason.isBlank then wrong(line, "An exception needs its reason after a colon")
          else rules = rules.copy(apiAllowed = rules.apiAllowed :+ (name -> reason.trim))
        case allowDependency(name, reason) =>
          if reason == null || reason.isBlank then wrong(line, "An exception needs its reason after a colon")
          else rules = rules.copy(dependencyAllowed = rules.dependencyAllowed :+ (name -> reason.trim))
        case compare(ref) => rules = rules.copy(base = Some(ref))
        case _            => ()
    }
    if rules.apiRule.nonEmpty && rules.api.isEmpty then
      wrong(rules.apiRule.get, "Name the packages of the public API first: public api = shop.api")
    rules

  /** Whether Firewall should leave this line to these rules. */
  def known(line: String): Boolean =
    val bare = line.takeWhile(_ != '#').trim
    Vector(publicApi, allowApi, allowDependency, compare).exists(_.matches(bare)) ||
    Set("api changes need a reason", "new dependencies need a reason", "no blocking calls in reactive code")(bare)

  private def diagnostic(file: String, line: Int, column: Int, message: String, suggestion: String) =
    Diagnostic(line, column, message, suggestion, None, "architecture", warning = false, file = Some(file))

  // ---- the public API

  /** A public declaration of a Java or Kotlin file: the type it is in and the declaration without spaces or body. */
  case class Declaration(owner: String, text: String, line: Int)

  private val javaPublic =
    """(?m)^[ \t]*((?:@\w+(?:\([^)]*\))?\s+)*public\s+(?:(?:static|final|abstract|default|synchronized|sealed|non-sealed|strictfp)\s+)*[^;{=]*?)(?:\{|;|=)""".r
  private val kotlinHidden = """(?<![\w])(private|internal|protected)(?![\w])""".r
  private val kotlinDeclaration =
    """(?m)^[ \t]*((?:@\w+(?:\([^)]*\))?\s+)*(?:(?:public|open|abstract|final|sealed|data|value|inline|suspend|override|operator|infix|const|lateinit|private|internal|protected|annotation|enum|inner|companion)\s+)*(?:fun|class|interface|object|val|var|typealias)\s[^{=\n]*)""".r
  private val typeName = """(?:class|interface|record|enum|object)\s+([A-Za-z_]\w*)""".r

  /** The public declarations of a file, in the order of the text. Comments and strings do not count. */
  def declarations(name: String, code: String): Vector[Declaration] =
    val kotlin = name.endsWith(".kt") || name.endsWith(".kts")
    val bare = Firewall.bare(code, kotlin)
    val pack = """(?m)^\s*package\s+([\w.]+)""".r.findFirstMatchIn(bare).map(_.group(1) + ".").getOrElse("")
    val file = name.substring(name.lastIndexOf('/') + 1).takeWhile(_ != '.')
    val found =
      if kotlin then
        val local = kotlinLocal(bare)
        kotlinDeclaration.findAllMatchIn(bare).filter(found =>
          kotlinHidden.findFirstIn(found.group(1)).isEmpty && !local(found.start(1))
        ).toVector
      else javaPublic.findAllMatchIn(bare).toVector
    // Each with its place, so that the members of an interface fall under it in the order of the text.
    val placed = found.map(one =>
      one.start(1) -> (if kotlin then kotlinWhole(bare, one.start(1), one.group(1)) else one.group(1))
    ) ++
      (if kotlin then Vector.empty else javaInterfaceMembers(bare))
    var owner = pack + file
    placed.sortBy(_._1).map { (at, written) =>
      val text = written.replaceAll("@\\w+(\\([^)]*\\))?\\s+", "").replaceAll("\\s+", " ").trim
      typeName.findFirstMatchIn(text).foreach(kind => owner = pack + kind.group(1))
      Declaration(owner, text, bare.substring(0, at).count(_ == '\n') + 1)
    }

  /** The blocks of code in braces: where each opens and closes, and what stands before its brace since the last brace
    * or semicolon (not since the line end: the parameters of a class may take several lines).
    */
  private def blocks(bare: String): Vector[(Int, Int, String)] =
    val opened = scala.collection.mutable.Stack.empty[(Int, String)]
    val found = Vector.newBuilder[(Int, Int, String)]
    var statement = 0
    for (char, at) <- bare.zipWithIndex do
      char match
        case '{' =>
          opened.push(at -> bare.substring(statement, at))
          statement = at + 1
        case '}' =>
          if opened.nonEmpty then
            val (start, head) = opened.pop()
            found += ((start, at, head))
          statement = at + 1
        case ';' => statement = at + 1
        case _   => ()
    found.result()

  /** A Kotlin declaration to the end of its parameters: a default value has `=` in it, and parameters may take several
    * lines, so what the pattern found stops too early. After the parameters it ends at a body, an `=` or the line end.
    */
  private def kotlinWhole(bare: String, start: Int, found: String): String =
    if found.count(_ == '(') <= found.count(_ == ')') then found
    else
      var (at, depth, opened) = (start, 0, false)
      while at < bare.length && !(opened && depth == 0 && "{=\n".contains(bare(at))) do
        bare(at) match
          case '(' =>
            depth += 1
            opened = true
          case ')' => depth -= 1
          case _   => ()
        at += 1
      bare.substring(start, at)

  private val typeHead = """\b(class|interface|object)\b""".r

  /** Whether a place of Kotlin code lies inside a function, an init block, a lambda or a type that is not public: what
    * is declared there is not public API, whatever it says of itself. A block is the body of a type when what stands
    * before its brace declares a class, an interface or an object.
    */
  private def kotlinLocal(bare: String): Int => Boolean =
    val code = blocks(bare).filter((_, _, head) => typeHead.findFirstIn(head).isEmpty || hiddenType(head))
    at => code.exists((start, end, _) => start < at && at < end)

  /** A type that is private, internal or protected keeps its members out of the public API too: the line that declares
    * it is read, not what stood before it.
    */
  private def hiddenType(head: String): Boolean =
    typeHead.findAllMatchIn(head).toVector.lastOption.exists { kind =>
      val line = head.substring(head.lastIndexOf('\n', kind.start) + 1, kind.start)
      kotlinHidden.findFirstIn(line).nonEmpty
    }

  private val javaMember =
    """(?m)^[ \t]*((?:@\w+(?:\([^)]*\))?\s+)*(?:(?:static|default|abstract|final)\s+)*(?:<[^>]*>\s*)?[\w.$]+(?:<[^;{=()]*>)?(?:\[\])*\s+[A-Za-z_$][\w$]*\s*(?:\([^)]*\)[^;{=]*)?)(?:;|\{|=)""".r

  /** The members of a public Java interface that say nothing of themselves: they are public all the same. Each is told
    * with `public` before it, as if written so, and with its place in the text.
    */
  private def javaInterfaceMembers(bare: String): Vector[(Int, String)] =
    val all = blocks(bare)
    val interfaces = all.filter((_, _, head) =>
      """\binterface\b""".r.findFirstIn(head).nonEmpty &&
        """\bpublic\b""".r.findFirstIn(head).nonEmpty
    )
    def innermost(at: Int) = all.filter((start, end, _) => start < at && at < end).maxByOption(_._1)
    javaMember.findAllMatchIn(bare).toVector.flatMap { one =>
      val text = one.group(1)
      val words = text.replaceAll("@\\w+(\\([^)]*\\))?\\s+", "")
      Option.when(
        innermost(one.start(1)).exists(interfaces.contains) &&
          !"""^\s*(public|private|protected|return|throw|new|else)\b""".r.findFirstIn(words).nonEmpty
      )(one.start(1) -> ("public " + words.trim))
    }

  private def within(name: String, prefix: String) = name == prefix || name.startsWith(prefix + ".")

  /** What was taken away or changed in the public API since the base. A new declaration only adds and is no change. */
  def apiChanges(rules: Rules, file: String, before: Option[String], now: Option[String]): Vector[Diagnostic] =
    if rules.apiRule.isEmpty || !(file.endsWith(".java") || file.endsWith(".kt")) then Vector.empty
    else
      val old = before.toVector.flatMap(declarations(file, _))
      val fresh = now.toVector.flatMap(declarations(file, _))
      val inApi = (old ++ fresh).exists(one => rules.api.exists(within(one.owner, _)))
      if !inApi then Vector.empty
      else
        val kept = fresh.map(one => one.owner -> one.text).toSet
        // The name after the keyword (Kotlin, and types of Java), the one before the parameters, or the last word.
        def nameOf(one: Declaration) =
          """(?:fun|class|interface|object|record|enum|val|var|typealias)\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?([A-Za-z_]\w*)""".r
            .findFirstMatchIn(one.text).map(_.group(1))
            .orElse("""([A-Za-z_]\w*)\s*\(""".r.findFirstMatchIn(one.text).map(_.group(1)))
            .orElse("""([A-Za-z_]\w*)\s*$""".r.findFirstMatchIn(one.text).map(_.group(1)))
            .getOrElse("")
        old.filterNot(one => kept(one.owner -> one.text)).filterNot { one =>
          val full = one.owner + "." + nameOf(one)
          rules.apiAllowed.exists((allowed, _) => within(full, allowed) || within(one.owner, allowed))
        }.map { one =>
          // A declaration of the same name that stays is a change; none is a removal.
          val now =
            fresh.find(other => other.owner == one.owner && nameOf(other) == nameOf(one) && nameOf(one).nonEmpty)
          diagnostic(
            file,
            now.fold(1)(_.line),
            1,
            now.fold(s"The public API lost ${one.owner}: ${one.text}")(changed =>
              s"The public API changed in ${one.owner}: ${one.text} → ${changed.text}"
            ) + s" (${Firewall.file} line ${rules.apiRule.get})",
            "Keep the old declaration beside the new one, or write: allow api " + one.owner + " : the reason"
          )
        }

  // ---- new libraries

  /** The outer inline tables of a line of TOML, each without its braces and without the tables inside it. Braces in
    * strings are text.
    */
  private[forge] def tables(row: String): Vector[String] =
    val found = Vector.newBuilder[String]
    val table = StringBuilder()
    var depth = 0
    var quoted = false
    var at = 0
    while at < row.length do
      val char = row(at)
      if quoted then
        if depth == 1 then table.append(char)
        if char == '\\' && at + 1 < row.length then
          if depth == 1 then table.append(row(at + 1))
          at += 1
        else if char == '"' then quoted = false
      else if char == '"' then
        quoted = true
        if depth == 1 then table.append(char)
      else if char == '{' then depth += 1
      else if char == '}' && depth > 0 then
        depth -= 1
        if depth == 0 then
          found += table.toString
          table.clear()
      else if depth == 1 then table.append(char)
      at += 1
    found.result()

  /** The libraries a build file asks for, each with the line where it stands. */
  def dependencies(file: String, text: String): Vector[(String, Int)] =
    val name = file.substring(file.lastIndexOf('/') + 1)
    val lines = text.linesIterator.toVector
    def each(pattern: scala.util.matching.Regex, make: scala.util.matching.Regex.Match => String) =
      lines.zipWithIndex.flatMap((row, index) => pattern.findAllMatchIn(row).map(found => make(found) -> (index + 1)))
    name match
      case "pom.xml" =>
        val all =
          """(?s)<dependency>.*?<groupId>\s*([^<\s]+)\s*</groupId>.*?<artifactId>\s*([^<\s]+)\s*</artifactId>""".r
        all.findAllMatchIn(text).map(found =>
          s"${found.group(1)}:${found.group(2)}" -> (text.substring(0, found.start).count(_ == '\n') + 1)
        ).toVector
      case "build.gradle" | "build.gradle.kts" =>
        each("""["']([\w.-]+):([\w.-]+)(?::[^"']*)?["']""".r, found => s"${found.group(1)}:${found.group(2)}")
      case "libs.versions.toml" =>
        // An inline table may name its keys in any order, and hold tables of its own:
        // `{ version = { ref = "v" }, name = "core", group = "org.demo" }`.
        val key = """([\w.-]+)\s*=\s*"([^"]*)"""".r
        each("""module\s*=\s*"([\w.-]+):([\w.-]+)"""".r, found => s"${found.group(1)}:${found.group(2)}") ++
          lines.zipWithIndex.flatMap((row, index) =>
            ArchitectureChanges.tables(row).flatMap { table =>
              val keys = key.findAllMatchIn(table).map(found => found.group(1) -> found.group(2)).toMap
              for group <- keys.get("group"); name <- keys.get("name") yield s"$group:$name" -> (index + 1)
            }
          )
      case "package.json" =>
        Try {
          val json = com.google.gson.JsonParser.parseString(text).getAsJsonObject
          Vector("dependencies", "devDependencies", "optionalDependencies", "peerDependencies").flatMap(section =>
            Option(json.getAsJsonObject(section)).toVector.flatMap(_.keySet().toArray.map(_.toString))
          ).distinct.map(dep => dep -> (lines.indexWhere(_.contains("\"" + dep + "\"")) + 1).max(1))
        }.getOrElse(Vector.empty)
      case "requirements.txt" =>
        each("""^\s*([A-Za-z0-9][A-Za-z0-9._-]*)""".r, _.group(1).toLowerCase)
      case "go.mod" =>
        each("""^\s*(?:require\s+)?([\w.-]+\.[a-z]{2,}/[\w./-]+)\s+v""".r, _.group(1))
      case "Cargo.toml" =>
        var inside = false
        lines.zipWithIndex.flatMap { (row, index) =>
          if row.trim.startsWith("[") then
            inside = row.contains("dependencies")
            None
          else if inside then """^\s*([\w-]+)\s*=""".r.findFirstMatchIn(row).map(_.group(1) -> (index + 1))
          else None
        }
      case other if other.endsWith(".csproj") || other.endsWith(".fsproj") =>
        each("""<PackageReference\s+Include\s*=\s*"([^"]+)"""".r, _.group(1))
      case _ => Vector.empty

  def isBuildFile(file: String): Boolean =
    val name = file.substring(file.lastIndexOf('/') + 1)
    Set(
      "pom.xml",
      "build.gradle",
      "build.gradle.kts",
      "libs.versions.toml",
      "package.json",
      "requirements.txt",
      "go.mod",
      "Cargo.toml"
    )(
      name
    ) || name.endsWith(".csproj") || name.endsWith(".fsproj")

  /** The libraries that came since the base, each without an exception that gives its reason. */
  def newDependencies(rules: Rules, file: String, before: Option[String], now: String): Vector[Diagnostic] =
    if rules.dependencyRule.isEmpty || !isBuildFile(file) then Vector.empty
    else
      val old = before.toVector.flatMap(dependencies(file, _)).map(_._1).toSet
      dependencies(file, now).filterNot((dep, _) => old(dep))
        .filterNot((dep, _) => rules.dependencyAllowed.exists(_._1 == dep))
        .distinctBy(_._1)
        .map((dep, line) =>
          diagnostic(
            file,
            line,
            1,
            s"A new library: $dep (${Firewall.file} line ${rules.dependencyRule.get})",
            s"Write why the project needs it: allow dependency $dep : the reason"
          )
        )

  // ---- blocking in reactive code

  private val reactive =
    """(?<![\w.])import\s+(reactor\.core|io\.reactivex|org\.reactivestreams|kotlinx\.coroutines\.flow|io\.smallrye\.mutiny)""".r
  private val blocking =
    """\.(block|blockFirst|blockLast|blockOptional|blockingGet|blockingFirst|blockingLast|blockingSingle|blockingIterable|blockingSubscribe|blockingForEach)\s*\(|\bThread\s*\.\s*sleep\s*\(|\brunBlocking\s*[({]|\.await\s*\(\s*\)\s*\.\s*indefinitely\s*\(""".r

  /** A call that waits, in a file of code that uses a reactive library. Tests may wait. */
  def blockingCalls(rules: Rules, file: String, code: String): Vector[Diagnostic] =
    if rules.blockingRule.isEmpty || AffectedTests.isTest(file) || !(file.endsWith(".java") || file.endsWith(".kt"))
    then Vector.empty
    else
      val bare = Firewall.bare(code, file.endsWith(".kt"))
      if reactive.findFirstIn(bare).isEmpty then Vector.empty
      else
        bare.linesIterator.zipWithIndex.flatMap((row, index) =>
          blocking.findAllMatchIn(row).map(found =>
            diagnostic(
              file,
              index + 1,
              found.start + 1,
              s"A call that waits, in reactive code: ${found.matched.trim.stripSuffix("(").stripSuffix("{").trim} (${Firewall.file} line ${rules.blockingRule.get})",
              "Go on in the chain with flatMap, map or zip instead of waiting for the value"
            )
          )
        ).toVector

  // ---- against Git

  /** Where the branch left main, or the ref the rules name; None when the project is not in Git. */
  def base(root: Path, ref: Option[String]): Option[String] =
    def git(args: String*) =
      Try(ToolRun(Vector("git") ++ args, root).result()).toOption.filter(_.exit == 0).map(_.output.trim)
    git("rev-parse", "--is-inside-work-tree").filter(_ == "true").flatMap { _ =>
      val wanted = ref.toVector ++ Vector("origin/main", "main", "origin/master", "master")
      wanted.iterator.flatMap(one => git("merge-base", "HEAD", one)).nextOption().orElse(git("rev-parse", "HEAD"))
    }

  /** A file as the base has it; None when it was not there. */
  def at(root: Path, base: String, file: String): Option[String] =
    Try(ToolRun(Vector("git", "show", s"$base:$file"), root).result()).toOption.filter(_.exit == 0).map(_.output)

  /** The files of the project that were there at the base and are gone now, committed or not. */
  def deleted(root: Path, base: String): Vector[String] =
    Try(ToolRun(
      Vector("git", "diff", "--name-only", "--relative", "--no-renames", "--diff-filter=D", base),
      root
    ).result())
      .toOption.filter(_.exit == 0).toVector.flatMap(_.output.linesIterator.map(_.trim).filter(_.nonEmpty))

  /** All the rules of changes against the files. `text` gives the code of a file now. */
  def check(
    root: Path,
    rules: Rules,
    files: Vector[String],
    text: String => Option[String],
    before: Option[String => Option[String]] = None
  ): Vector[Diagnostic] =
    val blocked = files.flatMap(file => text(file).toVector.flatMap(blockingCalls(rules, file, _)))
    if !rules.judgesChanges then blocked
    else
      val found = if before.isEmpty then base(root, rules.base) else None
      val old = before.map(Right(_)).getOrElse(
        found.toRight("not in Git").map(found => (file: String) => at(root, found, file))
      )
      // A source file deleted since the base takes its public declarations with it: it is judged as well.
      val judged = files ++ found.toVector.flatMap(deleted(root, _)).filter(file =>
        (file.endsWith(".java") || file.endsWith(".kt")) && !files.contains(file)
      )
      old match
        case Left(_) =>
          blocked :+ Diagnostic(
            rules.apiRule.orElse(rules.dependencyRule).get,
            1,
            "Changes of the public API and new libraries are judged against Git, and this project is not in Git",
            "Put the project into Git, or take these rules away",
            None,
            "architecture",
            warning = true,
            file = Some(Firewall.file)
          )
        case Right(read) =>
          blocked ++ judged.flatMap { file =>
            val now = text(file)
            val was = read(file)
            apiChanges(rules, file, was, now) ++ now.toVector.flatMap(newDependencies(rules, file, was, _))
          }
