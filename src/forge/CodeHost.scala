package forge

import com.google.gson.{JsonArray,JsonElement,JsonObject,JsonParser}
import java.net.{HttpURLConnection,URI,URLEncoder}
import java.nio.charset.StandardCharsets.UTF_8
import scala.jdk.CollectionConverters.*
import scala.util.{Try,Using}

enum HostKind(val title: String, val domain: String, val pullName: String):
  case GitHub extends HostKind("GitHub","github.com","pull request")
  case GitLab extends HostKind("GitLab","gitlab.com","merge request")
  case Bitbucket extends HostKind("Bitbucket","bitbucket.org","pull request")
  override def toString = title
  /** Page where the user creates a token by hand. */
  def tokenPage(host: String): String = this match
    case GitHub => s"https://$host/settings/tokens/new?description=aivrelon&scopes=repo"
    case GitLab => s"https://$host/-/user_settings/personal_access_tokens?name=aivrelon&scopes=api"
    case Bitbucket => "https://id.atlassian.com/manage-profile/security/api-tokens"
  def tokenHint: String = this match
    case GitHub => "Create a token with the repo scope."
    case GitLab => "Create a token with the api scope."
    case Bitbucket => "Create an API token with scopes for Bitbucket: read:user, read and write repository, read and write pullrequest."
  /** User name Git itself sends together with the token. */
  def gitUser(login: String): String = this match
    case GitHub => login
    case GitLab => "oauth2"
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
      case web(h,p) => Some(RemoteRepo(h.toLowerCase,p))
      case ssh(h,p) => Some(RemoteRepo(h.toLowerCase,p))
      case scp(h,p) => Some(RemoteRepo(h.toLowerCase,p.stripPrefix("/")))
      case _ => None
    found.filter(r => r.path.contains("/") && r.path.split("/").forall(s => s.matches("[A-Za-z0-9_.~-]+") && s != "." && s != ".."))
  def kind(host: String): Option[HostKind] =
    HostKind.values.find(_.domain == host).orElse(Option.when(host.split("[.:]").exists(_.startsWith("gitlab")))(HostKind.GitLab))

case class HostedRepo(path: String, address: String, secret: Boolean)
case class PullRequest(number: Int, title: String, author: String, head: String, base: String, url: String, draft: Boolean, fork: Boolean)
case class ReviewComment(author: String, body: String, at: String)
/** A conversation. Comments are oldest first; path and line are set when it is attached to code. */
case class ReviewThread(id: String, path: Option[String], line: Option[Int], outdated: Boolean, resolved: Boolean,
                        excerpt: String, comments: Vector[ReviewComment], canReply: Boolean = true)

case class HttpReply(status: Int, body: String)
type HttpCall = (String,String,Option[JsonObject]) => HttpReply

final class HostError(val status: Int, message: String) extends java.io.IOException(message)

object CodeHost:
  def http(token: String): HttpCall = (method,url,body) =>
    val uri = URI.create(url)
    require(uri.getScheme == "https","Only HTTPS servers are supported")
    val c = uri.toURL.openConnection().asInstanceOf[HttpURLConnection]
    try
      // Never forward the token to another address.
      c.setInstanceFollowRedirects(false)
      c.setConnectTimeout(10000)
      c.setReadTimeout(30000)
      c.setRequestMethod(method)
      c.setRequestProperty("Accept","application/json")
      c.setRequestProperty("User-Agent","aivrelon")
      c.setRequestProperty("Authorization","Bearer " + token)
      body.foreach { json =>
        c.setDoOutput(true)
        c.setRequestProperty("Content-Type","application/json; charset=utf-8")
        Using.resource(c.getOutputStream)(_.write(json.toString.getBytes(UTF_8)))
      }
      val status = c.getResponseCode
      val stream = if status >= 400 then c.getErrorStream else c.getInputStream
      val data = if stream == null then Array.emptyByteArray else Using.resource(stream)(_.readNBytes(8388609))
      require(data.length <= 8388608,"Server response too large")
      HttpReply(status,String(data,UTF_8))
    catch case _: java.net.UnknownHostException => throw java.io.IOException("Cannot reach " + uri.getHost + ". Check your connection.")
    finally c.disconnect()

  def apply(kind: HostKind, host: String, http: HttpCall): CodeHost = kind match
    case HostKind.GitHub => GitHubHost(host,http)
    case HostKind.GitLab => GitLabHost(host,http)
    case HostKind.Bitbucket => BitbucketHost(http)

