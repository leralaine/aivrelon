package forge

import com.google.gson.{GsonBuilder, JsonArray, JsonObject, JsonParser}
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.time.Instant
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** The passport of a feature: for every acceptance criterion the code and tests that name it, and what the last run of
  * those tests proved. A code or test file names a criterion with `spec: <feature>/AC-1.2` in any line; the mark names
  * the part it stands on or above, and in a test file the tests inside that part. `specs/<feature>/verification.json`
  * keeps the runs, with the result of every test of each criterion.
  */
object Passport:
  enum State(val title: String):
    case Verified extends State("Verified")
    case Failed extends State("Failed")
    case Skipped extends State("Skipped")

    /** A test of it passed and failed on the same version: it proves nothing (aivrelon-180). */
    case Flaky extends State("Flaky")

    /** The test files ran, but which of their results are the criterion's could not be told. */
    case Unknown extends State("Unknown")
    case Stale extends State("Out of date")
    case NotRun extends State("Not run")
    case NoTest extends State("No test")

  case class Link(file: String, line: Int)

  /** One test of a criterion after a run, by the name the runner gave it (with its parameter, if it has one). */
  case class Outcome(file: String, name: String, state: TestState)
  case class Run(
    criterion: String,
    text: String,
    files: Map[String, String],
    revision: String,
    time: String,
    passed: Int,
    failed: Int,
    skipped: Int,
    /** For each linked file, the sum of the parts of it that name the criterion: a change elsewhere in the file keeps
      * the proof. Runs written before 1.6 have none, and then the whole file counts.
      */
    parts: Map[String, String] = Map.empty,
    /** The tests of the criterion and their results. Runs written before aivrelon-168 counted whole files and have
      * none.
      */
    tests: Option[Vector[Outcome]] = None,
    /** Linked test files that gave results, none of which could be told to be a test of this criterion. */
    unknown: Vector[String] = Vector.empty,
    /** Tests of the criterion that failed and then passed when they ran again on the same version. */
    flaky: Vector[String] = Vector.empty
  )
  case class Item(
    criterion: Specs.Criterion,
    requirement: String,
    code: Vector[Link],
    tests: Vector[Link],
    run: Option[Run],
    state: State,
    why: String
  )
  case class Feature(name: String, file: Path, items: Vector[Item])

  private[forge] val mark = """spec:\s*([\w.-]+)/(AC-\d+\.\d+)""".r

  /** Where criteria are named: by feature and criterion. */
  def links(project: Project): Map[(String, String), Vector[Link]] =
    project.files.filterNot(_.name.startsWith("specs/")).filterNot(_.name.endsWith(".md")).flatMap { file =>
      Try(
        project.peek(file)
      ).toOption.filter(_.contains("spec:")).toVector.flatMap(_.linesIterator.zipWithIndex.flatMap { (line, index) =>
        mark.findAllMatchIn(line).map(found => (found.group(1), found.group(2)) -> Link(file.name, index + 1))
      })
    }.groupMap(_._1)(_._2)

  /** The lines that belong to a mark: the declaration it stands on or above, and everything inside it. */
  def region(lines: Vector[String], line: Int): Vector[String] =
    val (from, until) = span(lines, line)
    lines.slice(from, until)

  /** Where the part of a mark lies: from its first line to the one after its last, counted from 0. */
  private def span(lines: Vector[String], line: Int): (Int, Int) =
    val at = (line - 1).max(0).min((lines.size - 1).max(0))
    if lines.isEmpty then (0, 0)
    else
      def indent(text: String) = text.takeWhile(_.isWhitespace).length
      def note(text: String) =
        val bare = text.trim
        bare.isEmpty || Vector("//", "#", "*", "/*", "--", "<!--", "\"\"\"").exists(bare.startsWith)
      val closing = Vector("}", ")", "]", "end")
      // The last line of what starts at `head`: the lines under it that are deeper, and its closing bracket.
      def last(head: Int) =
        val width = indent(lines(head))
        val body = (head + 1 until lines.size).takeWhile(i =>
          lines(i).isBlank || indent(lines(i)) > width ||
            indent(lines(i)) == width && closing.exists(lines(i).trim.startsWith)
        )
        // A blank line at the end belongs to what comes next.
        body.reverse.dropWhile(i => lines(i).isBlank).headOption.getOrElse(head)
      // The mark may end a line of code, or stand on a line of its own above the code.
      val own = mark.replaceAllIn(lines(at), "").replaceAll("(//|#|--|/\\*|<!--).*$", "").trim.nonEmpty
      val first = if own then at else (at + 1 until lines.size).find(i => !note(lines(i))).getOrElse(at)
      // Annotations and decorators (`@Test`, `@pytest.mark...`) belong to the declaration under them, unless the
      // declaration stands on the same line (`@Test void pays() {}`): then the part ends with it.
      def annotationsOnly(text: String) =
        val rest = text.trim.replaceAll("""^(@[\w.]+(\([^()]*\))?\s*)+""", "")
        rest.isEmpty || rest.startsWith("(") || note(rest)
      def declaration(head: Int): Int =
        if !lines(head).trim.startsWith("@") || !annotationsOnly(lines(head)) then head
        else
          (last(head) + 1 until lines.size).find(i => !note(lines(i))).filter(next =>
            indent(lines(next)) == indent(lines(head))
          ).fold(head)(declaration)
      (at, last(declaration(first)) + 1)

  /** Whether a result of a test file is a test that the marks at `marks` of its `lines` name: its name stands in the
    * part of a mark, or the line the runner gave lies in it. The name is the last piece of the runner's, whole or
    * without the parameter the runner adds (`pays(int)[1]`, `test_pay[2-3]`).
    */
  private[forge] def names(lines: Vector[String], marks: Vector[Int], result: TestResult): Boolean =
    val spans = marks.map(span(lines, _))
    val whole = result.name.split(" > ").lastOption.getOrElse("").trim
    val bare = whole.replaceAll("""(\([^()]*\))?(\[[^\[\]]*\])?$""", "").trim
    def word(c: Char) = c.isLetterOrDigit || c == '_'
    def stands(text: String, name: String) =
      name.nonEmpty &&
        Iterator.iterate(text.indexOf(name))(at => text.indexOf(name, at + 1)).takeWhile(_ >= 0).exists(at =>
          (at == 0 || !word(name.head) || !word(text(at - 1))) &&
            (at + name.length == text.length || !word(name.last) || !word(text(at + name.length)))
        )
    spans.exists((from, until) =>
      val text = lines.slice(from, until).mkString("\n")
      Vector(whole, bare).distinct.exists(stands(text, _)) || result.line.exists(line => line > from && line <= until)
    )

  /** The sum of the parts of a file that the links name. */
  private def partSum(root: Path, file: String, at: Vector[Int]): String =
    Try {
      val lines = Files.readString(root.resolve(file)).linesIterator.toVector
      ChangeSets.hash(at.sorted.flatMap(region(lines, _)).mkString("\n").getBytes(UTF_8))
    }.getOrElse("")

  private def parts(root: Path, links: Vector[Link]): Map[String, String] =
    links.groupMap(_.file)(_.line).map((file, at) => file -> partSum(root, file, at))

  def read(project: Project): Vector[Feature] =
    val named = links(project)
    val sums = scala.collection.mutable.Map.empty[String, String]
    def sum(file: String) = sums.getOrElseUpdate(file, checksum(project.root, file))
    Specs.read(project.root).map { spec =>
      val runs = stored(spec.file.getParent).map(run => run.criterion -> run).toMap
      Feature(
        spec.name,
        spec.file,
        spec.requirements.flatMap(requirement =>
          requirement.criteria.map { criterion =>
            val all = named.getOrElse((spec.name, criterion.id), Vector.empty)
            val (tests, code) = all.partition(link => AffectedTests.isTest(link.file))
            val run = runs.get(criterion.id)
            val (state, why) = judge(criterion, all, tests.nonEmpty, run, sum, parts(project.root, all))
            Item(criterion, s"${requirement.id} ${requirement.title}".trim, code, tests, run, state, why)
          }
        )
      )
    }

  private def judge(
    criterion: Specs.Criterion,
    links: Vector[Link],
    tested: Boolean,
    run: Option[Run],
    sum: String => String,
    now: Map[String, String]
  ): (State, String) =
    val files = links.map(_.file).distinct
    if !tested then State.NoTest -> "No test file names this criterion"
    else
      run match
        case None       => State.NotRun -> "Its tests were not run yet"
        case Some(last) =>
          val touched = files.filter(file => !last.files.get(file).contains(sum(file)))
          // A file that changed only outside the parts of this criterion keeps the proof.
          val changed = touched.filter(file => last.parts.get(file).forall(part => !now.get(file).contains(part)))
          val elsewhere = touched.diff(changed)
          def places(file: String) = links.filter(_.file == file).map(link => s"$file:${link.line}").mkString(", ")
          if last.text != ChangeSets.hash(criterion.text.getBytes(UTF_8)) then
            State.Stale -> "The criterion was changed after the run"
          else if changed.nonEmpty then State.Stale -> ("Changed after the run: " + changed.map(places).mkString(", "))
          else if last.files.keySet != files.toSet then State.Stale -> "A linked file is gone"
          else
            last.tests match
              case None =>
                State.Unknown -> "The run counted whole files, not the tests of this criterion; run its tests again"
              case Some(tests) =>
                def named(state: TestState) =
                  val all = tests.filter(_.state == state).map(_.name)
                  if all.size <= 3 then all.mkString(", ")
                  else all.take(3).mkString(", ") + s" and ${all.size - 3} more"
                val passed = tests.count(_.state == TestState.Passed)
                val failed = tests.count(test => test.state == TestState.Failed && !last.flaky.contains(test.name))
                val skipped = tests.count(_.state == TestState.Skipped)
                if failed > 0 then State.Failed -> s"$failed failed: ${named(TestState.Failed)}"
                else if last.flaky.nonEmpty then
                  State.Flaky ->
                    (s"${last.flaky.size} passed and failed on the same version, so they prove nothing: " +
                      last.flaky.take(3).mkString(", ") + (if last.flaky.size > 3 then " and more" else ""))
                else if last.unknown.nonEmpty then
                  State.Unknown ->
                    ("File checked, result for this criterion unknown: no test of " +
                      last.unknown.mkString(", ") + " stands in the part a mark names")
                else if skipped > 0 then
                  State.Skipped ->
                    (s"$skipped skipped: ${named(TestState.Skipped)}" +
                      (if passed > 0 then s"; $passed passed" else ""))
                else if passed == 0 then State.NotRun -> "No test of it ran"
                else
                  val outside =
                    if elsewhere.isEmpty then "" else s"; ${elsewhere.mkString(", ")} changed only elsewhere"
                  State.Verified -> s"$passed passed: ${named(TestState.Passed)}$outside"

  /** Runs the tests that name criteria of the feature and writes down what they proved. */
  def verify(
    project: Project,
    name: String,
    job: Option[Jobs.Job] = None,
    tests: Vector[String] => Either[String, Vector[TestResult]] = null
  ): Either[String, Feature] =
    read(project).find(_.name == name).toRight("No feature " + name).flatMap { feature =>
      val files = feature.items.flatMap(_.tests.map(_.file)).distinct
      if files.isEmpty then Left("No test names a criterion of " + name)
      // A link could stand for the folder, or one above it, and the runs would be written outside the project.
      else if !Try(feature.file.getParent.toRealPath().startsWith(project.root.toRealPath())).getOrElse(false) then
        Left("The folder of this specification is a link that leads out of the project")
      else
        val run = Option(tests).getOrElse((chosen: Vector[String]) =>
          AffectedTests.run(project.root, Some(chosen), job).flatMap(proof)
        )
        // The state of the files is taken before the run: a change during it makes the proof out of date.
        val before = feature.items.flatMap(item => (item.code ++ item.tests).map(_.file)).distinct.map(file =>
          file -> checksum(project.root, file)
        ).toMap
        val partsBefore =
          feature.items.map(item => item.criterion.id -> parts(project.root, item.code ++ item.tests)).toMap
        def beforeParts(item: Item) = partsBefore.getOrElse(item.criterion.id, Map.empty)
        // The marks were found in these lines, so the tests they name are looked for in them too.
        val lines = files.map(file =>
          file -> Try(Files.readString(project.root.resolve(file)).linesIterator.toVector).getOrElse(Vector.empty)
        ).toMap
        val tried = feature.items.filter(_.tests.nonEmpty).map(_.criterion.id).toSet
        def others = stored(feature.file.getParent).filterNot(old => tried(old.criterion))
        // A runner that cannot even start throws instead of answering; that is a failed run too.
        Try(run(files)).toEither.left.map(Problems.text).flatMap(identity).left.map { problem =>
          // What could not be proved again is not shown as proved.
          if others.size != stored(feature.file.getParent).size then save(feature.file.getParent, others)
          problem
        }.map { results =>
          val flaky = flakyOf(project.root, files, results, run)
          val revision = Try(ToolRun(
            Vector("git", "rev-parse", "HEAD"),
            project.root
          ).result()).toOption.filter(_.exit == 0).fold("")(_.output.trim)
          val runs = feature.items.filter(_.tests.nonEmpty).flatMap { item =>
            val byFile = item.tests.groupMap(_.file)(_.line).toVector.sortBy(_._1).map((file, marks) =>
              val path = project.root.resolve(file).normalize()
              (file, marks, results.filter(_.file.exists(_.normalize() == path)))
            )
            // Only the tests that the marks name are the criterion's; the others of the file prove something else.
            val mine = byFile.map((file, marks, all) => (file, all, all.filter(names(lines(file), marks, _))))
            val tests = mine.flatMap((file, _, own) => own.map(result => Outcome(file, result.name, result.state)))
            // A linked file of tests that gave nothing was not run, so the criterion is not proved.
            Option.when(byFile.forall(_._3.nonEmpty))(Run(
              item.criterion.id,
              ChangeSets.hash(item.criterion.text.getBytes(UTF_8)),
              (item.code ++ item.tests).map(link => link.file -> before(link.file)).toMap,
              revision,
              Instant.now.toString,
              tests.count(_.state == TestState.Passed),
              tests.count(_.state == TestState.Failed),
              tests.count(_.state == TestState.Skipped),
              beforeParts(item),
              Some(tests),
              mine.filter(_._3.isEmpty).map(_._1),
              mine.flatMap((_, _, own) => own.filter(result => flaky(key(result))).map(_.name)).distinct
            ))
          }
          // An earlier proof of a criterion that could not be proved now does not stay.
          save(feature.file.getParent, (others ++ runs).sortBy(_.criterion))
          read(project).find(_.name == name).get
        }
    }

  private def key(result: TestResult) = result.file.fold("")(_.normalize.toString) + "#" + result.name

  /** The tests whose result turns when the files of the failed ones run again on the same version, by `key`: failed
    * then passed, or passed then failed. They are flaky. A second run that cannot start finds none.
    */
  private def flakyOf(
    root: Path,
    files: Vector[String],
    results: Vector[TestResult],
    run: Vector[String] => Either[String, Vector[TestResult]]
  ): Set[String] =
    val failed = results.filter(_.state == TestState.Failed)
    val again = files.filter(file =>
      failed.exists(_.file.exists(_.normalize == root.resolve(file).normalize))
    )
    if again.isEmpty then Set.empty
    else
      val retry = Try(run(again)).toOption.flatMap(_.toOption).getOrElse(Vector.empty)
      val passedNow = retry.filter(_.state == TestState.Passed).map(key).toSet
      val failedNow = retry.filter(_.state == TestState.Failed).map(key).toSet
      (failed.map(key).filter(passedNow) ++
        results.filter(_.state == TestState.Passed).map(key).filter(failedNow)).toSet

  /** The results of the builds, when each of them ran its tests to an end. A broken one proves nothing. */
  private[forge] def proof(runs: Vector[(Vector[TestResult], ToolRun.Result)]): Either[String, Vector[TestResult]] =
    runs.find((results, program) =>
      results.isEmpty || program.exit != 0 && !results.exists(_.state == TestState.Failed)
    ) match
      case Some((_, program)) => Left("The tests did not run to the end:\n" + program.all.takeRight(2000))
      case None               => Right(runs.flatMap(_._1))

  /** What was decided about the files of a criterion: proposals made, applied, rejected and taken back, the newest
    * first, from the journal of the project.
    */
  def decisions(root: Path, item: Item): Vector[FlightRecorder.Event] =
    val files = (item.code ++ item.tests).map(_.file).toSet
    FlightRecorder.events(root).filter(event =>
      Set("proposed", "applied", "rejected", "taken back")(event.kind) && event.text.split(", ").exists(files)
    ).reverse

  /** How many criteria of the feature are proved: "1 of 2 verified". */
  def summary(feature: Feature): String =
    s"${feature.items.count(_.state == State.Verified)} of ${feature.items.size} verified"

  def markdown(feature: Feature): String =
    val rows = feature.items.map { item =>
      def places(links: Vector[Link]) =
        if links.isEmpty then "—" else links.map(link => s"`${link.file}:${link.line}`").mkString("<br>")
      val proof = item.run.fold("—")(run => s"${run.time.take(19)}Z ${run.revision.take(8)}")
      s"| ${item.criterion.id} | ${item.criterion.text.replace("|", "\\|")} | ${item.state.title}: ${item.why.replace("|", "\\|")} | ${places(item.code)} | ${places(item.tests)} | $proof |"
    }
    val counts = State.values.map(state => state -> feature.items.count(_.state == state)).filter(_._2 > 0).map(
      (state, count) => s"$count ${state.title.toLowerCase}"
    )
    (Vector(
      s"# Feature passport: ${feature.name}",
      "",
      s"${feature.items.size} criteria, ${summary(feature)}: ${counts.mkString(", ")}.",
      "",
      "| Criterion | Text | State | Code | Tests | Last run |",
      "| --- | --- | --- | --- | --- | --- |"
    ) ++ rows).mkString("\n") + "\n"

  private def checksum(root: Path, file: String): String =
    Try(ChangeSets.hash(Files.readAllBytes(root.resolve(file)))).getOrElse("")

  private def stored(folder: Path): Vector[Run] =
    val file = folder.resolve("verification.json")
    if !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) then Vector.empty
    else
      Try {
        JsonParser.parseString(
          Files.readString(file)
        ).getAsJsonObject.getAsJsonArray("runs").asScala.toVector.map(_.getAsJsonObject).map { one =>
          def word(name: String) = one.get(name).getAsString
          def number(name: String) = one.get(name).getAsInt
          Run(
            word("criterion"),
            word("text"),
            one.getAsJsonObject("files").entrySet.asScala.map(entry =>
              entry.getKey -> entry.getValue.getAsString
            ).toMap,
            word("revision"),
            word("time"),
            number("passed"),
            number("failed"),
            number("skipped"),
            Option(one.getAsJsonObject("parts")).fold(Map.empty[String, String])(_.entrySet.asScala.map(entry =>
              entry.getKey -> entry.getValue.getAsString
            ).toMap),
            Option(one.getAsJsonArray("tests")).map(_.asScala.toVector.map(_.getAsJsonObject).map(test =>
              Outcome(
                test.get("file").getAsString,
                test.get("name").getAsString,
                TestState.valueOf(test.get("state").getAsString)
              )
            )),
            Option(one.getAsJsonArray("unknown")).fold(Vector.empty[String])(_.asScala.toVector.map(_.getAsString)),
            Option(one.getAsJsonArray("flaky")).fold(Vector.empty[String])(_.asScala.toVector.map(_.getAsString))
          )
        }
      }.getOrElse(Vector.empty)

  private def save(folder: Path, runs: Vector[Run]): Unit =
    val list = JsonArray()
    runs.foreach { run =>
      val one = JsonObject()
      Vector(
        "criterion" -> run.criterion,
        "text" -> run.text,
        "revision" -> run.revision,
        "time" -> run.time
      ).foreach(one.addProperty(_, _))
      val files = JsonObject()
      run.files.toVector.sorted.foreach(files.addProperty(_, _))
      one.add("files", files)
      if run.parts.nonEmpty then
        val parts = JsonObject()
        run.parts.toVector.sorted.foreach(parts.addProperty(_, _))
        one.add("parts", parts)
      Vector("passed" -> run.passed, "failed" -> run.failed, "skipped" -> run.skipped).foreach((name, value) =>
        one.addProperty(name, Integer.valueOf(value))
      )
      run.tests.foreach { tests =>
        val list = JsonArray()
        tests.foreach { test =>
          val each = JsonObject()
          each.addProperty("file", test.file)
          each.addProperty("name", test.name)
          each.addProperty("state", test.state.toString)
          list.add(each)
        }
        one.add("tests", list)
        val unknown = JsonArray()
        run.unknown.foreach(unknown.add)
        one.add("unknown", unknown)
      }
      if run.flaky.nonEmpty then
        val flaky = JsonArray()
        run.flaky.foreach(flaky.add)
        one.add("flaky", flaky)
      list.add(one)
    }
    val all = JsonObject()
    all.add("runs", list)
    val file = folder.resolve("verification.json")
    require(!Files.isSymbolicLink(file), "A link stands where the runs are kept")
    val temp = Files.createTempFile(folder, ".aivrelon-", ".tmp")
    try
      Files.writeString(temp, GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(all) + "\n")
      // A new temporary file is for its owner only; this one belongs to the project.
      if !PlatformTools.windows then
        Files.setPosixFilePermissions(temp, java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--"))
      Files.move(
        temp,
        file,
        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        java.nio.file.StandardCopyOption.REPLACE_EXISTING
      )
    finally Files.deleteIfExists(temp)
    ()
