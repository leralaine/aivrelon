package forge

import java.io.{ByteArrayInputStream, ByteArrayOutputStream}
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.nio.file.{Files, Path, StandardCopyOption}
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import javax.sound.sampled.{AudioFileFormat, AudioFormat, AudioInputStream, AudioSystem, TargetDataLine}
import scala.util.Using

/** Voice input where the system has no recognizer of its own: the microphone is recorded here and Whisper, a program on
  * this computer, writes the words. Nothing that was said leaves the computer. The only downloads are the program and
  * its model, after a yes.
  */
object Voice:
  import AiSetup.System

  /** A file that is taken from one fixed place and has to be exactly this one. */
  case class Download(name: String, url: String, size: Long, sha256: String):
    def megabytes: Long = math.round(size / 1e6)

  val model = Download(
    "ggml-large-v3-turbo-q5_0.bin",
    "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q5_0.bin",
    574041195L,
    "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2"
  )

  /** The build of the makers of whisper.cpp for Windows. */
  val windowsProgram = Download(
    "whisper-bin-x64.zip",
    "https://github.com/ggml-org/whisper.cpp/releases/download/b5907/whisper-bin-x64.zip",
    9168428L,
    "ecca07b277d943e9b9f4712856a144b857271a6b333104e511e1988e80db582b"
  )

  def folder(
    system: System = AiSetup.here,
    env: String => Option[String] = sys.env.get,
    home: Path = Path.of(sys.props("user.home"))
  ): Path =
    val data = system match
      case System.Windows => env("LOCALAPPDATA").fold(home.resolve("AppData/Local"))(Path.of(_))
      case System.Mac     => home.resolve("Library/Application Support")
      case System.Linux   => env("XDG_DATA_HOME").filter(_.nonEmpty).fold(home.resolve(".local/share"))(Path.of(_))
    data.resolve("aivrelon").resolve("voice")

  def modelFile(folder: Path): Option[Path] =
    Some(folder.resolve(model.name)).filter(file => Files.isRegularFile(file) && Files.size(file) == model.size)

  /** On Windows the program that aivrelon unpacked, elsewhere the one of the system. */
  def program(folder: Path, system: System, find: String => Option[String]): Option[Path] =
    val own = folder.resolve("whisper/Release/whisper-cli.exe")
    Option.when(system == System.Windows && Files.isRegularFile(own))(own).orElse(find("whisper-cli").map(Path.of(_)))

  /** The words come in the language that is spoken. The hint keeps English words inside Russian speech in Latin
    * letters.
    */
  def command(program: Path, model: Path, sound: Path, threads: Int): Vector[String] =
    Vector(
      program.toString,
      "-m",
      model.toString,
      "-f",
      sound.toString,
      "-l",
      "auto",
      "-nt",
      "-np",
      "-t",
      threads.max(1).toString,
      "--prompt",
      "Commit, pull request, backend, Java. Коммит в Git, pull request на backend."
    )

  /** Whisper writes a note in brackets for silence and noise. */
  def clean(output: String): String =
    output.linesIterator.map(_.replaceAll("\\[[^\\]]*\\]|\\*[^*]*\\*", "").trim).filter(line =>
      line.nonEmpty && !line.matches("\\(.*\\)")
    ).mkString(" ")

  def checksum(file: Path): String =
    val digest = MessageDigest.getInstance("SHA-256")
    Using.resource(Files.newInputStream(file)) { in =>
      val piece = new Array[Byte](1 << 20)
      Iterator.continually(in.read(piece)).takeWhile(_ >= 0).foreach(digest.update(piece, 0, _))
    }
    digest.digest().map(byte => f"${byte & 0xff}%02x").mkString

  /** Thrown when the person stops the download. Nothing of it is kept. */
  final class Stopped extends java.io.IOException("The download was stopped")

  /** Writes beside the target first, so that a half file is never taken for a whole one. A stopped download leaves no
    * part file.
    */
  def fetch(
    wanted: Download,
    folder: Path,
    progress: Int => Unit,
    stopped: () => Boolean = () => false,
    url: Option[String] = None
  ): Path =
    Files.createDirectories(folder)
    val part = folder.resolve(wanted.name + ".part")
    try
      if stopped() then throw Stopped()
      val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).build()
      val response = client.send(
        HttpRequest.newBuilder(URI.create(url.getOrElse(wanted.url))).header("User-Agent", "aivrelon").build(),
        HttpResponse.BodyHandlers.ofInputStream()
      )
      require(response.statusCode == 200, s"The download answered ${response.statusCode}")
      Using.resources(response.body(), Files.newOutputStream(part)) { (in, out) =>
        val piece = new Array[Byte](1 << 16)
        var done = 0L
        var shown = -1
        Iterator.continually(in.read(piece)).takeWhile(_ >= 0).foreach { read =>
          if stopped() then throw Stopped()
          out.write(piece, 0, read)
          done += read
          require(done <= wanted.size, "The download is larger than expected")
          val percent = (done * 100 / wanted.size).toInt
          if percent != shown then
            shown = percent
            progress(percent)
        }
      }
      require(checksum(part) == wanted.sha256, "The downloaded file is not the expected one. Nothing was kept")
      Files.move(part, folder.resolve(wanted.name), StandardCopyOption.REPLACE_EXISTING)
    finally Files.deleteIfExists(part)

  def unpack(archive: Path, target: Path): Unit =
    Using.resource(ZipInputStream(Files.newInputStream(archive))) { zip =>
      Iterator.continually(zip.getNextEntry).takeWhile(_ != null).filterNot(_.isDirectory).foreach { entry =>
        val file = target.resolve(entry.getName).normalize
        require(file.startsWith(target.normalize), "The archive writes outside of its folder")
        Files.createDirectories(file.getParent)
        Files.copy(zip, file, StandardCopyOption.REPLACE_EXISTING)
      }
    }

  private val format = AudioFormat(16000f, 16, 1, true, false)

  /** Two minutes. */
  private val longest = 16000 * 2 * 120

  /** Records from the moment it is made until `stop`. */
  final class Recorder(full: () => Unit):
    private val line: TargetDataLine = AudioSystem.getTargetDataLine(format)
    private val sound = ByteArrayOutputStream()
    @volatile private var running = true
    line.open(format)
    line.start()
    private val reader = Threads.daemon(
      "microphone",
      () =>
        val piece = new Array[Byte](3200)
        while running && sound.size < longest do
          val read = line.read(piece, 0, piece.length)
          if read > 0 then sound.write(piece, 0, read)
        if running then full()
    )

    def stop(): Array[Byte] =
      running = false
      line.stop()
      reader.join(2000)
      line.close()
      sound.toByteArray

  /** Shorter than half a second or all quiet: there is nothing to recognize. */
  def silent(samples: Array[Byte]): Boolean =
    samples.length < 16000 || samples.grouped(2).filter(_.length == 2).forall(pair =>
      math.abs(((pair(1) << 8) | (pair(0) & 0xff)).toShort.toInt) < 500
    )

  def wave(samples: Array[Byte], file: Path): Unit =
    AudioSystem.write(
      AudioInputStream(ByteArrayInputStream(samples), format, samples.length / 2),
      AudioFileFormat.Type.WAVE,
      file.toFile
    )
