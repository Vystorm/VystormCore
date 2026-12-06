package Vystorm.vystorm_core.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import org.joml.Vector3f;

/**
 * Reads Blockbench {@code .bbmodel} files (format 4.x): cubes from {@code elements}, bones from {@code outliner},
 * embedded textures from {@code textures[].source}, animations from {@code animations[].animators}. Locators, meshes
 * and other non-cube elements are skipped; Molang expressions in keyframes count as 0 (1 for scale). Pure, any thread.
 *
 * @since 0.75.0
 */
public final class BbModelParser {
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]{1,64}:[a-z0-9_./-]{1,128}");
    private static final Set<String> FACES = Set.of("north", "east", "south", "west", "up", "down");

    private BbModelParser() {}

    /**
     * Parses a model.
     *
     * @param id   {@code namespace:id} in lower case
     * @param json the file content
     * @throws IllegalArgumentException for a bad id or a file that is not a Blockbench model
     */
    public static BbModel parse(String id, Reader json) {
        if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("model id must be namespace:id in lower case: " + id);
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseReader(json);
            if (!parsed.isJsonObject()) throw new IllegalArgumentException("not a Blockbench model: " + id);
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException broken) {
            throw new IllegalArgumentException("broken Blockbench model " + id + ": " + broken.getMessage(), broken);
        }
        JsonObject meta = object(root, "meta");
        boolean javaBlock = meta != null && "java_block".equals(string(meta, "model_format", ""));
        Vector3f shift = javaBlock ? new Vector3f(-8, 0, -8) : new Vector3f();
        JsonObject resolution = object(root, "resolution");
        int resW = resolution == null ? 16 : (int) number(resolution, "width", 16);
        int resH = resolution == null ? 16 : (int) number(resolution, "height", 16);

        List<BbTexture> textures = new ArrayList<>();
        Map<String, Integer> textureIds = new HashMap<>();
        Set<String> textureNames = new HashSet<>();
        JsonArray textureArray = array(root, "textures");
        for (int i = 0; i < textureArray.size(); i++) {
            JsonObject t = textureArray.get(i).getAsJsonObject();
            String name = unique(safe(string(t, "name", "texture_" + i).replaceFirst("(?i)\\.png$", "")), textureNames);
            textures.add(new BbTexture(name, png(string(t, "source", "")), (int) number(t, "uv_width", resW), (int) number(t, "uv_height", resH)));
            if (t.has("uuid")) textureIds.put(t.get("uuid").getAsString(), i);
            if (t.has("id")) textureIds.putIfAbsent(t.get("id").getAsString(), i);
        }

        Map<String, BbCube> cubes = new HashMap<>();
        for (JsonElement e : array(root, "elements")) {
            JsonObject element = e.getAsJsonObject();
            String type = string(element, "type", "cube");
            if (!type.equals("cube") || !element.has("uuid")) continue;
            float inflate = number(element, "inflate", 0);
            Vector3f from = vector(element, "from", 0).add(shift).sub(inflate, inflate, inflate);
            Vector3f to = vector(element, "to", 0).add(shift).add(inflate, inflate, inflate);
            Map<String, BbFace> faces = new LinkedHashMap<>();
            JsonObject faceObject = object(element, "faces");
            if (faceObject != null) for (Map.Entry<String, JsonElement> f : faceObject.entrySet()) {
                if (!FACES.contains(f.getKey()) || !f.getValue().isJsonObject()) continue;
                JsonObject face = f.getValue().getAsJsonObject();
                int texture = textureIndex(face.get("texture"), textureIds, textures.size());
                if (texture < 0) continue;
                JsonArray uv = face.has("uv") && face.get("uv").isJsonArray() ? face.getAsJsonArray("uv") : null;
                float[] uvs = new float[4];
                if (uv != null) for (int i = 0; i < 4 && i < uv.size(); i++) uvs[i] = value(uv.get(i), 0);
                faces.put(f.getKey(), new BbFace(uvs, texture, (int) number(face, "rotation", 0)));
            }
            cubes.put(element.get("uuid").getAsString(), new BbCube(from, to, vector(element, "origin", 0).add(shift), vector(element, "rotation", 0), faces));
        }

        List<BbBone> bones = new ArrayList<>();
        Map<String, String> groupNames = new HashMap<>();
        Set<String> boneNames = new HashSet<>();
        List<BbCube> loose = new ArrayList<>();
        for (JsonElement child : array(root, "outliner")) {
            if (child.isJsonPrimitive()) { BbCube cube = cubes.get(child.getAsString()); if (cube != null) loose.add(cube); }
            else if (child.isJsonObject()) group(child.getAsJsonObject(), null, shift, cubes, bones, groupNames, boneNames);
        }
        if (!loose.isEmpty()) bones.add(new BbBone(unique("root", boneNames), null, new Vector3f(), new Vector3f(), loose));

        Map<String, BbAnimation> animations = new LinkedHashMap<>();
        for (JsonElement a : array(root, "animations")) {
            JsonObject animation = a.getAsJsonObject();
            String name = string(animation, "name", "animation");
            LoopMode loop = switch (string(animation, "loop", "once")) {
                case "loop" -> LoopMode.LOOP;
                case "hold" -> LoopMode.HOLD;
                default -> LoopMode.ONCE;
            };
            Map<String, BbTrack> tracks = new LinkedHashMap<>();
            JsonObject animators = object(animation, "animators");
            if (animators != null) for (Map.Entry<String, JsonElement> entry : animators.entrySet()) {
                JsonObject animator = entry.getValue().getAsJsonObject();
                if (!string(animator, "type", "bone").equals("bone")) continue;
                String bone = groupNames.getOrDefault(entry.getKey(), string(animator, "name", entry.getKey()));
                List<Keyframe> rotation = new ArrayList<>(), position = new ArrayList<>(), scale = new ArrayList<>();
                for (JsonElement k : array(animator, "keyframes")) {
                    JsonObject keyframe = k.getAsJsonObject();
                    String channel = string(keyframe, "channel", "");
                    List<Keyframe> target = switch (channel) {
                        case "rotation" -> rotation;
                        case "position" -> position;
                        case "scale" -> scale;
                        default -> null;
                    };
                    if (target == null) continue;
                    JsonArray points = array(keyframe, "data_points");
                    JsonObject point = points.isEmpty() || !points.get(0).isJsonObject() ? new JsonObject() : points.get(0).getAsJsonObject();
                    float fallback = channel.equals("scale") ? 1 : 0;
                    Vector3f v = new Vector3f(value(point.get("x"), fallback), value(point.get("y"), fallback), value(point.get("z"), fallback));
                    Interp interp = switch (string(keyframe, "interpolation", "linear")) {
                        case "catmullrom" -> Interp.CATMULLROM;
                        case "step" -> Interp.STEP;
                        default -> Interp.LINEAR;
                    };
                    target.add(new Keyframe(number(keyframe, "time", 0), v, interp));
                }
                Comparator<Keyframe> byTime = Comparator.comparingDouble(Keyframe::time);
                rotation.sort(byTime);
                position.sort(byTime);
                scale.sort(byTime);
                tracks.put(bone, new BbTrack(rotation, position, scale));
            }
            animations.put(name, new BbAnimation(name, loop, number(animation, "length", 0), tracks));
        }

        float width = 1, height = 2;
        for (BbBone bone : bones) {
            if (!bone.name().equalsIgnoreCase("hitbox") || bone.cubes().isEmpty()) continue;
            Vector3f min = new Vector3f(Float.MAX_VALUE), max = new Vector3f(-Float.MAX_VALUE);
            for (BbCube cube : bone.cubes()) { min.min(cube.from()).min(cube.to()); max.max(cube.from()).max(cube.to()); }
            width = Math.max(max.x - min.x, max.z - min.z) / 16f;
            height = (max.y - min.y) / 16f;
        }
        return new BbModel(id, bones, textures, animations, width, height);
    }

    private static void group(JsonObject group, String parent, Vector3f shift, Map<String, BbCube> cubes, List<BbBone> bones,
                              Map<String, String> groupNames, Set<String> boneNames) {
        String name = unique(string(group, "name", "bone"), boneNames);
        if (group.has("uuid")) groupNames.put(group.get("uuid").getAsString(), name);
        List<BbCube> own = new ArrayList<>();
        List<JsonObject> children = new ArrayList<>();
        for (JsonElement child : array(group, "children")) {
            if (child.isJsonPrimitive()) { BbCube cube = cubes.get(child.getAsString()); if (cube != null) own.add(cube); }
            else if (child.isJsonObject()) children.add(child.getAsJsonObject());
        }
        bones.add(new BbBone(name, parent, vector(group, "origin", 0).add(shift), vector(group, "rotation", 0), own));
        for (JsonObject child : children) group(child, name, shift, cubes, bones, groupNames, boneNames);
    }

    private static int textureIndex(JsonElement texture, Map<String, Integer> ids, int count) {
        if (texture == null || texture.isJsonNull()) return -1;
        if (!texture.isJsonPrimitive()) return -1;
        if (texture.getAsJsonPrimitive().isNumber()) {
            int index = texture.getAsInt();
            return index >= 0 && index < count ? index : -1;
        }
        if (texture.getAsJsonPrimitive().isBoolean()) return -1;
        Integer index = ids.get(texture.getAsString());
        return index == null ? -1 : index;
    }

    private static byte[] png(String source) {
        int comma = source.indexOf(',');
        if (!source.startsWith("data:") || comma < 0) return new byte[0];
        try { return Base64.getDecoder().decode(source.substring(comma + 1).trim()); }
        catch (IllegalArgumentException broken) { return new byte[0]; }
    }

    static String safe(String name) {
        String safe = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        return safe.isEmpty() ? "_" : safe;
    }

    private static String unique(String name, Set<String> taken) {
        String candidate = name;
        for (int i = 2; !taken.add(candidate); i++) candidate = name + "_" + i;
        return candidate;
    }

    private static JsonObject object(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static JsonArray array(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : new JsonArray();
    }

    private static String string(JsonObject o, String key, String fallback) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    private static float number(JsonObject o, String key, float fallback) { return value(o.get(key), fallback); }

    /** A number, or a string holding a plain number; anything else (Molang, empty) is the fallback. */
    static float value(JsonElement e, float fallback) {
        if (e == null || !e.isJsonPrimitive()) return fallback;
        try { return Float.parseFloat(e.getAsString().trim()); }
        catch (NumberFormatException expression) { return fallback; }
    }

    private static Vector3f vector(JsonObject o, String key, float fallback) {
        JsonArray a = array(o, key);
        return new Vector3f(a.size() > 0 ? value(a.get(0), fallback) : fallback, a.size() > 1 ? value(a.get(1), fallback) : fallback,
                a.size() > 2 ? value(a.get(2), fallback) : fallback);
    }
}
