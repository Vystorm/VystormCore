package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStreamReader;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class BbModelParserTest {
    static BbModel golem() throws Exception {
        try (Reader in = new InputStreamReader(Objects.requireNonNull(BbModelParserTest.class.getResourceAsStream("/models/test_golem.bbmodel")), StandardCharsets.UTF_8)) {
            return BbModelParser.parse("vystorm_core:test_golem", in);
        }
    }

    static BbBone bone(BbModel model, String name) {
        return model.bones().stream().filter(b -> b.name().equals(name)).findFirst().orElseThrow(() -> new AssertionError("no bone " + name));
    }

    @Test void givenGolem_whenParsed_thenBoneHierarchy() throws Exception {
        BbModel model = golem();
        assertEquals("vystorm_core:test_golem", model.id());
        assertEquals("body", bone(model, "head").parent());
        assertEquals("body", bone(model, "arm").parent());
        assertNull(bone(model, "body").parent());
        assertEquals(new Vector3f(0, 24, 0), bone(model, "head").pivot());
        assertEquals(2, bone(model, "arm").cubes().size());
        assertEquals(new Vector3f(30, 30, 0), bone(model, "arm").cubes().getFirst().rotation());
        assertEquals(1, model.textures().size());
        assertTrue(model.textures().getFirst().png().length > 0);
        assertEquals(32, model.textures().getFirst().uvWidth());
    }

    @Test void givenGolem_whenParsed_thenAnimationKeyframes() throws Exception {
        BbAnimation idle = golem().animations().get("idle");
        assertEquals(LoopMode.LOOP, idle.loop());
        assertEquals(2.0f, idle.lengthSeconds());
        BbTrack head = idle.tracks().get("head");
        Keyframe second = head.rotation().get(1);
        assertEquals(1.0f, second.time());
        assertEquals(new Vector3f(10, 0, 0), second.value());
        assertEquals(Interp.CATMULLROM, second.interp());
        BbAnimation attack = golem().animations().get("attack");
        assertEquals(LoopMode.ONCE, attack.loop());
        assertEquals(Interp.STEP, attack.tracks().get("arm").position().getFirst().interp());
        assertEquals(new Vector3f(1.5f, 1.5f, 1.5f), attack.tracks().get("arm").scale().getFirst().value());
    }

    @Test void givenHitboxBone_whenParsed_thenHitboxSize() throws Exception {
        BbModel model = golem();
        assertEquals(1.0f, model.hitboxWidth(), 1e-6);
        assertEquals(2.5f, model.hitboxHeight(), 1e-6);
    }

    @Test void givenNoHitboxBone_whenParsed_thenDefaultOneByTwo() {
        BbModel model = BbModelParser.parse("a:b", new StringReader("{\"elements\":[],\"outliner\":[],\"textures\":[]}"));
        assertEquals(1.0f, model.hitboxWidth());
        assertEquals(2.0f, model.hitboxHeight());
        assertTrue(model.animations().isEmpty());
    }

    @Test void givenBrokenJson_whenParsed_thenIllegalArgument() {
        assertThrows(IllegalArgumentException.class, () -> BbModelParser.parse("a:b", new StringReader("{not json")));
        assertThrows(IllegalArgumentException.class, () -> BbModelParser.parse("nocolon", new StringReader("{}")));
    }

    @Test void givenMolangValue_whenParsed_thenZeroNotThrow() {
        String json = "{\"outliner\":[{\"name\":\"b\",\"uuid\":\"u\",\"origin\":[0,0,0],\"children\":[]}],\"animations\":[{\"name\":\"x\",\"loop\":\"hold\",\"length\":1,"
                + "\"animators\":{\"u\":{\"name\":\"b\",\"type\":\"bone\",\"keyframes\":[{\"channel\":\"rotation\",\"time\":0,\"data_points\":[{\"x\":\"math.sin(q.anim_time)\",\"y\":1,\"z\":\"\"}]}]}}}]}";
        BbModel model = BbModelParser.parse("a:b", new StringReader(json));
        assertEquals(LoopMode.HOLD, model.animations().get("x").loop());
        assertEquals(new Vector3f(0, 1, 0), model.animations().get("x").tracks().get("b").rotation().getFirst().value());
        assertEquals(Interp.LINEAR, model.animations().get("x").tracks().get("b").rotation().getFirst().interp());
    }
}
