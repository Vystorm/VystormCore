package Vystorm.vystorm_core.assistant.internal;

import Vystorm.vystorm_core.assistant.AssistantAction;
import Vystorm.vystorm_core.assistant.AssistantAuditInterface;
import Vystorm.vystorm_core.assistant.AssistantCall;
import Vystorm.vystorm_core.assistant.AssistantContextProvider;
import Vystorm.vystorm_core.assistant.AssistantKind;
import Vystorm.vystorm_core.assistant.AssistantOutcome;
import Vystorm.vystorm_core.assistant.AssistantResult;
import Vystorm.vystorm_core.assistant.AssistantTool;
import Vystorm.vystorm_core.lifecycle.ProviderFailures;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The registries and the gate behind {@code api.assistant()}. The gate is the only way from a model's tool call to an
 * action: tool known, plugin enabled, parameters an object that fits the schema's required keys and plain types, the
 * asker's permission (and the extra node for other players), confirm for CHANGE, then the run on the right thread and
 * the audit line. Nothing the model sends can widen the tool list.
 */
public final class AssistantRuntime {
    /** How long a CHANGE action waits for the confirm click. */
    static final long CONFIRM_MILLIS = 120_000;
    private static final int MAX_PENDING_PER_ASKER = 5;

    /** Runs work on the thread an action asks for. */
    public interface Runner {
        <T> CompletableFuture<T> run(Plugin caller, CommandSender asker, AssistantAction.Runs runs, Supplier<T> work);
    }

    /** Shows the confirm question (dialog and chat buttons) and the audit menu. */
    public interface Ui {
        void confirm(Plugin caller, CommandSender asker, String pendingId, String title, String details);
        void openAudit(Player admin);
    }

    private record Registered(Plugin owner, AssistantAction action, String tool) {}
    private record Knowledge(Plugin owner, String topic, Function<CommandSender, String> text) {}
    private record Context(Plugin owner, AssistantContextProvider provider) {}
    private record Pending(String id, String askerKey, Plugin caller, CommandSender asker, Registered entry, JsonObject params,
                           long until, Consumer<AssistantOutcome> after) {}

    private static volatile AssistantRuntime shared;

    private final Map<String, Registered> tools = new ConcurrentHashMap<>();
    private final List<Knowledge> knowledge = new CopyOnWriteArrayList<>();
    private final List<Context> contexts = new CopyOnWriteArrayList<>();
    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Runner runner;
    private final Ui ui;
    private final AssistantAuditLog audit;
    private final Function<CommandSender, String> language;
    private volatile Plugin provider;

    public AssistantRuntime(Runner runner, Ui ui, AssistantAuditLog audit, Function<CommandSender, String> language) {
        this.runner = Objects.requireNonNull(runner, "runner");
        this.ui = Objects.requireNonNull(ui, "ui");
        this.audit = Objects.requireNonNull(audit, "audit");
        this.language = Objects.requireNonNull(language, "language");
    }

    /** The server's runtime; built on first use with Core's task groups, dialogs and audit folder. */
    public static AssistantRuntime shared() {
        AssistantRuntime current = shared;
        if (current != null) return current;
        synchronized (AssistantRuntime.class) {
            if (shared == null) shared = AssistantBukkit.create();
            return shared;
        }
    }

    /** Replaces the shared runtime (tests); null resets it. Returns the previous one. */
    public static AssistantRuntime replaceShared(AssistantRuntime replacement) {
        synchronized (AssistantRuntime.class) {
            AssistantRuntime previous = shared;
            shared = replacement;
            return previous;
        }
    }

    /** Core lifecycle: releases a disabled plugin. Does not build the runtime when nothing was registered. */
    public static void releaseShared(Plugin owner) {
        AssistantRuntime current = shared;
        if (current != null) current.release(owner);
    }

    /** Core shutdown: closes the audit writer. */
    public static void stopShared() {
        AssistantRuntime current = shared;
        if (current != null) current.audit.close();
        shared = null;
    }

