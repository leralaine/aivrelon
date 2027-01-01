package vulnerabilities;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class Go extends Ecosystem {
    Go(Path folder) { super(folder); }

    public String title() { return "Go"; }
    public String osv() { return "Go"; }

    public List<Path> files() {
        return List.of(folder.resolve("go.mod"), folder.resolve("go.sum"));
    }

    /**
     * The module graph lists also modules of which no package is built: their go.mod files ask for them, but no code
     * of this project or of its tests on any system uses them. `go mod tidy` removes what the update asks for them, so
     * they are left out, as govulncheck does; otherwise every check would ask for the same update again.
     */
    public List<Model.Dep> dependencies(Runner runner) throws IOException, InterruptedException {
        List<Model.Dep> all = tree(must(runner, folder, List.of("go", "list", "-m", "-f", "{{if not .Main}}{{.Path}} {{.Version}} {{.Indirect}}{{end}}", "all")).output());
        List<String> why = new ArrayList<>(List.of("go", "mod", "why", "-m"));
        all.forEach(dep -> why.add(dep.name()));
        Result result = all.isEmpty() ? new Result(false, "") : runner.run(folder, why);
        if (!result.ok()) return all;
        Set<String> needless = needless(result.output());
        return all.stream().filter(dep -> dep.direct() || !needless.contains(dep.name())).toList();
    }

    /** The modules that `go mod why -m` says the main module does not need. */
    public static Set<String> needless(String output) {
        Set<String> found = new HashSet<>();
        String module = null;
        for (String line : output.lines().toList()) {
            if (line.startsWith("# ")) module = line.substring(2).strip();
            else if (module != null && line.startsWith("(main module does not need")) found.add(module);
        }
        return found;
    }

    public static List<Model.Dep> tree(String output) {
        List<Model.Dep> found = new ArrayList<>();
        for (String line : output.lines().toList()) {
            String[] parts = line.trim().split(" ");
            if (parts.length == 3 && parts[1].startsWith("v")) found.add(new Model.Dep("Go", parts[0], parts[1].substring(1), parts[2].equals("true") ? "another module" : ""));
        }
        return found;
    }

    /** The version of a module that the build chooses now, or null when Go cannot tell. */
    private String selected(Runner runner, String module) throws IOException, InterruptedException {
        Result result = runner.run(folder, List.of("go", "list", "-m", "-f", "{{.Version}}", module));
        String version = result.output().strip();
        return result.ok() && version.startsWith("v") && !version.contains("\n") ? version.substring(1) : null;
    }

    /**
     * Direct modules are raised together. A module that others bring is raised one at a time and only while it is
     * still below the repaired version: asking for several exact versions at once fails when one of them needs another
     * one higher ("x requires y@v0.60.0, not y@v0.58.0"), and asking for a version below the chosen one lowers it.
     */
    public List<String> apply(List<Model.Change> changes, Runner runner) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("go", "get"));
        changes.stream().filter(Model.Change::direct).forEach(change -> command.add(change.name() + "@v" + change.to()));
        if (command.size() > 2) must(runner, folder, command);
        for (Model.Change change : changes) {
            if (change.direct()) continue;
            String now = selected(runner, change.name());
            if (now != null && Versions.compare("Go", now, change.to()) >= 0) continue;
            must(runner, folder, List.of("go", "get", change.name() + "@v" + change.to()));
        }
        must(runner, folder, List.of("go", "mod", "tidy"));
        return List.of();
    }

    public List<List<String>> build() {
        return List.of(List.of("go", "build", "./..."), List.of("go", "vet", "./..."));
    }
}
