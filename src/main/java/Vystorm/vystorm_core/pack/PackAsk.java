package Vystorm.vystorm_core.pack;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.pack.internal.PackQuestions;
import Vystorm.vystorm_core.pack.internal.PackSources;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

/**
 * Asks the admin before Core merges another server pack into the Vystorm pack (0.74.0, owner rule 2026-11-29: "when
 * several plugins work on resource packs, the admin should be asked").
 *
 * <p>When Core finds a foreign pack that has no answer yet ({@code merge.policy: ask}), it asks once per pack and
 * server run: a block in the console, a chat line with clickable choices for every online admin (and again when an
 * admin joins while questions are open), the panel {@code vystorm_core:packs} (menu entry "Resource packs", chest when
 * screens are not available) and {@code /vadmin pack} for the console. Until the answer, nothing is merged and URLs
 * are not downloaded; a pack file on disk is read to show its clashes. The answer is stored per source in
 * {@code resource-pack/answers.yml} and counts as long as the pack comes from the same place
 * ({@link PackQuestions#identity}).
 *
 * <p>Admins: players with {@code vystorm_core.admin} when that node is set for them, otherwise operators.
 * Server thread unless noted. Core-internal.
 */
final class PackAsk {
    static final String PANEL = "packs";
    static final int FIRST_PATHS = 5;
    /** key + "|" + identity already asked in this run (console block and chat once each). */
    private static final Set<String> ASKED = ConcurrentHashMap.newKeySet();
    /** Expiration time of each deferred question, saved with the merge answers. */
    private static final Map<String, Long> LATER = new ConcurrentHashMap<>();
    private static boolean snoozed(String id) { return LATER.getOrDefault(id, 0L) > System.currentTimeMillis(); }
    private static volatile Plugin core;
    private static volatile boolean answersBroken;
    /** Test seam: where the answers file lives (null = Core's data folder). */
    static volatile Path answersFileForTest;

    private PackAsk() {}

    static Lang lang() { return Vystorm.vystorm_core.lang.Localization.get().core(); }

    // ------------------------------------------------------------------ lifecycle

    static void start(Plugin plugin) {
        core = plugin;
        ASKED.clear();
        LATER.clear();
        load(plugin.getLogger());
        try {
            Vystorm.vystorm_core.panel.Panels.of(plugin).register(PANEL, Vystorm.vystorm_core.panel.PanelSpec.builder(lang().ref("pack.ask.title"))
                    .access(PackAsk::admin)
                    .render(ctx -> PackAskPanel.render(ctx.player()))
                    .fallback(PackAskPanel::openChest)
                    .menu(Vystorm.vystorm_core._uiMethods.menu.MenuCategory.ADMIN, Material.PAINTING, lang().ref("pack.ask.menu-description"))
                    .build());
        } catch (RuntimeException | LinkageError noPanels) {
            plugin.getLogger().log(Level.FINE, "[ResourcePacks] resource pack menu not registered", noPanels);
        }
    }

    static void stop() {
        ASKED.clear();
        LATER.clear();
        ResourcePacks.QUESTIONS.clear();
        core = null;
        answersBroken = false;
    }

    static Path answersFile() {
        Path test = answersFileForTest;
        if (test != null) return test;
        Plugin c = core;
        return c == null ? null : new File(c.getDataFolder(), "resource-pack/answers.yml").toPath();
    }

    static void load(Logger log) {
        Path file = answersFile();
        if (file == null) return;
        YamlConfiguration yaml = AtomicFiles.readYaml(file, log);
        if (yaml == null) { answersBroken = true; ResourcePacks.QUESTIONS.clear(); return; }
        answersBroken = false;
        LATER.clear();
        for (var entry : yaml.getMapList("snoozes"))
            if (entry.get("key") instanceof String key && entry.get("until") instanceof Number until && until.longValue() > System.currentTimeMillis()) LATER.put(key, until.longValue());
        List<String> skipped = ResourcePacks.QUESTIONS.load(yaml.getMapList("packs"));
        for (String s : skipped) log.warning("[ResourcePacks] answers.yml: entry skipped (needs key, answer merge|leave, identity): " + s);
    }

