package forge

import java.util.regex.Pattern
import javafx.scene.control.{Menu, MenuBar, MenuItem, SeparatorMenuItem}
import javafx.scene.input.{KeyCombination, KeyEvent}

/** `always`: works while another window or a question is open. `typing`: fields and the editor know these keys by
  * themselves.
  */
enum MenuEntry:
  case Item(title: String, keys: String, always: Boolean, typing: Boolean, action: () => Unit)
  case Line
  case Sub(title: String, entries: Vector[MenuEntry])

/** One press of keys runs a command once. On a Mac the same press can reach both the window and the menu, and a text
  * pasted twice would be a nasty surprise. `inText`: the cursor is in something that handles text keys itself.
  */
final class KeyGate(inText: () => Boolean, later: Runnable => Unit, taken: KeyEvent => Boolean = _ => false):
  private var press = Option.empty[KeyEvent]
  private var ran = Set.empty[String]

  /** A window got this press. It counts until the current event is over, the menu included. */
  def pressed(event: KeyEvent): Unit =
    press = Some(event)
    ran = Set.empty
    later(() => if press.exists(_ eq event) then press = None)
  def allows(keys: String, typing: Boolean): Boolean =
    val same = keys.nonEmpty && press.exists(event => KeyCombination.valueOf(keys).`match`(event))
    if !same then true
    else if press.exists(taken) || ran(keys) || typing && inText() then false
    else
      ran += keys
      true

/** The menu at the top of the screen on a Mac. */
object AppMenu:
  import MenuEntry.*
  def item(title: String, keys: String = "")(action: => Unit): MenuEntry = Item(title, keys, false, false, () => action)
  def anywhere(title: String, keys: String = "")(action: => Unit): MenuEntry =
    Item(title, keys, true, false, () => action)
  def typing(title: String, keys: String)(action: => Unit): MenuEntry = Item(title, keys, true, true, () => action)

  /** Keys as people read them: ⌘3 and not ⌘Digit3. */
  def shown(keys: String): String =
    val text = KeyCombination.valueOf(keys).getDisplayText.replace("Digit", "")
    if !PlatformTools.mac then text.replace("Back_Space", "Backspace")
    else macKeys.find((name, _) => text.endsWith(name)).fold(text)((name, sign) => text.dropRight(name.length) + sign)

  /** The names of keys as the menus of a Mac write them: "⌘⌫", not "⌘Back_Space" (aivrelon-137). Longer names first. */
  private val macKeys = Vector(
    "Back_Space" -> "⌫",
    "Backspace" -> "⌫",
    "Page Down" -> "⇟",
    "Page Up" -> "⇞",
    "Escape" -> "⎋",
    "Delete" -> "⌦",
    "Enter" -> "↩",
    "Right" -> "→",
    "Left" -> "←",
    "Down" -> "↓",
    "Home" -> "↖",
    "Tab" -> "⇥",
    "End" -> "↘",
    "Esc" -> "⎋",
    "Up" -> "↑"
  )

  /** Keys a menu inside the window only shows, written as `shown` writes them; the part of the window that has the menu
    * reacts to the keys itself, so these never run anything.
    */
  final class Shown(val keys: String) extends KeyCombination():
    override def getDisplayText: String = shown(keys)
    override def `match`(event: javafx.scene.input.KeyEvent): Boolean = false
    override def equals(other: Any): Boolean = other match
      case that: Shown => that.keys == keys
      case _           => false
    override def hashCode: Int = keys.hashCode

  /** Everything with keys, in the order of the menus. */
  def shortcuts(entries: Vector[MenuEntry]): Vector[(String, String)] = entries.flatMap {
    case Item(title, keys, _, _, _) => Option.when(keys.nonEmpty)(title -> keys)
    case Line                       => None
    case Sub(_, inner)              => shortcuts(inner)
  }

  /** `free` tells whether commands for the main window may run now. `later` runs work after the current event. */
  def build(
    menus: Vector[(String, Vector[MenuEntry])],
    free: () => Boolean,
    gate: KeyGate,
    later: Runnable => Unit
  ): Vector[Menu] =
    def convert(entry: MenuEntry): MenuItem = entry match
      case Line                                      => SeparatorMenuItem()
      case Sub(title, entries)                       => menu(title, entries)
      case Item(title, keys, always, typing, action) =>
        val item = MenuItem(title)
        item.setMnemonicParsing(false)
        if keys.nonEmpty then item.setAccelerator(KeyCombination.valueOf(keys))
        item.setOnAction(_ => if gate.allows(keys, typing) then later(() => if always || free() then action()))
        item
    def menu(title: String, entries: Vector[MenuEntry]): Menu =
      val result = Menu(title)
      result.setMnemonicParsing(false)
      result.getItems.setAll(entries.map(convert)*)
      result
    menus.map(menu)

  /** macOS takes the menu out of the window, so the bar itself needs no room there. */
  def bar(): MenuBar =
    val result = MenuBar()
    result.setUseSystemMenuBar(true)
    result.setManaged(false)
    result

  /** Keys of the menu, so that plugins leave them alone. The menu test compares them with the real menu. */
  val keys: Vector[String] = Vector(
    "Shortcut+N",
    "Shortcut+O",
    "Shortcut+S",
    "Shortcut+Alt+S",
    "Shortcut+W",
    "Shortcut+Comma",
    "Shortcut+Z",
    "Shortcut+Shift+Z",
    "Shortcut+X",
    "Shortcut+C",
    "Shortcut+V",
    "Shortcut+A",
    "Shortcut+F",
    "Shortcut+G",
    "Shortcut+Shift+G",
    "Shortcut+R",
    "Shortcut+Equals",
    "Shortcut+Minus",
    "Shortcut+0",
    "Shortcut+1",
    "Shortcut+2",
    "Shortcut+3",
    "Shortcut+4",
    "Shortcut+Shift+A",
    "Ctrl+Shortcut+F",
    "Shortcut+K",
    "Shortcut+L",
    "Shortcut+Alt+Right",
    "Shortcut+Alt+Left",
    "F2",
    "F12",
    "Shift+F12",
    "F1",
    "F7",
    "F8",
    "Shift+F8",
    "Shortcut+Shift+R",
    "Shortcut+Alt+T",
    "Shortcut+Slash",
    "Shortcut+Period",
    "Shortcut+Shift+Period",
    "Ctrl+Shortcut+L",
    "Shortcut+Alt+O",
    "Alt+Enter",
    "Shift+F6",
    "Shortcut+B",
    "Ctrl+R",
    "Ctrl+D",
    "Shortcut+F8",
    "Shortcut+M",
    "Shortcut+D",
    "Shortcut+Shift+K",
    "Alt+Up",
    "Alt+Down",
    "Shortcut+E",
    "Shortcut+Shift+M",
    "Shortcut+Shift+J",
    "Shortcut+Shift+F",
    "Shortcut+Shift+F8",
    "Shortcut+Shift+F12",
    "Shortcut+Enter",
    "Shortcut+Back Slash",
    "Shortcut+Alt+N",
    "Shortcut+Alt+Up",
    "Shortcut+Alt+Down"
  )

