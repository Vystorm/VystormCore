package Vystorm.vystorm_core.pack;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GamePortPackTest {
    private static final String PATH = "/vystorm-pack-" + "a".repeat(40) + ".zip";
    private static EmbeddedChannel channel() {
        return new EmbeddedChannel(new PackHttpSniffer(path -> PATH.equals(path) ? new byte[]{1, 2, 3} : null));
    }
    private static void write(EmbeddedChannel channel, String text) {
        channel.writeInbound(Unpooled.copiedBuffer(text, StandardCharsets.US_ASCII));
    }
    private static String output(EmbeddedChannel channel) {
        StringBuilder text = new StringBuilder();
        ByteBuf piece;
        while ((piece = channel.readOutbound()) != null) {
            text.append(piece.toString(StandardCharsets.ISO_8859_1));
            piece.release();
        }
        return text.toString();
    }

    @Test void givenFragmentedGetOrHeadWhenCompleteThenExactHeadersAndBody() {
        for (String method : new String[]{"GET", "HEAD"}) {
            EmbeddedChannel channel = channel();
            for (char c : (method + " " + PATH + " HTTP/1.1\r\nHost: game\r\n\r\n").toCharArray()) write(channel, "" + c);
            String response = output(channel);
            assertTrue(response.startsWith("HTTP/1.1 200 OK\r\n"));
            assertTrue(response.contains("Content-Length: 3\r\n"));
            assertEquals(method.equals("GET") ? "\1\2\3" : "", response.split("\r\n\r\n", -1)[1]);
            assertFalse(channel.isOpen());
            channel.finishAndReleaseAll();
        }
    }

    @Test void givenMinecraftHandshakeOrLegacyPingThenOriginalBytesPass() {
        for (byte[] bytes : new byte[][]{{12,0,1}, {(byte) 0xfe, 1}, {'G','E',0,1}, {'H',0}}) {
            EmbeddedChannel channel = channel();
            for (byte b : bytes) channel.writeInbound(Unpooled.wrappedBuffer(new byte[]{b}));
            ByteBuf result = Unpooled.buffer();
            ByteBuf part;
            while ((part = channel.readInbound()) != null) { result.writeBytes(part); part.release(); }
            byte[] actual = new byte[result.readableBytes()];
            result.readBytes(actual).release();
            assertArrayEquals(bytes, actual);
            channel.finishAndReleaseAll();
        }
    }

    @Test void givenUnknownPathOrOversizeHeaderThenNoPack() {
        EmbeddedChannel channel = channel();
        write(channel, "GET " + PATH + "?other HTTP/1.1\r\n\r\n");
        assertTrue(output(channel).startsWith("HTTP/1.1 404"));
        channel.finishAndReleaseAll();
        channel = channel();
        write(channel, "GET " + "x".repeat(9000));
        assertFalse(channel.isOpen());
        channel.finishAndReleaseAll();
    }

    @Test void givenProxyOrDisabledHttpOrExternalUrlThenSelectExpectedHost() {
        assertEquals("game-port", ResourcePacks.mode("game-port", true, "", false));
        assertEquals("own-port", ResourcePacks.mode("game-port", true, "", true));
        assertEquals("own-port", ResourcePacks.mode("own-port", true, "", false));
        assertEquals("off", ResourcePacks.mode("game-port", false, "", false));
        assertEquals("external", ResourcePacks.mode("off", false, "https://cdn.example/p", true));
    }

    @Test void givenVirtualHostThenAcceptHostnameOrIpv6LiteralOnly() {
        assertEquals("play.example", ResourcePacks.handshakeHost("play.example", "backup"));
        assertEquals("[2001:db8::1]", ResourcePacks.handshakeHost("2001:db8::1", "backup"));
        for (String invalid : new String[]{"", "example/foo", "name@host", "host:80", "host\0proxy", "0.0.0.0"})
            assertEquals("backup", ResourcePacks.handshakeHost(invalid, "backup"));
    }

    @Test void givenPlayerHandshakeWhenOfferingPackThenHostAndPortFollowActiveTransport() {
        var settings = new ResourcePacks.Settings(true, true, false, "", 69, "", true, "0.0.0.0", 8165, "pack.example");
        var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        org.mockito.Mockito.when(player.getVirtualHost()).thenReturn(java.net.InetSocketAddress.createUnresolved("play.example", 25566));
        var game = ResourcePacks.endpoint(settings, "game-port", 25566, player);
        assertEquals("http://play.example:25566/vystorm-pack-aa.zip", ResourcePacks.url(game, "aa", "").orElseThrow());
        var own = ResourcePacks.endpoint(settings, "own-port", 25566, player);
        assertEquals("http://pack.example:8165/vystorm-pack-aa.zip", ResourcePacks.url(own, "aa", "").orElseThrow());
        var fallback = ResourcePacks.endpoint(settings, "game-port", 25566, null);
        assertEquals("http://pack.example:25566/vystorm-pack-aa.zip", ResourcePacks.url(fallback, "aa", "").orElseThrow());
        assertTrue(ResourcePacks.url(ResourcePacks.endpoint(settings, "off", 25566, player), "aa", "").isEmpty());
    }

    @Test void givenPortForwardingWhenOfferingPackThenTheJoinedPortIsUsed() {
        var settings = new ResourcePacks.Settings(true, true, false, "", 69, "", true, "0.0.0.0", 8165, "pack.example");
        var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        // the server listens on 35002, the player joined through a forwarded 25002
        org.mockito.Mockito.when(player.getVirtualHost()).thenReturn(java.net.InetSocketAddress.createUnresolved("localhost", 25002));
        var game = ResourcePacks.endpoint(settings, "game-port", 35002, player);
        assertEquals("http://localhost:25002/vystorm-pack-aa.zip", ResourcePacks.url(game, "aa", "").orElseThrow());
    }

    @Test void givenUnquotedOffWhenReadFromYamlThenDisableLocalHosting() throws Exception {
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        assertEquals("game-port", ResourcePacks.requestedMode(yaml));
        yaml.loadFromString("http:\n  mode: off\n");
        assertEquals("off", ResourcePacks.requestedMode(yaml));
    }

    @Test void givenPartialHttpWhenDeadlineExpiresThenConnectionCloses() {
        EmbeddedChannel channel = channel();
        write(channel, "HE");
        channel.advanceTimeBy(6, java.util.concurrent.TimeUnit.SECONDS);
        channel.runScheduledPendingTasks();
        assertFalse(channel.isOpen());
        channel.finishAndReleaseAll();
    }

    @Test void givenLegacyPingInOneBufferThenPreserveFrameBoundary() {
        EmbeddedChannel channel = channel();
        byte[] ping = {(byte) 0xfe, 1, (byte) 0xfa};
        channel.writeInbound(Unpooled.wrappedBuffer(ping));
        ByteBuf frame = channel.readInbound();
        assertEquals(ping.length, frame.readableBytes());
        frame.release();
        channel.finishAndReleaseAll();
    }
}
