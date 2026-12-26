package Vystorm.vystorm_core.web.internal.sites;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntSupplier;

/**
 * {@code POST /core/sites/command} (0.90.0): a connected website asks Core to run one of the command templates the
 * server admin released for it. Body {@code {"site","time","id","command","player","values","auth"}} with
 * {@code auth = base64url(HMAC-SHA256(secret, "POST\n/core/sites/command\n" + site + "\n" + time + "\n" + id + "\n" +
 * command + "\n" + player + "\n" + canonical(values)))}. Each id runs once; at most {@code perMinute} commands per site
 * and minute. Answers carry {@code mac = base64url(HMAC(secret, "vystorm-command-response\n" + site + "\n" + id + "\n" +
 * status))}. Any thread; {@link Hooks#run} is called on whatever thread the caller is on (the runtime hands it to the
 * server thread).
 */
public final class SiteCommandRoutes {
    public static final String PATH = "/core/sites/command";
    static final int MAX_BODY = 4096;
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** The player a request names: UUID and current name. */
    public record Target(UUID uuid, String name) { }

    /** What the server does for the routes; replaced in tests. */
    public interface Hooks {
        /** The player by UUID or name (known to the server), or empty. */
        Optional<Target> player(String player);
        boolean online(UUID player);
        /** Runs the command line as the console. */
        void run(String line);
        /** One line of {@code web/site-commands.log}. */
        void log(String line);
    }

    private final SiteStore sites;
    private final SiteCommandStore commands;
    private final Clock clock;
    private final IntSupplier perMinute;
    private final Hooks hooks;
    /** Request ids being handled right now (a parallel duplicate waits for the first to finish). */
    private final java.util.Set<String> inFlight = ConcurrentHashMap.newKeySet();
    private final Map<String, Deque<Long>> recent = new ConcurrentHashMap<>();

    public SiteCommandRoutes(SiteStore sites, SiteCommandStore commands, Clock clock, IntSupplier perMinute, Hooks hooks) {
        this.sites = sites;
        this.commands = commands;
        this.clock = clock;
        this.perMinute = perMinute;
        this.hooks = hooks;
    }

    public SiteExchangeRoutes.Response command(byte[] body) {
        if (body == null || body.length == 0 || body.length > MAX_BODY) return error(400, "bad-request");
        String site, id, command, player, auth;
        long time;
        Map<String, String> values = new LinkedHashMap<>();
        try {
            JsonObject o = JsonParser.parseString(new String(body, StandardCharsets.UTF_8)).getAsJsonObject();
            site = o.get("site").getAsString();
            id = o.get("id").getAsString();
            command = o.get("command").getAsString();
            player = o.get("player").getAsString();
            auth = o.get("auth").getAsString();
            time = o.get("time").getAsLong();
            if (o.has("values") && !o.get("values").isJsonNull())
                for (Map.Entry<String, JsonElement> e : o.getAsJsonObject("values").entrySet()) values.put(e.getKey(), e.getValue().getAsString());
        } catch (RuntimeException e) {
            return error(400, "bad-request");
        }
        if (!SiteCommandTemplate.validId(id) || values.size() > 16) return error(400, "bad-request");
        long now = clock.instant().getEpochSecond();
        Optional<SiteKeys> keys = sites.keys(site);
        if (keys.isEmpty() || Math.abs(now - time) > HandoverCrypto.SKEW_SECONDS) return error(401, "unauthorized");
        byte[] secret;
        if (authOk(keys.get().secret(), site, time, id, command, player, values, auth)) secret = keys.get().secret();
        else if (keys.get().previousSecret() != null && authOk(keys.get().previousSecret(), site, time, id, command, player, values, auth)) secret = keys.get().previousSecret();
        else return error(401, "unauthorized");
        String s = site.toLowerCase(java.util.Locale.ROOT);
        if (!commands.enabled(s)) return error(403, "commands-off");
        var template = commands.get(s, command);
        if (template.isEmpty()) return error(404, "unknown-command");
        String name = template.get().name();
        // review fix: an id that already ran answers as it did then, also after a restart, and never runs again
        Optional<String> earlier = commands.usedStatus(s, id);
        if (earlier.isPresent()) return answer(secret, s, id, earlier.get());
        if (!inFlight.add(s + ":" + id)) return error(409, "busy");
        try {
            if (!allow(s, now)) return error(429, "too-many");
            Optional<Target> target = hooks.player(player);
            if (target.isEmpty()) return error(422, "unknown-player");
            String line;
            try {
                line = SiteCommandTemplate.render(template.get().template(), target.get().name(), target.get().uuid(), values);
            } catch (IllegalArgumentException e) {
                hooks.log(entry(s, name, target.get(), "refused: " + e.getMessage()));
                return error(422, "bad-value");
            }
            String status;
            if (hooks.online(target.get().uuid())) {
                hooks.run(line);
                status = "done";
            } else if (template.get().queue()) {
                commands.enqueue(target.get().uuid(), s, name, values);
                status = "queued";
            } else {
                hooks.log(entry(s, name, target.get(), "offline, not run: " + line));
                return error(409, "offline");
            }
            commands.markUsed(s, id, status, now);
            hooks.log(entry(s, name, target.get(), status + ": " + line));
            return answer(secret, s, id, status);
        } finally {
            inFlight.remove(s + ":" + id);
        }
    }

