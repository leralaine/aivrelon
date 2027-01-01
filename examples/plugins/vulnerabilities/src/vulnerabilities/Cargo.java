package vulnerabilities;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

public final class Cargo extends Ecosystem {
    Cargo(Path folder) { super(folder); }

    public String title() { return "Cargo"; }
    public String osv() { return "crates.io"; }

    public List<Path> files() {
        return List.of(folder.resolve("Cargo.toml"), folder.resolve("Cargo.lock"));
    }

    public List<Model.Dep> dependencies(Runner runner) throws IOException {
        return tree(read(folder.resolve("Cargo.toml")), read(folder.resolve("Cargo.lock")));
    }

    private static final Pattern DECLARED = Pattern.compile("^\\s*([\\w\\-]+)\\s*=\\s*(?:\\{[^}\\n]*?version\\s*=\\s*)?\"[\\^~=]?\\s*(\\d[^\",]*)\"");
    private static final Pattern VERSION = Pattern.compile("^\\s*version\\s*=\\s*\"[\\^~=]?\\s*(\\d[^\",]*)\"");
    /** [dependencies], [dev-dependencies], [target.'cfg(unix)'.build-dependencies], [workspace.dependencies]. */
    private static final Pattern SECTION = Pattern.compile("^\\[(?:.*\\.)?(?:dev-|build-)?dependencies\\]\\s*(#.*)?$");
    /** The same with one crate as a table of its own: [dependencies.clap]. */
    private static final Pattern TABLE = Pattern.compile("^\\[(?:.*\\.)?(?:dev-|build-)?dependencies\\.([\\w\\-]+)\\]\\s*(#.*)?$");

    /** A version written in Cargo.toml: the crate and where the version stands. */
    record Written(String name, int start, int end) { }

    static List<Written> written(String manifest) {
        List<Written> found = new ArrayList<>();
        boolean inside = false;
        String table = null;
        int at = 0;
        for (String line : manifest.split("(?<=\n)")) {
            String header = line.strip();
            if (header.startsWith("[")) {
                Matcher crate = TABLE.matcher(header);
                table = crate.matches() ? crate.group(1) : null;
                inside = table == null && SECTION.matcher(header).matches();
            } else if (inside) {
                Matcher matcher = DECLARED.matcher(line);
                if (matcher.find()) found.add(new Written(matcher.group(1), at + matcher.start(2), at + matcher.end(2)));
            } else if (table != null) {
                Matcher matcher = VERSION.matcher(line);
                if (matcher.find()) found.add(new Written(table, at + matcher.start(1), at + matcher.end(1)));
            }
            at += line.length();
        }
        return found;
    }

    /**
     * Cargo.lock keeps the whole tree. The packages of the project itself (without a source) list what they ask for,
     * with the version where two of one crate are locked; without them Cargo.toml tells the names.
     */
    public static List<Model.Dep> tree(String manifest, String lock) {
        Set<String> direct = new HashSet<>();
        List<String[]> packages = new ArrayList<>();
        for (String block : lock.split("(?m)^\\[\\[package\\]\\]")) {
            Matcher name = Pattern.compile("(?m)^name = \"([^\"]+)\"").matcher(block);
            Matcher version = Pattern.compile("(?m)^version = \"([^\"]+)\"").matcher(block);
            Matcher source = Pattern.compile("(?m)^source = \"([^\"]+)\"").matcher(block);
            if (!name.find() || !version.find()) continue;
            if (source.find()) {
                if (source.group(1).startsWith("registry")) packages.add(new String[] {name.group(1), version.group(1)});
                continue;
            }
            Matcher list = Pattern.compile("(?ms)^dependencies = \\[(.*?)^\\]").matcher(block);
            if (!list.find()) continue;
            Matcher each = Pattern.compile("\"([^\" ]+)(?: ([^\" ]+))?[^\"]*\"").matcher(list.group(1));
            while (each.find()) direct.add(each.group(2) == null ? each.group(1) : each.group(1) + "@" + each.group(2));
        }
        if (direct.isEmpty()) written(manifest).forEach(found -> direct.add(found.name()));
        List<Model.Dep> found = new ArrayList<>();
        for (String[] crate : packages)
            found.add(new Model.Dep("crates.io", crate[0], crate[1],
                    direct.contains(crate[0]) || direct.contains(crate[0] + "@" + crate[1]) ? "" : "another crate"));
        return found;
    }

    public static String changed(String manifest, List<Model.Change> changes, Set<String> done) {
        Map<String, String> versions = new HashMap<>();
        changes.stream().filter(Model.Change::direct).forEach(change -> versions.put(change.name(), change.to()));
        StringBuilder out = new StringBuilder(manifest);
        List<Written> all = written(manifest);
        for (int i = all.size() - 1; i >= 0; i--) {
            Written found = all.get(i);
            String to = versions.get(found.name());
            if (to == null) continue;
            out.replace(found.start(), found.end(), to);
            done.add(found.name());
        }
        return out.toString();
    }

    public List<String> apply(List<Model.Change> changes, Runner runner) throws IOException, InterruptedException {
        Path manifest = folder.resolve("Cargo.toml");
        Set<String> done = new HashSet<>();
        Files.writeString(manifest, changed(read(manifest), changes, done));
        // Everything else moves to the newest version that the manifest allows.
        must(runner, folder, List.of("cargo", "update"));
        return changes.stream().filter(change -> change.direct() && !done.contains(change.name())).map(change -> change.name() + ": no version in Cargo.toml").toList();
    }

    public List<List<String>> build() {
        return List.of(List.of("cargo", "build", "--all-targets"));
    }
}