    private static volatile long saveGeneration;

    /** Write the latest snapshot only. An unreadable answers file stays untouched. */
    static synchronized void save() {
        Path file = answersFile();
        if (file == null || answersBroken) return;
        long generation = ++saveGeneration;
        List<Map<String, Object>> snapshot = ResourcePacks.QUESTIONS.toList();
        var snoozes = LATER.entrySet().stream().filter(e -> snoozed(e.getKey())).map(e -> Map.of("key", e.getKey(), "until", e.getValue())).toList();
        Runnable write = () -> {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.options().setHeader(List.of("Answers to \"merge this other resource pack into the Vystorm pack?\" (Vystorm Core).",
                    "Written by Core; change them with /vadmin pack merge|leave <id> or the Resource packs menu.",
                    "An answer counts while the pack comes from the same place (identity); a new host or file path is asked again."));
            yaml.set("packs", snapshot);
            yaml.set("snoozes", snoozes);
            synchronized (PackAsk.class) {
                if (generation != saveGeneration) return;
                try { AtomicFiles.write(file, yaml); }
                catch (IOException failure) { logger().log(Level.WARNING, "[ResourcePacks] " + file + " could not be saved", failure); }
            }
        };
        if (answersFileForTest != null) write.run();
        else Thread.ofVirtual().name("vystorm-pack-answers").start(write);
    }

    private static Logger logger() {
        Plugin c = core;
        if (c == null) c = Vystorm.vystorm_core.main.getPlugin();
        return c == null ? Logger.getLogger("vystorm_core") : c.getLogger();
    }

    // ------------------------------------------------------------------ who is asked

    /** The family rule: a set {@code vystorm_core.admin} decides; without it, operators. */
    static boolean admin(CommandSender sender) {
        if (sender == null) return false;
        if (!(sender instanceof Player)) return true;
        String node = "vystorm_core.admin";
        return sender.isPermissionSet(node) ? sender.hasPermission(node) : sender.isOp();
    }

    /** Sources that wait for an answer, in discovery order. */
    static List<PackSources.Source> pending() {
        List<PackSources.Source> out = new ArrayList<>();
        for (var s : ResourcePacks.SOURCES.list()) if (ResourcePacks.decision(s) == PackQuestions.Decision.PENDING) out.add(s);
        return out;
    }

    /** The foreign sources shown to the admin (every kind but merge.sources entries, which the owner listed himself). */
    static List<PackSources.Source> shown() {
        List<PackSources.Source> out = new ArrayList<>();
        for (var s : ResourcePacks.SOURCES.list()) if (s.kind != PackSources.Kind.OWNER) out.add(s);
        return out;
    }

