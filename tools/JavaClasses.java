import java.lang.module.ModuleDescriptor;
import java.nio.file.*;
import java.util.*;

/** Writes resources/classes/java.txt: the public classes of the JDK, one package per line. Run it with a new JDK: java tools/JavaClasses.java */
public class JavaClasses {
    public static void main(String[] args) throws Exception {
        var packages = new TreeMap<String, TreeSet<String>>();
        var modules = FileSystems.getFileSystem(java.net.URI.create("jrt:/")).getPath("/modules");
        for (var reference : java.lang.module.ModuleFinder.ofSystem().findAll()) {
            ModuleDescriptor module = reference.descriptor();
            if (!module.name().startsWith("java.")) continue;
            for (var exported : module.exports()) {
                if (exported.isQualified()) continue;
                var folder = modules.resolve(module.name()).resolve(exported.source().replace('.', '/'));
                if (!Files.isDirectory(folder)) continue;
                try (var files = Files.list(folder)) {
                    for (var file : files.toList()) {
                        var name = file.getFileName().toString();
                        if (!name.endsWith(".class") || name.contains("$") || name.contains("-")) continue;
                        // The access flags follow the constants, so the class is asked itself.
                        var type = Class.forName(exported.source() + "." + name.replace(".class", ""), false, ClassLoader.getPlatformClassLoader());
                        if (java.lang.reflect.Modifier.isPublic(type.getModifiers())) packages.computeIfAbsent(exported.source(), k -> new TreeSet<>()).add(type.getSimpleName());
                    }
                }
            }
        }
        var text = new StringBuilder();
        packages.forEach((name, classes) -> text.append(name).append(' ').append(String.join(" ", classes)).append('\n'));
        Files.writeString(Path.of("resources/classes/java.txt"), text);
        System.out.println(packages.size() + " packages, " + packages.values().stream().mapToInt(Set::size).sum() + " classes");
    }
}
