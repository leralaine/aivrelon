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
    "src/main/java/com/example/App.java" ->
      "package com.example;\n\nimport com.example.web.User;\n\nclass App { User user; }\n",
    "src/main/java/com/example/Other.java" ->
      "package com.example;\n\nimport org.other.User;\n\nclass Other { User user; }\n"
  )

  test("new files and folders stay in the project and never write over") {
    val root = project("a.txt" -> "keep")
    assertEquals(TreeFiles.createFile(root, root, ".env").map(Files.exists(_)), Right(true))
    assertEquals(
      TreeFiles.createFile(root, root, "web/index.html").map(root.relativize(_).toString.replace('\\', '/')),
      Right("web/index.html")
    )
    assert(TreeFiles.createFolder(root, root, "docs").isRight)
    for bad <- Vector("a.txt", "..", "../x", "a/../../x", "", "x.", "a:b", "nul", "Con.txt") do
      assert(TreeFiles.createFile(root, root, bad).isLeft, bad)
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
    val changes = MoveCode.plan(root, root.resolve(from), root.resolve(to)).fold(fail(_), identity)
    assertEquals(MoveCode.run(root, root.resolve(from), root.resolve(to), changes), Right(root.resolve(to)))
  private def read(root: Path, name: String) = Files.readString(root.resolve("src/main/java/com/example/" + name))

  test("renaming a class renames it where it is used, and only there") {
    val root = shop()
    relocate(root, s"$web/User.java", s"$web/Account.java")
    assertEquals(
      read(root, "web/Account.java"),
      "package com.example.web;\n\npublic class Account {\n  Account() {}\n}\n"
    )
    assertEquals(
      read(root, "web/Page.java"),
      "package com.example.web;\n\nclass Page { Account owner; UserList all; }\n"
    )
    assertEquals(
      read(root, "App.java"),
      "package com.example;\n\nimport com.example.web.Account;\n\nclass App { Account user; }\n"
    )
    assert(read(root, "Other.java").contains("import org.other.User;\n\nclass Other { User user; }"))
  }
  test("moving a class changes its package and the imports") {
    val root = shop()
    relocate(root, s"$web/User.java", "src/main/java/com/example/model/User.java")
    assert(read(root, "model/User.java").startsWith("package com.example.model;"))
    assert(read(root, "App.java").contains("import com.example.model.User;"))
    assertEquals(
      read(root, "web/Page.java"),
      "package com.example.web;\n\nimport com.example.model.User;\n\nclass Page { User owner; UserList all; }\n"
    )
  }
  test("renaming a package") {
    val root = shop()
    relocate(root, web, "src/main/java/com/example/site")
    assert(read(root, "site/User.java").startsWith("package com.example.site;"))
    assert(read(root, "App.java").contains("import com.example.site.User;"))
  }
  test("only the same class is renamed, whatever stands around it") {
    val root = project(
      "src/p/User.java" -> "package p;\r\npublic class User { String s = \"User\"; Role role; }\r\n",
      "src/p/Role.java" -> "package p;\r\npublic class Role { User user; }\r\n",
      "src/a/A.java" -> "package a;\nimport p.User;\nclass A { User mine; other.User theirs; }\n",
      "src/a/B.scala" -> "package a\nimport p.{Role, User as U}\nimport p._\nclass B(u: U)\n",
      "src/a/K.kt" -> "package a\nimport p.*\nfun k(u: User) = \"User ${User()}\"\n"
    )
    // Not UTF-8: it must neither stop the others nor change.
    val old = Array[Byte]('/', '/', 0xe9.toByte, '\n')
    Files.write(root.resolve("src/a/Old.java"), old)
    relocate(root, "src/p/User.java", "src/q/Account.java")
    def text(name: String) = Files.readString(root.resolve("src/" + name))
    assertEquals(
      text("q/Account.java"),
      "package q;\r\n\r\nimport p.Role;\r\npublic class Account { String s = \"User\"; Role role; }\r\n"
    )
    assertEquals(text("p/Role.java"), "package p;\r\n\r\nimport q.Account;\r\npublic class Role { Account user; }\r\n")
    assertEquals(text("a/A.java"), "package a;\nimport q.Account;\nclass A { Account mine; other.User theirs; }\n")
    assertEquals(text("a/B.scala"), "package a\nimport p.{Role}\nimport q.{Account as U}\nimport p._\nclass B(u: U)\n")
    assertEquals(text("a/K.kt"), "package a\nimport q.Account\nimport p.*\nfun k(u: Account) = \"User ${Account()}\"\n")
    assertEquals(Files.readAllBytes(root.resolve("src/a/Old.java")).toVector, old.toVector)
  }
  test("a file with several declarations takes all of them along") {
    val root = project(
      "src/p/Models.kt" -> "package p\nclass User\nfun hello() = 1\n",
      "src/a/A.kt" -> "package a\nimport p.User\nimport p.hello\n"
    )
    relocate(root, "src/p/Models.kt", "src/q/Models.kt")
    assertEquals(Files.readString(root.resolve("src/a/A.kt")), "package a\nimport q.User\nimport q.hello\n")
  }
  test("a folder that is no package changes no code") {
    val root = project("code/org/demo/Main.java" -> "package org.demo;\nclass Main { int code; }\n")
    assertEquals(MoveCode.plan(root, root.resolve("code"), root.resolve("source")).map(_.size), Right(0))
  }
  test("a failed update puts everything back") {
    val root = shop()
    val (from, to) = (root.resolve(s"$web/User.java"), root.resolve(s"$web/Account.java"))
    val changes = MoveCode.plan(root, from, to).toOption.get
    val last = changes.last.file
    val texts = changes.map(change => change.source -> Files.readString(change.source))
    val missing = MoveCode.Change(from, root.resolve("missing/X.java"), Files.readAllBytes(from), Array.emptyByteArray)
    assert(MoveCode.run(root, from, to, changes :+ missing).left.exists(_.contains("Nothing was changed")))
    assertEquals(texts.map((path, _) => path -> Files.readString(path)), texts)
    assert(!Files.exists(to), last.toString)
  }
  test("changing only the letters renames") {
    val root = project("user.txt" -> "1")
    assert(TreeFiles.move(root, root.resolve("user.txt"), root.resolve("User.txt")).isRight)
    assertEquals(Project.list(root).map(_._1.getFileName.toString), Vector("User.txt"))
  }
  test("what a junction leads to is never touched") {
    assume(PlatformTools.windows)
    val outside = project("p/User.java" -> "package p;\nclass User {}\n")
    val root = project("a/p/User.java" -> "package p;\nclass User {}\n")
    val link = root.resolve("a/link")
    assertEquals(new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString, outside.toString).start().waitFor(), 0)
    val changes = MoveCode.plan(root, root.resolve("a/p/User.java"), root.resolve("a/p/Account.java")).toOption.get
    assertEquals(changes.map(_.source), Vector(root.resolve("a/p/User.java")))
    assert(!TreeFiles.within(root, link.resolve("p/User.java")) && TreeFiles.within(root, link))
    assert(TreeFiles.copy(root, root.resolve("a"), root, "b").isLeft && !Files.exists(root.resolve("b")))
    TreeFiles.erase(root.resolve("a"))
    assert(!Files.exists(root.resolve("a")) && Files.exists(outside.resolve("p/User.java")))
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
