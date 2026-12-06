package Vystorm.vystorm_core.pack;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/** One instance per new game connection. All state belongs to that channel's event loop. */
final class PackHttpSniffer extends ChannelInboundHandlerAdapter {
    private static final int MAX_HEADER = 8192;
    private static final int MAX_PACK = 250 * 1024 * 1024;
    private final Function<String, byte[]> lookup;
    private byte[] header = new byte[5];
    private int size;
    private boolean http;
    private boolean responding;
    private ScheduledFuture<?> deadline;

    PackHttpSniffer(Function<String, byte[]> lookup) { this.lookup = lookup; }

    @Override public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (!(msg instanceof ByteBuf input)) { ctx.fireChannelRead(msg); return; }
        try {
            if (responding) return;
            int previous = size;
            int start = input.readerIndex();
            while (input.isReadable()) {
                if (size == MAX_HEADER) { ctx.close(); return; }
                byte b = input.readByte();
                header[size++] = b;
                if (!http) {
                    String method = header[0] == 'H' ? "HEAD " : "GET ";
                    if (b != method.charAt(size - 1)) {
                        ctx.pipeline().remove(this);
                        input.readerIndex(start);
                        ByteBuf original = input.retain();
                        if (previous != 0) original = Unpooled.wrappedBuffer(
                                Unpooled.wrappedBuffer(header, 0, previous), original);
                        ctx.fireChannelRead(original);
                        return;
                    }
                    if (size == 1) deadline = ctx.executor().schedule(() -> ctx.close(), 5, TimeUnit.SECONDS);
                    if (size == method.length()) {
                        http = true;
                        header = Arrays.copyOf(header, MAX_HEADER);
                    }
                } else if (b == '\n' && header[size - 2] == '\r' && header[size - 3] == '\n' && header[size - 4] == '\r') {
                    respond(ctx);
                    return;
                }
            }
        } finally { input.release(); }
    }

    private void respond(ChannelHandlerContext ctx) {
        responding = true;
        String request = new String(header, 0, size, StandardCharsets.US_ASCII);
        String[] parts = request.substring(0, request.indexOf("\r\n")).split(" ", -1);
        boolean valid = parts.length == 3 && ("HTTP/1.1".equals(parts[2]) || "HTTP/1.0".equals(parts[2]));
        byte[] zip = valid ? lookup.apply(parts[1]) : null;
        String status = !valid ? "400 Bad Request" : zip == null ? "404 Not Found"
                : zip.length > MAX_PACK ? "413 Content Too Large" : "200 OK";
        boolean ok = status.equals("200 OK");
        String headers = "HTTP/1.1 " + status + "\r\nConnection: close\r\n"
                + (ok ? "Content-Type: application/zip\r\n" : "")
                + "Content-Length: " + (ok ? zip.length : 0) + "\r\n\r\n";
        deadline.cancel(false);
        deadline = ctx.executor().schedule(() -> ctx.close(), 60, TimeUnit.SECONDS);
        ByteBuf response = Unpooled.copiedBuffer(headers, StandardCharsets.US_ASCII);
        // Start the raw write ahead of Minecraft's outbound encoders.
        if (ok && parts[0].equals("GET") && zip.length > 0) {
            ctx.write(response);
            writeBody(ctx, zip, 0);
        } else {
            ctx.writeAndFlush(response).addListener(ChannelFutureListener.CLOSE);
        }
    }

    /** Bound transport-buffer copies for slow clients to one chunk per connection. */
    private void writeBody(ChannelHandlerContext ctx, byte[] zip, int offset) {
        int length = Math.min(64 * 1024, zip.length - offset);
        ctx.writeAndFlush(Unpooled.wrappedBuffer(zip, offset, length)).addListener(done -> {
            int next = offset + length;
            if (!done.isSuccess() || next == zip.length) ctx.close();
            else ctx.executor().execute(() -> {
                if (ctx.channel().isActive()) writeBody(ctx, zip, next);
            });
        });
    }

    @Override public void handlerRemoved(ChannelHandlerContext ctx) {
        if (deadline != null) deadline.cancel(false);
    }
}
