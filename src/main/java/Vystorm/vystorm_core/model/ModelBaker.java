package Vystorm.vystorm_core.model;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.joml.Vector3f;

/**
 * Turns a {@link BbModel} into pack files and {@link BakedBone}s: one item model per bone, with the bone's cubes
 * relative to its pivot.
 *
 * <ul>
 *   <li>Vanilla item model elements may only rotate on one axis in 22.5 degree steps up to 45: any other cube becomes
 *       its own bone {@code <bone>#<n>} with the cube's rotation as rest rotation and the cube unrotated.</li>
 *   <li>Item model coordinates must stay within -16..32: a bone whose cubes reach further than 24 pixels from its pivot
 *       is scaled down in the model; {@link BakedBone#scale()} tells the display how much to scale it back up.</li>
 *   <li>Textures go to {@code assets/<ns>/textures/item/model/<id>/<name>.png} (inside the item atlas).</li>
 *   <li>The bone {@code hitbox} only sizes the hitbox; {@code hit_*} bones get no item model.</li>
 * </ul>
 * Pure, any thread.
 *
 * @since 0.75.0
 */
public final class ModelBaker {
    /** Largest distance from the pivot that fits the item model range without scaling (8 + 24 = 32, 8 - 24 = -16). */
    static final float REACH = 24f;

    private ModelBaker() {}

    public static BakedModel bake(BbModel model, String namespace) {
        String id = model.name();
        String texturePrefix = namespace + ":item/model/" + id + "/";
        Map<String, byte[]> files = new TreeMap<>();
        for (BbTexture texture : model.textures())
            if (texture.png().length > 0) files.put("assets/" + namespace + "/textures/item/model/" + id + "/" + texture.name() + ".png", texture.png());
        List<BakedBone> bones = new ArrayList<>();
        Set<String> assetNames = new HashSet<>();
        for (BbBone bone : model.bones()) {
            if (bone.name().equalsIgnoreCase("hitbox")) continue;
            String parent = parentOf(model, bone);
            if (bone.name().startsWith("hit_")) {
                bones.add(hitBone(bone, parent));
                continue;
            }
            List<BbCube> straight = new ArrayList<>();
            List<BbCube> odd = new ArrayList<>();
            for (BbCube cube : bone.cubes()) (vanillaRotation(cube.rotation()) ? straight : odd).add(cube);
            String asset = null;
            float scale = 1;
            if (!straight.isEmpty()) {
                scale = scaleFor(straight, bone.pivot(), false);
                asset = writeModel(files, namespace, id, assetName(bone.name(), assetNames), straight, bone.pivot(), scale, false, model, texturePrefix);
            }
            bones.add(new BakedBone(bone.name(), parent, asset, new Vector3f(bone.pivot()), scale, new Vector3f(bone.rotation()), null, null));
            for (int i = 0; i < odd.size(); i++) {
                BbCube cube = odd.get(i);
                String name = bone.name() + "#" + i;
                float subScale = scaleFor(List.of(cube), cube.origin(), true);
                String subAsset = writeModel(files, namespace, id, assetName(name, assetNames), List.of(cube), cube.origin(), subScale, true, model, texturePrefix);
                bones.add(new BakedBone(name, bone.name(), subAsset, new Vector3f(cube.origin()), subScale, new Vector3f(cube.rotation()), null, null));
            }
        }
        return new BakedModel(model.id(), model, files, bones);
    }

    /** The parent, skipping the hitbox bone (its children hang on the root). */
    private static String parentOf(BbModel model, BbBone bone) {
        String parent = bone.parent();
        while (parent != null && parent.equalsIgnoreCase("hitbox")) {
            String current = parent;
            parent = model.bones().stream().filter(b -> b.name().equals(current)).findFirst().map(BbBone::parent).orElse(null);
        }
        return parent;
    }

    private static BakedBone hitBone(BbBone bone, String parent) {
        Vector3f min = new Vector3f(Float.MAX_VALUE), max = new Vector3f(-Float.MAX_VALUE);
        for (BbCube cube : bone.cubes()) { min.min(cube.from()).min(cube.to()); max.max(cube.from()).max(cube.to()); }
        if (bone.cubes().isEmpty()) { min.set(bone.pivot()).sub(8, 0, 8); max.set(bone.pivot()).add(8, 16, 8); }
        Vector3f size = new Vector3f(max).sub(min).div(16f);
        Vector3f center = new Vector3f(min).add(max).mul(0.5f);
        return new BakedBone(bone.name(), parent, null, new Vector3f(bone.pivot()), 1, new Vector3f(bone.rotation()), size, center);
    }

