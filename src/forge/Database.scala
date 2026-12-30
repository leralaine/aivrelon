package forge

import java.nio.file.{Files, Path}
import scala.concurrent.duration.*
import scala.util.Try

/** A database of a project: a SQLite file, or PostgreSQL or MySQL (MariaDB too) by an address or inside a container. */
enum DbSource:
  case Sqlite(file: Path)
  case Postgres(url: String)
  case Mysql(url: String)
  case Container(name: String, mysql: Boolean = false)
  def title: String = this match
    case Sqlite(file)           => "SQLite · " + file.getFileName
    case Postgres(url)          => "PostgreSQL · " + url.substring(url.indexOf("//") + 2)
    case Mysql(url)             => "MySQL · " + url.substring(url.indexOf("//") + 2)
    case Container(name, false) => "PostgreSQL in container " + name
    case Container(name, true)  => "MySQL in container " + name

  /** MySQL and MariaDB answer in their own way: other quotes, no `||`, tabs instead of commas. */
  def isMysql: Boolean = this match
    case Mysql(_) | Container(_, true) => true
    case _                             => false

/** Rows of an answer; the first are the names of the columns. */
final case class DbAnswer(columns: Vector[String], rows: Vector[Vector[String]], total: Int)

/** Real databases, asked through their own programs. Nothing is changed unless the person allows it. */
object Database:
  val shown = 500

  /** The SQLite files among these names of a project. */
  def files(root: Path, names: Seq[String]): Vector[DbSource] =
    names.iterator.filter(name => Vector(".db", ".sqlite", ".sqlite3").exists(name.toLowerCase.endsWith)).map(
      root.resolve(_)
    ).filter(isSqlite).take(50).map(DbSource.Sqlite(_)).toVector
  private def isSqlite(file: Path): Boolean =
    Try(scala.util.Using.resource(Files.newInputStream(file))(in =>
      String(in.readNBytes(15), "ISO-8859-1") == "SQLite format 3"
    )).getOrElse(false)

  /** An address without a password: psql takes that from ~/.pgpass, mysql from ~/.my.cnf, and aivrelon keeps none. */
  def address(text: String): Either[String, String] =
    val url = text.trim
    if !url.matches("(postgres(ql)?|mysql|mariadb)://[^\\s]+") then
      Left("Write an address like postgresql://user@localhost:5432/shop or mysql://user@localhost:3306/shop")
    else if url.matches("[a-z]+://[^/@]*:[^/@]*@.*") || url.toLowerCase.contains("password=") then
      Left(
        "Leave the password out. psql reads it from ~/.pgpass and mysql from ~/.my.cnf; aivrelon does not keep passwords."
      )
    else if url.startsWith("m") && mysqlParts(url).isEmpty then
      Left("Write an address like mysql://user@localhost:3306/shop")
    else Right(url)

  /** The source an address names. */
  def source(url: String): DbSource =
    if url.startsWith("mysql") || url.startsWith("mariadb") then DbSource.Mysql(url) else DbSource.Postgres(url)

  /** mysql takes no address: its host, port, user and database become arguments. */
  def mysqlParts(url: String): Option[Vector[String]] =
    Try(java.net.URI.create(url)).toOption.filter(uri => uri.getHost != null && uri.getQuery == null).map { uri =>
      Vector("--protocol=TCP", "-h", uri.getHost) ++
        Option.when(uri.getPort > 0)(Vector("-P", uri.getPort.toString)).toVector.flatten ++
        Option(uri.getUserInfo).filter(_.nonEmpty).toVector.flatMap(user => Vector("-u", user)) ++
        Option(uri.getPath).map(_.stripPrefix("/")).filter(_.nonEmpty).toVector
    }

  /** The query without its texts and comments, to look at what it does. */
  private def bare(sql: String): String =
    sql.replaceAll("(?s)'(?:[^']|'')*'|\"(?:[^\"]|\"\")*\"|--[^\n]*|/\\*.*?\\*/", " ")

  /** A command for the program of the database itself (`.shell`, `\!`) is never passed on. The look at the first word
    * only catches a mistake early and protects nothing: what keeps the data safe is the read-only mode of the database
    * itself, set in `command`.
    */
  def check(sql: String, write: Boolean, source: DbSource): Either[String, Unit] =
    val code = bare(sql).trim
    val words = code.toLowerCase
    val sqlite = source.isInstanceOf[DbSource.Sqlite]
    // The client of MySQL runs some words itself, even with -e: system starts a program, source reads a file.
    val client = source.isMysql && code.split(';').exists(_.trim.toLowerCase.matches(
      "(?s)(system|source|pager|nopager|tee|notee|edit|connect|delimiter|prompt|charset|rehash|query_attributes|ssl_session_data_print)\\b.*"
    ))
    if sql.isBlank then Left("Write a query first.")
    else if sqlite && sql.linesIterator.exists(_.trim.startsWith(".")) || !sqlite && code.contains('\\') || client then
      Left("Commands of the database program are not run here, only SQL.")
    else if write || sqlite then Right(())
    else if code.stripSuffix(";").contains(';') then Left("One statement at a time, or tick “Allow changes”.")
    else if !words.matches("(?s)(select|with|show|explain|table|values)\\b.*") then
      Left("This query may change data. Tick “Allow changes” to run it.")
    else Right(())

  def changes(sql: String): Boolean =
    !bare(sql).trim.toLowerCase.matches("(?s)(select|show|explain|table|values|pragma)\\b.*")

  /** What MySQL is told first: the session may only read, unless changes are allowed. */
  private def mysqlGuard(write: Boolean) = "SET SESSION TRANSACTION " + (if write then "READ WRITE" else "READ ONLY")

  /** `program` finds sqlite3, psql, mysql or docker on this computer. */
  def command(
    source: DbSource,
    sql: String,
    write: Boolean,
    program: String => Option[String]
  ): Either[String, (Seq[String], Map[String, String])] =
    def need(name: String) = program(name).toRight(name + " was not found on this computer.")
    val guard = "-c default_transaction_read_only=" + (if write then "off" else "on")
    check(sql, write, source).flatMap { _ =>
      source match
        case DbSource.Sqlite(file) => need("sqlite3").map(sqlite =>
            (
              Vector(sqlite, "-safe", "-bail", "-header", "-csv") ++ Option.when(!write)("-readonly") ++
                Vector(file.toString, sql),
              Map.empty
            )
          )
        case DbSource.Postgres(url) => need("psql").map(psql =>
            (
              Vector(psql, "--no-psqlrc", "--no-password", "--csv", "-v", "ON_ERROR_STOP=1", "-d", url, "-c", sql),
              Map("PGOPTIONS" -> guard)
            )
          )
        case DbSource.Mysql(url) => need("mysql").flatMap(mysql =>
            mysqlParts(url).toRight("Write an address like mysql://user@localhost:3306/shop").map(parts =>
              (Vector(mysql, "--batch", "--init-command=" + mysqlGuard(write)) ++ parts ++ Vector("-e", sql), Map.empty)
            )
          )
        case DbSource.Container(name, true) => need("docker").map(docker =>
            // The password stays inside the container: the official image keeps it in its own variables.
            (
              Vector(
                docker,
                "exec",
                name,
                "sh",
                "-c",
                "MYSQL_PWD=\"${MYSQL_PASSWORD:-${MYSQL_ROOT_PASSWORD:-${MARIADB_PASSWORD:-$MARIADB_ROOT_PASSWORD}}}\" exec \"$(command -v mysql || command -v mariadb)\" --batch --init-command=\"$2\" -u\"${MYSQL_USER:-${MARIADB_USER:-root}}\" ${MYSQL_DATABASE:+\"$MYSQL_DATABASE\"} ${MARIADB_DATABASE:+\"$MARIADB_DATABASE\"} -e \"$1\"",
                "sh",
                sql,
                mysqlGuard(write)
              ),
              Map.empty
            )
          )
        case DbSource.Container(name, false) => need("docker").map(docker =>
            // The query is an argument of the shell, never a part of its script.
            (
              Vector(
                docker,
                "exec",
                "-e",
                "PGOPTIONS=" + guard,
                name,
                "sh",
                "-c",
                "exec psql --no-psqlrc --csv -v ON_ERROR_STOP=1 -U \"${POSTGRES_USER:-postgres}\" -d \"${POSTGRES_DB:-${POSTGRES_USER:-postgres}}\" -c \"$1\"",
                "sh",
                sql
              ),
              Map.empty
            )
          )
    }

  /** Waits for the answer, so it is called beside the window. */
  def run(
    source: DbSource,
    sql: String,
    write: Boolean,
    program: String => Option[String] = PlatformTools.locate
  ): Either[String, DbAnswer] =
    command(source, sql, write, program).flatMap { (argv, environment) =>
      Try {
        val result = CliRunner.start(argv, Path.of(sys.props("user.home")), 30.seconds, environment).result.get()
        if result.timedOut then Left("The query took more than 30 seconds and was stopped.")
        else if result.exitCode != 0 then Left(result.combinedOutput)
        else
          val all = if source.isMysql then tabs(result.stdout) else csv(result.stdout)
          Right(DbAnswer(all.headOption.getOrElse(Vector.empty), all.drop(1).take(shown), (all.size - 1).max(0)))
      }.toEither.left.map(InBackground.message).flatten
    }

  private val mysqlSystem = "('mysql','information_schema','performance_schema','sys')"
  def tables(source: DbSource): String = source match
    case found if found.isMysql =>
      s"SELECT CONCAT(table_schema, '.', table_name) FROM information_schema.tables WHERE table_schema NOT IN $mysqlSystem ORDER BY 1"
    case _: DbSource.Sqlite =>
      "SELECT name FROM sqlite_master WHERE type IN ('table','view') AND name NOT LIKE 'sqlite_%' ORDER BY name"
    case _ =>
      "SELECT table_schema || '.' || table_name FROM information_schema.tables WHERE table_schema NOT IN ('pg_catalog','information_schema') ORDER BY 1"
  def columns(source: DbSource): String = source match
    case found if found.isMysql =>
      s"SELECT CONCAT(table_schema, '.', table_name), column_name, data_type FROM information_schema.columns WHERE table_schema NOT IN $mysqlSystem ORDER BY 1, ordinal_position"
    case _: DbSource.Sqlite =>
      "SELECT m.name, p.name, p.type FROM sqlite_master m JOIN pragma_table_info(m.name) p WHERE m.type IN ('table','view') AND m.name NOT LIKE 'sqlite_%' ORDER BY m.name, p.cid"
    case _ =>
      "SELECT table_schema || '.' || table_name, column_name, data_type FROM information_schema.columns WHERE table_schema NOT IN ('pg_catalog','information_schema') ORDER BY 1, ordinal_position"
  def select(table: String, mysql: Boolean = false): String =
    val quote = if mysql then "`" else "\""
    "SELECT * FROM " + table.split('.').map(part => quote + part.replace(quote, quote + quote) + quote).mkString(".") +
      " LIMIT 100"

  /** The answer of `mysql --batch`: tabs between fields, and \t, \n, \\ and \0 written as escapes. */
  def tabs(text: String): Vector[Vector[String]] =
    def plain(field: String): String =
      val out = StringBuilder()
      var i = 0
      while i < field.length do
        val c = field.charAt(i)
        if c == '\\' && i + 1 < field.length then
          out +=
            (field.charAt(i + 1) match
              case 'n'   => '\n'
              case 't'   => '\t'
              case '0'   => '\u0000'
              case other => other)
          i += 2
        else
          out += c
          i += 1
      out.toString
    text.linesIterator.filter(_.nonEmpty).map(_.split("\t", -1).toVector.map(plain)).toVector

  /** Comma separated values: a field in quotes may hold commas, quotes and line ends. */
  def csv(text: String): Vector[Vector[String]] =
    val rows = Vector.newBuilder[Vector[String]]
    var row = Vector.empty[String]
    val field = StringBuilder()
    var quoted = false
    var started = false
    var i = 0
    def endField(): Unit = { row :+= field.toString; field.clear() }
    while i < text.length do
      val c = text.charAt(i)
      if quoted then
        if c != '"' then field += c
        else if i + 1 < text.length && text.charAt(i + 1) == '"' then { field += '"'; i += 1 }
        else quoted = false
      else
        c match
          case '"'   => quoted = true; started = true
          case ','   => endField(); started = true
          case '\r'  =>
          case '\n'  => endField(); rows += row; row = Vector.empty; started = false
          case other => field += other; started = true
      i += 1
    if started then { endField(); rows += row }
    rows.result()
