package forge

import scala.collection.mutable

/** Pieces of code that stand in two or more places, line for line. Spaces at the ends, empty lines, comments, imports
  * and lines of brackets alone do not count. Renamed variables make lines differ.
  */
object Duplicates:
  /** Lines count from 0. */
  final case class Place(file: String, from: Int, to: Int)
  final case class Group(lines: Int, places: Vector[Place])

  private def lines(text: String): Vector[(String, Int)] =
    text.linesIterator.zipWithIndex.map((line, index) => line.trim -> index).filter { (line, _) =>
      line.exists(_.isLetterOrDigit) &&
      !Vector("//", "/*", "*", "#", "import ", "package ", "using ", "from ").exists(line.startsWith)
    }.toVector

  def find(files: Vector[(String, String)], least: Int = 6): Vector[Group] =
    val read = files.map((name, text) => name -> lines(text))
    val seen = mutable.LinkedHashMap.empty[Vector[String], Vector[(Int, Int)]]
    read.zipWithIndex.foreach { case ((_, found), file) =>
      found.map(_._1).sliding(least).zipWithIndex.filter(_._1.size == least).foreach((piece, at) =>
        seen(piece) = seen.getOrElse(piece, Vector.empty) :+ (file -> at)
      )
    }
    val covered = mutable.Set.empty[(Int, Int)]
    val groups = Vector.newBuilder[Group]
    read.indices.foreach { file =>
      read(file)._2.indices.dropRight(least - 1).foreach { at =>
        if !covered((file, at)) then
          // Places that do not lie over each other.
          val all = seen(read(file)._2.slice(at, at + least).map(_._1)).foldLeft(Vector.empty[(Int, Int)]) {
            (kept, place) =>
              if kept.lastOption.exists((other, start) => other == place._1 && place._2 < start + least) then kept
              else kept :+ place
          }.filterNot(covered)
          if all.size > 1 then
            var length = least
            def next(place: (Int, Int)) = read(place._1)._2.lift(place._2 + length).map(_._1)
            def apart = all.sliding(2).forall(pair => pair(0)._1 != pair(1)._1 || pair(1)._2 - pair(0)._2 > length)
            while apart && next(all.head).nonEmpty && all.forall(next(_) == next(all.head)) do length += 1
            all.foreach((other, start) => (start until start + length).foreach(line => covered += other -> line))
            groups += Group(
              length,
              all.map((other, start) =>
                Place(read(other)._1, read(other)._2(start)._2, read(other)._2(start + length - 1)._2)
              )
            )
      }
    }
    groups.result().sortBy(group => -group.lines * group.places.size)
