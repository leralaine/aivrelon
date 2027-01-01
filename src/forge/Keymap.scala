package forge

import javafx.scene.input.{KeyCombination, KeyEvent}

/** The keys a person is used to. Every command has the keys of aivrelon; the other sets change them. */
enum Keymap(val title: String):
  case Aivrelon extends Keymap("aivrelon")
  case VSCode extends Keymap("VS Code")
  case IntelliJ extends Keymap("IntelliJ IDEA")

  /** The keys of this set for a command, named by its usual keys. */
  def keys(usual: String, mac: Boolean): String =
    val own = this match
      case Aivrelon => None
      case VSCode   => Keymap.vscode.get(usual)
      case IntelliJ => Keymap.intellij.get(usual)
    own.orElse(Option.when(!mac)(usual).flatMap(Keymap.elsewhere.get)).map((onMac, other) =>
      if mac then onMac else other
    ).getOrElse(usual)

  def apply(menus: Vector[(String, Vector[MenuEntry])], mac: Boolean): Vector[(String, Vector[MenuEntry])] =
    def change(entry: MenuEntry): MenuEntry = entry match
      case item: MenuEntry.Item          => if item.keys.isEmpty then item else item.copy(keys = keys(item.keys, mac))
      case MenuEntry.Sub(title, entries) => MenuEntry.Sub(title, entries.map(change))
      case MenuEntry.Line                => entry
    menus.map((title, entries) => title -> entries.map(change))

