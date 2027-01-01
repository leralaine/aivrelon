package vulnerabilities;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

/** The work of the two buttons, without a window. */
public final class Engine {
    public record Module(Ecosystem ecosystem, List<Model.Dep> dependencies, List<Model.Finding> findings, String failure) { }

    /** What an update did. `broke` lists the changes without which the project builds. */
    public record Outcome(Ecosystem ecosystem, List<Model.Change> changes, List<String> skipped, boolean built, String errors, boolean brokenBefore, List<String> broke) { }

    private final Sources sources;
    private final Ecosystem.Runner runner;
    private final Consumer<String> progress;

    public Engine(Sources sources, Ecosystem.Runner runner, Consumer<String> progress) {
        this.sources = sources;
        this.runner = runner;
        this.progress = progress;
    }

    public List<Module> check(Path root) throws IOException, InterruptedException {
        List<Module> modules = new ArrayList<>();
        for (Ecosystem ecosystem : Ecosystem.find(root)) {
            String where = label(root, ecosystem);
            try {
                progress.accept(where + ": reading the dependency tree…");
                List<Model.Dep> dependencies = ecosystem.dependencies(runner);
                progress.accept(where + ": looking up " + dependencies.size() + " libraries in osv.dev…");
                modules.add(new Module(ecosystem, dependencies, sources.vulnerabilities(dependencies), null));
            } catch (IOException | RuntimeException error) {
                modules.add(new Module(ecosystem, List.of(), List.of(), String.valueOf(error.getMessage())));
            }
        }
        return modules;
    }

    static String label(Path root, Ecosystem ecosystem) {
        String inside = root.relativize(ecosystem.folder).toString();
        return ecosystem.title() + (inside.isEmpty() ? "" : " in " + inside);
    }

    /**
     * Every direct library goes to its newest version; a vulnerable one that others bring is forced to the repaired
     * one. A library that is direct somewhere and brought elsewhere is not forced below the direct version: that would
     * lower the written one. Raising the direct one does not by itself repair a copy that another library brings (npm
     * and yarn keep a nested copy), so that copy is still forced; only a tree read again can show it is not needed.
     */
    public List<Model.Change> plan(Module module) throws IOException, InterruptedException {
        List<Model.Change> changes = new ArrayList<>();
        Map<String, String> direct = new HashMap<>();
        Set<String> asked = new HashSet<>();
        for (Model.Dep dep : module.dependencies()) {
            if (!dep.direct()) continue;
            direct.merge(dep.name(), dep.version(), (a, b) -> Versions.compare(dep.ecosystem(), a, b) >= 0 ? a : b);
            if (!asked.add(dep.name())) continue;
            progress.accept("Newest version of " + dep.name() + "…");
            String latest = sources.latest(dep.ecosystem(), dep.name(), dep.version());
            if (latest == null || Versions.compare(dep.ecosystem(), latest, dep.version()) <= 0) continue;
            direct.put(dep.name(), latest);
            changes.add(new Model.Change(dep.name(), dep.version(), latest, true));
        }
        // One library may come in several versions, each with its own repair: the highest one is forced on all.
        Map<String, Model.Change> forced = new LinkedHashMap<>();
        for (Model.Finding finding : module.findings()) {
            Model.Dep dep = finding.dependency();
            if (dep.direct() || finding.fixed() == null) continue;
            String to = finding.fixed();
            String written = direct.get(dep.name());
            if (written != null && Versions.compare(dep.ecosystem(), written, to) > 0) to = written;
            Model.Change known = forced.get(dep.name());
            if (known == null || Versions.compare(dep.ecosystem(), to, known.to()) > 0)
                forced.put(dep.name(), new Model.Change(dep.name(), known == null ? dep.version() : known.from(), to, false));
        }
        changes.addAll(forced.values());
        return changes;
    }

    private static Map<Path, String> snapshot(Ecosystem ecosystem) throws IOException {
        Map<Path, String> files = new LinkedHashMap<>();
        for (Path file : ecosystem.files()) files.put(file, Files.isRegularFile(file) ? Files.readString(file) : null);
        return files;
    }

    public static void restore(Map<Path, String> files) throws IOException {
        for (Map.Entry<Path, String> file : files.entrySet()) {
            if (file.getValue() == null) Files.deleteIfExists(file.getKey());
            else Files.writeString(file.getKey(), file.getValue());
        }
    }

    private static final Pattern ERROR = Pattern.compile("(?i)\\berror\\b|\\[ERROR\\]|FAILED|FAILURE|Exception|npm ERR|^error(\\[|:)|cannot find|does not exist");

