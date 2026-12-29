package forge

/** What aivrelon really does for a language, as the settings tell it. */
object Abilities:
  def of(language: Language): String = LanguageSupport.of(language).abilities
