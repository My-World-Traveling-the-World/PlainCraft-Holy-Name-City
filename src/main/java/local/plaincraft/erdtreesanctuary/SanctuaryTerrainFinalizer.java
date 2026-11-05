package local.plaincraft.erdtreesanctuary;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import java.util.EnumSet;

public final class SanctuaryTerrainFinalizer {
    private static final EnumSet<Heightmap.Types> WORLDGEN_HEIGHTMAPS = EnumSet.of(
        Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG
    );
    private static final EnumSet<Heightmap.Types> FINAL_HEIGHTMAPS = EnumSet.of(
        Heightmap.Types.WORLD_SURFACE_WG, Heightmap.Types.OCEAN_FLOOR_WG,
        Heightmap.Types.WORLD_SURFACE, Heightmap.Types.OCEAN_FLOOR,
        Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES
    );
    private static final String[] RAINBOW_SANDS = {
        "biomeswevegone:purple_sand", "biomeswevegone:white_sand", "biomeswevegone:black_sand",
        "biomeswevegone:pink_sand", "biomeswevegone:blue_sand"
    };
    private static final String[] RAINBOW_SANDSTONES = {
        "biomeswevegone:purple_sandstone", "biomeswevegone:white_sandstone",
        "biomeswevegone:black_sandstone", "biomeswevegone:pink_sandstone",
        "biomeswevegone:blue_sandstone"
    };

    private SanctuaryTerrainFinalizer() {
    }

