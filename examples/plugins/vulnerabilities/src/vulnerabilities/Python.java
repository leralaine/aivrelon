package vulnerabilities;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/** requirements.txt and pyproject.toml (PEP 621 and Poetry), with poetry.lock or uv.lock for the whole tree. */
public final class Python extends Ecosystem {
    private final List<Path> environments = new ArrayList<>();

    Python(Path folder) { super(folder); }

    @Override
    public void cleanup() {
        for (Path environment : environments) {
            try (var all = Files.walk(environment)) {
                all.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
            } catch (IOException ignored) {
                // It is in the temporary folder, which the system empties.
            }
        }
        environments.clear();
    }

    public String title() { return "Python"; }
    public String osv() { return "PyPI"; }

    private Path requirements() { return folder.resolve("requirements.txt"); }
    private Path pyproject() { return folder.resolve("pyproject.toml"); }

    /** The locks are here so that undo puts them back too. */
    public List<Path> files() {
        return List.of(requirements(), pyproject(), folder.resolve("poetry.lock"), folder.resolve("uv.lock"));
    }

    private static final Pattern PINNED = Pattern.compile("(?m)^[ \\t]*([A-Za-z0-9][A-Za-z0-9._\\-]*)(\\[[^\\]]*\\])?[ \\t]*(==|>=|~=)[ \\t]*([0-9][A-Za-z0-9.+!\\-]*)");
    /** A requirement inside quotes, as PEP 621 writes it: "flask[async]>=2.0,<3". */
    private static final Pattern QUOTED = Pattern.compile("[\"'][ \\t]*([A-Za-z0-9][A-Za-z0-9._\\-]*)(\\[[^\\]]*\\])?[ \\t]*(==|>=|~=)[ \\t]*([0-9][A-Za-z0-9.+!\\-]*)");
    /** A line of Poetry: flask = "^2.0" or flask = { version = "~2.0", extras = [...] }. */
    private static final Pattern POETRY = Pattern.compile("(?m)^[ \\t]*\"?([A-Za-z0-9][A-Za-z0-9._\\-]*)\"?[ \\t]*=[ \\t]*(?:\\{[^}\\n]*?version[ \\t]*=[ \\t]*)?\"(\\^|~=?|==|>=)?[ \\t]*([0-9][A-Za-z0-9.+!\\-]*)");
    /** A header of a TOML table; [[arrays of tables]] are not one. */
    private static final Pattern HEADER = Pattern.compile("(?m)^[ \\t]*\\[([^\\[\\]\\n]+)\\][ \\t]*(#.*)?$");
    /** The start of an array of requirements: `test = [` and, in [project], `dependencies = [`. */
    private static final Pattern ARRAY = Pattern.compile("(?m)^[ \\t]*[\\w\"'.\\-]+[ \\t]*=[ \\t]*\\[");
    private static final Pattern DEPENDENCIES = Pattern.compile("(?m)^[ \\t]*dependencies[ \\t]*=[ \\t]*\\[");

