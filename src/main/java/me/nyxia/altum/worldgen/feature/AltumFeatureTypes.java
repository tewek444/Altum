package me.nyxia.altum.worldgen.feature;

import java.util.function.Supplier;
import me.nyxia.altum.Altum;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.treedecorators.TreeDecoratorType;
import net.minecraft.world.level.levelgen.placement.PlacementModifierType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class AltumFeatureTypes {
    private AltumFeatureTypes() {}

    private static final DeferredRegister<Feature<?>> FEATURES = DeferredRegister.create(Registries.FEATURE, Altum.MODID);
    private static final DeferredRegister<TreeDecoratorType<?>> DECORATORS = DeferredRegister.create(Registries.TREE_DECORATOR_TYPE, Altum.MODID);
    private static final DeferredRegister<PlacementModifierType<?>> PLACEMENTS =
            DeferredRegister.create(Registries.PLACEMENT_MODIFIER_TYPE, Altum.MODID);

    public static final Supplier<CypressFeature> CYPRESS = FEATURES.register("cypress", CypressFeature::new);
    public static final Supplier<CaveDecorFeature> CAVE_DECOR = FEATURES.register("cave_decor", CaveDecorFeature::new);
    public static final Supplier<PlacementModifierType<CaveBiomePlacement>> CAVE_BIOME =
            PLACEMENTS.register("cave_biome", () -> () -> CaveBiomePlacement.CODEC);
    public static final Supplier<TreeDecoratorType<HangingDecorator>> HANGING =
            DECORATORS.register("hanging", () -> new TreeDecoratorType<>(HangingDecorator.CODEC));

    public static void register(IEventBus modBus) {
        FEATURES.register(modBus);
        DECORATORS.register(modBus);
        PLACEMENTS.register(modBus);
    }
}
