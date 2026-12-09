package Vystorm.vystorm_core.pack;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * The running server's resource-pack format, read from the server jar's {@code version.json} (0.84.0). Core's pack
 * claims support up to this format, so a newer server (26.4 = 104) does not need a new Core release just to raise the
 * pack's {@code max_format}. 0 when unknown (unit tests, a server jar without version.json).
 */
final class ServerPackFormat {
    private static volatile int cached = -1;

    private ServerPackFormat() {}

    /** The server's resource format, 0 when it cannot be read. Read once, then cached. */
    static int resourceMajor() {
        int value = cached;
        if (value >= 0) return value;
        value = read();
        if (value > 0) cached = value; // an unreadable value is not cached: tests and early calls stay at 0
        return value;
    }

    private static int read() {
        try {
            Object server = org.bukkit.Bukkit.getServer();
            if (server == null) return 0;
            try (InputStream in = server.getClass().getResourceAsStream("/version.json")) {
                if (in == null) return 0;
                return parse(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        } catch (Exception | LinkageError unknown) {
            return 0;
        }
    }

    /** The resource format of a {@code version.json}: {@code resource_major} (26.x) or {@code resource} (older); 0 when absent or implausible. */
    static int parse(String versionJson) {
        try {
            JsonObject formats = JsonParser.parseString(versionJson).getAsJsonObject().getAsJsonObject("pack_version");
            if (formats == null) return 0;
            int value = formats.has("resource_major") ? formats.get("resource_major").getAsInt()
                    : formats.has("resource") ? formats.get("resource").getAsInt() : 0;
            return value > 0 && value < 10_000 ? value : 0;
        } catch (RuntimeException invalid) {
            return 0;
        }
    }
}
