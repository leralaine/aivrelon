package forge

import java.util.concurrent.CompletableFuture
import java.util.prefs.Preferences
import scala.jdk.CollectionConverters.*

/** The look of aivrelon as a component of the window: the colours reach every window, the Darkness of a theme is kept
  * for it, the icon is the component's, and a theme an AI made is applied only with the person's yes.
  */
class AppAppearanceTest extends AppSuite:
  private val made = ThemeDefinition(
    "midnight-glass",
    "Midnight Glass",
    "dark",
    "#101218",
    "#181b24",
    "#f4f5f7",
    "#a9afbd",
    "#c6f45d",
    "#11141c"
  )

  private def answering(text: String): AiProvider = new AiProvider:
    def name = "Played"
    def capabilities = AiProvider.Capabilities(false, Vector.empty)
    def ask(prompt: String): AiRequest = new AiRequest:
      val result = CompletableFuture.completedFuture(CliResult(0, text, "", false, false))
      def cancel(): Unit = ()

  /** Its own state and settings, so the window's stay as they are. */
  private def appearance(provider: Option[AiProvider], yes: Boolean, relaid: () => Unit = () => ()) =
    val state = IdeState()
    val preferences = Preferences.userRoot().node("aivrelon-test-appearance-" + ProcessHandle.current.pid)
    preferences.clear()
    on(Appearance(
      state,
      preferences,
      ide.ui,
      () => Vector.empty,
      ide.setStatus,
      () => (),
      () => (),
      relaid,
      Appearance.Ai(() => false, () => provider, () => "same", (_, _) => yes),
      TaskQueue()
    )) -> (state, preferences)

  test("the window, the rail and About show the component's icon, and the window wears its colours") {
    assert(on(ide.appearance.icon.get()) != null, "no icon")
    assert(on(stage.getIcons.asScala.contains(ide.appearance.icon.get())), "the window has another icon")
    assert(on(ide.appearance.tokens).contains("-forge"), on(ide.appearance.tokens))
    val light = on(ide.root.getStyleClass.contains("theme-light"))
    assert(light || on(ide.root.getStyleClass.contains("theme-dark")))
  }

  test("a theme's Darkness is kept for that theme, and its original is forgotten") {
    val (look, (state, preferences)) = appearance(None, yes = true)
    on {
      look.listen()
      state.theme.set("Graphite")
      look.apply()
    }
    val original = on(look.originalDarkness)
    assertEquals(on(state.darkness.get()), original)
    on(look.changeDarkness(10))
    assertEquals(on(state.darkness.get()), (original + 10).min(100))
    assertEquals(Settings.darkness("Graphite", original)(preferences), (original + 10).min(100))
    on(state.darkness.set(original))
    assertEquals(Option(preferences.get(Settings.darkness("Graphite", original).key, null)), None)
    on(look.close())
  }

  test("a theme an AI made is applied with the person's yes and refused without it") {
    val (refused, _) = appearance(Some(answering(made.serialized)), yes = false)
    on(refused.generate("calm night"))
    waitFor("the answer is read")(!refused.generating && ide.state.status.get != "Generating a validated theme…")
    assertEquals(on(ide.state.status.get), "Theme not applied. Review AI permissions.")
    assertEquals(on(refused.custom), None)
    var relaid = 0
    val (look, (state, _)) = appearance(Some(answering(made.serialized)), yes = true, () => relaid += 1)
    on(look.generate("calm night"))
    waitFor("the theme is applied")(look.custom.nonEmpty)
    assertEquals(on(look.custom), Some(made))
    assertEquals(on(state.theme.get()), "Custom")
    assertEquals(on(ide.state.status.get), "Applied AI theme: Midnight Glass")
    assertEquals(relaid, 1)
    val (nobody, _) = appearance(None, yes = true)
    on(nobody.generate("calm night"))
    assertEquals(on(ide.state.status.get), "Choose an available AI provider")
    Seq(refused, look, nobody).foreach(one => on(one.close()))
  }
