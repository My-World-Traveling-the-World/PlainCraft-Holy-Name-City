package local.plaincraft.erdtreesanctuary.mixin;

import local.plaincraft.erdtreesanctuary.SanctuaryRuntime;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import java.util.EnumSet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(NoiseBasedChunkGenerator.class)
public abstract class NoiseBasedChunkGeneratorMixin {
    @Inject(method = "buildSurface", at = @At("HEAD"))
    private void plaincraft$reshapeSanctuaryTerrain(WorldGenRegion region, StructureManager structures,
                                                    RandomState randomState, ChunkAccess chunk, CallbackInfo callback) {
        SanctuaryRuntime.Context context = SanctuaryRuntime.get(randomState.sampler());
        if (context == null) return;
        int seaLevel = region.getSeaLevel();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        if (!context.intersectsTerrainChunk(minX, minZ)) return;
        int minY = chunk.getMinBuildHeight();
        int maxY = chunk.getMaxBuildHeight();
        boolean structureSensitive = chunk.hasAnyStructureReferences() || !chunk.getAllStarts().isEmpty();
        boolean changed = false;
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int blockX = minX + localX;
                int blockZ = minZ + localZ;
                if (!context.affectsTerrain(blockX, blockZ)) continue;
                int originalTop = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, localX, localZ) - 1;
                int originalFloor = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, localX, localZ) - 1;
                if (context.externalHydrologyAt(blockX, blockZ) && structureSensitive
                    && structures.hasAnyStructureAt(position.set(blockX, originalTop, blockZ))) continue;
                int targetTop = context.targetSurfaceTop(blockX, blockZ, seaLevel, originalTop);
                targetTop = Math.max(minY, Math.min(maxY - 2, targetTop));
                int foundationY = Math.min(
                    context.solidFoundationY(blockX, blockZ, seaLevel, targetTop, minY),
                    Math.max(minY, originalFloor)
                );
                if (originalTop > targetTop) {
                    for (int blockY = originalTop; blockY > targetTop; blockY--) {
                        chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.AIR.defaultBlockState(), false);
                    }
                }
                for (int blockY = foundationY; blockY <= targetTop; blockY++) {
                    BlockState state = chunk.getBlockState(position.set(blockX, blockY, blockZ));
                    if (state.isAir() || !state.getFluidState().isEmpty()) {
                        chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.STONE.defaultBlockState(), false);
                    }
                }
                changed = true;
            }
        }
        if (changed) {
            Heightmap.primeHeightmaps(chunk, EnumSet.of(
                Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG
            ));
        }
    }
}
