package forge

/** Looks for mistakes that compile and show up only while the program runs: leaks, lazy loading of Hibernate and their
  * kind. It reads the text of the files. It finds likely places, not all of them, and it can be wrong.
  */
object Analyzer:
  case class Source(name: String, language: Language, text: String)

  /** Reads the files of the languages that share it. `all` is every file given, the settings of Spring included. */
  trait Reader:
    def find(files: Vector[Source], all: Vector[Source]): Vector[Diagnostic]

  /** Whether Analyze Project and the agents read the files of a language. */
  def reads(language: Language): Boolean = LanguageSupport.of(language).diagnostics.analyzed

  /** Each file goes to the reader of its language; a file of a language without one is only there to be looked up. */
  def find(files: Vector[Source]): Vector[Diagnostic] =
    val read = files.flatMap(file => LanguageSupport.of(file.language).diagnostics.analyzer.map(_ -> file))
    read.map(_._1).distinct.flatMap(reader => reader.find(read.collect { case (`reader`, file) => file }, files))
      .distinctBy(found => (found.file, found.line, found.message)).sortBy(found => (found.file, found.line))

  /** The languages of the JVM: leaks, habits that bite and lazy loading of Hibernate, and what the parser of each
    * compiler finds.
    */
  object Jvm extends Reader:
    def find(files: Vector[Source], all: Vector[Source]): Vector[Diagnostic] =
      val jvm = files.map(file => Parsed(file, dialect(file.language)))
      val entities = jvm.flatMap(entitiesOf).map(entity => entity.name -> entity).toMap
      // Each language is read by the parser of its compiler. Where that is not possible, and where one language uses
      // entities written in another, the simpler check of the text is left.
      val open = OpenInView.on(all)
      val byParser = files.groupBy(_.language).map((language, mine) =>
        language -> dialect(language).lazyLoading(mine, open)
      )
      def followed(file: Parsed) = byParser.get(file.source.language).flatten.nonEmpty
      val (javac, others) = files.partition(file => dialect(file.language).javac)
      jvm.flatMap(file => leaks(file) ++ habits(file) ++ hibernate(file, entities, followed(file))) ++
        byParser.values.flatMap(_.getOrElse(Vector.empty)) ++ JavaCode.problems(javac, others)

    private def dialect(language: Language): JvmAnalysis =
      LanguageSupport.of(language).diagnostics.jvm.getOrElse(JvmAnalysis((_, _) => None))

  /** Python: routes of FastAPI and files opened and never closed. */
  object Python extends Reader:
    def find(files: Vector[Source], all: Vector[Source]): Vector[Diagnostic] = files.flatMap(python)

  /** JavaScript and TypeScript: listeners and timers that are added and never removed. */
  object Scripts extends Reader:
    def find(files: Vector[Source], all: Vector[Source]): Vector[Diagnostic] = files.flatMap(script)

  /** The code with comments and the insides of strings blanked out, so that places stay where they were. */
  private[forge] def blank(code: String): String =
    val result = new StringBuilder(code)
    """(?s)//[^\n]*|/\*.*?\*/|""\".*?""\"|"(?:\\.|[^"\\\n])*+"|'(?:\\.|[^'\\\n])'""".r.findAllMatchIn(code).foreach {
      found =>
        val quoted = code(found.start) == '"' || code(found.start) == '\''
        val (from, to) = if quoted then (found.start + 1, found.end - 1) else (found.start, found.end)
        for i <- from until to if code(i) != '\n' do result(i) = ' '
    }
    result.toString

  /** A block in braces with what stands before it: a method or a class. */
  private case class Block(header: String, name: String, isClass: Boolean, start: Int, open: Int, close: Int):
    def has(annotation: String) = ("@" + annotation + "\\b").r.findFirstIn(header).nonEmpty

  private final class Parsed(val source: Source, val dialect: JvmAnalysis):
    val code: String = blank(source.text)
    val blocks: Vector[Block] =
      val found = Vector.newBuilder[Block]
      var stack = List.empty[(Int, Int)]
      var after = 0
      var parens = 0
      for i <- code.indices do
        code(i) match
          case '(' => parens += 1
          case ')' => parens -= 1
          case '{' =>
            stack = (after, i) :: stack
            after = i + 1
          case '}' =>
            stack match
              case (start, open) :: rest =>
                stack = rest
                val header = code.substring(start, open)
                """\b(?:class|object|interface|record|enum)\s+(\w+)""".r.findFirstMatchIn(header) match
                  case Some(kind) => found += Block(header, kind.group(1), true, start, open, i)
                  case None       => method(header).foreach(name => found += Block(header, name, false, start, open, i))
              case Nil =>
            after = i + 1
          case ';' if parens <= 0 => after = i + 1
          case _                  =>
      found.result()
    private def method(header: String): Option[String] =
      val kotlin = """\bfun\s+(?:<[^>]*>\s*)?(?:[\w.]+\.)?(\w+)\s*\(""".r.findFirstMatchIn(header).map(_.group(1))
      kotlin.orElse {
        val trimmed = header.replaceAll("""\s*\bthrows\s+[\w.,\s]+$""", "").trim
        if !trimmed.endsWith(")") then None
        else
          var depth = 0
          var i = trimmed.length - 1
          while i >= 0 && { if trimmed(i) == ')' then depth += 1 else if trimmed(i) == '(' then depth -= 1; depth != 0 }
          do i -= 1
          """(\w+)\s*$""".r.findFirstMatchIn(trimmed.substring(
            0,
            i.max(0)
          )).map(_.group(1)).filterNot(Set("if", "for", "while", "switch", "catch", "synchronized", "when", "try"))
      }
    def methods: Vector[Block] = blocks.filterNot(_.isClass)
    def classes: Vector[Block] = blocks.filter(_.isClass)
    def around(block: Block): Option[Block] =
      classes.filter(outer => outer.open < block.open && outer.close > block.close).maxByOption(_.open)
    def body(block: Block): String = code.substring(block.open, block.close + 1)
    def line(at: Int): Int = code.substring(0, at).count(_ == '\n') + 1
    def report(at: Int, message: String, suggestion: String): Diagnostic =
      Diagnostic(
        line(at),
        at - code.lastIndexOf('\n', at),
        message,
        suggestion,
        None,
        "analyzer",
        warning = true,
        file = Some(source.name)
      )

  // ---- leaks ----

  private val opened =
    ("""(?:\b(?:var|val)\s+(\w+)(?:\s*:\s*[\w.<>?]+)?|\b[A-Z][\w.]*(?:<[^=;()]*>)?\s+(\w+))\s*=\s*""" +
      """(new\s+(?:java\.io\.)?(?:FileInputStream|FileOutputStream|FileReader|FileWriter|BufferedReader|BufferedWriter|PrintWriter|Scanner|Socket|ServerSocket|RandomAccessFile|ObjectInputStream|ObjectOutputStream|InputStreamReader|ZipFile|JarFile)\b|""" +
      """(?:FileInputStream|FileOutputStream|FileReader|FileWriter|BufferedReader|Scanner|Socket)\s*\(|""" +
      """Files\s*\.\s*(?:lines|walk|list|newInputStream|newOutputStream|newBufferedReader|newBufferedWriter)\s*\(|""" +
      """[\w.()]+\.(?:getConnection|prepareStatement|createStatement|executeQuery|openStream|openSession)\s*\()""").r

  private def leaks(file: Parsed): Vector[Diagnostic] =
    val code = file.code
    val resources = file.methods.flatMap { method =>
      val body = file.body(method)
      opened.findAllMatchIn(body).flatMap { found =>
        val name = Option(found.group(1)).getOrElse(found.group(2))
        val at = method.open + found.start
        val rest = body.substring(found.start)
        val statement = rest.takeWhile(ch => ch != ';' && ch != '\n')
        val escaped = java.util.regex.Pattern.quote(name)
        val closed =
          s"\\b$escaped\\s*\\??\\.\\s*(?:close|use)\\b|\\breturn\\s+$escaped\\b|\\btry\\s*\\(\\s*$escaped\\b|=\\s*$escaped\\s*[;\\n]".r.findFirstIn(
            body
          ).nonEmpty
        // Inside the round brackets of try the resource closes by itself.
        val before = body.substring(0, found.start)
        val inTry = """\btry\s*\(""".r.findAllMatchIn(before).toVector.lastOption.exists(t =>
          before.substring(t.end).foldLeft(1)((depth, ch) =>
            if depth == 0 then 0 else if ch == '(' then depth + 1 else if ch == ')' then depth - 1 else depth
          ) > 0
        )
        Option.when(!closed && !inTry && !statement.contains("System.in") && !statement.contains(".use"))(
          file.report(
            at + found.matched.indexOf(name),
            s"'$name' is opened and never closed",
            "Open it in try (…) or with .use { }"
          )
        )
      }
    }
    val text = code
    def never(
      name: String,
      calls: String
    ) = ("\\b" + name + "\\s*\\.\\s*(?:" + calls + ")\\s*\\(").r.findFirstIn(text).isEmpty
    val growing =
      """\bstatic\s+(?:final\s+)?(?:[\w.]*(?:Map|List|Set|Queue|Deque|Collection))\s*<[^=;]*>\s+(\w+)\s*=\s*new\s+(?!Weak)[\w.]*""".r.findAllMatchIn(
        text
      )
        .filter(found =>
          !never(found.group(1), "put|add|addAll|putAll|putIfAbsent|computeIfAbsent|offer|push") &&
            never(found.group(1), "remove|removeIf|clear|poll|pop|evict")
        )
        .map(found =>
          file.report(
            found.start(1),
            s"The static collection '${found.group(1)}' only grows",
            "Remove what is not needed, or use a cache with a limit"
          )
        ).toVector
    val pools = """\b(\w+)\s*=\s*Executors\s*\.\s*new\w+\s*\(""".r.findAllMatchIn(text)
      .filter(found =>
        never(found.group(1), "shutdown|shutdownNow|close") &&
          !(("try\\s*\\([^)]*\\b" + found.group(1) + "\\s*=").r.findFirstIn(text).nonEmpty)
      )
      .map(found =>
        file.report(
          found.start(1),
          s"The threads of '${found.group(1)}' are never stopped",
          "Call shutdown() when the work is done"
        )
      ).toVector
    val locals = """\bThreadLocal\s*<[^=;]*>\s+(\w+)\b""".r.findAllMatchIn(text)
      .filter(found => !never(found.group(1), "set") && never(found.group(1), "remove"))
      .map(found =>
        file.report(
          found.start(1),
          s"The ThreadLocal '${found.group(1)}' is set and never removed",
          "Call remove() in a finally block"
        )
      ).toVector
    resources ++ growing ++ pools ++ locals

  // ---- habits that bite ----

  private def habits(file: Parsed): Vector[Diagnostic] =
    val transactional = file.methods.filter(_.has("Transactional"))
    val ignored = transactional.filter(method =>
      """\b(?:private|static)\b""".r.findFirstIn(method.header).nonEmpty
    ).map(method =>
      file.report(
        method.open,
        s"@Transactional on '${method.name}' is ignored: Spring does not see private and static methods",
        "Make the method public"
      )
    )
    val own =
      for
        target <- transactional
        outer <- file.around(target).toVector
        caller <- file.methods if caller.open != target.open && !caller.has("Transactional") &&
          !outer.has("Transactional") && file.around(caller).contains(outer)
        call <- ("(?<![\\w.])(?:this\\s*\\.\\s*)?" + target.name + "\\s*\\(").r.findAllMatchIn(file.body(caller))
      yield file.report(
        caller.open + call.start,
        s"'${target.name}' is called from its own class, so its @Transactional does nothing here",
        "Call it from another bean, or make the caller @Transactional"
      )
    val compared = if !file.dialect.identity then Vector.empty
    else
      """[\w)\]]\s*(==|!=)\s*"|"\s*(==|!=)\s*[\w(]""".r.findAllMatchIn(file.code).map(found =>
        file.report(
          found.start + found.matched.indexWhere(ch => ch == '=' || ch == '!'),
          "Strings are compared with == or !=, which looks at the objects and not at the letters",
          "Use equals()"
        )
      ).toVector
    val swallowed = """\bcatch\s*\([^()]*\)\s*\{\s*\}""".r.findAllMatchIn(file.code)
      // A comment inside says that it is meant.
      .filter(found => file.source.text.substring(found.start, found.end).matches("(?s).*\\{\\s*\\}"))
      .map(found => file.report(found.start, "An error is caught and thrown away", "Log it or pass it on")).toVector
    // @Async and the cache work through the same proxy of Spring as @Transactional does.
    val proxied =
      for
        mark <- Vector("Async", "Cacheable", "CacheEvict", "CachePut")
        target <- file.methods if target.has(mark)
        outer <- file.around(target).toVector
        warning <- Option.when("""\bprivate\b""".r.findFirstIn(target.header).nonEmpty)(
          file.report(
            target.open,
            s"@$mark on '${target.name}' is ignored: Spring does not see private methods",
            "Make the method public"
          )
        ).toVector ++
          file.methods.filter(caller => caller.open != target.open && file.around(caller).contains(outer)).flatMap(
            caller =>
              ("(?<![\\w.])(?:this\\s*\\.\\s*)?" + target.name + "\\s*\\(").r.findAllMatchIn(file.body(caller)).map(
                call =>
                  file.report(
                    caller.open + call.start,
                    s"'${target.name}' is called from its own class, so its @$mark does nothing here",
                    "Call it from another bean"
                  )
              )
          )
      yield warning
    ignored ++ own ++ proxied ++ compared ++ swallowed

  // ---- Hibernate ----

  private case class Lazy(field: String, hidden: Boolean, many: Boolean)
  private case class Entity(name: String, lazyFields: Vector[Lazy])

  /** A class may have nothing but the round brackets of its constructor, without a block in braces. */
  private def constructorOnly(file: Parsed): Vector[(String, String)] =
    if !file.dialect.constructorOnly then Vector.empty
    else
      """@Entity\b[^{};]*?\bclass\s+(\w+)\s*\(""".r.findAllMatchIn(file.code).map { found =>
        var depth = 1
        var i = found.end
        while i < file.code.length && depth > 0 do
          if file.code(i) == '(' then depth += 1 else if file.code(i) == ')' then depth -= 1
          i += 1
        found.group(1) -> file.code.substring(found.end - 1, i)
      }.toVector

  private def entitiesOf(file: Parsed): Vector[Entity] =
    (file.classes.filter(_.has("Entity")).map(block => block.name -> file.body(block)) ++
      constructorOnly(file)).distinctBy(_._1).map { (name, body) =>
      val fields =
        """@(OneToMany|ManyToMany|ElementCollection|ManyToOne|OneToOne)\b(\s*\([^)]*\))?((?:\s*@[\w.:]+(?:\s*\([^)]*\))?)*)\s*(?:(?:private|protected|public|final|lateinit|open|var|val)\s+)*(?:(?:var|val)\s+(\w+)\s*:|[\w.]+(?:\s*<[^;=]*>)?\??\s+(\w+)\b)""".r
      val lazyOnes = fields.findAllMatchIn(body).flatMap { found =>
        val settings = Option(found.group(2)).getOrElse("")
        val many = !found.group(1).endsWith("ToOne")
        val isLazy = if many then !settings.contains("EAGER") else settings.contains("LAZY")
        val before = body.substring(0, found.start)
        val annotations = before.substring(before.lastIndexWhere(ch => ch == ';' || ch == '{' || ch == ',') + 1) +
          Option(found.group(3)).getOrElse("")
        Option.when(isLazy)(Lazy(
          Option(found.group(4)).getOrElse(found.group(5)),
          annotations.contains("JsonIgnore") || annotations.contains("ToString.Exclude"),
          many
        ))
      }.toVector
      Entity(name, lazyOnes)
    }.filter(_.lazyFields.nonEmpty)

  private def hibernate(file: Parsed, entities: Map[String, Entity], followed: Boolean): Vector[Diagnostic] =
    if entities.isEmpty then Vector.empty
    else
      val names = entities.keys.map(java.util.regex.Pattern.quote).mkString("|")
      def used = file.methods.flatMap { method =>
        val outer = file.around(method)
        val safe = method.has("Transactional") || outer.exists(c => c.has("Transactional") || c.has("Entity")) ||
          """Hibernate\s*\.\s*initialize|EntityGraph|(?i)join\s+fetch""".r.findFirstIn(method.header +
            file.body(method)).nonEmpty
        if safe then Vector.empty
        else
          val whole = method.header + file.body(method)
          def declared(pattern: String) =
            pattern.r.findAllMatchIn(whole).map(found => found.group(1) -> found.group(2)).toVector
          // (variable, entity) from parameters, local variables, loops and what a repository of the entity answers.
          val typed = declared(s"\\b($names)\\s+(\\w+)\\s*(?==(?!\\s*new\\b)|[),:;])").map(_.swap) ++
            declared(s"\\b(\\w+)\\s*:\\s*($names)\\b(?!\\s*=\\s*$names\\()") ++
            s"\\b(?:var|val)\\s+(\\w+)\\s*=\\s*\\w*?(?i:($names))(?i:repository|repo|dao)\\s*\\.\\s*(?:findById|getById|findOne|getOne|getReferenceById|findBy\\w+)\\b".r
              .findAllMatchIn(whole).flatMap(found =>
                entities.keys.find(_.equalsIgnoreCase(found.group(2))).map(found.group(1) -> _)
              ).toVector
          val body = file.body(method)
          typed.distinct.flatMap { (variable, entity) =>
            entities(entity).lazyFields.flatMap { field =>
              val getter = "get" + field.field.capitalize
              // Asking only for the id of one linked object needs no session.
              val access =
                ("\\b" + variable + "\\s*(?:!!|\\?)?\\.\\s*(?:" + getter + "\\s*\\(\\s*\\)|" +
                  (if file.dialect.properties then field.field + "\\b" else "(?!)") +
                  ")(?!\\s*(?:!!|\\?)?\\.\\s*(?:getId\\s*\\(|id\\b))").r
              access.findFirstMatchIn(body).map(found =>
                file.report(
                  method.open + found.start,
                  s"LazyInitializationException is likely: $entity.${field.field} is loaded lazily and '${method.name}' has no @Transactional",
                  "Add @Transactional, or load it with JOIN FETCH or @EntityGraph"
                )
              )
            }
          }
      }
      def answered = file.methods.filter(method =>
        file.around(method).exists(c => c.has("RestController")) || method.has("ResponseBody")
      ).flatMap { method =>
        entities.values.filter(entity =>
          ("\\b" + entity.name + "\\b[\\s>\\]?]*\\s+" + method.name + "\\s*\\(|\\b" + method.name +
            "\\s*\\([^)]*\\)\\s*:\\s*(?:[\\w.]+<)*" + entity.name + "\\b").r.findFirstIn(method.header).nonEmpty
        )
          .flatMap(entity =>
            entity.lazyFields.filterNot(_.hidden).headOption.map(field =>
              file.report(
                method.open,
                s"'${method.name}' answers with ${entity.name}; writing it as JSON reads the lazy field ${field.field}",
                "Answer with a data class of your own, or mark the field @JsonIgnore"
              )
            )
          )
      }
      val printed = file.classes.filter(c => c.has("Entity") && (c.has("Data") || c.has("ToString"))).flatMap(block =>
        entities.get(block.name).toVector.flatMap(_.lazyFields.filterNot(_.hidden)).map(field =>
          file.report(
            block.open,
            s"toString of ${block.name} reads the lazy field ${field.field}",
            "Mark the field @ToString.Exclude"
          )
        )
      )
      // Where the code was followed, only toString of Lombok is left to say.
      if followed then printed else used ++ answered ++ printed

  // ---- other languages ----

  /** FastAPI fills an argument from the path only when both have the same name. */
  private def routes(file: Source): Vector[Diagnostic] =
    """(?m)^[ \t]*@\w+\.(?:get|post|put|patch|delete)\(\s*["']([^"'\n]*\{[^"'\n]*)["'][^\n]*\n(?:[ \t]*@[^\n]*\n)*[ \t]*(?:async\s+)?def\s+\w+\s*\(((?:[^()]|\((?:[^()]|\([^()]*\))*\))*)\)""".r
      .findAllMatchIn(file.text).toVector.flatMap { found =>
        val arguments = found.group(2)
        """\{(\w+)(?::[^}]*)?\}""".r.findAllMatchIn(found.group(1)).map(_.group(1))
          // Another name may be given with Path(alias=…); a Depends may read the path itself.
          .filterNot(name =>
            ("\\b" + name + "\\b|\\balias\\s*=|\\bRequest\\b|\\bDepends\\b").r.findFirstIn(arguments).nonEmpty
          )
          .map(name =>
            Diagnostic(
              file.text.substring(0, found.start(1)).count(_ == '\n') + 1,
              1,
              s"The path has {$name}, but the function has no argument '$name'",
              s"Name the argument $name",
              None,
              "analyzer",
              warning = true,
              file = Some(file.name)
            )
          )
      }

  private def python(file: Source): Vector[Diagnostic] = routes(file) ++ {
    val lines = file.text.linesIterator.toVector
    lines.zipWithIndex.flatMap { (line, index) =>
      """^\s*(\w+)\s*=\s*open\s*\(""".r.findFirstMatchIn(line).filter(found =>
        ("\\b" + found.group(1) + "\\.close\\s*\\(|return\\s+" + found.group(1) + "\\b(?!\\s*\\.)|with\\s+" +
          found.group(1) + "\\b").r.findFirstIn(file.text).isEmpty
      )
        .map(found =>
          Diagnostic(
            index + 1,
            found.start(1) + 1,
            s"'${found.group(1)}' is opened and never closed",
            "Use: with open(…) as " + found.group(1),
            None,
            "analyzer",
            warning = true,
            file = Some(file.name)
          )
        )
    }
  }

  private def script(file: Source): Vector[Diagnostic] =
    val code = blank(file.text)
    def at(index: Int, message: String, suggestion: String) =
      Diagnostic(
        code.substring(0, index).count(_ == '\n') + 1,
        index - code.lastIndexOf('\n', index),
        message,
        suggestion,
        None,
        "analyzer",
        warning = true,
        file = Some(file.name)
      )
    def unpaired(start: String, stop: String, message: String, suggestion: String) =
      if code.contains(stop) then Vector.empty
      else
        ("\\b" + start + "\\s*\\(").r.findAllMatchIn(code).map(found => at(found.start, message, suggestion)).toVector
    unpaired("setInterval", "clearInterval", "This timer is never stopped", "Keep its number and call clearInterval") ++
      (if code.contains("useEffect") then
         unpaired(
           "addEventListener",
           "removeEventListener",
           "This listener is added in an effect and never removed",
           "Return a function from the effect that removes it"
         )
       else Vector.empty)