    private SiteExchangeRoutes.Response answer(byte[] secret, String s, String id, String status) {
        JsonObject out = new JsonObject();
        out.addProperty("status", status);
        out.addProperty("id", id);
        out.addProperty("mac", responseMac(secret, s, id, status));
        return new SiteExchangeRoutes.Response(200, GSON.toJson(out));
    }

    /**
     * Runs the commands that waited for this player, with his name now (call on join). Commands of a site that is
     * switched off keep waiting; a command whose template was removed is dropped. The due commands leave the queue
     * (and the shortened queue is stored) before the first one runs; each runs on its own, so one that fails is logged
     * and neither stops the others nor runs again at the next join (review fix).
     */
    public void joined(UUID player, String name) {
        List<SiteCommandStore.Queued> due = commands.drain(player, q -> commands.enabled(q.site()));
        Target target = new Target(player, name);
        for (SiteCommandStore.Queued q : due) {
            var template = commands.get(q.site(), q.command());
            if (template.isEmpty()) { hooks.log(entry(q.site(), q.command(), target, "dropped at join (template removed)")); continue; }
            String line;
            try { line = SiteCommandTemplate.render(template.get().template(), name, player, q.values()); }
            catch (IllegalArgumentException e) { hooks.log(entry(q.site(), q.command(), target, "dropped at join: " + e.getMessage())); continue; }
            try {
                hooks.run(line);
                hooks.log(entry(q.site(), q.command(), target, "done at join: " + line));
            } catch (RuntimeException e) {
                hooks.log(entry(q.site(), q.command(), target, "failed at join (not run again): " + line + " (" + e + ")"));
            }
        }
    }

    private boolean allow(String site, long now) {
        Deque<Long> times = recent.computeIfAbsent(site, k -> new ArrayDeque<>());
        synchronized (times) {
            while (!times.isEmpty() && times.peekFirst() <= now - 60) times.pollFirst();
            if (times.size() >= Math.max(1, perMinute.getAsInt())) return false;
            times.addLast(now);
            return true;
        }
    }

    private String entry(String site, String command, Target target, String what) {
        return clock.instant() + " " + site + " " + command + " " + target.name() + " (" + target.uuid() + ") " + what;
    }

    /** What a website sends as {@code auth}. */
    public static String auth(byte[] secret, String site, long time, String id, String command, String player, Map<String, String> values) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(secret, "POST\n" + PATH + "\n" + site + "\n" + time + "\n" + id + "\n"
                + command + "\n" + player + "\n" + SiteCommandTemplate.canonical(values)));
    }

    /** The answer's {@code mac}; websites check it so a forged "done" is refused. */
    public static String responseMac(byte[] secret, String site, String id, String status) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hmac(secret, "vystorm-command-response\n" + site + "\n" + id + "\n" + status));
    }

    private static boolean authOk(byte[] secret, String site, long time, String id, String command, String player, Map<String, String> values, String auth) {
        try {
            return MessageDigest.isEqual(Base64.getUrlDecoder().decode(auth(secret, site, time, id, command, player, values)), Base64.getUrlDecoder().decode(auth));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static byte[] hmac(byte[] secret, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(text.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static SiteExchangeRoutes.Response error(int status, String code) {
        JsonObject o = new JsonObject();
        o.addProperty("error", code);
        return new SiteExchangeRoutes.Response(status, GSON.toJson(o));
    }
}
