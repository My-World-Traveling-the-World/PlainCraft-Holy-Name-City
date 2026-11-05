package local.plaincraft.erdtreesanctuary;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;

public final class SanctuaryBiomeWriter {
    private SanctuaryBiomeWriter() {
    }

    public static boolean apply(ChunkAccess chunk, Climate.Sampler sampler) {
        SanctuaryRuntime.Context context = SanctuaryRuntime.get(sampler);
        if (context == null) return false;
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        if (!context.layout().intersectsChunk(minX, minZ)) {
            return false;
        }

        @SuppressWarnings("unchecked")
        Holder<Biome>[] sanctuaryColumns = (Holder<Biome>[]) new Holder<?>[16];
        int quartX = QuartPos.fromBlock(minX);
        int quartZ = QuartPos.fromBlock(minZ);
        for (int localQuartZ = 0; localQuartZ < 4; localQuartZ++) {
            for (int localQuartX = 0; localQuartX < 4; localQuartX++) {
                sanctuaryColumns[localQuartX + localQuartZ * 4] = context.biomeAt(
                    QuartPos.toBlock(quartX + localQuartX), QuartPos.toBlock(quartZ + localQuartZ)
                );
            }
        }

        LevelChunkSection[] sections = chunk.getSections();
        for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
            LevelChunkSection section = sections[sectionIndex];
            PalettedContainerRO<Holder<Biome>> original = section.getBiomes();
            int sectionY = chunk.getMinSection() + sectionIndex;
            int quartY = QuartPos.fromSection(sectionY);
            section.fillBiomesFromNoise((sampleQuartX, sampleQuartY, sampleQuartZ, ignoredSampler) -> {
                Holder<Biome> sanctuaryBiome = sanctuaryColumns[
                    QuartPos.quartLocal(sampleQuartX) + QuartPos.quartLocal(sampleQuartZ) * 4
                ];
                if (sanctuaryBiome != null) {
                    return sanctuaryBiome;
                }
                return original.get(
                    QuartPos.quartLocal(sampleQuartX),
                    QuartPos.quartLocal(sampleQuartY),
                    QuartPos.quartLocal(sampleQuartZ)
                );
            }, sampler, quartX, quartY, quartZ);
        }
        chunk.setUnsaved(true);
        return true;
    }
}
