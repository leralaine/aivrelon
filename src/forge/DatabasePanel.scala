package forge

import javafx.beans.property.ReadOnlyStringWrapper
import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.util.StringConverter
import java.nio.file.Path
import java.util.prefs.Preferences
import scala.jdk.CollectionConverters.*

object DatabasePanel:
  trait Ide:
    def root: Option[Path]
    def names: Seq[String]
    def memory: Preferences
    def ui: Ui
    def log(text: String): Unit

/** The Database side panel. */
final class DatabasePanel(ide: DatabasePanel.Ide):
  private val sources = ComboBox[DbSource]()
  private val tables = ComboBox[String]()
  private val query = TextArea()
  private val write = CheckBox("Allow changes")
  private val result = TableView[Vector[String]]()
  private val status = Ui.label("", "muted small wrap")
  private var schema = ""
  private var asked = 0

  sources.setConverter(new StringConverter[DbSource]:
    def toString(source: DbSource) = if source == null then "" else source.title
    def fromString(text: String) = null)
  sources.setMaxWidth(Double.MaxValue)
  sources.setAccessibleText("Database")
  tables.setMaxWidth(Double.MaxValue)
  tables.setAccessibleText("Table")
  query.setPromptText("SELECT ...")
  query.setPrefRowCount(4)
  query.setAccessibleText("SQL query")
  result.setPlaceholder(Ui.label("No rows", "muted"))
  sources.setOnAction(_ => connect())
  tables.setOnAction(_ =>
    Option(tables.getValue).foreach { table =>
      query.setText(Database.select(table, Option(sources.getValue).exists(_.isMysql)))
      run()
    }
  )

  private def key = ide.root.fold("none")(root => Integer.toHexString(root.toString.hashCode))
  private def addresses: Vector[String] = ide.memory.get(key, "").split("\n").filter(_.nonEmpty).toVector

  /** What the AI may be told: the tables and their columns, never the rows. */
  def described: Option[String] = Option(schema).filter(_.nonEmpty)

  def view(): VBox =
    val body = VBox(
      8,
      sources,
      Ui.row(Ui.button("Refresh")(refresh()), Ui.button("Add PostgreSQL…", "link-button")(add())),
      tables,
      query,
      Ui.row(Ui.button("Run Query", "primary-button")(run()), write),
      status,
      result
    )
    body.getStyleClass.add("side-view")
    VBox.setVgrow(result, Priority.ALWAYS)
    VBox.setVgrow(body, Priority.ALWAYS)
    val box = VBox(Ui.paneHeader("Database"), body)
    VBox.setVgrow(box, Priority.ALWAYS)
    refresh()
    box

  private def refresh(): Unit =
    val root = ide.root
    val names = ide.names
    val kept = addresses.map(Database.source)
    status.setText("Looking for databases...")
    InBackground {
      val files = root.fold(Vector.empty)(Database.files(_, names))
      val containers = Docker.containers().getOrElse(Vector.empty).filter(item =>
        item.running && Vector("postgres", "mysql", "mariadb").exists(item.image.contains)
      ).map(item => DbSource.Container(item.name, !item.image.contains("postgres")))
      files ++ kept ++ containers
    } { found =>
      val all = found.getOrElse(Vector.empty)
      val chosen = Option(sources.getValue).filter(all.contains).orElse(all.headOption)
      sources.setItems(FXCollections.observableArrayList(all.asJava))
      sources.setValue(chosen.orNull)
      if chosen.isEmpty then
        schema = ""
        tables.getItems.clear()
        show(Vector.empty, Vector.empty)
        status.setText(
          "No database found. A SQLite file of the project and a running PostgreSQL or MySQL container appear here by themselves."
        )
      else connect()
    }

  private def add(): Unit =
    ide.ui.prompt(
      "Add a PostgreSQL or MySQL database",
      "postgresql://user@localhost:5432/shop",
      "Add",
      note =
        "Without a password: psql reads it from ~/.pgpass, mysql from ~/.my.cnf. For MySQL write mysql://user@host:3306/name."
    ).foreach { text =>
      Database.address(text) match
        case Left(problem) => status.setText(problem)
        case Right(url)    =>
          ide.memory.put(key, (addresses :+ url).distinct.mkString("\n"))
          sources.setValue(Database.source(url))
          refresh()
    }

  private def connect(): Unit = Option(sources.getValue).foreach { source =>
    asked += 1
    val number = asked
    status.setText("Connecting...")
    InBackground(Database.run(source, Database.tables(source), write = false).map(names =>
      names -> Database.run(source, Database.columns(source), write = false)
    )) { done =>
      if number == asked then
        done.toEither.left.map(InBackground.message).flatten match
          case Left(problem) =>
            schema = ""
            tables.getItems.clear()
            status.setText(problem)
          case Right((names, columns)) =>
            tables.setItems(FXCollections.observableArrayList(names.rows.flatMap(_.headOption).asJava))
            schema = columns.map(_.rows.filter(_.size >= 3).groupBy(_.head).toVector.sortBy(_._1)
              .map((table, all) =>
                s"TABLE $table (" + all.map(row => row(1) + " " + row(2)).mkString(", ") + ")"
              ).mkString("\n")).getOrElse("")
            status.setText(s"${tables.getItems.size} table(s). Read only until you allow changes.")
    }
  }

  private def run(): Unit = Option(sources.getValue).foreach { source =>
    val sql = query.getText
    val allowed = write.isSelected
    if !allowed || !Database.changes(sql) ||
      ide.ui.confirm("Change the database?", source.title + "\n\n" + sql.take(600), "Run", danger = true)
    then
      asked += 1
      val number = asked
      status.setText("Running...")
      InBackground(Database.run(source, sql, allowed)) { done =>
        if number == asked then
          done.toEither.left.map(InBackground.message).flatten match
            case Left(problem) =>
              show(Vector.empty, Vector.empty)
              status.setText(problem)
            case Right(answer) =>
              show(answer.columns, answer.rows)
              status.setText(if answer.total > answer.rows.size then
                s"${answer.total} rows, the first ${answer.rows.size} are shown"
              else s"${answer.total} row(s)")
              ide.log(sql.linesIterator.mkString(" ").take(200) + " → " + answer.total + " row(s)")
      }
  }

  private def show(columns: Vector[String], rows: Vector[Vector[String]]): Unit =
    result.getColumns.clear()
    columns.zipWithIndex.foreach { (name, index) =>
      val column = TableColumn[Vector[String], String](name)
      column.setCellValueFactory(row => ReadOnlyStringWrapper(row.getValue.lift(index).getOrElse("")))
      result.getColumns.add(column)
    }
    result.setItems(FXCollections.observableArrayList(rows.asJava))
