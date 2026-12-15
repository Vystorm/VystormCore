package Vystorm.vystorm_core.assistant.internal;

import Vystorm.vystorm_core._uiMethods.chat.ChatActions;
import Vystorm.vystorm_core.assistant.AssistantAction;
import Vystorm.vystorm_core.assistant.AssistantAuditEntry;
import Vystorm.vystorm_core.assistant.AssistantAuditInterface;
import Vystorm.vystorm_core.compat.PlatformCompat;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * The server side of {@link AssistantRuntime}: task groups per calling plugin (the asker's entity thread, the
 * main/global thread for the console, async on request), the confirm question as Core dialog plus chat buttons, and
 * the audit menu as a Core panel ({@code vystorm_core:assistant-audit}). Core-internal.
 */
final class AssistantBukkit implements AssistantRuntime.Runner, AssistantRuntime.Ui {
    static final String PANEL = "assistant-audit";
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());
    private final Map<Plugin, TaskGroup> groups = new ConcurrentHashMap<>();
    private volatile boolean panelRegistered;

    private AssistantBukkit() {}

    static AssistantRuntime create() {
        Plugin core = null;
        try { core = main.getPlugin(); } catch (RuntimeException | LinkageError notRunning) { /* tests without a server */ }
        Path folder = core == null ? null : core.getDataFolder().toPath().resolve("assistant-audit");
        AssistantBukkit bukkit = new AssistantBukkit();
        return new AssistantRuntime(bukkit, bukkit, new AssistantAuditLog(folder, core == null ? null : core.getLogger()),
                asker -> Localization.get().language(asker));
    }

    private TaskGroup group(Plugin caller) {
        return groups.computeIfAbsent(caller, plugin -> TaskGroup.of(plugin, "assistant"));
    }

    @Override
    public <T> CompletableFuture<T> run(Plugin caller, CommandSender asker, AssistantAction.Runs runs, Supplier<T> work) {
        groups.keySet().removeIf(plugin -> !plugin.isEnabled());
        TaskGroup group = group(caller);
        return switch (runs) {
            case ASYNC -> {
                CompletableFuture<T> result = new CompletableFuture<>();
                group.async(() -> {
                    try { result.complete(work.get()); } catch (Throwable failure) { result.completeExceptionally(failure); }
                });
                yield result;
            }
            case GLOBAL -> group.call(work);
            case ASKER -> asker instanceof Player player ? group.call(player, work) : group.call(work);
        };
    }

    private static Lang lang() { return Localization.get().core(); }

    @Override
    public void confirm(Plugin caller, CommandSender asker, String pendingId, String title, String details) {
        Lang lang = lang();
        String action = Localization.get().resolve(asker, title);
        if (!(asker instanceof Player player)) {
            asker.sendMessage(lang.plain(asker, "assistant.confirm.console", "action", action, "id", pendingId));
            if (!details.isBlank()) asker.sendMessage(details);
            return;
        }
        AssistantRuntime runtime = AssistantRuntime.shared();
        Component line = lang.component(player, "assistant.confirm.chat", "action", action)
                .append(Component.space())
                .append(ChatActions.buttonOnce(lang.ref("assistant.confirm.accept"), lang.ref("assistant.confirm.accept-hover"),
                        p -> { if (!runtime.confirm(p, pendingId)) lang.send(p, "assistant.confirm.gone"); }))
                .append(Component.space())
                .append(ChatActions.buttonOnce(lang.ref("assistant.confirm.decline"), lang.ref("assistant.confirm.decline-hover"),
                        p -> runtime.cancel(p, pendingId)));
        group(caller).runFor(player, () -> {
            PlatformCompat.sendMessage(player, line);
            String question = lang.plain(player, "assistant.confirm.question", "action", action)
                    + (details.isBlank() ? "" : "\n\n" + details);
            main.getApi().dialogs().confirm(caller, player, lang.plain(player, "assistant.confirm.title"), question,
                    () -> runtime.confirm(player, pendingId), () -> runtime.cancel(player, pendingId),
                    p -> p.isOnline() && runtime.pending(p).contains(pendingId));
        });
    }

    @Override
    public void openAudit(Player admin) {
        Plugin core = main.getPlugin();
        Panels panels = Panels.of(core);
        if (!panelRegistered) {
            synchronized (this) {
                if (!panelRegistered) {
                    panels.register(PANEL, PanelSpec.builder(lang().ref("assistant.audit.title"))
                            .access(p -> p.hasPermission(AssistantAuditInterface.PERMISSION))
                            .render(AssistantBukkit::render)
                            .dialogFallback(true)
                            .build());
                    panelRegistered = true;
                }
            }
        }
        if (panels.open(admin, PANEL) == Vystorm.vystorm_core.panel.PanelOpenResult.NONE) sendLines(admin);
    }

    /** Chat lines for admins without screens, client panels or dialogs. */
    private static void sendLines(Player admin) {
        Lang lang = lang();
        lang.send(admin, "assistant.audit.title");
        List<AssistantAuditEntry> entries = AssistantRuntime.shared().audit().recent(15);
        if (entries.isEmpty()) lang.send(admin, "assistant.audit.empty");
        for (AssistantAuditEntry e : entries)
            admin.sendMessage("#" + e.id() + " " + TIME.format(Instant.ofEpochMilli(e.time())) + " " + e.asker() + " " + e.tool() + " " + e.status() + ": " + e.result());
    }

    static Panel render(PanelContext ctx) {
        Player player = ctx.player();
        Lang lang = lang();
        List<AssistantAuditEntry> entries = AssistantRuntime.shared().audit().recent(200);
        Ui.Table table = Ui.table("audit")
                .column("time", lang.plain(player, "assistant.audit.time")).columnWidth(90)
                .column("asker", lang.plain(player, "assistant.audit.asker"))
                .column("tool", lang.plain(player, "assistant.audit.action"))
                .column("status", lang.plain(player, "assistant.audit.status"))
                .column("result", lang.plain(player, "assistant.audit.result"))
                .column("undo", "").columnWidth(60)
                .empty(lang.plain(player, "assistant.audit.empty"));
        for (AssistantAuditEntry e : entries.subList(0, Math.min(entries.size(), 60))) {
            Ui.TableRow row = Ui.row("e" + e.id())
                    .cell(TIME.format(Instant.ofEpochMilli(e.time())))
                    .cell(e.asker())
                    .cell(shortTool(e.tool()))
                    .cell(e.status())
                    .cell(e.result().length() > 80 ? e.result().substring(0, 80) + "…" : e.result())
                    .tooltip(e.tool(), e.params());
            if (e.undoable()) {
                long id = e.id();
                row.cell(Ui.button("u").label(lang.plain(player, "assistant.audit.undo")).danger()
                        .confirm(lang.plain(player, "assistant.audit.undo"), lang.plain(player, "assistant.audit.undo-question", "id", id))
                        .onClick(a -> {
                            String problem = AssistantRuntime.shared().undo(a.player(), id);
                            a.refresh();
                            return problem == null ? Result.ok(lang.plain(a.player(), "assistant.audit.undone", "id", id)) : Result.error(problem);
                        }));
            } else row.cell("");
            table.row(row);
        }
        return Panel.page(lang.plain(player, "assistant.audit.title")).icon(Ui.item(Material.WRITABLE_BOOK)).size(Panel.Size.LARGE)
                .subtitle(lang.plain(player, "assistant.audit.subtitle", "count", entries.size()))
                .children(table);
    }

    /** "arena__join" shows as "join"; the full name stays in the tooltip. */
    static String shortTool(String tool) {
        int cut = tool == null ? -1 : tool.indexOf("__");
        return cut < 0 ? String.valueOf(tool) : tool.substring(cut + 2);
    }
}
