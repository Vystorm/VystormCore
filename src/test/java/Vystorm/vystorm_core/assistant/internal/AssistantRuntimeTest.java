package Vystorm.vystorm_core.assistant.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.assistant.AssistantAction;
import Vystorm.vystorm_core.assistant.AssistantAuditEntry;
import Vystorm.vystorm_core.assistant.AssistantAuditInterface;
import Vystorm.vystorm_core.assistant.AssistantKind;
import Vystorm.vystorm_core.assistant.AssistantOutcome;
import Vystorm.vystorm_core.assistant.AssistantResult;
import Vystorm.vystorm_core.assistant.AssistantTool;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class AssistantRuntimeTest {
    private final List<String> confirms = new ArrayList<>();
    private final List<AssistantAction.Runs> threads = new ArrayList<>();
    private AssistantRuntime runtime;
    private Plugin arena, assistant;

    @BeforeEach
    void setUp() {
        AssistantRuntime.Runner direct = new AssistantRuntime.Runner() {
            @Override public <T> CompletableFuture<T> run(Plugin caller, CommandSender asker, AssistantAction.Runs runs, Supplier<T> work) {
                threads.add(runs);
                try { return CompletableFuture.completedFuture(work.get()); }
                catch (RuntimeException failure) { return CompletableFuture.failedFuture(failure); }
            }
        };
        AssistantRuntime.Ui ui = new AssistantRuntime.Ui() {
            @Override public void confirm(Plugin caller, CommandSender asker, String pendingId, String title, String details) { confirms.add(pendingId); }
            @Override public void openAudit(Player admin) {}
        };
        runtime = new AssistantRuntime(direct, ui, new AssistantAuditLog(null, null), asker -> "de");
        arena = plugin("VystormArena");
        assistant = plugin("VystormAssistant");
    }

    private static Plugin plugin(String name) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn(name);
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    private static Player player(String name, String... nodes) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.nameUUIDFromBytes(name.getBytes()));
        Set<String> granted = Set.of(nodes);
        when(player.hasPermission(anyString())).thenAnswer(a -> granted.contains((String) a.getArgument(0)));
        return player;
    }

    private static JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private void registerDefaults(AtomicInteger runs) {
        runtime.register(arena, AssistantAction.builder("list").description("Lists arenas.").permission("arena.use")
                .executor(call -> { runs.incrementAndGet(); return AssistantResult.ok("a, b"); }).build());
        runtime.register(arena, AssistantAction.builder("create").description("Creates an arena.").permission("arena.admin")
                .kind(AssistantKind.CHANGE)
                .schema("{\"type\":\"object\",\"properties\":{\"name\":{\"type\":\"string\"},\"waves\":{\"type\":\"integer\"}},\"required\":[\"name\"]}")
                .executor(call -> { runs.incrementAndGet(); return AssistantResult.ok("created " + call.string("name", "?")).withUndo(runs::decrementAndGet); })
                .build());
    }

    @Test
    void givenPlayerWithoutAdminNode_whenToolsListed_thenOnlyPlayerToolOffered() {
        registerDefaults(new AtomicInteger());
        List<String> names = runtime.toolsFor(player("Alex", "arena.use")).stream().map(AssistantTool::name).toList();
        assertEquals(List.of("vystormarena__list"), names);
        List<String> admin = runtime.toolsFor(player("Op", "arena.use", "arena.admin")).stream().map(AssistantTool::name).toList();
        assertEquals(List.of("vystormarena__create", "vystormarena__list"), admin);
    }

    @Test
    void givenForgedAdminToolCall_whenPlayerCalls_thenRefusedNotRunAndAudited() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        Player alex = player("Alex", "arena.use");
        AssistantOutcome outcome = runtime.call(assistant, alex, "vystormarena__create", json("{\"name\":\"x\"}"), o -> {}).join();
        assertEquals(AssistantOutcome.Status.REFUSED, outcome.status());
        assertEquals(0, runs.get());
        assertTrue(confirms.isEmpty(), "no confirm for a refused call");
        AssistantAuditEntry entry = runtime.audit().recent(1).getFirst();
        assertEquals("REFUSED", entry.status());
        assertEquals("Alex", entry.asker());
    }

    @Test
    void givenUnknownTool_whenCalled_thenRefused() {
        registerDefaults(new AtomicInteger());
        AssistantOutcome outcome = runtime.call(assistant, player("Alex", "arena.use"), "core__op_me", new JsonObject(), o -> {}).join();
        assertEquals(AssistantOutcome.Status.REFUSED, outcome.status());
    }

    @Test
    void givenReadTool_whenCalled_thenRunsOnAskerThreadAndDone() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        AssistantOutcome outcome = runtime.call(assistant, player("Alex", "arena.use"), "vystormarena__list", new JsonObject(), o -> {}).join();
        assertEquals(AssistantOutcome.Status.DONE, outcome.status());
        assertEquals("a, b", outcome.text());
        assertEquals(List.of(AssistantAction.Runs.ASKER), threads);
        assertEquals(1, runs.get());
    }

    @Test
    void givenChangeTool_whenCalledAndConfirmed_thenRunsOnlyAfterConfirmAndAfterGetsResult() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        Player op = player("Op", "arena.use", "arena.admin");
        AtomicReference<AssistantOutcome> after = new AtomicReference<>();
        AssistantOutcome first = runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"pit\",\"waves\":5}"), after::set).join();
        assertEquals(AssistantOutcome.Status.NEEDS_CONFIRM, first.status());
        assertEquals(0, runs.get(), "nothing runs before the click");
        assertEquals(List.of(first.pending()), confirms);
        assertEquals(List.of(first.pending()), runtime.pending(op));

        assertFalse(runtime.confirm(player("Other", "arena.use", "arena.admin"), first.pending()), "only the asker confirms");
        assertTrue(runtime.confirm(op, first.pending()));
        assertEquals(1, runs.get());
        assertEquals(AssistantOutcome.Status.DONE, after.get().status());
        assertEquals("created pit", after.get().text());
        assertFalse(runtime.confirm(op, first.pending()), "a confirm runs once");
    }

    @Test
    void givenChangeTool_whenCancelled_thenNeverRuns() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        Player op = player("Op", "arena.use", "arena.admin");
        AtomicReference<AssistantOutcome> after = new AtomicReference<>();
        String id = runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"pit\"}"), after::set).join().pending();
        assertTrue(runtime.cancel(op, id));
        assertEquals(AssistantOutcome.Status.CANCELLED, after.get().status());
        assertEquals(0, runs.get());
        assertFalse(runtime.confirm(op, id));
    }

    @Test
    void givenPermissionRemovedBeforeConfirm_whenConfirmed_thenRefused() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        Player op = player("Op", "arena.use", "arena.admin");
        String id = runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"pit\"}"), o -> {}).join().pending();
        when(op.hasPermission("arena.admin")).thenReturn(false);
        assertFalse(runtime.confirm(op, id));
        assertEquals(0, runs.get());
    }

    @Test
    void givenBadParameters_whenCalled_thenRefusedBySchema() {
        registerDefaults(new AtomicInteger());
        Player op = player("Op", "arena.use", "arena.admin");
        assertEquals(AssistantOutcome.Status.REFUSED, runtime.call(assistant, op, "vystormarena__create", json("{}"), o -> {}).join().status());
        assertEquals(AssistantOutcome.Status.REFUSED, runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"a\",\"waves\":\"many\"}"), o -> {}).join().status());
        assertEquals(AssistantOutcome.Status.REFUSED, runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"a\",\"op\":true}"), o -> {}).join().status());
        assertEquals(AssistantOutcome.Status.REFUSED, runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"a\",\"waves\":2.5}"), o -> {}).join().status());
        assertTrue(confirms.isEmpty());
    }

    @Test
    void givenActionOnOthers_whenAskerLacksOthersNode_thenOnlySelfAllowed() {
        runtime.register(arena, AssistantAction.builder("stats").description("Stats of a player.").permission("arena.use")
                .schema("{\"type\":\"object\",\"properties\":{\"player\":{\"type\":\"string\"}}}")
                .targetsOthers("player", "arena.stats.others")
                .executor(call -> AssistantResult.ok("ok")).build());
        Player alex = player("Alex", "arena.use");
        assertEquals(AssistantOutcome.Status.DONE, runtime.call(assistant, alex, "vystormarena__stats", json("{\"player\":\"alex\"}"), o -> {}).join().status());
        assertEquals(AssistantOutcome.Status.DONE, runtime.call(assistant, alex, "vystormarena__stats", new JsonObject(), o -> {}).join().status());
        assertEquals(AssistantOutcome.Status.REFUSED, runtime.call(assistant, alex, "vystormarena__stats", json("{\"player\":\"Notch\"}"), o -> {}).join().status());
        Player mod = player("Mod", "arena.use", "arena.stats.others");
        assertEquals(AssistantOutcome.Status.DONE, runtime.call(assistant, mod, "vystormarena__stats", json("{\"player\":\"Notch\"}"), o -> {}).join().status());
    }

    @Test
    void givenThrowingAction_whenCalled_thenFailedAndAudited() {
        runtime.register(arena, AssistantAction.builder("boom").description("Fails.").permission("")
                .executor(call -> { throw new IllegalStateException("x"); }).build());
        AssistantOutcome outcome = runtime.call(assistant, player("Alex"), "vystormarena__boom", new JsonObject(), o -> {}).join();
        assertEquals(AssistantOutcome.Status.FAILED, outcome.status());
        assertEquals("FAILED", runtime.audit().recent(1).getFirst().status());
    }

    @Test
    void givenDoneChangeWithUndo_whenAdminUndoes_thenUndoRunsOnceAndIsAudited() {
        AtomicInteger runs = new AtomicInteger();
        registerDefaults(runs);
        Player op = player("Op", "arena.use", "arena.admin", AssistantAuditInterface.PERMISSION);
        String id = runtime.call(assistant, op, "vystormarena__create", json("{\"name\":\"pit\"}"), o -> {}).join().pending();
        runtime.confirm(op, id);
        AssistantAuditEntry done = runtime.audit().recent(1).getFirst();
        assertTrue(done.undoable());
        assertNotNull(runtime.undo(player("Alex", "arena.use"), done.id()), "players cannot undo");
        assertNull(runtime.undo(op, done.id()));
        assertEquals(0, runs.get());
        assertNotNull(runtime.undo(op, done.id()), "an undo runs once");
        assertEquals("UNDONE", runtime.audit().recent(1).getFirst().status());
        assertFalse(runtime.audit().recent(5).stream().filter(e -> e.id() == done.id()).findFirst().orElseThrow().undoable());
    }

    @Test
    void givenDisabledPlugin_whenReleased_thenToolsKnowledgeAndContextGone() {
        registerDefaults(new AtomicInteger());
        runtime.knowledge(arena, "basics", asker -> "Arenas are fights.");
        runtime.context(arena, asker -> java.util.Map.of("arena", "none"));
        Player alex = player("Alex", "arena.use");
        assertEquals("Arenas are fights.", runtime.knowledge(alex).get("VystormArena/basics"));
        assertEquals("none", runtime.context(alex).get("VystormArena").get("arena"));
        runtime.release(arena);
        assertTrue(runtime.toolsFor(alex).isEmpty());
        assertTrue(runtime.knowledge(alex).isEmpty());
        assertTrue(runtime.context(alex).isEmpty());
    }

    @Test
    void givenFailingKnowledge_whenCollected_thenLeftOut() {
        runtime.knowledge(arena, "broken", asker -> { throw new IllegalStateException("no"); });
        runtime.knowledge(arena, "ok", asker -> "fine");
        assertEquals(java.util.Map.of("VystormArena/ok", "fine"), runtime.knowledge(player("Alex")));
    }

    @Test
    void givenLongPluginName_whenToolNamed_thenFitsApiLimit() {
        String name = AssistantRuntime.toolName("A Very Long Plugin Name With Spaces!!", "abcdefghijklmnopqrstuvwxyz0123456789abcd");
        assertTrue(name.matches("[a-z0-9_-]{1,64}"), name);
    }

    @Test
    void givenBadActionId_whenBuilt_thenRejected() {
        assertThrows(IllegalArgumentException.class, () -> AssistantAction.builder("Bad Id"));
        assertThrows(IllegalArgumentException.class, () -> AssistantAction.builder("ok").schema("[1]"));
    }
}
