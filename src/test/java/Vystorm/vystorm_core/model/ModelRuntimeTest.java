package Vystorm.vystorm_core.model;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.item.look.Looks;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.entity.LivingEntity;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class ModelRuntimeTest {
    /** Two bones; "wave" moves only the arm, "death" lasts one second. */
    static BakedModel model() {
        String json = "{\"outliner\":[{\"name\":\"body\",\"uuid\":\"b\",\"origin\":[0,0,0],\"children\":[{\"name\":\"arm\",\"uuid\":\"a\",\"origin\":[8,16,0],\"children\":[]}]}],"
                + "\"animations\":["
                + "{\"name\":\"wave\",\"loop\":\"loop\",\"length\":1,\"animators\":{\"a\":{\"name\":\"arm\",\"type\":\"bone\",\"keyframes\":["
                + "{\"channel\":\"rotation\",\"time\":0,\"data_points\":[{\"x\":0,\"y\":0,\"z\":0}]},{\"channel\":\"rotation\",\"time\":1,\"data_points\":[{\"x\":90,\"y\":0,\"z\":0}]}]}}},"
                + "{\"name\":\"idle\",\"loop\":\"loop\",\"length\":1,\"animators\":{}},"
                + "{\"name\":\"walk\",\"loop\":\"loop\",\"length\":1,\"animators\":{}},"
                + "{\"name\":\"death\",\"loop\":\"once\",\"length\":1,\"animators\":{}}]}";
        return ModelBaker.bake(BbModelParser.parse("t:m", new StringReader(json)), "t");
    }

    static class FakeHost implements ModelRuntime.Host {
        double speed, nearest = 5, view = 128;
        boolean valid = true;
        @Override public float bodyYaw(LivingEntity e) { return 0; }
        @Override public double horizontalSpeed(LivingEntity e) { return speed; }
        @Override public double nearestViewer(LivingEntity e) { return nearest; }
        @Override public double viewDistance(LivingEntity e) { return view; }
        @Override public boolean valid(LivingEntity e) { return valid; }
    }

    final ModelRenderer renderer = mock(ModelRenderer.class, CALLS_REAL_METHODS);
    final FakeHost host = new FakeHost();
    final ModelRuntime runtime = new ModelRuntime(renderer, host);

    ModelInstance add(ModelOptions options) {
        LivingEntity hitbox = mock(LivingEntity.class);
        when(hitbox.getUniqueId()).thenReturn(UUID.randomUUID());
        ModelInstance instance = new ModelInstance(model(), hitbox, options, runtime);
        runtime.add(instance);
        return instance;
    }

    @SuppressWarnings("unchecked")
    static ArgumentCaptor<Map<String, BonePose>> poses() { return ArgumentCaptor.forClass(Map.class); }

    @Test void givenDistances_whenIntervalAsked_thenLod() {
        assertEquals(2, ModelRuntime.interval(10, 128));
        assertEquals(2, ModelRuntime.interval(24, 128));
        assertEquals(6, ModelRuntime.interval(40, 128));
        assertEquals(0, ModelRuntime.interval(130, 128), "beyond the view distance nothing is sent");
        assertEquals(0, ModelRuntime.interval(Double.MAX_VALUE, 128), "no viewer");
    }

    @Test void givenOneBoneMoving_whenTicked_thenOnlyThatBoneSentWithInterpolationThree() {
        ModelInstance instance = add(new ModelOptions(true, false, 1f));
        verify(renderer).spawn(instance);
        runtime.tick();
        runtime.tick();
        ArgumentCaptor<Map<String, BonePose>> first = poses();
        verify(renderer).update(same(instance), first.capture(), eq(3));
        assertEquals(2, first.getValue().size(), "the first update sends every bone");
        clearInvocations(renderer);
        instance.play("wave", PlayOptions.DEFAULTS);
        runtime.tick();
        runtime.tick();
        runtime.tick();
        runtime.tick();
        ArgumentCaptor<Map<String, BonePose>> next = poses();
        verify(renderer, atLeastOnce()).update(same(instance), next.capture(), eq(3));
        for (Map<String, BonePose> sent : next.getAllValues()) assertEquals(List.of("arm"), List.copyOf(sent.keySet()));
    }

    @Test void givenFarViewer_whenTicked_thenUpdatedEverySixTicks() {
        host.nearest = 40;
        ModelInstance instance = add(new ModelOptions(true, false, 1f));
        instance.play("wave", PlayOptions.DEFAULTS);
        for (int i = 0; i < 12; i++) runtime.tick();
        verify(renderer, times(2)).update(same(instance), anyMap(), eq(6));
    }

    @Test void givenSpeed_whenTicked_thenWalkOrIdle() {
        ModelInstance instance = add(ModelOptions.DEFAULTS);
        host.speed = 0.05;
        runtime.tick();
        assertTrue(instance.playing("walk"));
        assertFalse(instance.playing("idle"));
        host.speed = 0.0;
        runtime.tick();
        assertTrue(instance.playing("idle"));
        assertFalse(instance.playing("walk"));
    }

    @Test void givenDeathAnimation_whenHitboxDies_thenPlaysThenRemoves() {
        ModelInstance instance = add(ModelOptions.DEFAULTS);
        runtime.death(instance);
        assertTrue(instance.playing("death"));
        host.valid = false;
        for (int i = 0; i < 19; i++) runtime.tick();
        verify(renderer, never()).remove(instance);
        runtime.tick();
        verify(renderer).remove(instance);
        assertFalse(runtime.instances().contains(instance));
    }

    @Test void givenInvalidHitbox_whenTicked_thenRemovedAtOnce() {
        ModelInstance instance = add(ModelOptions.DEFAULTS);
        host.valid = false;
        runtime.tick();
        verify(renderer).remove(instance);
    }

    @Test void givenFrameCallback_whenAnimationPassesTick_thenCalledOnce() {
        ModelInstance instance = add(new ModelOptions(true, false, 1f));
        List<Integer> calls = new ArrayList<>();
        instance.onFrame("wave", 5, () -> calls.add(1));
        instance.play("wave", PlayOptions.DEFAULTS);
        for (int i = 0; i < 10; i++) runtime.tick();
        assertEquals(1, calls.size());
        assertFalse(instance.play("no_such_animation", PlayOptions.DEFAULTS));
    }

    @Test void givenHiddenBone_whenVisibilityChanged_thenRendererTold() {
        ModelInstance instance = add(ModelOptions.DEFAULTS);
        instance.bone("arm").visible(false);
        verify(renderer).boneVisible(instance, "arm", false);
        assertFalse(instance.bone("arm").visible());
    }

    @Test void givenServerBefore1214_whenModelRuns_thenRendererNeverCalledButCallbacksFire() {
        ModelRuntime old = new ModelRuntime(renderer, host, Looks.Mode.forVersion("1.20.6"));
        assertFalse(old.showsModels());
        LivingEntity hitbox = mock(LivingEntity.class);
        when(hitbox.getUniqueId()).thenReturn(UUID.randomUUID());
        ModelInstance instance = new ModelInstance(model(), hitbox, ModelOptions.DEFAULTS, old);
        old.add(instance);
        List<Integer> calls = new ArrayList<>();
        instance.onFrame("wave", 5, () -> calls.add(1));
        instance.play("wave", PlayOptions.DEFAULTS);
        instance.bone("arm").visible(false);
        old.hurt(instance);
        for (int i = 0; i < 10; i++) old.tick();
        assertEquals(1, calls.size(), "hit frames keep their timing for plugin fight logic");
        assertTrue(instance.playing("idle"), "automatic states still run");
        old.renderer(mock(ModelRenderer.class));
        old.remove(instance);
        verifyNoInteractions(renderer);
        assertTrue(new ModelRuntime(renderer, host, Looks.Mode.forVersion("1.21.4")).showsModels());
    }
}
