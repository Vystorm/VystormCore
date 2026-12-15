package Vystorm.vystorm_core.pack;

import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /vadmin pack [conflicts|rebuild]} (since 0.73.1): Core's pack (hash, URL, mode, players per state), the asset
 * conflicts inside Core's pack, the files of Core's pack in the {@code minecraft} namespace that another server pack
 * must not replace, and what the include folder gave. Also from the console.
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public final class PackAdmin {
    public static final List<String> SUBCOMMANDS = List.of("conflicts", "rebuild", "sources", "merge", "leave", "later", "check", "menu");

    private PackAdmin() {}

    public static List<String> complete(String[] args) {
        if (args.length == 3 && List.of("merge", "leave", "later", "check").contains(args[1].toLowerCase(Locale.ROOT))) {
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return PackAsk.shown().stream().map(s -> s.key).filter(k -> k.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        if (args.length != 2) return List.of();
        String prefix = args[1].toLowerCase(Locale.ROOT);
        return SUBCOMMANDS.stream().filter(s -> s.startsWith(prefix)).toList();
    }

    public static void handle(CommandSender sender, String[] args) {
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        String sub = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        // 0.74.0: answers to "merge this other pack?" (the console cannot open the menu)
        String id = args.length > 2 ? String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)) : null;
        if (sub.equals("merge") && id != null) { PackAsk.answer(sender, id, Vystorm.vystorm_core.pack.internal.PackQuestions.Answer.MERGE); return; }
        if (sub.equals("leave")) {
            if (id == null) lang.send(sender, "pack.ask.need-id", "command", "leave");
            else PackAsk.answer(sender, id, Vystorm.vystorm_core.pack.internal.PackQuestions.Answer.LEAVE);
            return;
        }
        if (sub.equals("later")) {
            if (id == null) lang.send(sender, "pack.ask.need-id", "command", "later");
            else PackAsk.later(sender, id);
            return;
        }
        if (sub.equals("check")) {
            if (id == null) lang.send(sender, "pack.ask.need-id", "command", "check");
            else PackAsk.check(sender, id);
            return;
        }
        if (sub.equals("menu")) { PackAsk.open(sender); return; }
        if (sub.equals("rebuild")) {
            ResourcePacks.rebuildSoon();
            lang.send(sender, "pack.admin.rebuild");
            return;
        }
        if (sub.equals("conflicts")) {
            conflicts(sender);
            return;
        }
        if (sub.equals("sources")) {
            sources(sender);
            return;
        }
        if (sub.equals("merge")) {
            lang.send(sender, "qol.merge-downloads");
            lang.send(sender, "pack.admin.merge-running");
            ResourcePacks.preview(lines -> {
                // RCON answers end with the command: a late answer also goes to the server console
                boolean rcon = sender instanceof org.bukkit.command.RemoteConsoleCommandSender;
                for (String line : lines) { sender.sendMessage(line); if (rcon) Bukkit.getConsoleSender().sendMessage("[vadmin pack merge] " + line); }
                lang.send(sender, "pack.admin.merge-done", "on", ResourcePacks.mergeSettings().policy().name().toLowerCase(Locale.ROOT));
            });
            return;
        }
        lang.send(sender, "pack.admin.status", "hash", ResourcePacks.hash().map(h -> h.substring(0, 10)).orElse("-"),
                "url", ResourcePacks.url().orElse("-"),
                "mode", lang.plain(sender, ResourcePacks.exclusive() ? "pack.admin.mode-exclusive" : "pack.admin.mode-stacked"));
        Map<PackState, Integer> counts = new EnumMap<>(PackState.class);
        for (Player player : Bukkit.getOnlinePlayers()) counts.merge(ResourcePacks.state(player), 1, Integer::sum);
        StringBuilder states = new StringBuilder();
        counts.forEach((state, n) -> states.append(states.isEmpty() ? "" : ", ").append(state.name().toLowerCase(Locale.ROOT)).append(' ').append(n));
        lang.send(sender, "pack.admin.players", "states", states.isEmpty() ? "-" : states.toString());
        lang.send(sender, "qol.decline-count", "count", ResourcePacks.declines);
        fallback(sender);
        PackAsk.list(sender);
        lang.send(sender, "pack.admin.usage");
    }

    /**
     * 0.88.0: hosting mode, self-test result and time, the fallback state (off, not used, ready, per player with names,
     * everyone with reason and time), the rule for everyone, the base URL of the generic packs and what fallback players
     * do without.
     */
    private static void fallback(CommandSender sender) {
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        String selfTest = ResourcePacks.selfTestLine();
        String selfTestText = selfTest.isEmpty() ? lang.plain(sender, "pack.admin.selftest-none")
                : lang.plain(sender, selfTest.startsWith("passed") ? "pack.admin.selftest-passed" : "pack.admin.selftest-failed",
                        "time", time(ResourcePacks.selfTestAt()), "detail", selfTest.substring(selfTest.indexOf(':') + 1).trim());
        lang.send(sender, "pack.admin.hosting", "mode", ResourcePacks.hostingMode(), "selftest", selfTestText);
        String state = ResourcePacks.fallbackState();
        switch (state) {
            case "off" -> { lang.send(sender, "pack.admin.fallback-off"); return; }
            case "not-used" -> { lang.send(sender, "pack.admin.fallback-not-used"); return; }
            case "everyone" -> lang.send(sender, "pack.admin.fallback-everyone", "time", time(ResourcePacks.fallbackSince()),
                    "reason", ResourcePacks.fallbackReason(), "kept", ResourcePacks.serverPackPlayers());
            case "players" -> {
                List<String> names = ResourcePacks.fallbackPlayers();
                lang.send(sender, "pack.admin.fallback-players", "count", names.size(), "names", String.join(", ", names));
            }
            default -> lang.send(sender, "pack.admin.fallback-ready");
        }
        int[] rule = ResourcePacks.everyoneRuleNow();
        if (rule[0] == 0) lang.send(sender, "pack.admin.fallback-rule-selftest");
        else lang.send(sender, "pack.admin.fallback-rule", "after", rule[0], "minutes", rule[1]);
        lang.send(sender, "pack.admin.fallback-base", "url", ResourcePacks.fallbackBaseUrl());
        List<String> missing = ResourcePacks.missingForFallbackNow();
        if (missing.isEmpty()) lang.send(sender, "pack.admin.fallback-missing-none");
        else lang.send(sender, "pack.admin.fallback-missing", "missing", String.join("; ", missing));
    }

    private static String time(long millis) {
        if (millis <= 0) return "-";
        return java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss").format(
                java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()));
    }

    /** {@code /vadmin pack sources} (0.74.0): every foreign pack Core found, with its state. */
    private static void sources(CommandSender sender) {
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        var list = ResourcePacks.SOURCES.list();
        lang.send(sender, "pack.admin.sources", "count", list.size(),
                "on", ResourcePacks.mergeSettings().policy().name().toLowerCase(Locale.ROOT));
        for (var src : list) {
            sender.sendMessage("  " + src.key + " [" + src.kind.name().toLowerCase(Locale.ROOT) + "] " + src.status.name().toLowerCase(Locale.ROOT)
                    + (src.size() > 0 ? " " + (src.size() / 1024) + " KB" : "") + " " + src.label() + (src.note.isEmpty() ? "" : " - " + src.note));
        }
        var last = ResourcePacks.lastMerge();
        if (last != null) for (String line : Vystorm.vystorm_core.pack.internal.PackMerger.describe(last, Map.of()).subList(0, 1)) sender.sendMessage("  " + line);
    }

    private static void conflicts(CommandSender sender) {
        var lang = Vystorm.vystorm_core.lang.Localization.get().core();
        List<String> conflicts = ResourcePacks.conflicts();
        lang.send(sender, "pack.admin.conflicts", "count", conflicts.size());
        for (String line : conflicts) sender.sendMessage("  " + line);
        List<String> vanilla = ResourcePacks.minecraftFiles();
        lang.send(sender, "pack.admin.minecraft-files", "count", vanilla.size());
        for (String line : vanilla) sender.sendMessage("  " + line);
        PackInclude.Result include = ResourcePacks.included();
        lang.send(sender, "pack.admin.include", "files", include.files().size(), "skipped", include.skipped().size());
        for (String line : include.skipped()) sender.sendMessage("  " + line);
        lang.send(sender, "pack.admin.order");
    }
}
