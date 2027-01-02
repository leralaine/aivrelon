package forge

import java.nio.file.Path
import scala.util.Try

/** Which tests a change needs. While no file that names versions of dependencies changed, only the files of tests that
  * changed themselves or name a changed file; otherwise all.
  */
object AffectedTests:
  /** None: run everything. Some: only these files, maybe none. */
  case class Choice(files: Option[Vector[String]], why: String)

  private val versioned = Set(
    "pom.xml",
    "build.gradle",
    "build.gradle.kts",
    "settings.gradle",
    "settings.gradle.kts",
    "gradle.properties",
    "libs.versions.toml",
    "requirements.txt",
    "pyproject.toml",
    "setup.py",
    "setup.cfg",
    "pytest.ini",
    "conftest.py",
    "poetry.lock",
    "uv.lock",
    "package.json",
    "package-lock.json",
    "project.scala",
    "build.sbt",
    "go.mod",
    "cargo.toml"
  )

  def isTest(name: String): Boolean =
    val file = name.substring(name.lastIndexOf('/') + 1)
    val stem = file.takeWhile(_ != '.')
    ("/" + name).contains("/test/") || ("/" + name).contains("/tests/") || stem.endsWith("Test") ||
    stem.endsWith("Tests") ||
    stem.endsWith("IT") || file.startsWith("test_") || stem.endsWith("_test")

  private val sources = Set("java", "kt", "scala", "py")

  def choose(changed: Vector[String], files: Vector[String], text: String => String): Choice =
    val build = changed.find(name => versioned(name.substring(name.lastIndexOf('/') + 1).toLowerCase))
    val other =
      changed.find(name => !sources(TreeFiles.extension(name)) && !name.endsWith(".md") && !name.startsWith("specs/"))
    if build.nonEmpty then Choice(None, s"${build.get} changed, and it can change versions of dependencies")
    else if other.nonEmpty then Choice(None, s"${other.get} changed, and no test can be chosen by it")
    else
      val names = changed.filter(name => sources(TreeFiles.extension(name))).map(name =>
        name.substring(name.lastIndexOf('/') + 1).takeWhile(_ != '.')
      )
      val words = names.map(name => ("\\b" + java.util.regex.Pattern.quote(name) + "\\b").r)
      // A note or a data file among the tests is not one: a runner that is given it fails.
      val read = files.filter(file => sources(TreeFiles.extension(file)) && isTest(file)).map(file =>
        file -> Try(text(file)).toOption
      )
      // A test that cannot be read may be the one that names the change.
      read.collectFirst { case (file, None) if !changed.contains(file) => file } match
        case Some(file) => Choice(None, s"$file cannot be read, so no test can be left out")
        case None       =>
          val chosen = read.collect {
            case (file, code)
                if changed.contains(file) || code.exists(text => words.exists(_.findFirstIn(text).nonEmpty)) => file
          }
          Choice(
            Some(chosen),
            if chosen.isEmpty then "No test names what changed" else "Only tests that name what changed"
          )

  /** The files of tests by the build that runs them: a module of its own has its own. */
  def builds(root: Path, files: Vector[Path]): Either[String, Vector[(ProjectTests.Kind, Path, Vector[Path])]] =
    val found = files.map(file => file -> ProjectTests.find(root, Some(file)))
    if found.exists(_._2.isEmpty) then Left("No Maven, Gradle or pytest tests found here")
    else
      Right(found.collect { case (file, Some(build)) => build -> file }.groupBy(_._1).toVector.sortBy(_._1._2.toString)
        .map { case ((kind, folder), chosen) => (kind, folder, chosen.map(_._2)) })

  /** Runs tests of a project, one run for each build. `files` None runs all. Fails when there is no kind of build it
    * knows.
    */
  def run(
    root: Path,
    files: Option[Vector[String]],
    job: Option[Jobs.Job] = None,
    scope: Option[(RunScope.Scope, RunScope.Sandbox)] = None
  ): Either[String, Vector[(Vector[TestResult], ToolRun.Result)]] =
    val chosen = files.fold(ProjectTests.find(root, None).toRight("No Maven, Gradle or pytest tests found here")
      .map((kind, folder) => Vector((kind, folder, Vector.empty[Path]))))(names =>
      builds(root, names.map(root.resolve(_)))
    )
    chosen.flatMap(_.foldLeft[Either[String, Vector[(Vector[TestResult], ToolRun.Result)]]](Right(Vector.empty)) {
      case (done, (kind, folder, paths)) =>
        done.flatMap(runs =>
          ProjectTests.plan(root, kind, folder, paths.headOption, more = paths.drop(1)).map { plan =>
            val program = ToolRun(
              plan.command,
              plan.folder,
              minutes = 30,
              environment = plan.environment,
              scope = scope
            )
            job.foreach(_.onCancel(() => program.stop()))
            val result = program.result()
            FlightRecorder.record(root, "tests", s"$kind in ${root.relativize(folder)}: exit ${result.exit}")
            runs :+ (plan.read(result) -> result)
          }
        )
    })
