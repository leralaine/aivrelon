package forge

import com.google.gson.{JsonElement, JsonObject, JsonParser}
import java.net.{HttpURLConnection, URI, URLEncoder}
import java.nio.charset.StandardCharsets.UTF_8
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

enum HostKind(val title: String, val domain: String, val pullName: String):
  case GitHub extends HostKind("GitHub", "github.com", "pull request")
  case GitLab extends HostKind("GitLab", "gitlab.com", "merge request")
  case Bitbucket extends HostKind("Bitbucket", "bitbucket.org", "pull request")
  override def toString = title

  /** Page where the user creates a token by hand. */
  def tokenPage(host: String): String = this match
    case GitHub    => s"https://$host/settings/tokens/new?description=aivrelon&scopes=repo"
    case GitLab    => s"https://$host/-/user_settings/personal_access_tokens?name=aivrelon&scopes=api"
    case Bitbucket => "https://id.atlassian.com/manage-profile/security/api-tokens"
  def tokenHint: String = this match
    case GitHub    => "Create a token with the repo scope."
    case GitLab    => "Create a token with the api scope."
    case Bitbucket =>
      "Create an API token with scopes for Bitbucket: read:user, read and write repository, read and write pullrequest."

  /** User name Git itself sends together with the token. */
  def gitUser(login: String): String = this match
    case GitHub    => login
    case GitLab    => "oauth2"
    case Bitbucket => "x-bitbucket-api-token-auth"

/** Where a remote lives: host such as github.com and path such as owner/repo. */
case class RemoteRepo(host: String, path: String):
  def web: String = "https://" + host + "/" + path
object RemoteRepo:
  private val web = """(?i)^https://(?:[^/@\s]+@)?([a-z0-9.-]+(?::\d+)?)/([^\s?#]+?)(?:\.git)?/*$""".r
  private val ssh = """(?i)^ssh://(?:[^/@\s]+@)?([a-z0-9.-]+)(?::\d+)?/([^\s?#]+?)(?:\.git)?/*$""".r
  private val scp = """(?i)^(?:[a-z0-9_.-]+@)([a-z0-9.-]+):([^\s?#]+?)(?:\.git)?/*$""".r
  def parse(url: String): Option[RemoteRepo] =
    val found = url.trim match
      case web(h, p) => Some(RemoteRepo(h.toLowerCase, p))
      case ssh(h, p) => Some(RemoteRepo(h.toLowerCase, p))
      case scp(h, p) => Some(RemoteRepo(h.toLowerCase, p.stripPrefix("/")))
      case _         => None
    found.filter(r =>
      r.path.contains("/") && r.path.split("/").forall(s => s.matches("[A-Za-z0-9_.~-]+") && s != "." && s != "..")
    )
  def kind(host: String): Option[HostKind] =
    HostKind.values.find(
      _.domain == host
    ).orElse(Option.when(host.split("[.:]").exists(_.startsWith("gitlab")))(HostKind.GitLab))

case class HostedRepo(path: String, address: String, secret: Boolean)
case class PullRequest(
  number: Int,
  title: String,
  author: String,
  head: String,
  base: String,
  url: String,
  draft: Boolean,
  fork: Boolean,
  sha: String = ""
)
enum CheckState(val title: String):
  case Passed extends CheckState("passed")
  case Failed extends CheckState("failed")
  case Running extends CheckState("running")

/** One check of a commit. `id` is empty for a check that has no log here and cannot be run again. */
case class Check(id: String, name: String, state: CheckState, url: String, skipped: Boolean = false)
object Check:
  /** Why the pull request must not be merged yet; None when nothing speaks against it. */
  def blocker(pull: PullRequest, checks: Vector[Check]): Option[String] =
    def named(state: CheckState) = checks.filter(_.state == state).map(_.name).distinct.mkString(", ")
    if pull.draft then Some("It is a draft")
    else if checks.exists(_.state == CheckState.Failed) then Some("Failed checks: " + named(CheckState.Failed))
    else if checks.exists(_.state == CheckState.Running) then Some("Checks still run: " + named(CheckState.Running))
    else None

  /** Whether something was in fact tested: a check that was skipped tested nothing. */
  def tested(checks: Vector[Check]): Boolean =
    checks.exists(check => check.state == CheckState.Passed && !check.skipped)
  def summary(checks: Vector[Check]): String =
    if checks.isEmpty then "No checks ran for this commit"
    else
      CheckState.values.toVector.flatMap(state =>
        Some(checks.count(_.state == state)).filter(_ > 0).map(n => s"$n ${state.title}")
      ).mkString("Checks: ", ", ", "")
