package Vystorm.vystorm_core.poll.internal;

import Vystorm.vystorm_core.main;
import Vystorm.vystorm_core.API;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import java.util.Objects;
import java.util.Arrays;
import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import Vystorm.vystorm_core.commands.CoreCommands;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.lang.Localization;
import Vystorm.vystorm_core.schedule.TaskGroup;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import Vystorm.vystorm_core.compat.dialog.DialogBody;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.Plugin;

/** Core-owned polls; all state and callbacks stay on the server thread. */
public final class PollService implements Listener, AutoCloseable {
    private final Plugin plugin;
    private final Lang lang;
    private final TaskGroup tasks;
    private final java.util.function.LongSupplier clock;
    // Async command completion reads only the immutable id and options of this snapshot.
    private volatile Poll active;
    private volatile Poll result;

    public PollService(Plugin plugin) {
        this(plugin, System::currentTimeMillis);
    }

    PollService(Plugin plugin, java.util.function.LongSupplier clock) {
        this.plugin = plugin;
        this.clock = clock;
        mergeDefaults(plugin);
        restore();
        lang = Localization.get().core();
        tasks = TaskGroup.of(plugin, "polls");
        CoreCommands.register(plugin, lang, CommandSpec.command("vpoll")
                .permission("vystorm_core.poll").executes(c -> show(c.sender()))
                .sub("form", s -> s.permission("vystorm_core.admin").playerOnly().executes(c -> form(c.player())))
                .sub("start", s -> s.permission("vystorm_core.admin")
                        .arg(Arg.integer("seconds", 10, 3600).suggests(List.of("10", "30", "60"))).arg(Arg.greedy("question"))
                        .executes(c -> start(c.sender(), c.get("seconds"), c.<String>get("question"))))
                .sub("vote", s -> s.permission("vystorm_core.poll").playerOnly()
                        .arg(Arg.word("id").suggests((c, p) -> activeIds())).arg(Arg.integer("option", 1, 10)
                                .suggests((c, p) -> answerNumbers(c.get("id"))))
                        .executes(c -> vote(c.player(), c.get("id"), c.get("option"))))
                .sub("close", s -> s.permission("vystorm_core.admin").executes(c -> {
                    if (active == null) lang.send(c.sender(), "poll.unavailable");
                    else if (!finish()) lang.send(c.sender(), "poll.write-failed");
                }))
                .sub("cancel", s -> s.permission("vystorm_core.admin")
                        .arg(Arg.word("id").optional().suggests((c, p) -> activeIds()))
                        .executes(c -> requestCancel(c.sender(), c.get("id"))))
                .sub("results", s -> s.permission("vystorm_core.poll").executes(c -> results(c.sender())))
                .build());
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        tasks.timer(20, 20, this::expire);
    }

    private boolean damaged;
    private void restore() {
        var path = plugin.getDataFolder().toPath().resolve("poll.yml");
        var data = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.readYaml(path, plugin.getLogger());
        damaged = data == null;
        if (damaged) return;
        try {
            if (data.isConfigurationSection("active")) active = new Poll(data.getConfigurationSection("active"), false);
            if (data.isConfigurationSection("result")) result = new Poll(data.getConfigurationSection("result"), true);
        } catch (RuntimeException invalid) {
            active = result = null;
            damaged = true;
            plugin.getLogger().warning("Invalid poll.yml: " + invalid.getMessage());
        }
    }

    private long nextWarning;
    private boolean save() {
        if (damaged) return false;
        var data = new org.bukkit.configuration.file.YamlConfiguration();
        if (active != null) active.save(data.createSection("active"), false);
        if (result != null) result.save(data.createSection("result"), true);
        try {
            Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.write(plugin.getDataFolder().toPath().resolve("poll.yml"), data);
            return true;
        } catch (java.io.IOException failure) {
            long now = System.currentTimeMillis();
            if (now >= nextWarning) {
                nextWarning = now + 60_000;
                plugin.getLogger().warning("Could not save poll: " + failure);
            }
            return false;
        }
    }

    public void registerMenu(API api) {
        api.settings().register(plugin, Vystorm.vystorm_core._uiMethods.settings.SettingsSection.player("polls", lang.ref("qol.polls"), lang.ref("qol.poll-notices"),
                List.of(Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.toggle(plugin, "poll-notices", lang.ref("qol.poll-notices"), lang.ref("qol.poll-notices"), true))));
        api.gui().registerMenu(plugin, "polls", lang.ref("qol.polls"), Material.PAPER,
                p -> p.hasPermission("vystorm_core.poll"), this::menu, "", lang.ref("commands.vpoll.description"));
    }

    private List<String> activeIds() {
        Poll poll = active;
        return poll == null ? List.of() : List.of(poll.id);
    }

    private List<String> answerNumbers(String id) {
        Poll poll = active;
        if (poll == null || !poll.id.equals(id)) return List.of();
        return java.util.stream.IntStream.rangeClosed(1, poll.options.size()).mapToObj(Integer::toString).toList();
    }