    /**
     * A source without an answer was found. Once per run and pack origin: a file pack is read off-thread to list its
     * clashes, then the admin is asked; a URL is not downloaded (its clashes stay unknown until "check" or "merge").
     */
    static void detected(PackSources.Source s) {
        if (!ASKED.add(s.key + "|" + PackQuestions.identity(s))) return;
        Plugin c = core;
        boolean local = s.file != null;
        if (c == null || (!local && s.zip == null)) { announce(s); return; }
        Thread.ofVirtual().name("vystorm-pack-ask").start(() -> {
            try {
                if (s.zip == null) PackSources.fetch(s, ResourcePacks.fetcher(c), ResourcePacks.mergeSettings());
                if (s.zip != null) s.conflicts = ResourcePacks.trialConflicts(s);
            } catch (RuntimeException | OutOfMemoryError failure) {
                s.status = PackSources.Status.NOT_MERGEABLE;
                s.note = "could not be read: " + failure;
                s.zip = null;
            }
            if (c.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(c, "packs").now(() -> announce(s));
        });
    }

    /** The console block and the chat question for every online admin (who did not put it off). */
    static void announce(PackSources.Source s) {
        Logger log = logger();
        for (String line : consoleBlock(s)) log.warning("[ResourcePacks] " + line);
        if (snoozed(s.key)) return;
        for (Player p : Bukkit.getOnlinePlayers()) if (admin(p)) chat(p, List.of(s), false);
        refreshPanels();
    }

    /** An admin joined: the open questions, two seconds later (after the join messages). */
    static void joined(Player player) {
        if (!admin(player)) return;
        Plugin c = core;
        if (c == null || !c.isEnabled()) return;
        Vystorm.vystorm_core.schedule.TaskGroup.of(c, "packs").entityLater(player, 40L, () -> {
            if (!player.isOnline()) return;
            List<PackSources.Source> open = new ArrayList<>(pending());
            open.removeIf(s -> snoozed(s.key));
            if (!open.isEmpty()) Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(player, lang().component(player, "pack.ask.pending-list", "count", open.size())
                    .clickEvent(ClickEvent.runCommand("/vadmin pack menu")));
        });
    }

    // ------------------------------------------------------------------ texts

    static String size(String language, PackSources.Source s) {
        long bytes = s.size();
        if (bytes <= 0) return lang().plain(language, "pack.ask.size-unknown");
        if (bytes < 1024 * 1024) return Math.max(1, bytes / 1024) + " KB";
        return String.format(Locale.ROOT, "%.1f MB", bytes / 1048576.0);
    }

    static String where(String language, PackSources.Source s) {
        return switch (s.kind) {
            case SERVER_PROPERTIES -> lang().plain(language, "pack.ask.source-server-properties");
            case PUSHED -> lang().plain(language, "pack.ask.source-pushed", "id", s.key.substring(5));
            case PLUGIN_OUTPUT -> lang().plain(language, "pack.ask.source-plugin", "plugin", s.key.substring(7));
            case OWNER -> lang().plain(language, "pack.ask.source-owner");
        };
    }

    /** A short name for the pack: the plugin, "server.properties" or the file name of the URL. */
    static String name(PackSources.Source s) {
        if (s.kind == PackSources.Kind.PLUGIN_OUTPUT) return s.key.substring(7);
        if (s.kind == PackSources.Kind.SERVER_PROPERTIES) return "server.properties";
        String label = s.label();
        int q = label.indexOf('?');
        if (q >= 0) label = label.substring(0, q);
        int slash = label.lastIndexOf('/');
        String file = slash >= 0 && slash < label.length() - 1 ? label.substring(slash + 1) : label;
        return s.kind == PackSources.Kind.PUSHED ? file + " (" + s.key.substring(5, Math.min(s.key.length(), 13)) + ")" : file;
    }

    /** What is known about the clashes, as lines (pending, check result, broken pack). */
    static List<String> conflictLines(String language, PackSources.Source s) {
        Lang l = lang();
        List<String> out = new ArrayList<>();
        if (s.status == PackSources.Status.NOT_MERGEABLE) { out.add(l.plain(language, "pack.ask.broken", "reason", s.note)); return out; }
        if (s.status == PackSources.Status.PER_PLAYER) { out.add(l.plain(language, "pack.ask.per-player")); return out; }
        PackQuestions.Conflicts c = s.conflicts;
        if (c == null) {
            out.add(l.plain(language, s.zip == null && s.file == null ? "pack.ask.conflicts-unknown" : "pack.ask.conflicts-later"));
            return out;
        }
        if (c.total() == 0) { out.add(l.plain(language, "pack.ask.conflicts-none")); return out; }
        out.add(l.plain(language, "pack.ask.conflicts", "total", c.total(), "vystorm", c.vystormWins(), "joined", c.joined(),
                "other", c.otherWins(), "self", c.thisWins()));
        for (String p : c.first()) out.add("  " + p.replace(" -> vystorm-core", " -> Vystorm").replace(" -> joined", " -> " + l.plain(language, "pack.ask.joined-word")));
        if (c.total() > c.first().size()) out.add(l.plain(language, "pack.ask.conflicts-more", "count", c.total() - c.first().size()));
        return out;
    }

    static String consoleLanguage() {
        try {
            CommandSender console = Bukkit.getConsoleSender();
            return console == null ? "en" : lang().language(console);
        } catch (RuntimeException | LinkageError noServer) { return "en"; }
    }

    /** The console block for one source (the console cannot click: the answer is a command). */
    static List<String> consoleBlock(PackSources.Source s) {
        String en = consoleLanguage();
        Lang l = lang();
        List<String> out = new ArrayList<>();
        out.add(l.plain(en, "pack.ask.header"));
        out.add(l.plain(en, "pack.ask.pack", "name", name(s), "size", size(en, s), "where", where(en, s)));
        out.add("  " + s.label());
        if (ResourcePacks.QUESTIONS.moved(s)) {
            var old = ResourcePacks.QUESTIONS.stored(s.key);
            out.add(l.plain(en, "pack.ask.moved", "answer", old.answer().name().toLowerCase(Locale.ROOT), "identity", old.identity()));
        }
        out.addAll(conflictLines(en, s));
        out.add(l.plain(en, "pack.ask.means-merge"));
        out.add(l.plain(en, "pack.ask.means-leave"));
        out.add(l.plain(en, "pack.ask.answer-console", "id", s.key));
        if (s.conflicts == null && s.zip == null && s.file == null) out.add(l.plain(en, "pack.ask.check-console", "id", s.key));
        return out;
    }

    private static Component button(CommandSender viewer, String label, String hover, String command) {
        return lang().component(viewer, label).clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(lang().component(viewer, hover)));
    }

