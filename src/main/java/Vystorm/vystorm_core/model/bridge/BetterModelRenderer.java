package Vystorm.vystorm_core.model.bridge;

import Vystorm.vystorm_core.model.ModelInstance;
import Vystorm.vystorm_core.model.ModelLibrary;
import Vystorm.vystorm_core.model.ModelRenderer;
import Vystorm.vystorm_core.model.PlayOptions;
import java.util.function.BiConsumer;

/**
 * Shows Core's models through BetterModel ({@code kr.toxicity.model.api.BetterModel}), by reflection. The
 * {@code .bbmodel} goes to {@code plugins/BetterModel/models/vystorm/}, then {@code bettermodel reload}. Untested
 * against a real BetterModel; any mismatch falls back to Core's own renderer with one warning.
 *
 * @since 0.75.0
 */
public final class BetterModelRenderer extends BridgeRenderer {
    private static final String API = "kr.toxicity.model.api.BetterModel";

    public BetterModelRenderer(ModelRenderer own, ModelLibrary library, BiConsumer<String, Throwable> log) { super(own, library, log); }

    @Override protected String plugin() { return "BetterModel"; }

    @Override protected String folder() { return "models/vystorm"; }

    @Override protected String reloadCommand() { return "bettermodel reload"; }

    @Override protected Bridged create(ModelInstance instance, String bridgeId) throws ReflectiveOperationException {
        Class<?> api = Class.forName(API);
        Object renderer = unwrap(call(api, "model", bridgeId));
        Object tracker;
        try { tracker = unwrap(call(renderer, "getOrCreate", instance.hitbox())); }
        catch (NoSuchMethodException older) { tracker = unwrap(call(renderer, "create", instance.hitbox())); }
        return new Bridged(tracker, tracker);
    }

    @Override protected void play(Bridged bridged, String animation, PlayOptions options) throws ReflectiveOperationException {
        call(bridged.animator(), "animate", animation);
    }

    @Override protected void stop(Bridged bridged, String animation) throws ReflectiveOperationException {
        call(bridged.animator(), "stopAnimation", animation);
    }

    @Override protected void destroy(Bridged bridged) throws ReflectiveOperationException {
        call(bridged.handle(), "close");
    }
}
