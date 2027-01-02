package forge

import java.nio.file.{Files, Path}
import java.net.URI
import java.nio.charset.StandardCharsets.UTF_8
import java.util.concurrent.{CompletableFuture, TimeUnit}
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

enum Vcs(val cli: String):
  case Git extends Vcs("git")
  case Mercurial extends Vcs("hg")

case class Change(path: String, code: String, staged: Boolean = false):
  override def toString = code + "   " + path

case class RepoState(
  branch: String,
  local: Vector[String],
  tracking: Vector[String],
  changes: Vector[Change],
  remotes: Vector[String],
  history: Vector[String],
  divergence: String,
  hasHead: Boolean,
  ahead: Int = 0,
  behind: Int = 0,
  upstream: Option[String] = None,
  merging: Boolean = false
):
  def conflicts: Vector[Change] = changes.filter(_.code == "!")

  /** Remote used by Fetch, Pull and Push: the upstream one, then origin, then the only one. */
  def remote: Option[String] = upstream.flatMap(u => remotes.sortBy(-_.length).find(r => u.startsWith(r + "/")))
    .orElse(remotes.find(_ == "origin")).orElse(remotes.headOption)

object VersionControl:
  def detect(root: Path): Option[Vcs] =
    if Files.exists(root.resolve(".git")) then Some(Vcs.Git)
    else if Files.isDirectory(root.resolve(".hg")) then Some(Vcs.Mercurial)
    else None

  /** Nearest repository that contains the folder, so a project may be a subfolder of one. */
  def locate(folder: Path): Option[(Path, Vcs)] =
    Iterator.iterate(folder)(_.getParent).takeWhile(_ != null).flatMap(p => detect(p).map(p -> _)).nextOption()

  /** Talks to Git's own credential store, so tokens stay in the system keychain and never in our settings. */
  private def credential(action: String, host: String, extra: Vector[String]): String =
    require(host.matches("[A-Za-z0-9.-]+(:[0-9]+)?"), "Invalid host")
    require(extra.forall(!_.exists(_.isControl)), "Invalid characters in token")
    val tool = VersionControl(Path.of(sys.props("user.home")), Vcs.Git)
    tool.execute(
      Vector("credential", action),
      (Vector("protocol=https", "host=" + host) ++ extra).mkString("", "\n", "\n\n"),
      30
    )
  def savedLogin(host: String): Option[(String, String)] =
    Try(credential("fill", host, Vector.empty)).toOption.flatMap { out =>
      val fields =
        out.linesIterator.flatMap(l => l.split("=", 2) match { case Array(k, v) => Some(k -> v); case _ => None }).toMap
      for u <- fields.get("username"); p <- fields.get("password") if p.nonEmpty yield (u, p)
    }
  def saveLogin(host: String, user: String, token: String): Unit =
    credential("approve", host, Vector("username=" + user, "password=" + token))
    ()
  def forgetLogin(host: String, user: String, token: String): Unit =
    credential("reject", host, Vector("username=" + user, "password=" + token))
    ()

  def redact(s: String): String = s.replaceAll("""(?i)(https?://)[^/\s@]+@""", "$1***@")
  def explain(message: String): String =
    if message.contains("could not read Username") || message.contains("Authentication failed") ||
      message.contains("terminal prompts disabled")
    then
      "The server needs you to sign in. Use Account in the Source Control menu, then try again.\n\n" + message
    else if message.contains("[rejected]") || message.contains("non-fast-forward") then
      "The server has commits you don't have yet. Pull first, then push again.\n\n" + message
    else if message.contains("Please tell me who you are") then
      "Git does not know your name yet. Set user.name and user.email in Git, then commit again.\n\n" + message
    else message
  def source(value: String): String =
    val s = value.trim
    require(s.nonEmpty && !s.startsWith("-") && !s.exists(_.isControl), "Enter a valid repository URL")
    if s.matches("""[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+""") && !s.startsWith(".") then
      "https://github.com/" + s.stripSuffix(".git") + ".git"
    else if s.matches("""git@[A-Za-z0-9.-]+:[A-Za-z0-9_./-]+""") then s
    else if Try(Path.of(s).isAbsolute).getOrElse(false) then s
    else
      val uri = URI.create(s)
      require(
        Set("https", "ssh").contains(uri.getScheme) && uri.getHost != null &&
          uri.getQuery == null && uri.getFragment == null &&
          (uri.getUserInfo == null || (uri.getScheme == "ssh" && uri.getUserInfo == "git")),
        "Use HTTPS or SSH without tokens. Git uses your existing credentials."
      )
      s

  def github(url: String): Option[String] =
    val repo =
      """(?i)^(?:https://github\.com/|git@github\.com:|ssh://git@github\.com/)([a-z0-9_.-]+/[a-z0-9_.-]+)/*$""".r
    url match
      case repo(path) if !path.split("/").exists(s => s == "." || s == "..") =>
        Some("https://github.com/" + path.stripSuffix(".git"))
      case _ => None

  private val lfs = Set("git-lfs clean -- %f", "git-lfs smudge -- %f", "git-lfs filter-process")
  private def startsProgram(key: String, value: String): Boolean =
    val (section, last) = (key.takeWhile(_ != '.'), key.substring(key.lastIndexOf('.') + 1))
    section match
      case "core" => Set("sshcommand", "gitproxy", "askpass")(last) ||
        last == "hookspath" && !Set("", "/dev/null")(value) ||
        last == "fsmonitor" && !Set("", "true", "false", "yes", "no", "on", "off", "0", "1")(value.toLowerCase)
      case "filter"     => Set("clean", "smudge", "process")(last) && !lfs(value)
      case "diff"       => Set("external", "textconv", "command")(last)
      case "gpg"        => last == "program"
      case "credential" => last == "helper"
      case "remote"     => Set("uploadpack", "receivepack")(last)
      case _            => false

  /** Settings of the repository itself that make Git or Mercurial start programs while it only looks. A clone has none
    * of them: they arrive with a folder that was copied as a whole, for example from an archive. Never on the window's
    * thread.
    */
  def ownPrograms(root: Path, kind: Vcs): Vector[String] =
    if kind == Vcs.Git then
      // Settings of this computer are the person's own. Listing settings runs nothing.
      val listed = VersionControl(root, kind).execute(Vector("config", "--list", "--show-scope", "-z"), "", 20)
      def risky(listing: String, scopes: Set[String]) = listing.split("\u0000").grouped(2).collect {
        case Array(scope, entry) if scopes(scope) =>
          (entry.takeWhile(_ != '\n'), entry.dropWhile(_ != '\n').drop(1))
      }.collect { case (key, value) if startsProgram(key, value) => key }.toVector
      // A submodule has settings of its own, and Git obeys them when it looks inside it.
      val inner = submoduleSettings(root).flatMap(file =>
        Try(VersionControl(root, kind)
          .execute(
            Vector("config", "--file", file.toString, "--includes", "--list", "--show-scope", "-z"),
            "",
            20
          )).toOption
          .toVector.flatMap(risky(_, Set("command")))
      )
      // A folder of hooks with nothing in it, or none at all, starts nothing.
      val own = risky(listed, Set("local", "worktree")).filter(_ != "core.hookspath")
      val hooks = Option.when(listedHooks(root, listed))("core.hookspath")
      val found = own ++ hooks ++ inner
      val hook = Option.when(
        java.nio.file.Files.isRegularFile(root.resolve(".git/hooks/post-index-change"))
      )("hooks/post-index-change")
      (found ++ hook).distinct
    else
      val settings = root.resolve(".hg").resolve("hgrc")
      Try(java.nio.file.Files.readString(settings)).toOption.toVector.flatMap(_.linesIterator.map(_.trim))
        // An included file may hold any of these sections.
        .filter(line =>
          line.startsWith("%include") ||
            Set("[hooks]", "[extensions]", "[alias]", "[defaults]", "[merge-tools]", "[diff-tools]", "[ui]")(line)
        )

  private def listedHooks(root: Path, listing: String): Boolean =
    listing.split("\u0000").grouped(2).collect {
      case Array(scope, entry)
          if (scope == "local" || scope == "worktree") &&
            entry.toLowerCase.startsWith("core.hookspath\n") => entry.dropWhile(_ != '\n').drop(1)
    }.toVector.lastOption.exists { value =>
      value.startsWith("~") || value.nonEmpty && value != "/dev/null" &&
      Try(Using.resource(Files.list(root.resolve(value)))(_.iterator.asScala.exists(file =>
        !file.toString.endsWith(".sample")
      ))).getOrElse(false)
    }

  private def submoduleSettings(root: Path): Vector[Path] =
    val modules = root.resolve(".git").resolve("modules")
    val absorbed = Try(Using.resource(Files.walk(modules, 6))(_.iterator.asScala
      .filter(file => file.getFileName.toString == "config" && Files.isRegularFile(file)).take(
        200
      ).toVector)).getOrElse(Vector.empty)
    val inside =
      Try(VersionControl(root, Vcs.Git).execute(Vector("ls-files", "--stage", "-z"), "", 20)).toOption.toVector
        .flatMap(_.split("\u0000")).filter(_.startsWith("160000 "))
        .map(entry => root.resolve(entry.substring(entry.indexOf('\t') + 1)).resolve(".git").resolve("config"))
        .filter(Files.isRegularFile(_))
    absorbed ++ inside

  /** Commands that only look. They run no hook, whatever the settings of the folder say. */
  private val looking = Set(
    "status",
    "diff",
    "log",
    "show",
    "rev-parse",
    "rev-list",
    "for-each-ref",
    "symbolic-ref",
    "ls-files",
    "blame",
    "config",
    "remote",
    "cat-file"
  )
  private val quiet = Vector("--no-optional-locks", "-c", "core.hooksPath=/dev/null", "-c", "core.fsmonitor=false")

  private val histories = java.util.concurrent.ConcurrentHashMap[Path, (String, Vector[String])]()

  /** A line of `status --porcelain=v2` about a file, written as the first version writes it. */
  private def porcelain(line: String): Option[String] =
    def named(fields: Int) = line.split(" ", fields).lift(fields - 1)
    line.take(2) match
      case "1 " => named(9).map(path => line.substring(2, 4).replace('.', ' ') + " " + path)
      case "u " => named(11).map(path => line.substring(2, 4) + " " + path)
      case "? " => Some("?? " + line.drop(2))
      case _    => None

  def gitChanges(raw: String): Vector[Change] =
    raw.split("\u0000").iterator.filter(_.length >= 4).flatMap { line =>
      val xy = line.take(2)
      val name = line.drop(3)
      if xy == "??" then Vector(Change(name, "?"))
      else if Set("DD", "AU", "UD", "UA", "DU", "AA", "UU").contains(xy) then Vector(Change(name, "!"))
      else
        Vector(
          Option.when(xy.head != ' ')(Change(name, xy.take(1), true)),
          Option.when(xy.last != ' ')(Change(name, xy.takeRight(1)))
        ).flatten
    }.toVector

