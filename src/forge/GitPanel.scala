package forge

import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.input.MouseButton
import javafx.scene.layout.*
import java.nio.file.{Files, Path}
import java.util.prefs.Preferences
import scala.util.{Failure, Success, Try}

/** Source Control side panel, the Git console tab and the branch shown in the status bar. */
final class GitPanel(ui: Ui, folder: () => Option[Path], prefs: Preferences, bridge: IdeBridge):
  import Ui.*
  val accounts = Accounts(ui, prefs, bridge)
  private var engine = Option.empty[VersionControl]
  private var state = Option.empty[RepoState]
  private var shownFolder = Option.empty[Path]
  private var remoteRepo = Option.empty[RemoteRepo]
  private var busy = false
  private var reading = 0

  /** The repository that is not read yet, and the settings of its own that would start programs. */
  private var blocked = Option.empty[(Path, Vector[String])]
  private val trust = ProjectTrust(prefs.parent.node("trust"))
  private var watchers = Vector.empty[() => Unit]
  def onChange(f: () => Unit): Unit = watchers :+= f

  def repository: Option[VersionControl] = engine
  def current: Option[RepoState] = state
  def remote: Option[RemoteRepo] = remoteRepo

  /** The last commit takes the changes in, and the message if one is written. */
  def amendNow(): Unit = withRepository(state.foreach { s =>
    if !s.hasHead then bridge.status("There is no commit to amend")
    else if s.merging || s.conflicts.nonEmpty then bridge.status("Finish the merge first")
    else if (s.branch.nonEmpty || ui.confirm(
        "Commit on a detached HEAD?",
        "No branch will hold this commit. Make a new branch to keep it.",
        "Commit"
      )) && bridge.settleEdits()
    then
      val pushed = s.upstream.nonEmpty && s.ahead == 0
      if !pushed || ui.confirm(
          "Amend a pushed commit?",
          "The server already has this commit. After amending, a normal push is refused.",
          "Amend",
          danger = true
        )
      then
        val text = message.getText.trim
        operate("Amend") { vc =>
          if !s.changes.exists(_.staged) then vc.stageAll()
          vc.amend(text)
        }(using Next(() => message.clear()))
  })
  // For the menu at the top of the screen
  private def withRepository(work: => Unit): Unit =
    if state.isEmpty then bridge.status("Open a folder with a Git repository first") else work
  def writeCommit(): Unit =
    bridge.showSide()
    withRepository(message.requestFocus())
  def fetchNow(): Unit = withRepository(fetch.fire())
  def pullNow(): Unit = withRepository(pull.fire())
  def pushNow(): Unit = withRepository(push.fire())
  def startBranch(): Unit = withRepository(newBranch())
  def pullRebaseNow(): Unit = withRepository(sync("Pull with rebase", files = true)((vc, r, b) => vc.pullRebase(r, b)))
  def stashNow(): Unit = withRepository(operate("Stash", files = true)(_.stash()))
  def unstashNow(): Unit = withRepository(operate("Unstash", files = true)(_.unstash()))
  def cherryPickNow(): Unit =
    withRepository(ui.prompt("Cherry-pick", "a commit id, or a branch for its last commit", "Cherry-pick")
      .foreach(name => operate("Cherry-pick", files = true)(_.cherryPick(name))))

  private enum Line:
    case Group(title: String, staged: Boolean)
    case File(change: Change)

  val badge: Button = Ui.button("")(bridge.showSide())
  badge.setGraphic(icon("vcs"))
  badge.setTooltip(Tooltip("Source control"))
  badge.managedProperty().bind(badge.visibleProperty())
  badge.setVisible(false)

  val side: VBox = VBox()
  VBox.setVgrow(side, Priority.ALWAYS)
  private val branch = MenuButton()
  branch.setMaxWidth(Double.MaxValue)
  branch.setMnemonicParsing(false)
  branch.setOnShowing(_ => fillBranches())
  private val fetch = Ui.button("Fetch")(sync("Fetch")((vc, r, _) => vc.fetch(r)))
  private val pull = Ui.button("Pull")(sync("Pull", files = true)((vc, r, b) => vc.pull(r, b)))
  private val push = Ui.button("Push")(sync("Push", push = true)((vc, r, b) => vc.push(r, b)))
  Seq(fetch, pull, push).foreach { b => b.setMaxWidth(Double.MaxValue); b.setMinWidth(40); grow(b) }
  private val message = TextArea()
  message.setPromptText("Write a commit message")
  message.setWrapText(true)
  message.setPrefRowCount(3)
  message.setMinHeight(66)
  private val commit = Ui.button("Commit", "primary-button")(save(false))
  private val commitPush = Ui.button("Commit & push")(save(true))
  // Commit waits for a message: the button said nothing of it and answered in the status bar (aivrelon-137).
  message.textProperty.addListener((_, _, _) => commitReady())
  commit.setMaxWidth(Double.MaxValue)
  grow(commit)
  private val changes = ListView[Line]()
  changes.getStyleClass.add("changes")
  changes.setPlaceholder(Ui.label("No changes", "muted"))
  changes.setCellFactory(_ => cell())
  changes.getSelectionModel.selectedItemProperty().addListener((_, _, l) =>
    l match
      case Line.File(c) => showDiff(c)
      case _            => ()
  )
  private val notice = Ui.label("", "small wrap danger-text")
  private val abort = Ui.button("Abort merge", "danger-button") {
    if ui.confirm(
        "Abort this merge?",
        "Files return to how they were before the merge. Conflict fixes made since then are lost.",
        "Abort merge",
        danger = true
      )
    then
      operate("Abort merge", files = true)(_.abortMerge())
  }
  private val merge = VBox(6, notice, abort)
  merge.getStyleClass.add("card")
  merge.managedProperty().bind(merge.visibleProperty())

  private val history = ListView[String]()
  history.setPlaceholder(Ui.label("No commits yet", "muted"))
  history.getSelectionModel.selectedItemProperty().addListener((_, _, row) =>
    if row != null then
      changes.getSelectionModel.clearSelection()
      val id = row.takeWhile(!_.isWhitespace)
      engine.foreach(vc => preview(id)(vc.showRevision(id)))
  )
  private val diff = DiffView()
  private val diffTitle = Ui.label("Select a change or a commit", "muted small")
  val console: VBox =
    val left = VBox(6, Ui.label("History", "field-label"), history)
    val right = VBox(6, diffTitle, diff.pane)
    VBox.setVgrow(history, Priority.ALWAYS)
    VBox.setVgrow(diff.pane, Priority.ALWAYS)
    val split = SplitPane(left, right)
    split.setDividerPositions(.36)
    VBox.setVgrow(split, Priority.ALWAYS)
    val box = VBox(split)
    box.getStyleClass.add("tool-view")
    box

  private def cell(): ListCell[Line] = new ListCell[Line]():
    setOnMouseClicked(e =>
      if e.getClickCount == 2 && e.getButton == MouseButton.PRIMARY then
        getItem match
          case Line.File(c) if c.code != "D" => engine.foreach(vc => bridge.openAt(vc.root.resolve(c.path), None))
          case _                             => ()
    )
    override def updateItem(line: Line, empty: Boolean): Unit =
      super.updateItem(line, empty)
      setText(null)
      setContextMenu(null)
      setTooltip(null)
      if empty || line == null then setGraphic(null)
      else
        line match
          case Line.Group(title, staged) =>
            val all = if staged then
              iconButton("Unstage all", "minus")(state.foreach(s => operate("Unstage all")(_.unstageAll(s.hasHead))))
            else iconButton("Stage all", "plus")(operate("Stage all")(_.stageAll()))
            all.setVisible(engine.exists(_.git))
            setGraphic(row(Ui.label(title, "group-row"), space(), all))
          case Line.File(c) =>
            val code = Ui.label(
              if c.code == "?" then "A" else c.code,
              "change-code " +
                (c.code match
                  case "?" | "A" => "added"
                  case "D" | "!" => "removed"
                  case _         => "modified")
            )
            val path = Path.of(c.path)
            // The name is what the row is for: the folder gives way first, from its start, so the folder nearest to the
            // file stays (aivrelon-137). A name longer than most of the row is still cut, and the tooltip has it all.
            val name = new Label(path.getFileName.toString):
              override protected def computeMinWidth(height: Double): Double =
                computePrefWidth(height).min((changes.getWidth - 90).max(40) * .75)
            val where = Ui.label(Option(path.getParent).fold("")(_.toString), "muted tiny")
            where.setMinWidth(0)
            where.setTextOverrun(OverrunStyle.LEADING_ELLIPSIS)
            val flip = if c.staged then iconButton("Unstage", "minus")(flipStage(c))
            else iconButton("Stage", "plus")(flipStage(c))
            val line = row(code, name, grow(where), flip)
            where.setMaxWidth(Double.MaxValue)
            line.prefWidthProperty().bind(changes.widthProperty().subtract(26))
            line.setMinWidth(0)
            setGraphic(line)
            setTooltip(Tooltip(c.path +
              (c.code match
                case "?" => " · new file"
                case "!" => " · conflict"
                case "D" => " · deleted"
                case "A" => " · added"
                case _   => " · modified")))
            val menu = ContextMenu(
              item(if c.staged then "Unstage" else if c.code == "!" then "Mark as resolved" else "Stage")(flipStage(c)),
              item("Open file", c.code == "D")(engine.foreach(vc => bridge.openAt(vc.root.resolve(c.path), None))),
              item("Resolve conflicts…", c.code != "!")(resolve(c)),
              SeparatorMenuItem(),
              item("Discard edits…", c.staged || c.code == "?" || c.code == "!")(
                if ui.confirm(
                    "Discard edits in " + path.getFileName + "?",
                    "The file returns to its last staged or committed version. This cannot be undone.",
                    "Discard",
                    danger = true
                  )
                then
                  operate("Discard edits", files = true)(_.discard(c))
              )
            )
            setContextMenu(menu)

  /** Git → Resolve Conflicts: the first file that waits for a decision. */
  def resolveNow(): Unit = withRepository(state.flatMap(_.conflicts.headOption) match
    case Some(change) => resolve(change)
    case None         => bridge.status("No conflicts to resolve"))

  private def resolve(change: Change): Unit = engine.filter(_ => !busy && bridge.settleEdits()).foreach { vc =>
    val path = vc.root.resolve(change.path)
    val read = scala.util.Try {
      require(Files.size(path) <= 1024 * 1024, "File exceeds 1 MiB")
      Files.readString(path)
    }
    read match
      case Failure(error)    => ui.error("Cannot read " + change.path, InBackground.message(error))
      case Success(original) =>
        Conflicts.read(original.replace("\r\n", "\n")) match
          case None => ui.error(
              "No conflict marks in " + change.path,
              "Mend the file in the editor, then choose Mark as resolved."
            )
          case Some(parts) => ConflictWindow.open(
              ui,
              change.path,
              parts,
              result =>
                operate("Resolve " + change.path, files = true) { vc =>
                  require(Files.readString(path) == original, "The file changed meanwhile. Open the window again")
                  LocalHistory.usual.keepLater(path, original)
                  Files.writeString(path, if original.contains("\r\n") then result.replace("\n", "\r\n") else result)
                  vc.stage(change, state.exists(_.hasHead))
                }
            )
  }

  private def flipStage(c: Change): Unit =
    state.foreach(s => operate(if c.staged then "Unstage" else "Stage")(_.stage(c, s.hasHead)))

  private def preview(title: String)(load: => String): Unit =
    diffTitle.setText(title)
    bridge.reveal("git")
    InBackground(load) {
      case Success(text) if diffTitle.getText == title => diff.show(if text.isBlank then "No text changes" else text)
      case Failure(e) if diffTitle.getText == title    => diff.show(InBackground.message(e), false)
      case _                                           => ()
    }
  private def showDiff(c: Change): Unit = engine.foreach { vc =>
    history.getSelectionModel.clearSelection()
    // The rules of the architecture mark what the change breaks, above its lines.
    val now = scala.util.Try(Files.readString(vc.root.resolve(c.path))).toOption
    preview(c.path + (if c.staged then " · staged" else ""))(Firewall.marked(Firewall.marks(
      vc.root,
      Map(c.path -> now)
    )) + vc.diff(c))
  }

  /** Runs one Git command at a time. With files = true open editors are saved first and reloaded after. */
  private[forge] def operate(title: String, files: Boolean = false)(work: VersionControl => Unit)(using
    next: Next = Next(() => ())
  ): Unit =
    engine.filter(_ => !busy).foreach { vc =>
      if !files || bridge.settleEdits() then
        working(true)
        if files then bridge.lockEditor(true)
        bridge.status(title + "…")
        InBackground(work(vc)) { outcome =>
          working(false)
          if files then
            bridge.lockEditor(false)
            bridge.reloadFiles()
          outcome match
            case Success(_) =>
              bridge.status(title + " · done")
              next.run()
            case Failure(e) =>
              bridge.status(title + " · failed")
              ui.error(title + " did not finish", InBackground.message(e))
          refresh()
        }
    }
  final case class Next(run: () => Unit)

  private def working(on: Boolean): Unit =
    busy = on
    // What was being read before the operation began is old news.
    if on then reading += 1
    side.setDisable(on)

  private def sync(
    title: String,
    files: Boolean = false,
    push: Boolean = false
  )(work: (VersionControl, String, String) => Unit): Unit = state.foreach { s =>
    s.remote match
      case None => if engine.exists(_.git) then connectRemote() else bridge.status("No remote is configured")
      case Some(_) if s.branch.isEmpty => ui.error("No branch is checked out", "Create or switch to a branch first.")
      // A branch started from origin/main follows main, but what is pushed goes under its own name.
      case Some(r) => operate(title, files)(vc => work(vc, r, if push then s.branch else remoteBranch(s, r)))
  }
  private def remoteBranch(s: RepoState, r: String): String =
    if engine.exists(!_.git) then s.branch
    else s.upstream.map(_.stripPrefix(r + "/")).filter(_ => s.remotes.contains(r)).getOrElse(s.branch)

  private def save(andPush: Boolean): Unit = state.foreach { s =>
    val text = message.getText.trim
    if text.isEmpty then
      bridge.status("Write a commit message first")
      message.requestFocus()
    else if s.conflicts.nonEmpty then
      ui.error(
        "Resolve conflicts first",
        "Fix the marked files, save them and choose Mark as resolved:\n" + s.conflicts.map(_.path).mkString("\n")
      )
    else if s.changes.isEmpty && !s.merging then bridge.status("Nothing to commit")
    else if (s.branch.nonEmpty || ui.confirm(
        "Commit on a detached HEAD?",
        "No branch will hold this commit. Make a new branch to keep it.",
        "Commit"
      )) && bridge.settleEdits()
    then
      val all = !s.changes.exists(_.staged) && !s.merging
      val pushTo = Option.when(andPush)(s.remote).flatten
      operate("Commit") { vc =>
        if all then vc.stageAll()
        vc.commit(text)
      }(using
        Next(() =>
          message.clear()
          if andPush then
            if pushTo.isEmpty then connectRemote() else sync("Push", push = true)((vc, r, b) => vc.push(r, b))
        )
      )
  }

  private def fillBranches(): Unit = state.foreach { s =>
    val items = branch.getItems
    items.clear()
    items.add(item("New branch…")(newBranch()))
    items.add(SeparatorMenuItem())
    s.local.foreach(b =>
      items.add(item((if b == s.branch then "✓  " else "     ") + b)(
        if b != s.branch then operate("Switch to " + b, files = true)(_.switchTo(b))
      ))
    )
    if engine.exists(_.git) then
      val fresh = s.tracking.filterNot(t => s.local.contains(t.split("/", 2).last))
      def sub(title: String, names: Vector[String])(act: String => Unit): Unit =
        val m = Menu(title)
        names.foreach(n => m.getItems.add(item(n)(act(n))))
        m.setDisable(names.isEmpty)
        items.add(m)
      items.add(SeparatorMenuItem())
      sub("Check out remote branch", fresh)(b => operate("Check out " + b, files = true)(_.switchTo(b, true)))
      sub("Merge into " + s.branch, (s.local.filterNot(_ == s.branch) ++ s.tracking))(b =>
        operate("Merge " + b, files = true)(_.integrate(b))
      )
      sub("Delete branch", s.local.filterNot(_ == s.branch))(b =>
        if ui.confirm(
            "Delete branch " + b + "?",
            "Git refuses if the branch has commits that are not merged. The branch on the server stays.",
            "Delete",
            danger = true
          )
        then
          operate("Delete " + b)(_.deleteBranch(b))
      )
  }
  private def newBranch(): Unit =
    ui.prompt("New branch", "feature/name", "Create").foreach(n => operate("Create branch " + n)(_.create(n)))

  private def connectRemote(): Unit =
    val add = ButtonType("Use existing address", ButtonBar.ButtonData.OTHER)
    val publish = ButtonType("Publish new repository", ButtonBar.ButtonData.OK_DONE)
    ui.choose(
      "This repository has no server yet",
      "Create a new repository on GitHub, GitLab or Bitbucket, or enter the address of an empty one you already have.",
      Vector(ButtonType.CANCEL, add, publish)
    ) match
      case b if b == add =>
        ui.prompt("Connect a remote", "https://github.com/owner/repo.git", "Connect").foreach(url =>
          operate("Connect remote")(_.connect("origin", url))
        )
      case b if b == publish => publishRepo()
      case _                 => ()

  private def publishRepo(): Unit = engine.foreach { vc =>
    val service = ComboBox[String](FXCollections.observableArrayList(HostKind.values.map(_.title)*))
    service.setValue(HostKind.GitHub.title)
    service.setMaxWidth(Double.MaxValue)
    val name = TextField(vc.root.getFileName.toString.replaceAll("[^A-Za-z0-9._-]+", "-"))
    val hidden = CheckBox("Private repository")
    hidden.setSelected(true)
    val note = Ui.label("For Bitbucket enter workspace/repository.", "muted small wrap")
    val ok = ButtonType("Publish", ButtonBar.ButtonData.OK_DONE)
    val d = ui.dialog(
      "Publish",
      "Publish repository",
      VBox(12, Ui.field("Service", service), Ui.field("Name", name), hidden, note),
      440,
      null,
      ButtonType.CANCEL,
      ok
    )
    if d.showAndWait().orElse(ButtonType.CANCEL) == ok then
      val kind = HostKind.values.find(_.title == service.getValue).get
      val secret = hidden.isSelected
      accounts.connect(kind.domain)(s =>
        operate("Publish to " + kind.title) { vc =>
          val made = s.api.createRepo(name.getText.trim, secret)
          vc.connect("origin", made.address)
          val now = vc.snapshot()
          if now.hasHead then vc.push("origin", now.branch)
        }
      )
  }

  def cloneDialog(): Unit =
    val url = TextField()
    url.setPromptText("https://... · git@... · owner/repo")
    val list = ListView[String]()
    list.getStyleClass.add("framed")
    list.setPlaceholder(Ui.label("Load your repositories or paste an address", "muted small"))
    var found = Vector.empty[HostedRepo]
    list.getSelectionModel.selectedItemProperty().addListener((_, _, v) =>
      found.find(_.path == v).foreach(r => url.setText(r.address))
    )
    VBox.setVgrow(list, Priority.ALWAYS)
    val error = Ui.label("", "danger-text small wrap")
    error.managedProperty().bind(error.textProperty().isNotEmpty)
    val load = MenuButton("My repositories")
    HostKind.values.foreach(k =>
      load.getItems.add(item(k.title)(accounts.connect(k.domain) { s =>
        load.setDisable(true)
        InBackground(s.api.repos()) { r =>
          load.setDisable(false)
          r match
            case Success(rows) =>
              found = rows
              list.getItems.setAll(rows.map(_.path)*)
            case Failure(e) => error.setText(InBackground.message(e))
        }
      }))
    )
    val parent = TextField(prefs.get("cloneFolder", sys.props("user.home")))
    val browse = Ui.button("Browse...")(bridge.chooseFolder("Clone into").foreach(p => parent.setText(p.toString)))
    var stage: javafx.stage.Stage = null
    lazy val go: Button = Ui.button("Clone", "primary-button") {
      error.setText("")
      Try {
        val source = VersionControl.source(url.getText)
        val dir = Path.of(parent.getText.trim)
        require(Files.isDirectory(dir), "Choose an existing folder")
        (source, dir, source.stripSuffix("/").stripSuffix(".git").split("[/:]").last)
      } match
        case Failure(e)                   => error.setText(InBackground.message(e))
        case Success((source, dir, name)) =>
          go.setDisable(true)
          go.setText("Cloning...")
          InBackground(VersionControl(dir, Vcs.Git).cloneInto(source, name)) {
            case Success(path) =>
              prefs.put("cloneFolder", dir.toString)
              stage.close()
              bridge.openFolder(path)
            case Failure(e) =>
              go.setDisable(false)
              go.setText("Clone")
              error.setText(InBackground.message(e))
          }
    }
    val body = VBox(
      12,
      Ui.label("Clone repository", "window-title"),
      Ui.field("Address", row(grow(url), load)),
      list,
      Ui.field("Into folder", row(grow(parent), browse)),
      error,
      row(space(), Ui.button("Cancel")(stage.close()), go)
    )
    stage = ui.window("Clone", body, 580, 500)
    stage.show()

  private def moreMenu(): MenuButton =
    val m = MenuButton()
    m.setGraphic(icon("more"))
    m.getStyleClass.add("icon-button")
    m.setAccessibleText("More source control actions")
    m.setTooltip(Tooltip("More actions"))
    m.setOnShowing(_ =>
      m.getItems.clear()
      remoteRepo.foreach { r =>
        val title = accounts.kind(r.host).fold(r.host)(_.title)
        m.getItems.addAll(
          item("Pull requests")(bridge.reveal("pulls")),
          item("Open on " + title)(bridge.browse(r.web)),
          SeparatorMenuItem()
        )
      }
      if state.exists(_.remotes.isEmpty) && engine.exists(_.git) then
        m.getItems.add(item("Connect a server…")(connectRemote()))
      m.getItems.add(item("Clone repository…")(cloneDialog()))
      m.getItems.add(SeparatorMenuItem())
      val hosts = (HostKind.values.map(_.domain).toVector ++ remoteRepo.map(_.host)).distinct
      val account = Menu("Account")
      hosts.foreach { h =>
        accounts.session(h) match
          case Some(s) => account.getItems.add(item(s"Sign out of $h (${s.login})")(accounts.signOut(h)))
          case None    => account.getItems.add(item("Sign in to " + h + "…")(accounts.signIn(h)(_ => refresh())))
      }
      account.getItems.add(item("Other server…")(accounts.signIn("")(_ => ())))
      m.getItems.add(account)
    )
    m.getItems.add(item("Clone repository…")(cloneDialog()))
    m

  private def layout(): Unit =
    val header = paneHeader("Source control", iconButton("Refresh", "refresh")(refresh()), moreMenu())
    val body: VBox =
      if folder().isEmpty then
        VBox(
          Ui.label("Open a project folder to use version control, or clone a repository.", "soft wrap"),
          Ui.button(
            "Open folder…",
            "primary-button"
          )(bridge.chooseFolder("Open project folder").foreach(bridge.openFolder)),
          Ui.button("Clone repository…")(cloneDialog())
        )
      else if blocked.nonEmpty then
        val (root, own) = blocked.get
        VBox(
          Ui.label(
            "The settings of this repository start programs on this computer: " + own.mkString(", ") +
              ". Source control waits until you trust it. Do so only if you know where the folder comes from.",
            "soft wrap"
          ),
          Ui.button("Trust this repository")({ trust.set(root, true); refresh() })
        )
      else if engine.isEmpty then
        VBox(
          Ui.label("This folder is not under version control yet.", "soft wrap"),
          Ui.button("Create Git repository", "primary-button")(folder().foreach { dir =>
            InBackground(VersionControl(dir, Vcs.Git).init()) {
              case Success(_) => refresh()
              case Failure(e) => ui.error("Cannot create a repository", InBackground.message(e))
            }
          }),
          Ui.button("Clone repository…")(cloneDialog())
        )
      else
        VBox.setVgrow(changes, Priority.ALWAYS)
        val syncRow = row(fetch, pull, push)
        syncRow.setSpacing(6)
        val commitRow = row(commit, commitPush)
        commitRow.setSpacing(6)
        VBox(branch, syncRow, merge, message, commitRow, changes)
    body.getStyleClass.add("side-view")
    VBox.setVgrow(body, Priority.ALWAYS)
    side.getChildren.setAll(header, body)

  private def commitReady(): Unit = state.foreach { s =>
    commit.setDisable(s.changes.isEmpty && !s.merging || message.getText.trim.isEmpty)
    commitPush.setDisable(commit.isDisable)
  }

  private def show(): Unit =
    val s = state
    badge.setVisible(s.nonEmpty)
    s.foreach { s =>
      val name = if s.branch.isEmpty then "Detached HEAD" else s.branch
      val arrows = (if s.ahead > 0 then " ↑" + s.ahead else "") + (if s.behind > 0 then " ↓" + s.behind else "")
      badge.setText(name + arrows)
      branch.setText(name)
      branch.setGraphic(icon("vcs"))
      pull.setText(if s.behind > 0 then "Pull " + s.behind else "Pull")
      push.setText(if s.ahead > 0 then "Push " + s.ahead else "Push")
      commit.setText(if s.changes.nonEmpty && !s.changes.exists(_.staged) && !s.merging then "Commit all" else "Commit")
      commitReady()
      merge.setVisible(s.merging)
      notice.setText(if s.conflicts.nonEmpty then
        s"Merge paused: ${s.conflicts.size} files conflict. Fix and save them, mark each as resolved, then commit."
      else "Conflicts resolved. Commit to finish the merge.")
      val (staged, loose) = s.changes.partition(_.staged)
      def group(title: String, rows: Vector[Change], flag: Boolean) =
        if rows.isEmpty then Vector.empty else Line.Group(title + "  " + rows.size, flag) +: rows.map(Line.File(_))
      val selected = changes.getSelectionModel.getSelectedItem
      val lines = group("Staged", staged, true) ++ group("Changes", loose, false)
      if lines != changes.getItems.toArray.toVector then
        changes.getItems.setAll(lines*)
        if selected != null && lines.contains(selected) then changes.getSelectionModel.select(selected)
      if s.history != history.getItems.toArray.toVector then history.getItems.setAll(s.history*)
    }
    if s.isEmpty then
      changes.getItems.clear()
      history.getItems.clear()
      diff.show("", false)
      diffTitle.setText("Select a change or a commit")

  private var inFlight = Option.empty[java.nio.file.Path]
  private var again = false
  def refresh(): Unit =
    val dir = folder()
    if shownFolder != dir then
      shownFolder = dir
      engine = None
      state = None
      remoteRepo = None
      blocked = None
      message.clear()
      layout()
      show()
      watchers.foreach(_())
    if busy then ()
    // Saving and coming back to the window ask often; one reading runs at a time, and once more after it when asked meanwhile.
    else if dir.nonEmpty && dir == inFlight then again = true
    else
      dir.foreach { d =>
        inFlight = dir
        reading += 1
        val mine = reading
        InBackground {
          VersionControl.locate(d).map { (root, kind) =>
            val own = if trust.trusted(root) then Vector.empty else VersionControl.ownPrograms(root, kind)
            if own.nonEmpty then Left(root -> own)
            else
              val vc = VersionControl(root, kind)
              val s = vc.snapshot()
              Right((
                vc,
                s,
                s.remote.filter(_ => vc.git).flatMap(r => Try(vc.remoteUrl(r)).toOption).flatMap(RemoteRepo.parse)
              ))
          }
        } { outcome =>
          if mine == reading then
            inFlight = None
            if again then
              again = false
              javafx.application.Platform.runLater(() => refresh())
          if mine == reading && folder().contains(d) then
            val had = engine.map(_.root)
            val before = (remoteRepo, state.map(_.branch))
            val held = blocked
            blocked = outcome match
              case Success(Some(Left(found))) => Some(found)
              case _                          => None
            outcome match
              case Success(Some(Right((vc, s, r)))) =>
                engine = Some(vc)
                state = Some(s)
                remoteRepo = r
              case Success(_) =>
                engine = None
                state = None
                remoteRepo = None
              case Failure(e) =>
                bridge.status("Source control · " + InBackground.message(e).linesIterator.nextOption().getOrElse(""))
            if had != engine.map(_.root) || held != blocked then layout()
            show()
            if before != (remoteRepo, state.map(_.branch)) then watchers.foreach(_())
        }
      }
  layout()
