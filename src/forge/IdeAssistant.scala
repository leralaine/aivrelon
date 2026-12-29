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
    if activeAi.nonEmpty then
      setStatus("Wait for the active AI request or press Stop")
      return
    val provider = state.provider.get()
    val snapshot = aiSnapshot
    providerAction(provider) match
      case None =>
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(requestModel) =>
        showAi()
        val request = if inspectOnly then "Analyze the live JVM evidence; inspection only"
        else "Inspect the debugger and choose one safe debug action"
        appendChat("user", request)
        val pending = appendChat("pending", provider + " is inspecting debug evidence…")
        sendButton.setDisable(true)
        stopAiButton.setDisable(false)
        setStatus("AI Debug Agent is running")
        val prompt = AiDebugAgent.prompt(
          formatDebugSnapshot(),
          memoryHistory.summary,
          if state.aiTerminalAccess.get() then terminalOutput.getText + "\n" + terminalView.text else "",
          jvm.text,
          inspectOnly
        )
        try
          val execution = requestModel(prompt)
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
                      then applyDebugAgentAction(action)
                      else "Debugger action skipped."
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

  private[forge] def applyDebugAgentAction(action: DebugAgentAction): String =
    val outcome = action match
      case DebugAgentAction.Inspect             => "Inspection completed; debugger state unchanged"
      case DebugAgentAction.SetBreakpoint(line) =>
        debugSession.setBreakpoint(line, enabled = true)
        s"AI set a demo breakpoint at line $line"
      case DebugAgentAction.RemoveBreakpoint(line) =>
        debugSession.setBreakpoint(line, enabled = false)
        s"AI removed the demo breakpoint at line $line"
      case DebugAgentAction.Pause =>
        debugSession.pause()
        "AI paused the demo debugger"
      case DebugAgentAction.Resume =>
        debugSession.resume()
        "AI resumed the demo debugger"
      case DebugAgentAction.Step =>
        debugSession.step()
        "AI stepped the demo debugger"
      case DebugAgentAction.Stop =>
        debugSession.stop()
        if debugTimeline != null then debugTimeline.stop()
        "AI stopped the demo debugger"
    renderDebug()
    outcome

  private[forge] lazy val localStore = preferences.node("localModels")
  private[forge] lazy val localModels = mutable.ArrayBuffer.from(LocalAI.load(localStore))
  private[forge] lazy val choices =
    FXCollections.observableArrayList((CliKind.values.map(_.displayName).toVector ++ localModels.map(_.name))*)
  private[forge] def providerAction(name: String): Option[String => AiRequest] =
    localModels.find(_.name == name).map(m => (text: String) => LocalAI.prompt(m, text): AiRequest).orElse {
      CliKind.values.find(_.displayName == name).flatMap(kind =>
        CliLocator.locate(kind, refresh = true).map(path =>
          (text: String) => CliRunner.prompt(kind, path, text, model = chosenModel(kind)): AiRequest
        )
      )
    }

  /** Everyone who can be given a task now. Claude stands there once for each of its usual models. */
  private[forge] def contenders(): Vector[BattleWindow.Contender] =
    localModels.map(model => BattleWindow.Contender(model.name, text => LocalAI.prompt(model, text))).toVector ++
      CliKind.values.toVector.flatMap(kind =>
        CliLocator.locate(kind, refresh = true).toVector.flatMap { path =>
          val models = if kind == CliKind.Claude then Vector(None, Some("opus"), Some("sonnet")) else Vector(None)
          models.map(model =>
            BattleWindow.Contender(
              kind.displayName + model.fold("")(" · " + _),
              text =>
                CliRunner.prompt(
                  kind,
                  path,
                  text,
                  timeout = scala.concurrent.duration.DurationInt(5).minutes,
                  model = model
                )
            )
          )
        }
      )

  /** The model the person chose for this program; none leaves the choice to the program. */
  private[forge] def chosenModel(kind: CliKind): Option[String] =
    Option.when(kind == CliKind.Claude)(preferences.get("ai.model." + kind.executableName, "")).filter(AiModels.valid)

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
    val key = "ai.model." + CliKind.Claude.executableName
    if name == "default" then
      preferences.remove(key)
      appendChat("system", "Claude answers with the model set in Claude Code.")
    else if AiModels.valid(name) then
      preferences.put(key, name)
      appendChat("system", s"The next questions go to the model $name. /model default returns to the usual one.")
    else appendChat("error", "Not a name of a model: " + name)

  private[forge] def localSettings(parent: javafx.stage.Window): Unit =
    if activeAi.nonEmpty || themeGeneration.nonEmpty then return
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
      message.setText("Connecting…")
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
      preferences.put("provider", chosen)
      preferences.putBoolean("codexAdapter", true)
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
      if value != null then preferences.put("provider", value)
    )
    providerCombo.setTooltip(Tooltip("Choose an AI provider · Configure models under Local AI"))
    providerCombo.getStyleClass.add("provider-select")
    providerCombo.setMaxWidth(120)
    val check = button("Local AI…", "link-button", () => localSettings(root.getScene.getWindow))
    check.disableProperty().bind(sendButton.disableProperty())
    val header = Ui.paneHeader("AI Assistant", providerCombo, Ui.iconButton("Hide assistant", "close")(toggleAi()))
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
    voiceButton.setOnAction(_ => if PlatformTools.mac then toggleVoice() else toggleWhisper())
    sendButton.setGraphic(icon("send"))
    sendButton.setText("")
    sendButton.setAccessibleText("Send")
    stopAiButton.visibleProperty().bind(stopAiButton.disableProperty().not())
    stopAiButton.managedProperty().bind(stopAiButton.visibleProperty())
    val actions = HBox(6, voiceButton, check, spacerHBox(), stopAiButton, sendButton)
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
    preferences.putBoolean("assistantHidden", !rightPanel.isVisible)
    refreshNavigation()

  private[forge] def showAi(): Unit =
    if !state.aiEnabled.get() then state.aiEnabled.set(true)
    if state.mode == PerformanceMode.Notepad then state.performance.set(PerformanceMode.Balanced.title)
    rightPanel.setVisible(true)
    rightPanel.setManaged(true)
    preferences.putBoolean("assistantHidden", false)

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
    val visible = allowed && !preferences.getBoolean("assistantHidden", false)
    rightPanel.setVisible(visible)
    rightPanel.setManaged(visible)
    if !allowed then cancelAi()

  private[forge] def buildAiPrompt(userPrompt: String): String =
    val code = if state.aiCodeAccess.get() then selectedCode.orElse(Some(editorText)) else None
    val database = if state.aiDatabaseAccess.get() && state.databaseEnabled.get() then databases.described else None
    val terminal = if state.aiTerminalAccess.get() then
      Some((terminalOutput.getText + "\n" + terminalView.text).takeRight(12000))
    else None
    val debug = if state.aiDebugAccess.get() then Some(formatDebugSnapshot()) else None
    AiContext.buildPrompt(userPrompt, AiContext.Parts(code, database, terminal, debug))

  private[forge] def sendAiPrompt(): Unit = sendPrompt(Option(aiInput.getText).getOrElse("").trim, typed = true)

  private[forge] def sendPrompt(userPrompt: String, typed: Boolean): Unit =
    if userPrompt.isEmpty then
      setStatus("Enter a prompt for AI")
      return
    if typed && (userPrompt == "/model" || userPrompt.startsWith("/model ")) then
      aiInput.clear()
      modelCommand(userPrompt.stripPrefix("/model").trim)
      return
    if activeAi.nonEmpty then
      setStatus("Wait for a response or press Stop")
      return
    val provider = state.provider.get()
    val snapshot = aiSnapshot
    providerAction(provider) match
      case None =>
        showAi()
        appendChat("error", provider + " is not set up on this computer yet.")
        offerAiSetup()
      case Some(requestModel) =>
        appendChat("user", userPrompt)
        // The answer is named after the model that was asked, whatever is chosen while it is on the way.
        val asked = modelLabel
        val originalFile = currentFile
        val originalText = currentFile.code
        val tasks = if access.mode == AccessMode.Plan then Vector.empty
        else project.toVector.flatMap(p => Proposals.tasks(p.root) ++ access.customTasks)
        val canEdit = state.aiCodeAccess.get() && codeArea.isEditable
        val fullPrompt = Proposals.instructions(access.mode, tasks, canEdit) + "\n\n" + buildAiPrompt(userPrompt)
        selectedCode = None
        if typed then aiInput.clear()
        val pending = appendChat("pending", provider + " is responding…")
        sendButton.setDisable(true)
        stopAiButton.setDisable(false)
        setStatus(provider + " · request running")
        appendLog("AI", provider + " · prompt started")
        try
          val execution = requestModel(fullPrompt)
          activeAi = Some(execution)
          execution.result.whenComplete((result, throwable) =>
            Platform.runLater(() =>
              // Stopped and followed by another one: the controls and the answer belong to that one now.
              if !activeAi.contains(execution) then
                chatMessages.getChildren.remove(pending)
                appendChat("system", "Request cancelled.")
              else
                activeAi = None
              sendButton.setDisable(false)
              stopAiButton.setDisable(true)
              chatMessages.getChildren.remove(pending)
              if throwable != null then appendChat("error", throwable.getMessage)
              else if result.cancelled then appendChat("system", "Request cancelled.")
              else if result.timedOut then appendChat("error", "120-second timeout. CLI process stopped.")
              else if result.exitCode == 0 && result.stdout.trim.nonEmpty then
                setStatus(provider + " · response received")
                val proposal = Proposals.parse(result.stdout, tasks, canEdit)
                if snapshot != aiSnapshot || access.mode == AccessMode.Plan || proposal.isEmpty then
                  appendChat("assistant", result.stdout.trim, asked)
                  if proposal.nonEmpty then appendChat("system", "No action taken.")
                else
                  proposal.get match
                    case Proposal.Run(task) =>
                      appendChat("assistant", "Requested command\n" + task.display, asked)
                      if project.exists(p => (Proposals.tasks(p.root) ++ access.customTasks).contains(task)) &&
                        access.permit(
                          task.identity,
                          task.display + "\n\nArguments\n" + task.identity.stripPrefix("Run ")
                        )
                      then
                        runs.runAi(project.get.root, task)
                        appendChat("system", "See Services for command status and output.")
                      else appendChat("system", "Command denied.")
                    case Proposal.Edit(before, after) =>
                      val start = originalText.indexOf(before)
                      if !state.aiCodeAccess.get() || originalFile != currentFile || currentFile.code != originalText ||
                        start < 0 || originalText.lastIndexOf(before) != start
                      then
                        appendChat("system", "Edit skipped. The selection changed or the match is not unique.")
                      else
                        val detail = "Edit " + currentFile.name + "\n\nBefore\n" + before + "\n\nAfter\n" + after
                        val fingerprint =
                          java.security.MessageDigest.getInstance("SHA-256").digest(detail.getBytes("UTF-8"))
                        val key = "Edit " + currentFile.name + " · " + java.util.HexFormat.of().formatHex(fingerprint)
                        if access.permit(key, detail) then
                          codeArea.replaceText(start, start + before.length, after)
                          appendChat("system", "Edited " + currentFile.name + " in memory. Review before saving.")
                        else appendChat("system", "Edit denied.")
              else
                appendChat("error", s"CLI exit ${result.exitCode}\n${result.combinedOutput}")
                if AiSetup.asksToSignIn(result.combinedOutput) then offerAiSetup()
              appendLog("AI", provider + " · request finished")
            )
          )
        catch
          case error: Exception =>
            activeAi = None
            sendButton.setDisable(false)
            stopAiButton.setDisable(true)
            chatMessages.getChildren.remove(pending)
            appendChat("error", "Unable to start CLI: " + error.getMessage)
            offerAiSetup()

  private[forge] def cancelAi(): Unit =
    activeAi.foreach(_.cancel())
    activeAi = None
    if sendButton != null then sendButton.setDisable(false)
    if stopAiButton != null then stopAiButton.setDisable(true)

  /** A button under an error that leads to where it is put right. */
  private[forge] def offerAiSetup(): Unit =
    chatMessages.getChildren.add(button("Set up AI…", "primary-button", () => openConstructor("AI Setup")))

  private[forge] def chosenAi(kind: CliKind): Option[String] =
    Option(preferences.get("ai.path." + kind.executableName, "")).filter(_.nonEmpty)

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
            preferences.put("ai.path." + kind.executableName, found.getAbsolutePath)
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
    val content = Label(UiText(text))
    content.setWrapText(true)
    content.getStyleClass.add("chat-text")
    val bubble = VBox(4, title, content)
    bubble.getStyleClass.addAll("chat-bubble", role)
    chatMessages.getChildren.add(bubble)
    Platform.runLater(() => chatScroll.setVvalue(1.0))
    bubble
