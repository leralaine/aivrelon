package forge

import scala.concurrent.duration.*

/** Who answers: the program of a maker (Claude, Codex, Kimi) found on this computer, or a model reached by its address.
  * Everything in aivrelon that asks an AI takes its provider from here (the assistant, the generated theme, review
  * comments, Battle and plugins), so a new kind of provider is added in one place.
  */
trait AiProvider:
  def name: String
  def capabilities: AiProvider.Capabilities
  def ask(text: String): AiRequest
  final def apply(text: String): AiRequest = ask(text)

object AiProvider:
  /** `files`: it may read the project by itself. `models`: the models it can be told to use, besides its usual one. */
  final case class Capabilities(files: Boolean, models: Vector[String])

  final case class Cli(kind: CliKind, path: String, model: Option[String], patience: Duration = 120.seconds)
      extends AiProvider:
    def name: String = kind.displayName + model.fold("")(" · " + _)
    def capabilities: Capabilities =
      Capabilities(files = true, models = if kind == CliKind.Claude then AiModels.usual else Vector.empty)
    def ask(text: String): AiRequest =
      AgentLedger.untagged(name, CliRunner.prompt(kind, path, text, timeout = patience, model = model))

  final case class Local(profile: LocalModel) extends AiProvider:
    def name: String = profile.name
    def capabilities: Capabilities = Capabilities(files = false, models = Vector.empty)
    def ask(text: String): AiRequest = AgentLedger.untagged(name, LocalAI.prompt(profile, text))

  /** The provider with this name: a profile of a local model first, then a program of a maker that is installed. */
  def find(name: String, locals: Seq[LocalModel], chosen: CliKind => Option[String]): Option[AiProvider] =
    locals.find(_.name == name).map(Local(_)).orElse(
      CliKind.values.find(_.displayName == name).flatMap(kind =>
        CliLocator.locate(kind, refresh = true).map(path => Cli(kind, path, chosen(kind)))
      )
    )

  /** Everyone who can be given a task now, for Battle. Claude stands there once for each of its usual models. */
  def all(locals: Seq[LocalModel], patience: Duration = 5.minutes): Vector[AiProvider] =
    locals.toVector.map(Local(_)) ++ CliKind.values.toVector.flatMap(kind =>
      CliLocator.locate(kind, refresh = true).toVector.flatMap(path =>
        (if kind == CliKind.Claude then None +: AiModels.usual.map(Some(_)) else Vector(None)).map(model =>
          Cli(kind, path, model, patience)
        )
      )
    )
