package me.nyxia.altum.worldgen.deferred;

import java.util.ArrayList;
import java.util.WeakHashMap;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import net.minecraft.world.level.levelgen.synth.SimplexNoise;

/**
 * For ordinary 3D noise in Altum's range fill, fold the final permutation into
 * the gradient table once per octave. No approximation, frequency or amplitude change.
 * Keep vanilla's separate multiplications and its X, Y, Z interpolation order.
 */
final class DensityNoise implements DensityFunction.SimpleFunction {
    // The values only contain primitive copies. Unloaded random states can release their samplers.
    private static final WeakHashMap<NormalNoise, Sampler> SAMPLERS = new WeakHashMap<>();

    private final DensityFunctions.Noise source;
    private final Sampler sampler;
    private final Column column;
    private final double horizontal, vertical;

    static DensityFunction plan(DensityFunctions.Noise input) {
        NormalNoise noise = input.noise().noise();
        if (noise == null || noise.getClass() != NormalNoise.class || noise.first.getClass() != PerlinNoise.class
                || noise.second.getClass() != PerlinNoise.class) return input;
        Sampler sampler;
        synchronized (SAMPLERS) {
            sampler = SAMPLERS.computeIfAbsent(noise, Sampler::new);
        }
        return new DensityNoise(input, sampler);
    }

    @SuppressWarnings("deprecation")
    private DensityNoise(DensityFunctions.Noise source, Sampler sampler) {
        this.source = source;
        this.sampler = sampler;
        // A RangeNoiseChunk belongs to one fill job. Keep its mutable axes here,
        // never on the immutable sampler shared by different generation threads.
        column = sampler.first.length >= 8 ? new Column(sampler) : null;
        horizontal = source.xzScale();
        vertical = source.yScale();
    }

    @Override public double compute(FunctionContext context) {
        double x = context.blockX() * horizontal;
        double y = context.blockY() * vertical;
        double z = context.blockZ() * horizontal;
        return column == null ? sampler.sample(x, y, z) : column.sample(x, y, z);
    }

