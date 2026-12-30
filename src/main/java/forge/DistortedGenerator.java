package forge;

import org.bukkit.Material;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.generator.WorldInfo;
import org.bukkit.util.noise.SimplexOctaveGenerator;

import java.util.Random;

// Broken, warped End-stone land: twisted hills, overhangs, deep cracks and void gaps.
public class DistortedGenerator extends ChunkGenerator {
    private static SimplexOctaveGenerator noise(long seed, double scale) {
        SimplexOctaveGenerator g = new SimplexOctaveGenerator(new Random(seed), 3);
        g.setScale(scale);
        return g;
    }

    @Override public void generateNoise(WorldInfo world, Random random, int chunkX, int chunkZ, ChunkData data) {
        long seed = world.getSeed();
        SimplexOctaveGenerator warp = noise(seed + 1, 0.012), land = noise(seed + 2, 0.008),
            hills = noise(seed + 3, 0.02), twist = noise(seed + 4, 0.045),
            crack = noise(seed + 5, 0.01), patch = noise(seed + 6, 0.06);
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int bx = chunkX * 16 + x, bz = chunkZ * 16 + z;
                double wx = bx + warp.noise(bx, bz, 0.5, 0.5, true) * 45;
                double wz = bz + warp.noise(bz, bx, 0.5, 0.5, true) * 45;
                double island = land.noise(wx, wz, 0.5, 0.5, true);
                if (island < -0.25) continue;
                if (Math.abs(crack.noise(wx, wz, 0.5, 0.5, true)) < 0.035) continue;
                double top = 66 + hills.noise(wx, wz, 0.5, 0.5, true) * 26;
                double bottom = 52 - (island + 0.25) * 40;
                for (int y = (int) bottom; y < 120; y++) {
                    double density = top - y + twist.noise(wx, y * 1.6, wz, 0.5, 0.5, true) * 24;
                    if (density <= 0) continue;
                    double p = patch.noise(bx, y, bz, 0.5, 0.5, true);
                    Material block = p > 0.62 ? Material.OBSIDIAN : p > 0.45 ? Material.PURPUR_BLOCK
                        : p < -0.55 ? Material.END_STONE_BRICKS : Material.END_STONE;
                    data.setBlock(x, y, z, block);
                }
            }
        }
    }
}
