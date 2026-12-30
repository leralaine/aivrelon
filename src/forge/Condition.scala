package forge

/** A condition of a breakpoint for Java and Kotlin: a name or a field, alone or compared with a plain value. Python and
  * Node.js evaluate their conditions themselves, so there any expression works.
  */
object Condition:
  private val compared =
    """\s*(!?)\s*([\w$.\[\]]+)\s*(?:(==|!=|<=|>=|<|>)\s*("[^"]*"|'.'|-?\d+(?:\.\d+)?[LlFfDd]?|true|false|null))?\s*""".r

  /** Whether the program should stop. `read` gives the value at a path as the debugger shows it; a Left says why it
    * cannot.
    */
  def holds(text: String, read: String => Option[String]): Either[String, Boolean] = text match
    case compared(not, path, sign, wanted) =>
      read(path) match
        case None                        => Left(s"$path cannot be read here")
        case Some(value) if sign == null =>
          if value == "true" || value == "false" then Right((value == "true") != (not == "!"))
          else Left(s"$path is not true or false")
        case Some(_) if not == "!" => Left("Write != instead of ! with a comparison")
        case Some(value)           =>
          def number(of: String) = scala.util.Try(BigDecimal(
            of.stripSuffix("L").stripSuffix("l").stripSuffix("F").stripSuffix("f").stripSuffix("D").stripSuffix("d")
          )).toOption
          val literal = if wanted.startsWith("'") then wanted.drop(1).dropRight(1) else wanted
          sign match
            case "==" | "!=" =>
              val same =
                number(value).zip(number(literal)).fold(value.stripPrefix("'").stripSuffix("'") == literal)(_ == _)
              Right(same == (sign == "=="))
            case _ => number(value).zip(number(literal)).toRight(s"$path and $wanted are not both numbers").map {
                (a, b) =>
                  sign match
                    case "<"  => a < b
                    case ">"  => a > b
                    case "<=" => a <= b
                    case _    => a >= b
              }
    case _ => Left("Write a name, or a name compared with a value, like count > 3")
