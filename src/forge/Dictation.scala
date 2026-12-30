package forge

import com.google.gson.JsonParser
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** One recognized word and the silence after it, in seconds. */
case class SpokenWord(text: String, pause: Double = 0)

enum DictationEvent:
  case Ready, Loading
  case Heard(text: String, isFinal: Boolean)

object Dictation:
  /** Reads one line printed by the native VoiceCapture helper. */
  def parse(line: String): Option[DictationEvent] = Try {
    val json = JsonParser.parseString(line).getAsJsonObject
    json.get("type").getAsString match
      case "ready"                   => Some(DictationEvent.Ready)
      case "loading"                 => Some(DictationEvent.Loading)
      case kind @ ("live" | "final") =>
        val words = json.getAsJsonArray("words").asScala.map(_.getAsJsonObject)
          .map(word => SpokenWord(word.get("t").getAsString, word.get("p").getAsDouble)).toVector
        val done = kind == "final"
        val text = if json.get("lang").getAsString.startsWith("ru") then russian(words, done) else english(words, done)
        Some(DictationEvent.Heard(text, done))
      case _ => None
  }.toOption.flatten

  /** Apple's recognizer punctuates English itself but often leaves out the last mark. */
  def english(words: Seq[SpokenWord], done: Boolean): String =
    val text = words.map(_.text).mkString(" ")
    if !done || text.isEmpty || !text.last.isLetterOrDigit then text
    else
      val sentence = text.split("(?<=[.!?])\\s+").last.toLowerCase
      text + (if englishQuestion.contains(sentence.takeWhile(_.isLetter)) then "?" else ".")

  /** Apple's recognizer does not punctuate Russian, so marks come from pauses and from the words themselves. Marks that
    * were spoken aloud ("запятая", "точка") are already in the words and are kept.
    */
  def russian(words: Seq[SpokenWord], done: Boolean): String =
    val plain = words.map(word => word.text.toLowerCase.filter(char => char.isLetterOrDigit || char == '-')).toVector
    val result = StringBuilder()
    var start = 0
    for index <- words.indices do
      val word = words(index).text
      if index > 0 then result.append(' ')
      result.append(if index == start then word.capitalize else word)
      val last = index == words.size - 1
      val marked = !word.lastOption.exists(char => char.isLetterOrDigit)
      if marked then
        if ".!?…".contains(word.last) then start = index + 1
      else if last then
        if done then result.append(ending(plain.slice(start, index + 1)))
      else if sentenceEnds(words, plain, start, index) then
        result.append(ending(plain.slice(start, index + 1)))
        start = index + 1
      else if comma(plain, start, index) then result.append(',')
    result.toString

  private val englishQuestion = Set(
    "why",
    "how",
    "what",
    "when",
    "where",
    "who",
    "which",
    "whose",
    "is",
    "are",
    "am",
    "do",
    "does",
    "did",
    "can",
    "could",
    "would",
    "should",
    "will",
    "has",
    "have",
    "was",
    "were"
  )
  private val greetings = Set(
    "привет",
    "здравствуйте",
    "здравствуй",
    "слушай",
    "слушайте",
    "спасибо",
    "кстати",
    "например",
    "во-первых",
    "во-вторых",
    "в-третьих"
  )
  private val asking = Set(
    "почему",
    "зачем",
    "отчего",
    "как",
    "что",
    "где",
    "куда",
    "откуда",
    "когда",
    "сколько",
    "кто",
    "чей",
    "чья",
    "чьё",
    "какой",
    "какая",
    "какое",
    "какие",
    "разве",
    "неужели"
  )
  private val openers = Set("а", "и", "но", "ну", "так", "вот", "или") ++ greetings
  private val joining =
    Set("и", "а", "но", "или", "да", "что", "чтобы", "если", "как", "когда", "где", "потому", "то", "либо", "ни", "не")
  private val prepositions = Set(
    "в",
    "во",
    "на",
    "с",
    "со",
    "к",
    "ко",
    "о",
    "об",
    "обо",
    "у",
    "за",
    "из",
    "изо",
    "от",
    "до",
    "по",
    "под",
    "над",
    "при",
    "для",
    "без",
    "про",
    "через",
    "между",
    "перед",
    "около",
    "после",
    "кроме",
    "вместо"
  )
  private val clause =
    Set("что", "чтобы", "если", "хотя", "пока", "поскольку", "зачем", "почему", "когда", "где", "куда", "откуда")
  private val particles = Set("даже", "только", "лишь")
  // After these verbs "как" and "сколько" start a clause: "покажи, как это работает".
  private val telling = Set(
    "покажи",
    "посмотри",
    "смотри",
    "объясни",
    "расскажи",
    "проверь",
    "скажи",
    "подскажи",
    "знаю",
    "знаешь",
    "понимаю",
    "понять",
    "видно",
    "вижу",
    "видишь",
    "помню",
    "напиши",
    "узнай",
    "неясно",
    "непонятно",
    "понятно"
  )

  private def relative(word: String): Boolean = word.startsWith("котор")

  private def sentenceEnds(words: Seq[SpokenWord], plain: Vector[String], start: Int, index: Int): Boolean =
    val pause = words(index).pause
    val next = plain(index + 1)
    if joining(plain(index)) || prepositions(plain(index)) || greetings(plain(index)) && index == start then false
    else if next == "то" || relative(next) || next == "чтобы" then false
    else if pause >= 0.6 then true
    else if pause >= 0.2 && !telling(plain(index)) then
      next == "почему" || next == "зачем" ||
      next == "если" && plain.slice(index + 2, index + 14).contains("то")
    else false

  private def comma(plain: Vector[String], start: Int, index: Int): Boolean =
    val word = plain(index)
    val next = plain(index + 1)
    def after(offset: Int): String = plain.lift(index + 1 + offset).getOrElse("")
    val first = index == start
    if first && greetings(word) then true
    else if joining(word) || particles(word) || prepositions(word) || first && openers(word) then false
    else if next == "а" || next == "но" then true
    else if next == "потому" && after(1) == "что" || next == "так" && after(1) == "как" then true
    else if next == "то" then plain.slice(start, index + 1).exists(Set("если", "когда", "раз"))
    else if word == "так" && (next == "что" || next == "чтобы") then true
    else if clause(next) || relative(next) then !(word == "вот" || word == "почти")
    else if particles(next) && (clause(after(1)) || relative(after(1))) then true
    else if prepositions(next) && relative(after(1)) then true
    else if next == "как" || next == "сколько" || next.startsWith("как") && asking(next) then telling(word)
    else false

  private def ending(sentence: Vector[String]): String =
    val body = sentence.dropWhile(openers)
    val first = body.headOption.getOrElse("")
    val question =
      if body.slice(1, 4).contains("ли") then true
      else if first == "когда" || first == "что" || first == "как" then body.size <= 9 && !body.contains("то")
      else asking(first)
    if question then "?" else "."
