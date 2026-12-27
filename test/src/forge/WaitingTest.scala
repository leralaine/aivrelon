package forge

import scala.concurrent.duration.*

class WaitingTest extends munit.FunSuite:
  test("waiting ends when it is done, given up or too long") {
    var asked = 0
    assert(Waiting.until(5.seconds, 1) { asked += 1; asked == 3 })
    assertEquals(asked, 3)
    assert(!Waiting.until(5.seconds, 1, givenUp = true)(false))
    assert(!Waiting.until(20.millis, 1)(false))
  }