    private void vote(Player player, String id, int option) {
        expire();
        Integer previous = active == null ? null : active.choice(player.getUniqueId());
        if (active == null || !active.id.equals(id) || !active.vote(player.getUniqueId(), option, clock.getAsLong())) {
            lang.send(player, "poll.unavailable");
        } else if (save()) {
            lang.send(player, "poll.voted", "option", active.options.get(option - 1));
        } else {
            active.restoreChoice(player.getUniqueId(), previous);
            lang.send(player, "poll.write-failed");
        }
    }

    private void requestCancel(CommandSender sender, String id) {
        expire();
        Poll poll = active;
        if (poll == null) { lang.send(sender, "poll.unavailable"); return; }
        if (id != null && !poll.id.equals(id)) { lang.send(sender, "poll.unavailable"); return; }
        if (!(sender instanceof Player player)) {
            cancel(sender, poll);
            return;
        }
        main.getApi().dialogs().open(plugin, player, new DialogRequest(lang.component(player, "qol.cancel-poll"),
                List.of(DialogBody.plainMessage(Component.text(poll.question))), List.of(),
                List.of(new DialogButton(lang.component(player, "dialog.confirm"), (p, r) -> cancel(p, poll))),
                p -> p.isOnline() && p.hasPermission("vystorm_core.admin"), () -> {}, lang.plain(player, "dialog.cancel"), 1));
    }

    private void cancel(CommandSender sender, Poll confirmed) {
        expire();
        if (active != confirmed) { lang.send(sender, "poll.unavailable"); return; }
        active = null;
        if (!save()) { active = confirmed; lang.send(sender, "poll.write-failed"); return; }
        broadcast("poll.cancelled");
    }

    private void menu(Player player) {
        expire();
        var body = new ArrayList<DialogBody>();
        var buttons = new ArrayList<DialogButton>();
        Poll poll = active;
        if (poll == null) body.add(DialogBody.plainMessage(lang.component(player, "qol.no-poll")));
        else {
            body.add(DialogBody.plainMessage(lang.component(player, "poll.question", "question", poll.question,
                    "seconds", Math.max(0, (poll.deadline - clock.getAsLong() + 999) / 1000))));
            for (int i = 0; i < poll.options.size(); i++) {
                int option = i + 1;
                buttons.add(new DialogButton(lang.component(player, "poll.option", "number", option, "option", poll.options.get(i)),
                        (p, r) -> vote(p, poll.id, option)));
            }
        }
        if (result == null) body.add(DialogBody.plainMessage(lang.component(player, "poll.no-results")));
        else {
            body.add(DialogBody.plainMessage(lang.component(player, "poll.results", "question", result.question, "total", result.voters())));
            int[] counts = result.counts();
            for (int i = 0; i < counts.length; i++) body.add(DialogBody.plainMessage(lang.component(player, "poll.result-option",
                    "option", result.options.get(i), "votes", counts[i])));
        }
        buttons.add(new DialogButton(lang.component(player, "menu.home"), (p, r) -> p.performCommand("vmenu")));
        main.getApi().dialogs().open(plugin, player, new DialogRequest(lang.component(player, "qol.polls"),
                body, List.of(), buttons, p -> p.isOnline() && p.hasPermission("vystorm_core.poll"), () -> {}, lang.plain(player, "dialog.close"), 2));
    }

    private void form(Player player) {
        expire();
        if (active != null) { requestCancel(player, null); return; }
        int count = Math.clamp(plugin.getConfig().getInt("polls.max-options", 6), 2, 10);
        var inputs = new ArrayList<DialogInput>();
        inputs.add(DialogInput.text("seconds", lang.component(player, "qol.seconds")).initial("30").maxLength(4).build());
        inputs.add(DialogInput.text("question", lang.component(player, "qol.question")).maxLength(240).build());
        for (int i = 1; i <= count; i++) inputs.add(DialogInput.text("option" + i, lang.component(player, "qol.answer", "number", i)).maxLength(240).build());
        main.getApi().dialogs().open(plugin, player, new DialogRequest(lang.component(player, "qol.polls"),
                List.of(), inputs, List.of(new DialogButton(lang.component(player, "commands.vpoll.sub.start.description"), (p, r) -> {
                    int seconds;
                    try { seconds = Integer.parseInt(r.getText("seconds")); } catch (NumberFormatException invalid) { seconds = 0; }
                    var parts = new ArrayList<String>();
                    parts.add(Objects.toString(r.getText("question"), ""));
                    for (int i = 1; i <= count; i++) {
                        String answer = r.getText("option" + i);
                        if (answer != null && !answer.isBlank()) parts.add(answer);
                    }
                    start(p, seconds, parts);
                })), p -> p.isOnline() && p.hasPermission("vystorm_core.admin"), () -> {}, lang.plain(player, "dialog.cancel"), 1));
    }

