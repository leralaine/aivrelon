package forge

import java.nio.file.Files

class IgnoreTest extends munit.FunSuite:
  test("what .gitignore names is not read, and a later line can bring a file back") {
    val root = Files.createTempDirectory("aivrelon-ignore")
    def put(name: String, text: String = "x") =
      val path = root.resolve(name)
      Files.createDirectories(path.getParent)
      Files.writeString(path, text)
    put(".gitignore", "# built\nout/\n*.log\n!keep.log\n/secret.py\ndocs/**/draft.md\n")
    put("sub/.gitignore", "local.py\n")
    Vector(
      "main.py",
      "out/made.py",
      "a.log",
      "keep.log",
      "secret.py",
      "sub/secret.py",
      "docs/a/b/draft.md",
      "docs/draft.md",
      "sub/local.py",
      "local.py",
      "sub/out/other.py",
      "src/out.py"
    ).foreach(put(_))
    assertEquals(Project.scan(root).files.map(_.name), Vector("local.py", "main.py", "src/out.py", "sub/secret.py"))
    assert(!Project.scan(root).others.exists(_.endsWith("a.log")))
    assert(Project.scan(root).others.contains("keep.log"))
  }

  test("a file is parsed again only when it changed") {
    val root = Files.createTempDirectory("aivrelon-index")
    Files.writeString(root.resolve("A.java"), "class A { void one() {} }")
    Files.writeString(root.resolve("B.java"), "class B {}")
    val index = SymbolIndex()
    def read(project: Project) =
      index.read(project.files.map(file => (file, None, project.paths.get(file))), project.peek)
    assertEquals(read(Project.scan(root)).map(_.label), Vector("A", "A.one()", "B"))
    assertEquals(index.parsed, 2)
    read(Project.scan(root))
    assertEquals(index.parsed, 0)
    Files.writeString(root.resolve("B.java"), "class B { void two() {} }")
    assert(read(Project.scan(root)).exists(_.label == "B.two()"))
    assertEquals(index.parsed, 1)
  }

  test("each language's reader gives the symbols, and a file that stops the compiler is read alone") {
    val root = Files.createTempDirectory("aivrelon-index")
    Files.writeString(root.resolve("A.java"), "class A { void one() {} }")
    Files.writeString(root.resolve("Broken.java"), "class Broken { void f( {")
    Files.writeString(root.resolve("K.kt"), "class K {\n  fun two() = 2\n}\n")
    val project = Project.scan(root)
    val found = SymbolIndex().read(project.files.map(file => (file, None, project.paths.get(file))), project.peek)
    assert(found.exists(_.label == "A.one()"), found)
    assert(found.exists(symbol => symbol.file == "K.kt" && symbol.name == "K"), found)
  }
