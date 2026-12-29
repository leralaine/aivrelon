package forge

/** A file that Git could not merge by itself: the parts both sides agree on, and the places where they differ. */
object Conflicts:
  enum Part:
    case Same(text: String)

    /** `base` is what stood there before both changes, when Git writes it. Every text ends its lines itself. */
    case Differ(yours: String, theirs: String, base: Option[String])

  private def mark(line: String, sign: String): Boolean =
    val bare = line.stripSuffix("\n")
    bare == sign || bare.startsWith(sign + " ")

  /** Nothing when there is no conflict or a mark is missing: such a file is better mended by hand. */
  def read(text: String): Option[Vector[Part]] =
    var parts = Vector.empty[Part]
    var (same, yours, base, theirs) = (StringBuilder(), StringBuilder(), Option.empty[StringBuilder], StringBuilder())
    var place = 0 // 0 outside, 1 yours, 2 base, 3 theirs
    var broken = false
    text.linesWithSeparators.foreach { line =>
      if place == 0 && mark(line, "<<<<<<<") then
        if same.nonEmpty then parts :+= Part.Same(same.toString)
        same = StringBuilder()
        yours = StringBuilder()
        base = None
        theirs = StringBuilder()
        place = 1
      else if place == 1 && mark(line, "|||||||") then
        base = Some(StringBuilder())
        place = 2
      else if (place == 1 || place == 2) && line.stripSuffix("\n") == "=======" then place = 3
      else if place == 3 && mark(line, ">>>>>>>") then
        parts :+= Part.Differ(yours.toString, theirs.toString, base.map(_.toString))
        place = 0
      else
        if place != 0 && mark(line, "<<<<<<<") then broken = true
        (place match
          case 0 => same
          case 1 => yours
          case 2 => base.get
          case _ => theirs
        ) ++= line
    }
    if same.nonEmpty then parts :+= Part.Same(same.toString)
    Option.when(!broken && place == 0 && parts.exists(_.isInstanceOf[Part.Differ]))(parts)

  /** The file with `chosen(n)` in the place of the n-th difference. */
  def join(parts: Vector[Part], chosen: Vector[String]): String =
    val next = chosen.iterator
    parts.map {
      case Part.Same(text) => text
      case _: Part.Differ  =>
        val text = next.next()
        // What follows starts on its own line.
        if text.isEmpty || text.endsWith("\n") then text else text + "\n"
    }.mkString
