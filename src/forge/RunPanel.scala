package forge

import javafx.application.Platform
import javafx.geometry.Pos
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.{Stage, DirectoryChooser}
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.util.control.NonFatal
import javafx.collections.FXCollections

object ServiceStore:
  def read(store: Preferences): Vector[Service] =
    Vector.tabulate(store.getInt("count", 0)) { i =>
      val p = store.node(i.toString)
      Service(
        p.get("name", ""),
        p.get("dir", ""),
        p.get("cmd", ""),
        Gate.valueOf(p.get("gate", "Started")),
        p.get("match", ""),
        p.getInt("seconds", 60),
        p.getBoolean("included", true)
      )
    }
  def save(store: Preferences, rows: Vector[Service]): Unit =
    rows.zipWithIndex.foreach { case (s, i) =>
      val p = store.node(i.toString)
      p.put("name", s.name)
      p.put("dir", s.directory)
      p.put("cmd", s.command)
      p.put("gate", s.gate.productPrefix)
      p.put("match", s.matchText)
      p.putInt("seconds", s.timeout)
      p.putBoolean("included", s.included)
    }
    (rows.size until store.getInt("count", 0)).foreach(i => store.node(i.toString).removeNode())
    store.putInt("count", rows.size)
    store.flush()

object RunPanel:
  private def over(state: String): Boolean = state.startsWith("Exit") ||
    Set("Failed", "Stopped", "Skipped", "Not ready")(state)

  /** Colours and cursor moves that programs write for a terminal. */
  def plain(line: String): String = line.replaceAll("\u001b\\[[0-9;?]*[A-Za-z]", "")
  private val place = """https?://(?:localhost|127\.0\.0\.1|0\.0\.0\.0|\[::1?\])(?::\d{1,5})?(?:/[\w./%~-]*)?""".r

  /** An address on this computer. */
  def local(line: String): Option[String] =
    place.findFirstIn(plain(line)).map(_.replaceAll("://(0\\.0\\.0\\.0|\\[::1?\\])", "://localhost"))

