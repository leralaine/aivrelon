package forge

import java.util.prefs.{AbstractPreferences, Preferences, PreferencesFactory}
import scala.collection.mutable

/** Preferences that live in this test only. The store of the system is one file per user on macOS, shared with every
  * other test run on the machine, so a test that writes and reads it back can lose to another run that writes too.
  */
final class MemoryPreferences(parent: MemoryPreferences | Null = null, name: String = "")
    extends AbstractPreferences(parent, name):
  private val values = mutable.LinkedHashMap.empty[String, String]
  private val children = mutable.LinkedHashMap.empty[String, MemoryPreferences]
  protected def putSpi(key: String, value: String): Unit = values(key) = value
  protected def getSpi(key: String): String = values.getOrElse(key, null)
  protected def removeSpi(key: String): Unit = values.remove(key): Unit
  // Called with the parent's lock held: a node made again under this name starts empty.
  protected def removeNodeSpi(): Unit = if parent != null then parent.children.remove(name): Unit
  protected def keysSpi(): Array[String] = values.keys.toArray
  protected def childrenNamesSpi(): Array[String] = children.keys.toArray
  protected def childSpi(child: String): AbstractPreferences =
    children.getOrElseUpdate(child, MemoryPreferences(this, child))
  protected def syncSpi(): Unit = ()
  protected def flushSpi(): Unit = ()

/** The store of every test JVM (`-Djava.util.prefs.PreferencesFactory=forge.MemoryPreferencesFactory` in
  * `project.scala`): `Preferences.userRoot()` and `systemRoot()` live in the memory of the run, so full test runs in
  * several worktrees at once never write the person's preferences file, nor each other's settings.
  */
final class MemoryPreferencesFactory extends PreferencesFactory:
  def userRoot(): Preferences = MemoryPreferencesFactory.user
  def systemRoot(): Preferences = MemoryPreferencesFactory.system

object MemoryPreferencesFactory:
  private lazy val user = MemoryPreferences()
  private lazy val system = MemoryPreferences()
