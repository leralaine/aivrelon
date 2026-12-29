package forge

import java.awt.{
  AlphaComposite, BasicStroke, Graphics2D, LinearGradientPaint, RadialGradientPaint, RenderingHints, Taskbar
}
import java.awt.geom.{AffineTransform, Path2D, Point2D, RoundRectangle2D}
import java.awt.image.BufferedImage
import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.nio.file.{Files, Path, Paths}
import javafx.scene.paint.Color
import javax.imageio.ImageIO
import scala.concurrent.duration.*

/** The application icon: a folded ribbon on a rounded tile, drawn at any size. depth 0 is two flat shapes on one
  * colour, depth 1 adds light, shade and shadows.
  */
object AppIcon:
  case class Look(tile: Color, mark: Color, vivid: Double, depth: Double)

  val violet: Look = Look(Color.web("#6a55e0"), Color.WHITE, 1, 0)

  /** Light themes get a coloured tile, dark themes a dark tile with a coloured ribbon. */
  def look(theme: Option[Theme.Tokens], light: Boolean, vivid: Double, depth: Double): Look = theme match
    case None                  => violet.copy(vivid = vivid, depth = depth)
    case Some(tokens) if light => Look(tokens.accentStrong, Color.WHITE, vivid, depth)
    case Some(tokens)          =>
      Look(tokens.solid.interpolate(tokens.accent, .10), tokens.accent.interpolate(Color.WHITE, .12), vivid, depth)

  private val upper = path(
    "M54 107 C53 99 57 95 65 92 L145 65 C157 61 164 66 168 78 C175 101 186 124 207 133 C194 137 178 147 154 146 C108 144 92 108 54 107 Z"
  )
  private val lower = path(
    "M54 107 C92 108 108 144 154 146 C178 147 194 137 207 133 C214 133 215 138 213 144 L204 168 C201 175 196 177 188 175 C160 168 142 138 112 138 C90 138 78 160 64 174 C58 180 54 177 54 169 Z"
  )

  def draw(size: Int, look: Look): BufferedImage =
    val image = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
    val g = image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    g.scale(size / 256.0, size / 256.0)
    val amount = .22 + .78 * look.vivid.max(0).min(1)
    val depth = look.depth.max(0).min(1)
    val tile = Theme.fade(look.tile, amount)
    val mark = Theme.fade(look.mark, amount)
    def lit(color: Color, by: Double) = color.interpolate(Color.WHITE, by * depth)
    def shaded(color: Color, by: Double) = color.interpolate(Color.web("#0a0a2a"), by * depth)

    val body = RoundRectangle2D.Double(25, 25, 206, 206, 94, 94)
    g.setPaint(gradient(40, 25, 210, 231, lit(tile, .16), tile, shaded(tile, .55)))
    g.fill(body)
    g.setClip(body)
    g.translate(-6, 7)
    if depth > 0 then
      glow(g, 212, 27, 120, tile.interpolate(mark, .55), .7 * depth)
      glow(g, 46, 217, 100, shaded(tile, .8), .6 * depth)
      for step <- 1 to 12 do
        g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (.028 * depth).toFloat))
        g.setPaint(java.awt.Color(6, 4, 40))
        val shadow = AffineTransform.getTranslateInstance(0, 9)
        g.setStroke(BasicStroke(step * 2.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND))
        for part <- Seq(upper, lower) do g.draw(shadow.createTransformedShape(part))
      g.setComposite(AlphaComposite.SrcOver)

    val back = tile.interpolate(mark, .62)
    g.setPaint(gradient(54, 110, 210, 178, lit(back, .25), shaded(back, .30), lit(back, .30)))
    g.fill(lower)
    g.setPaint(gradient(
      70,
      80,
      190,
      146,
      mark,
      mark.interpolate(tile, .22 * depth),
      mark.interpolate(tile, .5 * depth)
    ))
    g.fill(upper)
    if depth > 0 then
      g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (.7 * depth).toFloat))
      g.setStroke(BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND))
      g.setPaint(gradient(54, 70, 210, 170, Color.WHITE, Color.color(1, 1, 1, .15), Color.color(1, 1, 1, .8)))
      g.draw(upper)
      g.draw(lower)
      g.translate(6, -7)
      g.setClip(null)
      g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, (.35 * depth).toFloat))
      g.setPaint(gradient(128, 25, 128, 231, Color.WHITE, Color.color(1, 1, 1, .1), Color.color(1, 1, 1, 0)))
      g.draw(RoundRectangle2D.Double(26, 26, 204, 204, 92, 92))
    g.dispose()
    image

  def png(size: Int, look: Look): Array[Byte] =
    val bytes = ByteArrayOutputStream()
    ImageIO.write(draw(size, look), "png", bytes)
    bytes.toByteArray

  def fx(size: Int, look: Look): javafx.scene.image.Image =
    javafx.scene.image.Image(ByteArrayInputStream(png(size, look)))

  /** Shows the icon in the Dock while the app is running. */
  def showInDock(look: Look): Unit =
    if PlatformTools.mac && Taskbar.isTaskbarSupported then
      val taskbar = Taskbar.getTaskbar
      if taskbar.isSupported(Taskbar.Feature.ICON_IMAGE) then taskbar.setIconImage(draw(512, look))

  /** On Linux the menu of applications takes the icon from a folder of the user. It stays untouched until the look is
    * changed.
    */
  def keepInMenu(look: Look, changed: Boolean, home: Path = Paths.get(sys.props("user.home"))): Unit =
    val file = home.resolve(".local/share/icons/hicolor/512x512/apps/aivrelon.png")
    if changed || Files.exists(file) then
      Files.createDirectories(file.getParent)
      Files.write(file, png(512, look))

  /** The installed macOS bundle this program runs from. */
  def bundle: Option[Path] =
    Option(System.getProperty("jpackage.app-path")).filter(_ => PlatformTools.mac)
      .map(Paths.get(_)).flatMap(path =>
        Iterator.iterate(path)(_.getParent).takeWhile(_ != null).find(_.toString.endsWith(".app"))
      )

  /** macOS keeps a custom icon beside the signed contents, so the signature and permissions stay valid. */
  def hasCustomIcon(app: Path): Boolean = Files.exists(app.resolve("Icon\r"))

  /** Keeps the icon in Finder and the Dock after the app is closed. */
  def keep(app: Path, look: Look): Boolean =
    val image = Files.createTempFile("aivrelon-icon-", ".png")
    try
      Files.write(image, png(1024, look))
      val script = "ObjC.import('AppKit'); function run(a) { return $.NSWorkspace.sharedWorkspace" +
        ".setIconForFileOptions($.NSImage.alloc.initWithContentsOfFile(a[0]), a[1], 0) }"
      val result = CliRunner.start(
        Seq("/usr/bin/osascript", "-l", "JavaScript", "-e", script, image.toString, app.toString),
        image.getParent,
        20.seconds
      ).result.get()
      result.exitCode == 0 && result.stdout.trim == "true"
    finally Files.deleteIfExists(image)

  private def awt(color: Color) =
    java.awt.Color(color.getRed.toFloat, color.getGreen.toFloat, color.getBlue.toFloat, color.getOpacity.toFloat)

  private def gradient(x1: Double, y1: Double, x2: Double, y2: Double, from: Color, middle: Color, to: Color) =
    LinearGradientPaint(
      Point2D.Double(x1, y1),
      Point2D.Double(x2, y2),
      Array(0f, .5f, 1f),
      Array(awt(from), awt(middle), awt(to))
    )

  private def glow(g: Graphics2D, x: Double, y: Double, radius: Double, color: Color, opacity: Double): Unit =
    val clear = Color.color(color.getRed, color.getGreen, color.getBlue, 0)
    g.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, opacity.toFloat))
    g.setPaint(RadialGradientPaint(Point2D.Double(x, y), radius.toFloat, Array(0f, 1f), Array(awt(color), awt(clear))))
    g.fill(java.awt.geom.Ellipse2D.Double(x - radius, y - radius, radius * 2, radius * 2))
    g.setComposite(AlphaComposite.SrcOver)

  /** Reads the M, L, C and Z commands of an SVG path. */
  private def path(text: String): Path2D =
    val result = Path2D.Double()
    "[MLCZ][^MLCZ]*".r.findAllIn(text).foreach { part =>
      val n = part.tail.trim.split("\\s+").filter(_.nonEmpty).map(_.toDouble)
      part.head match
        case 'M' => result.moveTo(n(0), n(1))
        case 'L' => result.lineTo(n(0), n(1))
        case 'C' => result.curveTo(n(0), n(1), n(2), n(3), n(4), n(5))
        case _   => result.closePath()
    }
    result
