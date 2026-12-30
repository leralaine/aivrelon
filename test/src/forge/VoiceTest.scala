package forge

import java.nio.file.{Files, Path}
import java.util.zip.{ZipEntry, ZipOutputStream}
import javax.sound.sampled.AudioSystem

class VoiceTest extends munit.FunSuite:
  import AiSetup.System
  private def temp = Files.createTempDirectory("voice")

  test("each system keeps the files in its own place") {
    val home = Path.of("/home/a")
    assertEquals(Voice.folder(System.Linux, _ => None, home), Path.of("/home/a/.local/share/aivrelon/voice"))
    assertEquals(Voice.folder(System.Windows, _ => Some("/data"), home), Path.of("/data/aivrelon/voice"))
  }
  test("notes about noise are not words") {
    assertEquals(
      Voice.clean(" Открой pull request.\n [BLANK_AUDIO]\n (музыка)\n *шум* Спасибо.\n"),
      "Открой pull request. Спасибо."
    )
  }
  test("silence and a tap are not speech, and the sound file can be read") {
    assert(Voice.silent(new Array[Byte](64000)))
    assert(Voice.silent(Array.fill[Byte](100)(100)))
    val loud = Array.tabulate[Byte](32000)(i => if i % 2 == 1 then 30 else 0)
    assert(!Voice.silent(loud))
    val file = temp.resolve("a.wav")
    Voice.wave(loud, file)
    assertEquals(AudioSystem.getAudioFileFormat(file.toFile).getFrameLength, 16000)
  }
  test("a file that is not the expected one is not kept") {
    val folder = temp
    val source = Files.writeString(temp.resolve("x"), "hello")
    val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/",
      exchange => {
        exchange.sendResponseHeaders(200, 5); exchange.getResponseBody.write("hello".getBytes); exchange.close()
      }
    )
    server.start()
    try
      val url = Some(s"http://127.0.0.1:${server.getAddress.getPort}/x")
      intercept[IllegalArgumentException](Voice.fetch(Voice.Download("x", "", 5, "00"), folder, _ => (), url = url))
      assertEquals(Files.list(folder).count(), 0L)
      val good = Voice.fetch(Voice.Download("x", "", 5, Voice.checksum(source)), folder, _ => (), url = url)
      assertEquals(Files.readString(good), "hello")
    finally server.stop(0)
  }

  test("a stopped download keeps no part file") {
    val folder = temp
    val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/",
      exchange => {
        exchange.sendResponseHeaders(200, 5); exchange.getResponseBody.write("hello".getBytes); exchange.close()
      }
    )
    server.start()
    try
      val url = Some(s"http://127.0.0.1:${server.getAddress.getPort}/x")
      intercept[Voice.Stopped](Voice.fetch(
        Voice.Download("x", "", 5, "00"),
        folder,
        _ => (),
        stopped = () => true,
        url = url
      ))
      assertEquals(Files.list(folder).count(), 0L)
    finally server.stop(0)
  }
  test("an archive cannot write outside of its folder") {
    val archive = temp.resolve("a.zip")
    val out = ZipOutputStream(Files.newOutputStream(archive))
    out.putNextEntry(ZipEntry("../bad")); out.write(1); out.close()
    intercept[IllegalArgumentException](Voice.unpack(archive, temp))
  }

  /** Runs only where sound is given: the voice checks on Linux, Windows and here do that. It downloads what a person
    * would.
    */
  test("real speech is written down with what aivrelon itself fetches") {
    assume(sys.env.contains("AIVRELON_VOICE_SOUND"))
    val folder = sys.env.get("AIVRELON_VOICE_FOLDER").fold(temp)(Path.of(_))
    if AiSetup.here == System.Windows then
      Voice.unpack(Voice.fetch(Voice.windowsProgram, folder, _ => ()), folder.resolve("whisper"))
    if Voice.modelFile(folder).isEmpty then Voice.fetch(Voice.model, folder, _ => ())
    val program = Voice.program(folder, AiSetup.here, PlatformTools.program).get
    sys.env("AIVRELON_VOICE_SOUND").split(java.io.File.pathSeparator).foreach { sound =>
      val command =
        Voice.command(program, Voice.modelFile(folder).get, Path.of(sound), Runtime.getRuntime.availableProcessors())
      val process = ProcessBuilder(command*).redirectError(ProcessBuilder.Redirect.INHERIT).start()
      val text = Voice.clean(String(process.getInputStream.readAllBytes(), "UTF-8"))
      println("Heard: " + text)
      assertEquals(process.waitFor(), 0)
      assert(text.length > 10, text)
    }
  }
  override val munitTimeout = scala.concurrent.duration.Duration(20, "min")
