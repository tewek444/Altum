package me.nyxia.altum.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import java.util.ArrayList;
import java.util.List;
import me.nyxia.altum.worldgen.RuntimeWorldgen;
import me.nyxia.altum.worldgen.noise.Hash;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.FogRenderer;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.FogType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.ViewportEvent;

/** Haze fades with height above the actual water, including custom sea levels. */
final class AtchafalayaFog {
    private record Pool(int x, int z, float phase) {}
    private static final List<Pool> ripples = new ArrayList<>();
    private static final List<Pool> pools = new ArrayList<>();
    private static float strength;
    private static int waterY, ticks;

    static void register(IEventBus bus) {
        bus.addListener(AtchafalayaFog::tick);
        bus.addListener(AtchafalayaFog::fog);
        bus.addListener(AtchafalayaFog::color);
        bus.addListener(AtchafalayaFog::mist);
    }

    private static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) {
            strength = 0;
            pools.clear();
            ripples.clear();
            return;
        }
        var camera = mc.gameRenderer.getMainCamera();
        float target = 0;
        var pos = camera.getBlockPosition();
        if (camera.isInitialized() && mc.level.getBiome(pos).is(RuntimeWorldgen.biomeKey("willow_swamp"))) {
            if (ticks++ % 10 == 0) sample(mc.level, pos);
            if (!pools.isEmpty()) {
                double above = camera.getPosition().y - waterY;
                target = Mth.clamp((float) (1 - Math.abs(above - 2) / 35), 0, 1);
            }
        } else {
            ticks = 0;
        }
        strength += (target - strength) * 0.09f;
    }

    // Sample loaded chunks only. Vanilla ClientLevel.getSeaLevel() is fixed at 63.
    private static void sample(ClientLevel level, BlockPos center) {
        pools.clear();
        ripples.clear();
        int nearest = Integer.MAX_VALUE;
        for (int x = (center.getX() & ~7) - 72; x <= center.getX() + 72; x += 8) {
            for (int z = (center.getZ() & ~7) - 72; z <= center.getZ() + 72; z += 8) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15);
                if (!chunk.getBlockState(new BlockPos(x, y, z)).is(Blocks.WATER)) continue;
                int dx = x - center.getX(), dz = z - center.getZ();
                if (dx * dx + dz * dz < nearest) {
                    waterY = y + 1;
                    nearest = dx * dx + dz * dz;
                }
                pools.add(new Pool(x, z, (float) Hash.unit(Hash.cell(0, x, z, 79), 1) * Mth.TWO_PI));
            }
        }
        if (pools.isEmpty() || lowSun() < 0.73f) return;
        // Only sunlit source blocks can catch the low sun. Test the narrow east/west
        // strips twice a second rather than querying the world on every frame.
        int direction = Mth.sin(level.getTimeOfDay(1) * Mth.TWO_PI) < 0 ? 1 : -1;
        var pos = new BlockPos.MutableBlockPos();
        for (int i = 1; i <= 42; i++) {
            int x = center.getX() + i * direction;
            for (int z = center.getZ() - 10; z <= center.getZ() + 10; z++) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null || chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x & 15, z & 15) != waterY - 1) continue;
                var state = chunk.getBlockState(pos.set(x, waterY - 1, z));
                if (!state.is(Blocks.WATER) || !state.getFluidState().isSource()) continue;
                ripples.add(new Pool(x, z, (float) Hash.unit(Hash.cell(0, x, z, 83), 1) * Mth.TWO_PI));
            }
        }
    }

    private static boolean visible() {
        var mc = Minecraft.getInstance();
        return strength > 0.005f && mc.level != null && mc.player != null
                && mc.gameRenderer.getMainCamera().getFluidInCamera() == FogType.NONE
                && !mc.player.hasEffect(MobEffects.BLINDNESS) && !mc.player.hasEffect(MobEffects.DARKNESS);
    }

    private static float lowSun() {
        return Math.abs(Mth.sin(Minecraft.getInstance().level.getTimeOfDay(1) * Mth.TWO_PI));
    }

    private static void fog(ViewportEvent.RenderFog event) {
        if (!visible() || event.getMode() != FogRenderer.FogMode.FOG_TERRAIN) return;
        float far = event.getFarPlaneDistance();
        float near = event.getNearPlaneDistance();
        if (far < 48 || near < 0) return;
        float dawn = lowSun();
        event.setNearPlaneDistance(Mth.lerp(strength, near, Math.min(near, 12 - 9 * dawn)));
        event.setFarPlaneDistance(Mth.lerp(strength, far, Math.min(far, 176 - 48 * dawn)));
        event.setCanceled(true);
    }

    private static void color(ViewportEvent.ComputeFogColor event) {
        if (!visible()) return;
        var level = Minecraft.getInstance().level;
        float warm = strength * Mth.clamp((lowSun() - 0.72f) * 3.6f, 0, 1) * (1 - level.getRainLevel(1));
        event.setRed(Math.min(1, event.getRed() * (1 + 0.095f * warm)));
        event.setBlue(event.getBlue() * (1 - 0.085f * warm));
    }

    // Low, overlapping veils with fully transparent edges. The depth buffer hides them behind trunks.
    private static void mist(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || !visible() || pools.isEmpty()) return;
        var camera = event.getCamera();
        var eye = camera.getPosition();
        var level = Minecraft.getInstance().level;
        float time = (level.getGameTime() % 24000 + camera.getPartialTickTime()) * Mth.TWO_PI / 1200;
        float light = 0.14f + 0.86f * level.getSkyDarken(1);
        float warm = lowSun() * (1 - level.getRainLevel(1));
        float r = light * (0.78f + 0.21f * warm), g = light * 0.81f, b = light * (0.77f - 0.085f * warm);
        var mesh = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
        // AFTER_PARTICLES already has the camera rotation on the model-view stack.
        for (var pool : pools) {
            float x = (float) (pool.x - eye.x) + 2 * Mth.sin(pool.phase + time);
            float z = (float) (pool.z - eye.z) + 2 * Mth.cos(pool.phase);
            float distance = Mth.sqrt(x * x + z * z);
            if (distance < 7 || distance > 64) continue;
            float y = (float) (waterY - eye.y) + 0.28f + 0.19f * Mth.sin(pool.phase - time);
            float opacity = strength * (0.085f + 0.105f * warm) * Mth.clamp((distance - 7) / 14, 0, 1)
                    * Mth.clamp((64 - distance) / 18, 0, 1);
            float width = 8 + 3 * Mth.cos(pool.phase);
            float height = 0.66f + 0.38f * Mth.sin(pool.phase);
            float dx = z / distance * width, dz = -x / distance * width;
            for (int side = -1; side <= 1; side += 2) {
                for (int up = -1; up <= 1; up += 2) {
                    mesh.addVertex(x, y, z).setColor(r, g, b, opacity);
                    mesh.addVertex(x + side * dx, y, z + side * dz).setColor(r, g, b, 0f);
                    mesh.addVertex(x, y + up * height, z).setColor(r, g, b, 0f);
                }
            }
        }
        // The glints are world-space slivers just above the water surface. Their
        // intensity falls off across the sun path and as the camera rises.
        float sun = Mth.clamp((warm - 0.75f) * 4, 0, 1) * strength * light;
        float surface = (float) (waterY - eye.y) - 0.095f;
        if (sun > 0 && surface < 0 && surface > -12) {
            for (var pool : ripples) {
                float x = (float) (pool.x - eye.x) + 0.5f + 0.32f * Mth.cos(pool.phase);
                float z = (float) (pool.z - eye.z) + 0.5f + 0.29f * Mth.sin(pool.phase);
                float distance = Math.abs(x);
                float across = z / (0.4f + distance * 0.17f);
                float glint = Math.max(0, 1 - across * across) * Mth.clamp((42 - distance) / 15, 0, 1)
                        * Mth.clamp(1 + surface / Math.max(distance * 0.75f, 0.1f), 0, 1);
                if (glint < 0.01f) continue;
                float pulse = 0.5f + 0.5f * Mth.sin(time * 17 + pool.phase * 4);
                float alpha = sun * glint * (0.12f + 0.82f * pulse * pulse);
                float width = 0.09f + 0.29f * pulse;
                for (int side = -1; side <= 1; side += 2) {
                    mesh.addVertex(x - 0.09f, surface, z).setColor(1f, 0.89f, 0.55f, alpha);
                    mesh.addVertex(x + 0.09f, surface, z).setColor(1f, 0.86f, 0.52f, alpha);
                    mesh.addVertex(x, surface, z + side * width).setColor(1f, 0.85f, 0.46f, 0f);
                }
            }
        }
        var data = mesh.build();
        if (data == null) return;
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.depthMask(false);
        try {
            RenderSystem.setShader(GameRenderer::getPositionColorShader);
            BufferUploader.drawWithShader(data);
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }
}
