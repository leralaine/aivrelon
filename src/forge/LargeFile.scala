package forge

import javafx.collections.FXCollections
import javafx.scene.control.{Label, ListCell, ListView, TextField}
import javafx.scene.layout.{HBox, Priority, VBox}
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.util.Try
import scala.collection.mutable

/** A file too large for the editor, read where it is looked at: only the places of every hundredth line are kept, and
  * the lines on the screen are read from the disk. Nothing is written.
  */
final class LargeFile(val path: Path, stopped: () => Boolean = () => false):
  import LargeFile.*
  private val file = RandomAccessFile(path.toFile, "r")
  val bytes: Long = file.length
  private val marks = mutable.ArrayBuilder.make[Long]
  val lines: Int =
    val buffer = new Array[Byte](1 << 20)
    var (at, count, last) = (0L, 0L, '\n'.toByte)
    if bytes > 0 then marks += 0L
    file.seek(0)
    var read = file.read(buffer)
    while read > 0 && count < Int.MaxValue - 1 && !stopped() do
      var i = 0
      while i < read do
        if buffer(i) == '\n' && at + i + 1 < bytes then
          count += 1
          if count % every == 0 then marks += at + i + 1
        i += 1
      at += read
      last = buffer(read - 1)
      read = file.read(buffer)
    if bytes == 0 then 0 else (count + 1).toInt
  private val places = marks.result()
  private val pieces = new java.util.LinkedHashMap[Int, Vector[String]](16, 0.75f, true):
    override def removeEldestEntry(eldest: java.util.Map.Entry[Int, Vector[String]]): Boolean = size() > 40

  /** A line that goes on for megabytes is cut: nobody reads it on one line, and the screen would stop. */
  private def piece(number: Int): Vector[String] = synchronized {
    Option(pieces.get(number)).getOrElse {
      file.seek(places(number))
      val input = java.io.BufferedInputStream(java.nio.channels.Channels.newInputStream(file.getChannel), 1 << 16)
      val found = Vector.newBuilder[String]
      val line = java.io.ByteArrayOutputStream()
      var (count, byte) = (0, input.read())
      while count < every && byte >= 0 do
        if byte == '\n' then
          found += String(line.toByteArray, UTF_8).stripSuffix("\r")
          line.reset()
          count += 1
        else if line.size < longest then line.write(byte)
        byte = input.read()
      if count < every && line.size > 0 then found += String(line.toByteArray, UTF_8)
      val made = found.result()
      pieces.put(number, made)
      made
    }
  }
  def line(number: Int): String = piece(number / every).lift(number % every).getOrElse("")

  /** The next line from `from` that has the text, whatever its case; it goes round to the start once. */
  def find(wanted: String, from: Int, stopped: () => Boolean): Option[Int] =
    Iterator.range(0, lines).map(i => ((from.toLong + i) % lines).toInt).takeWhile(_ => !stopped())
      .find(number => line(number).toLowerCase.contains(wanted.toLowerCase))

  def close(): Unit = synchronized(file.close())

object LargeFile:
  private val every = 100
  private val longest = 8000

  def wanted(path: Path): Boolean = Try(Files.size(path) > Project.largestOpened && path.toRealPath() == path).getOrElse(false)

  /** Shows the file in a window of its own, read only. */
  def show(path: Path, name: String, ui: Ui): Unit =
    var closed = false
    val said = Label("Reading " + name + "…")
    said.getStyleClass.add("muted")
    val lines = ListView[Integer]()
    lines.getStyleClass.add("diff-lines")
    val wanted = TextField()
    wanted.setPromptText("Find in this file and press Enter")
    wanted.setDisable(true)
    VBox.setVgrow(lines, Priority.ALWAYS)
    HBox.setHgrow(wanted, Priority.ALWAYS)
    val stage = ui.window(name, VBox(8, HBox(8, wanted), lines, said), 900, 700)
    var opened = Option.empty[LargeFile]
    stage.setOnHidden { _ =>
      closed = true
      opened.foreach(_.close())
    }
    stage.show()
    InBackground(LargeFile(path, () => closed)) { made =>
      made.fold(
        error => said.setText("Cannot read the file · " + error.getMessage),
        large =>
          if closed then large.close()
          else
            opened = Some(large)
            val numbers = new java.util.AbstractList[Integer]:
              def get(index: Int): Integer = index
              def size(): Int = large.lines
            lines.setCellFactory(_ => new ListCell[Integer]:
              override def updateItem(item: Integer, empty: Boolean): Unit =
                super.updateItem(item, empty)
                setText(if empty || item == null then null else f"${item.intValue + 1}%8d  ${large.line(item.intValue)}"))
            lines.setItems(FXCollections.observableList(numbers))
            said.setText(s"${large.lines} lines · ${large.bytes / (1024 * 1024)} MiB · read only: too large for the editor")
            wanted.setDisable(false)
            val searching = Tasks.Latest(urgent = true)
            wanted.setOnAction { _ =>
              val text = wanted.getText
              val from = lines.getSelectionModel.getSelectedIndex + 1
              if text.nonEmpty then
                said.setText("Searching…")
                searching(ticket => large.find(text, from, () => ticket.cancelled || closed)) { found =>
                  found.toOption.flatten match
                    case Some(number) =>
                      lines.getSelectionModel.select(number)
                      lines.scrollTo(number - 3)
                      said.setText(s"Line ${number + 1}")
                    case None => said.setText("Not found")
                }
            }
      )
    }