abstract class CodeHost(val kind: HostKind, http: HttpCall):
  protected val api: String
  protected def enc(s: String): String = URLEncoder.encode(s,UTF_8).replace("+","%20")
  protected def json(fields: (String,Any)*): JsonObject =
    val o = JsonObject()
    fields.foreach {
      case (k,v: String) => o.addProperty(k,v)
      case (k,v: Boolean) => o.addProperty(k,v)
      case (k,v: Int) => o.addProperty(k,v)
      case (k,v: Long) => o.addProperty(k,v)
      case (k,v: JsonElement) => o.add(k,v)
      case (k,_) => throw IllegalArgumentException(k)
    }
    o
  protected def call(method: String, path: String, body: Option[JsonObject] = None): JsonElement =
    val r = http(method,api + path,body)
    if r.status >= 200 && r.status < 300 then if r.body.isBlank then JsonObject() else JsonParser.parseString(r.body)
    else
      val detail = Try {
        val o = JsonParser.parseString(r.body).getAsJsonObject
        val text = (o.str("message") ++ o.obj("error").flatMap(_.str("message")) ++ o.str("error")).headOption.getOrElse("")
        val more = o.arr("errors").flatMap(e => Try(e.getAsJsonObject.str("message")).toOption.flatten)
        (text +: more).filter(_.nonEmpty).mkString(" · ").take(400)
      }.getOrElse("")
      val reason = r.status match
        case 401 => kind.title + " did not accept the token. Sign in again."
        case 403 => kind.title + " refused this. The token may lack a scope, or a request limit was reached."
        case 404 => "Not found on " + kind.title + ". Check the repository and the token's access to it."
        case s if s >= 300 && s < 400 => "The repository was moved or renamed. Update the remote address."
        case s => kind.title + " returned HTTP " + s + "."
      throw HostError(r.status,(reason + (if detail.isEmpty then "" else "\n" + detail)))
  protected def get(path: String): JsonElement = call("GET",path)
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
    protected def int(k: String): Option[Int] = o.opt(k).filter(_.isJsonPrimitive).flatMap(v => Try(v.getAsInt).toOption)
    protected def yes(k: String): Boolean = o.opt(k).exists(v => v.isJsonPrimitive && v.getAsBoolean)
    protected def obj(k: String): Option[JsonObject] = o.opt(k).filter(_.isJsonObject).map(_.getAsJsonObject)
    protected def arr(k: String): Vector[JsonElement] = o.opt(k).filter(_.isJsonArray).map(_.getAsJsonArray.asScala.toVector).getOrElse(Vector.empty)
    protected def at(path: String): String = path.split("/").init.foldLeft(Option(o))((x,k) => x.flatMap(_.obj(k))).map(_.text(path.split("/").last)).getOrElse("")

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
  def forkRef(pull: Int): Option[(String,String)]

