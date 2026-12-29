package forge

import java.nio.file.{Files, Path}

class PythonHelpTest extends munit.FunSuite:
  private val root = Path.of("/project")

  test("Ruff's mistakes come with the mended text") {
    val output =
      """[{"code":"F401","message":"`os` imported but unused","filename":"/project/a.py","location":{"row":1,"column":8},
      "fix":{"applicability":"safe","message":"Remove unused import: `os`","edits":[{"content":"","location":{"row":1,"column":1},"end_location":{"row":2,"column":1}}]}}]"""
    val found = PythonHelp.ruff(root, output, Some("import os\nprint(1)\n")).head
    assertEquals(found.fixedCode, Some("print(1)\n"))
    assertEquals(found.line -> found.source, 1 -> "Ruff F401")
  }

  test("only errors and a forgotten await are taken from basedpyright") {
    def one(severity: String, rule: String) =
      s"""{"file":"/project/a.py","severity":"$severity","rule":"$rule","message":"m\\nmore","range":{"start":{"line":2,"character":4}}}"""
    val output = s"""{"generalDiagnostics":[${one("error", "reportCallIssue")},${one("warning", "reportAny")},${one(
        "warning",
        "reportUnusedCoroutine"
      )}]}"""
    val found = PythonHelp.pyright(root, output)
    assertEquals(found.map(_.source), Vector("basedpyright reportCallIssue", "basedpyright reportUnusedCoroutine"))
    assertEquals(found.head.line -> found.head.column, 3 -> 5)
    assertEquals(found.head.message, "m")
  }

  test("a name in the path of FastAPI needs an argument of that name") {
    def found(text: String) = Analyzer.find(Vector(Analyzer.Source("a.py", Language.Python, text))).map(_.message)
    assertEquals(found("@app.get(\"/items/{item_id}\")\ndef read(id: int):\n    return id\n").size, 1)
    assertEquals(
      found("@app.get(\"/items/{item_id}\")\ndef read(item_id: int, q: str = Query(None)):\n    return item_id\n"),
      Vector.empty
    )
    assertEquals(
      found("@router.get(\"/a/{path:path}\", name=\"f\")\nasync def read(path: str):\n    return path\n"),
      Vector.empty
    )
  }

  test("what both say is said once") {
    val exact = Diagnostic(3, 1, "x is not defined", "", None, "basedpyright", file = Some("a.py"))
    val lint = Vector(
      Diagnostic(3, 1, "Undefined name x", "", None, "Ruff F821", file = Some("a.py")),
      Diagnostic(3, 9, "Mutable default", "", None, "Ruff B006", file = Some("a.py"))
    )
    assertEquals(PythonHelp.merge(Vector(exact), lint).map(_.source), Vector("basedpyright", "Ruff B006"))
  }

  test("finds the mistakes of a broken project, where the programs are installed") {
    assume(PythonHelp.installed, "Python checks are not installed")
    val folder = Files.createTempDirectory("aivrelon-python-")
    Files.writeString(
      folder.resolve("a.py"),
      "def total(price: int) -> str:\n    return \"total: \" + price\n\n\nasync def wait() -> None:\n    import asyncio\n    asyncio.sleep(1)\n    print(totl)\n"
    )
    Files.writeString(folder.resolve("b.py"), "def total(price)\n    return price\n")
    val found = PythonHelp.check(folder, trusted = false)
    assert(found.exists(item => item.file.contains("a.py") && item.line == 2), found)
    assert(found.exists(item => item.file.contains("a.py") && item.line == 7), found)
    assert(found.exists(item => item.file.contains("a.py") && item.line == 8), found)
    assert(found.exists(item => item.file.contains("b.py") && item.line == 1), found)
  }
