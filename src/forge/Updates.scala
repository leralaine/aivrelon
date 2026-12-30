package forge

/** Which releases a copy of aivrelon follows. Each channel also takes the releases of the steadier ones. The order of
  * the cases is from the steadiest to the newest.
  */
enum UpdateChannel(val id: String, val title: String, val hint: String):
  case Lts
      extends UpdateChannel("lts", "LTS", "Long-term support: rare releases that are kept working for a long time.")
  case Stable extends UpdateChannel("stable", "Stable", "Every finished release, the LTS ones too.")
  case Rolling extends UpdateChannel(
        "rolling",
        "Rolling release",
        "Every change, as soon as it is published. On a Mac it is installed when you quit. Something may be broken."
      )
  def takes(released: UpdateChannel): Boolean = released.ordinal <= ordinal

object UpdateChannel:
  /** The channel kept in the settings; Stable until the user chooses. */
  def of(id: String): UpdateChannel = values.find(_.id == id).getOrElse(Stable)

/** A published release, read from its tag: `v1.4.0`, `v1.4.0-lts` or `v1.5.0-rolling`. */
final case class Release(version: (Int, Int, Int), channel: UpdateChannel, tag: String)

object Release:
  private val shape = "v(\\d{1,6})\\.(\\d{1,6})\\.(\\d{1,6})(-lts|-rolling)?".r
  def of(tag: String): Option[Release] = tag match
    case shape(major, minor, patch, suffix) =>
      val channel = Option(suffix).fold(UpdateChannel.Stable)(found => UpdateChannel.of(found.drop(1)))
      Some(Release((major.toInt, minor.toInt, patch.toInt), channel, tag))
    case _ => None

  /** The newest release that this channel takes, by the numbers of the version. */
  def newest(tags: Seq[String], channel: UpdateChannel): Option[Release] =
    tags.flatMap(of).filter(release => channel.takes(release.channel)).maxByOption(_.version)
