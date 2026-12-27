package me.nyxia.altum.worldgen;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Function;
import net.minecraft.core.BlockPos;
import me.nyxia.altum.worldgen.deferred.DeferredDepth;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import javax.annotation.Nullable;
import me.nyxia.altum.config.AltumPerformance;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.SurfaceRules;
import net.minecraft.world.level.levelgen.SurfaceRules.RuleSource;

/** Removes unreachable biome branches before the surface rules are evaluated for each stone block. */
public final class SurfaceFilter {
    private SurfaceFilter() {}

    public record Selection(RuleSource rules, boolean surfaceOnly, Function<BlockPos, Holder<Biome>> biomes) {}

    @Nullable
    public static Selection select(RuleSource rules, BiomeManager manager, ChunkAccess chunk, WorldGenerationContext world) {
        if (!(manager.noiseBiomeSource instanceof WorldGenRegion region)
                || !(region.getLevel().getChunkSource().getGenerator() instanceof AltumChunkGenerator)
                || !AltumPerformance.fastGeneration() || !chunk.getPos().equals(region.getCenter())
                || me.nyxia.altum.voxy.LodContext.active()
                || DeferredDepth.DEEP_PASS.get()) return null;
        // The fuzzy biome lookup can select any of the eight surrounding quart samples,
        // including a neighbour across a chunk boundary. Use the actual section palettes
        // (including legacy biomes), never an estimate from the centre of the chunk.
        Set<ResourceKey<Biome>> possible = new HashSet<>();
        Holder<Biome> last = null;
        var neighbours = new ChunkAccess[9];
        int min = chunk.getMinSection();
        @SuppressWarnings("unchecked")
        var uniform = (Holder<Biome>[]) new Holder<?>[chunk.getSectionsCount()];
        var center = chunk.getPos();
        for (int x = center.x - 1; x <= center.x + 1; x++) {
            for (int z = center.z - 1; z <= center.z + 1; z++) {
                if (!region.hasChunk(x, z)) return null;
                var neighbour = region.getChunk(x, z, ChunkStatus.BIOMES);
                int slot = (x - center.x + 1) + 3 * (z - center.z + 1);
                neighbours[slot] = neighbour;
                if (neighbour.getMinSection() != min || neighbour.getSectionsCount() != uniform.length) return null;
                for (int sy = 0; sy < uniform.length; sy++) {
                    var section = neighbour.getSection(sy);
                    if (!(section.getBiomes() instanceof PalettedContainer<Holder<Biome>> data)) return null;
                    // Including unused entries can only retain more rules. Avoid building
                    // a set of 64 storage indices for each of the 9 * 131 sections.
                    var palette = data.data.palette();
                    if (palette.getSize() > 64) return null;
                    var only = palette.getSize() == 1 ? palette.valueFor(0) : null;
                    if (slot == 0) uniform[sy] = only;
                    else if (uniform[sy] != only) uniform[sy] = null;
                    for (int i = 0; i < palette.getSize(); i++) {
                        var biome = palette.valueFor(i);
                        if (biome != last) {
                            biome.unwrapKey().ifPresent(possible::add);
                            last = biome;
                        }
                    }
                }
            }
        }
        RuleSource filtered = prune(rules, possible);
        if (filtered == null) return null;
        int bottom = DeferredDepth.placeholderTop(chunk);
        boolean band = bottom > chunk.getMinBuildHeight() && bottom < chunk.getMaxBuildHeight()
                && SurfaceBand.supported(filtered, bottom, world);
        if (band) {
            for (var key : possible) {
                switch (key.location().getPath()) {
                    case "eroded_badlands", "frozen_ocean", "deep_frozen_ocean" -> band = false;
                }
            }
        }
        // Reuse the already validated 3 x 3 neighbourhood for the fuzzy lookup.
        // BiomeManager retains the exact world zoom seed and its eight-way choice.
        var local = band ? manager.withDifferentSource((x, y, z) -> {
            int dx = (x >> 2) - center.x + 1;
            int dz = (z >> 2) - center.z + 1;
            if (dx < 0 || dx >= 3 || dz < 0 || dz >= 3) return region.getNoiseBiome(x, y, z);
            return neighbours[dx + 3 * dz].getNoiseBiome(x, y, z);
        }) : manager;
        return new Selection(filtered, band, pos -> {
            // The possible quart Y values are floor((y - 2)/4) and its successor.
            // If all eight candidates are identical, the fuzzy tie-break cannot matter.
            int low = ((pos.getY() - 2) >> 4) - min;
            int high = ((pos.getY() + 2) >> 4) - min;
            if (low >= 0 && high < uniform.length && uniform[low] != null && uniform[low] == uniform[high]) {
                return uniform[low];
            }
            return local.getBiome(pos);
        });
    }

    /** Preserve rule order, arbitrary modded rules and non-biome predicates exactly. */
    @Nullable
    private static RuleSource prune(RuleSource source, Set<ResourceKey<Biome>> possible) {
        if (source instanceof SurfaceRules.TestRuleSource test) {
            if (test.ifTrue() instanceof SurfaceRules.BiomeConditionSource biome
                    && java.util.Collections.disjoint(possible, biome.biomes)) return null;
            var inner = prune(test.thenRun(), possible);
            if (inner == null) return null;
            return inner == test.thenRun() ? source : SurfaceRules.ifTrue(test.ifTrue(), inner);
        }
        if (source instanceof SurfaceRules.SequenceRuleSource sequence) {
            var kept = new ArrayList<RuleSource>(sequence.sequence().size());
            boolean changed = false;
            for (var rule : sequence.sequence()) {
                var filtered = prune(rule, possible);
                if (filtered != null) kept.add(filtered);
                if (filtered != rule) changed = true;
            }
            if (!changed) return source;
            return switch (kept.size()) {
                case 0 -> null;
                case 1 -> kept.getFirst();
                default -> SurfaceRules.sequence(kept.toArray(RuleSource[]::new));
            };
        }
        return source;
    }
}