object Keymap:
  def of(title: String): Keymap = values.find(_.title == title).getOrElse(Aivrelon)

  /** Keys of one's own, by the title of the command, over the chosen set: brought from another editor (`EditorImport`).
    * Keys given to a command are taken from any other command that had them.
    */
  def withOwn(
    menus: Vector[(String, Vector[MenuEntry])],
    own: Map[String, String],
    mac: Boolean
  ): Vector[(String, Vector[MenuEntry])] =
    if own.isEmpty then menus
    else
      val taken = own.values.flatMap(pressed(_, mac)).toSet
      def change(entry: MenuEntry): MenuEntry = entry match
        case item: MenuEntry.Item =>
          own.get(item.title).fold(
            if pressed(item.keys, mac).exists(taken) then item.copy(keys = "") else item
          )(keys => item.copy(keys = keys))
        case MenuEntry.Sub(title, entries) => MenuEntry.Sub(title, entries.map(change))
        case MenuEntry.Line                => entry
      menus.map((title, entries) => title -> entries.map(change))

  /** The keys a combination means on this system: `Shortcut+G` and `Ctrl+G` are the same keys outside a Mac, and
    * `Shortcut+G` and `Meta+G` on a Mac. The key, then Shift, Ctrl, Alt and Meta.
    */
  private[forge] def pressed(keys: String, mac: Boolean): Option[(String, Boolean, Boolean, Boolean, Boolean)] =
    import javafx.scene.input.{KeyCombination, KeyCodeCombination}
    import KeyCombination.ModifierValue.DOWN
    scala.util.Try(KeyCombination.valueOf(keys)).toOption.collect { case combination: KeyCodeCombination =>
      val shortcut = combination.getShortcut == DOWN
      (
        combination.getCode.getName,
        combination.getShift == DOWN,
        combination.getControl == DOWN || (shortcut && !mac),
        combination.getAlt == DOWN,
        combination.getMeta == DOWN || (shortcut && mac)
      )
    }

  /** Keys of one's own as a setting keeps them: one command a line, its title and its keys apart by a tab. */
  def ownText(own: Map[String, String]): String =
    own.toVector.sorted.map((title, keys) => s"$title\t$keys").mkString("\n")
  def own(text: String): Map[String, String] =
    text.linesIterator.flatMap(line =>
      line.split('\t') match
        case Array(title, keys) if title.nonEmpty && keys.nonEmpty => Some(title -> keys)
        case _                                                     => None
    ).toMap

  private def both(keys: String) = keys -> keys

  /** Without a Mac, Ctrl and Shortcut are one key, so some usual keys would meet. */
  private val elsewhere = Map(
    "Ctrl+R" -> both("F5"),
    "Ctrl+D" -> both("F9"),
    "Ctrl+Shortcut+F" -> both("F11"),
    "Ctrl+Shortcut+L" -> both("Ctrl+Alt+L")
  )

  private val vscode: Map[String, (String, String)] = Map(
    "Shortcut+R" -> ("Shortcut+Alt+F", "Shortcut+H"),
    "Shortcut+Shift+Z" -> ("Shortcut+Shift+Z", "Shortcut+Y"),
    "Shortcut+G" -> ("Shortcut+G", "F3"),
    "Shortcut+Shift+G" -> ("Shortcut+Shift+G", "Shift+F3"),
    "Shortcut+Digit1" -> both("Shortcut+Shift+E"),
    "Shortcut+Digit2" -> both("Ctrl+Shift+G"),
    "Shortcut+Digit3" -> ("Ctrl+Meta+I", "Ctrl+Alt+I"),
    "Shortcut+Digit4" -> both("Shortcut+J"),
    "Ctrl+Shortcut+F" -> ("Ctrl+Meta+F", "Shortcut+Shift+F11"),
    "Shortcut+K" -> both("Shortcut+P"),
    "Shortcut+L" -> both("Ctrl+G"),
    "Shortcut+Alt+Right" -> ("Shortcut+Alt+Right", "Ctrl+Page Down"),
    "Shortcut+Alt+Left" -> ("Shortcut+Alt+Left", "Ctrl+Page Up"),
    "F2" -> both("F8"),
    "F8" -> both("F10"),
    "F7" -> both("F11"),
    "Shift+F8" -> both("Shift+F11"),
    "Shift+F6" -> both("F2"),
    "Alt+Enter" -> both("Shortcut+Period"),
    "Shortcut+Period" -> both("Shortcut+Alt+Close Bracket"),
    "Shortcut+Shift+Period" -> both("Shortcut+Alt+Open Bracket"),
    "Shortcut+Alt+O" -> both("Shift+Alt+O"),
    "Ctrl+Shortcut+L" -> both("Shift+Alt+F"),
    "Shortcut+B" -> both("Shortcut+Shift+B"),
    "Ctrl+R" -> both("Ctrl+F5"),
    "Ctrl+D" -> both("F5"),
    "Shortcut+F8" -> both("F9"),
    "Shortcut+D" -> both("Shift+Alt+Down")
  )

  private val intellij: Map[String, (String, String)] = Map(
    "Shortcut+W" -> ("Shortcut+W", "Ctrl+F4"),
    "Shortcut+Comma" -> ("Shortcut+Comma", "Ctrl+Alt+S"),
    "Shortcut+Alt+S" -> ("Shortcut+Alt+S", "Ctrl+Shift+S"),
    "Shortcut+G" -> ("Shortcut+G", "F3"),
    "Shortcut+Shift+G" -> ("Shortcut+Shift+G", "Shift+F3"),
    "Shortcut+Digit2" -> ("Shortcut+Digit9", "Alt+Digit9"),
    "Shortcut+Digit1" -> ("Shortcut+Digit1", "Alt+Digit1"),
    "Shortcut+Digit4" -> both("Alt+F12"),
    "Shortcut+K" -> ("Shortcut+Shift+O", "Ctrl+Shift+N"),
    "Shortcut+L" -> ("Shortcut+L", "Ctrl+G"),
    "F12" -> both("Shortcut+B"),
    "Shift+F12" -> both("Alt+F7"),
    "Shortcut+Shift+R" -> ("Ctrl+Meta+Up", "Ctrl+Alt+Home"),
    "F1" -> ("F1", "Ctrl+Q"),
    "Shortcut+Alt+Right" -> ("Shortcut+Shift+Close Bracket", "Alt+Right"),
    "Shortcut+Alt+Left" -> ("Shortcut+Shift+Open Bracket", "Alt+Left"),
    "Shortcut+Alt+O" -> both("Ctrl+Alt+O"),
    "Shortcut+B" -> both("Shortcut+F9"),
    "Ctrl+R" -> ("Ctrl+R", "Shift+F10"),
    "Ctrl+D" -> ("Ctrl+D", "Shift+F9"),
    "Shortcut+D" -> both("Shortcut+D"),
    "Shortcut+Shift+K" -> ("Shortcut+Backspace", "Ctrl+Y"),
    "Alt+Up" -> both("Shift+Alt+Up"),
    "Alt+Down" -> both("Shift+Alt+Down")
  )

  /** Runs the command whose keys were pressed. `allows` keeps one press from running twice. */
  def run(entries: Vector[MenuEntry], event: KeyEvent, allows: (String, Boolean) => Boolean, free: Boolean): Boolean =
    entries.exists {
      case MenuEntry.Item(_, keys, always, typing, action)
          if !typing && keys.nonEmpty && KeyCombination.valueOf(keys).`match`(event) =>
        if (always || free) && allows(keys, false) then action()
        true
      case MenuEntry.Sub(_, inner) => run(inner, event, allows, free)
      case _                       => false
    }

