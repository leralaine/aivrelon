package forge

import javafx.scene.paint.Color

/** Makes a theme lighter or darker while it keeps its hue. 0 is the lightest, 100 the darkest. Works in CIE LCh, where
  * equal steps of lightness look equal to the eye.
  */
object Shade:
  /** Below this the theme is a light one, above it a dark one. Text of neither colour is readable in between, so there
    * is no in between.
    */
  val turn = 30

  /** Below this the editor becomes light as well. */
  private val lightEditor = 10

  /** Where the theme stands as it was made. The violet theme is the measure: 60. */
  def original(p: Palette): Int =
    val solid = lightness(p.solid)
    if p.flat then 100
    else if p.light then ((98 - solid) / 18 * turn).round.toInt.max(5).min(turn - 5)
    else (60 + (lightness(Theme.palettes("Graphite").solid) - solid) * 1.5).round.toInt.max(turn + 10).min(90)

  def apply(p: Palette, darkness: Int): Palette =
    val wanted = darkness.max(0).min(100)
    if p.flat || wanted == original(p) then p
    else if (wanted < turn) == p.light then settle(move(p, wanted))
    else
      // The other half starts from a built-in theme of that kind, in the hues of this one.
      val other = tinted(Theme.palettes(if p.light then "Graphite" else "Light"), p)
      settle(if wanted == original(other) then other else move(other, wanted))

  private def move(p: Palette, wanted: Int): Palette =
    val from = lightness(p.solid)
    val mark = original(p)
    def between(a: Double, b: Double, start: Int, end: Int) = a + (b - a) * (wanted - start) / (end - start).max(1)
    val to =
      if p.light then if wanted < mark then between(from.max(98), from, 0, mark) else between(from, 80, mark, turn)
      else if wanted > mark then between(from, from.min(4), mark, 100) else between(from.max(30), from, turn, mark)
    def shift(hex: String): String =
      val (l, c, h) = lch(Color.web(hex))
      val moved = if to > from then l + (to - from) * (100 - l) / (100 - from)
      else if p.light then l - (from - to) else l * to / from
      // Colour fades towards both ends, otherwise black and white would look dirty.
      val room =
        if to > from then ((100 - moved) / (100 - l).max(1)).min(1) else if p.light then 1.0 else math.sqrt(to / from)
      Theme.hex(color(moved, c * room, h))
    val code =
      if !p.light then shift(p.code)
      else if lightness(p.code) > 50 then shift(p.code)
      else if wanted < lightEditor then
        val (_, c, h) = lch(Color.web(p.solid))
        Theme.hex(color(98.5 - wanted * .2, c.min(3), h))
      else p.code
    p.copy(
      stops = p.stops.map(shift),
      glowTop = shift(p.glowTop),
      glowBottom = shift(p.glowBottom),
      solid = shift(p.solid),
      code = code
    )

  /** The lightness and richness of `base` with the hues of `p`. */
  private def tinted(base: Palette, p: Palette): Palette =
    val (_, richness, main) = lch(Color.web(p.solid))
    val grey = p.stops.map(stop => lch(Color.web(stop))._2).max < 4
    def tint(from: String, like: String): String =
      val (l, c, _) = lch(Color.web(from))
      val (_, own, h) = lch(Color.web(like))
      Theme.hex(color(l, if grey then c.min(2) else c, if own < 4 then main else h))
    p.copy(
      light = base.light,
      stops = base.stops.zip(p.stops).map(tint),
      glowTop = tint(base.glowTop, p.glowTop),
      glowBottom = tint(base.glowBottom, p.glowBottom),
      solid = tint(base.solid, p.solid),
      text = tint(base.text, p.solid),
      soft = tint(base.soft, p.solid),
      muted = tint(base.muted, p.solid),
      code = tint(base.code, p.code)
    )

  /** Text must be readable on every part of the background, seen through the thinnest panel. */
  private def settle(p: Palette): Palette =
    val towards = if p.light then Color.BLACK else Color.WHITE
    def surfaces(stops: Vector[String]) =
      val solid = Color.web(p.solid)
      val glass = Color.color(solid.getRed, solid.getGreen, solid.getBlue, .24)
      solid +: stops.map(stop => Theme.over(glass, Color.web(stop)))
    // The background gives way first when even black or white would not do.
    val stops = Iterator.iterate(p.stops)(_.map { stop =>
      val (l, c, h) = lch(Color.web(stop))
      Theme.hex(color(if p.light then l + 2 else l - 2, c, h))
    }).take(40).find(found => surfaces(found).forall(Theme.contrast(towards, _) >= 5.2)).getOrElse(p.stops)
    val on = surfaces(stops)
    def readable(hex: String, ratio: Double): String =
      Theme.hex(Iterator.tabulate(21)(step => Color.web(hex).interpolate(towards, step / 20.0))
        .find(found => on.forall(Theme.contrast(found, _) >= ratio)).getOrElse(towards))
    p.copy(stops = stops, text = readable(p.text, 5), soft = readable(p.soft, 4.7), muted = readable(p.muted, 3.5))

  def lightness(hex: String): Double = lch(Color.web(hex))._1

  private def linear(v: Double) = if v <= .04045 then v / 12.92 else math.pow((v + .055) / 1.055, 2.4)
  private def gamma(v: Double) = if v <= .0031308 then v * 12.92 else 1.055 * math.pow(v, 1 / 2.4) - .055
  private[forge] def lch(c: Color): (Double, Double, Double) =
    val (r, g, b) = (linear(c.getRed), linear(c.getGreen), linear(c.getBlue))
    def f(t: Double) = if t > .008856 then math.cbrt(t) else 7.787 * t + 16 / 116.0
    val x = f((.4124564 * r + .3575761 * g + .1804375 * b) / .95047)
    val y = f(.2126729 * r + .7151522 * g + .0721750 * b)
    val z = f((.0193339 * r + .1191920 * g + .9503041 * b) / 1.08883)
    val (a, bb) = (500 * (x - y), 200 * (y - z))
    (116 * y - 16, math.hypot(a, bb), math.atan2(bb, a))

  /** Gives up richness, not lightness or hue, when a screen cannot show the colour. */
  private[forge] def color(l: Double, c: Double, h: Double): Color =
    def rgb(chroma: Double) =
      val y = (l.max(0).min(100) + 16) / 116
      def f(t: Double) = if t > .206893 then t * t * t else (t - 16 / 116.0) / 7.787
      val (x, yy, z) = (f(y + chroma * math.cos(h) / 500) * .95047, f(y), f(y - chroma * math.sin(h) / 200) * 1.08883)
      Vector(
        3.2404542 * x - 1.5371385 * yy - .4985314 * z,
        -.9692660 * x + 1.8760108 * yy + .0415560 * z,
        .0556434 * x - .2040259 * yy + 1.0572252 * z
      ).map(gamma)
    val found = Iterator.tabulate(41)(step => rgb(c * (1 - step / 40.0))).find(_.forall(v =>
      v >= -.002 && v <= 1.002
    )).getOrElse(rgb(0))
    val Vector(r, g, b) = found.map(_.max(0).min(1)): @unchecked
    Color.color(r, g, b)