    public static void apply(WorldGenLevel level, ChunkAccess chunk, SanctuaryRuntime.Context context,
                             StructureManager structures) {
        SanctuaryLayout layout = context.layout();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        if (!context.intersectsTerrainChunk(minX, minZ)) return;
        int seaLevel = level.getSeaLevel();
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
                int currentTop = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, localX, localZ) - 1;
                boolean external = context.externalHydrologyAt(blockX, blockZ);
                if (external && structureSensitive
                    && structures.hasAnyStructureAt(position.set(blockX, currentTop, blockZ))) continue;
                int targetTop = Mth.clamp(currentTop, minY + 4, maxY - 2);
                for (int blockY = currentTop; blockY > targetTop; blockY--) {
                    chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.AIR.defaultBlockState(), false);
                }
                int foundationY = context.solidFoundationY(blockX, blockZ, seaLevel, targetTop, minY);
                foundationY = supportedFoundationY(chunk, blockX, blockZ, foundationY, minY, position);
                for (int blockY = foundationY; blockY <= targetTop; blockY++) {
                    BlockState state = chunk.getBlockState(position.set(blockX, blockY, blockZ));
                    if (state.isAir() || !state.getFluidState().isEmpty()) {
                        chunk.setBlockState(position, Blocks.STONE.defaultBlockState(), false);
                    }
                }
                if (external) {
                    applyExternalSurface(chunk, context, blockX, blockZ, targetTop, position);
                } else {
                    for (int depth = 3; depth >= 1; depth--) {
                        chunk.setBlockState(position.set(blockX, targetTop - depth, blockZ),
                            Blocks.DIRT.defaultBlockState(), false);
                    }
                    chunk.setBlockState(position.set(blockX, targetTop, blockZ),
                        Blocks.GRASS_BLOCK.defaultBlockState(), false);
                }
                changed = true;
            }
        }
        if (changed) Heightmap.primeHeightmaps(chunk, WORLDGEN_HEIGHTMAPS);
        if (layout.intersectsChunk(minX, minZ)) {
            applySurfaceDetails(chunk, layout, seaLevel, minX, minZ, position);
        }
    }

    public static void sealHydrology(WorldGenLevel level, ChunkAccess chunk, SanctuaryRuntime.Context context,
                                     StructureManager structures) {
        SanctuaryLayout layout = context.layout();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        if (!context.intersectsTerrainChunk(minX, minZ)) return;
        int seaLevel = level.getSeaLevel();
        boolean structureSensitive = chunk.hasAnyStructureReferences() || !chunk.getAllStarts().isEmpty();
        boolean changed = false;
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int blockX = minX + localX;
                int blockZ = minZ + localZ;
                if (!context.affectsTerrain(blockX, blockZ)) continue;
                boolean external = context.externalHydrologyAt(blockX, blockZ);
                int currentTop = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, localX, localZ) - 1;
                if (external && structureSensitive
                    && structures.hasAnyStructureAt(position.set(blockX, currentTop, blockZ))) continue;
                double strength = context.riverStrength(blockX, blockZ);
                if (strength > SanctuaryLayout.RIVER_WATER_THRESHOLD) {
                    int waterLevel = context.riverWaterLevel(blockX, blockZ, seaLevel);
                    int targetTop = currentTop;
                    double tunnel = external ? 0.0 : layout.riverTunnelStrength(blockX, blockZ, seaLevel);
                    if (tunnel > SanctuaryLayout.RIVER_TUNNEL_THRESHOLD) {
                        carveRiverTunnel(
                            chunk, blockX, blockZ, currentTop, waterLevel, strength, layout.seed(), position
                        );
                    } else {
                        sealRiverWaterColumn(chunk, blockX, blockZ, targetTop, waterLevel, strength, external, position);
                    }
                    changed = true;
                } else if (!external && strength > 0.0
                    && layout.distanceToCenter(blockX, blockZ) <= SanctuaryLayout.BASE_RADIUS) {
                    int targetTop = layout.targetSurfaceTop(blockX, blockZ, seaLevel, seaLevel + 8);
                    int shoreTop = Math.max(targetTop, layout.riverWaterLevel(blockX, blockZ, seaLevel));
                    applyLayeredShore(chunk, layout, blockX, blockZ, shoreTop, strength, position);
                    changed = true;
                }
            }
        }
        if (changed) Heightmap.primeHeightmaps(chunk, FINAL_HEIGHTMAPS);
    }

    private static int supportedFoundationY(ChunkAccess chunk, int blockX, int blockZ, int foundationY,
                                            int minimumY, BlockPos.MutableBlockPos position) {
        int supportY = foundationY - 1;
        while (supportY >= minimumY) {
            BlockState state = chunk.getBlockState(position.set(blockX, supportY, blockZ));
            if (!state.isAir() && state.getFluidState().isEmpty() && !state.canBeReplaced()) {
                return supportY + 1;
            }
            supportY--;
        }
        return minimumY;
    }

    private static void applyExternalSurface(ChunkAccess chunk, SanctuaryRuntime.Context context,
                                             int blockX, int blockZ, int targetTop,
                                             BlockPos.MutableBlockPos position) {
        double strength = context.riverStrength(blockX, blockZ);
        int variant = Math.floorMod(blockX * 31 + blockZ * 17, 13);
        BlockState top = strength > SanctuaryLayout.RIVER_WATER_THRESHOLD
            ? variant < 4 ? Blocks.CLAY.defaultBlockState() : Blocks.GRAVEL.defaultBlockState()
            : variant < 4 ? Blocks.SAND.defaultBlockState()
            : variant < 8 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRASS_BLOCK.defaultBlockState();
        BlockState under = strength > 0.26 ? Blocks.GRAVEL.defaultBlockState() : Blocks.DIRT.defaultBlockState();
        for (int depth = 3; depth >= 1; depth--) {
            chunk.setBlockState(position.set(blockX, targetTop - depth, blockZ), under, false);
        }
        chunk.setBlockState(position.set(blockX, targetTop, blockZ), top, false);
    }

    private static void applySurfaceDetails(ChunkAccess chunk, SanctuaryLayout layout, int seaLevel,
                                            int minX, int minZ, BlockPos.MutableBlockPos position) {
        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int blockX = minX + localX;
                int blockZ = minZ + localZ;
                if (!layout.contains(blockX, blockZ)) continue;
                int surfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, localX, localZ) - 1;
                double riverStrength = layout.riverStrength(blockX, blockZ);
                double trailStrength = layout.trailStrength(blockX, blockZ);
                if (riverStrength > SanctuaryLayout.RIVER_WATER_THRESHOLD && surfaceY >= seaLevel - 12) {
                    int waterLevel = layout.riverWaterLevel(blockX, blockZ, seaLevel);
                    double tunnel = layout.riverTunnelStrength(blockX, blockZ, seaLevel);
                    if (tunnel > SanctuaryLayout.RIVER_TUNNEL_THRESHOLD) {
                        carveRiverTunnel(
                            chunk, blockX, blockZ, surfaceY, waterLevel, riverStrength, layout.seed(), position
                        );
                    } else {
                        carveRiver(chunk, blockX, blockZ, surfaceY, waterLevel, riverStrength, position);
                        // v2: 检测瀑布
                        if (isWaterfall(layout, blockX, blockZ, seaLevel)) {
                            placeWaterfallDecor(chunk, blockX, blockZ, waterLevel, position);
                        }
                    }
                    continue;
                }
                if (riverStrength > 0.0) {
                    applyLayeredShore(chunk, layout, blockX, blockZ, surfaceY, riverStrength, position);
                    continue;
                }
                if (surfaceY <= seaLevel || surfaceY + 1 >= chunk.getMaxBuildHeight()) {
                    continue;
                }
                SanctuaryLayout.FieldKind fieldKind = layout.fieldKind(blockX, blockZ);
                boolean trail = trailStrength >= 0.58;
                int surfaceDifference = surfaceDifference(chunk, localX, localZ, surfaceY);
                if (!trail && fieldKind == SanctuaryLayout.FieldKind.NONE && surfaceDifference >= 4
                    && layout.rockPatchStrength(blockX, blockZ) > 0.18) {
                    applySlopeMaterial(chunk, blockX, blockZ, surfaceY, position);
                    continue;
                }
                if (surfaceDifference > (trail ? 5 : 3)) continue;
                if (trail || fieldKind == SanctuaryLayout.FieldKind.PATH) {
                    applyNaturalPath(chunk, blockX, blockZ, surfaceY, position);
                    chunk.setBlockState(position.set(blockX, surfaceY + 1, blockZ),
                        Blocks.AIR.defaultBlockState(), false);
                } else if (fieldKind == SanctuaryLayout.FieldKind.WHEAT) {
                    chunk.setBlockState(position.set(blockX, surfaceY, blockZ),
                        Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7), false);
                    chunk.setBlockState(position.set(blockX, surfaceY + 1, blockZ),
                        Blocks.WHEAT.defaultBlockState().setValue(CropBlock.AGE, CropBlock.MAX_AGE), false);
                }
                // v2: 悬崖上开洞穴入口
                if (layout.cliffStrength(blockX, blockZ) > 0.3 && surfaceDifference > 6) {
                    placeCaveEntrance(chunk, blockX, blockZ, surfaceY, layout.seed(), position);
                }
            }
        }
    }

    // v2 新增：检测瀑布位置
    private static boolean isWaterfall(SanctuaryLayout layout, int blockX, int blockZ, int seaLevel) {
        int here = layout.riverWaterLevel(blockX, blockZ, seaLevel);
        int north = layout.riverWaterLevel(blockX, blockZ - 1, seaLevel);
        int south = layout.riverWaterLevel(blockX, blockZ + 1, seaLevel);
        int east = layout.riverWaterLevel(blockX + 1, blockZ, seaLevel);
        int west = layout.riverWaterLevel(blockX - 1, blockZ, seaLevel);
        int maxDrop = Math.max(Math.max(here - north, here - south), Math.max(here - east, here - west));
        return maxDrop >= 2 && maxDrop <= 5;
    }

    // v2 新增：瀑布底部装饰
    private static void placeWaterfallDecor(ChunkAccess chunk, int blockX, int blockZ, int waterLevel,
                                            BlockPos.MutableBlockPos position) {
        int floorY = waterLevel - SanctuaryLayout.RIVER_WATER_DEPTH_BLOCKS;
        for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                int variant = Math.floorMod((blockX + offsetX) * 31 + (blockZ + offsetZ) * 17, 7);
                BlockState decor = variant < 2 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                    : variant < 4 ? Blocks.CALCITE.defaultBlockState()
                    : Blocks.STONE.defaultBlockState();
                chunk.setBlockState(position.set(blockX + offsetX, floorY, blockZ + offsetZ), decor, false);
            }
        }
        chunk.setBlockState(position.set(blockX, floorY + 1, blockZ), Blocks.WATER.defaultBlockState(), false);
    }

    // v2 新增：洞穴入口
    private static void placeCaveEntrance(ChunkAccess chunk, int blockX, int blockZ, int surfaceY,
                                          long seed, BlockPos.MutableBlockPos position) {
        long hash = mix(seed ^ (long)blockX * 0x632BE59BD9B4E019L
            ^ (long)blockZ * 0x9E3779B97F4A7C15L);
        if (Math.floorMod(hash, 120L) != 0L) return;
        int depth = 4 + (int)(hash >>> 8) % 8;
        for (int d = 0; d < depth; d++) {
            for (int dy = 0; dy < 3; dy++) {
                chunk.setBlockState(position.set(blockX, surfaceY + dy, blockZ + d),
                    Blocks.AIR.defaultBlockState(), false);
            }
        }
        chunk.setBlockState(position.set(blockX, surfaceY, blockZ - 1),
            Blocks.MOSSY_COBBLESTONE.defaultBlockState(), false);
        chunk.setBlockState(position.set(blockX, surfaceY + 1, blockZ - 1),
            Blocks.FLOWERING_AZALEA.defaultBlockState(), false);
        chunk.setBlockState(position.set(blockX, surfaceY, blockZ + depth),
            Blocks.OCHRE_FROGLIGHT.defaultBlockState(), false);
    }

    private static void carveRiver(ChunkAccess chunk, int blockX, int blockZ, int surfaceY, int waterLevel,
                                   double strength, BlockPos.MutableBlockPos position) {
        int bedY = waterLevel - SanctuaryLayout.RIVER_WATER_DEPTH_BLOCKS;
        int clearTopY = Math.min(chunk.getMaxBuildHeight() - 1, Math.max(
            surfaceY, waterLevel + SanctuaryLayout.RIVER_AIR_CLEARANCE_BLOCKS
        ));
        for (int blockY = clearTopY; blockY > waterLevel; blockY--) {
            chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.AIR.defaultBlockState(), false);
        }
        for (int blockY = bedY + 1; blockY <= waterLevel; blockY++) {
            chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.WATER.defaultBlockState(), false);
        }
        int floorVariant = Math.floorMod(blockX * 31 + blockZ * 17, 11);
        BlockState floor = floorVariant < 2 ? Blocks.CLAY.defaultBlockState()
            : floorVariant < 5 ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
        chunk.setBlockState(position.set(blockX, bedY, blockZ), floor, false);
    }

    private static void carveRiverTunnel(ChunkAccess chunk, int blockX, int blockZ, int surfaceY, int waterLevel,
                                         double strength, long seed,
                                         BlockPos.MutableBlockPos position) {
        if (surfaceY < waterLevel + SanctuaryLayout.RIVER_AIR_CLEARANCE_BLOCKS
            + SanctuaryLayout.RIVER_MIN_ROOF_BLOCKS) {
            carveRiver(chunk, blockX, blockZ, surfaceY, waterLevel, strength, position);
            return;
        }
        int bedY = waterLevel - SanctuaryLayout.RIVER_WATER_DEPTH_BLOCKS;
        int ceilingY = Math.min(chunk.getMaxBuildHeight() - 2,
            waterLevel + SanctuaryLayout.RIVER_AIR_CLEARANCE_BLOCKS);
        for (int blockY = bedY + 1; blockY <= waterLevel; blockY++) {
            chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.WATER.defaultBlockState(), false);
        }
        for (int blockY = waterLevel + 1; blockY <= ceilingY; blockY++) {
            chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.AIR.defaultBlockState(), false);
        }
        int floorVariant = Math.floorMod(blockX * 31 + blockZ * 17, 9);
        BlockState floor = floorVariant < 2 ? Blocks.CLAY.defaultBlockState()
            : floorVariant < 5 ? Blocks.GRAVEL.defaultBlockState() : Blocks.STONE.defaultBlockState();
        chunk.setBlockState(position.set(blockX, bedY, blockZ), floor, false);
        placeTunnelFroglight(chunk, blockX, blockZ, ceilingY + 1, strength, seed, position);
    }

    private static void sealRiverWaterColumn(ChunkAccess chunk, int blockX, int blockZ, int targetTop,
                                             int waterLevel, double strength, boolean external,
                                             BlockPos.MutableBlockPos position) {
        int bedY = waterLevel - SanctuaryLayout.RIVER_WATER_DEPTH_BLOCKS;
        for (int blockY = bedY + 1; blockY <= waterLevel; blockY++) {
            chunk.setBlockState(position.set(blockX, blockY, blockZ), Blocks.WATER.defaultBlockState(), false);
        }
        int floorVariant = Math.floorMod(blockX * 31 + blockZ * 17, 11);
        BlockState floor = floorVariant < 2 ? Blocks.CLAY.defaultBlockState()
            : floorVariant < 5 ? Blocks.SAND.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
        chunk.setBlockState(position.set(blockX, bedY, blockZ), floor, false);
        int clearTop = Math.min(chunk.getMaxBuildHeight() - 1, Math.max(
            waterLevel + SanctuaryLayout.RIVER_AIR_CLEARANCE_BLOCKS, targetTop + 1
        ));
        for (int blockY = waterLevel + 1; blockY <= clearTop; blockY++) {
            BlockState state = chunk.getBlockState(position.set(blockX, blockY, blockZ));
            boolean removable = !state.is(Blocks.BEDROCK) && chunk.getBlockEntityNbt(position) == null;
            if (external ? isHydrologyCover(state) : removable) {
                chunk.setBlockState(position, Blocks.AIR.defaultBlockState(), false);
            }
        }
    }

    private static void placeTunnelFroglight(ChunkAccess chunk, int blockX, int blockZ, int roofY,
                                             double strength, long seed, BlockPos.MutableBlockPos position) {
        if (strength < 0.76 || roofY >= chunk.getMaxBuildHeight()) return;
        long hash = mix(seed ^ (long)blockX * 0x632BE59BD9B4E019L
            ^ (long)blockZ * 0x9E3779B97F4A7C15L);
        if (Math.floorMod(hash, 384L) != 0L) return;
        BlockState roof = chunk.getBlockState(position.set(blockX, roofY, blockZ));
        if (roof.isAir() || !roof.getFluidState().isEmpty() || chunk.getBlockEntityNbt(position) != null) return;
        BlockState light = switch ((int)((hash >>> 9) & 3L)) {
            case 0 -> Blocks.OCHRE_FROGLIGHT.defaultBlockState();
            case 1 -> Blocks.VERDANT_FROGLIGHT.defaultBlockState();
            default -> Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState();
        };
        chunk.setBlockState(position, light, false);
    }

    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        value ^= value >>> 27;
        value *= 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }

    private static boolean isHydrologyCover(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.DIRT) || state.is(Blocks.COARSE_DIRT)
            || state.is(Blocks.ROOTED_DIRT) || state.is(Blocks.STONE) || state.is(Blocks.SAND)
            || state.is(Blocks.GRAVEL) || state.is(Blocks.CLAY) || state.is(Blocks.MUD)
            || state.is(Blocks.FARMLAND) || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)
            || state.canBeReplaced() || !state.getFluidState().isEmpty();
    }

    private static void applyLayeredShore(ChunkAccess chunk, SanctuaryLayout layout, int blockX, int blockZ,
                                          int surfaceY, double strength, BlockPos.MutableBlockPos position) {
        int palette = layout.rainbowSandIndex(blockX, blockZ);
        Block sand = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(RAINBOW_SANDS[palette]))
            .orElse(Blocks.SAND);
        Block sandstone = BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(RAINBOW_SANDSTONES[palette]))
            .orElse(Blocks.SANDSTONE);
        int variant = Math.floorMod(blockX * 37 + blockZ * 19, 17);
        boolean rainbow = layout.rainbowShoreStrength(blockX, blockZ) > 0.28;
        BlockState top;
        BlockState under;
        if (rainbow && (strength >= 0.07 || variant < 11)) {
            top = sand.defaultBlockState();
            under = sandstone.defaultBlockState();
        } else if (strength >= 0.07) {
            top = variant < 8 ? Blocks.SAND.defaultBlockState()
                : variant < 13 ? Blocks.GRAVEL.defaultBlockState() : Blocks.CLAY.defaultBlockState();
            under = variant < 9 ? Blocks.SANDSTONE.defaultBlockState() : Blocks.DIRT.defaultBlockState();
        } else if (strength >= 0.035) {
            top = variant < 11 ? Blocks.GRAVEL.defaultBlockState() : Blocks.CLAY.defaultBlockState();
            under = variant < 11
                ? rainbow ? sandstone.defaultBlockState() : Blocks.SANDSTONE.defaultBlockState()
                : Blocks.CLAY.defaultBlockState();
        } else {
            top = variant < 8 ? Blocks.COARSE_DIRT.defaultBlockState()
                : variant < 13 ? Blocks.ROOTED_DIRT.defaultBlockState() : Blocks.MUD.defaultBlockState();
            under = Blocks.DIRT.defaultBlockState();
        }
        int depth = strength >= 0.12 ? 4 : 3;
        chunk.setBlockState(position.set(blockX, surfaceY, blockZ), top, false);
        for (int layer = 1; layer < depth; layer++) {
            chunk.setBlockState(position.set(blockX, surfaceY - layer, blockZ), under, false);
        }
    }

    private static void applySlopeMaterial(ChunkAccess chunk, int blockX, int blockZ, int surfaceY,
                                           BlockPos.MutableBlockPos position) {
        int variant = Math.floorMod(blockX * 43 + blockZ * 23, 19);
        BlockState state = variant < 7 ? Blocks.STONE.defaultBlockState()
            : variant < 11 ? Blocks.ANDESITE.defaultBlockState()
            : variant < 15 ? Blocks.CALCITE.defaultBlockState() : Blocks.MOSSY_COBBLESTONE.defaultBlockState();
        chunk.setBlockState(position.set(blockX, surfaceY, blockZ), state, false);
        if (variant % 3 == 0) {
            chunk.setBlockState(position.set(blockX, surfaceY - 1, blockZ), Blocks.STONE.defaultBlockState(), false);
        }
    }

    private static void applyNaturalPath(ChunkAccess chunk, int blockX, int blockZ, int surfaceY,
                                         BlockPos.MutableBlockPos position) {
        int variant = Math.floorMod(blockX * 31 + blockZ * 17, 23);
        BlockState path = variant < 18 ? Blocks.DIRT_PATH.defaultBlockState()
            : variant < 21 ? Blocks.COARSE_DIRT.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
        chunk.setBlockState(position.set(blockX, surfaceY, blockZ), path, false);
    }

    private static boolean isGentleSurface(ChunkAccess chunk, int localX, int localZ, int surfaceY,
                                           int maximumDifference) {
        return surfaceDifference(chunk, localX, localZ, surfaceY) <= maximumDifference;
    }

    private static int surfaceDifference(ChunkAccess chunk, int localX, int localZ, int surfaceY) {
        int minimum = surfaceY;
        int maximum = surfaceY;
        for (int offsetX = -2; offsetX <= 2; offsetX += 2) {
            for (int offsetZ = -2; offsetZ <= 2; offsetZ += 2) {
                int sampleX = Mth.clamp(localX + offsetX, 0, 15);
                int sampleZ = Mth.clamp(localZ + offsetZ, 0, 15);
                int sampleY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, sampleX, sampleZ) - 1;
                minimum = Math.min(minimum, sampleY);
                maximum = Math.max(maximum, sampleY);
            }
        }
        return maximum - minimum;
    }
}
