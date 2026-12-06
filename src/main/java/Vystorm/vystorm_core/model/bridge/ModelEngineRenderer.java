package Vystorm.vystorm_core.model.bridge;

import Vystorm.vystorm_core.model.ModelInstance;
import Vystorm.vystorm_core.model.ModelLibrary;
import Vystorm.vystorm_core.model.ModelRenderer;
import Vystorm.vystorm_core.model.PlayOptions;
import java.util.function.BiConsumer;

/**
 * Shows Core's models through ModelEngine 4 ({@code com.ticxo.modelengine.api.ModelEngineAPI}), by reflection. The
 * {@code .bbmodel} goes to {@code plugins/ModelEngine/blueprints/vystorm/}, then {@code meg reload}. Untested against
 * a real ModelEngine (paid plugin); any mismatch falls back to Core's own renderer with one warning.
 *
 * @since 0.75.0
 */
public final class ModelEngineRenderer extends BridgeRenderer {
    private static final String API = "com.ticxo.modelengine.api.ModelEngineAPI";

    public ModelEngineRenderer(ModelRenderer own, ModelLibrary library, BiConsumer<String, Throwable> log) { super(own, library, log); }

    @Override protected String plugin() { return "ModelEngine"; }

    @Override protected String folder() { return "blueprints/vystorm"; }

    @Override protected String reloadCommand() { return "meg reload"; }

    @Override protected Bridged create(ModelInstance instance, String bridgeId) throws ReflectiveOperationException {
        Class<?> api = Class.forName(API);
        Object modeled = unwrap(call(api, "createModeledEntity", instance.hitbox()));
        Object active = unwrap(call(api, "createActiveModel", bridgeId));
        call(modeled, "addModel", active, true);
        try { call(modeled, "setBaseEntityVisible", !instance.options().hideHitbox()); }
        catch (NoSuchMethodException older) { /* ModelEngine hides the base entity itself */ }
        return new Bridged(modeled, call(active, "getAnimationHandler"));
    }

    @Override protected void play(Bridged bridged, String animation, PlayOptions options) throws ReflectiveOperationException {
        double lerpIn = options.blendTicks() / 20.0;
        call(bridged.animator(), "playAnimation", animation, lerpIn, 0.1, (double) options.speed(), true);
    }

    @Override protected void stop(Bridged bridged, String animation) throws ReflectiveOperationException {
        call(bridged.animator(), "stopAnimation", animation);
    }

    @Override protected void destroy(Bridged bridged) throws ReflectiveOperationException {
        call(bridged.handle(), "destroy");
    }
}
