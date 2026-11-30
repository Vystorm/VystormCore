package Vystorm.vystorm_core.pack.internal;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * Merges foreign resource packs into Core's pack, file by file (0.74.0). Pure, no Bukkit, runs on the pack build thread.
 *
 * <p>Layers are given lowest first; Core's own files are the top layer, as if every pack were stacked on the client
 * with Core's on top. For each path:
 * <ul>
 *   <li>one layer has it, or all copies are byte-identical: taken as is;</li>
 *   <li>JSON files the client itself combines across stacked packs are combined the same way, so the merged pack
 *       behaves like the stack: {@code font/*.json} providers and {@code atlases/*.json} sources are appended lower
 *       first (the client reads them bottom to top; for fonts a later provider wins a character),
 *       {@code sounds.json} events are joined (an upper event with {@code "replace": true} replaces, otherwise its
 *       sounds are added), {@code lang/*.json} keys are joined (upper wins), and legacy {@code models/item/*.json}
 *       get the {@code overrides} of both (upper base model);</li>
 *   <li>everything else (shaders, textures, item definitions {@code items/*.json}, models, post effects, ...): the
 *       upper layer wins and every losing layer is reported with what will not work for it;</li>
 *   <li>protected paths (the files Core's screens need, see {@link #protectedPaths}) always keep Core's bytes.</li>
 * </ul>
 * A foreign {@code pack.mcmeta} {@code filter} removes matching files of the layers below it (as on the client);
 * foreign overlay folders are copied with their entries added to Core's {@code pack.mcmeta}. A self-check afterwards
 * confirms that every protected file still has Core's bytes and that every Core file is present.
 */
public final class PackMerger {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** One pack to merge: a key for the report ({@code server.properties}, {@code push:...}), a label, its files. */
    public record Layer(String key, String label, Map<String, byte[]> files) {}

    /** What happened to one path. */
    public enum Outcome { MERGED, REPLACED, PROTECTED, FILTERED, OVERLAY }

    public record Line(String path, Outcome outcome, String winner, List<String> losers, String note) {
        @Override public String toString() {
            String who = losers.isEmpty() ? winner : winner + " over " + String.join(", ", losers);
            return outcome.name().toLowerCase(java.util.Locale.ROOT) + " " + path + ": " + who + (note.isEmpty() ? "" : " (" + note + ")");
        }
    }

    public record Merged(Map<String, byte[]> files, List<Line> report, List<String> selfCheck, int foreignFiles) {
        public long count(Outcome o) { return report.stream().filter(l -> l.outcome() == o).count(); }
    }

    /** The key of Core's own layer in the report. */
    public static final String CORE = "vystorm-core";

    private PackMerger() {}

    /**
     * The files that always keep Core's bytes: {@code pack.mcmeta} and every Core file in the {@code minecraft}
     * namespace (base and overlay folders), e.g. {@code shaders/core/text.vsh}, its {@code vystorm_26_3} copy and the
     * white boss bar sprites.
     */
    public static Set<String> protectedPaths(Map<String, byte[]> core) {
        Set<String> out = new TreeSet<>();
        out.add("pack.mcmeta");
        for (String path : core.keySet()) if (vanilla(path)) out.add(path);
        return out;
    }

    static boolean vanilla(String path) {
        int a = path.indexOf("assets/minecraft/");
        return a == 0 || (a > 0 && path.indexOf('/') == a - 1);
    }

    public static Merged merge(List<Layer> foreignLowToHigh, Map<String, byte[]> core, Set<String> protectedPaths) {
        List<Line> report = new ArrayList<>();
        // 1. filters: a pack's filter removes matching files of the packs BELOW it (Core is on top, so never Core's)
        List<Map<String, byte[]>> layers = new ArrayList<>();
        for (Layer l : foreignLowToHigh) layers.add(new TreeMap<>(l.files()));
        for (int i = 0; i < foreignLowToHigh.size(); i++) {
            List<Pattern[]> blocks = filters(foreignLowToHigh.get(i).files().get("pack.mcmeta"));
            if (blocks.isEmpty()) continue;
            for (int j = 0; j < i; j++) {
                int removed = 0;
                for (var it = layers.get(j).keySet().iterator(); it.hasNext(); ) {
                    String p = it.next();
                    if (!p.equals("pack.mcmeta") && blocked(p, blocks)) { it.remove(); removed++; }
                }
                if (removed > 0) report.add(new Line("(" + removed + " files)", Outcome.FILTERED, foreignLowToHigh.get(i).key(), List.of(foreignLowToHigh.get(j).key()),
                        "the upper pack's pack.mcmeta filter hides them, as on the client"));
            }
        }
        // 2. every path with its contributions, lowest first, Core last
        Map<String, List<String>> owners = new TreeMap<>();
        Map<String, List<byte[]>> copies = new TreeMap<>();
        int foreignFiles = 0;
        for (int i = 0; i < layers.size(); i++) {
            for (var e : layers.get(i).entrySet()) {
                if (e.getKey().equals("pack.mcmeta") || e.getKey().equals("pack.png")) continue;
                owners.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(foreignLowToHigh.get(i).key());
                copies.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
                foreignFiles++;
            }
        }
        for (var e : core.entrySet()) {
            if (e.getKey().equals("pack.mcmeta")) continue;
            owners.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(CORE);
            copies.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue());
        }
        Map<String, byte[]> out = new TreeMap<>();
        for (var e : copies.entrySet()) {
            String path = e.getKey();
            List<byte[]> c = e.getValue();
            List<String> who = owners.get(path);
            if (c.size() == 1 || allSame(c)) { out.put(path, c.getLast()); continue; }
            if (protectedPaths.contains(path) && who.contains(CORE)) {
                out.put(path, core.get(path));
                report.add(new Line(path, Outcome.PROTECTED, CORE, losers(who, CORE), consequence(path) + "; Vystorm Screens need Core's file"));
                continue;
            }
            Kind kind = kind(path);
            if (kind != Kind.NONE) {
                try {
                    JsonElement acc = parse(c.getFirst());
                    for (int i = 1; i < c.size(); i++) acc = combine(kind, acc, parse(c.get(i)));
                    out.put(path, GSON.toJson(acc).getBytes(StandardCharsets.UTF_8));
                    report.add(new Line(path, Outcome.MERGED, String.join(" + ", who), List.of(), kind.note));
                    continue;
                } catch (RuntimeException invalid) {
                    report.add(new Line(path, Outcome.REPLACED, who.getLast(), losers(who, who.getLast()), "could not be merged (" + kind.name().toLowerCase(java.util.Locale.ROOT)
                            + " JSON not readable: " + invalid.getMessage() + "); " + consequence(path)));
                    out.put(path, c.getLast());
                    continue;
                }
            }
            out.put(path, c.getLast());
            report.add(new Line(path, Outcome.REPLACED, who.getLast(), losers(who, who.getLast()), consequence(path)));
        }
        // 3. pack.mcmeta: Core's, plus the overlay entries of the foreign packs
        out.put("pack.mcmeta", mcmeta(core.get("pack.mcmeta"), foreignLowToHigh, report));
        // 4. self-check
        List<String> check = new ArrayList<>();
        for (String p : protectedPaths) {
            if (p.equals("pack.mcmeta")) continue;
            if (core.containsKey(p) && !Arrays.equals(core.get(p), out.get(p))) check.add(p + " does not have Core's bytes");
        }
        for (String p : core.keySet()) if (!out.containsKey(p)) check.add(p + " of Core is missing");
        try {
            JsonObject meta = JsonParser.parseString(new String(out.get("pack.mcmeta"), StandardCharsets.UTF_8)).getAsJsonObject();
            if (!meta.has("pack")) check.add("pack.mcmeta has no pack section");
            JsonObject coreMeta = core.containsKey("pack.mcmeta") ? JsonParser.parseString(new String(core.get("pack.mcmeta"), StandardCharsets.UTF_8)).getAsJsonObject() : null;
            for (String dir : overlayDirs(coreMeta)) if (!overlayDirs(meta).contains(dir)) check.add("Core's overlay " + dir + " is missing in pack.mcmeta");
        } catch (RuntimeException broken) {
            check.add("pack.mcmeta is not readable: " + broken.getMessage());
        }
        return new Merged(out, List.copyOf(report), List.copyOf(check), foreignFiles);
    }

    enum Kind {
        FONT("font providers joined, lower first"), ATLAS("atlas sources joined, lower first"), SOUNDS("sound events joined"),
        LANG("language keys joined, upper wins"), ITEM_MODEL("item model overrides joined, upper base model"), NONE("");
        final String note;
        Kind(String note) { this.note = note; }
    }

    static Kind kind(String path) {
        String p = path;
        int a = p.indexOf("assets/");
        if (a < 0) return Kind.NONE;
        p = p.substring(a + 7);
        int slash = p.indexOf('/');
        if (slash < 0) return Kind.NONE;
        String rest = p.substring(slash + 1);
        if (rest.equals("sounds.json")) return Kind.SOUNDS;
        if (!rest.endsWith(".json")) return Kind.NONE;
        if (rest.startsWith("font/") && rest.indexOf('/', 5) < 0) return Kind.FONT;
        if (rest.startsWith("atlases/") && rest.indexOf('/', 8) < 0) return Kind.ATLAS;
        if (rest.startsWith("lang/") && rest.indexOf('/', 5) < 0) return Kind.LANG;
        if (rest.startsWith("models/item/")) return Kind.ITEM_MODEL;
        return Kind.NONE;
    }

    /** What the losing layer will miss, in one short phrase for the owner. */
    static String consequence(String path) {
        if (path.contains("/shaders/")) return "the losing pack's shader is not used, so its shader effects do not run";
        if (path.contains("/textures/")) return "the losing pack's texture is not shown";
        if (path.contains("/items/")) return "items of the losing plugin that use this item definition look like the winner's";
        if (path.contains("/models/")) return "blocks or items that use this model look like the winner's";
        if (path.contains("/post_effect/")) return "the losing pack's post effect is not used";
        if (path.contains("/sounds/")) return "the losing pack's sound file is not played";
        return "the losing pack's version of this file is not used";
    }

    private static List<String> losers(List<String> who, String winner) {
        Set<String> out = new LinkedHashSet<>(who);
        out.remove(winner);
        return List.copyOf(out);
    }

    private static boolean allSame(List<byte[]> c) {
        for (int i = 1; i < c.size(); i++) if (!Arrays.equals(c.get(0), c.get(i))) return false;
        return true;
    }

    static JsonElement parse(byte[] bytes) {
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '﻿') text = text.substring(1);
        JsonReader reader = new JsonReader(new StringReader(text));
        reader.setLenient(true); // the client reads pack JSON leniently too
        return JsonParser.parseReader(reader);
    }

    static JsonElement combine(Kind kind, JsonElement lower, JsonElement upper) {
        JsonObject lo = lower.getAsJsonObject(), up = upper.getAsJsonObject();
        return switch (kind) {
            case FONT -> joinArray(lo, up, "providers");
            case ATLAS -> joinArray(lo, up, "sources");
            case LANG -> { JsonObject o = lo.deepCopy(); for (var e : up.entrySet()) o.add(e.getKey(), e.getValue()); yield o; }
            case SOUNDS -> {
                JsonObject o = lo.deepCopy();
                for (var e : up.entrySet()) {
                    JsonObject event = e.getValue().getAsJsonObject();
                    JsonElement before = o.get(e.getKey());
                    boolean replace = event.has("replace") && event.get("replace").getAsBoolean();
                    if (before == null || replace || !before.isJsonObject()) { o.add(e.getKey(), event); continue; }
                    JsonObject joined = before.getAsJsonObject().deepCopy();
                    for (var f : event.entrySet()) if (!f.getKey().equals("sounds")) joined.add(f.getKey(), f.getValue());
                    JsonArray sounds = new JsonArray();
                    if (before.getAsJsonObject().has("sounds")) sounds.addAll(before.getAsJsonObject().getAsJsonArray("sounds"));
                    if (event.has("sounds")) sounds.addAll(event.getAsJsonArray("sounds"));
                    joined.add("sounds", sounds);
                    o.add(e.getKey(), joined);
                }
                yield o;
            }
            case ITEM_MODEL -> {
                JsonObject o = up.deepCopy();
                JsonArray overrides = new JsonArray();
                if (lo.has("overrides")) overrides.addAll(lo.getAsJsonArray("overrides"));
                if (up.has("overrides")) overrides.addAll(up.getAsJsonArray("overrides"));
                if (!overrides.isEmpty()) o.add("overrides", overrides);
                yield o;
            }
            case NONE -> upper;
        };
    }

    private static JsonObject joinArray(JsonObject lo, JsonObject up, String key) {
        JsonObject o = up.deepCopy();
        JsonArray all = new JsonArray();
        if (lo.has(key)) all.addAll(lo.getAsJsonArray(key));
        if (up.has(key)) all.addAll(up.getAsJsonArray(key));
        o.add(key, all);
        return o;
    }

    /** {@code filter.block} entries of a pack.mcmeta as (namespace, path) patterns; a missing part matches everything. */
    static List<Pattern[]> filters(byte[] mcmeta) {
        List<Pattern[]> out = new ArrayList<>();
        if (mcmeta == null) return out;
        try {
            JsonObject meta = parse(mcmeta).getAsJsonObject();
            if (!meta.has("filter")) return out;
            for (JsonElement b : meta.getAsJsonObject("filter").getAsJsonArray("block")) {
                JsonObject o = b.getAsJsonObject();
                Pattern ns = o.has("namespace") ? Pattern.compile(o.get("namespace").getAsString()) : null;
                Pattern path = o.has("path") ? Pattern.compile(o.get("path").getAsString()) : null;
                out.add(new Pattern[] {ns, path});
            }
        } catch (RuntimeException ignored) { /* PatternSyntaxException included: a broken filter filters nothing */ }
        return out;
    }

    static boolean blocked(String file, List<Pattern[]> blocks) {
        int a = file.indexOf("assets/");
        if (a != 0) return false; // the client filters the base assets only
        String rest = file.substring(7);
        int slash = rest.indexOf('/');
        if (slash < 0) return false;
        String ns = rest.substring(0, slash), path = rest.substring(slash + 1);
        for (Pattern[] b : blocks) {
            if ((b[0] == null || b[0].matcher(ns).matches()) && (b[1] == null || b[1].matcher(path).matches())) return true;
        }
        return false;
    }

    private static Set<String> overlayDirs(JsonObject meta) {
        Set<String> out = new LinkedHashSet<>();
        if (meta == null || !meta.has("overlays")) return out;
        for (JsonElement e : meta.getAsJsonObject("overlays").getAsJsonArray("entries")) out.add(e.getAsJsonObject().get("directory").getAsString());
        return out;
    }

    /** Core's pack.mcmeta with the overlay entries of every foreign pack added (Core's own entries first). */
    static byte[] mcmeta(byte[] coreMeta, List<Layer> foreign, List<Line> report) {
        JsonObject meta = coreMeta == null ? new JsonObject() : parse(coreMeta).getAsJsonObject().deepCopy();
        Set<String> have = overlayDirs(meta);
        JsonArray entries = meta.has("overlays") ? meta.getAsJsonObject("overlays").getAsJsonArray("entries") : new JsonArray();
        boolean added = false;
        for (Layer l : foreign) {
            byte[] m = l.files().get("pack.mcmeta");
            if (m == null) continue;
            try {
                JsonObject fm = parse(m).getAsJsonObject();
                if (!fm.has("overlays")) continue;
                for (JsonElement e : fm.getAsJsonObject("overlays").getAsJsonArray("entries")) {
                    String dir = e.getAsJsonObject().get("directory").getAsString();
                    if (have.add(dir)) { entries.add(e); added = true; report.add(new Line(dir + "/", Outcome.OVERLAY, l.key(), List.of(), "overlay folder taken with its format range")); }
                    else report.add(new Line(dir + "/", Outcome.OVERLAY, "first entry", List.of(l.key()), "an overlay with this folder name is already listed; its files follow the file rules"));
                }
            } catch (RuntimeException broken) {
                report.add(new Line("pack.mcmeta", Outcome.REPLACED, CORE, List.of(l.key()), "its pack.mcmeta is not readable, its overlays are not listed"));
            }
        }
        if (added) {
            JsonObject overlays = meta.has("overlays") ? meta.getAsJsonObject("overlays") : new JsonObject();
            overlays.add("entries", entries);
            meta.add("overlays", overlays);
        }
        return GSON.toJson(meta).getBytes(StandardCharsets.UTF_8);
    }

    /** Readable lines for the report file and {@code /vadmin pack merge}. */
    public static List<String> describe(Merged m, Map<String, String> labels) {
        List<String> out = new ArrayList<>();
        Map<Outcome, Long> counts = new LinkedHashMap<>();
        for (Outcome o : Outcome.values()) counts.put(o, m.count(o));
        out.add("files " + m.files().size() + " (" + m.foreignFiles() + " from other packs); " + counts);
        for (Line l : m.report()) out.add(l.toString());
        for (String p : m.selfCheck()) out.add("SELF-CHECK FAILED: " + p);
        if (!labels.isEmpty()) labels.forEach((k, v) -> out.add("source " + k + " = " + v));
        return out;
    }
}
