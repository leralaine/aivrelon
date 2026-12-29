package forge

import java.nio.file.{Files, Path}

class ProjectTestsTest extends munit.FunSuite:
  test("reads a report of Maven or Gradle and finds the test and the line") {
    val folder = Files.createTempDirectory("aivrelon-junit-")
    val source = Files.createDirectories(folder.resolve("src/test/java/shop")).resolve("CartTest.java")
    Files.writeString(source, "class CartTest {}")
    val xml =
      """<?xml version="1.0"?><testsuite>
      <testcase name="adds" classname="shop.CartTest" time="0.012"/>
      <testcase name="fails" classname="shop.CartTest" time="1"><failure message="expected 2">org.opentest4j.AssertionFailedError: expected 2
        at shop.CartTest.fails(CartTest.java:17)</failure></testcase>
      <testcase name="later" classname="shop.CartTest" time="0"><skipped/></testcase></testsuite>"""
    val found = ProjectTests.read(xml, folder)
    assertEquals(found.map(_.state), Vector(TestState.Passed, TestState.Failed, TestState.Skipped))
    assertEquals(
      found(1).copy(message = ""),
      TestResult(Some(source), "CartTest > fails", TestState.Failed, 1000, "", Some(17))
    )
  }

  test("a report of pytest names the file and the line itself") {
    val folder = Path.of("/project")
    val xml =
      """<testsuites><testsuite><testcase classname="tests.test_a" name="test_x" file="tests/test_a.py" line="4" time="0.001"/></testsuite></testsuites>"""
    assertEquals(
      ProjectTests.read(xml, folder),
      Vector(TestResult(Some(folder.resolve("tests/test_a.py")), "test_x", TestState.Passed, 1, "", Some(5)))
    )
    assertEquals(
      ProjectTests.read("<!DOCTYPE x [<!ENTITY a SYSTEM \"file:///etc/passwd\">]><testsuite/>", folder),
      Vector.empty
    )
  }

  test("the nearest build file decides how the tests are run") {
    val root = Files.createTempDirectory("aivrelon-mono-")
    val java = Files.createDirectories(root.resolve("service/src"))
    Files.writeString(root.resolve("service/pom.xml"), "<project/>")
    Files.writeString(root.resolve("requirements.txt"), "")
    assertEquals(
      ProjectTests.find(root, Some(java.resolve("A.java"))),
      Some(ProjectTests.Kind.Maven -> root.resolve("service"))
    )
    assertEquals(ProjectTests.find(root, Some(root.resolve("a.py"))), Some(ProjectTests.Kind.Pytest -> root))
    assertEquals(ProjectTests.find(root, None), Some(ProjectTests.Kind.Pytest -> root))
  }
