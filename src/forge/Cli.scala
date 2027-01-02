package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonObject}
import java.io.PrintStream
import java.nio.file.{Path, Paths}
import scala.util.Try

/** Questions about a project without the window, for scripts and agents. It answers from what is on the disk; hidden
  * files and what `.gitignore` leaves out are never shown. Beyond the project it goes only for pull requests.
  */
object Cli:
  val usage: String =
    """aivrelon --cli <folder> <command> [--json]
    |  files           files of the project
    |  search <text>   lines that have the text, in either case of letters
    |  symbols [name]  classes and methods of Java and Kotlin
    |  problems        what the analyzer and the specification checks find
    |  architecture    violations of architecture.rules; ends with 3 when there are any
    |  status          branch and changed files
    |  diff <file>     change of one file
    |  propose <file>  save changes of several files, from JSON, for a person to accept in the window
    |  proposals       proposals that wait
    |  show <id>       what a proposal would change
    |  passport [feature]   criteria of features, what is linked to them and what is proved;
    |                  ends with 3 when the stored result of one failed
    |  report <feature>     the passport of a feature as Markdown
    |  verify <feature> --allow-run [--allow-unproved]   run the tests that name its criteria and write down the result;
    |                  ends with 3 unless every criterion is verified (with --allow-unproved: when one failed)
    |  test [--changed] --allow-run   run the tests of the project; with --changed only those the changes need
    |  workflow <file> [--allow-run] [--approve <step>]...   run the steps of a workflow; ends with 3 when one did not pass
    |""".stripMargin + PullCli.usage

  /** Lines of one answer at most, so that a huge project does not flood whoever asks. */
  val most = 2000

  private[forge] case class Row(text: String, fields: Vector[(String, Any)])

  def main(
    args: Vector[String],
    out: PrintStream = System.out,
    errors: PrintStream = System.err,
    index: SymbolIndex = SymbolIndex(Int.MaxValue)
  ): Int =
    val json = args.contains("--json")
    args.filterNot(_ == "--json") match
      case folder +: command +: rest =>
        Try(answer(Project.scan(Paths.get(folder).toAbsolutePath), command, rest, index)).fold(
          problem => { errors.println(Problems.text(problem)); 1 },
          {
            case None        => errors.println(usage); 2
            case Some(found) =>
              print(found, json, out, errors)
              if found.rows.exists(_.fields.contains("failed" -> true)) then 3 else 0
          }
        )
      case _ => errors.println(usage); 2

  /** `partial` says that not the whole project was read, so there may be more than these rows. `notes` go to the
    * errors, also with `--json`.
    */
  private[forge] case class Found(rows: Vector[Row], partial: Boolean = false, notes: Vector[String] = Vector.empty)

  private def print(found: Found, json: Boolean, out: PrintStream, errors: PrintStream): Unit =
    val rows = found.rows
    val shown = rows.take(most)
    if json then
      val answer = JsonObject()
      val list = JsonArray()
      shown.foreach { row =>
        val one = JsonObject()
        row.fields.foreach {
          case (name, number: Int)   => one.addProperty(name, Integer.valueOf(number))
          case (name, flag: Boolean) => one.addProperty(name, java.lang.Boolean.valueOf(flag))
          case (name, other)         => one.addProperty(name, other.toString)
        }
        list.add(one)
      }
      answer.add("results", list)
      answer.addProperty("truncated", java.lang.Boolean.valueOf(rows.size > most || found.partial))
      out.println(GsonBuilder().disableHtmlEscaping().create().toJson(answer))
    else
      shown.foreach(row => out.println(row.text))
      if rows.size > most then errors.println(s"Only the first $most are shown.")
      if found.partial then errors.println("Not all files of the project were read, so the answer may be incomplete.")
    found.notes.foreach(errors.println)

  /** Changes as JSON: `{"title": "...", "changes": [{"file": "a/B.java", "content": "...", "base": "..."}], "groups":
    * [...]}`, `content` null deletes. `base` is the text the change was written against, when it was read earlier: a
    * hand edit made since then stays, and the group that touches it is to be prepared again. `groups` split the changes
    * by meaning, as `ChangeGroups.named` reads them.
    */
  private[forge] def propose(root: Path, request: com.google.gson.JsonObject): Vector[Row] =
    import scala.jdk.CollectionConverters.*
    val changes = request.getAsJsonArray("changes").asScala.toVector.map(_.getAsJsonObject)
    val wanted = changes.map { one =>
      require(one.has("content"), "Each change needs \"content\": the new text, or null to delete")
      one.get("file").getAsString -> Option(one.get("content")).filterNot(_.isJsonNull).map(_.getAsString)
    }
    val seen = changes.filter(_.has("base")).map(one =>
      one.get("file").getAsString -> Option(one.get("base")).filterNot(_.isJsonNull).map(_.getAsString)
    ).toMap
    val title = Option(request.get("title")).map(_.getAsString).getOrElse("Proposed changes")
    ChangeGroups.propose(root, title, wanted, ChangeGroups.named(request), seen).fold(
      problem => throw IllegalArgumentException(problem),
      made =>
        Row(
          s"Proposal ${made.id} waits in the window: Tools, Proposed Changes (${made.groups.size} groups)",
          Vector("id" -> made.id)
        ) +: made.groups.map(group =>
          Row(
            s"  ${group.id}  ${group.title}" + group.conflict.fold("")(why => s"  (to prepare again: $why)"),
            Vector("group" -> group.id, "title" -> group.title)
          )
        )
    )

  /** Runs tests; with `changed` only those the changes of the repository need. */
  private[forge] def tests(project: Project, changed: Boolean, job: Option[Jobs.Job] = None): Vector[Row] =
    val choice =
      if !changed then AffectedTests.Choice(None, "All tests")
      else if project.truncated then
        AffectedTests.Choice(None, "The project has more files than are read, so no test can be left out")
      else
        val state = repository(project.root).snapshot()
        val names = state.changes.map(_.path).filterNot(hidden(project.root, _))
        val texts = project.files.map(file => file.name -> file).toMap
        AffectedTests.choose(names, project.files.map(_.name), name => project.peek(texts(name)))
    val said =
      Row(choice.why + choice.files.fold("")(found => ": " + found.mkString(", ")), Vector("chosen" -> choice.why))
    if choice.files.exists(_.isEmpty) then Vector(said)
    else
      AffectedTests.run(project.root, choice.files, job).fold(
        problem => throw IllegalArgumentException(problem),
        runs =>
          val rows = runs.flatMap(_._1).map(result =>
            Row(
              s"${result.state}  ${result.name}" +
                (if result.state == TestState.Failed then "\n" + result.message.take(2000) else ""),
              Vector(
                "test" -> result.name,
                "state" -> result.state.toString,
                "failed" -> (result.state == TestState.Failed)
              )
            )
          )
          // A run that ran nothing, or a build that broke, must not look like success.
          val broken = runs.collect {
            case (results, run) if results.isEmpty || run.exit != 0 && !results.exists(_.state == TestState.Failed) =>
              Row(run.all.takeRight(4000), Vector("failed" -> true, "output" -> run.all.takeRight(4000)))
          }
          said +: (rows ++ broken)
      )

  private def answer(project: Project, command: String, rest: Vector[String], index: SymbolIndex): Option[Found] =
    // A file that is too large or cannot be read is left out, and the answer says that it is not whole.
    var unread = false
    def texts = project.files.iterator.flatMap(file =>
      Try(file -> project.peek(file)).fold(_ => { unread = true; None }, Some(_))
    )
    command -> rest match
      case ("files", Vector()) =>
        // Pictures and files of unknown kinds are files of the project too.
        val all = project.files.map(file => file.name -> file.language.title) ++
          project.others.filterNot(_.split('/').exists(_.startsWith("."))).map(_ -> "")
        Some(Found(
          all.sortBy(_._1).map((name, language) => Row(name, Vector("file" -> name, "language" -> language))),
          project.truncated
        ))
      case ("search", Vector(wanted)) if wanted.nonEmpty =>
        // One hit more than is shown tells whether something was left out.
        val search = SearchIndex(project.root)
        val possible = search.texts(
          project.files.iterator.map(file => (file, None, project.paths.get(file))),
          wanted,
          file => Try(project.peek(file)).fold(problem => { unread = true; throw problem }, identity)
        )
        val hits = FindInFiles.search(possible, wanted, false, most + 1)
        search.save(project.files.map(_.name).toSet)
        Some(Found(
          hits.map(hit =>
            Row(
              s"${hit.file}:${hit.line}:${hit.column}: ${hit.text}",
              Vector("file" -> hit.file, "line" -> hit.line, "column" -> hit.column, "text" -> hit.text)
            )
          ),
          project.truncated || unread
        ))
      case ("symbols", _) if rest.size <= 1 =>
        val wanted = rest.headOption.getOrElse("").toLowerCase
        // A class named in a note is not a class of the project.
        val sources = project.files.filter(file =>
          LanguageSupport.of(file.language).importing.classes.contains(ClassSpace.Jvm)
        )
        index.restore(project.root)
        val found = index.read(sources.map(file => (file, None, project.paths.get(file))), project.peek)
        index.persist(project.root)
        Some(Found(
          found.filter(_.name.toLowerCase.contains(wanted)).map { symbol =>
            val line = symbol.line + 1
            Row(
              s"${symbol.file}:$line: ${symbol.label}",
              Vector("file" -> symbol.file, "line" -> line, "name" -> symbol.label, "class" -> symbol.isClass)
            )
          },
          project.truncated || sources.exists(file => Try(project.peek(file)).isFailure)
        ))
      case ("problems", Vector()) =>
        val read = texts.toVector
        val found = Analyzer.find(read.collect {
          case (file, text) if Analyzer.reads(file.language) || OpenInView.isSettings(file.name) =>
            Analyzer.Source(file.name, file.language, text)
        }) ++
          read.flatMap((file, text) => Specs.problems(file.name, text)) ++
          Firewall.of(project.root, project.files, project.peek, project.truncated)
        Some(Found(problemRows(found, fail = false), project.truncated || unread))
      case ("architecture", Vector()) =>
        require(
          java.nio.file.Files.isRegularFile(project.root.resolve(Firewall.file)),
          "This project has no " + Firewall.file
        )
        Some(Found(
          problemRows(Firewall.of(project.root, project.files, project.peek, project.truncated), fail = true),
          project.truncated
        ))
      case ("status", Vector()) =>
        val state = repository(project.root).snapshot()
        Some(Found(Row("branch " + state.branch, Vector("branch" -> state.branch)) +:
          state.changes.filterNot(change => hidden(project.root, change.path)).map(change =>
            Row(
              s"${change.code}${if change.staged then " staged" else ""}  ${change.path}",
              Vector("file" -> change.path, "code" -> change.code, "staged" -> change.staged)
            )
          )))
      case ("diff", Vector(file)) =>
        val vcs = repository(project.root)
        val changes = vcs.snapshot().changes.filter(change => change.path == file && !hidden(project.root, change.path))
        require(changes.nonEmpty, "No change in " + file)
        Some(Found(changes.flatMap(vcs.diff(_).linesIterator).map(line => Row(line, Vector("line" -> line)))))
      case ("propose", Vector(file)) =>
        Some(Found(propose(
          project.root,
          com.google.gson.JsonParser.parseString(java.nio.file.Files.readString(Paths.get(file))).getAsJsonObject
        )))
      case ("proposals", Vector()) =>
        Some(Found(ChangeSets.proposals(project.root).map(one =>
          Row(s"${one.id}  ${one.title}  (${one.changes.size} files)", Vector("id" -> one.id, "title" -> one.title))
        )))
      case ("show", Vector(id)) =>
        val found = ChangeSets.find(project.root, id).fold(problem => throw IllegalArgumentException(problem), identity)
        // What `diff` does not show is not shown here either, or a proposal would be a way to read it.
        val (secret, shown) = found.changes.partition(change => hidden(project.root, change.file))
        val told = ChangeSets.diff(project.root, found.copy(changes = shown)).linesIterator.toVector ++
          secret.map(change => s"--- ${change.file} (ignored by the project, so its text is not shown)")
        Some(Found(told.map(line => Row(line, Vector("line" -> line)))))
      case ("passport", _) if rest.size <= 1 =>
        val found = features(project).filter(feature => rest.headOption.forall(_ == feature.name))
        require(rest.isEmpty || found.nonEmpty, "No feature " + rest.mkString)
        Some(Found(found.flatMap(feature => feature.items.map(item => passportRow(feature, item))), project.truncated))
      case ("report", Vector(name)) =>
        val feature =
          features(project).find(_.name == name).getOrElse(throw IllegalArgumentException("No feature " + name))
        Some(Found(
          Passport.markdown(feature).linesIterator.toVector.map(line => Row(line, Vector("line" -> line))),
          project.truncated
        ))
      case ("verify", name +: options) =>
        options.find(option => !Set("--allow-run", "--allow-unproved")(option)).foreach(option =>
          throw IllegalArgumentException("Unknown option " + option)
        )
        require(options.contains("--allow-run"), "Tests run the code of the project. Add --allow-run to permit it.")
        require(features(project).exists(_.name == name), "No feature " + name)
        val feature = Passport.verify(project, name).fold(problem => throw IllegalArgumentException(problem), identity)
        Some(verdict(feature, options.contains("--allow-unproved")))
      case ("test", options) if options.forall(Set("--changed", "--allow-run")) =>
        require(options.contains("--allow-run"), "Tests run the code of the project. Add --allow-run to permit it.")
        Some(Found(tests(project, options.contains("--changed"))))
      case ("workflow", file +: options) =>
        // What follows --approve is the name of a step; anything else is a mistake worth saying.
        def read(left: Vector[String], tests: Boolean, approved: Set[String]): (Boolean, Set[String]) = left match
          case "--allow-run" +: more       => read(more, true, approved)
          case "--approve" +: step +: more => read(more, tests, approved + step)
          case Vector()                    => tests -> approved
          case other                       => throw IllegalArgumentException("Unknown option " + other.head)
        val (tests, approved) = read(options, false, Set.empty)
        val text = Workflow.read(project.root, file).fold(problem => throw IllegalArgumentException(problem), identity)
        val outcomes = Workflow.execute(project.root, text, tests, (step, _) => Option.when(approved(step.name))(true))
          .fold(problem => throw IllegalArgumentException(problem), identity)
        Some(Found(outcomes.map(one =>
          Row(
            s"${one.state.toString.toLowerCase}  ${one.step.name}: ${one.words}",
            Vector(
              "step" -> one.step.name,
              "state" -> one.state.toString,
              "why" -> one.words,
              "failed" -> (one.state != Workflow.State.Passed)
            )
          )
        )))
      case _ if PullCli.commands(command) => PullCli.answer(repository(project.root), command, rest).map(Found(_))
      case _                              => None

  /** Specifications that are hidden or left out of the project are not told, like other such files. */
  private def features(project: Project): Vector[Passport.Feature] =
    Passport.read(project).filterNot(feature =>
      hidden(project.root, project.root.relativize(feature.file).toString.replace('\\', '/'))
    )

  /** With `fail` a row makes the command end with an error, for builds on a server. */
  private def problemRows(found: Vector[Diagnostic], fail: Boolean): Vector[Row] =
    found.sortBy(one => (one.file.getOrElse(""), one.line, one.column)).map { one =>
      val file = one.file.getOrElse("")
      Row(
        s"$file:${one.line}:${one.column}: ${one.message}",
        Vector(
          "file" -> file,
          "line" -> one.line,
          "column" -> one.column,
          "message" -> one.message,
          "warning" -> one.warning,
          "failed" -> (fail && !one.warning)
        )
      )
    }

  /** What `verify` answers. A script reads the end code: 0 must mean that every criterion is proved, so a skipped test,
    * a mark that reaches no test or a criterion without a test fails it, unless `allowUnproved` keeps only Failed.
    */
  private[forge] def verdict(feature: Passport.Feature, allowUnproved: Boolean): Found =
    val open = feature.items.filter(_.state != Passport.State.Verified)
    val failing: Passport.State => Boolean =
      if allowUnproved then _ == Passport.State.Failed else _ != Passport.State.Verified
    val note = Option.when(open.nonEmpty)(
      s"${Passport.summary(feature)}; not proved" + (if allowUnproved then " (allowed by --allow-unproved)" else "") +
        ": " + open.map(item => s"${item.criterion.id} ${item.state.title}").mkString(", ")
    )
    Found(feature.items.map(item => passportRow(feature, item, failing)), notes = note.toVector)

  private def passportRow(
    feature: Passport.Feature,
    item: Passport.Item,
    failing: Passport.State => Boolean = _ == Passport.State.Failed
  ): Row =
    Row(
      s"${feature.name} ${item.criterion.id}  ${item.state.title}: ${item.why}  ${item.criterion.text}",
      Vector(
        "feature" -> feature.name,
        "criterion" -> item.criterion.id,
        "state" -> item.state.toString,
        "why" -> item.why,
        "text" -> item.criterion.text,
        "failed" -> failing(item.state),
        "proved" -> (item.state == Passport.State.Verified),
        "code" -> item.code.map(link => s"${link.file}:${link.line}").mkString(" "),
        "tests" -> item.tests.map(link => s"${link.file}:${link.line}").mkString(" ")
      )
    )

  /** Git still follows a file that was added before a rule left it out, so the rules are asked here too. */
  private def hidden(root: Path, path: String): Boolean = path.split('/').exists(_.startsWith(".")) ||
    Ignore.leftOut(root, path)

  /** The repository of the folder. One that names programs to run is refused: nobody is here to be asked about it. */
  private def repository(folder: Path): VersionControl =
    val (root, kind) =
      VersionControl.locate(folder).getOrElse(throw IllegalArgumentException("No Git or Mercurial repository here"))
    require(
      VersionControl.ownPrograms(root, kind).isEmpty,
      "This repository names programs of its own, which its commands would start. Look at it in the window of aivrelon."
    )
    require(root == folder, "Name the top folder of the repository: " + root)
    VersionControl(root, kind)
