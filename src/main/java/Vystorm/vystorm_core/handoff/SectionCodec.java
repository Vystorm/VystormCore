package Vystorm.vystorm_core.handoff;

import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Turns one section value into bytes and back. {@link #decode} gets the schema number the row was written with, so
 * a plugin migrates older layouts there. A row written with a schema newer than the registered one is never handed
 * to the codec (the player is held in {@link HandoffState#RECOVERY} instead).
 *
 * <p>Codecs must be pure: they run on the server thread (encode) and on Core's database threads (decode for offline
 * reads), and must not touch Bukkit state. Throw any runtime exception for data that cannot be read: Core then keeps
 * the stored row untouched.
 *
 * @param <T> section value type
 * @since 0.88.0
 */
public interface SectionCodec<T> {
    byte[] encode(T value);

    T decode(byte[] data, int storedSchema);

    /** Raw bytes, unchanged. */
    static SectionCodec<byte[]> bytes() {
        return of(value -> value.clone(), (data, schema) -> data.clone());
    }

    /** UTF-8 text (JSON, YAML or your own format). */
    static SectionCodec<String> text() {
        return of(value -> value.getBytes(StandardCharsets.UTF_8), (data, schema) -> new String(data, StandardCharsets.UTF_8));
    }

    /** A codec from two functions. */
    static <T> SectionCodec<T> of(Function<? super T, byte[]> encode, BiFunction<byte[], Integer, ? extends T> decode) {
        Objects.requireNonNull(encode, "encode");
        Objects.requireNonNull(decode, "decode");
        return new SectionCodec<>() {
            @Override public byte[] encode(T value) { return encode.apply(value); }
            @Override public T decode(byte[] data, int storedSchema) { return decode.apply(data, storedSchema); }
        };
    }
}
