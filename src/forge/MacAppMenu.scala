package forge

import java.awt.Desktop
import javafx.application.Platform

/** About aivrelon and Settings… in the menu of the app on a Mac. JavaFX has no way to them; the desktop of AWT, which
  * already sets the icon of the Dock, has (aivrelon-137). Help and File keep both for Windows and Linux.
  */
object MacAppMenu:
  /** True when both were set. They are called on the thread of AWT; the work is done on the thread of the window. */
  def install(about: () => Unit, settings: () => Unit): Boolean =
    PlatformTools.mac && scala.util.Try {
      val desktop = Desktop.getDesktop
      val both = Desktop.isDesktopSupported && desktop.isSupported(Desktop.Action.APP_ABOUT) &&
        desktop.isSupported(Desktop.Action.APP_PREFERENCES)
      if both then
        desktop.setAboutHandler(_ => Platform.runLater(() => about()))
        desktop.setPreferencesHandler(_ => Platform.runLater(() => settings()))
      both
    }.getOrElse(false)
