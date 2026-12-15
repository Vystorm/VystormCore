package Vystorm.vystorm_core.pack.internal;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/**
 * PNG writer with the same bytes on every Java version and platform (0.88.0). {@code ImageIO} compresses with the
 * platform's zlib, whose output differs between versions (and zlib-ng on some Linux systems), so a pack built from its
 * PNGs gets another SHA-1 on another server. The generic packs on vystorm.net are found by their SHA-1, so Core writes
 * its generated pictures itself: 8-bit RGBA, filter 0, zlib "stored" blocks (no compression). The pictures are a few
 * pixels large, so size does not matter. Pure, thread-safe.
 */
public final class StablePng {
    private static final byte[] SIGNATURE = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};

    private StablePng() {}

    public static byte[] encode(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        byte[] raw = new byte[height * (1 + width * 4)];
        int i = 0;
        for (int y = 0; y < height; y++) {
            raw[i++] = 0; // filter: none
            for (int x = 0; x < width; x++) {
                int argb = image.getRGB(x, y);
                raw[i++] = (byte) (argb >>> 16);
                raw[i++] = (byte) (argb >>> 8);
                raw[i++] = (byte) argb;
                raw[i++] = (byte) (argb >>> 24);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(SIGNATURE);
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        int32(header, width);
        int32(header, height);
        header.write(8);  // bit depth
        header.write(6);  // colour type RGBA
        header.write(0);  // compression
        header.write(0);  // filter
        header.write(0);  // interlace
        chunk(out, "IHDR", header.toByteArray());
        chunk(out, "IDAT", storedZlib(raw));
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    /** zlib stream of uncompressed ("stored") deflate blocks with the Adler-32 trailer. */
    static byte[] storedZlib(byte[] data) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 64);
        out.write(0x78);
        out.write(0x01);
        int offset = 0;
        do {
            int length = Math.min(65535, data.length - offset);
            boolean last = offset + length >= data.length;
            out.write(last ? 1 : 0);
            out.write(length & 0xff);
            out.write(length >>> 8);
            out.write(~length & 0xff);
            out.write((~length >>> 8) & 0xff);
            out.write(data, offset, length);
            offset += length;
        } while (offset < data.length);
        long a = 1, b = 0;
        for (byte value : data) { a = (a + (value & 0xff)) % 65521; b = (b + a) % 65521; }
        int32(out, (int) ((b << 16) | a));
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] name = type.getBytes(StandardCharsets.US_ASCII);
        int32(out, data.length);
        out.writeBytes(name);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(name);
        crc.update(data);
        int32(out, (int) crc.getValue());
    }

    private static void int32(ByteArrayOutputStream out, int value) {
        out.write(value >>> 24);
        out.write(value >>> 16);
        out.write(value >>> 8);
        out.write(value);
    }
}