case class ReviewComment(author: String, body: String, at: String)

/** An issue of a repository, with its conversation oldest first. */
case class Issue(
  number: Int,
  title: String,
  body: String,
  author: String,
  url: String,
  comments: Vector[ReviewComment] =
    Vector.empty
)

/** A conversation. Comments are oldest first; path and line are set when it is attached to code. */
case class ReviewThread(
  id: String,
  path: Option[String],
  line: Option[Int],
  outdated: Boolean,
  resolved: Boolean,
  excerpt: String,
  comments: Vector[ReviewComment],
  canReply: Boolean = true
)

case class HttpReply(status: Int, body: String, location: Option[String] = None)
type HttpCall = (String, String, Option[JsonObject]) => HttpReply

final class HostError(val status: Int, message: String) extends java.io.IOException(message)

object CodeHost:
  /** The last `most` bytes of a stream that may be longer: the end of a log is where it says what went wrong. */
  def end(stream: java.io.InputStream, most: Int): Array[Byte] =
    val kept = scala.collection.mutable.Queue.empty[Array[Byte]]
    var size = 0L
    var part = stream.readNBytes(65536)
    while part.nonEmpty do
      kept.enqueue(part)
      size += part.length
      while size - kept.head.length >= most do size -= kept.dequeue().length
      part = stream.readNBytes(65536)
    kept.toArray.flatten.takeRight(most)

  def http(token: String, keepEnd: Boolean = false): HttpCall = (method, url, body) =>
    val uri = URI.create(url)
    require(uri.getScheme == "https", "Only HTTPS servers are supported")
    val c = uri.toURL.openConnection().asInstanceOf[HttpURLConnection]
    try
      // Never forward the token to another address.
      c.setInstanceFollowRedirects(false)
      c.setConnectTimeout(10000)
      c.setReadTimeout(30000)
      c.setRequestMethod(method)
      c.setRequestProperty("Accept", "application/json")
      c.setRequestProperty("User-Agent", "aivrelon")
      if token.nonEmpty then c.setRequestProperty("Authorization", "Bearer " + token)
      body.foreach { json =>
        c.setDoOutput(true)
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        Using.resource(c.getOutputStream)(_.write(json.toString.getBytes(UTF_8)))
      }
      val status = c.getResponseCode
      val stream = if status >= 400 then c.getErrorStream else c.getInputStream
      val data = if stream == null then Array.emptyByteArray
      else Using.resource(stream)(in => if keepEnd then end(in, 8388608) else in.readNBytes(8388609))
      require(data.length <= 8388608, "Server response too large")
      HttpReply(status, String(data, UTF_8), Option(c.getHeaderField("Location")))
    catch
      case _: java.net.UnknownHostException =>
        throw java.io.IOException("Cannot reach " + uri.getHost + ". Check your connection.")
    finally c.disconnect()

  def apply(kind: HostKind, host: String, http: HttpCall): CodeHost = kind match
    case HostKind.GitHub    => GitHubHost(host, http)
    case HostKind.GitLab    => GitLabHost(host, http)
    case HostKind.Bitbucket => BitbucketHost(http)

