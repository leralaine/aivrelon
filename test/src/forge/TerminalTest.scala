package forge

import java.nio.file.{Files, Path}

class TerminalTest extends munit.FunSuite:
  private def screen(rows: Int = 4, columns: Int = 10) = TerminalScreen(rows, columns)

  test("Lines wrap, scroll away into the past and can be read again") {
    val one = screen(2, 5)
    one.write("abcdefg\r\nsecond\r\nx")
    assertEquals((one.text(0), one.text(1)), ("d", "x"))
    assertEquals(one.allText, "abcde\nfg\nsecon\nd\nx")
    assertEquals(one.text(0, up = one.scrollback), "abcde")
  }

  test("The cursor moves, erases and colours") {
    val one = screen()
    one.write("hello\u001b[1;2HA\u001b[K\r\n\u001b[1;31mred\u001b[0m.\u001b[38;2;1;2;3mz")
    assertEquals(one.text(0), "hA")
    assertEquals(one.line(1)(0).style, TerminalStyle(front = 1, bold = true))
    assertEquals(one.line(1)(3).style, TerminalStyle())
    assertEquals(one.line(1)(4).style.front, 0x1010203)
  }

  test("A full screen program has its own screen, and the old one comes back") {
    val one = screen()
    one.write("before\u001b[?1049h\u001b[2J\u001b[Hinside")
    assertEquals(one.text(0), "inside")
    one.write("\u001b[?1049l")
    assertEquals(one.text(0), "before")
    assertEquals(one.scrollback, 0)
  }

  test("A scroll region moves only its own lines") {
    val one = screen()
    one.write("1\r\n2\r\n3\r\n4\u001b[2;3r\u001b[3;1H\n")
    assertEquals((0 until 4).map(one.text(_)).toVector, Vector("1", "3", "", "4"))
  }

  test("Letters cut between two pieces and wide letters stay whole") {
    val one = screen()
    val bytes = "я日🙂".getBytes("UTF-8")
    bytes.foreach(byte => one.write(Array(byte), 1))
    assertEquals(one.text(0), "я日🙂")
    assertEquals(one.cursor, (0, 5))
  }

  test("A program that asks where the cursor is gets an answer") {
    var said = ""
    val one = TerminalScreen(4, 10, said += _)
    one.write("ab\u001b[6n\u001b]0;title\u0007")
    assertEquals(said, "\u001b[1;3R")
    assertEquals(one.title, "title")
    assertEquals(one.text(0), "ab")
  }

  test("The helper gives a shell a real terminal") {
    assume(!PlatformTools.windows && Files.isExecutable(Path.of("/usr/bin/cc")))
    val folder = Files.createTempDirectory("terminal")
    val program = folder.resolve("aivrelon-pty")
    val libraries = if PlatformTools.linux then Vector("-lutil") else Vector.empty
    assertEquals(
      ToolRun(
        Vector("/usr/bin/cc", "-O2", "-o", program.toString, Path.of("native/pty.c").toAbsolutePath.toString) ++
          libraries,
        folder
      ).result().exit,
      0
    )
    val said = TerminalScreen(30, 80)
    val done = java.util.concurrent.CountDownLatch(1)
    var status = -1
    val shell = Shell.start(
      Vector("/bin/sh"),
      folder,
      30,
      80,
      (bytes, length) => said.synchronized(said.write(bytes, length)),
      code => { status = code; done.countDown() },
      program
    )
    shell.resize(31, 77)
    shell.send("test -t 0 && echo is-a-$((1))-terminal; stty size; echo привет\r")
    // Ctrl+C throws away what is not read yet, so the first line must be answered before it.
    val answered = System.nanoTime() + 20_000_000_000L
    while !said.synchronized(said.allText).contains("31 77") && System.nanoTime() < answered do Thread.sleep(50)
    // Ctrl+C stops what runs, and the shell stays.
    shell.send("sleep 30\r")
    Thread.sleep(800)
    shell.send("\u0003")
    Thread.sleep(300)
    shell.send("exit 7\r")
    assert(done.await(10, java.util.concurrent.TimeUnit.SECONDS), said.allText)
    val words = said.synchronized(said.allText)
    assert(words.contains("is-a-1-terminal"), words)
    assert(words.contains("31 77"), words)
    assert(words.contains("привет"), words)
    assertEquals(status, 7)
  }

  test("the selected columns of each line") {
    val span = Some((1, 3) -> (3, 2))
    assertEquals(
      (0 to 4).map(line => TerminalView.marked(span, line, 10).toList),
      Seq(Nil, List.range(3, 10), List.range(0, 10), List(0, 1), Nil)
    )
    assertEquals(TerminalView.marked(None, 0, 10).toList, Nil)
  }
