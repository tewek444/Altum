package me.nyxia.altum.worldgen;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.ZeroBitStorage;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainer;

/**
 * During surface generation and decoration, all eight possible biome samples are already in the neighbouring chunks.
 * When their sections contain just one biome, no choice of the zoom seed can affect the result.
 * Read the current palettes on every lookup, so changes to a section remain visible.
 */
public final class FeatureBiomeManager extends BiomeManager {
    @FunctionalInterface
    public interface Chunks {
        ChunkAccess get(int x, int z);
    }

    private final Chunks chunks;
    private final int originX, originZ;
    private final int minSection, maxSection;
    private final ChunkAccess[] area = new ChunkAccess[9];

    public FeatureBiomeManager(NoiseBiomeSource source, long seed, ChunkAccess center, Chunks chunks) {
        super(source, seed);
        this.chunks = chunks;
        originX = center.getPos().x - 1;
        originZ = center.getPos().z - 1;
        minSection = center.getMinSection();
        maxSection = center.getMaxSection() - 1;
        area[4] = center;
    }

    @Override public Holder<Biome> getBiome(BlockPos pos) {
        int x = pos.getX() - 2, z = pos.getZ() - 2, y = pos.getY() - 2;
        int x0 = (x >> 4) - originX, x1 = ((x + 4) >> 4) - originX;
        int z0 = (z >> 4) - originZ, z1 = ((z + 4) >> 4) - originZ;
        if (x0 < 0 || z0 < 0 || x1 > 2 || z1 > 2) return super.getBiome(pos);
        int y0 = Math.clamp(y >> 4, minSection, maxSection) - minSection;
        int y1 = Math.clamp((y + 4) >> 4, minSection, maxSection) - minSection;
        Holder<Biome> found = null;
        for (int dz = z0; dz <= z1; dz++) {
            for (int dx = x0; dx <= x1; dx++) {
                int slot = dx + dz * 3;
                ChunkAccess chunk = area[slot];
                if (chunk == null) {
                    chunk = chunks.get(originX + dx, originZ + dz);
                    if (chunk == null || chunk.getMinSection() != minSection || chunk.getMaxSection() != maxSection + 1)
                        return super.getBiome(pos);
                    area[slot] = chunk;
                }
                for (int sy = y0; sy <= y1; sy++) {
                    if (!(chunk.getSection(sy).getBiomes() instanceof PalettedContainer<Holder<Biome>> palette))
                        return super.getBiome(pos);
                    var data = palette.data;
                    if (!(data.storage() instanceof ZeroBitStorage)) return super.getBiome(pos);
                    var biome = data.palette().valueFor(0);
                    if (found != null && biome != found) return super.getBiome(pos);
                    found = biome;
                }
            }
        }
        return found;
    }
}
