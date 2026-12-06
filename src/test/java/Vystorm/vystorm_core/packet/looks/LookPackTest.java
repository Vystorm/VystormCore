package Vystorm.vystorm_core.packet.looks;

import static org.junit.jupiter.api.Assertions.*;
import Vystorm.vystorm_core.packet.internal.looks.LookPack;
import Vystorm.vystorm_core.packet.internal.looks.LookPool.State;
import com.google.gson.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class LookPackTest {
    final String first = "minecraft:note_block[instrument=harp,note=0,powered=false]";
    final String second = first.replace("note=0","note=1");
    JsonObject variants() {
        var states = List.of(new State(LookFamily.NOTE_BLOCK,first,1,1),new State(LookFamily.NOTE_BLOCK,second,2,1));
        byte[] file = LookPack.files(states,Map.of(second,"a:block/ore")).get("assets/minecraft/blockstates/note_block.json");
        return JsonParser.parseString(new String(file,StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("variants");
    }
    @Test void packHasAllVariants() {
        assertEquals(2,variants().size());
        assertEquals("a:block/ore",variants().getAsJsonObject("instrument=harp,note=1,powered=false").get("model").getAsString());
    }
    @Test void mushroomKeepsVanillaFacesOnlyOnOrdinaryCells() {
        String ordinary = "minecraft:brown_mushroom_block[down=false,east=false,north=true,south=false,up=true,west=false]";
        String marked = ordinary.replace("down=false","down=true");
        var states = List.of(new State(LookFamily.MUSHROOM, ordinary, 1, 1), new State(LookFamily.MUSHROOM, marked, 2, 1));
        byte[] file = LookPack.files(states, Map.of(marked,"a:block/ore")).get("assets/minecraft/blockstates/brown_mushroom_block.json");
        var parts = JsonParser.parseString(new String(file, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("multipart");
        assertEquals("a:block/ore", parts.get(0).getAsJsonObject().getAsJsonObject("apply").get("model").getAsString());
        assertEquals("true", parts.get(0).getAsJsonObject().getAsJsonObject("when").get("down").getAsString());
        for (int i = 1; i < parts.size(); i++) {
            var when = parts.get(i).getAsJsonObject().getAsJsonObject("when").getAsJsonArray("AND");
            var unchanged = when.get(1).getAsJsonObject().getAsJsonArray("OR");
            assertEquals(1, unchanged.size());
            assertEquals("false", unchanged.get(0).getAsJsonObject().get("down").getAsString());
        }
    }

    @Test void packVanillaVariantsUnchanged() {
        assertEquals("minecraft:block/note_block",variants().getAsJsonObject("instrument=harp,note=0,powered=false").get("model").getAsString());
    }
}
