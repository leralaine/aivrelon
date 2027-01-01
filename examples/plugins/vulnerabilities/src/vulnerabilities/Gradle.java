package vulnerabilities;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

public final class Gradle extends Ecosystem {
    Gradle(Path folder) { super(folder); }

    public String title() { return "Gradle"; }
    public String osv() { return "Maven"; }

    private String gradle() { return tool(folder, "gradlew", WINDOWS ? "gradle.bat" : "gradle"); }

    /** ":app" for every project that settings include, and "" for the root. */
    private List<String> projects() throws IOException {
        List<String> found = new ArrayList<>(List.of(""));
        String settings = read(folder.resolve("settings.gradle")) + "\n" + read(folder.resolve("settings.gradle.kts"));
        Matcher include = Pattern.compile("(?m)^\\s*include\\b([^\\n]*)").matcher(settings);
        while (include.find()) {
            Matcher name = Pattern.compile("[\"']:?([\\w:.\\-]+)[\"']").matcher(include.group(1));
            while (name.find()) found.add(":" + name.group(1));
        }
        return found;
    }

    @Override
    public boolean treeFollowsFiles() { return true; }

    public List<Path> files() {
        List<Path> found = new ArrayList<>();
        try {
            for (String project : projects()) {
                Path at = folder.resolve(project.replaceFirst("^:", "").replace(':', '/'));
                for (String name : List.of("build.gradle", "build.gradle.kts")) if (Files.isRegularFile(at.resolve(name))) found.add(at.resolve(name));
            }
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
        Path catalog = folder.resolve("gradle/libs.versions.toml");
        if (Files.isRegularFile(catalog)) found.add(catalog);
        if (found.stream().noneMatch(p -> p.startsWith(folder) && p.getFileName().toString().startsWith("build.gradle") && p.getParent().equals(folder)))
            found.add(folder.resolve("build.gradle"));
        return found;
    }

    /**
     * Every runtime classpath of every project (a Kotlin Multiplatform project has jvmRuntimeClasspath and no
     * runtimeClasspath, an Android one has one per variant), with the plugins the build files ask for by version: the
     * Spring Boot plugin decides the versions the scripts do not write.
     */
    public List<Model.Dep> dependencies(Runner runner) throws IOException, InterruptedException {
        List<Model.Dep> found = new ArrayList<>();
        for (String project : projects()) {
            Result result = runner.run(folder, List.of(gradle(), "-q", project + ":dependencies"));
            if (result.ok()) found.addAll(tree(result.output()));
            else if (!project.isEmpty() || projects().size() == 1) throw new IOException("Gradle cannot list the dependencies"
                    + (project.isEmpty() ? "" : " of " + project) + ":\n" + tail(result.output(), 15));
        }
        Path catalog = folder.resolve("gradle/libs.versions.toml");
        for (Path file : files())
            if (Files.isRegularFile(file)) found.addAll(file.equals(catalog) ? catalogPlugins(read(file)) : plugins(read(file)));
        return unique(found);
    }

    /** The name of the artifact that stands for a plugin in a repository. */
    static String marker(String id) {
        return id + ":" + id + ".gradle.plugin";
    }

    private static final Pattern PLUGIN = Pattern.compile("\\bid\\s*\\(?\\s*([\"'])([\\w.\\-]+)\\1\\s*\\)?\\s+version\\s*\\(?\\s*([\"'])(\\d[^\"']*)\\3");

    /** Plugins with a version in a build script: id 'org.springframework.boot' version '3.2.0'. */
    public static List<Model.Dep> plugins(String script) {
        List<Model.Dep> found = new ArrayList<>();
        Matcher matcher = PLUGIN.matcher(script);
        while (matcher.find()) found.add(new Model.Dep("Maven", marker(matcher.group(2)), matcher.group(4), ""));
        return found;
    }

    /** The lines of one [table] of a version catalog. */
    private static String table(String toml, String name) {
        Matcher header = Pattern.compile("(?m)^\\s*\\[" + Pattern.quote(name) + "\\]\\s*$").matcher(toml);
        if (!header.find()) return "";
        Matcher next = Pattern.compile("(?m)^\\s*\\[").matcher(toml);
        return toml.substring(header.end(), next.find(header.end()) ? next.start() : toml.length());
    }

    /** Plugins of the [plugins] table of a version catalog, with their own version or one of [versions]. */
    public static List<Model.Dep> catalogPlugins(String toml) {
        Map<String, String> versions = new HashMap<>();
        Matcher version = Pattern.compile("(?m)^\\s*([\\w.\\-]+)\\s*=\\s*\"([^\"]+)\"").matcher(table(toml, "versions"));
        while (version.find()) versions.put(version.group(1), version.group(2));
        List<Model.Dep> found = new ArrayList<>();
        Matcher entry = Pattern.compile("(?m)^\\s*[\\w.\\-]+\\s*=\\s*\\{([^}\\n]*)\\}").matcher(table(toml, "plugins"));
        while (entry.find()) {
            Matcher id = Pattern.compile("id\\s*=\\s*\"([^\"]+)\"").matcher(entry.group(1));
            Matcher reference = Pattern.compile("version\\.ref\\s*=\\s*\"([^\"]+)\"").matcher(entry.group(1));
            Matcher own = Pattern.compile("version\\s*=\\s*\"([^\"]+)\"").matcher(entry.group(1));
            String written = reference.find() ? versions.get(reference.group(1)) : own.find() ? own.group(1) : null;
            if (id.find() && written != null && !written.isEmpty() && Character.isDigit(written.charAt(0)))
                found.add(new Model.Dep("Maven", marker(id.group(1)), written, ""));
        }
        return found;
    }

    private static final Pattern LINE = Pattern.compile("^((?:[| ]    )*)[+\\\\]--- ([^\\s:]+):([^\\s:]+)(?::(\\{[^}]*\\}|[^\\s]+))?(?: -> (?:[^\\s:]+:[^\\s:]+:)?([^\\s]+))?");
    /** The first line of a configuration: "runtimeClasspath - Runtime classpath of source set 'main'." */
    private static final Pattern CONFIGURATION = Pattern.compile("^([A-Za-z][\\w\\-]*)( - .*)?$");

    /** The runtime classpaths in the output of `gradle dependencies`; output without headers is read whole. */
    public static List<Model.Dep> tree(String output) {
        List<Model.Dep> found = new ArrayList<>();
        String direct = "";
        boolean runtime = true;
        for (String line : output.lines().toList()) {
            Matcher configuration = CONFIGURATION.matcher(line);
            if (configuration.matches()) {
                runtime = configuration.group(1).toLowerCase(Locale.ROOT).endsWith("runtimeclasspath");
                continue;
            }
            // A constraint (c) asks for nothing by itself, and (n) was not resolved.
            if (!runtime || line.endsWith(" (c)") || line.endsWith(" (n)")) continue;
            // A project of the build brings libraries too.
            if (line.startsWith("+--- project ") || line.startsWith("\\--- project ")) direct = line.substring(5).replace(" (*)", "").trim();
            Matcher matcher = LINE.matcher(line);
            if (!matcher.find()) continue;
            String name = matcher.group(2) + ":" + matcher.group(3);
            boolean first = matcher.group(1).isEmpty();
            if (first) direct = name;
            String version = matcher.group(5) != null ? matcher.group(5) : matcher.group(4);
            if (version == null || matcher.group(2).equals("project") || !Character.isDigit(version.charAt(0))) continue;
            found.add(new Model.Dep("Maven", name, version, first ? "" : direct));
        }
        return unique(found);
    }

    /** New versions in a build script: "group:name:version" written as one text. */
    public static String changedScript(String script, Map<String, String> versions, Set<String> done) {
        Matcher matcher = Pattern.compile("([\"'])([\\w.\\-]+:[\\w.\\-]+):(\\d[\\w.\\-+]*)(?=(?::[\\w\\-]+)?(?:@\\w+)?\\1)").matcher(script);
        String libraries = replaced(script, matcher, 3, found -> {
            String to = versions.get(found.group(2));
            if (to != null) done.add(found.group(2));
            return to;
        });
        return replaced(libraries, PLUGIN.matcher(libraries), 4, found -> {
            String to = versions.get(marker(found.group(2)));
            if (to != null) done.add(marker(found.group(2)));
            return to;
        });
    }

    /** New versions in a version catalog, written beside the library or under [versions]. */
    public static String changedCatalog(String toml, Map<String, String> versions, Set<String> done) {
        Map<String, String> references = new HashMap<>();
        Matcher library = Pattern.compile("(?m)^\\s*[\\w.\\-]+\\s*=\\s*\\{[^}\\n]*\\}").matcher(toml);
        List<int[]> places = new ArrayList<>();
        List<String> values = new ArrayList<>();
        while (library.find()) {
            String entry = library.group();
            Matcher module = Pattern.compile("module\\s*=\\s*\"([^\"]+)\"").matcher(entry);
            Matcher group = Pattern.compile("group\\s*=\\s*\"([^\"]+)\"\\s*,\\s*name\\s*=\\s*\"([^\"]+)\"").matcher(entry);
            Matcher plugin = Pattern.compile("\\bid\\s*=\\s*\"([^\"]+)\"").matcher(entry);
            String name = module.find() ? module.group(1) : group.find() ? group.group(1) + ":" + group.group(2)
                    : plugin.find() ? marker(plugin.group(1)) : null;
            String to = name == null ? null : versions.get(name);
            if (to == null) continue;
            Matcher reference = Pattern.compile("version\\.ref\\s*=\\s*\"([^\"]+)\"").matcher(entry);
            Matcher own = Pattern.compile("version\\s*=\\s*\"([^\"]+)\"").matcher(entry);
            if (reference.find()) {
                references.put(reference.group(1), to);
                done.add(name);
            } else if (own.find()) {
                places.add(new int[] {library.start() + own.start(1), library.start() + own.end(1)});
                values.add(to);
                done.add(name);
            }
        }
        StringBuilder out = new StringBuilder(toml);
        for (int i = places.size() - 1; i >= 0; i--) out.replace(places.get(i)[0], places.get(i)[1], values.get(i));
        // A library may also be written as one text: guava = "com.google.guava:guava:32.0.0-jre".
        Matcher text = Pattern.compile("(?m)^\\s*[\\w.\\-]+\\s*=\\s*([\"'])([\\w.\\-]+:[\\w.\\-]+):([^\"'\\s]+)\\1").matcher(out.toString());
        String result = replaced(out.toString(), text, 3, found -> {
            String to = versions.get(found.group(2));
            if (to != null) done.add(found.group(2));
            return to;
        });
        for (Map.Entry<String, String> reference : references.entrySet()) {
            Matcher value = Pattern.compile("(?m)^\\s*" + Pattern.quote(reference.getKey()) + "\\s*=\\s*\"([^\"]+)\"").matcher(result);
            result = replaced(result, value, 1, found -> reference.getValue());
        }
        return result;
    }

    public List<String> apply(List<Model.Change> changes, Runner runner) throws IOException {
        Map<String, String> versions = new LinkedHashMap<>();
        changes.forEach(change -> versions.put(change.name(), change.to()));
        Set<String> done = new HashSet<>();
        for (Path file : files()) {
            if (!Files.isRegularFile(file)) continue;
            String before = read(file);
            String after = file.toString().endsWith(".toml") ? changedCatalog(before, versions, done) : changedScript(before, versions, done);
            if (!after.equals(before)) Files.writeString(file, after);
        }
        List<Model.Change> force = changes.stream().filter(change -> !done.contains(change.name()) && !change.direct()).toList();
        if (!force.isEmpty()) {
            boolean kotlin = Files.isRegularFile(folder.resolve("build.gradle.kts"));
            Path file = folder.resolve(kotlin ? "build.gradle.kts" : "build.gradle");
            StringBuilder added = new StringBuilder("\n// Versions without known vulnerabilities for libraries that others bring.\nallprojects {\n    configurations.configureEach {\n        resolutionStrategy {\n");
            for (Model.Change change : force) added.append("            force(\"").append(change.name()).append(':').append(change.to()).append("\")\n");
            Files.writeString(file, read(file) + added.append("        }\n    }\n}\n"));
        }
        // Spring Boot and other plugins decide versions that the scripts do not write.
        String why = done.stream().anyMatch(name -> name.endsWith(".gradle.plugin"))
                ? ": its version is not written in the build files; a plugin may decide it, and the plugins were raised"
                : ": its version is not written in the build files";
        return changes.stream().filter(change -> change.direct() && !done.contains(change.name())).map(change -> change.name() + why).toList();
    }

    public List<List<String>> build() {
        return List.of(List.of(gradle(), "--console=plain", "testClasses"));
    }
}
