package Vystorm.vystorm_core.assistant;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * A step the assistant may run for the person who asks: "join arena", "my listings", "unstuck". Registered with
 * {@code api.assistant().actions().register(plugin, action)}.
 * <p>
 * The model only ever sees the actions whose {@link #permission()} the asker has; Core checks the permission again when
 * the model calls one, and {@link AssistantKind#CHANGE} actions run only after the asker clicked confirm. The
 * {@link #description()} is what the model reads to choose the action; write it in plain English, one or two sentences.
 * {@link #title()} is shown to people (confirm dialog, audit menu) and may be a {@code lang.ref(..)}.
 *
 * <pre>{@code
 * api.assistant().actions().register(this, AssistantAction.builder("join-arena")
 *         .title(lang.ref("assistant.join-title"))
 *         .description("Joins the asker to an arena by name.")
 *         .schema("{\"type\":\"object\",\"properties\":{\"arena\":{\"type\":\"string\"}},\"required\":[\"arena\"]}")
 *         .permission("vystormarena.join").kind(AssistantKind.CHANGE)
 *         .executor(call -> join(call.player().orElseThrow(), call.string("arena", "")))
 *         .build());
 * }</pre>
 *
 * @since 0.88.0
 */
public final class AssistantAction {
    /** Where the executor runs. */
    public enum Runs {
        /** On the thread that owns the asking player (the console: the main/global thread). The default. */
        ASKER,
        /** On the main thread (Folia: the global region thread). */
        GLOBAL,
        /** Off the server thread; the executor may only touch thread-safe state. */
        ASYNC
    }

    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,39}");
    private static final String EMPTY_SCHEMA = "{\"type\":\"object\",\"properties\":{}}";

    private final String id, title, description, schema, permission, othersPermission, targetParam;
    private final AssistantKind kind;
    private final Runs runs;
    private final AssistantExecutor executor;

    private AssistantAction(Builder b) {
        this.id = b.id;
        this.title = b.title == null ? b.id : b.title;
        this.description = Objects.requireNonNull(b.description, "description");
        this.schema = b.schema;
        this.permission = Objects.requireNonNull(b.permission, "permission");
        this.othersPermission = b.othersPermission;
        this.targetParam = b.targetParam;
        this.kind = b.kind;
        this.runs = b.runs;
        this.executor = Objects.requireNonNull(b.executor, "executor");
    }

    public static Builder builder(String id) { return new Builder(id); }

    /** Short id, unique per plugin: {@code [a-z0-9][a-z0-9_-]{0,39}}. */
    public String id() { return id; }
    /** Name for people (may be a {@code lang.ref}). */
    public String title() { return title; }
    /** What the model reads to choose this action (plain English). */
    public String description() { return description; }
    /** JSON schema of the parameters (an object schema). */
    public String schema() { return schema; }
    /** Node the asker must have. Empty text = everyone who may use the assistant. */
    public String permission() { return permission; }
    /** Extra node when the call names another player in {@link #targetParam()}, or null. */
    public String othersPermission() { return othersPermission; }
    /** Parameter that names a player; when it names someone else than the asker, {@link #othersPermission()} is needed. */
    public String targetParam() { return targetParam; }
    public AssistantKind kind() { return kind; }
    public Runs runs() { return runs; }
    public AssistantExecutor executor() { return executor; }

    /** The parsed schema (a fresh copy). */
    public JsonObject schemaJson() { return JsonParser.parseString(schema).getAsJsonObject(); }

    public static final class Builder {
        private final String id;
        private String title, description, schema = EMPTY_SCHEMA, permission, othersPermission, targetParam;
        private AssistantKind kind = AssistantKind.READ;
        private Runs runs = Runs.ASKER;
        private AssistantExecutor executor;

        private Builder(String id) {
            if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("Action id must match " + ID + ": " + id);
            this.id = id;
        }

        public Builder title(String title) { this.title = title; return this; }
        public Builder description(String description) { this.description = description; return this; }

        /** JSON object schema of the parameters; checked here. Default: no parameters. */
        public Builder schema(String json) {
            JsonObject parsed;
            try { parsed = JsonParser.parseString(Objects.requireNonNull(json, "schema")).getAsJsonObject(); }
            catch (RuntimeException bad) { throw new IllegalArgumentException("Schema is not a JSON object: " + bad.getMessage(), bad); }
            if (!parsed.has("type") || !"object".equals(parsed.get("type").getAsString()))
                throw new IllegalArgumentException("Schema must be {\"type\":\"object\",...}");
            this.schema = parsed.toString();
            return this;
        }

        public Builder permission(String node) { this.permission = node == null ? "" : node.trim(); return this; }

        /** The action may act on another player named in {@code param}; that needs {@code node} in addition. */
        public Builder targetsOthers(String param, String node) {
            this.targetParam = Objects.requireNonNull(param, "param");
            this.othersPermission = Objects.requireNonNull(node, "node");
            return this;
        }

        public Builder kind(AssistantKind kind) { this.kind = Objects.requireNonNull(kind, "kind"); return this; }
        public Builder runs(Runs runs) { this.runs = Objects.requireNonNull(runs, "runs"); return this; }
        public Builder executor(AssistantExecutor executor) { this.executor = executor; return this; }

        public AssistantAction build() { return new AssistantAction(this); }
    }
}