abstract class CodeHost(val kind: HostKind, http: HttpCall):
  protected val api: String
  protected def enc(s: String): String = URLEncoder.encode(s, UTF_8).replace("+", "%20")
  protected def json(fields: (String, Any)*): JsonObject =
    val o = JsonObject()
    fields.foreach {
      case (k, v: String)      => o.addProperty(k, v)
      case (k, v: Boolean)     => o.addProperty(k, v)
      case (k, v: Int)         => o.addProperty(k, v)
      case (k, v: Long)        => o.addProperty(k, v)
      case (k, v: JsonElement) => o.add(k, v)
      case (k, _)              => throw IllegalArgumentException(k)
    }
    o
  protected def call(method: String, path: String, body: Option[JsonObject] = None): JsonElement =
    val r = http(method, api + path, body)
    if r.status >= 200 && r.status < 300 then if r.body.isBlank then JsonObject() else JsonParser.parseString(r.body)
    else
      val detail = Try {
        val o = JsonParser.parseString(r.body).getAsJsonObject
        val text =
          (o.str("message") ++ o.obj("error").flatMap(_.str("message")) ++ o.str("error")).headOption.getOrElse("")
        val more = o.arr("errors").flatMap(e => Try(e.getAsJsonObject.str("message")).toOption.flatten)
        (text +: more).filter(_.nonEmpty).mkString(" · ").take(400)
      }.getOrElse("")
      val reason = r.status match
        case 401 => kind.title + " did not accept the token. Sign in again."
        case 403 => kind.title + " refused this. The token may lack a scope, or a request limit was reached."
        case 404 => "Not found on " + kind.title + ". Check the repository and the token's access to it."
        case s if s >= 300 && s < 400 => "The repository was moved or renamed. Update the remote address."
        case s                        => kind.title + " returned HTTP " + s + "."
      throw HostError(r.status, (reason + (if detail.isEmpty then "" else "\n" + detail)))
  protected def get(path: String): JsonElement = call("GET", path)
  protected def items(e: JsonElement): Vector[JsonObject] = e.getAsJsonArray.asScala.map(_.getAsJsonObject).toVector

  /** Reads numbered pages until a short one, up to a sane limit. */
  protected def paged(limit: Int)(load: Int => Vector[JsonObject]): Vector[JsonObject] =
    val found = Vector.newBuilder[JsonObject]
    var page = 1
    var more = true
    while more && page <= limit do
      val rows = load(page)
      found ++= rows
      more = rows.size >= 100
      page += 1
    found.result()

  extension (o: JsonObject)
    protected def opt(k: String): Option[JsonElement] = Option(o.get(k)).filterNot(_.isJsonNull)
    protected def str(k: String): Option[String] = o.opt(k).filter(_.isJsonPrimitive).map(_.getAsString)
    protected def text(k: String): String = o.str(k).getOrElse("")
    protected def int(k: String): Option[Int] =
      o.opt(k).filter(_.isJsonPrimitive).flatMap(v => Try(v.getAsInt).toOption)
    protected def yes(k: String): Boolean = o.opt(k).exists(v => v.isJsonPrimitive && v.getAsBoolean)
    protected def obj(k: String): Option[JsonObject] = o.opt(k).filter(_.isJsonObject).map(_.getAsJsonObject)
    protected def arr(k: String): Vector[JsonElement] =
      o.opt(k).filter(_.isJsonArray).map(_.getAsJsonArray.asScala.toVector).getOrElse(Vector.empty)
    protected def at(path: String): String = path.split("/").init.foldLeft(Option(o))((x, k) =>
      x.flatMap(_.obj(k))
    ).map(_.text(path.split("/").last)).getOrElse("")

  def login(): String
  def repos(): Vector[HostedRepo]
  def defaultBranch(repo: String): String
  def createRepo(name: String, secret: Boolean): HostedRepo
  def pulls(repo: String): Vector[PullRequest]
  def createPull(repo: String, title: String, body: String, head: String, base: String): PullRequest
  def threads(repo: String, pull: Int): Vector[ReviewThread]
  def reply(repo: String, pull: Int, thread: ReviewThread, text: String): Unit
  def comment(repo: String, pull: Int, text: String): Unit

  /** Ref that exposes a fork's branch in the main repository, where the service has one. */
  def forkRef(pull: Int): Option[(String, String)]

  /** Whether checks and merging are there for this service. */
  def checking: Boolean = false
  private def onlyGitHub = throw IllegalArgumentException("Checks, merging and issues are there for GitHub only so far")
  def pull(repo: String, number: Int): PullRequest =
    pulls(repo).find(_.number == number).getOrElse(throw IllegalArgumentException("No open " + kind.pullName + " " +
      number))
  def checks(repo: String, pull: PullRequest): Vector[Check] = onlyGitHub
  def log(repo: String, check: Check): String = onlyGitHub
  def rerun(repo: String, check: Check): Unit = onlyGitHub

  /** Merges `pull` as it was read: the service refuses when commits were added since. Returns the way it was merged. */
  def merge(repo: String, pull: PullRequest): String = onlyGitHub

  /** Open issues, newest first, without their conversation. */
  def issues(repo: String): Vector[Issue] = onlyGitHub

  /** One issue with its comments. */
  def issue(repo: String, number: Int): Issue = onlyGitHub

