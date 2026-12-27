package me.nyxia.altum.worldgen.deferred;

import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions.Mapped;
import net.minecraft.world.level.levelgen.DensityFunctions.RangeChoice;
import net.minecraft.world.level.levelgen.DensityFunctions.TwoArgumentSimpleFunction;
import net.minecraft.world.level.levelgen.NoiseChunk.NoiseInterpolator;

import static net.minecraft.world.level.levelgen.DensityFunctions.TwoArgumentSimpleFunction.Type.*;

/** The interpolation part of TerrainRouter, after NoiseChunk has sampled all eight corners. */
record FastCell(NoiseInterpolator terrain, NoiseInterpolator toggle, NoiseInterpolator thickness,
                NoiseInterpolator ridgeA, NoiseInterpolator ridgeB) {
    static FastCell recognize(DensityFunction surface, DensityFunction noodles) {
        if (surface instanceof Mapped mapped && mapped.type() == Mapped.Type.SQUEEZE
                && mapped.input() instanceof TwoArgumentSimpleFunction scaled && scaled.type() == MUL
                && constant(scaled.argument1(), 0.64) && scaled.argument2() instanceof NoiseInterpolator terrain
                && noodles instanceof RangeChoice choice && choice.input() instanceof NoiseInterpolator toggle
                && choice.minInclusive() == -1000000 && choice.maxExclusive() == 0 && constant(choice.whenInRange(), 64)
                && choice.whenOutOfRange() instanceof TwoArgumentSimpleFunction sum && sum.type() == ADD
                && sum.argument1() instanceof NoiseInterpolator thickness
                && sum.argument2() instanceof TwoArgumentSimpleFunction mul && mul.type() == MUL
                && constant(mul.argument1(), 1.5)
                && mul.argument2() instanceof TwoArgumentSimpleFunction max && max.type() == MAX
                && max.argument1() instanceof Mapped a && a.type() == Mapped.Type.ABS
                && max.argument2() instanceof Mapped b && b.type() == Mapped.Type.ABS
                && a.input() instanceof NoiseInterpolator ridgeA && b.input() instanceof NoiseInterpolator ridgeB)
            return new FastCell(terrain, toggle, thickness, ridgeA, ridgeB);
        return null;
    }

    private static boolean constant(DensityFunction function, double value) {
        return function.minValue() == value && function.maxValue() == value;
    }

    // Same evaluation order as Mth.lerp3 (X, then Y, then Z). Reuse the X and Y results within a row.
    static void interpolate(NoiseInterpolator n, double[] target) {
        for (int x = 0; x < 4; x++) {
            double fx = x * 0.25;
            double a = Mth.lerp(fx, n.noise000, n.noise100);
            double b = Mth.lerp(fx, n.noise010, n.noise110);
            double c = Mth.lerp(fx, n.noise001, n.noise101);
            double d = Mth.lerp(fx, n.noise011, n.noise111);
            for (int y = 7, index = x << 2; y >= 0; y--, index += 16) {
                double v0 = Mth.lerp(y * 0.125, a, b);
                double v1 = Mth.lerp(y * 0.125, c, d);
                target[index] = v0;
                target[index + 1] = Mth.lerp(0.25, v0, v1);
                target[index + 2] = Mth.lerp(0.5, v0, v1);
                target[index + 3] = Mth.lerp(0.75, v0, v1);
            }
        }
    }

    /** Strictly negative, including a margin for floating-point interpolation. */
    static boolean negative(NoiseInterpolator n) {
        return n.noise000 < -1e-10 && n.noise001 < -1e-10 && n.noise010 < -1e-10 && n.noise011 < -1e-10
                && n.noise100 < -1e-10 && n.noise101 < -1e-10 && n.noise110 < -1e-10 && n.noise111 < -1e-10;
    }

    private static double minimum(NoiseInterpolator n) {
        return Math.min(Math.min(Math.min(n.noise000, n.noise001), Math.min(n.noise010, n.noise011)),
                Math.min(Math.min(n.noise100, n.noise101), Math.min(n.noise110, n.noise111)));
    }

    private static boolean outside(NoiseInterpolator n, double threshold) {
        return minimum(n) > threshold
                || (n.noise000 < -threshold && n.noise001 < -threshold && n.noise010 < -threshold && n.noise011 < -threshold
                && n.noise100 < -threshold && n.noise101 < -threshold && n.noise110 < -threshold && n.noise111 < -threshold);
    }

    /** If one entire ridge stays outside the cut, the maximum of the two also stays outside. */
    boolean solid(boolean enabled) {
        if (minimum(terrain) <= 1e-10) return false;
        if (!enabled) return true;
        double edge = Math.max(0, -minimum(thickness) / 1.5) + 1e-10;
        return outside(ridgeA, edge) || outside(ridgeB, edge);
    }

    static double value(NoiseInterpolator n, int index) {
        return Mth.lerp3(((index >> 2) & 3) * 0.25, (7 - (index >> 4)) * 0.125, (index & 3) * 0.25,
                n.noise000, n.noise100, n.noise010, n.noise110, n.noise001, n.noise101, n.noise011, n.noise111);
    }

    double carve(int index, double density) {
        double enabled = value(toggle, index);
        if (enabled >= -1000000 && enabled < 0) return density;
        double width = value(thickness, index);
        double a = Math.abs(value(ridgeA, index));
        // The larger of the two ridges is used. Even the smaller bound may be enough.
        if (width + 1.5 * a >= density) return density;
        return Math.min(density, width + 1.5 * Math.max(a, Math.abs(value(ridgeB, index))));
    }
}
