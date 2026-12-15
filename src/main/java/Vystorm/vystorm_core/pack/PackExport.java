package Vystorm.vystorm_core.pack;

import java.io.IOException;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code packs export}: writes the generic packs of plugin jars for vystorm.net (0.88.0), so they are made from the
 * released jars and not from a running server. Run without a server:
 * <pre>java -cp "Vystorm_Core.jar;&lt;adventure jars&gt;" Vystorm.vystorm_core.pack.PackExport packs export --out &lt;dir&gt; &lt;plugin.jar&gt;...</pre>
 * Each pack lands in {@code <dir>/<plugin>/<version>/<sha1>.zip}; one JSON line per pack (or per jar without one) goes
 * to standard output. A Core jar gives the packs {@code vystorm_core} and {@code vystorm_core-chat} (read through its
 * own classes, also for another Core version than this one); any other jar its {@code vystorm-pack/} folder. Exit code
 * 2 for wrong arguments, 1 when a jar could not be read or its pack breaks the rules ({@link GenericPacks#problems}).
 *
 * @since 0.88.0
 */
public final class PackExport {
    private PackExport() {}

    public static void main(String[] args) {
        int code = run(args, System.out, System.err);
        if (code != 0) System.exit(code);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        List<String> rest = new ArrayList<>(List.of(args));
        if (!rest.isEmpty() && rest.getFirst().equals("packs")) rest.removeFirst();
        if (!rest.isEmpty() && rest.getFirst().equals("check-url")) return checkUrl(rest.subList(1, rest.size()), out, err);
        if (rest.isEmpty() || !rest.getFirst().equals("export")) { usage(err); return 2; }
        rest.removeFirst();
        Path dir = null;
        List<Path> jars = new ArrayList<>();
        for (int i = 0; i < rest.size(); i++) {
            if (rest.get(i).equals("--out") && i + 1 < rest.size()) dir = Path.of(rest.get(++i));
            else jars.add(Path.of(rest.get(i)));
        }
        if (dir == null || jars.isEmpty()) { usage(err); return 2; }
        int code = 0;
        for (Path jar : jars) {
            try {
                for (String line : export(jar, dir)) out.println(line);
            } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError failure) {
                err.println("[packs export] " + jar.getFileName() + ": " + failure);
                code = 1;
            }
        }
        return code;
    }

    private static void usage(PrintStream err) {
        err.println("usage: packs export --out <dir> <plugin.jar>...");
        err.println("       packs check-url <url> [--minecraft 26.3] [--pack-format 97.1] [--sha1 <sha1>] [--curl]");
    }

    /**
     * {@code packs check-url <url>}: asks the address like the Minecraft client ({@link PackUrlCheck}); {@code --curl}
     * prints only the curl line. The SHA-1 is taken from the file name unless {@code --sha1} is given. Exit code 0 for
     * OK, 1 for a problem, 2 for wrong arguments.
     */
    static int checkUrl(List<String> args, PrintStream out, PrintStream err) {
        String url = null, version = PackUrlCheck.DEFAULT_VERSION, sha1 = null;
        int major = PackUrlCheck.DEFAULT_MAJOR, minor = PackUrlCheck.DEFAULT_MINOR;
        boolean curlOnly = false;
        try {
            for (int i = 0; i < args.size(); i++) {
                String a = args.get(i);
                switch (a) {
                    case "--minecraft" -> version = args.get(++i);
                    case "--sha1" -> sha1 = args.get(++i);
                    case "--curl" -> curlOnly = true;
                    case "--pack-format" -> {
                        String[] parts = args.get(++i).split("\\.");
                        major = Integer.parseInt(parts[0]);
                        minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
                    }
                    default -> { if (url != null || a.startsWith("--")) throw new IllegalArgumentException(a); url = a; }
                }
            }
            if (url == null) throw new IllegalArgumentException("no url");
            String scheme = java.net.URI.create(url).getScheme();
            if (scheme == null || !(scheme.equals("http") || scheme.equals("https"))) throw new IllegalArgumentException("not an http(s) url: " + url);
        } catch (IndexOutOfBoundsException | IllegalArgumentException bad) {
            err.println("[packs check-url] " + bad.getMessage());
            usage(err);
            return 2;
        }
        if (curlOnly) { out.println(PackUrlCheck.curl(url, version)); return 0; }
        List<String> lines = PackUrlCheck.check(url, version, major, minor, sha1 != null ? sha1 : PackUrlCheck.sha1InName(url));
        for (String line : lines) out.println(line);
        return lines.getFirst().equals("OK") ? 0 : 1;
    }

    /** Exports the generic packs of one jar; returns one JSON line per pack, or one line saying there is none. */
    static List<String> export(Path jar, Path dir) throws IOException, ReflectiveOperationException {
        String[] yml = GenericPacks.pluginYml(jar);
        if (yml == null) throw new IOException("no plugin.yml");
        String plugin = yml[0], version = yml[1];
        List<GenericPacks.Pack> packs = new ArrayList<>();
        if (plugin.equals(GenericPacks.CORE)) {
            try (URLClassLoader loader = new ChildFirst(jar, PackExport.class.getClassLoader())) {
                packs.add(GenericPacks.build(GenericPacks.CORE, version, GenericPacks.coreFiles(loader, false), GenericPacks.CORE_MODULES));
                packs.add(GenericPacks.build(GenericPacks.CORE_CHAT, version, GenericPacks.coreFiles(loader, true), List.of(GenericPacks.CHAT_MODULE)));
            }
        } else {
            Map<String, byte[]> files = GenericPacks.folder(jar);
            if (files.isEmpty()) return List.of(json(plugin, version, null, "no " + GenericPacks.FOLDER + " folder: the plugin adds nothing to the pack, Core's pack is enough"));
            List<String> problems = GenericPacks.problems(files);
            if (!problems.isEmpty()) throw new IOException("generic pack breaks the rules: " + problems);
            packs.add(GenericPacks.build(plugin, version, files, List.of(GenericPacks.moduleOf(plugin))));
        }
        List<String> lines = new ArrayList<>();
        for (GenericPacks.Pack pack : packs) {
            Path file = dir.resolve(pack.path());
            Files.createDirectories(file.getParent());
            Files.write(file, pack.zip());
            lines.add(json(pack.plugin(), version, pack, null));
        }
        return lines;
    }

    private static String json(String plugin, String version, GenericPacks.Pack pack, String none) {
        StringBuilder s = new StringBuilder("{\"plugin\":\"").append(escape(plugin)).append("\",\"version\":\"").append(escape(version)).append('"');
        if (pack != null) s.append(",\"sha1\":\"").append(pack.sha1()).append("\",\"size\":").append(pack.zip().length)
                .append(",\"files\":").append(pack.files()).append(",\"path\":\"").append(escape(pack.path())).append('"');
        else s.append(",\"none\":\"").append(escape(none)).append('"');
        return s.append('}').toString();
    }

    private static String escape(String s) { return s.replace("\\", "\\\\").replace("\"", "\\\""); }

    /** Loads Core's classes and resources from the given jar first, everything else (Adventure) from the parent. */
    static final class ChildFirst extends URLClassLoader {
        ChildFirst(Path jar, ClassLoader parent) throws IOException { super(new URL[]{jar.toUri().toURL()}, parent); }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!name.startsWith("Vystorm.")) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> c = findLoadedClass(name);
                if (c == null) c = findClass(name);
                if (resolve) resolveClass(c);
                return c;
            }
        }

        @Override public URL getResource(String name) {
            URL own = findResource(name);
            return own != null ? own : super.getResource(name);
        }
    }
}
