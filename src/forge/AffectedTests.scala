package forge

import java.nio.file.{Files, Path}
import scala.util.Try

/** Which tests a change needs. While no file that names versions of dependencies changed, only the files of tests that
  * changed themselves or name a changed file; otherwise all.
  */
object AffectedTests:
  /** None: run everything. Some: only these files, maybe none. */
  case class Choice(files: Option[Vector[String]], why: String)

  private val builds = Set("pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts", "gradle.properties",
    "libs.versions.toml", "requirements.txt", "pyproject.toml", "setup.py", "setup.cfg", "pytest.ini", "conftest.py", "poetry.lock", "uv.lock",
    "package.json", "package-lock.json", "project.scala", "build.sbt", "go.mod", "cargo.toml")

  def isTest(name: String): Boolean =
    val file = name.substring(name.lastIndexOf('/') + 1)
    val stem = file.takeWhile(_ != '.')
    ("/" + name).contains("/test/") || ("/" + name).contains("/tests/") || stem.endsWith("Test") || stem.endsWith("Tests") ||
      stem.endsWith("IT") || file.startsWith("test_") || stem.endsWith("_test")

  private val sources = Set("java", "kt", "scala", "py")

  def choose(changed: Vector[String], files: Vector[String], text: String => String): Choice =
    val build = changed.find(name => builds(name.substring(name.lastIndexOf('/') + 1).toLowerCase))
    val other = changed.find(name => !sources(TreeFiles.extension(name)) && !name.endsWith(".md") && !name.startsWith("specs/"))
    if build.nonEmpty then Choice(None, s"${build.get} changed, and it can change versions of dependencies")
    else if other.nonEmpty then Choice(None, s"${other.get} changed, and no test can be chosen by it")
    else
      val names = changed.filter(name => sources(TreeFiles.extension(name))).map(name => name.substring(name.lastIndexOf('/') + 1).takeWhile(_ != '.'))
      val words = names.map(name => ("\\b" + java.util.regex.Pattern.quote(name) + "\\b").r)
      val chosen = files.filter(isTest).filter(file => changed.contains(file) || Try(text(file)).toOption.exists(code => words.exists(_.findFirstIn(code).nonEmpty)))
      Choice(Some(chosen), if chosen.isEmpty then "No test names what changed" else "Only tests that name what changed")

  /** Runs tests of a project. `files` None runs all. Fails when there is no kind of build it knows. */
  def run(root: Path, files: Option[Vector[String]], job: Option[Jobs.Job] = None): Either[String, (Vector[TestResult], ToolRun.Result)] =
    val paths = files.getOrElse(Vector.empty).map(root.resolve(_))
    ProjectTests.find(root, paths.headOption).toRight("No Maven, Gradle or pytest tests found here").flatMap { (kind, folder) =>
      ProjectTests.plan(root, kind, folder, paths.headOption, more = paths.drop(1)).map { plan =>
        val program = ToolRun(plan.command, plan.folder, minutes = 30, environment = plan.environment)
        job.foreach(_.onCancel(() => program.stop()))
        val result = program.result()
        (plan.read(result), result)
      }
    }