    public AssistantAuditLog audit() { return audit; }

    // ------------------------------------------------------------------ registries

    public String register(Plugin owner, AssistantAction action) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(action, "action");
        String tool = toolName(owner.getName(), action.id());
        Registered previous = tools.put(tool, new Registered(owner, action, tool));
        if (previous != null && previous.owner() != owner) ProviderFailures.replaced("Assistant", tool, previous.owner(), owner);
        return tool;
    }

    public void unregister(Plugin owner, String id) {
        tools.values().removeIf(r -> r.owner() == owner && r.action().id().equals(id));
    }

    public void release(Plugin owner) {
        tools.values().removeIf(r -> r.owner() == owner);
        knowledge.removeIf(k -> k.owner() == owner);
        contexts.removeIf(c -> c.owner() == owner);
        pending.values().removeIf(p -> p.entry().owner() == owner || p.caller() == owner);
        if (provider == owner) provider = null;
    }

    public void knowledge(Plugin owner, String topic, Function<CommandSender, String> text) {
        Objects.requireNonNull(owner, "owner");
        Objects.requireNonNull(text, "text");
        String key = Objects.requireNonNull(topic, "topic").trim();
        knowledge.removeIf(k -> k.owner() == owner && k.topic().equals(key));
        knowledge.add(new Knowledge(owner, key, text));
    }

    public Map<String, String> knowledge(CommandSender asker) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Knowledge k : knowledge) {
            if (!k.owner().isEnabled()) continue;
            try {
                String text = k.text().apply(asker);
                if (text != null && !text.isBlank()) out.put(k.owner().getName() + "/" + k.topic(), text.strip());
            } catch (RuntimeException | LinkageError failure) {
                ProviderFailures.report("Assistant", k.owner().getName(), "knowledge " + k.topic(), failure);
            }
        }
        return out;
    }

    public void context(Plugin owner, AssistantContextProvider provider) {
        contexts.add(new Context(Objects.requireNonNull(owner, "owner"), Objects.requireNonNull(provider, "provider")));
    }

    public Map<String, Map<String, String>> context(CommandSender asker) {
        Map<String, Map<String, String>> out = new LinkedHashMap<>();
        for (Context c : contexts) {
            if (!c.owner().isEnabled()) continue;
            try {
                Map<String, String> lines = c.provider().describe(asker);
                if (lines != null && !lines.isEmpty()) out.computeIfAbsent(c.owner().getName(), k -> new LinkedHashMap<>()).putAll(lines);
            } catch (RuntimeException | LinkageError failure) {
                ProviderFailures.report("Assistant", c.owner().getName(), "context", failure);
            }
        }
        return out;
    }

    public void provide(Plugin plugin) { provider = Objects.requireNonNull(plugin, "plugin"); }

    public Optional<Plugin> provider() {
        Plugin current = provider;
        return current != null && current.isEnabled() ? Optional.of(current) : Optional.empty();
    }

    public List<AssistantTool> toolsFor(CommandSender asker) {
        List<AssistantTool> out = new ArrayList<>();
        for (Registered r : sorted()) if (r.owner().isEnabled() && has(asker, r.action().permission())) out.add(view(r));
        return out;
    }

    public List<AssistantTool> all() { return sorted().stream().map(AssistantRuntime::view).toList(); }

    public Optional<AssistantTool> find(String toolName) {
        Registered r = toolName == null ? null : tools.get(toolName);
        return r == null ? Optional.empty() : Optional.of(view(r));
    }

    private List<Registered> sorted() {
        List<Registered> list = new ArrayList<>(tools.values());
        list.sort(Comparator.comparing(Registered::tool));
        return list;
    }

    private static AssistantTool view(Registered r) { return new AssistantTool(r.tool(), r.owner().getName(), r.action()); }

    /** {@code <plugin>__<id>}: lower case, only {@code [a-z0-9_-]}, plugin part at most 22 characters. */
    static String toolName(String plugin, String id) {
        String clean = plugin.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        if (clean.length() > 22) clean = clean.substring(0, 22);
        return clean + "__" + id;
    }

    // ------------------------------------------------------------------ the gate

    public CompletableFuture<AssistantOutcome> call(Plugin caller, CommandSender asker, String toolName, JsonObject params,
                                                    Consumer<AssistantOutcome> afterConfirm) {
        Objects.requireNonNull(caller, "caller");
        Objects.requireNonNull(asker, "asker");
        Registered entry = toolName == null ? null : tools.get(toolName);
        String shown = toolName == null ? "?" : AssistantAuditLog.cut(toolName);
        JsonObject args = params == null ? new JsonObject() : params.deepCopy();
        if (entry == null || !entry.owner().isEnabled())
            return done(refuse(asker, shown, args, "Unknown tool " + shown + ". Only the listed tools exist."));
        String problem = permitted(asker, entry.action(), args);
        if (problem == null) problem = SchemaCheck.problem(entry.action().schemaJson(), args);
        if (problem != null) return done(refuse(asker, entry.tool(), args, problem));
        if (entry.action().kind() == AssistantKind.CHANGE) return done(ask(caller, asker, entry, args, afterConfirm));
        return run(caller, asker, entry, args);
    }

    private static CompletableFuture<AssistantOutcome> done(AssistantOutcome outcome) { return CompletableFuture.completedFuture(outcome); }

    /** Null when allowed, else the reason (for the model; the asker is not told node names by Core). */
    static String permitted(CommandSender asker, AssistantAction action, JsonObject params) {
        if (!has(asker, action.permission())) return "Not allowed: the asker lacks the permission for this tool.";
        String param = action.targetParam();
        if (param != null) {
            JsonElement value = params.get(param);
            String target = value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
            boolean self = target.isEmpty() || target.equalsIgnoreCase(asker.getName())
                    || (asker instanceof Player p && target.equalsIgnoreCase(p.getUniqueId().toString()));
            if (!self && !has(asker, action.othersPermission())) return "Not allowed: the asker may use this tool only for himself.";
        }
        return null;
    }

    private static boolean has(CommandSender asker, String node) {
        return node == null || node.isEmpty() || asker.hasPermission(node);
    }

    private AssistantOutcome refuse(CommandSender asker, String tool, JsonObject params, String why) {
        audit.add(name(asker), id(asker), tool, params.toString(), "REFUSED", why, null);
        return AssistantOutcome.refused(why);
    }

    private AssistantOutcome ask(Plugin caller, CommandSender asker, Registered entry, JsonObject params, Consumer<AssistantOutcome> after) {
        String key = key(asker);
        expire();
        if (pending.values().stream().filter(p -> p.askerKey().equals(key)).count() >= MAX_PENDING_PER_ASKER)
            return refuse(asker, entry.tool(), params, "Too many actions wait for confirmation; ask the asker to confirm or cancel them first.");
        String pendingId = newId();
        pending.put(pendingId, new Pending(pendingId, key, caller, asker, entry, params, System.currentTimeMillis() + CONFIRM_MILLIS,
                after == null ? outcome -> {} : after));
        try {
            ui.confirm(caller, asker, pendingId, entry.action().title(), describe(params));
        } catch (RuntimeException | LinkageError failure) {
            pending.remove(pendingId);
            ProviderFailures.report("Assistant", caller.getName(), "confirm " + entry.tool(), failure);
            return refuse(asker, entry.tool(), params, "The confirm dialog could not be shown.");
        }
        return new AssistantOutcome(AssistantOutcome.Status.NEEDS_CONFIRM,
                "Waiting: the asker sees a confirm button and must click it; the action runs only then and its result is shown to him.",
                null, pendingId);
    }

    /** The parameters as short "name: value" lines for people. */
    static String describe(JsonObject params) {
        StringBuilder out = new StringBuilder();
        for (var e : params.entrySet()) {
            String value = e.getValue().isJsonPrimitive() ? e.getValue().getAsString() : e.getValue().toString();
            if (!out.isEmpty()) out.append('\n');
            out.append(e.getKey()).append(": ").append(value.length() > 120 ? value.substring(0, 120) + "…" : value);
        }
        return out.toString();
    }

    private String newId() {
        byte[] bytes = new byte[6];
        random.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    public boolean confirm(CommandSender asker, String pendingId) {
        Pending p = take(asker, pendingId);
        if (p == null) return false;
        if (System.currentTimeMillis() > p.until() || !p.entry().owner().isEnabled() || !p.caller().isEnabled()) {
            finish(p, cancelled(p, "The confirmation ran out."));
            return false;
        }
        String problem = permitted(asker, p.entry().action(), p.params());
        if (problem != null) {
            finish(p, refuse(asker, p.entry().tool(), p.params(), problem));
            return false;
        }
        run(p.caller(), asker, p.entry(), p.params()).thenAccept(outcome -> finish(p, outcome));
        return true;
    }

    public boolean cancel(CommandSender asker, String pendingId) {
        Pending p = take(asker, pendingId);
        if (p == null) return false;
        finish(p, cancelled(p, "The asker said no."));
        return true;
    }

    public List<String> pending(CommandSender asker) {
        expire();
        String key = key(asker);
        return pending.values().stream().filter(p -> p.askerKey().equals(key)).map(Pending::id).sorted().toList();
    }

    private Pending take(CommandSender asker, String pendingId) {
        if (pendingId == null) return null;
        Pending p = pending.get(pendingId);
        if (p == null || !p.askerKey().equals(key(asker))) return null;
        return pending.remove(pendingId, p) ? p : null;
    }

    private void expire() {
        long now = System.currentTimeMillis();
        for (Pending p : List.copyOf(pending.values()))
            if (now > p.until() && pending.remove(p.id(), p)) finish(p, cancelled(p, "The confirmation ran out."));
    }

    private AssistantOutcome cancelled(Pending p, String why) {
        audit.add(name(p.asker()), id(p.asker()), p.entry().tool(), p.params().toString(), "CANCELLED", why, null);
        return new AssistantOutcome(AssistantOutcome.Status.CANCELLED, why, null, null);
    }

    private static void finish(Pending p, AssistantOutcome outcome) {
        try { p.after().accept(outcome); }
        catch (RuntimeException failure) { ProviderFailures.report("Assistant", p.caller().getName(), "after confirm", failure); }
    }

    private CompletableFuture<AssistantOutcome> run(Plugin caller, CommandSender asker, Registered entry, JsonObject params) {
        AssistantCall call = new AssistantCall(asker, safeLanguage(asker), params.deepCopy());
        CompletableFuture<AssistantResult> result;
        try {
            result = runner.run(caller, asker, entry.action().runs(), () -> entry.action().executor().run(call));
        } catch (RuntimeException failure) {
            result = CompletableFuture.failedFuture(failure);
        }
        return result.handle((value, failure) -> {
            AssistantResult r = value;
            if (failure != null || r == null) {
                Throwable cause = failure instanceof java.util.concurrent.CompletionException c && c.getCause() != null ? c.getCause() : failure;
                if (cause != null) ProviderFailures.report("Assistant", entry.owner().getName(), "action " + entry.action().id(), cause);
                r = AssistantResult.error(cause == null ? "The action gave no result." : "The action failed: " + cause.getClass().getSimpleName());
            }
            audit.add(name(asker), id(asker), entry.tool(), params.toString(), r.ok() ? "DONE" : "FAILED", r.text(), r.ok() ? r.undo() : null);
            return new AssistantOutcome(r.ok() ? AssistantOutcome.Status.DONE : AssistantOutcome.Status.FAILED, r.text(), r, null);
        });
    }

    private String safeLanguage(CommandSender asker) {
        try { return language.apply(asker); } catch (RuntimeException | LinkageError noLanguage) { return "en"; }
    }

    public String undo(CommandSender admin, long entryId) {
        if (!admin.hasPermission(AssistantAuditInterface.PERMISSION)) return "Not allowed.";
        Runnable step = audit.takeUndo(entryId);
        if (step == null) return "This entry has no undo (any more).";
        String tool = audit.recent(AssistantAuditLog.KEEP).stream().filter(e -> e.id() == entryId).map(e -> e.tool()).findFirst().orElse("?");
        try {
            step.run();
        } catch (RuntimeException failure) {
            audit.restoreUndo(entryId, step);
            ProviderFailures.report("Assistant", tool, "undo " + entryId, failure);
            return "The undo failed: " + failure.getClass().getSimpleName();
        }
        audit.add(name(admin), id(admin), tool, "{\"undo\":" + entryId + "}", "UNDONE", "Entry " + entryId + " undone.", null);
        return null;
    }

    public void openAudit(Player admin) {
        if (admin.hasPermission(AssistantAuditInterface.PERMISSION)) ui.openAudit(admin);
    }

    private static String key(CommandSender asker) { return asker instanceof Player p ? p.getUniqueId().toString() : "console:" + asker.getName(); }
    private static String name(CommandSender asker) { return asker instanceof Player p ? p.getName() : "CONSOLE"; }
    private static UUID id(CommandSender asker) { return asker instanceof Player p ? p.getUniqueId() : null; }

    /** Checks the model's parameters against the action schema: an object, required keys present, plain types right. */
    static final class SchemaCheck {
        private SchemaCheck() {}

        static String problem(JsonObject schema, JsonObject params) {
            JsonObject properties = schema.has("properties") && schema.get("properties").isJsonObject() ? schema.getAsJsonObject("properties") : new JsonObject();
            if (schema.has("required") && schema.get("required").isJsonArray())
                for (JsonElement name : schema.getAsJsonArray("required"))
                    if (!params.has(name.getAsString()) || params.get(name.getAsString()).isJsonNull())
                        return "Missing parameter: " + name.getAsString();
            for (var e : params.entrySet()) {
                JsonElement spec = properties.get(e.getKey());
                if (spec == null || !spec.isJsonObject()) {
                    if (properties.size() > 0 || schema.has("properties")) return "Unknown parameter: " + AssistantAuditLog.cut(e.getKey());
                    continue;
                }
                String type = spec.getAsJsonObject().has("type") ? spec.getAsJsonObject().get("type").getAsString() : null;
                if (type == null) continue;
                JsonElement v = e.getValue();
                boolean fits = switch (type) {
                    case "string" -> v.isJsonPrimitive() && v.getAsJsonPrimitive().isString();
                    case "integer" -> v.isJsonPrimitive() && isWhole(v.getAsJsonPrimitive());
                    case "number" -> v.isJsonPrimitive() && v.getAsJsonPrimitive().isNumber();
                    case "boolean" -> v.isJsonPrimitive() && v.getAsJsonPrimitive().isBoolean();
                    case "array" -> v.isJsonArray();
                    case "object" -> v.isJsonObject();
                    default -> true;
                };
                if (!fits) return "Parameter " + e.getKey() + " must be of type " + type + ".";
                if (spec.getAsJsonObject().has("enum") && spec.getAsJsonObject().get("enum").isJsonArray()
                        && !spec.getAsJsonObject().getAsJsonArray("enum").contains(v))
                    return "Parameter " + e.getKey() + " has a value that is not allowed.";
            }
            return null;
        }

        private static boolean isWhole(JsonPrimitive p) {
            if (!p.isNumber()) return false;
            try { return new java.math.BigDecimal(p.getAsString()).stripTrailingZeros().scale() <= 0; }
            catch (NumberFormatException bad) { return false; }
        }
    }
}
