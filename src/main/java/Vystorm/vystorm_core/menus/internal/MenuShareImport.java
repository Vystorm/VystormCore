package Vystorm.vystorm_core.menus.internal;

import Vystorm.vystorm_core.lang.Localization;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import javax.net.ssl.HttpsURLConnection;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** The uploader keeps the origin and pull credential locally. Only the public id is typed in chat. */
final class MenuShareImport {
    private static final int MAX_RESPONSE = 4 * 1024 * 1024;
    private MenuShareImport() {}

    static URI endpoint(String origin, String code) throws IOException {
        URI base = URI.create(origin);
        if (!code.matches("[A-Za-z0-9_-]{22}") || !"https".equals(base.getScheme()) || base.getHost() == null ||
                base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null ||
                !(base.getPath().isEmpty() || base.getPath().equals("/"))) throw new IOException("origin/id");
        return base.resolve("/api/editor/shares/" + code);
    }

    private static String request(URI url, String token, long revision) throws IOException {
        HttpsURLConnection http = (HttpsURLConnection) url.toURL().openConnection();
        try {
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setConnectTimeout(5000);
            http.setReadTimeout(10000);
            boolean delete = revision >= 0;
            if (delete) http.setRequestProperty("If-Match", "\"" + revision + "\"");
            http.setRequestMethod(delete ? "DELETE" : "GET");
            http.setRequestProperty("Authorization", "Bearer " + token);
            int status = http.getResponseCode();
            if (status != (delete ? 204 : 200)) throw new IOException("HTTP " + status);
            if (delete) return "";
            if (http.getContentType() == null || !http.getContentType().startsWith("application/json")) throw new IOException("content-type");
            try (var stream = http.getInputStream()) {
                byte[] body = stream.readNBytes(MAX_RESPONSE + 1);
                if (body.length > MAX_RESPONSE) throw new IOException("response limit");
                return new String(body, StandardCharsets.UTF_8);
            }
        } finally { http.disconnect(); }
    }

    static Document document(String code, String response) throws IOException {
        JsonObject envelope = JsonParser.parseString(response).getAsJsonObject();
        if (!code.equals(envelope.get("id").getAsString()) || !"menu".equals(envelope.get("kind").getAsString()) ||
                !"pull".equals(envelope.get("role").getAsString()) || !envelope.getAsJsonArray("images").isEmpty())
            throw new IOException("share envelope");
        String json = envelope.getAsJsonObject("document").toString();
        if (json.getBytes(StandardCharsets.UTF_8).length > MenuFileParser.MAX_FILE_BYTES) throw new IOException("document limit");
        var parsed = MenuFileParser.parse(null, json, null);
        if (!parsed.ok()) throw new IOException("invalid menu");
        long revision = envelope.has("conditionalDelete") && envelope.get("conditionalDelete").getAsBoolean()
                ? envelope.get("revision").getAsLong() : -1;
        return new Document(code, json, parsed.menu(), revision);
    }