    /** The chat question: a header and per pack its line, the clashes and the buttons. */
    static void chat(Player p, List<PackSources.Source> list, boolean summary) {
        Lang l = lang();
        String language = l.language(p);
        if (summary) l.send(p, "pack.ask.header-many", "count", list.size());
        else l.send(p, "pack.ask.header");
        for (var s : list) {
            l.send(p, "pack.ask.pack", "name", name(s), "size", size(language, s), "where", where(language, s));
            for (String line : conflictLines(language, s)) Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(p, Component.text(line, net.kyori.adventure.text.format.NamedTextColor.GRAY));
            Component row = Component.text("  ")
                    .append(button(p, "pack.ask.button-merge", "pack.ask.hover-merge", "/vadmin pack merge " + s.key)).append(Component.space())
                    .append(button(p, "pack.ask.button-leave", "pack.ask.hover-leave", "/vadmin pack leave " + s.key)).append(Component.space())
                    .append(button(p, "pack.ask.button-later", "pack.ask.hover-later", "/vadmin pack later " + s.key));
            if (s.conflicts == null && s.zip == null && s.file == null)
                row = row.append(Component.space()).append(button(p, "pack.ask.button-check", "pack.ask.hover-check", "/vadmin pack check " + s.key));
            row = row.append(Component.space()).append(button(p, "pack.ask.button-details", "pack.ask.hover-details", "/vadmin pack menu"));
            Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(p, row);
        }
        l.send(p, "pack.ask.means-short");
    }

    // ------------------------------------------------------------------ answers

    /** A source by its key (any case), its number in {@code /vadmin pack} (1 = first), or a unique key prefix. */
    static PackSources.Source find(String id) {
        if (id == null || id.isBlank()) return null;
        List<PackSources.Source> all = shown();
        for (var s : all) if (s.key.equalsIgnoreCase(id)) return s;
        try {
            int n = Integer.parseInt(id);
            if (n >= 1 && n <= all.size()) return all.get(n - 1);
        } catch (NumberFormatException notNumber) { /* key or prefix */ }
        PackSources.Source hit = null;
        String lower = id.toLowerCase(Locale.ROOT);
        for (var s : all) {
            String k = s.key.toLowerCase(Locale.ROOT);
            if (k.startsWith(lower) || (k.startsWith("push:") && k.substring(5).startsWith(lower))) {
                if (hit != null) return null;
                hit = s;
            }
        }
        return hit;
    }

