package forge

import java.nio.file.{Files, Path}

class FileTreeTest extends munit.FunSuite:
  private def project() =
    val root = Files.createTempDirectory("aivrelon-tree").toRealPath()
    def file(name: String, text: String = "x") =
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    Vector(
      "src/A.java",
      ".gitignore",
      ".env",
      "photo.png",
      "node_modules/a/index.js",
      ".github/workflows/ci.yml",
      "target/A.class",
      ".git/config"
    ).foreach(file(_))
    root
  test("a folder shows everything that is in it, folders first") {
    val root = project()
    assertEquals(
      Project.list(root).map((path, folder) => path.getFileName.toString + (if folder then "/" else "")),
      Vector(".git/", ".github/", "node_modules/", "src/", "target/", ".env", ".gitignore", "photo.png")
    )
  }
  test("code is what gets analysed, the rest can still be found and opened") {
    val root = project()
    val found = Project.scan(root)
    assertEquals(found.files.map(_.name), Vector("src/A.java"))
    assertEquals(found.others, Vector(".env", ".github/workflows/ci.yml", ".gitignore", "photo.png"))
    val hidden = found.at(root.resolve(".gitignore")).toOption.get
    found.load(hidden)
    assertEquals((hidden.name, hidden.code, found.files.size), (".gitignore", "x", 1))
    assertEquals(found.at(root.resolve(".gitignore")).toOption.get, hidden)
    assert(found.at(root.resolve("missing")).isLeft && found.at(Path.of("/etc/hosts")).isLeft)
  }
  test("every kind of file has its own picture") {
    assertNotEquals(FileIcons.look("a.java"), FileIcons.look("a.kt"))
    assertEquals(FileIcons.look("folder/Dockerfile"), FileIcons.look("dockerfile.dev"))
    assertEquals(FileIcons.look(".env.local").drawing, FileIcons.look("a.pem").drawing)
    // An extension nobody listed gets letters and a colour of its own.
    val strange = FileIcons.look("a.qqz")
    assertEquals((strange.letters, strange.color.length), ("Qq", 7))
    assertEquals(strange, FileIcons.look("other.qqz"))
  }
  test("opening a folder again and again keeps only the items that are in the tree") {
    val root = project()
    val tree = FolderTree(Project.list, () => null, _ => null, _.apply())
    val top = javafx.scene.control.TreeItem("top")
    tree.fill(top, root, Set.empty)
    val source = (0 until top.getChildren.size).map(top.getChildren.get).find(_.getValue == "src").get
    source.setExpanded(true)
    val (files, folders) = (tree.paths.size, tree.folders.size)
    for _ <- 1 to 50 do
      source.setExpanded(false)
      source.setExpanded(true)
    assertEquals((tree.paths.size, tree.folders.size), (files, folders))
    assert(tree.paths.keys.forall(leaf => leaf.getParent.getChildren.contains(leaf)))
    Files.writeString(root.resolve("src/B.java"), "x")
    source.setExpanded(false)
    source.setExpanded(true)
    assert(tree.paths.values.exists(_ == root.resolve("src/B.java")))
  }
