package forge

import javafx.collections.FXCollections
import javafx.scene.control.{Label, ListCell, ListView, TextField}
import javafx.scene.layout.{HBox, Priority, VBox}
import java.io.RandomAccessFile
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, Path}
import scala.util.{Try, Using}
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
    var (at, count) = (0L, 0L)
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
      read = file.read(buffer)
    if bytes == 0 then 0 else (count + 1).toInt
  private val places = marks.result()
  private val pieces = new java.util.LinkedHashMap[Int, Vector[String]](16, 0.75f, true):
    override def removeEldestEntry(eldest: java.util.Map.Entry[Int, Vector[String]]): Boolean = size() > 40

  private def cached(number: Int): Option[Vector[String]] = pieces.synchronized(Option(pieces.get(number)))

  /** A line that goes on for megabytes is cut: nobody reads it on one line, and the screen would stop. Reading it to
    * its end still takes time, so the window asks for pieces off its thread; `stopped` ends a reading that is no longer
    * wanted, and nothing of it is kept.
    */
  private def piece(number: Int, stopped: () => Boolean = () => false): Option[Vector[String]] =
    cached(number).orElse(synchronized {
      cached(number).orElse {
        file.seek(places(number))
        val input = java.io.BufferedInputStream(java.nio.channels.Channels.newInputStream(file.getChannel), 1 << 16)
        val found = Vector.newBuilder[String]
        val line = java.io.ByteArrayOutputStream()
        var (count, byte, read) = (0, input.read(), 0L)
        var dropped = stopped()
        while count < every && byte >= 0 && !dropped do
          if byte == '\n' then
            found += String(line.toByteArray, UTF_8).stripSuffix("\r")
            line.reset()
            count += 1
          else if line.size < longest then line.write(byte)
          read += 1
          if read % (1 << 20) == 0 then dropped = stopped()
          byte = input.read()
        if dropped then None
        else
          if count < every && line.size > 0 then found += String(line.toByteArray, UTF_8)
          val made = found.result()
          pieces.synchronized(pieces.put(number, made))
          Some(made)
      }
    })
  def line(number: Int): String = piece(number / every).flatMap(_.lift(number % every)).getOrElse("")

  /** The line if its piece was read already; the thread of the window asks only this. */
  def ready(number: Int): Option[String] = cached(number / every).map(_.lift(number % every).getOrElse(""))

  /** Reads the piece of a line, unless `stopped` says it is no longer wanted. */
  def load(number: Int, stopped: () => Boolean): Unit = piece(number / every, stopped)

  /** The next line from `from` that has the text, whatever its case; it goes round to the start once. */
  def find(wanted: String, from: Int, stopped: () => Boolean): Option[Int] =
    val start = if from >= 0 && from < lines then from else 0
    scan(wanted.toLowerCase, start, lines, stopped).orElse(scan(wanted.toLowerCase, 0, start, stopped))

  /** Reads the lines of [from, until) whole, also the parts that are too long to be shown, in pieces of a bounded size.
    */
  private def scan(wanted: String, from: Int, until: Int, stopped: () => Boolean): Option[Int] =
    if from >= until || wanted.isEmpty then None
    else
      Using.resource(Files.newByteChannel(path)) { channel =>
        channel.position(places(from / every))
        val reader = java.io.BufferedReader(
          java.io.InputStreamReader(java.nio.channels.Channels.newInputStream(channel), UTF_8),
          1 << 16
        )
        val piece = java.lang.StringBuilder()
        var (number, found) = (from / every * every, Option.empty[Int])
        def look(): Unit =
          if number >= from && piece.toString.toLowerCase.contains(wanted) then found = Some(number)
        var char = reader.read()
        while found.isEmpty && number < until && char >= 0 && !stopped() do
          if char == '\n' then
            look()
            piece.setLength(0)
            number += 1
          else
            piece.append(char.toChar)
            if piece.length >= 65536 then
              look()
              // The end stays, for a text that lies across two pieces.
              piece.delete(0, (piece.length - wanted.length).max(0))
          char = reader.read()
        if found.isEmpty && number < until && char < 0 then look()
        found
      }

  def close(): Unit = synchronized(file.close())

object LargeFile:
  private val every = 100
  private val longest = 8000

  def wanted(path: Path): Boolean =
    Try(Files.size(path) > Project.largestOpened && path.toRealPath() == path).getOrElse(false)

  /** Shows the file in a window of its own, read only. */
  def show(path: Path, name: String, ui: Ui): Unit =
    var closed = false
    val said = Label("Reading " + name + "...")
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
            // A piece not read yet is read in the background, and the list is drawn again when it is there.
            val asked = mutable.Set.empty[Int]
            def ask(number: Int): Unit =
              if asked.add(number / every) then
                Threads.io(
                  "large-file",
                  () =>
                    large.load(number, () => closed)
                    javafx.application.Platform.runLater(() =>
                      asked -= number / every
                      if !closed then lines.refresh()
                    )
                )
            lines.setCellFactory(_ =>
              new ListCell[Integer]:
                override def updateItem(item: Integer, empty: Boolean): Unit =
                  super.updateItem(item, empty)
                  setText(if empty || item == null then null
                  else
                    f"${item.intValue + 1}%8d  " + large.ready(item.intValue).getOrElse {
                      ask(item.intValue)
                      "…"
                    })
            )
            lines.setItems(FXCollections.observableList(numbers))
            said.setText(
              s"${large.lines} lines · ${large.bytes / (1024 * 1024)} MiB · read only: too large for the editor"
            )
            wanted.setDisable(false)
            val searching = Tasks.Latest(urgent = true)
            wanted.setOnAction { _ =>
              val text = wanted.getText
              val from = lines.getSelectionModel.getSelectedIndex + 1
              if text.nonEmpty then
                said.setText("Searching...")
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
