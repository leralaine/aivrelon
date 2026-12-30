package forge

import java.nio.file.Files

class EditorConfigTest extends munit.FunSuite:
  test("patterns of sections") {
    def yes(glob: String, path: String) = assert(EditorConfig.matches(glob, path), s"$glob should match $path")
    def no(glob: String, path: String) = assert(!EditorConfig.matches(glob, path), s"$glob should not match $path")
    yes("*", "a/b.txt")
    yes("*.{java,kt}", "src/A.kt")
    no("*.{java,kt}", "src/a.py")
    yes("Makefile", "sub/Makefile")
    yes("src/*.js", "src/a.js")
    no("src/*.js", "src/deep/a.js")
    yes("src/**/*.js", "src/deep/a.js")
    yes("src/**/*.js", "src/a.js")
    yes("file[!0-9].c", "filex.c")
    no("file[!0-9].c", "file1.c")
  }

  test("the nearest file and the later section win, root stops the search") {
    val top = Files.createTempDirectory("aivrelon-config-")
    Files.writeString(top.resolve(".editorconfig"), "[*]\nend_of_line = crlf\n")
    val root = Files.createDirectory(top.resolve("project"))
    Files.writeString(
      root.resolve(".editorconfig"),
      "root = true\n\n[*]\nindent_style = space\nindent_size = 4\n\n[*.yml]\nindent_size = 2\n"
    )
    val sub = Files.createDirectory(root.resolve("sub"))
    Files.writeString(sub.resolve(".editorconfig"), "# comment\n[*.go]\nindent_style = tab\n")
    assertEquals(EditorConfig.of(root.resolve("a.py")), EditorConfig(indent = Some("    ")))
    assertEquals(EditorConfig.of(sub.resolve("a.yml")).indent, Some("  "))
    assertEquals(EditorConfig.of(sub.resolve("a.go")).indent, Some("\t"))
  }

  test("nothing changes without settings, and the text is tidied by them") {
    assertEquals(EditorConfig().tidy("a  \nb"), "a  \nb")
    assertEquals(EditorConfig(trimTrailing = true, finalNewline = Some(true)).tidy("a  \nb\t"), "a\nb\n")
    assertEquals(EditorConfig(finalNewline = Some(false)).tidy("a\n\n"), "a")
  }

  test("a saved file gets the line ends of the settings") {
    val root = Files.createTempDirectory("aivrelon-config-").toRealPath()
    Files.writeString(root.resolve(".editorconfig"), "root = true\n[*]\nend_of_line = crlf\n")
    Files.writeString(root.resolve("a.py"), "one\ntwo\n")
    val project = Project.scan(root)
    val file = project.files.find(_.name == "a.py").get
    project.load(file)
    file.code = "one\nthree\n"
    project.save(file)
    assertEquals(Files.readString(root.resolve("a.py")), "one\r\nthree\r\n")
    assert(!project.dirty(file))
  }

  test("lines move by one step of indentation and back") {
    val right = LineEdit.indent("a\nb\n\nc", 0, 4, "  ", back = false)
    assertEquals(right.text, "  a\n  b")
    assertEquals(LineEdit.indent("    a\n\tb\n c", 0, 10, "  ", back = true).text, "  a\nb\nc")
  }
