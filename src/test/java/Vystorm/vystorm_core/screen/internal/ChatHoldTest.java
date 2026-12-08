package Vystorm.vystorm_core.screen.internal;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 0.83.1: chat and action bar text held back while a PINNED screen is open (seen over the Estates hub). */
class ChatHoldTest {
    // stand-ins with the server's simple class names and accessors
    record Text(String value) { public String getString() { return value; } }
    record ClientboundSetActionBarTextPacket(Text text) { }
    record ClientboundSystemChatPacket(Text content, boolean overlay) { }
    record ClientboundPlayerChatPacket(int globalIndex) { }
    record ClientboundDisguisedChatPacket(String line) { }
    record ClientboundDeleteChatPacket(int id) { }
    record ClientboundSetTimePacket(long time) { }
    record ServerboundChatPacket(String line) { }
    record ServerboundChatCommandPacket(String command) { }
    record ServerboundSpectatorActionPacket() { }

    private static Object chat(String line) { return new ClientboundSystemChatPacket(new Text(line), false); }
    private static Object bar(String line) { return new ClientboundSetActionBarTextPacket(new Text(line)); }

    @Test void givenPackets_whenClassified_thenChatBarClearAndOtherAreTold() {
        assertEquals(ChatHold.Kind.CHAT, ChatHold.kind(chat("hello")));
        assertEquals(ChatHold.Kind.CHAT, ChatHold.kind(new ClientboundPlayerChatPacket(4)));
        assertEquals(ChatHold.Kind.CHAT, ChatHold.kind(new ClientboundDisguisedChatPacket("x")));
        assertEquals(ChatHold.Kind.CHAT, ChatHold.kind(new ClientboundDeleteChatPacket(1)));
        assertEquals(ChatHold.Kind.BAR, ChatHold.kind(bar("automatic name")));
        assertEquals(ChatHold.Kind.BAR, ChatHold.kind(new ClientboundSystemChatPacket(new Text("status"), true)));
        assertEquals(ChatHold.Kind.BAR_CLEAR, ChatHold.kind(bar("")));
        assertEquals(ChatHold.Kind.BAR_CLEAR, ChatHold.kind(new ClientboundSystemChatPacket(new Text(""), true)));
        assertEquals(ChatHold.Kind.BAR, ChatHold.kind(new ClientboundSetActionBarTextPacket(null)), "unreadable text is shown text");
        assertEquals(ChatHold.Kind.OTHER, ChatHold.kind(new ClientboundSetTimePacket(1)));
    }

    @Test void givenAdventureText_whenEmpty_thenRecognised() {
        assertTrue(ChatHold.empty(net.kyori.adventure.text.Component.empty()));
        assertFalse(ChatHold.empty(net.kyori.adventure.text.Component.text("x")));
    }

    @Test void givenHold_whenChatAndBarsArrive_thenChatIsQueuedInOrderAndOnlyTheRecentBarComesBack() {
        ChatHold hold = new ChatHold();
        List<List<ChatHold.Held>> early = new ArrayList<>();
        Object a = chat("a"), p = new ClientboundPlayerChatPacket(7), d = new ClientboundDeleteChatPacket(2), b1 = bar("one"), b2 = bar("two");
        assertTrue(hold.offer(a, "pa", 1000, early::add));
        assertTrue(hold.offer(b1, null, 1000, early::add));
        assertTrue(hold.offer(p, "pp", 1100, early::add));
        assertTrue(hold.offer(b2, null, 1200, early::add));
        assertTrue(hold.offer(d, null, 1300, early::add));
        assertFalse(hold.offer(new ClientboundSetTimePacket(5), null, 1300, early::add));
        assertFalse(hold.offer(bar(""), null, 1300, early::add), "a clear passes");
        assertTrue(hold.offer(b2, null, 1400, early::add));
        assertTrue(early.isEmpty());

        List<ChatHold.Held> out = hold.release(1400 + ChatHold.BAR_KEEP_MILLIS - 1);
        assertEquals(List.of(a, p, d, b2), out.stream().map(ChatHold.Held::packet).toList());
        assertEquals("pa", out.get(0).promise());

        ChatHold old = new ChatHold();
        old.offer(b1, null, 0, early::add);
        assertTrue(old.release(ChatHold.BAR_KEEP_MILLIS).isEmpty(), "a bar older than its 3 s is not shown again");
    }

    @Test void givenClearAfterBar_whenReleased_thenNoBarComesBack() {
        ChatHold hold = new ChatHold();
        hold.offer(bar("x"), null, 0, l -> { });
        hold.offer(bar(""), null, 1, l -> { });
        assertTrue(hold.release(2).isEmpty());
    }

