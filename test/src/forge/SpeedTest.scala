package forge

/** How fast typing and reading a project are, with generous limits: it is to notice when something became many times
  * slower, not to measure. Runs only when AIVRELON_BENCH is set, as the weekly run on GitHub does.
  */
class SpeedTest extends AppSuite:
  override val munitTimeout = scala.concurrent.duration.Duration(10, "min")
  private def method(k: Int) =
    s"    public int m$k(int a) {\n        int b = a + $k; // note\n        return b * 2;\n    }\n"
  private def large(name: String, methods: Int) =
    s"package big;\n\npublic class $name {\n" + (0 until methods).map(method).mkString + "}\n"
  override protected def files: Map[String, String] =
    if sys.env.get("AIVRELON_BENCH").isEmpty then Map("A.java" -> large("A", 2))
    else
      (0 until 2000).map(i => s"src/p${i / 100}/C$i.java" -> large(s"C$i", 8)).toMap ++
        Map(
          "A.java" -> large("A", 2),
          "Big.java" -> large("Big", 10000),
          "huge.txt" -> ("line of plain text with words\n" * 100000)
        )

  private def within(what: String, limit: Long)(work: => Unit): Unit =
    val start = System.nanoTime()
    work
    val took = (System.nanoTime() - start) / 1_000_000
    println(s"SPEED $what: $took ms of $limit")
    assert(took <= limit, s"$what took $took ms, more than $limit")

  private def typing(name: String, limit: Long): Unit =
    open(name)
    on(ide.codeArea.moveTo(ide.codeArea.getLength / 2))
    Thread.sleep(3000)
    val times = (0 until 30).map { _ =>
      val start = System.nanoTime()
      on(ide.codeArea.insertText(ide.codeArea.getCaretPosition, "x"))
      on(())
      val took = (System.nanoTime() - start) / 1_000_000
      Thread.sleep(60)
      took
    }.sorted
    println(s"SPEED typing in $name: median ${times(15)} ms of $limit")
    assert(times(15) <= limit, s"a key in $name takes ${times(15)} ms, more than $limit")

  test("typing and reading a project stay fast") {
    assume(sys.env.get("AIVRELON_BENCH").nonEmpty, "set AIVRELON_BENCH to measure")
    typing("A.java", 50)
    typing("Big.java", 80)
    typing("huge.txt", 150)
    val project = Project.scan(folder)
    val sources = project.files.map(file => (file, None, project.paths.get(file)))
    within("symbols of the project", 20_000) { SymbolIndex().read(sources, project.peek); () }
    within("a search through the project", 10_000) {
      FindInFiles.search(
        project.files.iterator.map(file => file.name -> scala.util.Try(project.peek(file)).getOrElse("")),
        "nothing-like-this",
        false
      );
      ()
    }
  }
