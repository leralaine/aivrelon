package forge
package packs.javapack

import com.google.googlejavaformat.java.{Formatter, FormatterException, JavaFormatterOptions}

/** What the base reaches of the Java formatting pack, through [[PackLoader]]: the layout of google-java-format with
  * indents of four spaces (its AOSP style).
  */
object JavaGlue extends JavaPackCode:
  def layout(code: String): Either[String, String] =
    try
      Right(Formatter(
        JavaFormatterOptions.builder().style(JavaFormatterOptions.Style.AOSP).build()
      ).formatSourceAndFixImports(code))
    catch
      case error: FormatterException =>
        Left("Fix the mistake in the code first: " + Option(error.getMessage).flatMap(
          _.linesIterator.nextOption()
        ).getOrElse(""))
