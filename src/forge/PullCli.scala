package forge

/** The pull requests of a project for the command line and for agents, with the sign-in the person made in aivrelon.
  * Writing and merging happen only when the caller says so in words.
  */
object PullCli:
  val usage: String =
    """  pulls           open pull requests on GitHub
    |  pull <number>          one pull request: its checks and the conversation
    |  checks <number>        checks of its last commit; ends with 3 when one failed
    |  log <number> <check> [text]   end of the log of a check, or its lines that have the text
    |  comment <number> <text> --allow-post
    |  rerun <number> <check> --allow-post    run a check again
    |  merge <number> --allow-merge           merge it when its checks passed; with no checks add --allow-unchecked""".stripMargin

  val commands: Set[String] = Set("pulls", "pull", "checks", "log", "comment", "rerun", "merge")

  /** Lines of a log that are told when no text is asked for. */
  private val tail = 200

  private[forge] var saved: String => Option[(String, String)] = VersionControl.savedLogin
  private[forge] var connect: (String, String) => CodeHost =
    (host, token) => CodeHost(HostKind.GitHub, host, CodeHost.http(token))

  private def host(vcs: VersionControl): (CodeHost, String) =
    val now = vcs.snapshot()
    val remote = now.remote.flatMap(name => RemoteRepo.parse(vcs.remoteUrl(name)))
      .getOrElse(throw IllegalArgumentException("The repository has no address on a hosting service"))
    require(remote.host == "github.com", "Only github.com is there on the command line so far")
    val token = saved(remote.host).map(_._2)
      .getOrElse(throw IllegalArgumentException("Sign in first: open the Pull Requests tab of aivrelon"))
    connect(remote.host, token) -> remote.path

  /** Nothing that cannot be seen is told: names, titles and logs are written by other people too. */
  private def row(text: String, fields: (String, Any)*) = Cli.Row(
    Foreign.plain(text),
    fields.toVector.map {
      case (name, value: String) => name -> Foreign.plain(value)
      case other                 => other
    }
  )

  private def checkRow(check: Check) =
    row(
      s"${check.state.title.padTo(8, ' ')}${check.name}  ${check.url}",
      "name" -> check.name,
      "state" -> check.state.title,
      "id" -> check.id,
      "url" -> check.url,
      "failed" -> (check.state == CheckState.Failed)
    )

  def answer(vcs: => VersionControl, command: String, rest: Vector[String]): Option[Vector[Cli.Row]] =
    val words = rest.filterNot(_.startsWith("--allow-"))
    def allowed(flag: String, why: String) = require(rest.contains(flag), why + " Add " + flag + " to permit it.")
    def number(text: String) =
      text.toIntOption.filter(_ > 0).getOrElse(throw IllegalArgumentException("Not a number of a pull request: " +
        text))
    lazy val (api, repo) = host(vcs)
    def checked(n: String) =
      val pull = api.pull(repo, number(n))
      pull -> api.checks(repo, pull)
    def check(n: String, name: String) =
      checked(n)._2.filter(one => Foreign.plain(one.name) == name || one.id == name) match
        case Vector(one) => one
        case Vector()    => throw IllegalArgumentException("No check " + name)
        case several     => several.find(_.state == CheckState.Failed).getOrElse(several.head)
    command -> words match
      case ("pulls", Vector()) =>
        Some(api.pulls(repo).map(p =>
          row(
            s"${p.number}  ${p.title}  (${p.head} → ${p.base}${if p.draft then ", draft" else ""})",
            "number" -> p.number,
            "title" -> p.title,
            "head" -> p.head,
            "base" -> p.base,
            "author" -> p.author,
            "draft" -> p.draft
          )
        ))
      case ("pull", Vector(n)) =>
        val (pull, checks) = checked(n)
        val talk = api.threads(repo, pull.number).flatMap { thread =>
          val place = thread.path.fold("")(path => s" $path${thread.line.fold("")(":" + _)}")
          thread.comments.map { c =>
            val body = Foreign.shown(c.body)
            row(
              s"${c.at} ${c.author}$place${if thread.resolved then " (resolved)" else ""}:\n$body",
              "author" -> c.author,
              "at" -> c.at,
              "file" -> thread.path.getOrElse(""),
              "line" -> thread.line.getOrElse(0),
              "text" -> body
            )
          }
        }
        val head = row(
          s"${pull.number}  ${pull.title}  (${pull.head} → ${pull.base}) at ${pull.sha.take(9)}\n${Check.summary(checks)}",
          "number" -> pull.number,
          "title" -> pull.title,
          "head" -> pull.head,
          "base" -> pull.base,
          "commit" -> pull.sha
        )
        Some(head +:
          (checks.map(c => checkRow(c).copy(fields = checkRow(c).fields.filterNot(_._1 == "failed"))) ++ talk))
      case ("checks", Vector(n))                            => Some(checked(n)._2.map(checkRow))
      case ("log", n +: name +: wanted) if wanted.size <= 1 =>
        val lines = api.log(repo, check(n, name)).linesIterator.toVector
        val told =
          wanted.headOption.fold(lines.takeRight(tail))(text => lines.filter(_.toLowerCase.contains(text.toLowerCase)))
        Some(told.map(line => row(line, "line" -> line)))
      case ("comment", Vector(n, text)) =>
        allowed("--allow-post", "A comment is read by other people.")
        require(text.trim.nonEmpty, "The comment is empty")
        api.comment(repo, number(n), text)
        Some(Vector(row("Comment sent to " + n, "number" -> number(n))))
      case ("rerun", Vector(n, name)) =>
        allowed("--allow-post", "Running a check again changes it on the server.")
        val one = check(n, name)
        api.rerun(repo, one)
        Some(Vector(row(one.name + " runs again", "name" -> one.name)))
      case ("merge", Vector(n)) =>
        allowed("--allow-merge", "Merging changes the base branch for everybody.")
        val (pull, checks) = checked(n)
        Check.blocker(pull, checks).foreach(why => throw IllegalArgumentException("Not merged. " + why))
        // Nothing failed is not the same as something passed: the checks may not have started yet.
        require(
          Check.tested(checks) || rest.contains("--allow-unchecked"),
          "Not merged. No check tested this commit. Add --allow-unchecked to merge it anyway."
        )
        val method = api.merge(repo, pull)
        Some(Vector(row(
          s"Merged ${pull.number} into ${pull.base} ($method). ${Check.summary(checks)}",
          "number" -> pull.number,
          "base" -> pull.base,
          "method" -> method
        )))
      case _ => None
