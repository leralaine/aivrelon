package forge

import java.lang.foreign.{AddressLayout, Arena, FunctionDescriptor, Linker, MemorySegment, SymbolLookup, ValueLayout}
import java.lang.invoke.{MethodHandle, MethodHandles, MethodType}
import java.nio.file.{FileSystems, Files, Path, StandardWatchEventKinds, WatchKey}
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import scala.jdk.CollectionConverters.*
import scala.util.{Try, Using}

/** Tells when files of a folder change by another program: the system says so, nobody keeps asking the disk. On a Mac
  * by FSEvents (Java's own watcher there only asks again and again), elsewhere by Java's watcher, which uses the
  * system's.
  */
object Watcher:
  /** Changes inside these make no difference to the tree or to Git. */
  def matters(root: Path, changed: Path): Boolean =
    Try {
      val parts = root.relativize(changed).iterator.asScala.map(_.toString).toVector
      parts.headOption match
        case Some(".git") => parts.lift(1).forall(Set("HEAD", "index", "refs", "MERGE_HEAD", "packed-refs", "config"))
        case Some(".aivrelon") => parts.lift(1).contains("proposals")
        case _                 => !parts.exists(Set(".scala-build", ".bsp", "node_modules"))
    }.getOrElse(true)

  /** `changed` is called on a thread of its own, possibly often. None when the folder cannot be watched: it is still
    * read again when the window comes to the front.
    */
  def start(folder: Path, changed: () => Unit): Option[AutoCloseable] =
    Try(folder.toRealPath()).toOption.flatMap(root =>
      Try(if PlatformTools.mac then Events.start(root, changed) else Polled.start(root, changed)).toOption
    )

  private object Polled:
    private val most = 4000
    def start(root: Path, changed: () => Unit): AutoCloseable =
      val service = FileSystems.getDefault.newWatchService()
      val folders = ConcurrentHashMap[WatchKey, Path]()
      def add(folder: Path): Unit =
        if folders.size < most &&
          (folder == root ||
            matters(root, folder) && !Ignore.leftOut(root, root.relativize(folder).toString.replace('\\', '/') + "/"))
        then
          Try {
            folders.put(
              folder.register(
                service,
                StandardWatchEventKinds.ENTRY_CREATE,
                StandardWatchEventKinds.ENTRY_DELETE,
                StandardWatchEventKinds.ENTRY_MODIFY
              ),
              folder
            )
            Using.resource(Files.list(folder))(_.iterator.asScala.filter(Files.isDirectory(
              _,
              java.nio.file.LinkOption.NOFOLLOW_LINKS
            )).toVector).foreach(add)
          }
          ()
      val thread = Threads.unstarted(
        "watcher",
        () =>
          Try {
            add(root)
            while true do
              val key = service.take()
              Option(folders.get(key)).foreach { folder =>
                val found = key.pollEvents().asScala.toVector.flatMap(event =>
                  Option(event.context).collect { case name: Path => folder.resolve(name) }
                )
                found.filter(Files.isDirectory(_, java.nio.file.LinkOption.NOFOLLOW_LINKS)).foreach(add)
                if found.exists(matters(root, _)) then changed()
              }
              if !key.reset() then folders.remove(key)
          }
          ()
      )
      thread.start()
      () => service.close()

  private object Events:
    private val address: AddressLayout = ValueLayout.ADDRESS
    private val long = ValueLayout.JAVA_LONG
    private val int = ValueLayout.JAVA_INT
    private val linker = Linker.nativeLinker()
    private lazy val services =
      SymbolLookup.libraryLookup("/System/Library/Frameworks/CoreServices.framework/CoreServices", Arena.global())
    private lazy val system = SymbolLookup.libraryLookup("/usr/lib/libSystem.B.dylib", Arena.global())
    private def native(library: SymbolLookup, name: String, shape: FunctionDescriptor): MethodHandle =
      linker.downcallHandle(library.find(name).orElseThrow(), shape)
    private lazy val text =
      native(services, "CFStringCreateWithCString", FunctionDescriptor.of(address, address, address, int))
    private lazy val array =
      native(services, "CFArrayCreate", FunctionDescriptor.of(address, address, address, long, address))
    private lazy val release = native(services, "CFRelease", FunctionDescriptor.ofVoid(address))
    private lazy val create = native(
      services,
      "FSEventStreamCreate",
      FunctionDescriptor.of(address, address, address, address, address, long, ValueLayout.JAVA_DOUBLE, int)
    )
    private lazy val queue = native(system, "dispatch_queue_create", FunctionDescriptor.of(address, address, address))
    private lazy val onQueue =
      native(services, "FSEventStreamSetDispatchQueue", FunctionDescriptor.ofVoid(address, address))
    private lazy val begin =
      native(services, "FSEventStreamStart", FunctionDescriptor.of(ValueLayout.JAVA_BOOLEAN, address))
    private lazy val stop = native(services, "FSEventStreamStop", FunctionDescriptor.ofVoid(address))
    private lazy val invalidate = native(services, "FSEventStreamInvalidate", FunctionDescriptor.ofVoid(address))
    private lazy val free = native(services, "FSEventStreamRelease", FunctionDescriptor.ofVoid(address))

    private val watched = ConcurrentHashMap[java.lang.Long, (Path, () => Unit)]()
    private val numbers = AtomicLong()

    /** Called by the system. Nothing may be thrown back into it. */
    def heard(
      stream: MemorySegment,
      number: MemorySegment,
      count: Long,
      paths: MemorySegment,
      flags: MemorySegment,
      ids: MemorySegment
    ): Unit =
      // Nothing may leave the call of the system; what fails is noted once, so that a missed change can be traced.
      Problems.ignore("A change of files from macOS could not be read") {
        Option(watched.get(number.address)).foreach { (root, changed) =>
          val all = paths.reinterpret(count * address.byteSize)
          val some = (0L until count.min(200)).exists(i =>
            matters(root, Path.of(all.getAtIndex(address, i).reinterpret(65536).getString(0)))
          )
          if some || count > 200 then changed()
        }
      }

    // One entrance for every folder, never taken away: a late call of the system must find it.
    private lazy val entrance: MemorySegment =
      val shape = MethodType.methodType(
        classOf[Unit],
        classOf[MemorySegment],
        classOf[MemorySegment],
        java.lang.Long.TYPE,
        classOf[MemorySegment],
        classOf[MemorySegment],
        classOf[MemorySegment]
      )
      linker.upcallStub(
        MethodHandles.lookup().findVirtual(getClass, "heard", shape).bindTo(this),
        FunctionDescriptor.ofVoid(address, address, long, address, address, address),
        Arena.global()
      )

    def start(root: Path, changed: () => Unit): AutoCloseable =
      val number = numbers.incrementAndGet()
      Using.resource(Arena.ofConfined()) { arena =>
        val name = text.invokeWithArguments(
          MemorySegment.NULL,
          arena.allocateFrom(root.toString),
          Integer.valueOf(0x08000100)
        ).asInstanceOf[MemorySegment]
        val values = arena.allocate(address)
        values.set(address, 0, name)
        val list = array.invokeWithArguments(
          MemorySegment.NULL,
          values,
          java.lang.Long.valueOf(1),
          services.find("kCFTypeArrayCallBacks").orElseThrow()
        ).asInstanceOf[MemorySegment]
        // The number of the folder comes back with every call, in the place of a pointer of ours.
        val context = arena.allocate(5 * address.byteSize)
        context.set(address, address.byteSize, MemorySegment.ofAddress(number))
        watched.put(number, root -> changed)
        val stream = create.invokeWithArguments(
          MemorySegment.NULL,
          entrance,
          context,
          list,
          java.lang.Long.valueOf(-1L),
          java.lang.Double.valueOf(0.5),
          Integer.valueOf(0)
        ).asInstanceOf[MemorySegment]
        release.invokeWithArguments(list)
        release.invokeWithArguments(name)
        require(stream.address != 0, "The folder cannot be watched")
        onQueue.invokeWithArguments(
          stream,
          queue.invokeWithArguments(
            arena.allocateFrom("aivrelon.watcher"),
            MemorySegment.NULL
          ).asInstanceOf[MemorySegment]
        )
        require(
          begin.invokeWithArguments(stream).asInstanceOf[java.lang.Boolean].booleanValue,
          "The folder cannot be watched"
        )
        () => {
          if watched.remove(number) != null then
            stop.invokeWithArguments(stream)
            invalidate.invokeWithArguments(stream)
            free.invokeWithArguments(stream)
          ()
        }
      }
