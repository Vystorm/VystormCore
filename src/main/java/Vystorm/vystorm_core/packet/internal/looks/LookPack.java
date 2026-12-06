package Vystorm.vystorm_core.packet.internal.looks;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Complete blockstate overrides. Keep vanilla rotations, weighted variants and multipart geometry. */
public final class LookPack {
    private static final JsonObject VANILLA = read("/block-looks-vanilla.json");
    private static final JsonObject SHAPES = read("/block-looks-shapes.json");
    /** Namespace of the models Core writes for shaped looks. */
    public static final String NAMESPACE = "vystorm_looks";
    private LookPack() {}

    private static JsonObject read(String resource) {
        try (InputStream in = LookPack.class.getResourceAsStream(resource);
                Reader reader = new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8)) {
            return JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException e) { throw new UncheckedIOException(e); }
    }

    private static String block(String state) {
        int end = state.indexOf('[');
        return state.substring("minecraft:".length(), end < 0 ? state.length() : end);
    }
    private static String properties(String state) {
        int start = state.indexOf('[');
        return start < 0 ? "" : state.substring(start + 1, state.length() - 1);
    }
    private static JsonObject terms(String properties) {
        JsonObject out = new JsonObject();
        if (!properties.isEmpty()) for (String term : properties.split(",")) {
            String[] pair = term.split("=", 2);
            out.addProperty(pair[0], pair[1]);
        }
        return out;
    }
    private static JsonObject model(String id) {
        var result = new JsonObject();
        result.addProperty("model", id);
        return result;
    }
    private static JsonElement variant(JsonObject variants, String properties) {
        var complete = Arrays.asList(properties.split(","));
        for (var entry : variants.entrySet()) {
            if (entry.getKey().isEmpty() || complete.containsAll(Arrays.asList(entry.getKey().split(",")))) return entry.getValue();
        }
        throw new IllegalStateException("Missing vanilla variant for " + properties);
    }
    public static Map<String, byte[]> files(Collection<LookPool.State> states, Map<String,String> models) {
        Map<String,List<String>> blocks = new TreeMap<>();
        for (String state : models.keySet()) blocks.computeIfAbsent(block(state), k -> new ArrayList<>());
        for (var state : states) {
            var list = blocks.get(block(state.text()));
            if (list != null) list.add(state.text());
        }
        Map<String,byte[]> files = new TreeMap<>();
        blocks.forEach((name, all) -> {
            var vanilla = VANILLA.getAsJsonObject(name);
            var result = new JsonObject();
            if (vanilla.has("variants")) {
                var variants = new JsonObject();
                for (String state : all) {
                    String props = properties(state);
                    String custom = models.get(state);
                    variants.add(props, custom == null ? variant(vanilla.getAsJsonObject("variants"), props) : model(custom));
                }
                result.add("variants", variants);
            } else {
                JsonArray parts = new JsonArray(), ordinary = new JsonArray();
                for (String state : all) {
                    String custom = models.get(state);
                    JsonObject when = terms(properties(state));
                    if (custom == null) ordinary.add(when);
                    else {
                        var part = new JsonObject();
                        part.add("when", when);
                        part.add("apply", model(custom));
                        parts.add(part);
                    }
                }
                var vanillaCells = new JsonObject();
                vanillaCells.add("OR", ordinary);
                if (!ordinary.isEmpty()) for (JsonElement element : vanilla.getAsJsonArray("multipart")) {
                    var part = element.getAsJsonObject().deepCopy();
                    if (part.has("when")) {
                        var conditions = new JsonArray();
                        conditions.add(part.remove("when"));
                        conditions.add(vanillaCells);
                        var both = new JsonObject();
                        both.add("AND", conditions);
                        part.add("when", both);
                    } else part.add("when", vanillaCells);
                    parts.add(part);
                }
                result.add("multipart", parts);
            }
            files.put("assets/minecraft/blockstates/" + name + ".json", result.toString().getBytes(StandardCharsets.UTF_8));
        });
        return files;
    }

    /** One claimed shaped look: its carrier type ({@code minecraft:...}), shape, model folder id and textures. */
    public record Shaped(String carrier, Vystorm.vystorm_core.packet.looks.LookShape shape, String models, String side, String top, String bottom) {}

    /** Model folder id of a look key, e.g. {@code vystorm_looks:block/plugin/katarak/stairs}. */
    public static String modelFolder(String key) { return NAMESPACE + ":block/" + key.replace(':', '/'); }

    /** The vanilla template model id to the part this look writes (vanilla rotations and uvlock stay as they are). */
    private static Map<String,String> parts(Vystorm.vystorm_core.packet.looks.LookShape shape) {
        return switch (shape) {
            case STAIRS -> Map.of("minecraft:block/stone_stairs", "straight", "minecraft:block/stone_stairs_inner", "inner",
                    "minecraft:block/stone_stairs_outer", "outer");
            case SLAB -> Map.of("minecraft:block/stone_slab", "bottom", "minecraft:block/stone_slab_top", "top", "minecraft:block/stone", "double");
            case WALL -> Map.of("minecraft:block/cobblestone_wall_post", "post", "minecraft:block/cobblestone_wall_side", "side",
                    "minecraft:block/cobblestone_wall_side_tall", "side_tall");
        };
    }
    private static void rename(JsonElement e, Map<String,String> parts, String folder) {
        if (e.isJsonArray()) for (JsonElement x : e.getAsJsonArray()) rename(x, parts, folder);
        else if (e.isJsonObject()) {
            JsonObject o = e.getAsJsonObject();
            if (o.has("model") && o.get("model").isJsonPrimitive()) {
                String part = parts.get(o.get("model").getAsString());
                if (part == null) throw new IllegalStateException("Unknown template model " + o.get("model"));
                o.addProperty("model", folder + "/" + part);
            }
            for (var entry : o.entrySet()) if (!entry.getKey().equals("model")) rename(entry.getValue(), parts, folder);
        }
    }
    private static byte[] model(String parent, String... textures) {
        JsonObject m = new JsonObject(), t = new JsonObject();
        m.addProperty("parent", parent);
        for (int i = 0; i < textures.length; i += 2) t.addProperty(textures[i], textures[i + 1]);
        m.add("textures", t);
        return m.toString().getBytes(StandardCharsets.UTF_8);
    }
    private static String path(String id) {
        int colon = id.indexOf(':');
        return "assets/" + id.substring(0, colon) + "/models/" + id.substring(colon + 1) + ".json";
    }

    /** Blockstate of each carrier type (all states use the look) and the models from the plugin's textures. */
    public static Map<String, byte[]> shapedFiles(Collection<Shaped> looks) {
        Map<String,byte[]> files = new TreeMap<>();
        for (Shaped s : looks) {
            JsonObject blockstate = SHAPES.getAsJsonObject(s.shape().id()).deepCopy();
            rename(blockstate, parts(s.shape()), s.models());
            String name = s.carrier().substring(s.carrier().indexOf(':') + 1);
            files.put("assets/minecraft/blockstates/" + name + ".json", blockstate.toString().getBytes(StandardCharsets.UTF_8));
            String f = s.models();
            switch (s.shape()) {
                case STAIRS -> {
                    files.put(path(f + "/straight"), model("minecraft:block/stairs", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                    files.put(path(f + "/inner"), model("minecraft:block/inner_stairs", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                    files.put(path(f + "/outer"), model("minecraft:block/outer_stairs", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                }
                case SLAB -> {
                    files.put(path(f + "/bottom"), model("minecraft:block/slab", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                    files.put(path(f + "/top"), model("minecraft:block/slab_top", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                    files.put(path(f + "/double"), model("minecraft:block/cube_bottom_top", "bottom", s.bottom(), "top", s.top(), "side", s.side()));
                }
                case WALL -> {
                    files.put(path(f + "/post"), model("minecraft:block/template_wall_post", "wall", s.side()));
                    files.put(path(f + "/side"), model("minecraft:block/template_wall_side", "wall", s.side()));
                    files.put(path(f + "/side_tall"), model("minecraft:block/template_wall_side_tall", "wall", s.side()));
                }
            }
        }
        return files;
    }
}