    /** True for no rotation or one axis in 22.5 degree steps from -45 to 45. */
    static boolean vanillaRotation(Vector3f r) {
        int axes = (r.x != 0 ? 1 : 0) + (r.y != 0 ? 1 : 0) + (r.z != 0 ? 1 : 0);
        if (axes == 0) return true;
        if (axes > 1) return false;
        float angle = r.x != 0 ? r.x : r.y != 0 ? r.y : r.z;
        float steps = angle / 22.5f;
        return Math.abs(steps - Math.round(steps)) < 1e-4 && Math.abs(angle) <= 45f + 1e-4;
    }

    private static float scaleFor(List<BbCube> cubes, Vector3f pivot, boolean unrotated) {
        float reach = 0;
        for (BbCube cube : cubes) {
            reach = Math.max(reach, maxAbs(new Vector3f(cube.from()).sub(pivot)));
            reach = Math.max(reach, maxAbs(new Vector3f(cube.to()).sub(pivot)));
            if (!unrotated) reach = Math.max(reach, maxAbs(new Vector3f(cube.origin()).sub(pivot)));
        }
        return Math.max(1f, reach / REACH);
    }

    private static float maxAbs(Vector3f v) { return Math.max(Math.abs(v.x), Math.max(Math.abs(v.y), Math.abs(v.z))); }

    private static String assetName(String bone, Set<String> taken) {
        String base = BbModelParser.safe(bone.replace('#', '_'));
        String name = base;
        for (int i = 2; !taken.add(name); i++) name = base + "_" + i;
        return name;
    }

    private static String writeModel(Map<String, byte[]> files, String ns, String id, String bone, List<BbCube> cubes, Vector3f pivot,
                                     float scale, boolean unrotated, BbModel model, String texturePrefix) {
        JsonObject json = new JsonObject();
        JsonObject textures = new JsonObject();
        Set<Integer> used = new java.util.TreeSet<>();
        JsonArray elements = new JsonArray();
        for (BbCube cube : cubes) {
            JsonObject element = new JsonObject();
            element.add("from", point(cube.from(), pivot, scale));
            element.add("to", point(cube.to(), pivot, scale));
            Vector3f r = cube.rotation();
            if (!unrotated && (r.x != 0 || r.y != 0 || r.z != 0)) {
                JsonObject rotation = new JsonObject();
                rotation.addProperty("angle", r.x != 0 ? r.x : r.y != 0 ? r.y : r.z);
                rotation.addProperty("axis", r.x != 0 ? "x" : r.y != 0 ? "y" : "z");
                rotation.add("origin", point(cube.origin(), pivot, scale));
                element.add("rotation", rotation);
            }
            JsonObject faces = new JsonObject();
            for (Map.Entry<String, BbFace> f : cube.faces().entrySet()) {
                BbFace face = f.getValue();
                BbTexture texture = model.textures().get(face.texture());
                JsonObject out = new JsonObject();
                JsonArray uv = new JsonArray();
                uv.add(round(face.uv()[0] * 16f / Math.max(1, texture.uvWidth())));
                uv.add(round(face.uv()[1] * 16f / Math.max(1, texture.uvHeight())));
                uv.add(round(face.uv()[2] * 16f / Math.max(1, texture.uvWidth())));
                uv.add(round(face.uv()[3] * 16f / Math.max(1, texture.uvHeight())));
                out.add("uv", uv);
                out.addProperty("texture", "#" + face.texture());
                if (face.rotation() != 0) out.addProperty("rotation", face.rotation());
                faces.add(f.getKey(), out);
                used.add(face.texture());
            }
            element.add("faces", faces);
            elements.add(element);
        }
        for (int index : used) textures.addProperty(String.valueOf(index), texturePrefix + model.textures().get(index).name());
        if (!used.isEmpty()) textures.addProperty("particle", texturePrefix + model.textures().get(used.iterator().next()).name());
        json.add("textures", textures);
        json.add("elements", elements);
        String path = "model/" + id + "/" + bone;
        files.put("assets/" + ns + "/models/item/" + path + ".json", json.toString().getBytes(StandardCharsets.UTF_8));
        files.put("assets/" + ns + "/items/" + path + ".json",
                ("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + ns + ":item/" + path + "\"}}").getBytes(StandardCharsets.UTF_8));
        return ns + ":" + path;
    }

    private static JsonArray point(Vector3f p, Vector3f pivot, float scale) {
        JsonArray a = new JsonArray();
        a.add(clamp((p.x - pivot.x) / scale + 8));
        a.add(clamp((p.y - pivot.y) / scale + 8));
        a.add(clamp((p.z - pivot.z) / scale + 8));
        return a;
    }

    private static float clamp(float v) { return Math.max(-16f, Math.min(32f, round(v))); }

    private static float round(float v) { return Math.round(v * 10000f) / 10000f; }
}