/** Plain changes of text behind the menu. */
object TextTools:
  /** How a text is looked for. The same for finding and replacing: once a replacement minded capital letters and the
    * search did not, so five were found and three replaced (aivrelon-137).
    */
  case class FindOptions(matchCase: Boolean = false, wholeWord: Boolean = false, regex: Boolean = false)

  /** The pattern of a query, or the words of what is wrong with a regular expression. */
  def pattern(query: String, options: FindOptions = FindOptions()): Either[String, Pattern] =
    val body = if options.regex then query else Pattern.quote(query)
    val whole = if options.wholeWord then "(?<![\\p{L}\\p{N}_$])(?:" + body + ")(?![\\p{L}\\p{N}_$])" else body
    val flags = if options.matchCase then 0 else Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
    if query.isEmpty then Left("Nothing to find")
    else
      try Right(Pattern.compile(whole, flags))
      catch case error: java.util.regex.PatternSyntaxException => Left(error.getDescription)

  /** Every place of `query`, as `(from, until)`. Empty matches of a regular expression are left out. */
  def matches(text: String, query: String, options: FindOptions = FindOptions()): Either[String, Vector[(Int, Int)]] =
    pattern(query, options).map { found =>
      val matcher = found.matcher(text)
      Iterator.continually(matcher).takeWhile(_.find()).map(m => (m.start, m.end)).filter((a, b) => b > a).toVector
    }

  /** Next place of `query` after `from`, around the end of the text. Capital letters do not matter. */
  def find(text: String, query: String, from: Int, forward: Boolean): Option[Int] =
    val places = matches(text, query).getOrElse(Vector.empty).map(_._1)
    if forward then places.find(_ >= from).orElse(places.headOption)
    else places.reverseIterator.find(_ < from).orElse(places.lastOption)

  /** What replaces one place. A regular expression may name its groups (`$1`) and write `\n` and `\t`; plain text is
    * put in as it is written.
    */
  def replacement(text: String, at: (Int, Int), query: String, replacement: String, options: FindOptions): String =
    if !options.regex then replacement
    else
      pattern(query, options).toOption.fold(replacement) { found =>
        val matcher = found.matcher(text)
        matcher.region(at._1, text.length).useTransparentBounds(true).useAnchoringBounds(false)
        if !matcher.lookingAt() || matcher.end != at._2 then replacement
        else
          // `$1` without a group, a bare `$` or a last `\` is written as it is, as Replace all does (Codex on
          // aivrelon-137: it threw out of the button).
          scala.util.Try {
            val made = StringBuffer()
            matcher.appendReplacement(made, escapes(replacement))
            made.substring(at._1)
          }.getOrElse(replacement)
      }
  private def escapes(replacement: String): String = replacement.replace("\\n", "\n").replace("\\t", "\t")

  /** The new text and how many places changed. One pass of one matcher: a matcher made for every place copied the text
    * before it each time, and 100 000 places stopped the window (Codex on aivrelon-137).
    */
  def replaceAll(
    text: String,
    query: String,
    replacement: String,
    options: FindOptions = FindOptions()
  ): (String, Int) =
    pattern(query, options).fold(
      _ => (text, 0),
      found =>
        def pass(written: String): (String, Int) =
          val matcher = found.matcher(text)
          val made = java.lang.StringBuilder(text.length)
          var changed = 0
          while matcher.find() do
            if matcher.end > matcher.start then
              matcher.appendReplacement(made, written)
              changed += 1
          matcher.appendTail(made)
          (made.toString, changed)
        val plain = java.util.regex.Matcher.quoteReplacement(replacement)
        // A group that the expression does not have ($9) is written as it is, as in one replacement.
        if !options.regex then pass(plain)
        else scala.util.Try(pass(escapes(replacement))).getOrElse(pass(plain))
    )

  /** Whole names only: `item` stays inside `items`. */
  def rename(text: String, from: String, to: String): (String, Int) =
    if !isName(from) || !isName(to) then (text, 0)
    else replace(text, "(?<![\\p{L}\\p{N}_$])" + Pattern.quote(from) + "(?![\\p{L}\\p{N}_$])", to)
  def isName(text: String): Boolean = text.matches("[\\p{L}_$][\\p{L}\\p{N}_$]*")

  private def replace(text: String, pattern: String, replacement: String): (String, Int) =
    val matcher = Pattern.compile(pattern).matcher(text)
    val result = StringBuilder()
    var count = 0
    var last = 0
    while matcher.find() do
      result ++= text.substring(last, matcher.start) ++= replacement
      last = matcher.end
      count += 1
    (result.append(text.substring(last)).toString, count)

  /** How this file marks a line as a comment. None when the format has no such mark. */
  def commentMark(file: String, language: Language): Option[String] =
    val name = file.split('/').last
    val extension = if name.contains('.') then name.split('.').last.toLowerCase else ""
    if LanguageSupport.of(language).lexing.hashComments ||
      Set("py", "sh", "rb", "yml", "yaml", "toml", "properties", "conf", "ini").contains(extension) ||
      Set("Dockerfile", "Makefile").contains(name)
    then Some("#")
    else if extension == "sql" then Some("--")
    else if Set(
        "txt",
        "md",
        "json",
        "xml",
        "html",
        "htm",
        "vue",
        "svelte",
        "css",
        "csv",
        "lock",
        "razor",
        "cshtml",
        "csproj",
        "fsproj",
        "vbproj",
        "props",
        "targets",
        "config",
        "resx",
        "xaml",
        "axaml",
        "slnx",
        "sln",
        ""
      ).contains(extension)
    then None
    else Some("//")

  /** What stands around a line in formats without a line mark. */
  def commentPair(file: String): Option[(String, String)] = file.split('.').last.toLowerCase match
    case "html" | "htm" | "vue" | "svelte" | "xml" | "md" | "cshtml" | "csproj" | "fsproj" | "vbproj" | "props" | "targets" | "config" | "resx" | "xaml" | "axaml" | "slnx" =>
      Some("<!-- " -> " -->")
    case "razor" => Some("@* " -> " *@")
    case "css"   => Some("/* " -> " */")
    case _       => None
  def toggleComment(lines: Vector[String], pair: (String, String)): Vector[String] =
    val full = lines.filter(_.trim.nonEmpty)
    val (open, close) = (pair._1.trim, pair._2.trim)
    if full.nonEmpty && full.forall(line => line.trim.startsWith(open) && line.trim.endsWith(close)) then
      lines.map(line =>
        if line.isBlank then line
        else line.takeWhile(_.isWhitespace) + line.trim.stripPrefix(open).stripSuffix(close).trim
      )
    // A comment inside of a comment would end it too early.
    else
      lines.map(line =>
        if line.isBlank || line.contains(close) then line
        else line.takeWhile(_.isWhitespace) + pair._1 + line.trim + pair._2
      )

  /** Adds the mark to every line, or takes it away when all of them have it. Empty lines stay as they are. */
  def toggleComment(lines: Vector[String], mark: String): Vector[String] =
    val full = lines.filter(_.trim.nonEmpty)
    if full.isEmpty then lines
    else if full.forall(_.trim.startsWith(mark)) then
      lines.map(line => if line.trim.isEmpty then line else line.replaceFirst(Pattern.quote(mark) + " ?", ""))
    else
      val indent = full.map(_.takeWhile(_.isWhitespace).length).min
      lines.map(line => if line.trim.isEmpty then line else line.take(indent) + mark + " " + line.drop(indent))
