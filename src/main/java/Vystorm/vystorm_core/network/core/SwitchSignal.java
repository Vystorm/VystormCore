package Vystorm.vystorm_core.network.core;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;

/**
 * "This player is about to switch servers", sent by the hub on the reserved channel {@code vystorm:switch} as soon as
 * the proxy decided a transfer (Velocity {@code ServerPreConnectEvent}, BungeeCord {@code ServerConnectEvent}), before
 * the new connection opens. It goes to the old server (save and release now) and to the new one (start loading).
 *
 * <p>It is an ordinary MESSAGE frame on a reserved channel, not a new frame type: servers with an older Core simply
 * have no subscriber and drop it, so mixed versions keep their connection.
 *
 * @param player  the player
 * @param from    server he leaves ({@code ""} on the first connect)
 * @param to      server he goes to
 *
 * <p>Internal: not part of the public API; may change or disappear in any version.
 */
@org.jetbrains.annotations.ApiStatus.Internal
public record SwitchSignal(UUID player, String from, String to) {
    public static final String CHANNEL = "vystorm:switch";
    private static final int VERSION = 1;

    public SwitchSignal {
        from = from == null ? "" : from;
        to = to == null ? "" : to;
    }

    public byte[] encode() {
        return NetworkState.write(out -> {
            out.writeByte(VERSION);
            NetworkState.writeUuid(out, player);
            out.writeUTF(from);
            out.writeUTF(to);
        });
    }

    /** Empty for malformed payloads or an unknown (newer) version. */
    public static Optional<SwitchSignal> decode(byte[] payload) {
        if (payload == null) return Optional.empty();
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(payload));
            if (in.readUnsignedByte() != VERSION) return Optional.empty();
            UUID player = NetworkState.readUuid(in);
            return Optional.of(new SwitchSignal(player, in.readUTF(), in.readUTF()));
        } catch (IOException | RuntimeException malformed) {
            return Optional.empty();
        }
    }
}