    /** Where the array that starts at `from` ends: brackets inside quotes ("flask[async]") and comments do not count. */
    static int closing(String text, int from) {
        int depth = 1;
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '"' || c == '\'') {
                int end = text.indexOf(c, i + 1);
                if (end < 0) return text.length();
                i = end;
            } else if (c == '#') {
                int end = text.indexOf('\n', i);
                if (end < 0) return text.length();
                i = end;
            } else if (c == '[') depth++;
            else if (c == ']' && --depth == 0) return i;
        }
        return text.length();
    }

    /** Where the last value of the inside of an array ends (after a comma, if it has one): comments do not count. */
    static int lastValue(String inside) {
        int last = 0;
        for (int i = 0; i < inside.length(); i++) {
            char c = inside.charAt(i);
            if (c == '"' || c == '\'') {
                int end = inside.indexOf(c, i + 1);
                if (end < 0) return inside.length();
                i = end;
                last = end + 1;
            } else if (c == '#') {
                int end = inside.indexOf('\n', i);
                if (end < 0) break;
                i = end;
            } else if (!Character.isWhitespace(c)) last = i + 1;
        }
        return last;
    }

    /** Names of Python libraries differ only in signs and case. */
    static String plain(String name) {
        return name.toLowerCase(Locale.ROOT).replaceAll("[-_.]+", "-");
    }

    public static List<Model.Dep> written(String requirements) {
        List<Model.Dep> found = new ArrayList<>();
        Matcher matcher = PINNED.matcher(requirements);
        while (matcher.find()) found.add(new Model.Dep("PyPI", plain(matcher.group(1)), matcher.group(4), ""));
        return found;
    }

    /**
     * A part of pyproject.toml that holds requirements: `poetry` tells which of the two ways they are written, and
     * `runtime` whether it is what the project needs to run ([project] dependencies, [tool.poetry.dependencies]),
     * not an extra, a group or a dev table.
     */
    private record Part(int start, int end, boolean poetry, boolean runtime) { }

    private static boolean poetrySection(String name) {
        return name.equals("tool.poetry.dependencies") || name.equals("tool.poetry.dev-dependencies")
                || name.startsWith("tool.poetry.group.") && name.endsWith(".dependencies");
    }

    /**
     * The arrays `dependencies = [...]` of [project], every array of [project.optional-dependencies] and
     * [dependency-groups], and the tables of Poetry.
     */
    private static List<Part> parts(String toml) {
        List<Part> parts = new ArrayList<>();
        Matcher header = HEADER.matcher(toml);
        List<int[]> starts = new ArrayList<>();
        List<String> names = new ArrayList<>();
        while (header.find()) {
            starts.add(new int[] {header.start(), header.end()});
            names.add(header.group(1).strip());
        }
        for (int i = 0; i < names.size(); i++) {
            int from = starts.get(i)[1];
            int until = i + 1 < names.size() ? starts.get(i + 1)[0] : toml.length();
            String name = names.get(i);
            if (poetrySection(name)) parts.add(new Part(from, until, true, name.equals("tool.poetry.dependencies")));
            else if (name.equals("project") || name.equals("project.optional-dependencies") || name.equals("dependency-groups")) {
                Matcher array = (name.equals("project") ? DEPENDENCIES : ARRAY).matcher(toml).region(from, until);
                int after = from;
                while (after < until && array.find(after) && array.start() < until) {
                    int end = closing(toml, array.end());
                    parts.add(new Part(array.end(), end, false, name.equals("project")));
                    after = end + 1;
                    if (name.equals("project")) break;
                    array = ARRAY.matcher(toml).region(after, until);
                }
            }
        }
        return parts;
    }

    /** What pyproject.toml asks for with a version. Python itself, which Poetry lists, is not a library. */
    public static List<Model.Dep> declared(String toml) {
        List<Model.Dep> found = new ArrayList<>();
        for (Part part : parts(toml)) {
            Matcher matcher = (part.poetry() ? POETRY : QUOTED).matcher(toml).region(part.start(), part.end());
            while (matcher.find()) {
                String name = plain(matcher.group(1));
                String version = part.poetry() ? matcher.group(3) : matcher.group(4);
                if (!name.equals("python")) found.add(new Model.Dep("PyPI", name, version, ""));
            }
        }
        return found;
    }

    /** poetry.lock and uv.lock keep every library as [[package]] with its name and version. */
    public static List<Model.Dep> locked(String lock, Set<String> direct) {
        List<Model.Dep> found = new ArrayList<>();
        for (String block : lock.split("(?m)^\\[\\[package\\]\\]")) {
            Matcher name = Pattern.compile("(?m)^name[ \\t]*=[ \\t]*\"([^\"]+)\"").matcher(block);
            Matcher version = Pattern.compile("(?m)^version[ \\t]*=[ \\t]*\"([^\"]+)\"").matcher(block);
            // uv lists the project itself as an editable or virtual package.
            if (!name.find() || !version.find() || block.contains("editable = ") || block.contains("virtual = ")) continue;
            String plain = plain(name.group(1));
            found.add(new Model.Dep("PyPI", plain, version.group(1), direct.contains(plain) ? "" : "another library"));
        }
        return unique(found);
    }

    private String python() {
        for (String inside : List.of(".venv/bin/python", "venv/bin/python", ".venv/Scripts/python.exe", "venv/Scripts/python.exe"))
            if (Files.isRegularFile(folder.resolve(inside))) return folder.resolve(inside).toAbsolutePath().toString();
        return null;
    }

    /**
     * The environment of the project knows the whole tree; without one a lock file does; without that only the written
     * lines are known.
     */
    public List<Model.Dep> dependencies(Runner runner) throws IOException, InterruptedException {
        List<Model.Dep> written = new ArrayList<>(written(read(requirements())));
        written.addAll(declared(read(pyproject())));
        Set<String> direct = new HashSet<>();
        written.forEach(dep -> direct.add(dep.name()));
        String python = python();
        if (python != null) {
            Result result = runner.run(folder, List.of(python, "-m", "pip", "list", "--format=json", "--disable-pip-version-check"));
            int from = result.output().indexOf('[');
            if (result.ok() && from >= 0) {
                List<Model.Dep> found = new ArrayList<>();
                for (Object each : Json.list(Json.parse(result.output().substring(from, result.output().lastIndexOf(']') + 1)))) {
                    String name = plain(Json.text(Json.map(each).get("name")));
                    if (name.equals("pip") || name.equals("setuptools") || name.equals("wheel")) continue;
                    found.add(new Model.Dep("PyPI", name, Json.text(Json.map(each).get("version")), direct.contains(name) ? "" : "another library"));
                }
                return found;
            }
        }
        for (String lock : List.of("poetry.lock", "uv.lock")) {
            String text = read(folder.resolve(lock));
            if (!text.isEmpty()) return locked(text, direct);
        }
        return unique(written);
    }

    public static String changed(String requirements, List<Model.Change> changes, Set<String> done) {
        Map<String, String> versions = new HashMap<>();
        changes.forEach(change -> versions.put(plain(change.name()), change.to()));
        String result = replaced(requirements, PINNED.matcher(requirements), 4, found -> {
            String to = versions.get(plain(found.group(1)));
            if (to != null) done.add(plain(found.group(1)));
            return to;
        });
        StringBuilder added = new StringBuilder(result);
        for (Model.Change change : changes)
            if (!change.direct() && !done.contains(plain(change.name()))) {
                if (!added.isEmpty() && added.charAt(added.length() - 1) != '\n') added.append('\n');
                added.append(change.name()).append("==").append(change.to()).append('\n');
                done.add(plain(change.name()));
            }
        return added.toString();
    }

    /**
     * New versions in pyproject.toml, with the sign that was written. A library that another one brought is added to
     * [project] dependencies with ">=", so that pip takes at least the fixed version; Poetry gets a line of its own.
     */
    public static String changedPyproject(String toml, List<Model.Change> changes, Set<String> done) {
        Map<String, String> versions = new HashMap<>();
        changes.forEach(change -> versions.put(plain(change.name()), change.to()));
        List<Part> parts = parts(toml);
        // The forced versions go where the project lists what it needs to run, chosen by the name of the table, never
        // into an extra or a group that happens to come first. [project] wins over Poetry, which reads it too.
        Part forcedInto = parts.stream().filter(part -> part.runtime() && !part.poetry()).findFirst()
                .orElse(parts.stream().filter(Part::runtime).findFirst().orElse(null));
        StringBuilder out = new StringBuilder();
        int last = 0;
        int at = -1;
        for (Part part : parts) {
            String piece = toml.substring(part.start(), part.end());
            String changed = replaced(piece, (part.poetry() ? POETRY : QUOTED).matcher(piece), part.poetry() ? 3 : 4, found -> {
                String to = plain(found.group(1)).equals("python") ? null : versions.get(plain(found.group(1)));
                if (to != null) done.add(plain(found.group(1)));
                return to;
            });
            out.append(toml, last, part.start());
            if (part == forcedInto) at = out.length();
            out.append(changed);
            last = part.end();
        }
        String clean = out.append(toml.substring(last)).toString();
        List<Model.Change> forced = changes.stream().filter(change -> !change.direct() && !done.contains(plain(change.name()))).toList();
        if (forced.isEmpty() || forcedInto == null) return clean;
        StringBuilder added = new StringBuilder();
        if (forcedInto.poetry()) {
            int line = clean.indexOf('\n', at - 1);
            at = line < 0 ? clean.length() : line + 1;
            if (clean.charAt(at - 1) != '\n') added.append('\n');
            for (Model.Change change : forced) {
                added.append(change.name()).append(" = \">=").append(change.to()).append("\"\n");
                done.add(plain(change.name()));
            }
            return clean.substring(0, at) + added + clean.substring(at);
        }
        int end = closing(clean, at);
        String inside = clean.substring(at, end);
        boolean lines = inside.contains("\n");
        // The separator goes after the last value, not after a comment that follows it: "a" # pinned → "a", # pinned
        int valuesEnd = lastValue(inside);
        String values = inside.substring(0, valuesEnd);
        String comment = inside.substring(valuesEnd).stripTrailing();
        boolean empty = values.isBlank();
        StringBuilder body = new StringBuilder(values.endsWith(",") ? values.substring(0, values.length() - 1) : values);
        boolean first = true;
        for (Model.Change change : forced) {
            body.append(empty && body.toString().isBlank() ? "" : ",");
            if (first) body.append(comment);
            first = false;
            body.append(lines ? "\n    " : empty ? "" : " ")
                    .append('"').append(change.name()).append(">=").append(change.to()).append('"');
            done.add(plain(change.name()));
        }
        if (lines) body.append("\n");
        return clean.substring(0, at) + body + clean.substring(end);
    }

    public List<String> apply(List<Model.Change> changes, Runner runner) throws IOException {
        Set<String> done = new HashSet<>();
        if (Files.isRegularFile(pyproject())) {
            // A forced version goes into requirements.txt when there is one, otherwise into pyproject.toml.
            List<Model.Change> here = Files.isRegularFile(requirements()) ? changes.stream().filter(Model.Change::direct).toList() : changes;
            Files.writeString(pyproject(), changedPyproject(read(pyproject()), here, done));
        }
        if (Files.isRegularFile(requirements()) || !Files.isRegularFile(pyproject())) {
            // A direct library written in both files is changed in both: pip installs from requirements.txt.
            List<Model.Change> rest = changes.stream().filter(change -> change.direct() || !done.contains(plain(change.name()))).toList();
            Files.writeString(requirements(), changed(read(requirements()), rest, done));
        }
        return changes.stream().filter(change -> !done.contains(plain(change.name())))
                .map(change -> change.name() + ": no version in requirements.txt or pyproject.toml").toList();
    }

    /**
     * poetry.lock and uv.lock are brought in line with pyproject.toml first: a lock that still names the old versions
     * would install them again. It is a step of the build, so a new version that the lock cannot take (it needs a
     * newer Python than the project allows, say) fails the build and is named as the culprit.
     */
    List<List<String>> locks() {
        List<List<String>> found = new ArrayList<>();
        if (!Files.isRegularFile(pyproject())) return found;
        if (Files.isRegularFile(folder.resolve("poetry.lock"))) found.add(List.of("poetry", "lock"));
        if (Files.isRegularFile(folder.resolve("uv.lock"))) found.add(List.of("uv", "lock"));
        return found;
    }

    /** Installs into an environment of its own, so that the one of the project is not touched. */
    public List<List<String>> build() throws IOException {
        Path own = Files.createTempDirectory("aivrelon-venv-");
        environments.add(own);
        String python = python() != null ? python() : WINDOWS ? "python" : "python3";
        String inside = own.resolve(WINDOWS ? "Scripts/python.exe" : "bin/python").toString();
        List<String> install = Files.isRegularFile(requirements())
                ? List.of(inside, "-m", "pip", "install", "--disable-pip-version-check", "-r", "requirements.txt")
                : List.of(inside, "-m", "pip", "install", "--disable-pip-version-check", ".");
        List<List<String>> steps = new ArrayList<>(locks());
        steps.addAll(List.of(
                List.of(python, "-m", "venv", own.toString()),
                install,
                List.of(inside, "-m", "pip", "check"),
                List.of(inside, "-c", "import compileall,re,sys; sys.exit(0 if compileall.compile_dir('.', quiet=1, rx=re.compile(r'[/\\\\]([.]?venv|node_modules)[/\\\\]')) else 1)")));
        return steps;
    }
}
