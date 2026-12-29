package forge

class DictationTest extends munit.FunSuite:
  /** "слово|0.3" is a word followed by 0.3 seconds of silence. */
  private def said(text: String): Seq[SpokenWord] = text.split(" ").toSeq.map(_.split("\\|") match
    case Array(word, pause) => SpokenWord(word, pause.toDouble)
    case other              => SpokenWord(other.head, 0.05))
  private def russian(text: String): String = Dictation.russian(said(text), done = true)

  test("Russian sentences are split at pauses and questions get a question mark"):
    assertEquals(
      russian(
        "Привет|0.34 исправь ошибку|0.13 в этой функции добавь проверку на ноль|0.3 почему программа не запускается|0.23 если файл пустой|0.27 то покажи сообщение"
      ),
      "Привет, исправь ошибку в этой функции добавь проверку на ноль. Почему программа не запускается? Если файл пустой, то покажи сообщение."
    )
    assertEquals(russian("открой файл|0.8 запусти тесты"), "Открой файл. Запусти тесты.")

  test("Russian clauses get commas"):
    assertEquals(
      russian("я думаю что надо сделать так чтобы кнопка была больше"),
      "Я думаю, что надо сделать так, чтобы кнопка была больше."
    )
    assertEquals(russian("открой файл в котором есть ошибка"), "Открой файл, в котором есть ошибка.")
    assertEquals(russian("он не работает потому что нет сети"), "Он не работает, потому что нет сети.")
    assertEquals(russian("покажи как это работает"), "Покажи, как это работает.")
    assertEquals(russian("сохрани файл но не закрывай его"), "Сохрани файл, но не закрывай его.")
    assertEquals(russian("работает даже если нет сети"), "Работает, даже если нет сети.")

  test("No mark is put after a hesitation on a short word"):
    assertEquals(russian("открой файл в|0.9 папке и|0.9 запусти"), "Открой файл в папке и запусти.")

  test("Marks that were spoken aloud are kept"):
    assertEquals(
      russian("Привет,|0.4 исправь ошибку.|0.9 почему не работает?"),
      "Привет, исправь ошибку. Почему не работает?"
    )

  test("Text that is still being spoken has no final mark"):
    assertEquals(Dictation.russian(said("открой файл"), done = false), "Открой файл")
    assertEquals(Dictation.english(said("Open the file"), done = false), "Open the file")

  test("English gets the missing last mark"):
    assertEquals(Dictation.english(said("Please fix it"), done = true), "Please fix it.")
    assertEquals(Dictation.english(said("Hello. Why does it fail"), done = true), "Hello. Why does it fail?")
    assertEquals(Dictation.english(said("How are you?"), done = true), "How are you?")
    assertEquals(Dictation.english(Nil, done = true), "")

  test("Helper lines are parsed and anything else is ignored"):
    assertEquals(Dictation.parse("""{"type":"ready"}"""), Some(DictationEvent.Ready))
    assertEquals(Dictation.parse("""{"type":"loading"}"""), Some(DictationEvent.Loading))
    assertEquals(
      Dictation.parse("""{"type":"final","lang":"ru-RU","words":[{"t":"Привет","p":0.3},{"t":"мир","p":0}]}"""),
      Some(DictationEvent.Heard("Привет, мир.", true))
    )
    assertEquals(Dictation.parse("not json"), None)

  test("Command output can be received line by line"):
    assume(!PlatformTools.windows, "uses a Unix shell")
    val lines = java.util.concurrent.ConcurrentLinkedQueue[String]()
    val run = CliRunner.start(
      Seq("/bin/sh", "-c", "echo один; echo two"),
      java.nio.file.Paths.get("."),
      onLine = Some(line => { lines.add(line); () })
    )
    assertEquals(run.result.get().stdout, "один\ntwo")
    assertEquals(lines.toArray.toSeq.map(_.toString), Seq("один", "two"))
