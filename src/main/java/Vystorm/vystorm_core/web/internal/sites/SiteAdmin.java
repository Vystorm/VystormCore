package Vystorm.vystorm_core.web.internal.sites;

import Vystorm.vystorm_core.lang.Localization;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.command.CommandSender;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.function.BiFunction;

/**
 * {@code /vadmin sites list | add <id> <url> [name…] | remove <id> | rotate <id> | kem <id> <base64 X.509 key>}: connect
 * websites. A secret is shown once, with a click that copies it; {@code list} never shows it.
 */
public final class SiteAdmin {
    public static final List<String> SUBCOMMANDS = List.of("list", "add", "remove", "rotate", "kem", "commands");
    /** {@code /vadmin sites commands <site> ...} (0.90.0). */
    public static final List<String> COMMAND_SUBCOMMANDS = List.of("list", "add", "remove", "queue", "on", "off");

    private final SiteStore store;
    private final BiFunction<String, Object[], Component> text;
    private final java.util.function.BooleanSupplier postQuantum;
    private final SiteCommandStore commands;

    public SiteAdmin(SiteStore store, BiFunction<String, Object[], Component> text) {
        this(store, text, PostQuantum::available);
    }

    public SiteAdmin(SiteStore store, SiteCommandStore commands, BiFunction<String, Object[], Component> text) {
        this(store, commands, text, PostQuantum::available);
    }

    public SiteAdmin(SiteStore store, BiFunction<String, Object[], Component> text, java.util.function.BooleanSupplier postQuantum) {
        this(store, null, text, postQuantum);
    }

    public SiteAdmin(SiteStore store, SiteCommandStore commands, BiFunction<String, Object[], Component> text, java.util.function.BooleanSupplier postQuantum) {
        this.commands = commands;
        this.store = store;
        this.text = text;
        this.postQuantum = postQuantum;
    }

    /** {@code /vadmin sites ...} from the dashboard. */
    public static void handle(CommandSender sender, String[] args) {
        SiteStore store = SitesRuntime.store();
        var lang = Localization.get().core();
        if (store == null) { lang.send(sender, "web.sites.not-enabled"); return; }
        // the console writes chat into the server log: secrets go into an owner-only file there
        boolean toFile = !(sender instanceof org.bukkit.entity.Player);
        for (Component line : new SiteAdmin(store, SitesRuntime.commandStore(), (key, values) -> lang.component(sender, key, values)).run(args, toFile)) Vystorm.vystorm_core.compat.PlatformCompat.sendMessage(sender, line);
    }

    /** The reply lines for {@code args} ({@code args[0]} is "sites"), secrets shown as text. */
    public List<Component> run(String[] args) { return run(args, false); }

    /** As above; {@code secretToFile} writes new secrets to an owner-only file and names only its path. */
    public List<Component> run(String[] args, boolean secretToFile) {
        List<Component> out = new ArrayList<>();
        String sub = args.length > 1 ? args[1].toLowerCase(java.util.Locale.ROOT) : "";
        try {
            switch (sub) {
                case "list" -> {
                    var sites = store.list();
                    if (sites.isEmpty()) out.add(t("web.sites.list-empty"));
                    for (var site : sites) {
                        String pq = !site.pqCapable() ? "web.sites.pq-off" : postQuantum.getAsBoolean() ? "web.sites.pq-active" : "web.sites.pq-inactive";
                        out.add(t("web.sites.list-line", "id", site.id(), "name", site.name(),
                                "url", site.landingUrls().isEmpty() ? "" : site.landingUrls().getFirst().toString()).append(Component.space()).append(t(pq)));
                    }
                }
                case "add" -> {
                    if (args.length < 4) { out.add(t("web.sites.usage")); break; }
                    String name = args.length > 4 ? String.join(" ", Arrays.copyOfRange(args, 4, args.length)) : args[2];
                    var created = store.create(args[2], name, URI.create(args[3]));
                    out.add(t("web.sites.added", "id", created.site().id()));
                    out.add(secret(created.site().id(), created.secretBase64url(), secretToFile));
                }
                case "remove" -> {
                    if (args.length < 3) { out.add(t("web.sites.usage")); break; }
                    if (!store.remove(args[2])) { out.add(t("web.sites.unknown", "id", args[2])); break; }
                    if (commands != null) commands.forget(args[2]);
                    out.add(t("web.sites.removed", "id", args[2]));
                }
                case "commands" -> commands(args, out);
                case "rotate" -> {
                    if (args.length < 3) { out.add(t("web.sites.usage")); break; }
                    if (store.get(args[2]).isEmpty()) { out.add(t("web.sites.unknown", "id", args[2])); break; }
                    String secret = store.rotate(args[2]);
                    out.add(t("web.sites.rotated", "id", args[2]));
                    out.add(secret(args[2], secret, secretToFile));
                }
                case "kem" -> {
                    if (args.length < 4) { out.add(t("web.sites.usage")); break; }
                    if (store.get(args[2]).isEmpty()) { out.add(t("web.sites.unknown", "id", args[2])); break; }
                    store.setKemKey(args[2], Base64.getMimeDecoder().decode(args[3]));
                    out.add(t("web.sites.kem-set", "id", args[2]));
                }
                default -> out.add(t("web.sites.usage"));
            }
        } catch (IllegalArgumentException e) {
            out.add(t("web.sites.error", "reason", e.getMessage()));
        }
        return out;
    }

