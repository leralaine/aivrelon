package forge

import javafx.collections.FXCollections
import javafx.scene.control.*
import javafx.scene.layout.*
import java.nio.file.Path
import java.util.prefs.Preferences
import scala.collection.mutable
import scala.util.{Failure, Success, Try}

/** What the Git and review panels need from the IDE window. */
trait IdeBridge:
  def status(text: String): Unit
  def browse(url: String): Unit
  def chooseFolder(title: String): Option[Path]
  def openFolder(path: Path): Unit

  /** Offers to save open edits. False means the user cancelled. */
  def settleEdits(): Boolean

  /** Blocks typing while Git rewrites files on disk. */
  def lockEditor(locked: Boolean): Unit
  def reloadFiles(): Unit
  def reveal(tab: String): Unit
  def showSide(): Unit
  def openAt(file: Path, line: Option[Int]): Boolean

  /** Text of the open file, including unsaved edits. */
  def buffer(file: Path): Option[String]
  def replace(file: Path, before: String, after: String): Either[String, Unit]
  def codeAllowed: Boolean
  def askAi(title: String, prompt: String)(done: String => Unit): Unit

case class Session(kind: HostKind, host: String, login: String, api: CodeHost, token: String)

final class Accounts(ui: Ui, store: Preferences, bridge: IdeBridge):
  private val sessions = mutable.Map.empty[String, Session]
  def session(host: String): Option[Session] = sessions.get(host)
  def kind(host: String): Option[HostKind] =
    RemoteRepo.kind(host).orElse(Try(HostKind.valueOf(store.get("kind." + host, ""))).toOption)

  private def open(kind: HostKind, host: String, token: String): Session =
    val api = CodeHost(kind, host, CodeHost.http(token))
    Session(kind, host, api.login(), api, token)

  /** Uses the login Git already has for this host, or asks for a token. */
  def connect(host: String, ask: Boolean = true)(ready: Session => Unit): Unit = sessions.get(host) match
    case Some(s)                    => ready(s)
    case None if kind(host).isEmpty => if ask then signIn(host)(ready)
    case None                       =>
      bridge.status("Checking sign-in for " + host + "…")
      val service = kind(host).get
      InBackground(VersionControl.savedLogin(host).map((_, token) => open(service, host, token))) {
        case Success(Some(s)) =>
          sessions(host) = s
          bridge.status(service.title + " · signed in as " + s.login)
          ready(s)
        case Failure(e) if !e.isInstanceOf[HostError] => bridge.status(InBackground.message(e))
        case _                                        =>
          bridge.status("Sign in to " + host)
          if ask then signIn(host)(ready)
      }

  def signIn(initial: String)(ready: Session => Unit): Unit =
    val service = ComboBox[HostKind](FXCollections.observableArrayList(HostKind.values*))
    service.setMaxWidth(Double.MaxValue)
    service.setValue(kind(initial).getOrElse(HostKind.GitLab))
    val server = TextField(if initial.isEmpty then service.getValue.domain else initial)
    val token = PasswordField()
    token.setPromptText("Paste the token here")
    val hint = Ui.label(service.getValue.tokenHint, "muted small wrap")
    val error = Ui.label("", "danger-text small wrap")
    error.managedProperty().bind(error.textProperty().isNotEmpty)
    def sync(): Unit =
      hint.setText(service.getValue.tokenHint)
      server.setDisable(service.getValue == HostKind.Bitbucket)
    service.setOnAction(_ =>
      if initial.isEmpty || service.getValue == HostKind.Bitbucket || HostKind.values.exists(_.domain == server.getText)
      then server.setText(service.getValue.domain)
      sync()
    )
    sync()
    // Without a place of its own Git forgets the token at once, and on Linux it has none by default.
    val keyHint = Ui.label("", "muted small wrap")
    keyHint.managedProperty().bind(keyHint.textProperty().isNotEmpty)
    if PlatformTools.linux then
      InBackground(Try(VersionControl(
        Path.of(sys.props("user.home")),
        Vcs.Git
      ).execute(Vector("config", "--get", "credential.helper"), "", 10)).getOrElse(""))(result =>
        if result.toOption.forall(_.trim.isEmpty) then
          keyHint.setText(
            "Git has no place for the token yet. Run once: git config --global credential.helper /usr/lib/git-core/git-credential-libsecret"
          )
      )
    var stage: javafx.stage.Stage = null
    val create = Ui.button(
      "Create a token in the browser…",
      "link-button"
    )(bridge.browse(service.getValue.tokenPage(server.getText.trim)))
    lazy val enter: Button = Ui.button("Sign in", "primary-button") {
      val host = server.getText.trim.toLowerCase.stripPrefix("https://").stripSuffix("/")
      val service1 = service.getValue
      val secret = token.getText.trim
      if !host.matches("[a-z0-9.-]+(:[0-9]+)?") then error.setText("Enter a server name such as gitlab.com")
      else if secret.isEmpty then error.setText("Paste a token first")
      else
        enter.setDisable(true)
        error.setText("")
        InBackground {
          val s = open(service1, host, secret)
          val stored = Try(VersionControl.saveLogin(host, service1.gitUser(s.login), secret)).isSuccess &&
            VersionControl.savedLogin(host).exists(_._2 == secret)
          (s, stored)
        } {
          case Success((s, stored)) =>
            sessions(host) = s
            store.put("kind." + host, service1.productPrefix)
            stage.close()
            bridge.status(service1.title + " · signed in as " + s.login +
              (if stored then "" else " until aivrelon closes. Git has no credential store set up."))
            ready(s)
          case Failure(e) =>
            enter.setDisable(false)
            error.setText(InBackground.message(e))
        }
    }
    enter.setDefaultButton(true)
    val gap = Region()
    VBox.setVgrow(gap, Priority.ALWAYS)
    val content = VBox(
      12,
      Ui.label("Sign in", "window-title"),
      Ui.field("Service", service),
      Ui.field("Server", server),
      Ui.field("Access token", token),
      hint,
      Ui.row(create),
      Ui.label(
        "The token is saved by Git's credential helper (the macOS keychain on a Mac) and replaces the login Git had for this server. Fetch and push over HTTPS use it too.",
        "muted small wrap"
      ),
      error,
      keyHint,
      gap,
      Ui.row(Ui.space(), Ui.button("Cancel")(stage.close()), enter)
    )
    stage = ui.window("Sign in", content, 500, 500)
    stage.show()
    token.requestFocus()

  def signOut(host: String): Unit = sessions.get(host).foreach { s =>
    if ui.confirm(
        "Sign out of " + host + "?",
        "This removes the login for " + host +
          " from Git's credential store. Other tools that use Git's login will need to sign in again.",
        "Sign out",
        danger = true
      )
    then
      sessions.remove(host)
      InBackground(VersionControl.savedLogin(host).filter(_._2 == s.token).foreach((u, t) =>
        VersionControl.forgetLogin(host, u, t)
      )) {
        case Success(_) => bridge.status("Signed out of " + host)
        case Failure(e) => bridge.status(InBackground.message(e))
      }
  }
