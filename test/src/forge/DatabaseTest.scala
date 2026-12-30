package forge

import java.nio.file.Files

class DatabaseTest extends munit.FunSuite:
  private val none = (name: String) => None
  private val here = (name: String) => Some("/usr/bin/" + name)

  test("a real SQLite file is read, and changed only when that is allowed") {
    val sqlite = PlatformTools.locate("sqlite3")
    assume(sqlite.nonEmpty, "sqlite3 is not installed")
    val root = Files.createTempDirectory("aivrelon-db")
    val file = root.resolve("shop.db")
    Files.writeString(root.resolve("not.db"), "text")
    val source = DbSource.Sqlite(file)
    assert(Database.run(source, "CREATE TABLE orders (id INTEGER, note TEXT)", write = true).isRight)
    assert(Database.run(source, "INSERT INTO orders VALUES (1, 'a, \"b\"\nc'), (2, NULL)", write = true).isRight)
    assertEquals(Database.files(root, Seq("shop.db", "not.db", "readme.md")), Vector(source))
    assertEquals(
      Database.run(source, "SELECT * FROM orders", write = false).map(a => (a.columns, a.rows)),
      Right((Vector("id", "note"), Vector(Vector("1", "a, \"b\"\nc"), Vector("2", ""))))
    )
    assert(Database.run(source, "DELETE FROM orders", write = false).isLeft)
    assert(Database.run(source, ".shell echo no", write = true).isLeft)
    assert(Database.run(source, "SELECT 1;\n.shell echo no", write = true).isLeft)
    assertEquals(
      Database.run(source, "SELECT count(*) FROM orders", write = false).map(_.rows),
      Right(Vector(Vector("2")))
    )
    assert(Database.run(
      source,
      Database.columns(source),
      write = false
    ).exists(_.rows.contains(Vector("orders", "note", "TEXT"))))
    assert(Database.run(source, Database.select("orders"), write = false).exists(_.total == 2))
  }

  test("PostgreSQL is read only unless allowed, and no password is kept") {
    val url = DbSource.Postgres("postgresql://anna@localhost:5432/shop")
    assert(Database.address("postgresql://anna@localhost/shop").isRight)
    assert(Database.address("postgresql://anna:secret@localhost/shop").isLeft)
    assert(Database.address("postgresql://localhost/shop?password=secret").isLeft)
    assert(Database.check("select ';' as a;", write = false, url).isRight)
    Vector("delete from t", "select 1; delete from t", "commit; drop table t").foreach(sql =>
      assert(Database.check(sql, write = false, url).isLeft, sql)
    )
    Vector("\\! ls", "select 1 \\g |ls").foreach(sql => assert(Database.check(sql, write = true, url).isLeft, sql))
    val (argv, environment) = Database.command(url, "select 1", write = false, here).toOption.get
    assert(argv.contains("--no-password"))
    assertEquals(environment("PGOPTIONS"), "-c default_transaction_read_only=on")
    val (inside, _) =
      Database.command(DbSource.Container("pg"), "select '$(rm -rf /)'", write = false, here).toOption.get
    assertEquals(inside.last, "select '$(rm -rf /)'")
    assert(!inside(inside.size - 3).contains("rm -rf"))
    assert(Database.command(url, "select 1", write = false, none).isLeft)
  }

  test("MySQL is read only unless allowed, its own commands are refused, and its answer is read") {
    assert(Database.address("mysql://anna:secret@localhost/shop").isLeft)
    assertEquals(
      Database.address("mysql://anna@localhost:3306/shop").map(Database.source),
      Right(DbSource.Mysql("mysql://anna@localhost:3306/shop"))
    )
    assertEquals(Database.source("postgresql://a@b/c"), DbSource.Postgres("postgresql://a@b/c"))
    val url = DbSource.Mysql("mysql://anna@db.local:3307/shop")
    val (argv, _) = Database.command(url, "select 1", write = false, here).toOption.get
    assertEquals(
      argv,
      Vector(
        "/usr/bin/mysql",
        "--batch",
        "--init-command=SET SESSION TRANSACTION READ ONLY",
        "--protocol=TCP",
        "-h",
        "db.local",
        "-P",
        "3307",
        "-u",
        "anna",
        "shop",
        "-e",
        "select 1"
      )
    )
    assert(Database.command(
      url,
      "update t set a = 1",
      write = true,
      here
    ).toOption.get._1.contains("--init-command=SET SESSION TRANSACTION READ WRITE"))
    Vector("system ls", "select 1; source /etc/passwd", "\\! ls", "SYSTEM rm -rf /").foreach(sql =>
      assert(Database.check(sql, write = true, url).isLeft, sql)
    )
    assert(Database.check("select 'system' as word", write = false, url).isRight)
    val (inside, _) =
      Database.command(DbSource.Container("db", mysql = true), "select '$(rm -rf /)'", write = false, here).toOption.get
    assertEquals(inside.takeRight(2), Vector("select '$(rm -rf /)'", "SET SESSION TRANSACTION READ ONLY"))
    assert(!inside(inside.size - 4).contains("rm -rf"))
    assertEquals(
      Database.tabs("a\tb\nx\\ty\tline\\nnext\n1\tNULL\n"),
      Vector(Vector("a", "b"), Vector("x\ty", "line\nnext"), Vector("1", "NULL"))
    )
    assertEquals(Database.select("shop.order", mysql = true), "SELECT * FROM `shop`.`order` LIMIT 100")
    assert(Database.tables(url).contains("CONCAT(table_schema"))
    assertEquals(DbSource.Container("db", mysql = true).title, "MySQL in container db")
  }

  /** A real server in a container: started from an image that is already here, asked, and removed. Nothing is
    * downloaded: without Docker or without the image the test is skipped.
    */
  private def real(image: String, mysql: Boolean, environment: String*): Unit =
    val docker = PlatformTools.locate("docker")
    assume(docker.nonEmpty, "docker is not installed")
    def sh(args: String*) = scala.util.Try {
      val process = ProcessBuilder((docker.get +: args)*).redirectErrorStream(true).start()
      val out = String(process.getInputStream.readAllBytes())
      (process.waitFor(), out)
    }.getOrElse((1, ""))
    assume(sh("info")._1 == 0, "Docker is not running")
    assume(sh("image", "inspect", image)._1 == 0, image + " is not here: docker pull " + image)
    val name = "aivrelon-test-" + (if mysql then "mysql-" else "pg-") + ProcessHandle.current.pid
    val started = sh((Vector("run", "-d", "--rm", "--name", name) ++ environment.flatMap(Vector("-e", _)) :+ image)*)
    assertEquals(started._1, 0, started._2)
    try
      val source = DbSource.Container(name, mysql)
      val end = System.nanoTime() + 120_000_000_000L
      while Database.run(source, "SELECT 1", write = false).isLeft && System.nanoTime() < end do Thread.sleep(1000)
      assertEquals(Database.run(source, "SELECT 1", write = false).map(_.rows), Right(Vector(Vector("1"))))
      val made = Database.run(
        source,
        "CREATE TABLE shop_order (id INT, item VARCHAR(20)); INSERT INTO shop_order VALUES (1, 'tea, hot'), (2, 'line\tend')",
        write = true
      )
      assert(made.isRight, made)
      // The server refuses the change, not only the look at the first word.
      val refused = Database.run(source, "INSERT INTO shop_order VALUES (3, 'x')", write = false)
      assert(refused.isLeft, refused)
      val sneaky = Database.run(source, "SELECT 1; INSERT INTO shop_order VALUES (3, 'x')", write = false)
      assert(sneaky.isLeft, sneaky)
      val rows = Database.run(source, "SELECT id, item FROM shop_order ORDER BY id", write = false)
      assertEquals(
        rows.map(answer => answer.columns -> answer.rows),
        Right(Vector("id", "item") -> Vector(Vector("1", "tea, hot"), Vector("2", "line\tend")))
      )
      val tables = Database.run(source, Database.tables(source), write = false).map(_.rows.flatten)
      assert(tables.exists(_.exists(_.endsWith(".shop_order"))), tables)
      val table = tables.toOption.get.find(_.endsWith(".shop_order")).get
      assertEquals(Database.run(source, Database.select(table, mysql), write = false).map(_.total), Right(2))
      assert(Database.run(source, Database.columns(source), write = false).exists(_.rows.exists(_.contains("item"))))
    finally sh("rm", "-f", name)

  test("a real PostgreSQL in a container is read, and changed only when that is allowed") {
    real("postgres:17", mysql = false, "POSTGRES_PASSWORD=aivrelon-test")
  }

  test("a real MySQL in a container is read, and changed only when that is allowed") {
    real("mysql:8.4", mysql = true, "MYSQL_ROOT_PASSWORD=aivrelon-test", "MYSQL_DATABASE=shop")
  }

  test("what Docker says about containers is read, and a missing Docker is said") {
    val found =
      Docker.read("""{"Names":"web","Image":"postgres:18","State":"running","Status":"Up 2 hours","Ports":"5432/tcp"}
{"Names":"old","Image":"redis","State":"exited","Status":"Exited (0)","Ports":""}
not json""")
    assertEquals(found.map(c => (c.name, c.running)), Vector(("web", true), ("old", false)))
    assert(Docker.run(Seq("ps"), program = None).isLeft)
  }
