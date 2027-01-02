package forge

import com.google.gson.{JsonArray, JsonObject, JsonParser}
import java.nio.file.{Files, Path}
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** What a run of a task may do (aivrelon-178, F2 of the roadmap): the folder it may write in, the commands it runs,
  * whether it may reach the network, and the environment variables it gets. The scope is declared before the first run
  * of a task and kept with it; aivrelon enforces it through the system's sandbox where there is one (`sandbox-exec` on
  * macOS, `bwrap` on Linux) and says so before the run where there is none. The environment is always cut to the
  * declared names, with or without a sandbox, so a token of the person does not reach the code of the task.
  */
object RunScope:
  /** What is asked for apart, even inside an accepted scope. */
  enum Ask(val key: String, val title: String):
    case Install extends Ask("install", "installing dependencies")
    case Outside extends Ask("outside", "touching outside services")
    case Publish extends Ask("publish", "publishing")
  object Ask:
    def named(key: String): Option[Ask] = values.find(_.key == key.trim.toLowerCase)

  /** `folder` is where the run starts and may write; `writable` are more folders it may write in (tool caches, say).
    * `commands` are the declared commands, empty when the run is the tests aivrelon finds by itself.
    */
  case class Scope(
    folder: Path,
    commands: Vector[Vector[String]] = Vector.empty,
    network: Boolean = false,
    environment: Vector[String] = usualEnvironment,
    writable: Vector[Path] = Vector.empty
  ):
    /** The same scope for another folder: the working copy of a task is known only when it is made. Writable folders
      * inside the old folder move with it.
      */
    def in(other: Path): Scope = copy(
      folder = other,
      writable = writable.map(path => if path.startsWith(folder) then other.resolve(folder.relativize(path)) else path)
    )

    /** The same scope but for its folder and commands: what the person accepted. */
    def sameRights(other: Scope): Boolean =
      network == other.network && environment == other.environment &&
        writable.map(path => if path.startsWith(folder) then folder.relativize(path).toString else path.toString) ==
        other.writable.map(path =>
          if path.startsWith(other.folder) then other.folder.relativize(path).toString else path.toString
        )

  /** The variables a build needs to find its tools. Everything else, tokens and keys among them, stays out. */
  val usualEnvironment: Vector[String] = Vector(
    "PATH",
    "HOME",
    "USER",
    "LOGNAME",
    "SHELL",
    "LANG",
    "LC_*",
    "TERM",
    "TMPDIR",
    "TMP",
    "TEMP",
    "TZ",
    "DISPLAY",
    "WAYLAND_DISPLAY",
    "XDG_RUNTIME_DIR",
    "XDG_CACHE_HOME",
    "XDG_CONFIG_HOME",
    "XDG_DATA_HOME",
    "JAVA_HOME",
    "JAVA_TOOL_OPTIONS",
    "GRADLE_USER_HOME",
    "MAVEN_OPTS",
    "M2_HOME",
    "COURSIER_CACHE",
    "SCALA_CLI_HOME",
    "ANDROID_HOME",
    "ANDROID_SDK_ROOT",
    "NODE_OPTIONS",
    "NVM_DIR",
    "PYTHONPATH",
    "VIRTUAL_ENV",
    "CONDA_PREFIX",
    "GOPATH",
    "GOROOT",
    "GOCACHE",
    "CARGO_HOME",
    "RUSTUP_HOME",
    "DOTNET_ROOT",
    "NO_COLOR",
    "FORCE_COLOR",
    "SYSTEMROOT",
    "WINDIR",
    "COMSPEC",
    "PATHEXT",
    "APPDATA",
    "LOCALAPPDATA",
    "USERPROFILE",
    "PROGRAMDATA",
    "PROGRAMFILES",
    "PROGRAMFILES(X86)",
    "SYSTEMDRIVE"
  )

  /** The system's way to hold a run inside its scope, or why there is none. */
  enum Sandbox(val title: String):
    case Mac(program: Path) extends Sandbox("the macOS sandbox (sandbox-exec)")
    case Bubblewrap(program: Path) extends Sandbox("a namespace sandbox (bubblewrap)")
    case Missing(reason: String) extends Sandbox("no sandbox")
    def available: Boolean = this match
      case Missing(_) => false
      case _          => true

  /** Finds the sandbox of this system once; `probe` tries a run in it, since `bwrap` may be installed and still not
    * allowed to make namespaces.
    */
  def sandbox(
    os: String = sys.props.getOrElse("os.name", ""),
    find: String => Option[Path] = found,
    probe: Seq[String] => Boolean = works
  ): Sandbox =
    val name = os.toLowerCase
    if name.contains("mac") || name.contains("darwin") then
      find("sandbox-exec").fold(Sandbox.Missing("sandbox-exec was not found on this Mac"))(program =>
        if probe(Seq(program.toString, "-p", "(version 1)(allow default)", "/usr/bin/true")) then Sandbox.Mac(program)
        else Sandbox.Missing("sandbox-exec cannot start here (aivrelon may itself run in a sandbox)")
      )
    else if name.contains("windows") then Sandbox.Missing("Windows has no sandbox that aivrelon can use")
    else
      find("bwrap").fold(Sandbox.Missing("bubblewrap (bwrap) is not installed"))(program =>
        if probe(Seq(program.toString, "--ro-bind", "/", "/", "--dev", "/dev", "true")) then Sandbox.Bubblewrap(program)
        else Sandbox.Missing("bubblewrap is installed but may not make namespaces on this system")
      )

  private lazy val here = sandbox()

  /** The sandbox of this system, looked for once. */
  def current: Sandbox = here

  private def found(program: String): Option[Path] =
    (Vector("/usr/bin", "/bin", "/usr/local/bin", "/opt/homebrew/bin") ++
      sys.env.getOrElse("PATH", "").split(java.io.File.pathSeparator).toVector).distinct.map(Path.of(_, program))
      .find(Files.isExecutable)

  private def works(command: Seq[String]): Boolean = Try {
    val process = Processes.builder(command*).redirectErrorStream(true)
      .redirectOutput(ProcessBuilder.Redirect.DISCARD).start()
    if !process.waitFor(10, java.util.concurrent.TimeUnit.SECONDS) then
      Processes.end(process, 0)
      false
    else process.exitValue == 0
  }.getOrElse(false)

  /** Folders every run may write in: the system's temporary folders and the devices. */
  def temporary: Vector[Path] =
    (Vector(sys.props.getOrElse("java.io.tmpdir", "/tmp"), "/tmp", "/private/tmp", "/var/tmp", "/dev/shm") ++
      sys.env.get("TMPDIR").toVector).map(Path.of(_))

  /** A path as the system sees it: links resolved, as the macOS sandbox compares real paths. */
  private def real(path: Path): Option[Path] =
    Try(path.toAbsolutePath.normalize.toRealPath()).toOption.orElse(
      Option.when(!Files.exists(path))(path.toAbsolutePath.normalize)
    )

  /** Where the run may write, as real paths, without repeats. */
  def writes(scope: Scope): Vector[Path] = (Vector(scope.folder) ++ scope.writable ++ temporary).flatMap(real).distinct

  private def quoted(text: String): String = "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

  /** The profile of `sandbox-exec`: everything is allowed but writing outside the scope and, without `network`, the
    * network beyond this computer (a build server on a local socket still answers).
    */
  def profile(scope: Scope): String =
    val places = writes(scope).filter(Files.exists(_)).map(path => s"(subpath ${quoted(path.toString)})")
    val lines = Vector(
      "(version 1)",
      "(allow default)",
      "(deny file-write*)",
      ("(allow file-write* (subpath \"/dev\")" +: places :+ ")").mkString(" ")
    ) ++
      (if scope.network then Vector.empty
       else
         Vector(
           "(deny network*)",
           "(allow network* (remote unix-socket) (local ip \"localhost:*\") (remote ip \"localhost:*\"))"
         ))
    lines.mkString("\n")

  /** The command to start: the same words inside the sandbox, or unchanged without one. */
  def wrap(scope: Scope, sandbox: Sandbox, command: Seq[String]): Seq[String] = sandbox match
    case Sandbox.Mac(program)        => Seq(program.toString, "-p", profile(scope)) ++ command
    case Sandbox.Bubblewrap(program) =>
      val binds =
        writes(scope).filter(Files.isDirectory(_)).flatMap(path => Seq("--bind", path.toString, path.toString))
      Seq(program.toString, "--ro-bind", "/", "/", "--dev", "/dev", "--proc", "/proc") ++ binds ++
        (if scope.network then Seq.empty else Seq("--unshare-net")) ++
        // No --chdir: bubblewrap keeps the folder the builder starts in, which every bound path still has.
        Seq("--die-with-parent", "--") ++ command
    case Sandbox.Missing(_) => command

  private def allowed(scope: Scope, name: String): Boolean =
    val upper = name.toUpperCase
    scope.environment.exists(declared =>
      val wanted = declared.toUpperCase
      if wanted.endsWith("*") then upper.startsWith(wanted.dropRight(1)) else upper == wanted
    )

  /** The variables the run gets: only the declared ones. */
  def environment(scope: Scope, from: Map[String, String]): Map[String, String] =
    from.filter((name, _) => allowed(scope, name))

  /** The names that are left out, for the words before the run. */
  def leftOut(scope: Scope, from: Map[String, String]): Vector[String] =
    from.keys.filterNot(allowed(scope, _)).toVector.sorted

  /** Makes the declared writable folders that are not there yet: inside the sandbox the run could not make them, and a
    * profile names only folders that exist.
    */
  def prepare(scope: Scope, sandbox: Sandbox): Unit = if sandbox.available then
    scope.writable.foreach(path =>
      Problems.ignore("A writable folder that cannot be made stays closed to the run")(Files.createDirectories(path))
    )

  /** A builder that starts `command` inside the scope: in its folder, in the sandbox, with the declared variables. */
  def builder(scope: Scope, sandbox: Sandbox, command: Seq[String]): ProcessBuilder =
    prepare(scope, sandbox)
    // Found as `ToolRun` finds programs: a desktop start of aivrelon has a short PATH, the tool folders it knows do not.
    val program = PlatformTools.program(PlatformTools.inside(scope.folder, command.head)).getOrElse(command.head)
    val made = Processes.builder(wrap(scope, sandbox, program +: command.tail), scope.folder)
    PlatformTools.putPath(made.environment(), PlatformTools.search.mkString(java.io.File.pathSeparator))
    val kept = environment(scope, made.environment().asScala.toMap)
    made.environment().clear()
    made.environment().putAll(kept.asJava)
    made

  /** Cuts a builder made elsewhere (by `ToolRun`) down to the scope: its words go into the sandbox and its variables to
    * the declared ones, with those the caller set on purpose kept.
    */
  def hold(builder: ProcessBuilder, scope: Scope, sandbox: Sandbox, own: Set[String]): ProcessBuilder =
    prepare(scope, sandbox)
    builder.command(wrap(scope, sandbox, builder.command().asScala.toVector).asJava)
    val all = builder.environment().asScala.toMap
    val kept = all.filter((name, _) => own(name) || allowed(scope, name))
    builder.environment().clear()
    builder.environment().putAll(kept.asJava)
    builder

  private val installing = Vector(
    Vector("npm", "install"),
    Vector("npm", "i"),
    Vector("npm", "ci"),
    Vector("npm", "add"),
    Vector("yarn", "add"),
    Vector("yarn", "install"),
    Vector("pnpm", "install"),
    Vector("pnpm", "add"),
    Vector("pip", "install"),
    Vector("pip3", "install"),
    Vector("-m", "pip", "install"),
    Vector("poetry", "install"),
    Vector("poetry", "add"),
    Vector("uv", "pip", "install"),
    Vector("uv", "add"),
    Vector("uv", "sync"),
    Vector("brew", "install"),
    Vector("apt", "install"),
    Vector("apt-get", "install"),
    Vector("dnf", "install"),
    Vector("pacman", "-S"),
    Vector("cargo", "install"),
    Vector("cargo", "add"),
    Vector("gem", "install"),
    Vector("bundle", "install"),
    Vector("go", "get"),
    Vector("go", "install"),
    Vector("dotnet", "add"),
    Vector("dotnet", "restore"),
    Vector("dotnet", "tool", "install"),
    Vector("composer", "install"),
    Vector("composer", "require"),
    Vector("cs", "install"),
    Vector("coursier", "install"),
    Vector("sdk", "install")
  )
  private val publishing = Vector(
    Vector("npm", "publish"),
    Vector("yarn", "publish"),
    Vector("pnpm", "publish"),
    Vector("cargo", "publish"),
    Vector("twine", "upload"),
    Vector("poetry", "publish"),
    Vector("uv", "publish"),
    Vector("gem", "push"),
    Vector("git", "push"),
    Vector("gh", "release"),
    Vector("gh", "pr", "merge"),
    Vector("docker", "push"),
    Vector("mvn", "deploy"),
    Vector("gradle", "publish"),
    Vector("./gradlew", "publish"),
    Vector("sbt", "publish"),
    Vector("dotnet", "nuget", "push"),
    Vector("scala-cli", "publish")
  )
  private val outsidePrograms =
    Set("curl", "wget", "ssh", "scp", "sftp", "rsync", "gh", "aws", "gcloud", "az", "kubectl", "terraform", "heroku")
  private val outsideWords = Vector(
    Vector("git", "fetch"),
    Vector("git", "pull"),
    Vector("git", "clone"),
    Vector("docker", "pull"),
    Vector("docker", "login")
  )

  /** Whether `command` holds `words` one after another, the program compared by its name alone. */
  private def holds(command: Seq[String], words: Vector[String]): Boolean =
    val named = command.zipWithIndex.map((word, at) =>
      if at == 0 then Path.of(word).getFileName.toString.stripSuffix(".exe").stripSuffix(".cmd") else word
    )
    named.indices.exists(at => named.slice(at, at + words.size) == words)

  /** What a command does that is asked for apart: judged by its words; a script declares it in its recipe. */
  def asks(command: Seq[String]): Set[Ask] =
    if command.isEmpty then Set.empty
    else
      val program = Try(Path.of(command.head).getFileName.toString).getOrElse(command.head).stripSuffix(".exe")
      Set(
        Option.when(installing.exists(holds(command, _)))(Ask.Install),
        Option.when(publishing.exists(holds(command, _)))(Ask.Publish),
        Option.when(
          outsidePrograms(program) && !publishing.exists(holds(command, _)) || outsideWords.exists(holds(command, _))
        )(Ask.Outside)
      ).flatten

  /** The words shown before the first run: what the run may do and how it is held to that. */
  def describe(scope: Scope, sandbox: Sandbox, from: Map[String, String] = sys.env): Vector[String] =
    val commands =
      if scope.commands.isEmpty then Vector("Commands: the tests aivrelon finds in the project")
      else scope.commands.map(words => "Command: " + words.mkString(" "))
    val left = leftOut(scope, from)
    Vector(
      s"Folder: ${scope.folder} (the run starts and writes here)",
      "Also writable: " + (scope.writable ++ temporary.filter(Files.exists(_))).distinct.mkString(", ")
    ) ++ commands ++ Vector(
      "Network: " + (if scope.network then "allowed" else "only this computer"),
      "Environment: " + scope.environment.mkString(", ") +
        (if left.isEmpty then ""
         else
           s"; left out: ${left.take(8).mkString(", ")}" +
             (if left.size > 8 then s" and ${left.size - 8} more" else "")),
      "Asked apart: " + Ask.values.map(_.title).mkString(", "),
      sandbox match
        case Sandbox.Missing(reason) =>
          s"Sandbox: none ($reason). The run is NOT held to its folder and network: it can write anywhere you can."
        case other => s"Sandbox: ${other.title}; a write outside these folders fails"
    )

  /** One line for a journal: where the run may write and how it is held. */
  def summary(scope: Scope, sandbox: Sandbox): String =
    s"writes in ${scope.folder.getFileName}, network ${if scope.network then "allowed" else "closed"}, " +
      (if sandbox.available then sandbox.title else "no sandbox")

  /** Words for a run that failed because the sandbox held it, None when the output does not say so. */
  def blocked(scope: Scope, sandbox: Sandbox, exit: Int, output: String): Option[String] =
    val signs = Vector("Operation not permitted", "Read-only file system", "deny(1) file-write", "sandbox")
    Option.when(sandbox.available && exit != 0 && signs.exists(output.contains))(
      s"The sandbox kept the run inside its scope: writing outside ${scope.folder} is not allowed" +
        (if scope.network then "" else " and the network beyond this computer is closed") +
        ". If the run needs a folder or the network, add it to its recipe (writable, network) in .aivrelon/recipes.toml"
    )

  def json(scope: Scope): JsonObject =
    def array(items: Vector[String]) =
      val made = JsonArray()
      items.foreach(made.add)
      made
    val o = JsonObject()
    o.addProperty("folder", scope.folder.toString)
    val commands = JsonArray()
    scope.commands.foreach(words => commands.add(array(words)))
    o.add("commands", commands)
    o.addProperty("network", scope.network)
    o.add("environment", array(scope.environment))
    o.add("writable", array(scope.writable.map(_.toString)))
    o

  def read(o: JsonObject): Scope =
    def words(key: String) =
      Option(o.getAsJsonArray(key)).toVector.flatMap(_.asScala.toVector).map(_.getAsString)
    Scope(
      Path.of(o.get("folder").getAsString),
      Option(o.getAsJsonArray("commands")).toVector.flatMap(_.asScala.toVector)
        .map(_.getAsJsonArray.asScala.toVector.map(_.getAsString)),
      Option(o.get("network")).exists(_.getAsBoolean),
      Option(o.getAsJsonArray("environment")).fold(usualEnvironment)(_ => words("environment")),
      words("writable").map(Path.of(_))
    )

  def read(text: String): Scope = read(JsonParser.parseString(text).getAsJsonObject)
