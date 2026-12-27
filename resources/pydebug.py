"""The debugger of aivrelon for Python. Needs nothing but Python itself.

usage: python pydebug.py <port> <project folder> (script <file> | module <name>) [arguments...]

Talks with aivrelon over a socket of this computer, one JSON object in a line. The output of the program stays its own.
Lines are counted from 1 here.
"""
import dis
import inspect
import json
import os
import queue
import runpy
import socket
import sys
import threading
import traceback

_SUSPENDS = {dis.opmap[name] for name in ("YIELD_VALUE", "YIELD_FROM") if name in dis.opmap}
_PAUSABLE = inspect.CO_GENERATOR | inspect.CO_COROUTINE | inspect.CO_ASYNC_GENERATOR
# Errors that only mean "no more" are not mistakes.
_QUIET = (StopIteration, StopAsyncIteration, GeneratorExit, SystemExit, KeyboardInterrupt)


class Debugger:
    def __init__(self, connection, root):
        self.connection = connection
        self.root = os.path.realpath(root) + os.sep
        self.points = {}
        self.errors = True
        self.conditions = {}
        # Cleared while one thread stands, so that the others wait at their next line.
        self.going = threading.Event()
        self.going.set()
        self.wanted_pause = False
        self.commands = queue.Queue()
        self.stopped_thread = None
        self.one_at_a_time = threading.Lock()
        self.writing = threading.Lock()
        self.own = {}
        self.local = threading.local()
        self.ready = threading.Event()

    def say(self, message):
        data = (json.dumps(message) + "\n").encode("utf-8", "replace")
        with self.writing:
            self.connection.sendall(data)

    def listen(self):
        reader = self.connection.makefile("r", encoding="utf-8")
        # A limit, so that a broken message cannot fill the memory of the program.
        for line in iter(lambda: reader.readline(1_000_000), ""):
            if not line.endswith("\n"):
                break
            message = json.loads(line)
            kind = message["cmd"]
            if kind == "points":
                path = os.path.realpath(message["file"])
                self.points[path] = set(message["lines"])
                self.conditions[path] = {int(at): text for at, text in message.get("conditions", {}).items()}
            elif kind == "errors":
                self.errors = message["on"]
            elif kind == "run":
                self.ready.set()
            elif kind == "pause":
                self.wanted_pause = self.stopped_thread is None
            elif self.stopped_thread is not None:
                self.commands.put(message)
            elif "req" in message:
                self.say({"event": "answer", "req": message["req"], "values": []})
        # aivrelon is gone, and nobody would continue a program that stands.
        os._exit(1)

    def path(self, code):
        """The file of a piece of code when it belongs to the project, else None."""
        name = code.co_filename
        if name not in self.own:
            real = os.path.realpath(name)
            inside = real.startswith(self.root) and not name.startswith("<")
            library = any(part in (".venv", "venv", "site-packages", "node_modules") for part in real[len(self.root):].split(os.sep))
            self.own[name] = real if inside and not library else None
        return self.own[name]

    def call(self, frame, event, arg):
        return self.line if self.path(frame.f_code) else None

    def line(self, frame, event, arg):
        state = self.local
        mode = getattr(state, "mode", None)
        if event == "line":
            if not self.going.is_set() and threading.get_ident() != self.stopped_thread:
                self.going.wait()
            reason = None
            if frame.f_lineno in self.points.get(self.path(frame.f_code), ()):
                reason = self.wanted(frame)
            if reason is not None:
                pass
            elif self.wanted_pause or mode == "into" or (mode == "over" and frame is state.frame):
                reason = ""
            if reason is not None:
                self.stop(frame, reason)
        elif event == "return" and mode in ("over", "out") and frame is state.frame:
            # An await or a yield also "returns", but the function goes on later.
            suspended = frame.f_code.co_flags & _PAUSABLE and frame.f_code.co_code[frame.f_lasti] in _SUSPENDS
            if not suspended:
                back = frame.f_back
                while back is not None and not self.path(back.f_code):
                    back = back.f_back
                state.mode = "over" if back is not None else None
                state.frame = back
        elif event == "exception" and self.errors and not issubclass(arg[0], _QUIET):
            seen = getattr(state, "seen", [])
            # The same error passes every caller; it is worth one stop.
            if not any(one is arg[1] for one in seen):
                state.seen = seen[-20:] + [arg[1]]
                try:
                    words = str(arg[1])
                except Exception:
                    words = ""
                self.stop(frame, arg[0].__name__ + (": " + words[:500] if words else ""))
        return self.line

    def wanted(self, frame):
        """Why a breakpoint stops here: "" when it does, None when its condition does not hold."""
        text = self.conditions.get(self.path(frame.f_code), {}).get(frame.f_lineno)
        if not text:
            return ""
        sys.settrace(None)
        try:
            return "" if eval(text, frame.f_globals, frame.f_locals) else None
        except BaseException as error:
            return "Condition failed: " + type(error).__name__ + ": " + str(error)[:300]
        finally:
            sys.settrace(self.call)

    def stop(self, frame, reason):
        sys.settrace(None)
        with self.one_at_a_time:
            self.wanted_pause = False
            state = self.local
            state.mode = None
            frames = []
            current = frame
            while current is not None and len(frames) < 60:
                if self.path(current.f_code):
                    frames.append(current)
                current = current.f_back
            self.opened = {}
            found = []
            for number, one in enumerate(frames):
                scopes = [["Local", self.keep(lambda f=one: self.names(f.f_locals))]]
                if one.f_code.co_name != "<module>":
                    scopes.append(["Global", self.keep(lambda f=one: self.names(f.f_globals))])
                name = getattr(one.f_code, "co_qualname", one.f_code.co_name)
                found.append({"id": str(number), "name": "(top level)" if name == "<module>" else name,
                              "file": self.path(one.f_code), "line": one.f_lineno, "scopes": scopes})
            self.stopped_thread = threading.get_ident()
            self.going.clear()
            self.say({"event": "paused", "frames": found, "reason": reason})
            # The thread that stands answers itself: some things, like a database connection, belong to it.
            while True:
                message = self.commands.get()
                kind = message["cmd"]
                if kind == "values":
                    opener = self.opened.get(message["id"])
                    self.say({"event": "answer", "req": message["req"], "values": self.safely(opener, [])})
                elif kind == "evaluate":
                    # The expression may need another thread, which must not wait for us.
                    self.going.set()
                    found_value = self.evaluate(frames, message)
                    self.going.clear()
                    self.say({"event": "answer", "req": message["req"], "values": [found_value]})
                elif kind in ("resume", "over", "into", "out"):
                    break
            self.stopped_thread = None
            self.going.set()
            self.say({"event": "running"})
            if kind == "into":
                state.mode = "into"
            elif kind == "over":
                state.mode, state.frame = "over", frame
            elif kind == "out":
                state.mode, state.frame = "out", frame
        sys.settrace(self.call)

    def safely(self, work, otherwise):
        try:
            return work() if work else otherwise
        except BaseException:
            return otherwise

    def evaluate(self, frames, message):
        text = message["text"]
        try:
            if message.get("frame") is None:
                return {"name": text, "value": "Stop at a line first", "more": None}
            frame = frames[int(message["frame"])]
            scope = dict(frame.f_globals)
            scope.update(frame.f_locals)
            return self.show(text, eval(text, scope))
        except BaseException as error:
            return {"name": text, "value": type(error).__name__ + ": " + str(error)[:500], "more": None}

    def keep(self, opener):
        key = str(len(self.opened))
        self.opened[key] = opener
        return key

    def names(self, variables):
        return [self.show(name, value) for name, value in list(variables.items())
                if not name.startswith("__") and not inspect.ismodule(value) and not inspect.isfunction(value) and not inspect.isclass(value)][:200]

    def show(self, name, value):
        more = None
        kind = type(value)
        try:
            if value is None or kind in (bool, int, float, complex):
                text = repr(value)
            elif kind in (str, bytes):
                text = repr(value[:2000])
            elif isinstance(value, dict):
                text = "%s · %d" % (kind.__name__, len(value))
                more = self.keep(lambda: [self.show(repr(key)[:100], one) for key, one in list(value.items())[:100]])
            elif isinstance(value, (list, tuple, set, frozenset)):
                text = "%s · %d" % (kind.__name__, len(value))
                more = self.keep(lambda: [self.show("[%d]" % index, one) for index, one in enumerate(list(value)[:100])])
            else:
                fields = dict(getattr(value, "__dict__", {}))
                for one in getattr(kind, "__slots__", ()):
                    if hasattr(value, one):
                        fields[one] = getattr(value, one)
                if fields:
                    text = kind.__name__
                    more = self.keep(lambda: self.names(fields))
                else:
                    text = repr(value)[:500]
        except BaseException:
            text = kind.__name__
        return {"name": name, "value": text, "more": more}


