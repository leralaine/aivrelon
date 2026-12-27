package forge

class UpdatesTest extends munit.FunSuite:
  test("each channel takes its own releases and the steadier ones") {
    val tags = Seq("v1.3.0", "v1.4.0-lts", "v1.4.1", "v1.10.0-rolling", "v1.9.0-rolling", "v2.0.0-beta", "latest")
    def newest(channel: UpdateChannel) = Release.newest(tags, channel).map(_.tag)
    assertEquals(newest(UpdateChannel.Lts), Some("v1.4.0-lts"))
    assertEquals(newest(UpdateChannel.Stable), Some("v1.4.1"))
    assertEquals(newest(UpdateChannel.Rolling), Some("v1.10.0-rolling"))
    assertEquals(Release.newest(Seq("v1.3.0"), UpdateChannel.Lts), None)
  }

  test("Stable is used until the user chooses") {
    assertEquals(UpdateChannel.of(""), UpdateChannel.Stable)
    UpdateChannel.values.foreach(channel => assertEquals(UpdateChannel.of(channel.id), channel))
  }
