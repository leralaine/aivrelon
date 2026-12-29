package forge

/** The look of the program. The stylesheet names Menlo, which only a Mac has; other systems get their own letters of
  * one width.
  */
object Stylesheet:
  def forSystem(css: String, mac: Boolean, windows: Boolean): String =
    if mac then css else css.replace("\"Menlo\"", if windows then "\"Consolas\"" else "\"Monospaced\"")
  lazy val address: String =
    val found = getClass.getResource("/styles.css")
    if PlatformTools.mac then found.toExternalForm
    else
      val css = scala.util.Using.resource(found.openStream())(stream => String(stream.readAllBytes(), "UTF-8"))
      "data:text/css;charset=UTF-8;base64," + java.util.Base64.getEncoder.encodeToString(forSystem(
        css,
        PlatformTools.mac,
        PlatformTools.windows
      ).getBytes("UTF-8"))