    /**
     * The admin's answer. MERGE: stored, then the pack is read (files) or downloaded (URLs, the answer allows it) and
     * Core's pack rebuilt; LEAVE: stored, and a pack that was merged leaves Core's pack at the next build.
     *
     * @return false when there is no such source
     */
    static boolean answer(CommandSender sender, String id, PackQuestions.Answer answer) {
        Lang l = lang();
        PackSources.Source s = find(id);
        if (s == null) { l.send(sender, "pack.ask.unknown", "id", id == null ? "" : id); return false; }
        String by = sender instanceof Player p ? p.getName() : "CONSOLE";
        ResourcePacks.QUESTIONS.answer(s, answer, by, java.time.LocalDateTime.now().withNano(0).toString());
        LATER.remove(s.key);
        save();
        logger().info("[ResourcePacks] " + by + " answered " + answer.name().toLowerCase(Locale.ROOT) + " for " + s.key + " (" + s.label() + ")");
        if (ResourcePacks.mergeSettings().policy() != PackQuestions.Policy.ASK)
            l.send(sender, "pack.ask.policy-wins", "policy", ResourcePacks.mergeSettings().policy().name().toLowerCase(Locale.ROOT));
        if (answer == PackQuestions.Answer.MERGE) {
            l.send(sender, "pack.ask.answered-merge", "name", name(s));
            if (s.zip != null && (s.status == PackSources.Status.READY || s.status == PackSources.Status.MERGED)) ResourcePacks.rebuildSoon();
            else ResourcePacks.fetchSoon(List.of(s), sender);
        } else {
            l.send(sender, "pack.ask.answered-leave", "name", name(s));
            ResourcePacks.rebuildSoon();
        }
        refreshPanels();
        return true;
    }

    static boolean later(CommandSender sender, String id) {
        PackSources.Source s = find(id);
        if (s == null) { lang().send(sender, "pack.ask.unknown", "id", id == null ? "" : id); return false; }
        LATER.put(s.key, System.currentTimeMillis() + java.time.Duration.ofDays(1).toMillis());
        save();
        lang().send(sender, "pack.ask.answered-later", "name", name(s));
        refreshPanels();
        return true;
    }

    /** Downloads (or reads) one pack because the admin asked for it, and shows its clashes. Nothing is merged. */
    static boolean check(CommandSender sender, String id) {
        PackSources.Source s = find(id);
        Plugin c = core;
        if (s == null || c == null) { lang().send(sender, "pack.ask.unknown", "id", id == null ? "" : id); return false; }
        lang().send(sender, "pack.ask.checking", "name", name(s));
        var fetcher = ResourcePacks.fetcher(c);
        var settings = ResourcePacks.mergeSettings();
        Thread.ofVirtual().name("vystorm-pack-check").start(() -> {
            try {
                PackSources.fetch(s, fetcher, settings);
                if (s.zip != null) s.conflicts = ResourcePacks.trialConflicts(s);
            } catch (RuntimeException | OutOfMemoryError failure) {
                s.status = PackSources.Status.NOT_MERGEABLE;
                s.note = "could not be read: " + failure;
                s.zip = null;
            }
            if (s.status == PackSources.Status.NOT_MERGEABLE) logger().warning("[ResourcePacks] " + s.key + " is not merged: " + s.note);
            if (c.isEnabled()) Vystorm.vystorm_core.schedule.TaskGroup.of(c, "packs").now(() -> {
                String language = sender instanceof Player p ? lang().language(p) : consoleLanguage();
                boolean rcon = sender instanceof org.bukkit.command.RemoteConsoleCommandSender;
                List<String> lines = new ArrayList<>();
                lines.add(lang().plain(language, "pack.ask.pack", "name", name(s), "size", size(language, s), "where", where(language, s)));
                lines.addAll(conflictLines(language, s));
                for (String line : lines) {
                    sender.sendMessage(line);
                    if (rcon) Bukkit.getConsoleSender().sendMessage("[vadmin pack check] " + line);
                }
                if (sender instanceof Player p && ResourcePacks.decision(s) == PackQuestions.Decision.PENDING) chat(p, List.of(s), false);
                refreshPanels();
            });
        });
        return true;
    }

