package forge

import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import java.nio.file.{Files, StandardCopyOption}

/** The formatter of Kotlin. It is made for an older compiler than the one aivrelon reads code with, so it is kept in a
  * file of its own with its own compiler and loaded apart from everything else. The file comes with the Kotlin pack.
  */
object Ktfmt:
  private val name = "ktfmt-0.64.jar"

  private val resource = "/" + ContentPacks.kotlin.extras.head._1

  /** Where ktfmt is: among the resources of a build from the sources, or in the installed Kotlin pack. */
  def jar: Option[Either[String, java.nio.file.Path]] =
    if getClass.getResource(resource) != null then Some(Left(resource))
    else PackLoader.file(ContentPacks.kotlin, ContentPacks.kotlin.extras.head._2).map(Right(_))

  private lazy val formatter: (Object, java.lang.reflect.Method) =
    val file = jar.getOrElse(throw IllegalStateException(PackLoader.missing(ContentPacks.kotlin))) match
      case Right(file)    => file
      case Left(resource) =>
        scala.util.Using.resource(getClass.getResourceAsStream(resource)) { in =>
          val folder = Files.createDirectories(JvmHelp.home.resolve("lib"))
          val kept = folder.resolve(name)
          // The size tells a whole copy from a broken one.
          if !Files.isRegularFile(kept) || Files.size(kept) != 71428314L then
            val part = Files.createTempFile(folder, "ktfmt", ".part")
            Files.copy(in, part, StandardCopyOption.REPLACE_EXISTING)
            Files.move(part, kept, StandardCopyOption.REPLACE_EXISTING)
          kept
        }
    val loader = URLClassLoader(Array(file.toUri.toURL), ClassLoader.getPlatformClassLoader)
    val kind = loader.loadClass("com.facebook.ktfmt.format.Formatter")
    val style = kind.getField("KOTLINLANG_FORMAT").get(null)
    style -> kind.getMethods.find(method => method.getName == "format" && method.getParameterCount == 2).get

  /** Left holds the first line of what is wrong with the code; other failures are thrown. */
  def format(code: String): Either[String, String] =
    val (style, method) = formatter
    val thread = Thread.currentThread
    val before = thread.getContextClassLoader
    thread.setContextClassLoader(method.getDeclaringClass.getClassLoader)
    try Right(method.invoke(null, style, code).asInstanceOf[String])
    catch
      case error: InvocationTargetException =>
        error.getCause match
          case cause if cause.getClass.getSimpleName == "ParseError" =>
            Left(Problems.text(cause).linesIterator.nextOption().getOrElse(""))
          case cause => throw cause
    finally thread.setContextClassLoader(before)