def main():
    port, root, mode, target = sys.argv[1:5]
    arguments = sys.argv[5:]
    connection = socket.create_connection(("127.0.0.1", int(port)))
    debugger = Debugger(connection, root)
    # aivrelon tells the program a secret, so that no other one is taken for it.
    debugger.say({"event": "hello", "token": os.environ.pop("AIVRELON_DEBUG", "")})
    threading.Thread(target=debugger.listen, daemon=True).start()
    debugger.ready.wait(30)
    if mode == "module":
        sys.path[0] = os.getcwd()
        sys.argv = [target] + arguments
    else:
        sys.path[0] = os.path.dirname(os.path.abspath(target))
        sys.argv = [target] + arguments
    threading.settrace(debugger.call)
    sys.settrace(debugger.call)
    try:
        if mode == "module":
            runpy.run_module(target, run_name="__main__", alter_sys=True)
        else:
            runpy.run_path(target, run_name="__main__")
    except SystemExit:
        raise
    except BaseException as error:
        sys.settrace(None)
        # Without the lines of the debugger itself.
        where = error.__traceback__
        while where is not None and (where.tb_frame.f_code.co_filename in (__file__, runpy.__file__) or where.tb_frame.f_code.co_filename.startswith("<frozen")):
            where = where.tb_next
        traceback.print_exception(type(error), error, where)
        sys.exit(1)
    finally:
        sys.settrace(None)
        threading.settrace(None)


if __name__ == "__main__":
    main()
