package Vystorm.vystorm_core.inbox.internal;

import org.mockito.Mockito;
import org.mockito.ArgumentCaptor;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.inbox.Inbox;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InboxStoreTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final long NOW = 1_000_000_000_000L;

    @TempDir Path folder;

    @Test void givenCombinedReminderWhenReconnectingThenOnlyChangedContentsAreSent() {
        var core = Mockito.mock(Plugin.class);
        Mockito.when(core.namespace()).thenReturn("core");
        var viewer = Mockito.mock(Player.class);
        var pdc = Mockito.mock(org.bukkit.persistence.PersistentDataContainer.class);
        Mockito.when(viewer.getPersistentDataContainer()).thenReturn(pdc);
        var key = new org.bukkit.NamespacedKey(core, "pref.join-reminder");
        var fingerprint = new java.util.concurrent.atomic.AtomicReference<String>();
        Mockito.when(pdc.get(key, org.bukkit.persistence.PersistentDataType.STRING)).thenAnswer(call -> fingerprint.get());
        Mockito.doAnswer(call -> { fingerprint.set(call.getArgument(2)); return null; }).when(pdc)
                .set(Mockito.eq(key), Mockito.eq(org.bukkit.persistence.PersistentDataType.STRING), Mockito.anyString());
        var reminder = new JoinReminders();
        var news = net.kyori.adventure.text.Component.text("News").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vmenu news"));
        var mail = net.kyori.adventure.text.Component.text("Mail").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/vmenu inbox"));
        reminder.add("news", "1", news);
        reminder.add("inbox", "1", mail);
        reminder.send(core, viewer);
        reminder.send(core, viewer);
        var line = ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class);
        Mockito.verify(viewer).sendMessage(line.capture());
        var json = net.kyori.adventure.text.serializer.gson.GsonComponentSerializer.gson().serialize(line.getValue());
        assertTrue(json.contains("/vmenu news") && json.contains("/vmenu inbox") && json.contains("/vsettings snooze-reminders"));
        var changed = new JoinReminders();
        changed.add("inbox", "2", mail);
        changed.send(core, viewer);
        Mockito.verify(viewer, Mockito.times(2)).sendMessage(Mockito.any(net.kyori.adventure.text.Component.class));
    }

    @Test void givenCommittedRetryWhenOldQueueFileSurvivesThenItIsNotReplayed() throws Exception {
        Files.writeString(folder.resolve(PLAYER + ".yml"), "messages: [unclosed");
        var failed = new InboxStore(folder);
        org.junit.jupiter.api.Assertions.assertNull(failed.add(PLAYER, NOW, "P", "", "", List.of(), "Once", 50, 0));
        Path spool = folder.resolve("retry").resolve(PLAYER + ".yml");
        byte[] queue = Files.readAllBytes(spool);
        assertEquals(1, new InboxStore(folder).retry().size());
        Files.write(spool, queue);
        var restarted = new InboxStore(folder);
        assertTrue(restarted.retry().isEmpty());
        assertEquals(1, restarted.messages(PLAYER, NOW, 0).size());
        assertFalse(Files.exists(spool));
    }

    @Test void givenFailedDeliveryWhenEvictedThenRetryKeepsTheMessage() throws Exception {
        Path blocked = Files.createFile(folder.resolve("blocked"));
        InboxStore store = new InboxStore(blocked);
        org.junit.jupiter.api.Assertions.assertNull(store.add(PLAYER, NOW, "P", "", "", List.of(), "Waiting", 50, 0));
        store.evict(PLAYER);
        Files.delete(blocked);
        store.retry();
        assertEquals("Waiting", new InboxStore(blocked).messages(PLAYER, NOW, 0).getFirst().text());
    }

    @Test void givenReadAndUnreadWhenFullThenKeepOlderUnread() {
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "older", 2, 0);
        var read = store.add(PLAYER, NOW, "P", "", "", List.of(), "read", 2, 0);
        store.markRead(PLAYER, List.of(read));
        store.add(PLAYER, NOW, "P", "", "", List.of(), "new", 2, 0);
        assertEquals(List.of("new", "older"), store.messages(PLAYER, NOW, 0).stream().map(InboxStore.Message::text).toList());
    }

    @Test void givenKeyMessageWhenReloadedThenFallbackSurvives() {
        new InboxStore(folder).add(PLAYER, NOW, "P", "demo", "key", List.of(), "Readable", 50, 0);
        assertEquals("Readable", new InboxStore(folder).messages(PLAYER, NOW, 0).getFirst().text());
    }

    @Test
    void givenKeyMessage_whenReloaded_thenNamespaceKeyAndArgsSurvive() {
        new InboxStore(folder).add(PLAYER, NOW, "VystormEstates", "vystormestates", "inbox.rent-expired", List.of("plot", "Harbour 3"), "", 50, 30);
        var messages = new InboxStore(folder).messages(PLAYER, NOW, 30);
        assertEquals(1, messages.size());
        var m = messages.getFirst();
        assertEquals("vystormestates", m.namespace());
        assertEquals("inbox.rent-expired", m.key());
        assertEquals(List.of("plot", "Harbour 3"), m.args());
        assertFalse(m.read());
        assertFalse(m.plain());
    }

    @Test
    void givenMoreThanLimit_whenAdding_thenOldestAreDropped() {
        InboxStore store = new InboxStore(folder);
        for (int i = 0; i < 5; i++) store.add(PLAYER, NOW + i, "P", "", "", List.of(), "message " + i, 3, 30);
        var messages = store.messages(PLAYER, NOW + 10, 30);
        assertEquals(List.of("message 4", "message 3", "message 2"), messages.stream().map(InboxStore.Message::text).toList());
    }

    @Test
    void givenOldMessage_whenListing_thenItIsHiddenAndPrunedOnNextWrite() {
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "old", 50, 30);
        long later = NOW + 31 * InboxStore.DAY;
        assertTrue(store.messages(PLAYER, later, 30).isEmpty());
        store.add(PLAYER, later, "P", "", "", List.of(), "new", 50, 30);
        assertEquals(List.of("new"), new InboxStore(folder).messages(PLAYER, later, 0).stream().map(InboxStore.Message::text).toList());
    }

    @Test
    void givenUnread_whenMarkedReadAndDeleted_thenCountsFollow() {
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "a", 50, 30);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "b", 50, 30);
        assertEquals(2, store.unread(PLAYER, NOW, 30));
        store.markRead(PLAYER, store.messages(PLAYER, NOW, 30).subList(0, 1));
        assertEquals(1, store.unread(PLAYER, NOW, 30));
        store.markRead(PLAYER);
        assertEquals(0, store.unread(PLAYER, NOW, 30));
        store.add(PLAYER, NOW, "P", "", "", List.of(), "c", 50, 30);
        assertEquals(2, store.deleteRead(PLAYER));
        assertEquals(List.of("c"), new InboxStore(folder).messages(PLAYER, NOW, 30).stream().map(InboxStore.Message::text).toList());
    }

    @Test
    void givenColourCodesAndLineBreaks_whenStored_thenTextIsPlainSingleLine() {
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "§cRed\nline\ttwo", 50, 30);
        assertEquals("&cRed line two", store.messages(PLAYER, NOW, 30).getFirst().text());
    }

    @Test
    void givenDeletePreview_whenAnotherPageIsRead_thenDeleteOnlyConfirmedMessages() {
        InboxStore store = new InboxStore(folder);
        for (int i = 0; i < 7; i++) store.add(PLAYER, NOW, "P", "", "", List.of(), "message " + i, 50, 30);
        var all = store.messages(PLAYER, NOW, 30);
        store.markRead(PLAYER, all.subList(0, 5));
        assertEquals(2, new InboxStore(folder).unread(PLAYER, NOW, 30));
        var confirmed = store.messages(PLAYER, NOW, 30).stream().filter(InboxStore.Message::read).toList();
        store.markRead(PLAYER, all.subList(5, 7));
        assertEquals(5, store.deleteRead(PLAYER, confirmed));
        assertEquals(2, new InboxStore(folder).messages(PLAYER, NOW, 30).size());
    }

    @Test
    void givenTwoPagesWhenOpeningInboxThenHomeReturnsToMenuAndDeleteWaitsForConfirmation() {
        var core = Mockito.mock(Plugin.class);
        Mockito.when(core.getConfig()).thenReturn(new YamlConfiguration());
        var api = Mockito.mock(API.class, Mockito.RETURNS_DEEP_STUBS);
        var viewer = Mockito.mock(Player.class);
        Mockito.when(viewer.getUniqueId()).thenReturn(PLAYER);
        Mockito.when(viewer.hasPermission(Inbox.PERMISSION)).thenReturn(true);
        var store = new InboxStore(folder);
        var service = new InboxService(core, api, store);
        long now = System.currentTimeMillis();
        for (int i = 0; i < 7; i++) store.add(PLAYER, now, "P", "", "", List.of(), "message " + i, 50, 30);
        service.open(viewer, 0);
        var dialog = ArgumentCaptor.forClass(DialogRequest.class);
        Mockito.verify(api.dialogs()).open(Mockito.eq(core), Mockito.eq(viewer), dialog.capture());
        var page = dialog.getValue();
        assertEquals(2, store.unread(PLAYER, now, 30));
        page.buttons().getLast().action().accept(viewer, null);
        Mockito.verify(viewer).performCommand("vmenu");
        page.buttons().get(1).action().accept(viewer, null);
        assertEquals(7, store.messages(PLAYER, now, 30).size());
        Mockito.verify(api.dialogs(), Mockito.times(2)).open(Mockito.eq(core), Mockito.eq(viewer), dialog.capture());
        var confirm = dialog.getValue();
        assertTrue(PlainTextComponentSerializer.plainText()
                .serialize(confirm.body().getFirst().contents()).contains("5"));
        confirm.buttons().getFirst().action().accept(viewer, null);
        assertEquals(2, store.messages(PLAYER, now, 30).size());
    }

    @Test
    void givenEverythingDeleted_whenSaved_thenFileIsRemoved() throws Exception {
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "a", 50, 30);
        assertTrue(Files.exists(folder.resolve(PLAYER + ".yml")));
        store.markRead(PLAYER);
        store.deleteRead(PLAYER);
        assertFalse(Files.exists(folder.resolve(PLAYER + ".yml")));
    }

    @Test
    void givenBrokenFile_whenLoading_thenItIsMovedAsideAndNotOverwritten() throws Exception {
        Files.writeString(folder.resolve(PLAYER + ".yml"), "messages: [unclosed");
        InboxStore store = new InboxStore(folder);
        store.add(PLAYER, NOW, "P", "", "", List.of(), "a", 50, 30);
        assertFalse(Files.exists(folder.resolve(PLAYER + ".yml")));
        try (var files = Files.list(folder)) { assertEquals(1, files.filter(Files::isRegularFile).count()); }
        assertTrue(store.messages(PLAYER, NOW, 30).isEmpty());
        var restarted = new InboxStore(folder);
        assertEquals(1, restarted.retry().size());
        assertEquals("a", restarted.messages(PLAYER, NOW, 30).getFirst().text());
    }
}
