package forge

import java.util.prefs.AbstractPreferences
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
  protected def removeNodeSpi(): Unit = ()
  protected def keysSpi(): Array[String] = values.keys.toArray
  protected def childrenNamesSpi(): Array[String] = children.keys.toArray
  protected def childSpi(child: String): AbstractPreferences =
    children.getOrElseUpdate(child, MemoryPreferences(this, child))
  protected def syncSpi(): Unit = ()
  protected def flushSpi(): Unit = ()
