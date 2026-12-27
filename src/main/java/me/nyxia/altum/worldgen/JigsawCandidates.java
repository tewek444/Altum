package me.nyxia.altum.worldgen;

import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import me.nyxia.altum.mixin.SinglePoolElementAccessor;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JigsawBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate.StructureBlockInfo;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;

/**
 * Candidate templates are always inspected at the origin. Selection of the palette is
 * seeded by that position. Cache the rotated connector lists for a single placer, before
 * shuffling. The placement RNG and the final joint/space tests are still vanilla's.
 */
public final class JigsawCandidates {
    private final IdentityHashMap<StructurePoolElement, Candidate[]> cache = new IdentityHashMap<>();
    private StructureBlockInfo lastParent;
    private String target;
    private Direction facing;

    public List<StructureBlockInfo> connectors(StructurePoolElement element, StructureTemplateManager manager,
                                                Rotation rotation, RandomSource random, StructureBlockInfo parent) {
        Candidate[] variants = cache.computeIfAbsent(element, key -> new Candidate[4]);
        Candidate candidate = variants[rotation.ordinal()];
        if (candidate == null) {
            var template = ((SinglePoolElementAccessor) element).altum$template(manager);
            var info = template.filterBlocks(BlockPos.ZERO, new StructurePlaceSettings().setRotation(rotation), Blocks.JIGSAW, true);
            candidate = new Candidate(info);
            variants[rotation.ordinal()] = candidate;
        }
        if (lastParent != parent) {
            lastParent = parent;
            target = parent.nbt().getString("target");
            facing = JigsawBlock.getFrontFacing(parent.state()).getOpposite();
        }
        return candidate.order(random, target, facing);
    }

    private record Connector(StructureBlockInfo info, int priority, String name, Direction direction) {
        Connector(StructureBlockInfo info) {
            this(info, info.nbt() == null ? 0 : info.nbt().getInt("selection_priority"),
                    info.nbt() == null ? null : info.nbt().getString("name"), JigsawBlock.getFrontFacing(info.state()));
        }
    }

    private static final class Candidate {
        private static final Comparator<Connector> ORDER = Comparator.comparingInt(Connector::priority).reversed();
        private final Connector[] ports;
        private final boolean sorted;

        Candidate(List<StructureBlockInfo> blocks) {
            ports = new Connector[blocks.size()];
            boolean tied = true;
            for (int i = 0; i < ports.length; i++) {
                ports[i] = new Connector(blocks.get(i));
                if (ports[i].priority != ports[0].priority) tied = false;
            }
            sorted = tied;
        }

        List<StructureBlockInfo> order(RandomSource random, String target, Direction facing) {
            boolean possible = false;
            for (var port : ports) {
                if (port.direction == facing && (port.name == null || port.name.equals(target))) {
                    possible = true;
                    break;
                }
            }
            // Draw the same permutation even when no connector can possibly attach. Expansion
            // of the box is only used for an accepted candidate, so these lists can be empty.
            var shuffled = ObjectArrayList.wrap(ports.clone());
            Util.shuffle(shuffled, random);
            if (!possible) return List.of();
            if (!sorted) shuffled.sort(ORDER);
            var result = new ObjectArrayList<StructureBlockInfo>(ports.length);
            for (int i = 0; i < ports.length; i++) result.add(shuffled.get(i).info);
            return result;
        }
    }
}