final class RunPanel(
  ui: Ui,
  prefs: Preferences,
  show: () => Unit,
  status: String => Unit,
  remember: java.nio.file.Path => Unit,
  browse: String => Unit = _ => (),
  /** A program ended with an exit code: its name, the code, the last lines it wrote, and whether whoever started it
    * hears of the end on their own (`runTool`) and tells the person themselves.
    */
  exited: (String, Int, String, Boolean) => Unit = (_, _, _, _) => ()
):
  private val store = prefs.node("launchServices")
  private var services = ServiceStore.read(store)
  private val current = "Current file"
  private val group = "Startup group"
  private val configure = "Edit services..."
  val target = ComboBox[String]()
  target.getStyleClass.add("launch-target")
  target.setTooltip(Tooltip("Choose a file, service or startup group"))
  private val names = ListView[String]()
  private val output = TextArea()

  /** Text typed here goes to the running program that is selected. */
  private val typed = TextField()
  private val states = mutable.Map.empty[String, String]

  /** Where a running server answers, as it wrote itself. */
  private val addresses = mutable.Map.empty[String, String]
  private val ended = mutable.Map.empty[String, Boolean => Unit]
  private val address = Ui.button("", "link-button")(addresses.get(selected).foreach(browse))
  private def showAddress(): Unit =
    val found = addresses.get(selected).filter(_ => supervisor.active.contains(selected))
    address.setText(found.fold("")("Open " + _.replaceFirst("^https?://", "").stripSuffix("/")))
    address.setVisible(found.nonEmpty)
    address.setManaged(found.nonEmpty)
  private val logs = mutable.Map.empty[String, mutable.ArrayDeque[String]]
  private val queue = new java.util.concurrent.ArrayBlockingQueue[(String, String, String)](3000)
  private val updating = java.util.concurrent.atomic.AtomicBoolean(false)
  private val supervisor = Supervisor((name, state, line) =>
    val message = (name, state, Option(line).getOrElse("").take(4000))
    if state.nonEmpty || queue.remainingCapacity() > 256 then queue.offer(message)
    schedule()
  )

  private def schedule(): Unit =
    if updating.compareAndSet(false, true) then
      Platform.runLater(() =>
        var refresh = false
        val lines = StringBuilder()
        val over = mutable.ArrayBuffer.empty[(String, Int, Boolean)]
        var n = 0
        while n < 300 && !queue.isEmpty do
          val (name, state, text) = queue.poll()
          if state.nonEmpty then
            states(name) = state
            refresh = true
            status(name + " · " + state)
            if state == "Queued" then addresses.remove(name)
            val told = RunPanel.over(state) && ended.contains(name)
            if RunPanel.over(state) then ended.remove(name).foreach(_(state == "Exit 0"))
            state.stripPrefix("Exit ").toIntOption.filter(_ => state.startsWith("Exit ")).foreach(code =>
              over += ((name, code, told))
            )
          val history = logs.getOrElseUpdate(name, mutable.ArrayDeque.empty[String])
          if state == "Queued" then
            history.clear()
            if selected == name then output.clear()
          if !addresses.contains(name) then
            RunPanel.local(text).foreach { found =>
              addresses(name) = found
              refresh = true
            }
          val line =
            if state.isEmpty then RunPanel.plain(text) else "› " + state + (if text.isEmpty then "" else "  ·  " + text)
          history.append(line)
          while history.size > 500 do history.removeHead()
          if selected == name then lines.append(line).append('\n')
          n += 1
        // Told after the lines of this round are kept, so that the last words of the program are in what is told.
        over.foreach((name, code, told) => exited(name, code, logs.get(name).fold("")(_.mkString("\n")), told))
        if refresh then
          names.refresh()
          showAddress()
        if lines.nonEmpty then
          output.appendText(lines.toString)
          if output.getLength > 100000 then output.deleteText(0, output.getLength - 80000)
        updating.set(false)
        if !queue.isEmpty then schedule()
      )

  private def selected = names.getSelectionModel.getSelectedItem
  private def button(text: String, action: => Unit): Button =
    val b = Button(text)
    b.setOnAction(_ => action)
    b
  private def row(nodes: javafx.scene.Node*): HBox =
    val h = HBox(7, nodes*)
    h.setAlignment(Pos.CENTER_LEFT)
    h
  private def fill(n: javafx.scene.Node): Unit = HBox.setHgrow(n, Priority.ALWAYS)
  private def updateChoices(preferred: String): Unit =
    target.setOnAction(null)
    val choices = Vector(current, group) ++ services.map(_.name)
    target.getItems.setAll((choices :+ configure)*)
    target.setValue(if choices.contains(preferred) then preferred else current)
    target.setOnAction(_ =>
      if target.getValue == configure then
        target.setValue(prefs.get("lastTarget", current))
        edit()
      else if target.getValue != null then prefs.put("lastTarget", target.getValue)
    )
    val before = selected
    val rows =
      (services.map(_.name) ++
        logs.keys.filter(k => supervisor.active.contains(k) || DemoData.files.exists(_.name == k))).distinct
    names.getItems.setAll(rows*)
    if rows.contains(before) then names.getSelectionModel.select(before)
    else names.getSelectionModel.selectFirst()

  val pane: VBox =
    output.setEditable(false)
    output.getStyleClass.add("terminal-output")
    output.setPromptText("Choose a service or run a file to see its output.")
    names.setPrefWidth(225)
    names.setMinWidth(140)
    names.setPlaceholder(Ui.label("No services yet", "muted"))
    names.setCellFactory(_ =>
      new ListCell[String]():
        override def updateItem(name: String, empty: Boolean): Unit =
          super.updateItem(name, empty)
          setText(null)
          if empty || name == null then setGraphic(null)
          else
            val title = Label(name)
            title.setMaxWidth(Double.MaxValue)
            fill(title)
            val state = Label(states.getOrElse(name, "Idle"))
            state.getStyleClass.addAll("small", "muted")
            if supervisor.active.contains(name) then state.getStyleClass.add("live-state")
            setGraphic(row(title, state))
    )
    names.getSelectionModel.selectedItemProperty().addListener((_, _, value) =>
      output.setText(logs.get(value).map(_.mkString("", "\n", "\n")).getOrElse(""))
      output.positionCaret(output.getLength)
      showAddress()
    )
    val split = SplitPane(names, output)
    split.getStyleClass.add("service-split")
    split.setDividerPositions(.23)
    VBox.setVgrow(split, Priority.ALWAYS)
    val space = Region()
    fill(space)
    val runGroup = button("▶  Start group", launchGroup())
    runGroup.getStyleClass.add("primary-button")
    val toolbar = row(
      button("Edit services…", edit()),
      runGroup,
      button("Start selected", startService(selected)),
      address,
      space,
      button("Stop selected", supervisor.stop(selected)),
      button("Stop all", supervisor.stopAll())
    )
    typed.setPromptText("Type an answer for the running program and press Enter")
    typed.setOnAction(_ => sendTyped())
    val box = VBox(toolbar, split, typed)
    box.getStyleClass.add("tool-view")
    updateChoices(prefs.get("lastTarget", current))
    box

  def close(): Unit = supervisor.close()

  /** Sends the typed line to the selected program and shows it in its output, as a terminal would. */
  private def sendTyped(): Unit =
    val name = selected
    val text = typed.getText
    if name == null || !supervisor.send(name, text) then status("Nothing is running here to answer")
    else
      typed.clear()
      val line = "› " + text
      logs.getOrElseUpdate(name, mutable.ArrayDeque.empty[String]).append(line)
      while logs(name).size > 500 do logs(name).removeHead()
      output.appendText(line + "\n")
  def run(file: => Unit): Unit = target.getValue match
    case value if value == current => file
    case value if value == group   => launchGroup()
    case value                     => startService(value)

  private def launchGroup(): Unit =
    val enabled = services.filter(_.included)
    if enabled.isEmpty then edit()
    else launch(enabled.map(_.plan))

  private def startService(name: String): Unit =
    services.find(_.name == name) match
      case Some(s) => launch(Vector(s.plan))
      case None    => status("Select a configured service or run the file from its editor")

  def runAi(dir: java.nio.file.Path, task: AiTask): Unit =
    val name = "AI · " + task.argv.mkString(" ")
    launch(Vector(LaunchPlan(Service(name, dir.toString, task.display), List(task.command))))

  /** A plugin command. Its folder is not added to recent projects. */
  def runPlugin(name: String, dir: java.nio.file.Path, command: Vector[String]): Unit =
    launch(
      Vector(LaunchPlan(Service(name, dir.toString, AiTask(command, command.head).display), List(command))),
      keep = false
    )

  /** A command of the open project. `done` hears whether it ended well. */
  def runTool(name: String, dir: java.nio.file.Path, commands: Vector[Vector[String]])(done: Boolean => Unit): Unit =
    if supervisor.active.contains(name) then
      show()
      names.getSelectionModel.select(name)
      status(name + " is already running")
    else
      ended(name) = done
      // A command may be over already: only one that never started has nobody to tell.
      if !launch(Vector(LaunchPlan(Service(name, dir.toString, "", timeout = 3600), commands.toList)), keep = false)
      then ended.remove(name)

  def runFile(file: SourceFile): Unit =
    if supervisor.active.contains(file.name) then
      show()
      names.getSelectionModel.select(file.name)
      status(file.name + " is already running")
    else launch(Vector(LaunchPlan.file(file)))

  /** Whether the programs were started. */
  private def launch(plans: => Vector[LaunchPlan], keep: Boolean = true): Boolean =
    show()
    try
      val batch = plans
      supervisor.start(batch)
      if keep then
        batch.filterNot(_.temporary).map(_.service.directory).distinct.foreach(path =>
          remember(java.nio.file.Path.of(path))
        )
      batch.foreach { p =>
        val name = p.service.name
        if !names.getItems.contains(name) then names.getItems.add(name)
      }
      names.getSelectionModel.select(batch.head.service.name)
      names.scrollTo(names.getSelectionModel.getSelectedIndex)
      true
    catch
      case NonFatal(e) =>
        status(e.getMessage)
        output.setText(e.getMessage)
        false

  def edit(): Unit =
    var dialog: Stage = null
    val cards = VBox(12)
    val scroll = ScrollPane(cards)
    scroll.setFitToWidth(true)
    scroll.setHbarPolicy(ScrollPane.ScrollBarPolicy.NEVER)
    VBox.setVgrow(scroll, Priority.ALWAYS)
    val error = Label()
    error.managedProperty().bind(error.textProperty().isNotEmpty)
    error.setWrapText(true)
    error.getStyleClass.add("danger-text")
    val drafts = mutable.ArrayBuffer.empty[Draft]
    def redraw(): Unit =
      cards.getChildren.clear()
      drafts.zipWithIndex.foreach { case (draft, i) =>
        draft.number.setText((i + 1).toString)
        cards.getChildren.add(draft.box)
      }
    class Draft(s: Service):
      val number = Label()
      number.getStyleClass.add("step-number")
      val include = CheckBox("In group")
      include.setSelected(s.included)
      val name = TextField(s.name)
      name.setPromptText("Service name")
      val dir = TextField(s.directory)
      dir.setPromptText("Working directory")
      val cmd = TextField(s.command)
      cmd.setPromptText("Command and arguments, e.g. ./gradlew bootRun")
      val condition = ComboBox[Gate](FXCollections.observableArrayList(Gate.values*))
      condition.setValue(s.gate)
      val pattern = TextField(if s.gate == Gate.Output || s.gate == Gate.Port then s.matchText else "")
      val seconds = TextField(s.timeout.toString)
      seconds.setPrefWidth(65)
      def sync(): Unit =
        val gate = condition.getValue
        pattern.setDisable(gate != Gate.Output && gate != Gate.Port)
        pattern.setPromptText(if gate == Gate.Port then "8080"
        else if gate == Gate.Output then "Ready message" else "—")
        seconds.setDisable(gate == Gate.Started)
      condition.setOnAction(_ => sync())
      sync()
      val browse = button(
        "Browse…", {
          val chooser = DirectoryChooser()
          val folder = chooser.showDialog(dialog)
          if folder != null then dir.setText(folder.getAbsolutePath)
        }
      )
      def move(by: Int): Unit =
        val i = drafts.indexOf(this)
        if drafts.indices.contains(i + by) then
          drafts.remove(i)
          drafts.insert(i + by, this)
          redraw()
      val remove = button("Remove", { drafts -= this; redraw() })
      val heading = row(number, name, include, button("↑", move(-1)), button("↓", move(1)), remove)
      Seq(name, dir, pattern).foreach(fill)
      val box = VBox(
        8,
        heading,
        row(dir, browse),
        cmd,
        row(Label("Before next"), condition, pattern, Label("Timeout (s)"), seconds)
      )
      box.getStyleClass.add("card")
      def value: Service =
        val rawDir = dir.getText.trim
        val location = if rawDir.startsWith("~/") then sys.props("user.home") + rawDir.drop(1) else rawDir
        val service = Service(
          name.getText.trim,
          location,
          cmd.getText.trim,
          condition.getValue,
          pattern.getText.trim,
          if seconds.isDisabled then 60 else seconds.getText.trim.toIntOption.getOrElse(0),
          include.isSelected
        )
        require(
          !Set(current, group, configure).contains(service.name) && !DemoData.files.exists(_.name == service.name),
          "Choose a different name"
        )
        require(
          Seq(service.name, service.directory, service.command, service.matchText).forall(_.length <=
            Preferences.MAX_VALUE_LENGTH),
          "Field too long"
        )
        service.plan
        service
    def add(): Unit =
      drafts += new Draft(Service("", "", ""))
      redraw()
      Platform.runLater(() => { scroll.setVvalue(1); drafts.last.name.requestFocus() })
    services.foreach(s => drafts += new Draft(s))
    if drafts.isEmpty then add() else redraw()
    def save(start: Boolean): Unit =
      try
        val updated = drafts.zipWithIndex.map { case (draft, i) =>
          try draft.value
          catch
            case NonFatal(e) => throw IllegalArgumentException("Step " + (i + 1) + " · " +
                e.getMessage.replace("requirement failed: ", ""))
        }.toVector
        require(updated.map(_.name).distinct.size == updated.size, "Service names must be unique")
        require(!start || updated.exists(_.included), "Include at least one service")
        require(
          services.filter(s => supervisor.active.contains(s.name)).forall(s => updated.exists(_.name == s.name)),
          "Stop the service before renaming or removing it"
        )
        ServiceStore.save(store, updated)
        services = updated
        val preferred = if updated.exists(_.included) then group else updated.headOption.map(_.name).getOrElse(current)
        updateChoices(preferred)
        prefs.put("lastTarget", preferred)
        dialog.close()
        show()
        if start then launchGroup()
      catch case NonFatal(e) => error.setText(e.getMessage.replace("requirement failed: ", ""))
    val title = Label("Startup group")
    title.getStyleClass.add("window-title")
    val help = Label(
      "Checked services start from top to bottom. Each step controls when the next starts.\nUse a program and arguments, with quotes around paths containing spaces. Commands are saved locally."
    )
    help.setWrapText(true)
    help.setMinHeight(44)
    help.getStyleClass.add("muted")
    val space = Region()
    fill(space)
    val go = button("Save & start group", save(true))
    go.getStyleClass.add("primary-button")
    val actions =
      row(button("+  Add service", add()), space, button("Cancel", dialog.close()), button("Save", save(false)), go)
    val body = VBox(12, title, help, scroll, error, actions)
    dialog = ui.window("Services", body, 760, 660)
    dialog.show()
