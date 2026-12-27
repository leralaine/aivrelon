package forge

import java.nio.file.Path
import java.util.concurrent.CompletableFuture

/** What the Debug panel asks of a debugger, of Node.js, Java or Python. Lines count from 0. */
trait Debugger:
  def point(file: Path, line: Int, on: Boolean): Unit
  /** The program stops at this breakpoint only when the text holds; None takes the condition away. Lines count from 0. */
  def condition(file: Path, line: Int, text: Option[String]): Unit
  def stopAtErrors(on: Boolean): Unit
  /** Errors of these kinds do not stop the program. Only Python can tell them apart here. */
  def ignoreErrors(names: Set[String]): Unit = ()
  def resume(): Unit
  def pause(): Unit
  def over(): Unit
  def into(): Unit
  def out(): Unit
  def stop(): Unit
  def values(id: String): CompletableFuture[Vector[DebugValue]]
  def evaluate(frame: Option[String], text: String): CompletableFuture[DebugValue]
