package forge

import com.sun.glass.ui.{Application as Glass, MenuItem as GlassItem}
import javafx.application.Platform
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** About aivrelon and Settings… in the menu of the app on a Mac. JavaFX makes that menu itself (Hide, Hide Others, Show
  * All, Quit) and has no public way into it; the handlers of AWT's desktop were set but added nothing to it, as the
  * window showed (aivrelon-137). Its own classes, on the class path with the rest of JavaFX, take two more items. Help
  * and File keep both for Windows and Linux.
  */
object MacAppMenu:
  val about = "About aivrelon"
  val settings = "Settings…"

  /** The menu of the app, where there is one (yet). The class of a Mac is closed to its package; its method is not. */
  private def appMenu: Option[com.sun.glass.ui.Menu] =
    if !PlatformTools.mac then None
    else
      Try {
        val app = Glass.GetApplication()
        val method = app.getClass.getMethod("getAppleMenu")
        method.setAccessible(true)
        method.invoke(app).asInstanceOf[com.sun.glass.ui.Menu]
      }.toOption.flatMap(Option(_))

  /** The titles of the menu of the app, empty where there is none (yet). On the thread of the window. */
  def titles: Vector[String] =
    appMenu.toVector.flatMap(_.getItems.asScala.collect { case item: GlassItem => Option(item.getTitle).getOrElse("") })

  /** True when both items are in the menu, put there now or before. On the thread of the window. */
  def install(onAbout: () => Unit, onSettings: () => Unit): Boolean =
    PlatformTools.mac && Try {
      appMenu match
        case Some(_) if titles.contains(about) => true
        case Some(menu)                        =>
          def item(title: String, key: Int, work: () => Unit) = Glass.GetApplication().createMenuItem(
            title,
            new GlassItem.Callback:
              def action(): Unit = Platform.runLater(() => work())
              def validate(): Unit =
                ()
            ,
            key,
            if key == 0 then 0 else com.sun.glass.events.KeyEvent.MODIFIER_COMMAND
          )
          // A separator of Glass goes into its list but not into the menu of the Mac, so none is put: with one, Settings
          // came under Hide in the window.
          menu.insert(item(about, 0, onAbout), 0)
          menu.insert(item(settings, ',', onSettings), 1)
          true
        case None => false
    }.getOrElse(false)

  /** The menu of the app comes with the first window that shows; until then it is tried again, ten times at most. */
  def installWhenReady(onAbout: () => Unit, onSettings: () => Unit, tries: Int = 10): Unit =
    if PlatformTools.mac && !install(onAbout, onSettings) && tries > 1 then
      val pause = javafx.animation.PauseTransition(javafx.util.Duration.millis(500))
      pause.setOnFinished(_ => installWhenReady(onAbout, onSettings, tries - 1))
      pause.play()
