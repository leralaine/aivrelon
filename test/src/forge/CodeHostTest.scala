package forge

import scala.collection.mutable

class CodeHostTest extends munit.FunSuite:
  final class Fake(answers: (String, String)*):
    val sent = mutable.ArrayBuffer.empty[(String, String, String)]
    val http: HttpCall = (method, url, body) =>
      sent += ((method, url, body.fold("")(_.toString)))
      answers.collectFirst { case (k, v) if (method + " " + url).contains(k) => HttpReply(200, v) }.getOrElse(HttpReply(
        404,
        """{"message":"Not Found"}"""
      ))

  test("remote addresses of all services") {
    assertEquals(RemoteRepo.parse("https://github.com/owner/app.git"), Some(RemoteRepo("github.com", "owner/app")))
    assertEquals(
      RemoteRepo.parse("https://***@bitbucket.org/team/app.git"),
      Some(RemoteRepo("bitbucket.org", "team/app"))
    )
    assertEquals(RemoteRepo.parse("git@gitlab.com:group/sub/app.git"), Some(RemoteRepo("gitlab.com", "group/sub/app")))
    assertEquals(
      RemoteRepo.parse("ssh://git@gitlab.example.com:2222/group/app.git"),
      Some(RemoteRepo("gitlab.example.com", "group/app"))
    )
    assertEquals(RemoteRepo.parse("https://github.com/owner/../app"), None)
    assertEquals(RemoteRepo.parse("/tmp/local.git"), None)
    assertEquals(RemoteRepo.kind("gitlab.example.com"), Some(HostKind.GitLab))
    assertEquals(RemoteRepo.kind("notgitlab.example.com"), None)
    assertEquals(RemoteRepo.kind("code.example.com"), None)
  }

  test("GitHub threads group replies and go back to the right comment") {
    val f = Fake(
      "GET https://api.github.com/repos/o/r/pulls/7/comments" ->
        """[
        {"id":5046345609,"path":"a.go","line":12,"side":"RIGHT","diff_hunk":"@@ x","body":"rename","user":{"login":"ann"},"created_at":"2026-01-01T10:00:00Z"},
        {"id":2,"in_reply_to_id":5046345609,"path":"a.go","line":12,"body":"why","user":{"login":"bob"},"created_at":"2026-01-01T11:00:00Z"},
        {"id":3,"path":"b.go","line":null,"original_line":4,"side":"RIGHT","diff_hunk":"","body":"old","user":null,"created_at":"2026-01-01T12:00:00Z"}]""",
      "GET https://api.github.com/repos/o/r/pulls/7/reviews" ->
        """[{"body":"","user":{"login":"x"}},{"body":"Looks close","user":{"login":"ann"},"submitted_at":"2026-01-02T00:00:00Z"}]""",
      "GET https://api.github.com/repos/o/r/issues/7/comments" -> "[]",
      "POST " -> "{}"
    )
    val api = CodeHost(HostKind.GitHub, "github.com", f.http)
    val t = api.threads("o/r", 7)
    assertEquals(
      t.map(x => (x.path, x.line, x.outdated, x.comments.size)),
      Vector((Some("a.go"), Some(12), false, 2), (Some("b.go"), Some(4), true, 1), (None, None, false, 1))
    )
    api.reply("o/r", 7, t.head, "done")
    api.reply("o/r", 7, t.last, "thanks")
    assertEquals(
      f.sent.takeRight(2).toVector,
      Vector(
        ("POST", "https://api.github.com/repos/o/r/pulls/7/comments/5046345609/replies", """{"body":"done"}"""),
        ("POST", "https://api.github.com/repos/o/r/issues/7/comments", """{"body":"thanks"}""")
      )
    )
  }

  test("GitLab discussions skip system notes and keep the resolved state") {
    val f = Fake(
      "GET https://gitlab.example.com/api/v4/projects/g%2Fs%2Fapp/merge_requests/3/discussions" ->
        """[
      {"id":"aa","notes":[{"system":true,"body":"assigned","author":{"username":"x"}}]},
      {"id":"bb","notes":[{"body":"fix","author":{"username":"ann"},"created_at":"1","resolvable":true,"resolved":true,"position":{"new_path":"m.py","new_line":9}}]}]""",
      "POST " -> "{}",
      "GET https://gitlab.example.com/api/v4/projects/g%2Fs%2Fapp/merge_requests?" ->
        """[{"iid":3,"title":"T","author":{"username":"a"},"source_branch":"f","target_branch":"main","web_url":"u","draft":false,"source_project_id":1,"target_project_id":2}]"""
    )
    val api = CodeHost(HostKind.GitLab, "gitlab.example.com", f.http)
    val t = api.threads("g/s/app", 3)
    assertEquals(t.map(x => (x.id, x.path, x.line, x.resolved)), Vector(("bb", Some("m.py"), Some(9), true)))
    api.reply("g/s/app", 3, t.head, "ok")
    assert(f.sent.last._2.endsWith("/merge_requests/3/discussions/bb/notes"))
    assertEquals(api.pulls("g/s/app").map(p => (p.number, p.fork)), Vector((3, true)))
  }

  test("Bitbucket nests replies to replies under one thread") {
    val f = Fake(
      "GET https://api.bitbucket.org/2.0/repositories/w/r/pullrequests/4/comments" ->
        """{"values":[
      {"id":10,"content":{"raw":"check null"},"user":{"display_name":"Ann"},"created_on":"1","deleted":false,"inline":{"path":"A.java","to":21,"from":null}},
      {"id":11,"content":{"raw":"where?"},"user":{"display_name":"Bob"},"created_on":"2","deleted":false,"parent":{"id":10},"inline":{"path":"A.java","to":21}},
      {"id":12,"content":{"raw":"line 21"},"user":{"display_name":"Ann"},"created_on":"3","deleted":false,"parent":{"id":11}},
      {"id":13,"content":{"raw":""},"user":{"display_name":"Ann"},"created_on":"4","deleted":true}]}""",
      "POST " -> "{}"
    )
    val api = CodeHost(HostKind.Bitbucket, "bitbucket.org", f.http)
    val t = api.threads("w/r", 4)
    assertEquals(
      t.map(x => (x.id, x.path, x.line, x.comments.map(_.author))),
      Vector(("10", Some("A.java"), Some(21), Vector("Ann", "Bob", "Ann")))
    )
    api.reply("w/r", 4, t.head, "fixed")
    assertEquals(f.sent.last._3, """{"content":{"raw":"fixed"},"parent":{"id":10}}""")
  }

  test("errors explain the problem and tokens need HTTPS") {
    val api = CodeHost(HostKind.GitHub, "github.com", (_, _, _) => HttpReply(401, """{"message":"Bad credentials"}"""))
    val e = intercept[HostError](api.login())
    assertEquals(e.status, 401)
    assert(e.getMessage.contains("Sign in again"))
    intercept[IllegalArgumentException](CodeHost.http("secret")("GET", "http://example.com", None))
  }

  test("AI answers become a reviewed edit, never a command") {
    val (prose, edit) = ReviewAi.parse(
      "Better to guard early.\n```json\n{\"aivrelon\":\"edit\",\"before\":\"a {1}\",\"after\":\"b\"}\n```"
    )
    assertEquals(prose, "Better to guard early.")
    assertEquals(edit.map(e => (e.before, e.after)), Some(("a {1}", "b")))
    assertEquals(ReviewAi.parse("""{"aivrelon":"run","argv":["git","push"]}""")._2, None)
    assertEquals(ReviewAi.parse("Just prose")._2, None)
    assertEquals(ReviewAi.preview(new Proposal.Edit("a\nb\nc", "a\nx\nc")), "  a\n- b\n+ x\n  c")
    assertEquals(ReviewAi.region("1\n2\n3\n4\n5", Some(3), 1), "2\n3\n4")
    assertEquals(ReviewAi.region("", Some(3), 1), "")
  }

  private val checked = Vector(
    "GET https://api.github.com/repos/o/r/commits/abc1234/check-runs" ->
      """{"check_runs":[
      {"id":11,"app":{"slug":"github-actions"},"name":"build","status":"completed","conclusion":"success","html_url":"u1"},
      {"id":12,"app":{"slug":"github-actions"},"name":"test","status":"completed","conclusion":"failure","html_url":"u2"},
      {"id":13,"app":{"slug":"github-actions"},"name":"lint","status":"queued","conclusion":null,"html_url":"u3"},
      {"id":14,"app":{"slug":"codecov"},"name":"cover","status":"completed","conclusion":"success","html_url":"u5"}]}""",
    "GET https://api.github.com/repos/o/r/commits/abc1234/status" ->
      """{"statuses":[{"context":"old","state":"success","target_url":"u4"}]}"""
  )

  test("GitHub checks are read, run again and stand in the way of a merge until they pass") {
    val f = Fake((checked ++ Vector("GET https://api.github.com/repos/o/r" -> "{}", "POST " -> "{}", "PUT " -> "{}"))*)
    val api = CodeHost(HostKind.GitHub, "github.com", f.http)
    val pull = PullRequest(7, "T", "a", "f", "main", "u", false, false, "abc1234")
    val checks = api.checks("o/r", pull)
    assertEquals(
      checks.map(c => (c.name, c.state)),
      Vector(
        ("build", CheckState.Passed),
        ("test", CheckState.Failed),
        ("lint", CheckState.Running),
        ("cover", CheckState.Passed),
        ("old", CheckState.Passed)
      )
    )
    assertEquals(checks.map(_.id), Vector("11", "12", "13", "", ""))
    assertEquals(Check.blocker(pull, checks), Some("Failed checks: test"))
    assertEquals(Check.blocker(pull, checks.filter(_.state == CheckState.Passed)), None)
    assert(Check.blocker(pull.copy(draft = true), Vector.empty).nonEmpty)
    api.rerun("o/r", checks(1))
    api.merge("o/r", pull)
    assertEquals(
      f.sent.filterNot(_._1 == "GET").toVector,
      Vector(
        ("POST", "https://api.github.com/repos/o/r/actions/jobs/12/rerun", ""),
        ("PUT", "https://api.github.com/repos/o/r/pulls/7/merge", """{"sha":"abc1234","merge_method":"merge"}""")
      )
    )
  }

  test("a GitHub log is fetched from where it lies by a call of its own") {
    val asked = mutable.ArrayBuffer.empty[String]
    val signed: HttpCall = (_, url, _) => HttpReply(302, "", Some("https://logs.example.com/1?sig=x"))
    val plain: HttpCall = (_, url, _) => { asked += url; HttpReply(200, "line one\nline two") }
    val api = GitHubHost("github.com", signed, plain)
    assertEquals(api.log("o/r", Check("12", "test", CheckState.Failed, "u")), "line one\nline two")
    assertEquals(asked.toVector, Vector("https://logs.example.com/1?sig=x"))
    intercept[IllegalArgumentException](api.log("o/r", Check("", "old", CheckState.Failed, "u")))
  }

  test("GitHub merges in a way the repository allows") {
    val f = Fake(
      "GET https://api.github.com/repos/o/r" -> """{"allow_merge_commit":false,"allow_squash_merge":true}""",
      "PUT " -> "{}"
    )
    val api = CodeHost(HostKind.GitHub, "github.com", f.http)
    assertEquals(api.merge("o/r", PullRequest(7, "T", "a", "f", "main", "u", false, false, "abc1234")), "squash")
    assert(f.sent.last._3.contains("\"merge_method\":\"squash\""))
  }

  test("GitHub issues leave pull requests out and come with their conversation") {
    val f = Fake(
      "GET https://api.github.com/repos/o/r/issues?state=open" ->
        """[{"number":3,"title":"Crash on save","body":"It crashes","user":{"login":"ann"},"html_url":"https://github.com/o/r/issues/3"},
        {"number":4,"title":"A fix","body":"","user":{"login":"bob"},"html_url":"u","pull_request":{"url":"x"}}]""",
      "GET https://api.github.com/repos/o/r/issues/3/comments" ->
        """[{"body":"Me too","user":{"login":"cid"},"created_at":"2026-01-01T10:00:00Z"}]""",
      "GET https://api.github.com/repos/o/r/issues/3" ->
        """{"number":3,"title":"Crash on save","body":"It crashes","user":{"login":"ann"},"html_url":"https://github.com/o/r/issues/3"}""",
      "GET https://api.github.com/repos/o/r/issues/4" -> """{"number":4,"title":"A fix","pull_request":{"url":"x"}}"""
    )
    val api = CodeHost(HostKind.GitHub, "github.com", f.http)
    assertEquals(api.issues("o/r").map(_.number), Vector(3))
    val one = api.issue("o/r", 3)
    assertEquals((one.title, one.author, one.comments.map(_.body)), ("Crash on save", "ann", Vector("Me too")))
    intercept[IllegalArgumentException](api.issue("o/r", 4))
    intercept[IllegalArgumentException](CodeHost(HostKind.GitLab, "gitlab.com", f.http).issues("o/r"))
  }
