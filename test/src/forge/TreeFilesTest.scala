package forge

import java.nio.file.{Files, Path}

class TreeFilesTest extends munit.FunSuite:
  private def project(files: (String, String)*): Path =
    val root = Files.createTempDirectory("aivrelon-menu").toRealPath()
    files.foreach { (name, text) =>
      Files.createDirectories(root.resolve(name).getParent)
      Files.writeString(root.resolve(name), text)
    }
    root
  private val web = "src/main/java/com/example/web"
  private def shop() = project(
    s"$web/User.java" -> "package com.example.web;\n\npublic class User {\n  User() {}\n}\n",
    s"$web/Page.java" -> "package com.example.web;\n\nclass Page { User owner; UserList all; }\n",
    "src/main/java/com/example/App.java" -> "package com.example;\n\nimport com.example.web.User;\n\nclass App { User user; }\n",
    "src/main/java/com/example/Other.java" -> "package com.example;\n\nimport org.other.User;\n\nclass Other { User user; }\n")

  test("new files and folders stay in the project and never write over") {
    val root = project("a.txt" -> "keep")
    assertEquals(TreeFiles.createFile(root, root, ".env").map(Files.exists(_)), Right(true))
    assertEquals(TreeFiles.createFile(root, root, "web/index.html").map(root.relativize(_).toString.replace('\\', '/')), Right("web/index.html"))
    assert(TreeFiles.createFolder(root, root, "docs").isRight)
    for bad <- Vector("a.txt", "..", "../x", "a/../../x", "", "x.", "a:b") do assert(TreeFiles.createFile(root, root, bad).isLeft, bad)
    assertEquals(Files.readString(root.resolve("a.txt")), "keep")
  }
  test("a new class gets its package from the folder") {
    val root = shop()
    val made = TreeFiles.createType(root, root.resolve(web), "java", "Record", "api.Login").toOption.get
    assertEquals(Files.readString(made), "package com.example.web.api;\n\npublic record Login() {\n}\n")
    assert(TreeFiles.createType(root, root.resolve(web), "java", "Class", "1Bad").isLeft)
  }
  test("paths of a class") {
    val root = shop()
    val user = root.resolve(s"$web/User.java")
    assertEquals(TreeFiles.classPath(root, user), "com/example/web/User.java")
    assertEquals(TreeFiles.qualifiedName(root, user), Some("com.example.web.User"))
    assertEquals(TreeFiles.qualifiedName(root, root.resolve(web)), Some("com.example.web"))
    // Without the usual folders the package line of the files tells where packages begin.
    val flat = project("code/org/demo/Main.java" -> "package org.demo;\nclass Main {}\n")
    assertEquals(TreeFiles.classPath(flat, flat.resolve("code/org/demo/Main.java")), "org/demo/Main.java")
  }
  private def relocate(root: Path, from: String, to: String): Unit =
    val changes = TreeFiles.references(root, root.resolve(from), root.resolve(to))
    assert(TreeFiles.move(root, root.resolve(from), root.resolve(to)).isRight)
    changes.foreach(change => Files.writeString(change.file, change.text))
  private def read(root: Path, name: String) = Files.readString(root.resolve("src/main/java/com/example/" + name))

  test("renaming a class renames it where it is used, and only there") {
    val root = shop()
    relocate(root, s"$web/User.java", s"$web/Account.java")
    assertEquals(read(root, "web/Account.java"), "package com.example.web;\n\npublic class Account {\n  Account() {}\n}\n")
    assertEquals(read(root, "web/Page.java"), "package com.example.web;\n\nclass Page { Account owner; UserList all; }\n")
    assertEquals(read(root, "App.java"), "package com.example;\n\nimport com.example.web.Account;\n\nclass App { Account user; }\n")
    assert(read(root, "Other.java").contains("import org.other.User;\n\nclass Other { User user; }"))
  }
  test("moving a class changes its package and the imports") {
    val root = shop()
    relocate(root, s"$web/User.java", "src/main/java/com/example/model/User.java")
    assert(read(root, "model/User.java").startsWith("package com.example.model;"))
    assert(read(root, "App.java").contains("import com.example.model.User;"))
    assertEquals(read(root, "web/Page.java"), "package com.example.web;\n\nimport com.example.model.User;\n\nclass Page { User owner; UserList all; }\n")
  }
  test("renaming a package") {
    val root = shop()
    relocate(root, web, "src/main/java/com/example/site")
    assert(read(root, "site/User.java").startsWith("package com.example.site;"))
    assert(read(root, "App.java").contains("import com.example.site.User;"))
  }
  test("moving and copying are safe") {
    val root = project("a/one.txt" -> "1", "a/two.txt" -> "2")
    assert(TreeFiles.move(root, root.resolve("a/one.txt"), root.resolve("a/two.txt")).isLeft)
    assert(TreeFiles.move(root, root.resolve("a"), root.resolve("a/b/a")).isLeft)
    assert(TreeFiles.move(root, root, root.resolve("x")).isLeft)
    assert(TreeFiles.move(root, root.resolve("a/one.txt"), root.resolve("a/One.txt")).isRight)
    assertEquals(TreeFiles.freeName(root.resolve("a"), "two.txt", isFolder = false), "two copy.txt")
    assert(TreeFiles.copy(root, root.resolve("a"), root, "a copy").isRight)
    assertEquals(Files.readString(root.resolve("a copy/two.txt")), "2")
    assert(TreeFiles.copy(root, root.resolve("a"), root.resolve("a"), "a").isLeft)
    TreeFiles.erase(root.resolve("a copy"))
    assert(!Files.exists(root.resolve("a copy")) && Files.exists(root.resolve("a/two.txt")))
  }
