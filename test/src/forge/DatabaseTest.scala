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

  test("what Docker says about containers is read, and a missing Docker is said") {
    val found =
      Docker.read("""{"Names":"web","Image":"postgres:18","State":"running","Status":"Up 2 hours","Ports":"5432/tcp"}
{"Names":"old","Image":"redis","State":"exited","Status":"Exited (0)","Ports":""}
not json""")
    assertEquals(found.map(c => (c.name, c.running)), Vector(("web", true), ("old", false)))
    assert(Docker.run(Seq("ps"), program = None).isLeft)
  }
