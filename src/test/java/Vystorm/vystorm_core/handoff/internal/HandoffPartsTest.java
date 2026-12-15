package Vystorm.vystorm_core.handoff.internal;

import Vystorm.vystorm_core.database.SharedDatabase;
import Vystorm.vystorm_core.database.StorageMode;
import Vystorm.vystorm_core.handoff.SectionCodec;
import Vystorm.vystorm_core.network.core.SwitchSignal;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class HandoffPartsTest {
    @TempDir Path dir;

    @Test void givenStorageTypes_whenResolved_thenAutoFollowsTheSharedDatabase() {
        assertEquals(StorageMode.LOCAL, StorageMode.resolve("auto", SharedDatabase.Status.DISABLED));
        assertEquals(StorageMode.LOCAL, StorageMode.resolve(null, SharedDatabase.Status.DISABLED));
        assertEquals(StorageMode.SHARED, StorageMode.resolve("AUTO", SharedDatabase.Status.AVAILABLE));
        assertEquals(StorageMode.SHARED, StorageMode.resolve("", SharedDatabase.Status.AVAILABLE));
        assertEquals(StorageMode.SHARED_UNAVAILABLE, StorageMode.resolve("auto", SharedDatabase.Status.FAILED), "never fork into files");
        assertEquals(StorageMode.SHARED_UNAVAILABLE, StorageMode.resolve("mysql", SharedDatabase.Status.DISABLED));
        assertEquals(StorageMode.SHARED, StorageMode.resolve("mariadb", SharedDatabase.Status.AVAILABLE));
        assertEquals(StorageMode.LOCAL, StorageMode.resolve("yaml", SharedDatabase.Status.AVAILABLE), "explicit files stay files");
    }

    @Test void givenRows_whenChecked_thenNewerSchemaOrMinecraftIsRefused() {
        HandoffStore.StoredRow row = new HandoffStore.StoredRow("skills", "levels", 2, 4325, "w", 1, new byte[0]);
        assertEquals(RowCheck.OK, RowCheck.of(row, 2, 4325));
        assertEquals(RowCheck.OK, RowCheck.of(row, 3, 4400), "older rows are read and migrated by the codec");
        assertEquals(RowCheck.NEWER_SCHEMA, RowCheck.of(row, 1, 4325));
        assertEquals(RowCheck.NEWER_MINECRAFT, RowCheck.of(row, 2, 3839), "26.x data on a 1.20.6 server");
        assertEquals(RowCheck.OK, RowCheck.of(row, 2, 0), "unknown server version: stamp not compared");
    }

    @Test void givenSwitchSignal_whenRoundTripped_thenSameAndGarbageIsIgnored() {
        SwitchSignal signal = new SwitchSignal(UUID.randomUUID(), "lobby", "survival");
        assertEquals(Optional.of(signal), SwitchSignal.decode(signal.encode()));
        assertEquals(Optional.of(new SwitchSignal(signal.player(), "", "survival")),
                SwitchSignal.decode(new SwitchSignal(signal.player(), null, "survival").encode()));
        assertTrue(SwitchSignal.decode(new byte[] {9, 1, 2}).isEmpty());
        assertTrue(SwitchSignal.decode(null).isEmpty());
        assertEquals("vystorm:switch", SwitchSignal.CHANNEL);
    }

    @Test void givenNoNames_whenResolvingServerId_thenGeneratedOnceAndBoundToTheFolder() throws Exception {
        Path data = dir.resolve("plugins/vystorm_core");
        Path root = dir.resolve("server-a");
        String first = HandoffSettings.resolveServerId("", "", data, root);
        assertTrue(first.matches("srv-[0-9a-f]{8}"), first);
        assertEquals(first, HandoffSettings.resolveServerId("", "", data, root));
        assertNotEquals(first, HandoffSettings.resolveServerId("", "", data, dir.resolve("copied-server")), "a copied folder gets its own id");
        assertEquals("survival", HandoffSettings.resolveServerId("", "survival", data, root));
        assertEquals("eu-1", HandoffSettings.resolveServerId("eu-1", "survival", data, root));
        assertTrue(Files.exists(data.resolve("handoff/server.properties")));
    }

    @Test void givenSettings_whenDefaults_thenRenewalIsAThirdOfTheLease() {
        HandoffSettings settings = HandoffSettings.defaults();
        assertTrue(settings.enabled());
        assertEquals(15_000, settings.renewMillis());
        assertEquals(10_000, settings.waitMillis());
        assertTrue(settings.takeOverAfterWait());
    }

    @Test void givenRecovery_whenWrittenAndRead_thenSameSections() throws Exception {
        RecoveryFiles files = new RecoveryFiles(dir.resolve("recovery"));
        UUID player = UUID.randomUUID();
        HandoffStore.SectionWrite write = new HandoffStore.SectionWrite("skills", "levels", 3, 4325, "core 0.88.0", "xä\u0000y".getBytes(StandardCharsets.UTF_8));
        Path file = files.write(new RecoveryFiles.Recovery(player, "survival", 7, 123L, "quit: db down", List.of(write)));
        assertEquals(List.of(file), files.list());
        RecoveryFiles.Recovery back = files.read(files.resolve(file.getFileName().toString()));
        assertEquals(player, back.player());
        assertEquals(7, back.epoch());
        assertEquals(1, back.sections().size());
        assertArrayEquals(write.payload(), back.sections().get(0).payload());
        assertEquals("levels", back.sections().get(0).section());
        files.markRestored(file);
        assertTrue(files.list().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> files.resolve("../secret"));
    }

    @Test void givenCodecs_whenRoundTripped_thenValuesSurvive() {
        assertEquals("grüße", SectionCodec.text().decode(SectionCodec.text().encode("grüße"), 1));
        byte[] raw = {1, 2, 3};
        assertArrayEquals(raw, SectionCodec.bytes().decode(SectionCodec.bytes().encode(raw), 1));
        SectionCodec<Integer> migrating = SectionCodec.of(v -> Integer.toString(v).getBytes(StandardCharsets.UTF_8),
                (data, schema) -> Integer.parseInt(new String(data, StandardCharsets.UTF_8)) * (schema == 1 ? 10 : 1));
        assertEquals(50, migrating.decode("5".getBytes(StandardCharsets.UTF_8), 1), "schema 1 values are migrated");
    }
}
