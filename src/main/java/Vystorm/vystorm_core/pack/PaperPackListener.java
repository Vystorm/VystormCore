package Vystorm.vystorm_core.pack;

import io.netty.channel.Channel;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.key.Key;

/** Optional Paper server hook. No Paper implementation type appears in a linkage signature. */
final class PaperPackListener implements AutoCloseable {
    private final AtomicBoolean active = new AtomicBoolean(true);
    private final Method remove;
    private final Key key = Key.key("vystorm_core", "pack_http");

    PaperPackListener(int port, Function<String, byte[]> lookup, Consumer<String> failed) throws ReflectiveOperationException {
        Class<?> holder = Class.forName("io.papermc.paper.network.ChannelInitializeListenerHolder");
        Class<?> listener = Class.forName("io.papermc.paper.network.ChannelInitializeListener");
        listener.getMethod("afterInitChannel", Channel.class);
        remove = holder.getMethod("removeListener", Key.class);
        Object callback = Proxy.newProxyInstance(listener.getClassLoader(), new Class<?>[]{listener}, (proxy, method, args) -> {
            if (method.getDeclaringClass() == Object.class) {
                return switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> "Vystorm pack HTTP listener";
                };
            }
            if (active.get()) {
                try {
                    Channel channel = (Channel) args[0];
                    if (channel.localAddress() instanceof InetSocketAddress local && local.getPort() == port)
                        channel.pipeline().addFirst("vystorm_pack_http", new PackHttpSniffer(
                                path -> active.get() ? lookup.apply(path) : null));
                } catch (RuntimeException | LinkageError failure) {
                    if (active.getAndSet(false)) failed.accept(failure.toString());
                }
            }
            return null;
        });
        holder.getMethod("addListener", Key.class, listener).invoke(null, key, callback);
    }

    @Override public void close() {
        active.set(false);
        try { remove.invoke(null, key); }
        catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            java.util.logging.Logger.getLogger("vystorm_core").warning("[ResourcePacks] Could not unregister Paper listener: " + failure);
        }
    }
}
