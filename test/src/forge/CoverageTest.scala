package forge

import java.nio.file.{Files, Path}

class CoverageTest extends munit.FunSuite:
  test("A JaCoCo report says which lines ran, ran in part, or did not run") {
    val folder = Files.createTempDirectory("jacoco")
    val source = folder.resolve("src/main/java/shop/Cart.java")
    Files.createDirectories(source.getParent)
    Files.writeString(source, "class Cart {}")
    val kotlin = folder.resolve("src/main/kotlin/Loose.kt")
    Files.createDirectories(kotlin.getParent)
    Files.writeString(kotlin, "class Loose")
    val xml =
      """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><!DOCTYPE report PUBLIC "-//JACOCO//DTD Report 1.1//EN" "report.dtd">
      <report name="shop"><package name="shop">
      <sourcefile name="Cart.java"><line nr="3" mi="0" ci="4" mb="0" cb="0"/><line nr="4" mi="0" ci="2" mb="1" cb="1"/><line nr="6" mi="3" ci="0" mb="0" cb="0"/></sourcefile>
      <sourcefile name="Loose.kt"><line nr="1" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
      <sourcefile name="Made.java"><line nr="1" mi="0" ci="1" mb="0" cb="0"/></sourcefile>
      </package></report>"""
    val found = Coverage.readJacoco(xml, folder)
    assertEquals(found.keySet, Set(source, kotlin))
    assertEquals(found(source), FileCoverage(Set(3), Set(4), Set(6)))
    assertEquals(found(source).percent, 66)
    assertEquals(found(source).mark(4), Some("partial"))
    assertEquals(found(source).mark(5), None)
  }

  test("A report of coverage.py, with a way that was not taken") {
    val folder = Path.of("/project")
    val json =
      """{"files": {"app/cart.py": {"executed_lines": [1, 2, 3], "missing_lines": [5], "missing_branches": [[3, 5]]},
      "app/__init__.py": {"executed_lines": [], "missing_lines": []}}}"""
    val found = Coverage.readPython(json, folder)
    assertEquals(found(folder.resolve("app/cart.py")), FileCoverage(Set(1, 2), Set(3), Set(5)))
    assertEquals(found(folder.resolve("app/__init__.py")).percent, 100)
  }

  test("Lines that did not run are told in pieces") {
    assertEquals(TestPanel.ranges(Set(9, 3, 4, 5)), "3–5, 9")
  }

  test("Coverage adds to the commands of the tests") {
    val folder = Files.createTempDirectory("maven")
    Files.writeString(folder.resolve("pom.xml"), "<project/>")
    Files.writeString(folder.resolve("mvnw"), "")
    Files.writeString(folder.resolve("mvnw.cmd"), "")
    val plan = ProjectTests.plan(folder, ProjectTests.Kind.Maven, folder, None, coverage = true).toOption.get
    assert(plan.command.exists(_.endsWith(":prepare-agent")), plan.command)
    assert(plan.command.exists(_.endsWith(":report")), plan.command)
    assert(plan.cover.nonEmpty)
    assert(ProjectTests.plan(folder, ProjectTests.Kind.Maven, folder, None).toOption.get.cover.isEmpty)
    val python = ProjectTests.plan(folder, ProjectTests.Kind.Pytest, folder, None, coverage = true).toOption.get
    assertEquals(python.command.slice(1, 4), Vector("-m", "coverage", "run"))
  }
