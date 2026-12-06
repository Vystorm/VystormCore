package Vystorm.vystorm_core.item.look;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * The pack files of one look, all under the look's namespace: item texture and model, the 1.21.4+ item definition
 * and, for armor, the worn layer textures and the equipment asset ({@code equipment/}). Never a file outside the
 * look's namespace. Pure, no server access.
 *
 * @since 0.75.0
 */
public final class LookPackWriter {
    private LookPackWriter() {}

    /** The files for Minecraft 1.21.4 and newer clients, the only clients Core's pack targets. */
    public static Map<String, byte[]> files(LookSpec spec) {
        String ns = spec.namespace(), id = spec.id();
        String base = "assets/" + ns + "/";
        Map<String, byte[]> files = new TreeMap<>();
        files.put(base + "textures/item/" + id + ".png", spec.itemTexturePng());
        files.put(base + "models/item/" + id + ".json", utf8("{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"" + ns + ":item/" + id + "\"}}"));
        files.put(base + "items/" + id + ".json", utf8("{\"model\":{\"type\":\"minecraft:model\",\"model\":\"" + ns + ":item/" + id + "\"}}"));
        if (spec.armor()) {
            StringBuilder layers = new StringBuilder();
            if (spec.armorLayer1Png() != null) {
                files.put(base + "textures/entity/equipment/humanoid/" + id + ".png", spec.armorLayer1Png());
                layers.append("\"humanoid\":[{\"texture\":\"").append(ns).append(':').append(id).append("\"}]");
            }
            if (spec.armorLayer2Png() != null) {
                files.put(base + "textures/entity/equipment/humanoid_leggings/" + id + ".png", spec.armorLayer2Png());
                if (!layers.isEmpty()) layers.append(',');
                layers.append("\"humanoid_leggings\":[{\"texture\":\"").append(ns).append(':').append(id).append("\"}]");
            }
            files.put(base + "equipment/" + id + ".json", utf8("{\"layers\":{" + layers + "}}"));
        }
        return files;
    }

    private static byte[] utf8(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