private final class TooMuch(message: String) extends IllegalArgumentException(message)

final class VersionControl(val root: Path, val kind: Vcs):
  import VersionControl.*
  val git = kind == Vcs.Git
  private val base = if git then Vector("--no-pager", "--literal-pathspecs", "-c", "color.ui=false")
  else Vector("--noninteractive", "--config", "ui.color=never")
  private def checked(s: String): String =
    require(s.nonEmpty && !s.startsWith("-") && !s.exists(_.isControl), "Invalid name")
    s

  private[forge] def invoke(args: String*): String = execute(args.toVector, "", 120)
  private def network(args: String*): String = execute(args.toVector, "", 1800)

  /** `literal` = false for the commands of Git that need its own patterns of paths inside. */
  private[forge] def execute(
    args: Vector[String],
    input: String,
    seconds: Long,
    literal: Boolean = true,
    most: Int = 4194304,
    environment: Map[String, String] = Map.empty
  ): String =
    val bin = PlatformTools.locate(kind.cli).getOrElse(throw IllegalStateException("Install " + kind.cli +
      " and add it to PATH."))
    val careful = if git && args.headOption.exists(looking) then quiet else Vector.empty
    val pb =
      Processes.builder((Vector(bin) ++ (if literal then base else base.filterNot(_ == "--literal-pathspecs")) ++
        careful ++ args)*).directory(root.toFile)
    val env = pb.environment()
    List("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_COMMON_DIR").foreach(k => env.remove(k))
    env.put("GIT_TERMINAL_PROMPT", "0")
    env.put("GCM_INTERACTIVE", "never")
    List("GIT_ASKPASS", "SSH_ASKPASS").foreach(k => env.remove(k))
    env.put("GIT_MERGE_AUTOEDIT", "no")
    env.put("HGPLAIN", "1")
    env.put("HGENCODING", "UTF-8")
    // Only what the caller sets on purpose, such as an index of its own, after the ones taken away above.
    environment.foreach((name, value) => env.put(name, value))
    val proc = pb.start()
    Problems.ignore("Git that ended early says why in its answer")(
      Using.resource(proc.getOutputStream)(_.write(input.getBytes(UTF_8)))
    )
    def read(stream: java.io.InputStream) =
      val f = CompletableFuture[String]()
      Threads.io(() =>
        try
          val bytes = Using.resource(stream)(_.readNBytes(most + 1))
          if bytes.length > most then throw TooMuch(s"Output exceeds ${most / 1048576} MiB. Narrow the change set.")
          f.complete(String(bytes, UTF_8))
        catch case e: Exception => f.completeExceptionally(e)
        ()
      )
      f
    val out = read(proc.getInputStream)
    val err = read(proc.getErrorStream)
    if !proc.waitFor(seconds, TimeUnit.SECONDS) then
      proc.descendants().forEach(p => p.destroy())
      proc.destroyForcibly()
      throw IllegalStateException("Operation timed out. Check repository and authentication.")
    val stdout = try out.get(5, TimeUnit.SECONDS)
    catch
      case e: java.util.concurrent.ExecutionException =>
        e.getCause match
          case long: TooMuch => throw long
          case _             => throw e
    val stderr = err.get(5, TimeUnit.SECONDS)
    if proc.exitValue() != 0 then
      val message = redact((stderr + "\n" + stdout).trim.take(1800))
      throw IllegalStateException(if message.isEmpty then kind.cli + " exited with code " + proc.exitValue()
      else VersionControl.explain(message))
    stdout

  private def lines(args: String*) = invoke(args*).linesIterator.filter(_.nonEmpty).toVector
  def init(): Unit =
    require(detect(root).isEmpty, "Repository already exists")
    if git then invoke("init", "-b", "main") else invoke("init")
    ()
  def cloneInto(url: String, name: String): Path =
    require(
      checked(name) != "." && name != ".." && !name.contains("/") && !name.contains("\\") && !name.contains(":"),
      "Choose a folder name"
    )
    val target = root.resolve(name)
    require(!Files.exists(target), "Choose a new folder name")
    network("clone", "--", source(url), name)
    target

  def snapshot(): RepoState =
    if git then
      // One run of status tells the changes, the branch and how far it is from the server.
      def status(untracked: String, most: Int) =
        execute(
          Vector("status", "--porcelain=v2", "-z", "--branch", "--untracked-files=" + untracked, "--no-renames"),
          "",
          120,
          most = most
        )
      // Thousands of new files, say node_modules that nothing ignores yet, are told as their folders.
      val told = (try status("all", 4194304)
      catch case _: TooMuch => status("normal", 33554432)).split("\u0000").toVector
      def header(name: String) =
        told.collectFirst { case line if line.startsWith("# " + name + " ") => line.drop(name.length + 3) }
      val changes = gitChanges(told.flatMap(porcelain).mkString("\u0000"))
      val branch = header("branch.head").filter(_ != "(detached)").getOrElse("")
      val oid = header("branch.oid").filter(_ != "(initial)")
      val head = oid.nonEmpty
      val refs = lines("for-each-ref", "--format=%(refname)", "refs/heads/", "refs/remotes/")
      val local = refs.collect { case ref if ref.startsWith("refs/heads/") => ref.stripPrefix("refs/heads/") }
      val remote = refs.collect {
        case ref if ref.startsWith("refs/remotes/") && !ref.endsWith("/HEAD") => ref.stripPrefix("refs/remotes/")
      }
      val upstream = header("branch.upstream")
      val counts = header("branch.ab").toVector.flatMap(_.split(" ")).flatMap(word => word.drop(1).toIntOption)
      val (ahead, behind) = if counts.size == 2 then (counts(0), counts(1)) else (0, 0)
      val sync = if counts.size == 2 then "↑ " + ahead + "   ↓ " + behind else "No upstream"
      // The history changes only when HEAD does.
      val history = oid.fold(Vector.empty[String]) { at =>
        Option(histories.get(root)).filter(_._1 == at).map(_._2).getOrElse {
          val read = lines("log", "-40", "--pretty=format:%h  %s  ·  %an")
          histories.put(root, at -> read)
          read
        }
      }
      RepoState(branch, local, remote, changes, lines("remote"), history, sync, head, ahead, behind, upstream, merging)
    else
      val changes = invoke("status", "-0").split("\u0000").iterator.filter(_.length >= 3).map(l =>
        Change(l.drop(2), l.take(1))
      ).toVector
      val history = lines("log", "-l", "40", "-T", "{node|short}  {desc|firstline}  ·  {author|person}\\n")
      RepoState(
        invoke("branch").trim,
        lines("branches", "-T", "{branch}\\n"),
        Vector.empty,
        changes,
        lines("paths", "-T", "{name}\\n"),
        history,
        "Mercurial",
        history.nonEmpty
      )

  /** A merge that waits to be finished leaves a file in the folder of Git, which for a worktree lies elsewhere. */
  private def merging: Boolean =
    val own = root.resolve(".git")
    val folder = if Files.isDirectory(own) then Some(own)
    else Try(root.resolve(Files.readString(own).trim.stripPrefix("gitdir: "))).toOption
    folder.exists(at => Files.exists(at.resolve("MERGE_HEAD")))

  def diff(change: Change): String =
    if change.code == "?" then
      val path = root.resolve(change.path).normalize()
      if change.path.endsWith("/") then return "New folder · stage it to see its files"
      require(
        path.startsWith(root) && Files.isRegularFile(path) && path.toRealPath() == path,
        "Preview available for regular files only"
      )
      if Files.size(path) > 524288 then "New file · preview exceeds 512 KiB"
      else Try(Files.readString(path)).toOption.filterNot(_.contains(0.toChar)).getOrElse("New binary file")
    else if git then
      val flags = Vector("diff", "--no-ext-diff", "--no-textconv") ++
        (if change.staged then Vector("--cached") else Vector.empty)
      invoke((flags ++ Vector("--", change.path))*)
    else invoke("diff", "--", change.path)

  def showRevision(id: String): String =
    require(id.matches("[a-fA-F0-9]{4,64}"))
    if git then invoke("show", "--no-ext-diff", "--no-textconv", "--stat", "--patch", id, "--")
    else invoke("log", "-p", "-r", id)

  def stage(change: Change, hasHead: Boolean): Unit =
    if git then
      if !change.staged then invoke("add", "--", change.path)
      else if hasHead then invoke("restore", "--staged", "--", change.path)
      else invoke("rm", "--cached", "--", change.path)
    else
      change.code match
        case "?" => invoke("add", "--", change.path)
        case "!" => invoke("remove", "--after", "--", change.path)
        case "A" => invoke("forget", "--", change.path)
        case _   => throw IllegalArgumentException("Already tracked")
    ()

  /** Stages everything, including new and deleted files. */
  def stageAll(): Unit =
    if git then invoke("add", "--all") else invoke("addremove")
    ()
  def unstageAll(hasHead: Boolean): Unit =
    require(git)
    if hasHead then invoke("reset", "-q") else invoke("rm", "-r", "-q", "--cached", "--", ".")
    ()

  /** Returns a tracked file to its staged or committed version. New files are never deleted. */
  def discard(change: Change): Unit =
    require(
      change.code != "?" && !change.staged && change.code != "!",
      "Only unstaged edits of tracked files can be discarded"
    )
    if git then invoke("restore", "--worktree", "--", change.path)
    else invoke("revert", "--no-backup", "--", change.path)
    ()
  def abortMerge(): Unit =
    require(git)
    invoke("merge", "--abort")
    ()
  def deleteBranch(name: String): Unit =
    require(git)
    invoke("branch", "-d", checked(name))
    ()

  /** Brings a pull request into a local branch: its own branch when it lives here, a review ref for forks. */
  def checkoutPull(remote: String, branch: String, forkRef: Option[(String, String)]): Unit =
    require(git)
    forkRef match
      case Some((ref, local)) =>
        network("fetch", checked(remote), checked(ref) + ":refs/heads/" + checked(local))
        switchTo(local)
      case None =>
        network("fetch", checked(remote))
        if lines("for-each-ref", "--format=%(refname:strip=2)", "refs/heads/").contains(branch) then switchTo(branch)
        else switchTo(remote + "/" + checked(branch), true)

  def commit(message: String): Unit =
    require(message.trim.nonEmpty, "Enter a commit message")
    invoke("commit", "-m", message.trim)
    // The first line of the message is enough to find the commit again.
    FlightRecorder.record(root, "commit", message.trim.linesIterator.next())
    ()

  /** Puts what is staged into the last commit. An empty message keeps its words. */
  def amend(message: String): Unit =
    require(git, "Amend works with Git")
    if message.trim.isEmpty then invoke("commit", "--amend", "--no-edit")
    else invoke("commit", "--amend", "-m", message.trim)
    ()

  def create(name: String): Unit =
    if git then
      invoke("check-ref-format", "--branch", checked(name))
      invoke("switch", "-c", name)
    else invoke("branch", checked(name))
    ()
  def switchTo(name: String, remote: Boolean = false): Unit =
    if git && remote then invoke("switch", "--track", checked(name))
    else if git then invoke("switch", "--no-guess", checked(name))
    else invoke("update", "--check", checked(name))
    ()
  def integrate(name: String): Unit =
    require(git)
    invoke("merge", "--no-edit", checked(name))
    ()
  def connect(name: String, url: String): Unit =
    require(git)
    invoke("remote", "add", checked(name), source(url))
    ()
  def remoteUrl(name: String, push: Boolean = false): String =
    if !git then redact(invoke("paths", checked(name)).trim)
    else if push then redact(invoke("remote", "get-url", "--push", checked(name)).trim)
    else redact(invoke("remote", "get-url", checked(name)).trim)
  def fetch(remote: String): Unit =
    if git then network("fetch", "--prune", checked(remote)) else network("pull", checked(remote))
    ()
  def pull(remote: String, branch: String): Unit =
    if git then
      network("pull", "--no-rebase", "--no-edit", "--no-autostash", checked(remote), "refs/heads/" + checked(branch))
    else network("pull", "--update", checked(remote))
    ()

  /** Puts your commits on top of what the server has. A conflict undoes everything, so the branch is never left half
    * done.
    */
  def pullRebase(remote: String, branch: String): Unit =
    require(git, "Rebase needs Git")
    undone(
      "rebase",
      "Pull with rebase"
    )(network("pull", "--rebase", "--no-autostash", checked(remote), "refs/heads/" + checked(branch)))

  /** Takes the changes of one commit, or of the last commit of a branch, into this branch. */
  def cherryPick(name: String): Unit =
    require(git, "Cherry-pick needs Git")
    undone("cherry-pick", "Cherry-pick")(invoke("cherry-pick", checked(name.trim)))
  private def undone(command: String, title: String)(work: => Any): Unit =
    try
      work
      ()
    catch
      case failed: IllegalStateException =>
        // Nothing to abort when it did not even start, for example because of changes that are not committed.
        if Try(invoke(command, "--abort")).isSuccess then
          throw IllegalStateException(title + " met a conflict and was undone; nothing changed.")
        else throw failed

  /** Sets the changes aside, new files too, and leaves the files as the last commit has them. */
  def stash(): Unit =
    require(git, "Stash needs Git")
    if invoke("status", "--porcelain").isBlank then throw IllegalStateException("There are no changes to stash")
    // With literal paths Git sets new files aside but leaves them in the folder.
    execute(Vector("stash", "push", "--include-untracked"), "", 120, literal = false)
    ()

  /** Brings the changes stashed last back. With a conflict Git keeps the stash. */
  def unstash(): Unit =
    require(git, "Stash needs Git")
    execute(Vector("stash", "pop"), "", 120, literal = false)
    ()
  def push(remote: String, branch: String): Unit =
    if git then
      require(invoke("symbolic-ref", "--short", "HEAD").trim == branch, "Branch changed. Refresh before pushing.")
      network("push", "--set-upstream", checked(remote), "HEAD:refs/heads/" + checked(branch))
    else network("push", "-r", ".", checked(remote))
    ()
