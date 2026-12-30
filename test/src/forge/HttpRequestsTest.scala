package forge

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets.UTF_8

class HttpRequestsTest extends munit.FunSuite:
  private val file = """@host = http://localhost:8000

### list
GET {{host}}/products
    ?limit=2
Accept: application/json

### add
POST {{host}}/products HTTP/1.1
Content-Type: application/json

{"name": "чай"}
### short
localhost:8000/health
"""

  test("the request around the cursor, with variables") {
    assertEquals(HttpRequests.at(file, 3).map(_.url), Right("http://localhost:8000/products?limit=2"))
    assertEquals(
      HttpRequests.at(file, 10),
      Right(HttpRequests.Request(
        "POST",
        "http://localhost:8000/products",
        Vector("Content-Type" -> "application/json"),
        "{\"name\": \"чай\"}"
      ))
    )
    assertEquals(
      HttpRequests.at(file, 13).map(request => request.method -> request.url),
      Right("GET" -> "http://localhost:8000/health")
    )
    assert(HttpRequests.at("GET {{nowhere}}/a", 0).isLeft)
    assert(HttpRequests.at("GET file:///etc/passwd", 0).isLeft)
    assert(HttpRequests.at("", 0).isLeft)
  }

  test("sends the request and shows the answer") {
    val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server.createContext(
      "/echo",
      exchange => {
        val body = exchange.getRequestBody.readAllBytes()
        val answer = s"""{"method":"${exchange.getRequestMethod}","got":${String(body, UTF_8)}}""".getBytes(UTF_8)
        exchange.getResponseHeaders.add("Content-Type", "application/json")
        exchange.sendResponseHeaders(201, answer.length)
        exchange.getResponseBody.write(answer)
        exchange.close()
      }
    )
    server.start()
    try
      val answer = HttpRequests.send(HttpRequests.Request(
        "POST",
        s"http://127.0.0.1:${server.getAddress.getPort}/echo",
        Vector.empty,
        "[1]"
      ))
      assert(answer.contains("201 · "), answer)
      assert(answer.contains("\"method\": \"POST\""), answer)
    finally server.stop(0)
  }