    /** {@code commands <site> list | add <name> <command...> | remove <name> | queue <name> on|off | on | off}. */
    private void commands(String[] args, List<Component> out) {
        if (commands == null) { out.add(t("web.sites.not-enabled")); return; }
        if (args.length < 4) { out.add(t("web.sites.commands-usage")); return; }
        String site = args[2];
        if (store.get(site).isEmpty()) { out.add(t("web.sites.unknown", "id", site)); return; }
        String sub = args[3].toLowerCase(java.util.Locale.ROOT);
        switch (sub) {
            case "list" -> {
                out.add(t("web.sites.commands-state", "id", site, "state", t(commands.enabled(site) ? "web.sites.commands-on" : "web.sites.commands-off")));
                var list = commands.list(site);
                if (list.isEmpty()) out.add(t("web.sites.commands-none", "id", site));
                for (var c : list) {
                    Component line = t("web.sites.commands-line", "name", c.name(), "template", c.template());
                    out.add(c.queue() ? line.append(t("web.sites.commands-queued")) : line);
                }
            }
            case "add" -> {
                if (args.length < 6) { out.add(t("web.sites.commands-usage")); return; }
                String template = String.join(" ", Arrays.copyOfRange(args, 5, args.length));
                commands.add(site, args[4], template);
                out.add(t("web.sites.commands-added", "id", site, "name", args[4].toLowerCase(java.util.Locale.ROOT),
                        "template", commands.get(site, args[4]).orElseThrow().template()));
            }
            case "remove" -> {
                if (args.length < 5) { out.add(t("web.sites.commands-usage")); return; }
                out.add(commands.remove(site, args[4]) ? t("web.sites.commands-removed", "id", site, "name", args[4])
                        : t("web.sites.commands-unknown", "id", site, "name", args[4]));
            }
            case "queue" -> {
                if (args.length < 6 || !(args[5].equalsIgnoreCase("on") || args[5].equalsIgnoreCase("off"))) { out.add(t("web.sites.commands-usage")); return; }
                boolean on = args[5].equalsIgnoreCase("on");
                out.add(commands.queue(site, args[4], on) ? t(on ? "web.sites.commands-queue-on" : "web.sites.commands-queue-off", "name", args[4])
                        : t("web.sites.commands-unknown", "id", site, "name", args[4]));
            }
            case "on", "off" -> {
                commands.setEnabled(site, sub.equals("on"));
                out.add(t("web.sites.commands-state", "id", site, "state", t(sub.equals("on") ? "web.sites.commands-on" : "web.sites.commands-off")));
            }
            default -> out.add(t("web.sites.commands-usage"));
        }
    }

    private Component secret(String id, String secret, boolean toFile) {
        if (toFile) return t("web.sites.secret-file", "path", store.writeSecretFile(id, secret).toString());
        return t("web.sites.secret", "secret", secret).clickEvent(ClickEvent.copyToClipboard(secret));
    }

    private Component t(String key, Object... values) { return text.apply(key, values); }
}