/** Commands on whole lines of the editor. `from` and `to` are the ends of the selection. */
object LineEdit:
  /** `start` to `end` is replaced by `text`, then `from` to `to` is selected. */
  case class Change(start: Int, end: Int, text: String, from: Int, to: Int)

  private def block(code: String, from: Int, to: Int): (Int, Int) =
    val start = code.lastIndexOf('\n', from - 1) + 1
    // A selection that ends at the start of a line does not take that line.
    val last = if to > from && code.charAt(to - 1) == '\n' then to - 1 else to
    val end = code.indexOf('\n', last)
    (if from == 0 then 0 else start, if end < 0 then code.length else end)

  /** What Enter writes in place of `from` to `to`, and where in it the cursor lands. The new line starts where the old
    * one did.
    */
  def newline(code: String, from: Int, to: Int, unit: String, python: Boolean): (String, Int) =
    val before = code.substring(code.lastIndexOf('\n', from - 1) + 1, from)
    val space = before.takeWhile(char => char == ' ' || char == '\t')
    val last = before.stripTrailing.lastOption
    val opens = last.exists(char => "{([".contains(char) || python && char == ':')
    val plain = "\n" + space + (if opens then unit else "")
    val closes = opens && to < code.length &&
      last.exists(open => "{([".indexOf(open) >= 0 && "})]".indexOf(code(to)) == "{([".indexOf(open))
    (if closes then plain + "\n" + space else plain, plain.length)

  /** Moves the lines of the selection one step of indentation right, or back. */
  def indent(code: String, from: Int, to: Int, unit: String, back: Boolean): Change =
    val (start, end) = block(code, from, to)
    val changed = code.substring(start, end).split("\n", -1).map { line =>
      if !back then if line.isEmpty then line else unit + line
      else if line.startsWith("\t") then line.drop(1)
      else line.drop(line.takeWhile(_ == ' ').length.min(if unit == "\t" then 4 else unit.length))
    }.mkString("\n")
    Change(start, end, changed, start, start + changed.length)

  def duplicate(code: String, from: Int, to: Int): Change =
    val (start, end) = block(code, from, to)
    val lines = code.substring(start, end)
    Change(end, end, "\n" + lines, from + lines.length + 1, to + lines.length + 1)

  def delete(code: String, from: Int, to: Int): Change =
    val (start, end) = block(code, from, to)
    if end < code.length then Change(start, end + 1, "", start, start)
    else
      val cut = (start - 1).max(0)
      Change(cut, end, "", cut, cut)

  def move(code: String, from: Int, to: Int, up: Boolean): Option[Change] =
    val (start, end) = block(code, from, to)
    val lines = code.substring(start, end)
    if up then
      Option.when(start > 0) {
        val before = code.lastIndexOf('\n', start - 2) + 1
        val other = code.substring(before, start - 1)
        val shift = other.length + 1
        Change(before, end, lines + "\n" + other, from - shift, to - shift)
      }
    else
      Option.when(end < code.length) {
        val next = code.indexOf('\n', end + 1)
        val after = if next < 0 then code.length else next
        val other = code.substring(end + 1, after)
        val shift = other.length + 1
        Change(start, after, other + "\n" + lines, from + shift, to + shift)
      }