final class GitHubHost(host: String, http: HttpCall) extends CodeHost(HostKind.GitHub,http):
  protected val api = if host == "github.com" then "https://api.github.com" else "https://" + host + "/api/v3"
  def login() = get("/user").getAsJsonObject.text("login")
  private def repo(o: JsonObject) = HostedRepo(o.text("full_name"),o.text("clone_url"),o.yes("private"))
  def repos() = items(get("/user/repos?per_page=100&sort=updated")).map(repo)
  def defaultBranch(r: String) = get("/repos/" + r).getAsJsonObject.text("default_branch")
  def createRepo(name: String, secret: Boolean) = repo(call("POST","/user/repos",Some(json("name" -> name,"private" -> secret))).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(o.int("number").get,o.text("title"),o.at("user/login"),o.at("head/ref"),o.at("base/ref"),
    o.text("html_url"),o.yes("draft"),o.at("head/repo/full_name") != o.at("base/repo/full_name"))
  def pulls(r: String) = items(get(s"/repos/$r/pulls?state=open&per_page=100")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    pull(call("POST",s"/repos/$r/pulls",Some(json("title" -> title,"body" -> body,"head" -> head,"base" -> base))).getAsJsonObject)
  private def note(o: JsonObject) = ReviewComment(o.at("user/login"),o.text("body"),o.text("created_at"))
  def threads(r: String, n: Int) =
    val inline = paged(10)(p => items(get(s"/repos/$r/pulls/$n/comments?per_page=100&page=$p")))
    val replies = inline.filter(_.opt("in_reply_to_id").nonEmpty).groupBy(_.text("in_reply_to_id"))
    val code = inline.filter(_.opt("in_reply_to_id").isEmpty).map { o =>
      val old = o.text("side") == "LEFT"
      ReviewThread(o.text("id"),o.str("path"),if old then None else o.int("line").orElse(o.int("original_line")),
        o.opt("line").isEmpty && o.text("subject_type") != "file",false,o.text("diff_hunk"),
        (o +: replies.getOrElse(o.text("id"),Vector.empty)).map(note).sortBy(_.at))
    }
    val reviews = items(get(s"/repos/$r/pulls/$n/reviews?per_page=100")).filter(_.text("body").nonEmpty)
      .map(o => note(o).copy(at = o.text("submitted_at")))
    val talk = paged(10)(p => items(get(s"/repos/$r/issues/$n/comments?per_page=100&page=$p"))).map(note)
    code ++ (reviews ++ talk).sortBy(_.at).zipWithIndex.map((c,i) => ReviewThread("talk-" + i,None,None,false,false,"",Vector(c)))
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    if t.path.isEmpty then comment(r,n,text)
    else
      call("POST",s"/repos/$r/pulls/$n/comments/${enc(t.id)}/replies",Some(json("body" -> text)))
      ()
  def comment(r: String, n: Int, text: String) =
    call("POST",s"/repos/$r/issues/$n/comments",Some(json("body" -> text)))
    ()
  def forkRef(n: Int) = Some((s"refs/pull/$n/head",s"pr-$n"))

final class GitLabHost(host: String, http: HttpCall) extends CodeHost(HostKind.GitLab,http):
  protected val api = "https://" + host + "/api/v4"
  private def project(r: String) = "/projects/" + enc(r)
  private def repo(o: JsonObject) = HostedRepo(o.text("path_with_namespace"),o.text("http_url_to_repo"),o.text("visibility") != "public")
  def login() = get("/user").getAsJsonObject.text("username")
  def repos() = items(get("/projects?membership=true&order_by=last_activity_at&per_page=100")).map(repo)
  def defaultBranch(r: String) = get(project(r)).getAsJsonObject.text("default_branch")
  def createRepo(name: String, secret: Boolean) =
    repo(call("POST","/projects",Some(json("name" -> name,"path" -> name,"visibility" -> (if secret then "private" else "public")))).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(o.int("iid").get,o.text("title"),o.at("author/username"),o.text("source_branch"),o.text("target_branch"),
    o.text("web_url"),o.yes("draft"),o.text("source_project_id") != o.text("target_project_id"))
  def pulls(r: String) = items(get(project(r) + "/merge_requests?state=opened&per_page=100")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    pull(call("POST",project(r) + "/merge_requests",Some(json("title" -> title,"description" -> body,"source_branch" -> head,"target_branch" -> base))).getAsJsonObject)
  def threads(r: String, n: Int) =
    paged(10)(p => items(get(project(r) + s"/merge_requests/$n/discussions?per_page=100&page=$p"))).flatMap { d =>
      val notes = d.arr("notes").map(_.getAsJsonObject).filterNot(_.yes("system"))
      notes.headOption.map { first =>
        val pos = first.obj("position")
        ReviewThread(d.text("id"),pos.flatMap(p => p.str("new_path").orElse(p.str("old_path"))),pos.flatMap(_.int("new_line")),false,
          notes.exists(_.yes("resolvable")) && notes.filter(_.yes("resolvable")).forall(_.yes("resolved")),"",
          notes.map(o => ReviewComment(o.at("author/username"),o.text("body"),o.text("created_at"))))
      }
    }
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    call("POST",project(r) + s"/merge_requests/$n/discussions/${enc(t.id)}/notes",Some(json("body" -> text)))
    ()
  def comment(r: String, n: Int, text: String) =
    call("POST",project(r) + s"/merge_requests/$n/notes",Some(json("body" -> text)))
    ()
  def forkRef(n: Int) = Some((s"refs/merge-requests/$n/head",s"mr-$n"))

final class BitbucketHost(http: HttpCall) extends CodeHost(HostKind.Bitbucket,http):
  protected val api = "https://api.bitbucket.org/2.0"
  private def values(e: JsonElement) = e.getAsJsonObject.arr("values").map(_.getAsJsonObject)
  private def raw(text: String) = json("raw" -> text)
  private def repo(o: JsonObject) = HostedRepo(o.text("full_name"),"https://bitbucket.org/" + o.text("full_name") + ".git",o.yes("is_private"))
  def login() =
    val o = get("/user").getAsJsonObject
    o.str("username").orElse(o.str("nickname")).getOrElse(o.text("display_name"))
  def repos() = values(get("/user/workspaces?pagelen=50")).flatMap(w => Option(w.at("workspace/slug")).filter(_.nonEmpty))
    .take(10).flatMap(w => values(get(s"/repositories/${enc(w)}?role=member&sort=-updated_on&pagelen=100"))).map(repo)
  def defaultBranch(r: String) = Option(get("/repositories/" + r).getAsJsonObject.at("mainbranch/name")).filter(_.nonEmpty).getOrElse("main")
  def createRepo(name: String, secret: Boolean) =
    require(name.count(_ == '/') == 1,"For Bitbucket enter workspace/repository")
    repo(call("POST","/repositories/" + name.toLowerCase,Some(json("scm" -> "git","is_private" -> secret))).getAsJsonObject)
  private def pull(o: JsonObject) = PullRequest(o.int("id").get,o.text("title"),o.at("author/display_name"),o.at("source/branch/name"),
    o.at("destination/branch/name"),o.at("links/html/href"),o.yes("draft"),
    o.at("source/repository/full_name") != o.at("destination/repository/full_name"))
  def pulls(r: String) = values(get(s"/repositories/$r/pullrequests?state=OPEN&pagelen=50")).map(pull)
  def createPull(r: String, title: String, body: String, head: String, base: String) =
    def branch(name: String) = json("branch" -> json("name" -> name))
    pull(call("POST",s"/repositories/$r/pullrequests",Some(json("title" -> title,"description" -> body,
      "source" -> branch(head),"destination" -> branch(base)))).getAsJsonObject)
  def threads(r: String, n: Int) =
    val all = paged(10)(p => values(get(s"/repositories/$r/pullrequests/$n/comments?pagelen=100&page=$p")))
    val byId = all.map(o => o.text("id") -> o).toMap
    def rootOf(o: JsonObject, depth: Int = 0): String =
      val parent = o.at("parent/id")
      if parent.isEmpty || depth > 50 then o.text("id") else byId.get(parent).fold(parent)(rootOf(_,depth + 1))
    all.groupBy(rootOf(_)).toVector.sortBy(_._2.map(_.text("created_on")).min).flatMap { (id,group) =>
      val root = byId.getOrElse(id,group.head)
      val visible = group.filterNot(o => o.yes("deleted") || o.yes("pending")).sortBy(_.text("created_on"))
      val inline = root.obj("inline")
      Option.when(visible.nonEmpty)(ReviewThread(id,inline.flatMap(_.str("path")),inline.flatMap(_.int("to")),
        inline.exists(_.yes("outdated")),root.obj("resolution").nonEmpty,"",
        visible.map(o => ReviewComment(o.at("user/display_name"),o.at("content/raw"),o.text("created_on"))),canReply = !root.yes("deleted")))
    }
  def reply(r: String, n: Int, t: ReviewThread, text: String) =
    val parent = t.id.toLongOption.getOrElse(throw IllegalArgumentException("Unknown comment"))
    call("POST",s"/repositories/$r/pullrequests/$n/comments",Some(json("content" -> raw(text),"parent" -> json("id" -> parent))))
    ()
  def comment(r: String, n: Int, text: String) =
    call("POST",s"/repositories/$r/pullrequests/$n/comments",Some(json("content" -> raw(text))))
    ()
  def forkRef(n: Int) = None