    record Document(String code, String json, MenuFile parsed, long revision) {
        String confirmation(Path folder) throws IOException {
            Path target = folder.resolve(parsed.id() + ".json");
            try {
                var hash = MessageDigest.getInstance("SHA-256");
                hash.update(code.getBytes(StandardCharsets.US_ASCII));
                hash.update(json.getBytes(StandardCharsets.UTF_8));
                hash.update((byte) 0);
                if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || Files.size(target) > MenuFileParser.MAX_FILE_BYTES)
                        throw new IOException("destination");
                    hash.update((byte) 1);
                    hash.update(Files.readAllBytes(target));
                }
                return HexFormat.of().formatHex(hash.digest()).substring(0, 20);
            } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
        }

        void install(Path folder, String confirmed) throws IOException {
            Files.createDirectories(folder);
            Path target = folder.resolve(parsed.id() + ".json");
            if (!Files.exists(target, LinkOption.NOFOLLOW_LINKS)) {
                try (var files = Files.list(folder)) {
                    long count = files.filter(p -> p.getFileName().toString().toLowerCase(java.util.Locale.ROOT).endsWith(".json"))
                            .filter(Files::isRegularFile).limit(FileMenuService.MAX_FILES).count();
                    if (count >= FileMenuService.MAX_FILES) throw new IOException("folder limit");
                }
            }
            Path tmp = Files.createTempFile(folder, ".menu-import-", ".tmp");
            try {
                Files.writeString(tmp, json);
                if (!confirmation(folder).equals(confirmed)) throw new IOException("review changed");
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally { Files.deleteIfExists(tmp); }
        }
    }

    static List<String> commands(MenuFile menu) {
        var lines = new ArrayList<String>();
        for (var widget : menu.widgets()) {
            for (String side : List.of("click", "rightClick")) {
                var click = side.equals("click") ? widget.click() : widget.rightClick();
                for (var action : click.actions()) if (action.kind() == MenuFile.ActionKind.CONSOLE)
                    lines.add(widget.id() + "/" + side + " [menu=" + menu.permission() + ", widget=" + widget.whenPermission() +
                            ", page=" + widget.whenPage() + ", enabled=" + widget.enabled() + ", click=" + click.permission() +
                            ", cooldown=" + click.cooldown() + "] /" + action.text());
            }
        }
        return lines;
    }

    static void start(Plugin plugin, FileMenuService service, CommandSender sender, String code, String confirmation) {
        String origin = plugin.getConfig().getString("menus.share-origin", "");
        var lang = Localization.get().core();
        URI uri;
        try { uri = endpoint(origin, code); }
        catch (RuntimeException | IOException invalid) { lang.send(sender, "file-menus.admin.import-error"); return; }
        Path ticket = plugin.getDataFolder().toPath().resolve("editor-shares").resolve(code + ".pull");
        var scheduler = plugin.getServer().getScheduler();
        scheduler.runTaskAsynchronously(plugin, () -> {
            try {
                if (!Files.isRegularFile(ticket, LinkOption.NOFOLLOW_LINKS) || Files.size(ticket) > 1024) throw new IOException("ticket");
                var lines = Files.readAllLines(ticket);
                if (lines.size() != 2 || !uri.equals(endpoint(lines.get(0), code)) || !lines.get(1).matches("vsp_[A-Za-z0-9_-]{43}"))
                    throw new IOException("ticket");
                String token = lines.get(1);
                Document doc = document(code, request(uri, token, -1));
                scheduler.runTask(plugin, () -> {
                    if (FileMenuService.shared() != service || !service.enabled() || !sender.hasPermission("vystorm_core.admin")
                            || sender instanceof Player p && !p.isOnline()) return;
                    try {
                        String fingerprint = doc.confirmation(service.folder());
                        if (!fingerprint.equals(confirmation)) {
                            lang.send(sender, "file-menus.admin.import-review", "file", doc.parsed().id() + ".json");
                            for (String line : commands(doc.parsed())) sender.sendMessage(line);
                            sender.sendMessage("/vadmin menus import " + code + " " + fingerprint);
                            return;
                        }
                        doc.install(service.folder(), confirmation);
                        service.reload();
                        if (service.menu(doc.parsed().id()) == null) {
                            lang.send(sender, "file-menus.admin.skipped", "file", doc.parsed().id() + ".json");
                            sender.sendMessage("/vadmin menus");
                            return;
                        }
                        lang.send(sender, "file-menus.admin.import-loaded", "file", doc.parsed().id() + ".json");
                        scheduler.runTaskAsynchronously(plugin, () -> {
                            try {
                                if (doc.revision() < 0) throw new IOException("conditional delete unavailable");
                                request(uri, token, doc.revision());
                                Files.deleteIfExists(ticket);
                            }
                            catch (IOException failed) { scheduler.runTask(plugin, () -> lang.send(sender, "file-menus.admin.import-cleanup")); }
                        });
                    } catch (IOException | RuntimeException failed) { lang.send(sender, "file-menus.admin.import-error"); }
                });
            } catch (IOException | RuntimeException | StackOverflowError failed) {
                scheduler.runTask(plugin, () -> lang.send(sender, "file-menus.admin.import-error"));
            }
        });
    }
}