    static void mergeDefaults(Plugin plugin) {
        var path = plugin.getDataFolder().toPath().resolve("config.yml");
        var config = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.readYaml(path, plugin.getLogger());
        // 0.91.0: a short config.yml without a polls section reads the defaults; nothing is added to the file
        if (config == null || !config.isConfigurationSection("polls")) return;
        boolean changed = false;
        var defaults = java.util.Map.<String, Object>of("enabled", true, "max-duration-seconds", 600,
                "max-options", 6, "max-text-length", 120);
        for (var entry : defaults.entrySet()) {
            String key = "polls." + entry.getKey();
            if (!config.contains(key)) { config.set(key, entry.getValue()); changed = true; }
        }
        if (!changed) return;
        try {
            java.nio.file.Files.copy(path, path.resolveSibling("config.yml.before-polls"),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFiles.write(path, config);
        } catch (java.io.IOException failure) {
            plugin.getLogger().warning("Could not add poll defaults: " + failure.getMessage());
        }
    }

    void start(CommandSender sender, int seconds, String input) {
        start(sender, seconds, Arrays.asList(input.split("\\|", -1)));
    }

    private void start(CommandSender sender, int seconds, List<String> fields) {
        expire();
        if (!plugin.getConfig().getBoolean("polls.enabled", true)) { lang.send(sender, "poll.disabled"); return; }
        if (active != null) { lang.send(sender, "poll.running"); return; }
        int duration = Math.clamp(plugin.getConfig().getInt("polls.max-duration-seconds", 600), 10, 3600);
        int options = Math.clamp(plugin.getConfig().getInt("polls.max-options", 6), 2, 10);
        int length = Math.clamp(plugin.getConfig().getInt("polls.max-text-length", 120), 10, 240);
        if (seconds < 10 || seconds > duration) { lang.send(sender, "poll.duration", "max", duration); return; }
        try { active = new Poll(fields, clock.getAsLong(), seconds, options, length); }
        catch (IllegalArgumentException invalid) { lang.send(sender, "poll.invalid", "max", options, "length", length); return; }
        if (!save()) { active = null; lang.send(sender, "poll.write-failed"); return; }
        Poll started = active;
        // Folia: each notice reads the player's language and settings on his own thread (inline on Paper)
        for (var player : plugin.getServer().getOnlinePlayers()) tasks.runFor(player, () -> notice(player, started, false));
        show(plugin.getServer().getConsoleSender());
        lang.send(sender, "poll.started");
    }

    private void expire() { if (active != null && clock.getAsLong() >= active.deadline) finish(); }

    private boolean finish() {
        Poll previousResult = result;
        result = active;
        active = null;
        if (!save()) { active = result; result = previousResult; return false; }
        Poll closed = result;
        for (var player : plugin.getServer().getOnlinePlayers()) tasks.runFor(player, () -> notice(player, closed, true));
        results(plugin.getServer().getConsoleSender());
        return true;
    }

    private boolean receives(Player player) {
        return player.hasPermission("vystorm_core.poll") && Vystorm.vystorm_core._uiMethods.settings.PlayerPrefs.bool(plugin, player, "poll-notices", true);
    }

    private void notice(Player player, Poll poll, boolean closed) {
        if (!receives(player) || !closed && poll.voted(player.getUniqueId())) return;
        Component line = closed ? lang.component(player, "poll.results", "question", poll.question, "total", poll.voters())
                : lang.component(player, "poll.question", "question", poll.question, "seconds", Math.max(0, (poll.deadline - clock.getAsLong() + 999) / 1000));
        Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(player, line.clickEvent(ClickEvent.runCommand(closed ? "/vpoll results" : "/vpoll")));
    }

    private void show(CommandSender sender) {
        expire();
        if (active == null) { lang.send(sender, "poll.unavailable"); return; }
        lang.send(sender, "poll.question", "question", active.question,
                "seconds", Math.max(0, (active.deadline - clock.getAsLong() + 999) / 1000));
        for (int i = 0; i < active.options.size(); i++) Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(sender, lang.component(sender,
                "poll.option", "number", i + 1, "option", active.options.get(i))
                .clickEvent(ClickEvent.runCommand("/vpoll vote " + active.id + " " + (i + 1))));
    }

    private void results(CommandSender sender) {
        if (result == null) { lang.send(sender, "poll.no-results"); return; }
        lang.send(sender, "poll.results", "question", result.question, "total", result.voters());
        int[] counts = result.counts();
        for (int i = 0; i < counts.length; i++) lang.send(sender, "poll.result-option",
                "option", result.options.get(i), "votes", counts[i]);
    }

    private void broadcast(String key) {
        for (var player : plugin.getServer().getOnlinePlayers()) if (receives(player)) lang.send(player, key);
        lang.send(plugin.getServer().getConsoleSender(), key);
    }

    @EventHandler public void onJoin(PlayerJoinEvent event) {
        expire();
        if (active != null) notice(event.getPlayer(), active, false);
    }

    @Override public void close() {
        tasks.close();
        HandlerList.unregisterAll(this);
        active = null;
        result = null;
    }
}