    /** Lines for {@code /vadmin pack}: every foreign pack with its answer, numbered for the console. */
    static void list(CommandSender sender) {
        Lang l = lang();
        String language = sender instanceof Player p ? l.language(p) : consoleLanguage();
        List<PackSources.Source> all = shown();
        List<PackSources.Source> open = pending();
        if (open.isEmpty()) l.send(sender, "pack.ask.pending-none");
        else l.send(sender, "pack.ask.pending-list", "count", open.size());
        for (int i = 0; i < all.size(); i++) {
            var s = all.get(i);
            sender.sendMessage("  " + (i + 1) + ". " + s.key + " - " + name(s) + " - " + size(language, s) + " - " + state(language, s));
            if (open.contains(s)) for (String line : conflictLines(language, s)) sender.sendMessage("     " + line);
        }
        if (!open.isEmpty()) l.send(sender, "pack.ask.answer-console", "id", open.getFirst().key);
    }

    /** "waiting for your answer", "merged (by Alex, date)", "separate", "merged by merge.policy"... */
    static String state(String language, PackSources.Source s) {
        Lang l = lang();
        var d = ResourcePacks.decision(s);
        var settings = ResourcePacks.mergeSettings();
        if (!settings.allows(s)) return l.plain(language, "pack.ask.state-excluded");
        if (s.status == PackSources.Status.PER_PLAYER) return l.plain(language, "pack.ask.state-per-player");
        String base = switch (d) {
            case PENDING -> l.plain(language, snoozed(s.key) ? "pack.ask.state-later" : "pack.ask.state-pending");
            case MERGE -> l.plain(language, s.status == PackSources.Status.MERGED ? "pack.ask.state-merged" : "pack.ask.state-merge");
            case LEAVE -> l.plain(language, "pack.ask.state-leave");
        };
        if (d != PackQuestions.Decision.PENDING && settings.policy() != PackQuestions.Policy.ASK)
            return base + " (" + l.plain(language, "pack.ask.by-policy", "policy", settings.policy().name().toLowerCase(Locale.ROOT)) + ")";
        var stored = ResourcePacks.QUESTIONS.stored(s.key);
        if (d != PackQuestions.Decision.PENDING && stored != null) base += " (" + stored.by() + ", " + stored.at().replace('T', ' ') + ")";
        if (s.status == PackSources.Status.NOT_MERGEABLE) base += " - " + l.plain(language, "pack.ask.state-broken");
        return base;
    }

    static void refreshPanels() {
        Plugin c = core;
        if (c == null) return;
        try { Vystorm.vystorm_core.panel.Panels.of(c).refreshAll(PANEL); } catch (RuntimeException | LinkageError ignored) { }
        PackAskPanel.redrawChests();
    }

    /** Opens the menu for a player (the console gets the list). */
    static void open(CommandSender sender) {
        if (sender instanceof Player p) {
            Plugin c = core;
            if (c == null) return;
            var result = Vystorm.vystorm_core.panel.Panels.of(c).open(p, PANEL);
            if (result == Vystorm.vystorm_core.panel.PanelOpenResult.NONE) PackAskPanel.openChest(p);
        } else list(sender);
    }

    /** For the chest: plain item with name and lore. */
    static ItemStack item(Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        var meta = item.getItemMeta();
        if (meta != null) {
            Vystorm.vystorm_core.compat.PlatformCompat.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            List<Component> l = new ArrayList<>();
            for (Component c : lore) l.add(c.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            Vystorm.vystorm_core.compat.PlatformCompat.lore(meta, l);
            item.setItemMeta(meta);
        }
        return item;
    }

    /** Chest state per viewer: slot -> action. */
    static final Map<java.util.UUID, Map<Integer, Runnable>> CHEST_ACTIONS = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads
    static final Map<java.util.UUID, Inventory> CHESTS = new java.util.concurrent.ConcurrentHashMap<>();   // Folia: players on many region threads

    static void chestClick(InventoryClickEvent event) {
        event.setCancelled(true);
        Map<Integer, Runnable> actions = CHEST_ACTIONS.get(event.getWhoClicked().getUniqueId());
        // getView() is avoided: InventoryView is a class on 1.20.6 and an interface later
        if (actions == null || event.getRawSlot() < 0 || event.getRawSlot() >= event.getInventory().getSize()) return;
        Runnable r = actions.get(event.getRawSlot());
        if (r != null) r.run();
    }
}
