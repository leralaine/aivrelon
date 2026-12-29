package forge

/** Colours of the code chosen apart from the theme of the window. Unreadable ones are mended by the theme as always. */
object CodeColours:
  val fromTheme = "From the theme"
  private val keys = Vector("keyword", "string", "number", "comment", "type", "call")
  private def scheme(colours: String*): Map[String, String] = keys.zip(colours).toMap

  /** For a dark and for a light editor. */
  private val schemes = Vector(
    "High contrast" ->
      (
        scheme("#ff9cf5", "#ffe66b", "#c9b8ff", "#d3daf0", "#8fe9ff", "#7dffc4"),
        scheme("#7a0099", "#6b4200", "#3b23b0", "#3d455e", "#00506f", "#00553b")
      ),
    "Soft" ->
      (
        scheme("#c9a7e0", "#d9c896", "#b6b0e0", "#8c93ab", "#9cc5da", "#a3d6c2"),
        scheme("#7d4b91", "#806426", "#5b53a0", "#6a7187", "#2f6c86", "#2d6f58")
      ),
    "Classic" ->
      (
        scheme("#cc7832", "#8fbf6f", "#6897bb", "#9a9a9a", "#e8bf6a", "#ffc66d"),
        scheme("#0033b3", "#067d17", "#1750eb", "#6e6e6e", "#000000", "#00627a")
      )
  )

  val names: Vector[String] = fromTheme +: schemes.map(_._1)
  def of(name: String, light: Boolean): Map[String, String] =
    schemes.find(_._1 == name).fold(Map.empty[String, String])((_, pair) => if light then pair._2 else pair._1)
