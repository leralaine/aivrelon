package forge

import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}

class TracesTest extends munit.FunSuite:
  // A writer of the same few parts of protobuf that a trace is made of.
  private def varint(value: Long): Array[Byte] =
    var left = value
    val out = ByteArrayOutputStream()
    while (left & ~0x7fL) != 0 do
      out.write(((left & 0x7f) | 0x80).toInt)
      left >>>= 7
    out.write(left.toInt)
    out.toByteArray
  private def bytes(number: Int, value: Array[Byte]) = varint((number << 3) | 2) ++ varint(value.length) ++ value
  private def text(number: Int, value: String) = bytes(number, value.getBytes("UTF-8"))
  private def fixed(number: Int, value: Long) = varint((number << 3) | 1) ++
    Array.tabulate(8)(index => (value >>> (8 * index)).toByte)
  private def attribute(key: String, value: String) = text(1, key) ++ bytes(2, text(1, value))

  private def message: Array[Byte] =
    val root = bytes(1, Array[Byte](1, 2)) ++ bytes(2, Array[Byte](10)) ++ text(5, "GET /orders") ++
      fixed(7, 1_000_000L) ++ fixed(8, 31_000_000L) ++
      bytes(9, attribute("code.function.name", "com.shop.Orders.list"))
    val child = bytes(1, Array[Byte](1, 2)) ++ bytes(2, Array[Byte](11)) ++ bytes(4, Array[Byte](10)) ++
      text(5, "SELECT orders") ++
      fixed(7, 2_000_000L) ++ fixed(8, 22_000_000L) ++ bytes(9, attribute("db.system", "postgresql")) ++
      bytes(15, varint(3 << 3) ++ varint(2))
    val resource = bytes(1, bytes(1, attribute("service.name", "shop"))) ++ bytes(2, bytes(2, child) ++ bytes(2, root))
    bytes(1, resource)

  test("a trace in protobuf is read into services, operations and a tree") {
    val spans = Traces.protobuf(message)
    assertEquals(spans.map(_.service).distinct, Vector("shop"))
    val tree = Traces.tree(spans)
    assertEquals(tree.map((depth, span) => depth -> span.name), Vector(0 -> "GET /orders", 1 -> "SELECT orders"))
    assertEquals(tree.head._2.source, Some("com.shop.Orders" -> Some("list")))
    val query = Traces.operations(spans).find(_.name == "SELECT orders").get
    assertEquals((query.average, query.failed, query.targets), (20.0, 1, Vector("postgresql")))
  }

  test("the receiver takes protobuf and JSON and refuses pages and nonsense") {
    val store = Traces.Store()
    val receiver = Traces.Receiver(store, 0)
    try
      val client = HttpClient.newHttpClient()
      def send(body: Array[Byte], kind: String, origin: Boolean = false): Int =
        val request = HttpRequest.newBuilder(URI.create(receiver.address + "/v1/traces")).header(
          "Content-Type",
          kind
        ).POST(HttpRequest.BodyPublishers.ofByteArray(body))
        if origin then request.header("Origin", "http://elsewhere.example")
        client.send(request.build(), HttpResponse.BodyHandlers.discarding()).statusCode
      assertEquals(send(message, "application/x-protobuf"), 200)
      val json =
        """{"resourceSpans":[{"scopeSpans":[{"spans":[{"traceId":"ab","spanId":"cd","name":"job","startTimeUnixNano":"1000000","endTimeUnixNano":"3000000","status":{"code":2}}]}]}]}"""
      assertEquals(send(json.getBytes("UTF-8"), "application/json"), 200)
      assertEquals(send(message, "application/x-protobuf", origin = true), 403)
      assertEquals(send(Array[Byte](1, 2, 3, 4), "application/x-protobuf"), 400)
      assertEquals(store.spans.size, 3)
      assertEquals(
        store.spans.find(_.name == "job").map(span => (span.service, span.millis, span.failed)),
        Some(("unknown", 2.0, true))
      )
    finally receiver.close()
  }
