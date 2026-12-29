package forge

import java.nio.file.Files

/** The feature `spec-mode` of aivrelon itself; the criteria are in specs/aivrelon-118/spec-mode/requirements.md. */
class SpecsTest extends munit.FunSuite:
  private def messages(text: String) = Specs.parse("requirements.md", text)._2.map(found => found.line -> found.message)

  test("spec-mode AC-1.1 AC-2.1: features are read from specs/<name>/requirements.md") {
    val root = Files.createTempDirectory("specs")
    Files.createDirectories(root.resolve("specs/users"))
    Files.createDirectories(root.resolve("specs/old"))
    Files.writeString(
      root.resolve("specs/users/requirements.md"),
      "# Users\n\n## R-1. Create a user\n- AC-1.1. A user is saved.\n* [x] AC-1.2 The name is required.\n\n## R-2: Groups\n- AC-2.1. A group is given.\n"
    )
    Files.writeString(root.resolve("specs/old/spec.md"), "# Old\n")
    val found = Specs.read(root)
    assertEquals(found.map(_.name), Vector("users"))
    assertEquals(
      found.head.requirements.map(r => (r.id, r.title, r.criteria.map(_.id))),
      Vector(("R-1", "Create a user", Vector("AC-1.1", "AC-1.2")), ("R-2", "Groups", Vector("AC-2.1")))
    )
    assertEquals(found.head.requirements.head.criteria(1).text, "The name is required.")
    assertEquals(found.head.problems, Vector.empty)
    assertEquals(Specs.read(root.resolve("specs/old")), Vector.empty)
  }

  test("spec-mode AC-2.2: a number used twice or left out is told with its line") {
    assertEquals(
      messages("## R-1. A\n- AC-1.1. a\n- AC-1.1. b\n- AC-1.3. c\n## R-3. C\n## R-3. D\n"),
      Vector(3 -> "AC-1.1 is used twice", 4 -> "AC-1.2 is missing", 5 -> "R-2 is missing", 6 -> "R-3 is used twice")
    )
  }

  test("spec-mode AC-2.2: a criterion out of its place is told") {
    assertEquals(
      messages("- AC-1.1. early\n## R-1. A\n- AC-2.1. other\n"),
      Vector(1 -> "AC-1.1 is not under a requirement", 3 -> "AC-2.1 is under R-1")
    )
  }

  test("spec-mode AC-2.2: the order in the file does not matter, and examples in code are not read") {
    assertEquals(
      messages("## R-2. B\n## R-1. A\n```\n## R-1. An example\n```\nTests are linked to AC-9.9 by name.\n"),
      Vector.empty
    )
  }

  test("only the requirements of a feature are checked") {
    assert(Specs.problems("specs/users/requirements.md", "## R-2. B\n").nonEmpty)
    assert(Specs.problems("module/specs/users/requirements.md", "## R-2. B\n").nonEmpty)
    assert(Specs.problems("docs/requirements.md", "## R-2. B\n").isEmpty)
    assert(Specs.problems("specs/users/design.md", "## R-2. B\n").isEmpty)
  }

class AppSpecsTest extends AppSuite:
  override protected def files =
    Map("specs/users/requirements.md" -> "## R-1. A\n- AC-1.1. a\n- AC-1.1. b\n", "Main.java" -> "class Main {}\n")

  test("spec-mode AC-2.2: the open requirements show a wrong number among the problems") {
    open("specs/users/requirements.md")
    waitFor("the problem is shown")(ide.problemsList.getItems.toString.contains("AC-1.1 is used twice"))
  }
