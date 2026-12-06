package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class ModelBakerTest {
    static BakedModel baked() throws Exception { return ModelBaker.bake(BbModelParserTest.golem(), "vystorm_core"); }

    static BakedBone bone(BakedModel model, String name) {
        return model.bones().stream().filter(b -> b.name().equals(name)).findFirst().orElseThrow(() -> new AssertionError("no bone " + name));
    }

    static JsonObject json(BakedModel model, String path) {
        byte[] bytes = model.packFiles().get(path);
        assertNotNull(bytes, "missing " + path + " in " + model.packFiles().keySet());
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test void givenOddRotationCube_whenBaked_thenOwnSubBoneWithoutElementRotation() throws Exception {
        BakedModel model = baked();
        BakedBone sub = bone(model, "arm#0");
        assertEquals("arm", sub.parent());
        assertEquals(new Vector3f(8, 22, 0), sub.pivot());
        assertEquals(new Vector3f(30, 30, 0), sub.rotation());
        JsonObject subModel = json(model, "assets/vystorm_core/models/item/model/test_golem/arm_0.json");
        for (JsonElement element : subModel.getAsJsonArray("elements")) assertFalse(element.getAsJsonObject().has("rotation"));
        // the 22.5 degree cube on one axis stays an element of the arm, with its rotation
        JsonObject arm = json(model, "assets/vystorm_core/models/item/model/test_golem/arm.json");
        assertEquals(1, arm.getAsJsonArray("elements").size());
        JsonObject rotation = arm.getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonObject("rotation");
        assertEquals("z", rotation.get("axis").getAsString());
        assertEquals(22.5, rotation.get("angle").getAsDouble(), 1e-6);
    }

    @Test void givenBakedModel_whenElementsRead_thenAllWithinItemRange() throws Exception {
        BakedModel model = baked();
        int models = 0;
        for (Map.Entry<String, byte[]> file : model.packFiles().entrySet()) {
            if (!file.getKey().contains("/models/item/")) continue;
            models++;
            JsonObject json = JsonParser.parseString(new String(file.getValue(), StandardCharsets.UTF_8)).getAsJsonObject();
            for (JsonElement element : json.getAsJsonArray("elements")) {
                for (String corner : List.of("from", "to")) {
                    JsonArray v = element.getAsJsonObject().getAsJsonArray(corner);
                    for (JsonElement c : v) assertTrue(c.getAsDouble() >= -16 && c.getAsDouble() <= 32, file.getKey() + " " + corner + " " + v);
                }
            }
        }
        assertEquals(4, models, "body, head, arm, arm#0");
    }

    @Test void givenLargeBone_whenBaked_thenScaledDownAndScaleStored() throws Exception {
        String big = "{\"elements\":[{\"uuid\":\"c\",\"from\":[-40,0,-2],\"to\":[40,4,2],\"origin\":[0,0,0],\"faces\":{\"north\":{\"uv\":[0,0,1,1],\"texture\":0}}}],"
                + "\"outliner\":[{\"name\":\"blade\",\"uuid\":\"g\",\"origin\":[0,0,0],\"children\":[\"c\"]}],\"textures\":[]}";
        BakedModel model = ModelBaker.bake(BbModelParser.parse("vystorm_core:big", new java.io.StringReader(big)), "vystorm_core");
        BakedBone blade = bone(model, "blade");
        assertEquals(40f / 24f, blade.scale(), 1e-4);
        JsonArray from = json(model, "assets/vystorm_core/models/item/model/big/blade.json").getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonArray("from");
        assertEquals(-16, from.get(0).getAsDouble(), 1e-3);
    }

    @Test void givenHitboxAndHitBones_whenBaked_thenNoItemModels() throws Exception {
        BakedModel model = baked();
        assertTrue(model.bones().stream().noneMatch(b -> b.name().equals("hitbox")), "the hitbox bone only sizes the hitbox");
        BakedBone hit = bone(model, "hit_core");
        assertNull(hit.assetKey());
        assertEquals(new Vector3f(6f / 16, 6f / 16, 2f / 16), hit.hitSize());
        assertEquals("vystorm_core:model/test_golem/head", bone(model, "head").assetKey());
        assertTrue(model.packFiles().containsKey("assets/vystorm_core/items/model/test_golem/head.json"));
    }

    @Test void givenTexture_whenBaked_thenWrittenUnderItemAtlasAndReferenced() throws Exception {
        BakedModel model = baked();
        assertTrue(model.packFiles().containsKey("assets/vystorm_core/textures/item/model/test_golem/golem.png"));
        JsonObject body = json(model, "assets/vystorm_core/models/item/model/test_golem/body.json");
        assertEquals("vystorm_core:item/model/test_golem/golem", body.getAsJsonObject("textures").get("0").getAsString());
        JsonObject faces = body.getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonObject("faces");
        assertFalse(faces.has("down"), "a face without texture is left out");
        JsonArray uv = faces.getAsJsonObject("north").getAsJsonArray("uv");
        assertEquals(6.0, uv.get(2).getAsDouble(), 1e-6, "12 of 32 pixels = 6 of 16");
    }

    @Test void givenParentChain_whenBaked_thenParentsBeforeChildren() throws Exception {
        List<String> names = baked().bones().stream().map(BakedBone::name).toList();
        assertTrue(names.indexOf("body") < names.indexOf("head"));
        assertTrue(names.indexOf("arm") < names.indexOf("arm#0"));
    }
}
