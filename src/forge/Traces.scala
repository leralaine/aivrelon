package forge

import com.google.gson.{JsonElement, JsonObject, JsonParser}
import com.sun.net.httpserver.{HttpExchange, HttpServer}
import java.net.{InetAddress, InetSocketAddress}
import java.nio.charset.StandardCharsets.UTF_8
import scala.collection.mutable
import scala.jdk.CollectionConverters.*
import scala.util.Try

/** Traces of a running program, sent by OpenTelemetry to this computer: protobuf, the usual form, or JSON. */
object Traces:
  case class Span(
    trace: String,
    id: String,
    parent: String,
    service: String,
    name: String,
    start: Long,
    end: Long,
    failed: Boolean,
    attributes: Map[String, String]
  ):
    def millis: Double = (end - start) / 1e6

    /** What the call went to, when the trace says it. */
    def target: Option[String] =
      attributes.get("db.system.name").orElse(attributes.get("db.system")).orElse(attributes.get("messaging.system"))

    /** The class and method the trace names, if it names them. */
    def source: Option[(String, Option[String])] =
      attributes.get("code.function.name").map { full =>
        val at = full.lastIndexOf('.')
        if at < 0 then full -> None else full.take(at) -> Some(full.drop(at + 1))
      }.orElse(attributes.get("code.namespace").map(_ -> attributes.get("code.function")))

  case class Operation(
    service: String,
    name: String,
    calls: Int,
    failed: Int,
    average: Double,
    longest: Double,
    targets: Vector[String]
  )

  val most = 5000

  /** Characters of names and attributes kept at most: many large spans must not fill the memory. */
  private val room = 32L * 1024 * 1024
  private def weight(span: Span): Long = span.name.length +
    span.attributes.iterator.map((key, value) => key.length + value.length.toLong).sum
  private val largest = 4 * 1024 * 1024

  /** The last spans that came. */
  final class Store:
    private val kept = mutable.Queue.empty[Span]
    private var changes = 0L
    private var held = 0L
    def add(spans: Vector[Span]): Unit = synchronized {
      kept ++= spans
      held += spans.iterator.map(weight).sum
      while kept.size > most || held > room && kept.size > 1 do held -= weight(kept.dequeue())
      if spans.nonEmpty then changes += 1
    }
    def spans: Vector[Span] = synchronized(kept.toVector)
    def version: Long = synchronized(changes)
    def clear(): Unit = synchronized { kept.clear(); held = 0; changes += 1 }

  def operations(spans: Vector[Span]): Vector[Operation] =
    spans.groupBy(span => span.service -> span.name).toVector.map { case ((service, name), found) =>
      Operation(
        service,
        name,
        found.size,
        found.count(_.failed),
        found.map(_.millis).sum / found.size,
        found.map(_.millis).max,
        found.flatMap(_.target).distinct
      )
    }.sortBy(one => (one.service, -one.average))

  /** The spans of one request under each other, each with how deep it is. A span whose parent did not come is a root.
    */
  def tree(spans: Vector[Span]): Vector[(Int, Span)] =
    val ids = spans.map(_.id).toSet
    val under =
      spans.sortBy(_.start).groupBy(span => if ids(span.parent) && span.parent != span.id then span.parent else "")
    val seen = mutable.Set.empty[String]
    def walk(parent: String, depth: Int): Vector[(Int, Span)] =
      under.getOrElse(parent, Vector.empty).flatMap(span =>
        if seen.add(span.id) then (depth -> span) +: walk(span.id, depth + 1) else Vector.empty
      )
    walk("", 0)

  // Protobuf, only as much of it as a trace needs.

  private case class Field(number: Int, value: Long, bytes: Array[Byte])

  private def fields(data: Array[Byte]): Vector[Field] =
    var at = 0
    def byte(): Int = { val one = data(at) & 0xff; at += 1; one }
    def varint(): Long =
      var result = 0L
      var shift = 0
      var one = byte()
      while (one & 0x80) != 0 do
        result |= (one & 0x7fL) << shift
        shift += 7
        require(shift < 64)
        one = byte()
      result | (one.toLong << shift)
    def fixed(size: Int): Long = (0 until size).foldLeft(0L)((result, index) => result | (byte().toLong << (8 * index)))
    val found = Vector.newBuilder[Field]
    while at < data.length do
      val key = varint()
      val number = (key >>> 3).toInt
      (key & 7).toInt match
        case 0 => found += Field(number, varint(), Array.emptyByteArray)
        case 1 => found += Field(number, fixed(8), Array.emptyByteArray)
        case 2 =>
          val length = varint()
          require(length >= 0 && length <= data.length - at)
          found += Field(number, 0, data.slice(at, at + length.toInt))
          at += length.toInt
        case 5     => found += Field(number, fixed(4), Array.emptyByteArray)
        case other => throw IllegalArgumentException("Not a trace")
    found.result()

  private def all(of: Vector[Field], number: Int) = of.filter(_.number == number).map(_.bytes)
  private def one(of: Vector[Field], number: Int) = of.find(_.number == number)
  private def string(of: Vector[Field], number: Int) = one(of, number).fold("")(found => String(found.bytes, UTF_8))
  private def hex(of: Vector[Field], number: Int) =
    one(of, number).fold("")(_.bytes.map(byte => f"${byte & 0xff}%02x").mkString)

  private val longest = 2000

  private def pairs(found: Vector[Array[Byte]], depth: Int): Vector[(String, String)] =
    found.map(fields).flatMap { pair =>
      one(pair, 2).map(value => fields(value.bytes)).flatMap(_.headOption).map(value =>
        string(pair, 1).take(200) -> written(value, depth)
      )
    }

  /** A value of an attribute as text; lists and sets of keys too, a few levels deep. */
  private def written(value: Field, depth: Int): String = (value.number match
    case 1              => String(value.bytes, UTF_8)
    case 2              => (value.value != 0).toString
    case 4              => java.lang.Double.longBitsToDouble(value.value).toString
    case 5 if depth < 4 =>
      all(fields(value.bytes), 1).flatMap(fields(_).headOption).map(written(_, depth + 1)).mkString("[", ", ", "]")
    case 6 if depth < 4 =>
      pairs(all(fields(value.bytes), 1), depth + 1).map((key, one) => key + "=" + one).mkString("{", ", ", "}")
    case 7     => value.bytes.take(64).map(byte => f"${byte & 0xff}%02x").mkString
    case 5 | 6 => "…"
    case _     => value.value.toString
  ).take(longest)

  private def attributes(of: Vector[Field], number: Int): Map[String, String] =
    pairs(all(of, number).take(128), 0).toMap

  def protobuf(data: Array[Byte]): Vector[Span] =
    all(fields(data), 1).map(fields).flatMap { resource =>
      val service = all(
        resource,
        1
      ).map(fields).map(attributes(_, 1)).headOption.flatMap(_.get("service.name")).getOrElse("unknown")
      all(resource, 2).map(fields).flatMap(scope => all(scope, 2).map(fields)).map { span =>
        Span(
          hex(span, 1),
          hex(span, 2),
          hex(span, 4),
          service,
          string(span, 5).take(longest),
          one(span, 7).fold(0L)(_.value),
          one(span, 8).fold(0L)(_.value),
          one(span, 15).map(found => fields(found.bytes)).flatMap(one(_, 3)).exists(_.value == 2),
          attributes(span, 9)
        )
      }
    }

  def json(text: String): Vector[Span] =
    def list(of: JsonObject, name: String): Vector[JsonObject] =
      Option(of.getAsJsonArray(name)).fold(Vector.empty[JsonObject])(_.asScala.toVector.map(_.getAsJsonObject))
    def word(of: JsonObject, name: String): String = Option(of.get(name)).fold("")(_.getAsString)
    def values(of: JsonObject): Map[String, String] = list(of, "attributes").take(128).flatMap { pair =>
      Option(pair.getAsJsonObject("value")).flatMap(_.entrySet.asScala.headOption).map(entry =>
        word(pair, "key").take(200) -> Try(entry.getValue.getAsString).getOrElse(entry.getValue.toString).take(longest)
      )
    }.toMap
    list(JsonParser.parseString(text).getAsJsonObject, "resourceSpans").flatMap { resource =>
      val service =
        Option(resource.getAsJsonObject("resource")).map(values).flatMap(_.get("service.name")).getOrElse("unknown")
      list(resource, "scopeSpans").flatMap(list(_, "spans")).map { span =>
        val status: Option[JsonElement] =
          Option(span.getAsJsonObject("status")).flatMap(found => Option(found.get("code")))
        Span(
          word(span, "traceId"),
          word(span, "spanId"),
          word(span, "parentSpanId"),
          service,
          word(span, "name").take(longest),
          Option(span.get("startTimeUnixNano")).fold(0L)(_.getAsLong),
          Option(span.get("endTimeUnixNano")).fold(0L)(_.getAsLong),
          status.exists(code => code.getAsString == "2" || code.getAsString == "STATUS_CODE_ERROR"),
          values(span)
        )
      }
    }

  /** Listens on this computer only. Pages of a browser are refused, so that a site cannot write into the map. */
  final class Receiver(store: Store, port: Int = 4318) extends AutoCloseable:
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress, port), 0)
    server.createContext("/v1/traces", exchange => handle(exchange))
    server.start()
    def address: String = s"http://127.0.0.1:${server.getAddress.getPort}"

    private def handle(exchange: HttpExchange): Unit =
      try
        val status =
          if exchange.getRequestMethod != "POST" then 405
          else if exchange.getRequestHeaders.containsKey("Origin") then 403
          else
            val raw = exchange.getRequestBody.readNBytes(largest + 1)
            val packed = Option(exchange.getRequestHeaders.getFirst("Content-Encoding")).contains("gzip")
            val body = if packed && raw.length <= largest then
              java.util.zip.GZIPInputStream(java.io.ByteArrayInputStream(raw)).readNBytes(largest + 1)
            else raw
            val kind = Option(exchange.getRequestHeaders.getFirst("Content-Type")).getOrElse("")
            if body.length > largest then 413
            else
              Try(if kind.startsWith("application/json") then json(String(body, UTF_8)) else protobuf(body)).fold(
                _ => 400,
                spans => { store.add(spans); 200 }
              )
        // The empty answer is a whole answer in both forms.
        val answer =
          if Option(exchange.getRequestHeaders.getFirst("Content-Type")).exists(_.startsWith("application/json")) then
            "{}".getBytes(UTF_8)
          else Array.emptyByteArray
        exchange.sendResponseHeaders(status, if answer.isEmpty then -1 else answer.length)
        if answer.nonEmpty then exchange.getResponseBody.write(answer)
      finally exchange.close()

    def close(): Unit = server.stop(0)
