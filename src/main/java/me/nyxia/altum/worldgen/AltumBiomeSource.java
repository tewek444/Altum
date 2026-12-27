package me.nyxia.altum.worldgen;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Biomes chosen by {@link TerrainEngine}. The engine's choice reaches this source through the climate sampler's
 * "weirdness" slot, which Altum's router fills with the biome index (see {@link AltumDensity.Output#BIOME}).
 * The list order equals {@link BiomeCatalog#ENTRIES}.
 */
public final class AltumBiomeSource extends BiomeSource {
    /**
     * The list is rebuilt from the biome registry in {@link BiomeCatalog} order on every load and not stored: a world
     * created by an older version keeps its stored list (without biomes added since), and new indices would fall back
     * to the first biome. A stored {@code biomes} field of older saves is ignored.
     */
    public static final MapCodec<AltumBiomeSource> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
            net.minecraft.resources.RegistryOps.retrieveGetter(net.minecraft.core.registries.Registries.BIOME)
    ).apply(i, AltumBiomeSource::fromRegistry));

    static AltumBiomeSource fromRegistry(net.minecraft.core.HolderGetter<Biome> registry) {
        var list = new java.util.ArrayList<Holder<Biome>>();
        for (var entry : BiomeCatalog.ENTRIES) list.add(registry.getOrThrow(RuntimeWorldgen.biomeKey(entry.path())));
        return new AltumBiomeSource(list);
    }

    private final List<Holder<Biome>> biomes;
    /** Biome path (e.g. "plains") to list index, for continuing biomes of old chunks (see {@link LegacyBiomes}). */
    private volatile java.util.Map<String, Integer> byPath;

    public AltumBiomeSource(List<Holder<Biome>> biomes) {
        this.biomes = List.copyOf(biomes);
    }

    @Override
    protected MapCodec<? extends BiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return biomes.stream().distinct();
    }

    @Override
    public Holder<Biome> getNoiseBiome(int x, int y, int z, Climate.Sampler sampler) {
        int old = LegacyBiomes.at(x << 2, z << 2, this::indexOf);
        if (old >= 0) return biomes.get(old);
        double value = sampler.weirdness().compute(new DensityFunction.SinglePointContext(x << 2, y << 2, z << 2));
        return biome((int) Math.round(value));
    }

    private Holder<Biome> biome(int index) {
        if (index < 0 || index >= biomes.size()) index = 0;
        return biomes.get(index);
    }

    /** Index of an old chunk's biome in this source: vanilla ids map to their Altum copies; unknown ones give -1. */
    private int indexOf(String id) {
        var map = byPath;
        if (map == null) {
            var built = new java.util.HashMap<String, Integer>();
            for (int i = 0; i < biomes.size(); i++) {
                int index = i;
                biomes.get(i).unwrapKey().ifPresent(k -> built.putIfAbsent(k.location().getPath(), index));
            }
            byPath = map = built;
        }
        int colon = id.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : id.substring(0, colon);
        if (!namespace.equals("minecraft") && !namespace.equals("altum")) return -1;
        return map.getOrDefault(id.substring(colon + 1), -1);
    }

    /**
     * For the unblended Altum router, all biome samples at one quart X/Z share a terrain
     * column. Evaluate each Y against that column, including cave and tunnel overrides.
     * Each section owns its own container so later biome edits are isolated.
     */
    public void fill(ChunkAccess chunk, TerrainEngine engine, Registry<Biome> registry) {
        int baseX = chunk.getPos().getMinBlockX();
        int baseZ = chunk.getPos().getMinBlockZ();
        var columns = new TerrainEngine.Column[16];
        var old = new int[16];
        double highest = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 16; i++) {
            int x = baseX + (i & 3) * 4;
            int z = baseZ + (i >> 2) * 4;
            old[i] = LegacyBiomes.at(x, z, this::indexOf);
            if (old[i] < 0) {
                var column = columns[i] = engine.column(x, z);
                highest = Math.max(highest, Math.max(column.height, column.lavaCeiling + 8));
            }
        }
        var ids = registry.asHolderIdMap();
        var height = chunk.getHeightAccessorForGeneration();
        // The cave, tunnel and lava tests in biomeAt are all false above this bound.
        // Generate the first such section once. Each copy needs independent storage
        // and a palette whose resize callback belongs to the new container.
        PalettedContainer<Holder<Biome>> sky = null;
        List<Holder<Biome>> palette = null;
        for (int sy = height.getMinSection(); sy < height.getMaxSection(); sy++) {
            var section = chunk.getSection(chunk.getSectionIndexFromSectionY(sy));
            if (sky != null) {
                section.biomes = palette == null ? sky.recreate()
                        : new PalettedContainer<>(ids, PalettedContainer.Strategy.SECTION_BIOMES,
                                sky.data.configuration(), sky.data.storage().copy(), palette);
                continue;
            }
            int first = old[0] >= 0 ? old[0] : engine.biomeAt(columns[0], sy << 4);
            var data = new PalettedContainer<>(ids, biome(first), PalettedContainer.Strategy.SECTION_BIOMES);
            for (int i = 0; i < 16; i++) {
                for (int dy = 0; dy < 4; dy++) {
                    int id = old[i] >= 0 ? old[i] : engine.biomeAt(columns[i], (sy << 4) + (dy << 2));
                    if (id != first) data.getAndSetUnchecked(i & 3, dy, i >> 2, biome(id));
                }
            }
            section.biomes = data;
            if ((sy << 4) > highest && data.data.palette().getSize() <= 8) {
                sky = data;
                int count = data.data.palette().getSize();
                if (count > 1) {
                    palette = new java.util.ArrayList<>(count);
                    for (int i = 0; i < count; i++) palette.add(data.data.palette().valueFor(i));
                }
            }
        }
    }

    @Override
    public void addDebugInfo(List<String> info, net.minecraft.core.BlockPos pos, Climate.Sampler sampler) {
        info.add("Altum biome index: " + Math.round(sampler.weirdness().compute(
                new DensityFunction.SinglePointContext(pos.getX(), pos.getY(), pos.getZ()))));
    }
}