final class GitHubHost(host: String, http: HttpCall, plain: HttpCall = CodeHost.http("", keepEnd = true))
    extends CodeHost(HostKind.GitHub, http):
  protected val api = if host == "github.com" then "https://api.github.com" else "https://" + host + "/api/v3"
  def login() = get("/user").getAsJsonObject.text("login")
  private def repo(o: JsonObject) = HostedRepo(o.text("full_name"), o.text("clone_url"), o.yes("private"))
  def repos() = items(get("/user/repos?per_page=100&sort=updated")).map(repo)
  def defaultBranch(r: String) = get("/repos/" + r).getAsJsonObject.text("default_branch")
  def createRepo(name: String, secret: Boolean) =
    repo(call("POST", "/user/repos", Some(json("name" -> name, "private" -> secret))).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(
    o.int("number").get,
    o.text("title"),
    o.at("user/login"),
    o.at("head/ref"),
    o.at("base/ref"),
    o.text("html_url"),
    o.yes("draft"),
    o.at("head/repo/full_name") != o.at("base/repo/full_name"),
    o.at("head/sha")
  )
  override def checking = true
  override def pull(r: String, n: Int) = pull(get(s"/repos/$r/pulls/$n").getAsJsonObject)
  private def pagedIn(path: String, name: String) =
    paged(10)(p => get(s"$path?per_page=100&page=$p").getAsJsonObject.arr(name).map(_.getAsJsonObject))
  override def checks(r: String, p: PullRequest) =
    require(p.sha.matches("[0-9a-fA-F]{7,64}"), "The last commit of the pull request is not known")
    val runs = pagedIn(s"/repos/$r/commits/${p.sha}/check-runs", "check_runs").map { o =>
      val state = if o.text("status") != "completed" then CheckState.Running
      else if Set("success", "neutral", "skipped")(o.text("conclusion")) then CheckState.Passed else CheckState.Failed
      // Only a job of GitHub Actions has a log here and can be started again: other programs keep theirs.
      Check(
        if o.at("app/slug") == "github-actions" then o.text("id") else "",
        o.text("name"),
        state,
        o.text("html_url"),
        Set("neutral", "skipped")(o.text("conclusion"))
      )
    }
    // Older services report a status of the commit instead of a check run.
    val statuses = pagedIn(s"/repos/$r/commits/${p.sha}/status", "statuses").map { o =>
      val state = o.text("state") match
        case "success" => CheckState.Passed
        case "pending" => CheckState.Running
        case _         => CheckState.Failed
      Check("", o.text("context"), state, o.text("target_url"))
    }
    runs ++ statuses
  private def job(check: Check) =
    require(check.id.matches("[0-9]+"), check.name + " is not a job of GitHub Actions: see " + check.url)
    check.id
  override def log(r: String, check: Check) =
    val reply = http("GET", api + s"/repos/$r/actions/jobs/${job(check)}/logs", None)
    // The log lies elsewhere, at an address that carries its own permission: the token stays here.
    val found = reply.location.filter(_ => reply.status / 100 == 3).fold(reply)(plain("GET", _, None))
    if found.status != 200 then
      throw HostError(found.status, "No log for " + check.name + " (HTTP " + found.status + ")")
    found.body
  override def rerun(r: String, check: Check) =
    call("POST", s"/repos/$r/actions/jobs/${job(check)}/rerun")
    ()
  override def merge(r: String, p: PullRequest) =
    val rules = get("/repos/" + r).getAsJsonObject
    // A repository may forbid some of the ways; one that says nothing allows a merge commit.
    val ways =
      Vector("merge" -> "allow_merge_commit", "squash" -> "allow_squash_merge", "rebase" -> "allow_rebase_merge")
        .filter((_, key) => rules.opt(key).forall(_.getAsBoolean))
    // The rules are told only to some tokens. Without them a way that is refused (405) is followed by the next one.
    def attempt(left: Vector[String]): String =
      try
        call("PUT", s"/repos/$r/pulls/${p.number}/merge", Some(json("sha" -> p.sha, "merge_method" -> left.head)))
        left.head
      // Another reason for 405, a conflict for instance, must not end in another way of merging.
      catch
        case refused: HostError
            if refused.status == 405 && left.size > 1 && refused.getMessage.toLowerCase.contains("not allowed") =>
          Try(attempt(left.tail)).getOrElse(throw refused)
    attempt(if ways.isEmpty then Vector("merge") else ways.map(_._1))
  def pulls(r: String) = items(get(s"/repos/$r/pulls?state=open&per_page=100")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    pull(call(
      "POST",
      s"/repos/$r/pulls",
      Some(json("title" -> title, "body" -> body, "head" -> head, "base" -> base))
    ).getAsJsonObject)
  private def note(o: JsonObject) = ReviewComment(o.at("user/login"), o.text("body"), o.text("created_at"))
  def threads(r: String, n: Int) =
    val inline = paged(10)(p => items(get(s"/repos/$r/pulls/$n/comments?per_page=100&page=$p")))
    val replies = inline.filter(_.opt("in_reply_to_id").nonEmpty).groupBy(_.text("in_reply_to_id"))
    val code = inline.filter(_.opt("in_reply_to_id").isEmpty).map { o =>
      val old = o.text("side") == "LEFT"
      ReviewThread(
        o.text("id"),
        o.str("path"),
        if old then None else o.int("line").orElse(o.int("original_line")),
        o.opt("line").isEmpty && o.text("subject_type") != "file",
        false,
        o.text("diff_hunk"),
        (o +: replies.getOrElse(o.text("id"), Vector.empty)).map(note).sortBy(_.at)
      )
    }
    val reviews = items(get(s"/repos/$r/pulls/$n/reviews?per_page=100")).filter(_.text("body").nonEmpty)
      .map(o => note(o).copy(at = o.text("submitted_at")))
    val talk = paged(10)(p => items(get(s"/repos/$r/issues/$n/comments?per_page=100&page=$p"))).map(note)
    code ++ (reviews ++ talk).sortBy(_.at).zipWithIndex.map((c, i) =>
      ReviewThread("talk-" + i, None, None, false, false, "", Vector(c))
    )
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    if t.path.isEmpty then comment(r, n, text)
    else
      call("POST", s"/repos/$r/pulls/$n/comments/${enc(t.id)}/replies", Some(json("body" -> text)))
      ()
  def comment(r: String, n: Int, text: String) =
    call("POST", s"/repos/$r/issues/$n/comments", Some(json("body" -> text)))
    ()
  def forkRef(n: Int) = Some((s"refs/pull/$n/head", s"pr-$n"))
  private def issueOf(o: JsonObject) =
    Issue(o.int("number").get, o.text("title"), o.text("body"), o.at("user/login"), o.text("html_url"))
  // GitHub lists pull requests among the issues: they carry a pull_request field.
  override def issues(r: String) =
    items(get(s"/repos/$r/issues?state=open&per_page=100")).filter(_.opt("pull_request").isEmpty).map(issueOf)
  override def issue(r: String, n: Int) =
    val found = get(s"/repos/$r/issues/$n").getAsJsonObject
    require(found.opt("pull_request").isEmpty, s"#$n is a pull request, not an issue")
    issueOf(found).copy(comments =
      paged(10)(p => items(get(s"/repos/$r/issues/$n/comments?per_page=100&page=$p"))).map(note)
    )

final class GitLabHost(host: String, http: HttpCall) extends CodeHost(HostKind.GitLab, http):
  protected val api = "https://" + host + "/api/v4"
  private def project(r: String) = "/projects/" + enc(r)
  private def repo(o: JsonObject) =
    HostedRepo(o.text("path_with_namespace"), o.text("http_url_to_repo"), o.text("visibility") != "public")
  def login() = get("/user").getAsJsonObject.text("username")
  def repos() = items(get("/projects?membership=true&order_by=last_activity_at&per_page=100")).map(repo)
  def defaultBranch(r: String) = get(project(r)).getAsJsonObject.text("default_branch")
  def createRepo(name: String, secret: Boolean) =
    repo(call(
      "POST",
      "/projects",
      Some(json("name" -> name, "path" -> name, "visibility" -> (if secret then "private" else "public")))
    ).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(
    o.int("iid").get,
    o.text("title"),
    o.at("author/username"),
    o.text("source_branch"),
    o.text("target_branch"),
    o.text("web_url"),
    o.yes("draft"),
    o.text("source_project_id") != o.text("target_project_id")
  )
  def pulls(r: String) = items(get(project(r) + "/merge_requests?state=opened&per_page=100")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    pull(call(
      "POST",
      project(r) + "/merge_requests",
      Some(json("title" -> title, "description" -> body, "source_branch" -> head, "target_branch" -> base))
    ).getAsJsonObject)
  def threads(r: String, n: Int) =
    paged(10)(p => items(get(project(r) + s"/merge_requests/$n/discussions?per_page=100&page=$p"))).flatMap { d =>
      val notes = d.arr("notes").map(_.getAsJsonObject).filterNot(_.yes("system"))
      notes.headOption.map { first =>
        val pos = first.obj("position")
        ReviewThread(
          d.text("id"),
          pos.flatMap(p => p.str("new_path").orElse(p.str("old_path"))),
          pos.flatMap(_.int("new_line")),
          false,
          notes.exists(_.yes("resolvable")) && notes.filter(_.yes("resolvable")).forall(_.yes("resolved")),
          "",
          notes.map(o => ReviewComment(o.at("author/username"), o.text("body"), o.text("created_at")))
        )
      }
    }
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    call("POST", project(r) + s"/merge_requests/$n/discussions/${enc(t.id)}/notes", Some(json("body" -> text)))
    ()
  def comment(r: String, n: Int, text: String) =
    call("POST", project(r) + s"/merge_requests/$n/notes", Some(json("body" -> text)))
    ()
  def forkRef(n: Int) = Some((s"refs/merge-requests/$n/head", s"mr-$n"))

final class BitbucketHost(http: HttpCall) extends CodeHost(HostKind.Bitbucket, http):
  protected val api = "https://api.bitbucket.org/2.0"
  private def values(e: JsonElement) = e.getAsJsonObject.arr("values").map(_.getAsJsonObject)
  private def raw(text: String) = json("raw" -> text)
  private def repo(o: JsonObject) =
    HostedRepo(o.text("full_name"), "https://bitbucket.org/" + o.text("full_name") + ".git", o.yes("is_private"))
  def login() =
    val o = get("/user").getAsJsonObject
    o.str("username").orElse(o.str("nickname")).getOrElse(o.text("display_name"))
  def repos() =
    values(get("/user/workspaces?pagelen=50")).flatMap(w => Option(w.at("workspace/slug")).filter(_.nonEmpty))
      .take(10).flatMap(w => values(get(s"/repositories/${enc(w)}?role=member&sort=-updated_on&pagelen=100"))).map(repo)
  def defaultBranch(r: String) =
    Option(get("/repositories/" + r).getAsJsonObject.at("mainbranch/name")).filter(_.nonEmpty).getOrElse("main")
  def createRepo(name: String, secret: Boolean) =
    require(name.count(_ == '/') == 1, "For Bitbucket enter workspace/repository")
    repo(call(
      "POST",
      "/repositories/" + name.toLowerCase,
      Some(json("scm" -> "git", "is_private" -> secret))
    ).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(
    o.int("id").get,
    o.text("title"),
    o.at("author/display_name"),
    o.at("source/branch/name"),
    o.at("destination/branch/name"),
    o.at("links/html/href"),
    o.yes("draft"),
    o.at("source/repository/full_name") != o.at("destination/repository/full_name")
  )
  def pulls(r: String) = values(get(s"/repositories/$r/pullrequests?state=OPEN&pagelen=50")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    def branch(name: String) = json("branch" -> json("name" -> name))
    pull(call(
      "POST",
      s"/repositories/$r/pullrequests",
      Some(json(
        "title" -> title,
        "description" -> body,
        "source" -> branch(head),
        "destination" -> branch(base)
      ))
    ).getAsJsonObject)
  def threads(r: String, n: Int) =
    val all = paged(10)(p => values(get(s"/repositories/$r/pullrequests/$n/comments?pagelen=100&page=$p")))
    val byId = all.map(o => o.text("id") -> o).toMap
    def rootOf(o: JsonObject, depth: Int = 0): String =
      val parent = o.at("parent/id")
      if parent.isEmpty || depth > 50 then o.text("id") else byId.get(parent).fold(parent)(rootOf(_, depth + 1))
    all.groupBy(rootOf(_)).toVector.sortBy(_._2.map(_.text("created_on")).min).flatMap { (id, group) =>
      val root = byId.getOrElse(id, group.head)
      val visible = group.filterNot(o => o.yes("deleted") || o.yes("pending")).sortBy(_.text("created_on"))
      val inline = root.obj("inline")
      Option.when(visible.nonEmpty)(ReviewThread(
        id,
        inline.flatMap(_.str("path")),
        inline.flatMap(_.int("to")),
        inline.exists(_.yes("outdated")),
        root.obj("resolution").nonEmpty,
        "",
        visible.map(o => ReviewComment(o.at("user/display_name"), o.at("content/raw"), o.text("created_on"))),
        canReply = !root.yes("deleted")
      ))
    }
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    val parent = t.id.toLongOption.getOrElse(throw IllegalArgumentException("Unknown comment"))
    call(
      "POST",
      s"/repositories/$r/pullrequests/$n/comments",
      Some(json("content" -> raw(text), "parent" -> json("id" -> parent)))
    )
    ()
  def comment(r: String, n: Int, text: String) =
    call("POST", s"/repositories/$r/pullrequests/$n/comments", Some(json("content" -> raw(text))))
    ()
  def forkRef(n: Int) = None
