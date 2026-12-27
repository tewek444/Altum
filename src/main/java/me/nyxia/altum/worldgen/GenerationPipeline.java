package me.nyxia.altum.worldgen;

import java.util.concurrent.CompletableFuture;
import net.minecraft.server.level.ChunkResult;
import net.minecraft.server.level.GeneratingChunkMap;
import net.minecraft.server.level.GenerationChunkHolder;
import net.minecraft.util.StaticCache2D;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkPyramid;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.chunk.status.ChunkStep;
import org.jetbrains.annotations.Nullable;

/**
 * Vanilla normally waits for every chunk in a layer before requesting the next.
 * A few consecutive steps use the same neighbourhood. For those, one chunk can
 * safely request its next step as soon as its own parent completes.
 */
public interface GenerationPipeline {
    interface Source {
        boolean altum$parallelSteps();
    }

    CompletableFuture<ChunkResult<ChunkAccess>> altum$follow(CompletableFuture<ChunkResult<ChunkAccess>> parent,
            ChunkStep next, GeneratingChunkMap map, StaticCache2D<GenerationChunkHolder> cache);

    @Nullable
    static ChunkStep next(ChunkStatus target, ChunkStatus status) {
        ChunkStatus successor;
        if (status == ChunkStatus.EMPTY) successor = ChunkStatus.STRUCTURE_STARTS;
        else if (status == ChunkStatus.STRUCTURE_REFERENCES) successor = ChunkStatus.BIOMES;
        else if (status == ChunkStatus.NOISE) successor = ChunkStatus.SURFACE;
        else if (status == ChunkStatus.SURFACE) successor = ChunkStatus.CARVERS;
        else if (status == ChunkStatus.FEATURES) successor = ChunkStatus.INITIALIZE_LIGHT;
        else return null;
        if (target.isBefore(successor) || successor.getParent() != status) return null;
        var pyramid = ChunkPyramid.GENERATION_PYRAMID;
        var goal = pyramid.getStepTo(target);
        // Never pull an extra ring of chunks to a higher generation status.
        if (goal.getAccumulatedRadiusOf(status) != goal.getAccumulatedRadiusOf(successor)) return null;
        var available = pyramid.getStepTo(status).directDependencies();
        var next = pyramid.getStepTo(successor);
        var required = next.directDependencies();
        // Distance zero is the parent itself. Check all other radii against the actual pyramid.
        for (int i = 1; i < required.size(); i++) {
            if (i >= available.size() || required.get(i).isAfter(available.get(i))) return null;
        }
        return next;
    }
}