    @Test void givenPlayerTypesInChat_whenHeld_thenQueueGoesOutAndChatPassesFromThenOn() {
        ChatHold hold = new ChatHold();
        Object a = chat("a");
        hold.offer(a, null, 0, l -> { });
        assertTrue(ChatHold.chatInput(new ServerboundChatPacket("hi")));
        assertTrue(ChatHold.chatInput(new ServerboundChatCommandPacket("estates")));
        assertFalse(ChatHold.chatInput(new ServerboundSpectatorActionPacket()));
        assertEquals(List.of(a), hold.chatUsed().stream().map(ChatHold.Held::packet).toList());
        assertFalse(hold.offer(chat("b"), null, 1, l -> { }));
        assertTrue(hold.offer(bar("still hidden"), null, 1, l -> { }), "the action bar stays hidden");
    }

    @Test void givenLimit_whenReached_thenAllGoesOutAtOnceInOrder() {
        ChatHold hold = new ChatHold();
        List<List<ChatHold.Held>> early = new ArrayList<>();
        for (int i = 0; i < ChatHold.LIMIT; i++) assertTrue(hold.offer(new ClientboundPlayerChatPacket(i), null, 0, early::add));
        assertEquals(1, early.size());
        assertEquals(ChatHold.LIMIT, early.get(0).size());
        assertEquals(new ClientboundPlayerChatPacket(ChatHold.LIMIT - 1), early.get(0).get(ChatHold.LIMIT - 1).packet());
        assertFalse(hold.offer(new ClientboundPlayerChatPacket(ChatHold.LIMIT), null, 0, early::add));
        assertEquals(0, hold.waiting());
    }

    // ---- the connection handler ------------------------------------------------------------------------------------

    private EmbeddedChannel channel;
    private ScreenHud.Tap tap;
    private final AtomicLong now = new AtomicLong(10_000);
    private final AtomicInteger clicks = new AtomicInteger();

    @BeforeEach void setUp() {
        channel = new EmbeddedChannel();
        channel.pipeline().addLast("packet_handler", new ChannelInboundHandlerAdapter());
        tap = new ScreenHud.Tap(channel.eventLoop(), () -> clicks::incrementAndGet, () -> { }, now::get);
        channel.pipeline().addBefore("packet_handler", "tap", tap);
    }

    private List<Object> sent() {
        List<Object> out = new ArrayList<>();
        for (Object o; (o = channel.readOutbound()) != null; ) out.add(o);
        return out;
    }

    @Test void givenTap_whenNotHolding_thenEverythingPasses() {
        Object a = chat("a"), b = bar("b");
        channel.writeAndFlush(a);
        channel.writeAndFlush(b);
        assertEquals(List.of(a, b), sent());
    }

    @Test void givenTapHolding_whenScreenCloses_thenChatFollowsInOrderAfterOtherPackets() {
        tap.hold();
        assertTrue(tap.holding());
        Object a = chat("joined"), b = bar("automatic name"), p = new ClientboundPlayerChatPacket(3), t = new ClientboundSetTimePacket(9);
        channel.writeAndFlush(a);
        var barWrite = channel.writeAndFlush(b);
        channel.writeAndFlush(p);
        channel.writeAndFlush(t);
        assertTrue(barWrite.isDone(), "a hidden bar completes its write");
        assertEquals(List.of(t), sent(), "only the time packet reached the client while the screen is open");

        now.addAndGet(500);
        tap.release();
        assertFalse(tap.holding());
        assertEquals(List.of(a, p, b), sent());

        Object c = chat("after");
        channel.writeAndFlush(c);
        assertEquals(List.of(c), sent());
    }

    @Test void givenTapHolding_whenThePlayerSendsChat_thenTheQueueGoesOutAtOnce() {
        tap.hold();
        Object a = chat("a");
        channel.writeAndFlush(a);
        assertTrue(sent().isEmpty());
        channel.writeInbound(new ServerboundChatPacket("hi"));
        assertEquals(List.of(a), sent());
        channel.readInbound();
    }

    @Test void givenTap_whenAttackKeyArrives_thenTheClickRuns() {
        channel.writeInbound(new ServerboundSpectatorActionPacket());
        assertEquals(1, clicks.get());
    }

    @Test void givenTapHolding_whenTheClientLeaves_thenNothingIsWrittenLater() {
        tap.hold();
        channel.writeAndFlush(chat("a"));
        channel.close();
        tap.release();
        assertTrue(sent().isEmpty());
    }
}
