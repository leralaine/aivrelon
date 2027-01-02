package forge

import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.Window
import java.util.prefs.Preferences
import java.nio.file.Path
import scala.util.Try

final class AccessUI(store: Preferences, ui: Ui, scope: () => String, provider: () => String, audit: String => Unit):
  val policy = AiAccess(store)
  val badge = Button()
  badge.setOnAction(_ => settings(null))
  def mode: AccessMode = policy.mode(scope())
  def refresh(): Unit =
    badge.setText(mode.title + "  ▾")
    badge.setTooltip(Tooltip(mode.info))
  refresh()

  private def label(text: String): Label =
    val l = Label(text)
    l.setWrapText(true)
    l.setMaxWidth(580)
    l
  private def warn(title: String, text: String, owner: Window): Boolean = ui.confirm(title, text, "Continue", owner)

  private def commands =
    store.node("commands").node(java.util.UUID.nameUUIDFromBytes(scope().getBytes("UTF-8")).toString)
  private def task(raw: String): AiTask =
    val args = Service.arguments(raw).toVector
    val name = args.head
    val executable = if Path.of(name).isAbsolute then Some(name) else PlatformTools.locate(name)
    require(
      executable.exists(s =>
        java.nio.file.Files.isRegularFile(Path.of(s)) && java.nio.file.Files.isExecutable(Path.of(s))
      ),
      "Executable not found"
    )
    AiTask(args, executable.get)
  def customTasks: Vector[AiTask] =
    commands.keys().toVector.flatMap(k => Try(task(commands.get(k, ""))).toOption)
  private def editCommands(owner: Window): Unit =
    var d: Dialog[ButtonType] = null
    val builtins = Proposals.tasks(Path.of(scope())).map(_.argv.mkString(" "))
    val items = ListView[String]()
    items.setPrefHeight(130)
    def reload(): Unit =
      items.getItems.setAll(commands.keys().toVector.map(k => commands.get(k, ""))*)
    reload()
    val cmd = TextField()
    cmd.setPromptText("Program and exact arguments")
    val info =
      label("Only add trusted commands. Arguments are saved and shared with the selected AI. Do not include secrets.")
    val add = Button("Add command")
    add.setOnAction(_ =>
      try
        val raw = cmd.getText.trim
        val parsed = task(raw)
        require(raw.length < 2048 && !items.getItems.contains(raw), "Duplicate or too long")
        val secret = SecretLook.find(parsed.argv).fold("")(found =>
          "\n\nThis looks like it holds a secret: " + found + ". It would be saved as plain text and sent to the AI."
        )
        if warn(
            "Make this command available to the AI?",
            parsed.display + "\nFull automation may run it without prompting." + secret,
            d.getDialogPane.getScene.getWindow
          )
        then
          commands.put(java.util.UUID.randomUUID().toString, raw)
          commands.flush()
          cmd.clear()
          reload()
      catch case e: Exception => info.setText(e.getMessage)
    )
    val remove = Button("Remove selected")
    remove.setOnAction(_ =>
      commands.keys().filter(k => commands.get(k, "") == items.getSelectionModel.getSelectedItem).foreach(
        commands.remove
      )
      commands.flush()
      reload()
    )
    items.getStyleClass.add("framed")
    items.setPlaceholder(Ui.label("No custom commands", "muted"))
    val content = VBox(
      10,
      Ui.label("Built-in tasks", "section-title"),
      label(builtins.mkString("   ·   ")),
      Ui.label("Custom commands for this project", "section-title"),
      items,
      cmd,
      info,
      HBox(8, add, remove)
    )
    d = ui.dialog("Commands", "Available commands", content, 630, owner, ButtonType.CLOSE)
    d.showAndWait()

  def settings(owner: Window): Unit =
    var d: Dialog[ButtonType] = null
    val choice = ComboBox[AccessMode]()
    choice.getItems.addAll(AccessMode.values*)
    choice.setValue(mode)
    val manage = Button("Available commands...")
    manage.setDisable(scope() == "aivrelon-demo")
    manage.setOnAction(_ => editCommands(d.getDialogPane.getScene.getWindow))
    val description = label(mode.info)
    choice.setOnAction(_ =>
      val next = choice.getValue
      if next != mode then
        if next == AccessMode.Full && !warn(
            "Enable automatic actions in this project?",
            "Models may edit the current buffer, run available commands including project tests, and apply debugger or theme changes. Project scripts run with your account permissions. Enable only for a trusted project.",
            d.getDialogPane.getScene.getWindow
          )
        then choice.setValue(mode)
        else
          policy.change(scope(), next)
          description.setText(next.info)
          refresh()
    )
    val grants = ListView[String]()
    grants.setPrefHeight(116)
    grants.setPlaceholder(Ui.label("No remembered actions", "muted"))
    var ids = Vector.empty[String]
    val details = TextArea()
    details.setEditable(false)
    details.setWrapText(true)
    details.setPrefRowCount(3)
    def reload(): Unit =
      val rows = policy.grants
      ids = rows.map(_._1)
      grants.getItems.setAll(rows.map(_._2.toString)*)
      details.clear()
    reload()
    grants.getSelectionModel.selectedItemProperty().addListener((_, _, s) => details.setText(Option(s).getOrElse("")))
    val revoke = Button("Revoke selected")
    revoke.setOnAction(_ =>
      ids.lift(grants.getSelectionModel.getSelectedIndex).foreach(policy.revoke)
      reload()
    )
    val clear = Button("Revoke all")
    clear.setOnAction(_ =>
      if warn(
          "Revoke all saved actions?",
          "This applies across projects. Full automation stays enabled where selected.",
          d.getDialogPane.getScene.getWindow
        )
      then
        policy.clear()
        reload()
    )
    val hint = label(
      "Saved permissions apply only in Partial automation. Commands must match the executable, arguments and AI profile."
    )
    hint.getStyleClass.add("muted")
    grants.getStyleClass.add("framed")
    val content = VBox(
      11,
      label(scope()),
      HBox(8, choice, manage),
      description,
      Separator(),
      Ui.label("Remembered actions", "section-title"),
      hint,
      grants,
      details,
      HBox(8, revoke, clear)
    )
    d = ui.dialog("AI access", "Action permissions", content, 630, owner, ButtonType.CLOSE)
    d.showAndWait()

  /** `always`: asked about in every mode (see `AiAccess.decideAsking`). */
  def permit(action: String, preview: String, always: Boolean = false): Boolean =
    val grant = Grant(scope(), provider(), action)
    val allow = (if always then policy.decideAsking(grant) else policy.decide(grant)) match
      case AccessDecision.Allow => true
      case AccessDecision.Deny  => false
      case AccessDecision.Ask   =>
        val once = ButtonType("Allow once", ButtonBar.ButtonData.OTHER)
        val here = ButtonType("This project", ButtonBar.ButtonData.OTHER)
        val everywhere = ButtonType("Always", ButtonBar.ButtonData.OTHER)
        val deny = ButtonType("Deny", ButtonBar.ButtonData.CANCEL_CLOSE)
        val review = TextArea(preview)
        review.setEditable(false)
        review.setPrefRowCount(8)
        review.setWrapText(true)
        val hint = if mode == AccessMode.Partial then
          "This project remembers the exact action here. Always remembers it across all projects for this AI."
        else if always then "Reading outside the project and commands that are not available are asked about each time."
        else "Ask every time requires a new decision for each action."
        val content = VBox(12, label(grant.provider), label("Working directory · " + grant.scope), review, label(hint))
        val options = Vector(deny, once) ++
          (if mode == AccessMode.Partial then Vector(here, everywhere) else Vector.empty)
        val d = ui.dialog("Review AI action", "Allow this action?", content, 630, null, options*)
        val pane = d.getDialogPane
        pane.lookupButton(deny).asInstanceOf[Button].setDefaultButton(true)
        val result = d.showAndWait().orElse(deny)
        if result == here || result == everywhere then
          policy.remember(if result == everywhere then grant.copy(scope = "*") else grant)
        result == once || result == here || result == everywhere
    audit(mode.title + " · " + (if allow then "Allowed " else "Blocked ") + grant.toString)
    allow