    @Override public double minValue() { return source.minValue(); }
    @Override public double maxValue() { return source.maxValue(); }
    @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return source.codec(); }

    static final class Sampler {
        private static final double INPUT_FACTOR = 1.0181268882175227;
        private final Octave[] first, second;
        private final double factor;

        Sampler(NormalNoise noise) {
            first = compile(noise.first);
            second = compile(noise.second);
            factor = noise.valueFactor;
        }

        private static Octave[] compile(PerlinNoise noise) {
            var result = new ArrayList<Octave>();
            double frequency = noise.lowestFreqInputFactor;
            double weight = noise.lowestFreqValueFactor;
            for (int i = 0; i < noise.noiseLevels.length; i++) {
                ImprovedNoise octave = noise.noiseLevels[i];
                if (octave != null) {
                    result.add(new Octave(octave, frequency, noise.amplitudes.getDouble(i), weight));
                }
                frequency *= 2.0;
                weight /= 2.0;
            }
            return result.toArray(Octave[]::new);
        }

        double sample(double x, double y, double z) {
            return (sum(first, x, y, z) + sum(second, x * INPUT_FACTOR, y * INPUT_FACTOR, z * INPUT_FACTOR)) * factor;
        }

        private static double sum(Octave[] levels, double x, double y, double z) {
            double total = 0;
            for (Octave level : levels) {
                double f = level.frequency;
                total += level.amplitude * level.value(x * f, y * f, z * f) * level.weight;
            }
            return total;
        }
    }

    /** The jaggedness field samples a whole column of the same horizontal coordinates. */
    static final class Column {
        private final Sampler sampler;
        private final Axis[] first, second;
        private double x = Double.NaN, z;

        Column(Sampler sampler) {
            this.sampler = sampler;
            first = axes(sampler.first);
            second = axes(sampler.second);
        }

        private static Axis[] axes(Octave[] levels) {
            Axis[] result = new Axis[levels.length];
            for (int i = 0; i < levels.length; i++) result[i] = new Axis(levels[i]);
            return result;
        }

        double sample(double x, double y, double z) {
            if (this.x != x || this.z != z) {
                this.x = x;
                this.z = z;
                for (var axis : first) axis.prepare(x, z);
                for (var axis : second) axis.prepare(x * Sampler.INPUT_FACTOR, z * Sampler.INPUT_FACTOR);
            }
            return (sum(first, y) + sum(second, y * Sampler.INPUT_FACTOR)) * sampler.factor;
        }

        private static double sum(Axis[] axes, double y) {
            double total = 0;
            for (var axis : axes) {
                Octave level = axis.level;
                double n = level.atY(y * level.frequency, axis.u, axis.w, axis.a, axis.b, axis.iz, axis.dx, axis.dz);
                total += level.amplitude * n * level.weight;
            }
            return total;
        }
    }

    private static final class Axis {
        final Octave level;
        double u, w, dx, dz;
        int a, b, iz;

        Axis(Octave level) {
            this.level = level;
        }

        void prepare(double x, double z) {
            x = Octave.wrap(x * level.frequency) + level.xo;
            z = Octave.wrap(z * level.frequency) + level.zo;
            int ix = (int) Math.floor(x);
            iz = (int) Math.floor(z);
            u = x - ix;
            w = z - iz;
            dx = Mth.smoothstep(u);
            dz = Mth.smoothstep(w);
            a = level.permutation[ix & 255];
            b = level.permutation[(ix + 1) & 255];
        }
    }

    private static final class Octave {
        private final double frequency, amplitude, weight;
        private final double xo, yo, zo;
        private final int[] permutation = new int[256];
        private final double[] gradients = new double[257 * 3];

        Octave(ImprovedNoise source, double frequency, double amplitude, double weight) {
            this.frequency = frequency;
            this.amplitude = amplitude;
            this.weight = weight;
            xo = source.xo;
            yo = source.yo;
            zo = source.zo;
            for (int i = 0; i < 256; i++) {
                int p = permutation[i] = source.p[i] & 255;
                int[] gradient = SimplexNoise.GRADIENT[p & 15];
                for (int j = 0; j < 3; j++) gradients[i * 3 + j] = gradient[j];
            }
            // The adjacent Z corner can then use the next triplet even at index 255.
            System.arraycopy(gradients, 0, gradients, 256 * 3, 3);
        }

        private double dot(int offset, double x, double y, double z) {
            return gradients[offset] * x + gradients[offset + 1] * y + gradients[offset + 2] * z;
        }

        double value(double x, double y, double z) {
            x = wrap(x) + xo;
            z = wrap(z) + zo;
            int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
            double u = x - ix, w = z - iz;
            return atY(y, u, w, permutation[ix & 255], permutation[(ix + 1) & 255], iz, Mth.smoothstep(u), Mth.smoothstep(w));
        }

        double atY(double y, double u, double w, int a, int b, int iz, double dx, double dz) {
            y = wrap(y) + yo;
            int iy = (int) Math.floor(y);
            double v = y - iy;
            a += iy;
            b += iy;
            int p00 = ((permutation[a & 255] + iz) & 255) * 3;
            int p01 = ((permutation[(a + 1) & 255] + iz) & 255) * 3;
            int p10 = ((permutation[b & 255] + iz) & 255) * 3;
            int p11 = ((permutation[(b + 1) & 255] + iz) & 255) * 3;
            double dy = Mth.smoothstep(v);
            double nearLow = Mth.lerp(dx, dot(p00, u, v, w), dot(p10, u - 1, v, w));
            double nearHigh = Mth.lerp(dx, dot(p01, u, v - 1, w), dot(p11, u - 1, v - 1, w));
            double farLow = Mth.lerp(dx, dot(p00 + 3, u, v, w - 1), dot(p10 + 3, u - 1, v, w - 1));
            double farHigh = Mth.lerp(dx, dot(p01 + 3, u, v - 1, w - 1), dot(p11 + 3, u - 1, v - 1, w - 1));
            return Mth.lerp(dz, Mth.lerp(dy, nearLow, nearHigh), Mth.lerp(dy, farLow, farHigh));
        }

        // Strictly inside the central period, the subtracted multiple of 2^25 is zero.
        private static double wrap(double x) {
            return x > -16777215.0 && x < 16777215.0 ? x : PerlinNoise.wrap(x);
        }
    }
}
