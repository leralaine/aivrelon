package forge
import javafx.application.Platform
import javafx.collections.FXCollections
import javafx.geometry.{Insets, Pos}
import javafx.scene.control.*
import javafx.scene.layout.*
import javafx.stage.Stage
import java.nio.file.Paths
import java.util.concurrent.CompletableFuture
import scala.collection.mutable
import scala.concurrent.duration.*
import scala.util.Try

/** The assistant: requests to an AI and its answers. A part of the main window. */
private[forge] trait IdeAssistant:
  app: ForgeIde =>

  private[forge] def sendSelectionToAi(): Unit =
    if !state.aiCodeAccess.get() then
      setStatus("Enable code access under Context permissions")
      return
    val selected = codeArea.getSelectedText
    if selected == null || selected.trim.isEmpty then
      setStatus("Select a code fragment first")
    else
      selectedCode = Some(selected)
      aiInput.setText("Analyze the selected code. What can be improved?")
      showAi()
      aiInput.requestFocus()
      setStatus(s"Selection added to context · ${selected.linesIterator.size} lines")

  private[forge] def askAiAboutError(): Unit =
    diagnostics.headOption match
      case None        => setStatus("No errors found")
      case Some(error) =>
        selectedCode = Some(editorText)
        aiInput.setText(
          s"How can I fix the error on line ${error.line}: ${error.message}? Explain and provide a patch without changing unrelated code."
        )
        showAi()
        sendAiPrompt()

  private[forge] def runAiDebugAgent(inspectOnly: Boolean = false): Unit =
    if !state.aiDebugAccess.get() then
      setStatus("Enable debugger access under Context permissions")
      return
    if aiBusy then
      setStatus("Wait for the active AI request or press Stop")
      return
    val provider = state.provider.get()
    val snapshot = aiSnapshot
    providerAction(provider) match
      case None =>
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(chosen) =>
        // The debug agent's calls and whether its action was taken go into the ledger of the agents (F11).
        val ledger = project.map(_.root)
        val who = AgentLedger.Tag(
          "debug-" + java.lang.Long.toString(System.currentTimeMillis(), 36),
          "assistant",
          chosen.name,
          "debug agent"
        )
        ledger.foreach(AgentLedger.started(_, who))
        def decided(taken: Boolean): Unit = ledger.foreach(
          AgentLedger.outcome(_, who, if taken then AgentLedger.Outcome.Accepted else AgentLedger.Outcome.Rejected)
        )
        val requestModel = ledger.fold(chosen)(AgentLedger.meter(chosen, _, who))
        showAi()
        val request = if inspectOnly then "Analyze the live JVM evidence; inspection only"
        else "Inspect the debugger and choose one safe debug action"
        appendChat("user", request)
        val pending = appendChat("pending", provider + " is inspecting debug evidence…")
        sendButton.setDisable(true)
        stopAiButton.setDisable(false)
        setStatus("AI Debug Agent is running")
        val asked = AiDebugAgent.prompt(
          debuggers.snapshot,
          memoryHistory.summary,
          if state.aiTerminalAccess.get() then terminalOutput.getText + "\n" + terminalView.text else "",
          launcher.jvm.text,
          inspectOnly
        )
        // The project's rules go first, as with every request of the assistant (R-0.2); read in the background.
        val round = chatRound
        agentReading = true
        InBackground(project.map(_.root).fold(ProjectRules.none)(ProjectRules.find)) { found =>
          if chatRound == round then
            agentReading = false
            val rules = ProjectRules.section(ContextPack(), found.getOrElse(ProjectRules.none))
            launch(if rules.isEmpty then asked else rules + "\n\n---\n\n" + asked)
          else chatMessages.getChildren.remove(pending)
        }
        def launch(prompt: String): Unit =
          try
            val execution = taskQueue.track(provider + " · debugger", "ai", requestModel(prompt))
            activeAi = Some(execution)
            execution.result.whenComplete((result, error) =>
              Platform.runLater(() =>
                activeAi = None
                sendButton.setDisable(false)
                stopAiButton.setDisable(true)
                chatMessages.getChildren.remove(pending)
                if error != null then appendChat("error", Problems.text(error))
                else if result.cancelled then appendChat("system", "AI Debug Agent cancelled; CLI process stopped")
                else if result.timedOut then appendChat("error", "AI Debug Agent timed out after 120 seconds")
                else if result.exitCode != 0 || result.stdout.trim.isEmpty then
                  appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
                else
                  AiDebugAgent.parse(result.stdout) match
                    case Left(reason) =>
                      appendChat("assistant", result.stdout.trim + "\n\nNo debug action applied: " + reason)
                    case Right(action) if inspectOnly && action != DebugAgentAction.Inspect =>
                      appendChat(
                        "assistant",
                        result.stdout.trim + "\n\nNo debug action applied: JVM analysis is inspection-only"
                      )
                    case Right(action) =>
                      val outcome =
                        if snapshot != aiSnapshot || !state.aiDebugAccess.get() then
                          "Permissions changed. Action skipped."
                        else if action == DebugAgentAction.Inspect ||
                          access.permit("Debug " + action, "Debugger · " + action)
                        then
                          decided(true)
                          debuggers(action)
                        else
                          decided(false)
                          "Debugger action skipped."
                      appendChat("assistant", result.stdout.trim + "\n\n" + outcome)
                      setStatus(outcome)
              )
            )
          catch
            case error: Exception =>
              activeAi = None
              sendButton.setDisable(false)
              stopAiButton.setDisable(true)
              chatMessages.getChildren.remove(pending)
              appendChat("error", "Unable to start AI Debug Agent: " + Problems.text(error))

  private[forge] lazy val localStore = preferences.node("localModels")
  private[forge] lazy val localModels = mutable.ArrayBuffer.from(LocalAI.load(localStore))
  private[forge] lazy val choices =
    FXCollections.observableArrayList((CliKind.values.map(_.displayName).toVector ++ localModels.map(_.name))*)
  private[forge] def providerAction(name: String): Option[AiProvider] =
    AiProvider.find(name, localModels.toVector, chosenModel)

  /** Everyone who can be given a task now. Claude stands there once for each of its usual models. */
  private[forge] def contenders(): Vector[BattleWindow.Contender] =
    AiProvider.all(localModels.toVector).map(provider => BattleWindow.Contender(provider.name, provider.ask))

  /** The model the person chose for this program; none leaves the choice to the program. */
  private[forge] def chosenModel(kind: CliKind): Option[String] =
    Option.when(kind == CliKind.Claude)(Settings.aiModel(kind.executableName)(preferences)).filter(AiModels.valid)

  /** `/model` is answered here: sent on, it would only make the model talk about itself. */
  private[forge] def modelCommand(wanted: String): Unit =
    appendChat("user", ("/model " + wanted).trim)
    if state.provider.get() != CliKind.Claude.displayName then
      appendChat("system", "Choosing a model is there for Claude only so far. Pick Claude at the top of the panel.")
    else if wanted.nonEmpty then chooseModel(wanted)
    else
      CliLocator.locate(CliKind.Claude, refresh = true) match
        case None =>
          appendChat("error", "Claude is not set up on this computer yet.")
          offerAiSetup()
        case Some(path) =>
          val pending = appendChat("pending", "Asking Claude for its models…")
          InBackground(AiModels.ask(path)) { result =>
            chatMessages.getChildren.remove(pending)
            result match
              case scala.util.Failure(problem) => appendChat("error", InBackground.message(problem))
              case scala.util.Success(models)  => showModels(models)
          }

  private def showModels(models: Vector[AiModel]): Unit =
    val now = chosenModel(CliKind.Claude).getOrElse("default")
    val bubble = appendChat("system", "Choose the model for the next questions.")
    models.foreach { model =>
      val choose =
        button((if model.value == now then "✓ " else "") + model.title, "chip-button", () => chooseModel(model.value))
      val about = label(model.about, "muted tiny")
      about.setWrapText(true)
      bubble.getChildren.addAll(choose, about)
    }
    Platform.runLater(() => chatScroll.setVvalue(1.0))

  private def chooseModel(name: String): Unit =
    val chosen = Settings.aiModel(CliKind.Claude.executableName)
    if name == "default" then
      chosen.remove(preferences)
      appendChat("system", "Claude answers with the model set in Claude Code.")
    else if AiModels.valid(name) then
      chosen(preferences) = name
      appendChat("system", s"The next questions go to the model $name. /model default returns to the usual one.")
    else appendChat("error", "Not a name of a model: " + name)

  private[forge] def localSettings(parent: javafx.stage.Window): Unit =
    if activeAi.nonEmpty || appearance.generating then return
    var dialog: Stage = null
    val profiles = ComboBox[String]()
    profiles.getItems.setAll((Vector("+ New profile") ++ localModels.map(_.name))*)
    val name = TextField()
    name.setPromptText("Profile name")
    val base = TextField()
    val model = ComboBox[String]()
    model.setEditable(true)
    model.setMaxWidth(Double.MaxValue)
    model.setPromptText("Model ID")
    val message = label("Only loopback addresses are accepted. Start your server separately.", "muted small wrap")
    def refresh(selected: String): Unit =
      val profile = localModels.find(_.name == selected).getOrElse(LocalModel("", "http://127.0.0.1:11434/v1", ""))
      name.setText(profile.name)
      base.setText(profile.base)
      model.getItems.clear()
      model.setValue(profile.model)
      model.getEditor.setText(profile.model)
    profiles.setOnAction(_ => refresh(profiles.getValue))
    profiles.setValue(localModels.find(
      _.name == state.provider.get()
    ).orElse(localModels.headOption).map(_.name).getOrElse("+ New profile"))
    refresh(profiles.getValue)
    val load = button("Load models", "", () => ())
    load.setOnAction(_ =>
      val address = base.getText.trim
      message.setText("Connecting...")
      load.setDisable(true)
      CompletableFuture.supplyAsync(() => LocalAI.models(address)).whenComplete((ids, error) =>
        Platform.runLater(() =>
          load.setDisable(false)
          if address == base.getText.trim then
            if error != null then message.setText(Option(error.getCause).getOrElse(error).getMessage)
            else
              val before = model.getEditor.getText
              model.getItems.setAll(ids*)
              model.setValue(ids.find(_ == before).orElse(ids.headOption).getOrElse(before))
              model.getEditor.setText(model.getValue)
              message.setText(if ids.isEmpty then "No models loaded" else "Connected · " + ids.size + " models")
        )
      )
    )
    def persist(updated: Vector[LocalModel], chosen: String): Unit =
      LocalAI.save(localStore, updated)
      localModels.clear()
      localModels ++= updated
      choices.setAll((CliKind.values.map(_.displayName).toVector ++ updated.map(_.name))*)
      state.provider.set(chosen)
      Settings.provider(preferences) = chosen
      Settings.codexAdapter(preferences) = true
      dialog.close()
    val save = button(
      "Save & use",
      "primary-button",
      () =>
        try
          val m = LocalModel(name.getText.trim, base.getText.trim.stripSuffix("/"), model.getEditor.getText.trim)
          m.validate()
          val rest = localModels.toVector.filterNot(_.name == profiles.getValue)
          require(
            !rest.exists(_.name.equalsIgnoreCase(m.name)) && m.name != "+ New profile",
            "Choose a unique profile name"
          )
          persist(rest :+ m, m.name)
        catch case e: Exception => message.setText(e.getMessage)
    )
    val remove = button(
      "Remove",
      "",
      () =>
        if localModels.exists(_.name == profiles.getValue) then
          if ui.confirm("Remove this profile?", profiles.getValue, "Remove", dialog, danger = true) then
            val remaining = localModels.toVector.filterNot(_.name == profiles.getValue)
            persist(remaining, if profiles.getValue == state.provider.get() then "Codex" else state.provider.get())
    )
    val buttons = HBox(8, remove, spacerHBox(), button("Cancel", "", () => dialog.close()), save)
    val row = HBox(8, base, load)
    HBox.setHgrow(base, Priority.ALWAYS)
    profiles.setMaxWidth(Double.MaxValue)
    val space = Region()
    VBox.setVgrow(space, Priority.ALWAYS)
    val content = VBox(
      12,
      label("Local AI", "window-title"),
      Ui.field("Profile", profiles),
      Ui.field("Name in AI Assistant", name),
      Ui.field("OpenAI-compatible base URL", row),
      Ui.field("Model ID", model),
      message,
      space,
      buttons
    )
    dialog = ui.window("Local AI", content, 520, 460, parent)
    dialog.show()

  private[forge] def createAiPanel(): VBox =
    if !choices.contains(state.provider.get()) then state.provider.set("Codex")
    providerCombo.setItems(choices)
    providerCombo.setValue(state.provider.get())
    providerCombo.valueProperty().bindBidirectional(state.provider)
    state.provider.addListener((_, _, value) =>
      cliStatus.setText("")
      if value != null then Settings.provider(preferences) = value
    )
    providerCombo.setTooltip(Tooltip("Choose an AI provider · Configure models under Local AI"))
    providerCombo.getStyleClass.add("provider-select")
    providerCombo.setMaxWidth(120)
    val check = button("Local AI…", "link-button", () => localSettings(root.getScene.getWindow))
    check.disableProperty().bind(sendButton.disableProperty())
    val header = Ui.paneHeader(
      "AI Assistant",
      providerCombo,
      Ui.iconButton("New chat", "plus")(newChat()),
      Ui.iconButton("Hide assistant", "close")(toggleAi())
    )
    cliStatus.getStyleClass.addAll("muted", "tiny", "wrap")
    chatMessages.getStyleClass.add("chat-messages")
    chatScroll.setContent(chatMessages)
    chatScroll.setFitToWidth(true)
    chatScroll.getStyleClass.add("chat-scroll")
    VBox.setVgrow(chatScroll, Priority.ALWAYS)
    aiInput.setPromptText(aiInputHint)
    aiInput.setWrapText(true)
    aiInput.setPrefRowCount(2)
    aiInput.getStyleClass.add("ai-input")
    providerCombo.disableProperty().bind(sendButton.disableProperty())
    sendButton.getStyleClass.add("primary-button")
    sendButton.setOnAction(_ => sendAiPrompt())
    stopAiButton.setDisable(true)
    stopAiButton.setOnAction(_ => cancelAi())
    sendButton.setGraphic(icon("send"))
    sendButton.setText("")
    sendButton.setAccessibleText("Send")
    stopAiButton.visibleProperty().bind(stopAiButton.disableProperty().not())
    stopAiButton.managedProperty().bind(stopAiButton.visibleProperty())
    val actions = HBox(6, voice.button, check, spacerHBox(), stopAiButton, sendButton)
    actions.setAlignment(Pos.CENTER_LEFT)
    val quick = VBox(
      9,
      HBox(
        7,
        button(
          "Explain this code",
          "chip-button",
          () => setQuickPrompt("Explain the active file architecture and identify weaknesses.")
        ),
        button("Find bugs", "chip-button", () => setQuickPrompt("Review the active file and find likely bugs."))
      ),
      HBox(
        7,
        button("Fix error", "chip-button", () => askAiAboutError()),
        button(
          "Analyze DB",
          "chip-button",
          () => setQuickPrompt("Analyze the database snapshot: anomalies, statuses and useful follow-up queries.")
        )
      )
    )
    val star = icon("ai")
    star.setScaleX(1.7)
    star.setScaleY(1.7)
    VBox.setMargin(star, Insets(12, 0, 10, 10))
    welcome.getStyleClass.add("welcome")
    welcome.getChildren.addAll(star, label("How can I help you today?", "greeting"), quick)
    diagnosticSummary.setMaxWidth(Double.MaxValue)
    diagnosticSummary.getStyleClass.add("summary")
    diagnosticSummary.setOnAction(_ =>
      showConsole("Problems")
    )
    chatMessages.getChildren.addAll(welcome, diagnosticSummary, related)
    val composer = VBox(4, aiInput, actions)
    composer.getStyleClass.add("composer")
    cliStatus.setText("")
    cliStatus.managedProperty().bind(cliStatus.textProperty().isNotEmpty)
    rightPanel.getStyleClass.addAll("ai-panel", "glass-panel")
    val contextInfo = button("Context", "link-button", () => openConstructor())
    contextInfo.setTooltip(Tooltip("Review code, database, terminal and debug access before sending"))
    val permissions = HBox(5, access.badge, spacerHBox(), contextInfo)
    permissions.setAlignment(Pos.CENTER_LEFT)
    val body = VBox(chatScroll, cliStatus, permissions, pluginChips, composer)
    body.getStyleClass.add("ai-body")
    VBox.setVgrow(body, Priority.ALWAYS)
    rightPanel.getChildren.addAll(header, body)
    rightPanel

  private[forge] def setQuickPrompt(text: String): Unit =
    aiInput.setText(text)
    aiInput.requestFocus()

  private[forge] def toggleAi(): Unit =
    rightPanel.setVisible(!rightPanel.isVisible)
    rightPanel.setManaged(rightPanel.isVisible)
    Settings.assistantHidden(preferences) = !rightPanel.isVisible
    refreshNavigation()

  private[forge] def showAi(): Unit =
    if !state.aiEnabled.get() then state.aiEnabled.set(true)
    if state.mode == PerformanceMode.Notepad then state.performance.set(PerformanceMode.Balanced.title)
    rightPanel.setVisible(true)
    rightPanel.setManaged(true)
    Settings.assistantHidden(preferences) = false

  /** What the editor focus hid, so that the same comes back: the side panel, the assistant and the console. */
  private[forge] var beforeFocus = Option.empty[(Boolean, Boolean, Boolean)]
  private[forge] def showSidePanel(on: Boolean): Unit =
    Vector(sideContent, docks.projectGrip).foreach { part =>
      part.setVisible(on)
      part.setManaged(on)
    }

  /** Window → Editor Focus: only the code and the bar of tools; once more brings the panels back. */
  private[forge] def toggleEditorFocus(): Unit = beforeFocus match
    case Some((side, assistant, console)) =>
      beforeFocus = None
      showSidePanel(side)
      rightPanel.setVisible(assistant)
      rightPanel.setManaged(assistant)
      bottomTabs.setVisible(console)
    case None =>
      beforeFocus = Some((sideContent.isVisible, rightPanel.isVisible, bottomTabs.isVisible))
      showSidePanel(false)
      rightPanel.setVisible(false)
      rightPanel.setManaged(false)
      bottomTabs.setVisible(false)
      codeArea.requestFocus()

  private[forge] def refreshAiVisibility(): Unit =
    val allowed = state.aiEnabled.get() && state.mode != PerformanceMode.Notepad
    val visible = allowed && !Settings.assistantHidden(preferences)
    rightPanel.setVisible(visible)
    rightPanel.setManaged(visible)
    if !allowed then cancelAi()

  /** What the person allowed the AI to see besides the dialog: the code, the database, the terminal, the debugger. */
  private[forge] def aiContextParts: AiContext.Parts =
    val code = if state.aiCodeAccess.get() then selectedCode.orElse(Some(editorText)) else None
    val database = if state.aiDatabaseAccess.get() && state.databaseEnabled.get() then databases.described else None
    val terminal = if state.aiTerminalAccess.get() then
      Some((terminalOutput.getText + "\n" + terminalView.text).takeRight(12000))
    else None
    val debug = if state.aiDebugAccess.get() then Some(debuggers.snapshot) else None
    AiContext.Parts(code, database, terminal, debug)

  private[forge] def buildAiPrompt(userPrompt: String): String = AiContext.buildPrompt(userPrompt, aiContextParts)

  /** The same parts as `aiContextParts`, each with its name and the version of the text sent (F6). */
  private[forge] def aiGiven: Vector[AgentChat.Given] =
    import SentContext.Part
    val file = Option(currentFile)
    val name = file.fold("the active file")(_.name)
    val unsaved = file.exists(f => project.exists(_.dirty(f)))
    val code =
      if !state.aiCodeAccess.get() then Vector.empty
      else
        selectedCode match
          case Some(selection) =>
            Vector(AgentChat.Given(Part.File, "selection of " + name, selection, "", "SELECTED CODE OF " + name))
          case None =>
            val text = editorText
            Vector(AgentChat.Given(
              Part.File,
              name + (if unsaved then " (unsaved)" else ""),
              text,
              ContextPack.version(text),
              "ACTIVE FILE CODE (" + name + ")"
            ))
    val parts = aiContextParts
    code ++ parts.database.map(AgentChat.Given(Part.Other, "database", _, "", "DATABASE SNAPSHOT (read-only)")) ++
      parts.terminal.map(AgentChat.Given(Part.Run, "terminal output", _, "", "RECENT TERMINAL OUTPUT (read-only)")) ++
      parts.debug.map(AgentChat.Given(Part.Other, "debugger", _, "", "DEBUG SESSION SNAPSHOT (read-only)"))

  /** The dialog of the assistant, sent with every message (see `ChatHistory`) and kept in the project between starts.
    */
  private[forge] lazy val chatHistory = ChatHistory(changed =
    (root, turns) =>
      val ticket = ChatStore.ticket()
      Threads.io(() =>
        Problems.ignore("The dialog is still in memory; only a restart loses it")(
          ChatStore.save(root, turns, ticket)
        )
      )
      ()
  )

  /** Another project: its own dialog comes back into the panel, or the greeting when it has none. */
  private[forge] def restoreChat(): Unit =
    if chatHistory.forProject(project.map(_.root), ChatStore.load) then
      chatMessages.getChildren.setAll(welcome, diagnosticSummary, related)
      val turns = chatHistory.turns
      turns.foreach { turn =>
        turn.role match
          case ChatTurn.Role.Person => appendChat("user", turn.text)
          case ChatTurn.Role.Agent  =>
            // A request to read is shown by what aivrelon read, as while it ran.
            if Proposals.parse(turn.text, Vector.empty, false).forall(_.isInstanceOf[Proposal.Edit]) then
              val bubble = appendChat("assistant", turn.text, "")
              turn.context.foreach(ContextView.toggle(_, bubble))
              showMarks(turn.text, bubble)
          case ChatTurn.Role.Aivrelon =>
            appendChat("system", turn.text.linesIterator.nextOption().getOrElse("").stripSuffix(":"))
      }
      if turns.nonEmpty then appendChat("system", "The earlier conversation of this project. New chat (+) starts over.")

  /** Grows with every message and with Stop: an answer or a reading of an older one is dropped. */
  private var chatRound = 0

  /** The agent's reading runs in the background: nothing new is sent meanwhile. */
  private var agentReading = false
  private[forge] def aiBusy: Boolean = activeAi.nonEmpty || agentReading

  /** "New chat": the dialog starts over. */
  private[forge] def newChat(): Unit =
    cancelAi()
    chatHistory.clear()
    chatMessages.getChildren.setAll(welcome, diagnosticSummary, related)
    setStatus("New chat")

  private[forge] def sendAiPrompt(): Unit = sendPrompt(Option(aiInput.getText).getOrElse("").trim, typed = true)

  /** Sends a message with the dialog before it. The agent may answer with a request to read, and then it is asked again
    * with what was read, at most `AgentChat.steps` times; or with one action, which the person allows or not.
    */
  private[forge] def sendPrompt(userPrompt: String, typed: Boolean): Unit =
    if userPrompt.isEmpty then
      setStatus("Enter a prompt for AI")
      return
    if typed && (userPrompt == "/model" || userPrompt.startsWith("/model ")) then
      aiInput.clear()
      modelCommand(userPrompt.stripPrefix("/model").trim)
      return
    // A local task: the pipeline takes the message, with its own dialog, decisions and requirements.
    if typed && (userPrompt == "/task" || userPrompt.startsWith("/task ")) then
      val task = userPrompt.stripPrefix("/task").trim
      if task.isEmpty then setStatus("Write the task after /task, for example: /task Add search to the settings")
      else if project.isEmpty then setStatus("Open a project folder first")
      else
        aiInput.clear()
        appendChat("system", "Started a local task in Tools → Issue to Pull Request: " + task.linesIterator.next())
        showPipeline(Some(task))
      return
    if aiBusy then
      setStatus("Wait for a response or press Stop")
      return
    val provider = state.provider.get()
    providerAction(provider) match
      case None =>
        showAi()
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(chosen) =>
        // One message and what came of it is one task of the assistant in the ledger of the agents (F11).
        val ledger = project.map(_.root)
        val who = AgentLedger.Tag(
          "chat-" + java.lang.Long.toString(System.currentTimeMillis(), 36),
          "assistant",
          chosen.name,
          "assistant"
        )
        ledger.foreach(AgentLedger.started(_, who))
        def judged(accepted: Boolean): Unit = ledger.foreach(
          AgentLedger.outcome(_, who, if accepted then AgentLedger.Outcome.Accepted else AgentLedger.Outcome.Rejected)
        )
        val requestModel = ledger.fold(chosen)(AgentLedger.meter(chosen, _, who))
        restoreChat()
        appendChat("user", userPrompt)
        chatHistory.add(ChatTurn.Role.Person, userPrompt)
        chatRound += 1
        val round = chatRound
        val snapshot = aiSnapshot
        // The answer is named after the model that was asked, whatever is chosen while it is on the way.
        val asked = modelLabel
        val originalFile = currentFile
        val originalText = currentFile.code
        val mode = access.mode
        val tasks = if mode == AccessMode.Plan then Vector.empty
        else project.toVector.flatMap(p => Proposals.tasks(p.root) ++ access.customTasks)
        val canEdit = mode != AccessMode.Plan && state.aiCodeAccess.get() && codeArea.isEditable
        val instructions = AgentChat.instructions(mode, tasks, canEdit)
        val allowed = aiGiven
        // Read once per message, in the background: they go with every request of this message (R-0.2).
        var rules = ProjectRules.none
        // What the last request carried, kept with the answer it brings.
        var lastContext = SentContext.empty
        selectedCode = None
        if typed then aiInput.clear()
        def current = chatRound == round
        def busy(on: Boolean): Unit =
          sendButton.setDisable(on)
          stopAiButton.setDisable(!on)
        // What aivrelon did goes into the chat and into the dialog, so the next answer knows it.
        def note(text: String): Unit =
          appendChat("system", text)
          chatHistory.add(ChatTurn.Role.Aivrelon, text)
        // An action the person allowed: it stays in every later request of this dialog (`ChatHistory.decisions`).
        def decided(text: String): Unit =
          appendChat("system", text)
          chatHistory.add(ChatTurn.Role.Aivrelon, ChatTurn.approved + text)

        def ask(step: Int): Unit =
          val pending = appendChat("pending", provider + (if step == 0 then " is responding…" else " is reading…"))
          busy(true)
          setStatus(provider + " · request running")
          appendLog("AI", provider + " · prompt started")
          try
            val (text, context) = AgentChat.request(instructions, chatHistory, allowed, rules, provider + asked)
            lastContext = context
            val execution = taskQueue.track(
              provider + " · " + userPrompt.linesIterator.nextOption().getOrElse("").take(60),
              "ai",
              requestModel(text)
            )
            activeAi = Some(execution)
            execution.result.whenComplete((result, throwable) =>
              Platform.runLater(() =>
                chatMessages.getChildren.remove(pending)
                // Stopped, perhaps followed by another message: the controls belong to that one now.
                if !current || !activeAi.contains(execution) then appendChat("system", "Request cancelled.")
                else
                  activeAi = None
                  busy(false)
                  appendLog("AI", provider + " · request finished")
                  if throwable != null then appendChat("error", Problems.text(throwable))
                  else if result.cancelled then appendChat("system", "Request cancelled.")
                  else if result.timedOut then appendChat("error", "120-second timeout. CLI process stopped.")
                  else if result.exitCode == 0 && result.stdout.trim.nonEmpty then
                    setStatus(provider + " · response received")
                    answered(result.stdout.trim, step)
                  else
                    appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
                    if AiSetup.asksToSignIn(result.combinedOutput) then offerAiSetup()
              )
            )
          catch
            case error: Exception =>
              activeAi = None
              busy(false)
              chatMessages.getChildren.remove(pending)
              appendChat("error", "Unable to start CLI: " + error.getMessage)
              offerAiSetup()

        def answered(answer: String, step: Int): Unit =
          val proposal = Proposals.parse(answer, tasks, canEdit, others = mode != AccessMode.Plan)
          val seen = lastContext
          chatHistory.add(ChatTurn(ChatTurn.Role.Agent, answer, context = Some(seen)))
          // The answer with what its request carried beside it, and the facts and assumptions it marked.
          def shown(text: String): Unit =
            val bubble = appendChat("assistant", text, asked)
            ContextView.toggle(seen, bubble)
            showMarks(text, bubble)
          if snapshot != aiSnapshot then
            shown(answer)
            if proposal.nonEmpty then note("Permissions changed. No action taken.")
          else
            proposal match
              case None                                                                      => shown(answer)
              case Some(look @ (_: Proposal.Read | _: Proposal.Folder | _: Proposal.Search)) =>
                if step >= AgentChat.steps then
                  note(s"Stopped after ${AgentChat.steps} readings. Ask again to go on.")
                else lookFor(look, step)
              case Some(Proposal.Run(task)) =>
                shown("Requested command\n" + task.display)
                if project.exists(p => (Proposals.tasks(p.root) ++ access.customTasks).contains(task)) &&
                  access.permit(task.identity, task.display + "\n\nArguments\n" + task.identity.stripPrefix("Run "))
                then
                  runs.runAi(project.get.root, task)
                  judged(true)
                  decided("Started " + task.display + ". Its status and output are in Services.")
                else
                  judged(false)
                  note("Command denied: " + task.display)
              case Some(Proposal.Other(argv)) =>
                shown("Requested command\n" + argv.mkString(" "))
                otherCommand(argv)
              case Some(Proposal.Edit(before, written)) =>
                // The AI saw the file without its secrets: a mark in the edit stands for the value on that line.
                val place = SecretFilter.locate(originalText, before, written)
                if !state.aiCodeAccess.get() || originalFile != currentFile || currentFile.code != originalText ||
                  place.isEmpty
                then note("Edit skipped. The file changed or the text to replace is not found once.")
                else
                  val (start, end, after) = place.get
                  val detail = "Edit " + currentFile.name + "\n\nBefore\n" + before + "\n\nAfter\n" + written
                  val fingerprint =
                    java.security.MessageDigest.getInstance("SHA-256").digest(detail.getBytes("UTF-8"))
                  val key = "Edit " + currentFile.name + " · " + java.util.HexFormat.of().formatHex(fingerprint)
                  shown(detail)
                  if access.permit(key, detail) then
                    codeArea.replaceText(start, end, after)
                    judged(true)
                    decided("Edited " + currentFile.name + " in memory. Review before saving.")
                  else
                    judged(false)
                    note("Edit denied.")

        // A command the project does not offer: always shown for a decision, in Full automation too.
        def otherCommand(argv: Vector[String]): Unit =
          val name = argv.head
          val root = project.map(_.root)
          val found = AgentChat.program(root, name)
          (root, found) match
            case (None, _)               => note("No project is open to run a command in.")
            case (_, None)               => note("No such program on this computer: " + name)
            case (Some(dir), Some(path)) =>
              val task = AiTask(argv, path)
              val secret = SecretLook.find(argv).fold("")(found => "\n\nCareful: " + found + ".")
              if access.permit(
                  task.identity,
                  task.display + "\n\nThis command is not among the available ones. It runs in " + dir +
                    " with the permissions of your account." + secret,
                  always = true
                )
              then
                runs.runAi(dir, task)
                judged(true)
                decided("Started " + task.display + ". Its status and output are in Services.")
              else
                judged(false)
                note("Command denied: " + task.display)

        // A request to look: inside the project it needs no permission while code access is on; outside it, always.
        def lookFor(look: Proposal, step: Int): Unit =
          val root = project.map(_.root)
          val planned: Either[String, (String, Boolean, () => ChatTurn)] = look match
            case Proposal.Read(path) =>
              AgentChat.locate(root, path).map(place =>
                ("Read " + place.path, place.inside, () => AgentChat.reading(place, root))
              )
            case Proposal.Folder(path) =>
              AgentChat.locate(root, path).map(place =>
                (
                  "List " + place.path,
                  place.inside,
                  () => ChatTurn(ChatTurn.Role.Aivrelon, AgentChat.list(place, root))
                )
              )
            case Proposal.Search(text) =>
              root.toRight("No project is open to search in.").map(dir =>
                (
                  "Search the project for \"" + text + "\"",
                  true,
                  () => ChatTurn(ChatTurn.Role.Aivrelon, AgentChat.search(dir, text))
                )
              )
            case _ => Left("Not a request to look.")
          planned match
            case Left(problem) =>
              note(problem)
              ask(step + 1)
            case Right((what, inside, work)) =>
              val why =
                if inside then "Code access is off under Context permissions."
                else "This is outside the project folder. What is read goes to " + provider + "."
              if !(inside && state.aiCodeAccess.get()) && !access.permit(what, what + "\n\n" + why, always = true)
              then
                note("Not allowed: " + what)
                ask(step + 1)
              else
                agentReading = true
                busy(true)
                setStatus(provider + " · reading")
                InBackground(work()) { outcome =>
                  if current then
                    agentReading = false
                    outcome match
                      case scala.util.Failure(problem) => note(what + ": " + InBackground.message(problem))
                      case scala.util.Success(turn)    =>
                        appendChat("system", turn.text.linesIterator.nextOption().getOrElse(what).stripSuffix(":"))
                        // Outside the project only with the person's permission: that reading is a decision too.
                        if !inside || !state.aiCodeAccess.get() then
                          chatHistory.add(ChatTurn.Role.Aivrelon, ChatTurn.approved + what)
                        chatHistory.add(turn)
                    ask(step + 1)
                }

        agentReading = true
        busy(true)
        val folder = project.map(_.root)
        InBackground(folder.fold(ProjectRules.none)(ProjectRules.find)) { found =>
          if current then
            agentReading = false
            found match
              case scala.util.Success(read)    => rules = read
              case scala.util.Failure(problem) =>
                note("The project's rules could not be read: " + InBackground.message(problem))
            ask(0)
        }

  /** The facts and assumptions an answer marked, checked against the project in the background, under the answer. */
  private[forge] def showMarks(answer: String, bubble: VBox): Unit =
    if answer.linesIterator.exists(line =>
        line.toLowerCase.matches("""\s*(?:[-*]\s+|\d+[.)]\s+)?(?:\*\*|__)?(facts?|assumptions?).*""")
      )
    then
      val root = project.map(_.root)
      InBackground(PlanMarks.read(answer, root)) {
        case scala.util.Success(found) if found.nonEmpty =>
          bubble.getChildren.add(ContextView.marks(
            found,
            (file, line) =>
              root.foreach(dir =>
                if !bridge.openAt(dir.resolve(file).normalize, Some(line)) then setStatus("Not in the project: " + file)
              )
          ))
        case _ => ()
      }

  private[forge] def cancelAi(): Unit =
    chatRound += 1
    agentReading = false
    activeAi.foreach(_.cancel())
    activeAi = None
    if sendButton != null then sendButton.setDisable(false)
    if stopAiButton != null then stopAiButton.setDisable(true)

  /** A button under an error that leads to where it is put right. */
  private[forge] def offerAiSetup(): Unit =
    chatMessages.getChildren.add(button("Set up AI…", "primary-button", () => openConstructor("AI Setup")))

  private[forge] def chosenAi(kind: CliKind): Option[String] =
    Option(Settings.aiPath(kind.executableName)(preferences)).filter(_.nonEmpty)

  private[forge] def constructorAiSetup(): ScrollPane =
    val rows = VBox(14)
    def card(kind: CliKind): VBox =
      val state_ = label("Looking…", "muted small wrap")
      val signIn = button("Sign in", "", () => ())
      signIn.setDisable(true)
      def look(): Unit =
        CliLocator.locate(kind, refresh = true) match
          case None =>
            state_.setText("Not on this computer yet. Press Install, or choose the file if it is already somewhere.")
            signIn.setDisable(true)
          case Some(executable) =>
            signIn.setDisable(false)
            signIn.setOnAction(_ => inTerminal(AiSetup.signIn(kind, executable)))
            state_.setText("Installed: " + executable)
            AiSetup.status(kind, executable).foreach { command =>
              Try(CliRunner.start(
                command,
                Paths.get(System.getProperty("user.dir")),
                20.seconds
              )).foreach(_.result.whenComplete((result, error) =>
                Platform.runLater(() =>
                  if error == null && !result.timedOut then
                    state_.setText((if result.exitCode == 0 then "Ready: installed and signed in."
                                    else "Installed. Press Sign in.") + "\n" + executable)
                )
              ))
            }
      def inTerminal(command: String): Unit = AiSetup.openTerminal(command) match
        case Left(reason) => ui.error("Cannot open a terminal", reason)
        case Right(_)     => state_.setText("Follow the steps in the terminal window, then press Check again.")
      val install = button(
        "Install",
        "",
        () =>
          val command = AiSetup.install(kind)
          val go = ButtonType("Install", ButtonBar.ButtonData.OK_DONE)
          if ui.choose(
              "Install " + kind.displayName,
              "A terminal opens and runs the command of its maker:\n\n" + command,
              Vector(go, ButtonType.CANCEL),
              settingsStage
            ) == go
          then inTerminal(command)
      )
      val file = button(
        "Choose file…",
        "",
        () =>
          val chooser = javafx.stage.FileChooser()
          chooser.setTitle("The program " + kind.executableName)
          Option(chooser.showOpenDialog(settingsStage)).foreach { found =>
            Settings.aiPath(kind.executableName)(preferences) = (found.getAbsolutePath)
            look()
          }
      )
      val use = button(
        "Use",
        "",
        () =>
          state.provider.set(kind.displayName)
          setStatus(kind.displayName + " answers now")
      )
      val again = button("Check again", "", () => look())
      val byUse = Option.when(kind == CliKind.Claude)(button(
        "Sign in with Console (pay per use)",
        "",
        () => CliLocator.locate(kind).fold(look())(found => inTerminal(AiSetup.signInByUse(found)))
      ))
      look()
      VBox(
        4,
        label(kind.displayName, "section-title"),
        state_,
        FlowPane(6, 6, (Vector(install, signIn) ++ byUse ++ Vector(file, use, again))*)
      )
    rows.getChildren.setAll(CliKind.values.toSeq.map(card)*)
    page(
      sectionHeader(
        "Set up an AI",
        "Install a program, sign in, and it answers in the assistant. aivrelon is not affiliated with Anthropic, OpenAI or Moonshot AI."
      ),
      rows,
      sectionHeader("A model on this computer", "Ollama, LM Studio and other local servers"),
      button("Add a local server…", "", () => localSettings(settingsStage))
    )

  private[forge] def modelLabel: String =
    CliKind.values.find(_.displayName == state.provider.get()).flatMap(chosenModel).fold("")(" · " + _.toUpperCase)

  /** Voice input into the assistant's text. */
  private[forge] lazy val voice = VoiceInput(
    aiInput,
    sendButton,
    aiInputHint,
    () => activeAi.nonEmpty,
    (role, text) => { appendChat(role, text); () },
    setStatus,
    taskQueue,
    ui,
    () => nativeHelper()
  )

  private[forge] def appendChat(role: String, text: String, model: String = modelLabel): VBox =
    chatMessages.getChildren.removeAll(welcome, diagnosticSummary, related)
    val title = label(
      role match
        case "user"      => "YOU"
        case "assistant" => state.provider.get().toUpperCase + model
        case "error"     => "ERROR"
        case "pending"   => "CLI"
        case _           => "AIVRELON"
      ,
      "chat-role"
    )
    val content = Label(text)
    content.setWrapText(true)
    content.getStyleClass.add("chat-text")
    val bubble = VBox(4, title, content)
    bubble.getStyleClass.addAll("chat-bubble", role)
    chatMessages.getChildren.add(bubble)
    Platform.runLater(() => chatScroll.setVvalue(1.0))
    bubble
