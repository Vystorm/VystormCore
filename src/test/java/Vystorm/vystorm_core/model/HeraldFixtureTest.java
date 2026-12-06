package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/** The real Blood Herald model of BloodMoon (Blockbench 4.10, free format) parses, bakes and samples. */
class HeraldFixtureTest {
    static BbModel herald() throws Exception {
        try (Reader in = new InputStreamReader(Objects.requireNonNull(HeraldFixtureTest.class.getResourceAsStream("/models/herald.bbmodel")), StandardCharsets.UTF_8)) {
            return BbModelParser.parse("bloodmoon:herald", in);
        }
    }

    @Test void givenHerald_whenParsedAndBaked_thenBonesAnimationsAndHitbox() throws Exception {
        BbModel model = herald();
        assertEquals(14, model.animations().size(), model.animations().keySet().toString());
        for (String name : List.of("idle", "walk", "spawn", "death", "hurt", "attack_cleave", "attack_slam", "attack_charge_windup",
                "attack_charge", "cast_pillars", "cast_nova", "summon", "drain", "enrage"))
            assertTrue(model.animations().containsKey(name), name);
        assertEquals(2.4f, model.hitboxWidth(), 0.01f);
        assertEquals(4.2f, model.hitboxHeight(), 0.01f);
        Set<String> parsed = new TreeSet<>();
        model.bones().forEach(b -> parsed.add(b.name()));
        assertTrue(parsed.containsAll(List.of("body", "chest_core", "head", "arm_l", "arm_r", "cleaver", "leg_l", "leg_r", "hitbox", "hit_upper", "hit_cleaver")), parsed.toString());
        BakedModel baked = ModelBaker.bake(model, "bloodmoon");
        // 26 outliner groups; baking drops the hitbox bone: 25 bones incl. hit_upper and hit_cleaver
        assertEquals(26, model.bones().size(), parsed.toString());
        assertEquals(25, baked.bones().size(), baked.bones().stream().map(BakedBone::name).toList().toString());
        assertTrue(baked.bone("hit_upper").hitBone() && baked.bone("hit_cleaver").hitBone());
        assertNull(baked.bone("hitbox"));
        assertTrue(baked.bone("chest_core").glow(), "the blood core glows");
        assertFalse(baked.bone("head").glow());
        assertEquals(1, baked.packFiles().keySet().stream().filter(p -> p.endsWith(".png")).count(), "one atlas texture");
        assertFalse(AnimationSampler.sample(baked, List.of(new ActiveAnimation(model.animations().get("attack_cleave"), 0.5f, 1)), 0).isEmpty());
    }
}