    /** The lines that say what is wrong, or the end of the output. */
    public static String errors(String output) {
        List<String> found = output.lines().filter(line -> ERROR.matcher(line).find()).limit(25).toList();
        return found.isEmpty() ? Ecosystem.tail(output, 25) : String.join("\n", found);
    }

    /** null when everything builds, else what went wrong. */
    private String build(Ecosystem ecosystem) throws IOException, InterruptedException {
        for (List<String> command : ecosystem.build()) {
            Ecosystem.Result result = runner.run(ecosystem.folder, command);
            if (!result.ok()) return errors(result.output());
        }
        return null;
    }

    /**
     * A new direct version often brings a repaired one by itself: a new Spring Boot parent brings a new Tomcat. Where
     * the tree follows the build files, it is read again after the direct changes, and a library is forced only while
     * some version of it is still below the repaired one; a forced version would otherwise hold it lower.
     */
    private List<Model.Change> settled(Ecosystem ecosystem, List<Model.Change> changes) throws IOException, InterruptedException {
        List<Model.Change> direct = changes.stream().filter(Model.Change::direct).toList();
        if (!ecosystem.treeFollowsFiles() || direct.isEmpty() || direct.size() == changes.size()) return changes;
        Map<Path, String> before = snapshot(ecosystem);
        try {
            progress.accept("Reading the tree again after the direct updates…");
            ecosystem.apply(direct, runner);
            Map<String, List<String>> now = new HashMap<>();
            for (Model.Dep dep : ecosystem.dependencies(runner)) now.computeIfAbsent(dep.name(), name -> new ArrayList<>()).add(dep.version());
            List<Model.Change> kept = new ArrayList<>(direct);
            for (Model.Change change : changes)
                if (!change.direct() && now.getOrDefault(change.name(), List.of()).stream()
                        .anyMatch(version -> Versions.compare(ecosystem.osv(), version, change.to()) < 0)) kept.add(change);
            return kept;
        } catch (IOException error) {
            // The build will tell what is wrong with the direct versions.
            return changes;
        } finally {
            restore(before);
        }
    }

    /** Updates everything and builds. When the build fails, finds which changes it does not stand.
      * `undo` receives the files as they were.
      */
    public Outcome update(Module module, Map<Path, String> undo) throws IOException, InterruptedException {
        try {
            return updated(module, undo);
        } finally {
            module.ecosystem().cleanup();
        }
    }

    private Outcome updated(Module module, Map<Path, String> undo) throws IOException, InterruptedException {
        Ecosystem ecosystem = module.ecosystem();
        List<Model.Change> changes = plan(module);
        if (changes.isEmpty() && !(ecosystem instanceof Cargo)) return new Outcome(ecosystem, changes, List.of(), true, "", false, List.of());
        Map<Path, String> before = snapshot(ecosystem);
        before.forEach(undo::putIfAbsent);
        List<String> skipped;
        try {
            changes = settled(ecosystem, changes);
            progress.accept("Writing " + changes.size() + " new versions…");
            skipped = ecosystem.apply(changes, runner);
        } catch (IOException | InterruptedException error) {
            restore(before);
            throw error;
        }
        progress.accept("Building after the update…");
        String errors = build(ecosystem);
        if (errors == null) return new Outcome(ecosystem, changes, skipped, true, "", false, List.of());
        Map<Path, String> updated = snapshot(ecosystem);
        List<String> broke = new ArrayList<>();
        try {
            progress.accept("The build failed. Checking whether it built before the update…");
            restore(before);
            if (build(ecosystem) != null) return new Outcome(ecosystem, changes, skipped, false, errors, true, broke);
            // One change after another, keeping those that build: what fails is what broke it.
            List<Model.Change> good = new ArrayList<>();
            for (int i = 0; i < changes.size() && i < 40; i++) {
                Model.Change change = changes.get(i);
                progress.accept("Looking for what broke the build: " + (i + 1) + " of " + changes.size() + " — " + change.name());
                restore(before);
                List<Model.Change> tried = new ArrayList<>(good);
                tried.add(change);
                ecosystem.apply(tried, runner);
                String failed = build(ecosystem);
                if (failed == null) good.add(change);
                else broke.add(change + "\n" + Ecosystem.tail(failed, 6));
            }
        } finally {
            // The person asked for everything to be updated, so that is what stays.
            restore(updated);
        }
        return new Outcome(ecosystem, changes, skipped, false, errors, false, broke);
    }
}
