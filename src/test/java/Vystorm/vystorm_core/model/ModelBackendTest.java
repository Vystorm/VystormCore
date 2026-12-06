package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class ModelBackendTest {
    @Test void givenAuto_whenBridgeInstalled_thenBridgePreferred() {
        assertEquals(ModelBackend.MODELENGINE, ModelBackend.choose(ModelBackend.AUTO, true, false));
        assertEquals(ModelBackend.MODELENGINE, ModelBackend.choose(ModelBackend.AUTO, true, true), "ModelEngine first when both are there");
        assertEquals(ModelBackend.BETTERMODEL, ModelBackend.choose(ModelBackend.AUTO, false, true));
        assertEquals(ModelBackend.OWN, ModelBackend.choose(ModelBackend.AUTO, false, false));
    }

    @Test void givenOwn_whenBridgesInstalled_thenOwn() {
        assertEquals(ModelBackend.OWN, ModelBackend.choose(ModelBackend.OWN, true, true));
        assertEquals(ModelBackend.OWN, ModelBackend.choose(null, true, true), "no setting = own");
    }

    @Test void givenMissingBridge_whenChosen_thenOwn() {
        assertEquals(ModelBackend.OWN, ModelBackend.choose(ModelBackend.MODELENGINE, false, true));
        assertEquals(ModelBackend.OWN, ModelBackend.choose(ModelBackend.BETTERMODEL, true, false));
        assertEquals(ModelBackend.BETTERMODEL, ModelBackend.choose(ModelBackend.BETTERMODEL, false, true));
    }

    @Test void givenConfigText_whenParsed_thenBackendOrOwn() {
        assertEquals(ModelBackend.AUTO, ModelBackend.parse("auto"));
        assertEquals(ModelBackend.MODELENGINE, ModelBackend.parse(" ModelEngine "));
        assertEquals(ModelBackend.BETTERMODEL, ModelBackend.parse("bettermodel"));
        assertEquals(ModelBackend.OWN, ModelBackend.parse("nonsense"));
        assertEquals(ModelBackend.OWN, ModelBackend.parse(null));
    }
}
