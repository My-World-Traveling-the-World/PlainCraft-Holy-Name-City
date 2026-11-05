package local.plaincraft.erdtreesanctuary;

import java.util.List;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;

public final class SanctuaryFinalDecorator {
    private static final List<String> CORE_PLANTS = List.of(
        "minecraft:short_grass", "minecraft:dandelion", "minecraft:azure_bluet", "minecraft:cornflower",
        "minecraft:oxeye_daisy", "natures_spirit:purple_wildflower", "natures_spirit:yellow_wildflower",
        "mysticsbiomes:wildflower", "regions_unexplored:orange_coneflower",
        "regions_unexplored:grass_sprouts"
    );
    private static final List<String> MEADOW_PLANTS = List.of(
        "minecraft:short_grass", "minecraft:fern", "minecraft:poppy", "minecraft:allium",
        "minecraft:cornflower", "minecraft:oxeye_daisy", "natures_spirit:oat_grass",
        "natures_spirit:tiger_lily", "natures_spirit:purple_wildflower",
        "natures_spirit:yellow_wildflower", "regions_unexplored:medium_grass",
        "regions_unexplored:grass_sprouts", "regions_unexplored:day_lily",
        "regions_unexplored:orange_coneflower", "biomeswevegone:alpine_bellflower",
        "biomeswevegone:incan_lily", "biomeswevegone:kovan_flower",
        "biomeswevegone:lollipop_flower", "mysticsbiomes:wildflower", "biomesoplenty:wildflower"
    );
    private static final List<String> FLOWER_FIELD_PLANTS = List.of(
        "minecraft:dandelion", "minecraft:poppy", "minecraft:blue_orchid", "minecraft:allium",
        "minecraft:azure_bluet", "minecraft:red_tulip", "minecraft:orange_tulip", "minecraft:white_tulip",
        "minecraft:pink_tulip", "minecraft:oxeye_daisy", "minecraft:cornflower", "minecraft:lily_of_the_valley",
        "natures_spirit:tiger_lily", "natures_spirit:purple_wildflower", "natures_spirit:yellow_wildflower",
        "regions_unexplored:day_lily", "regions_unexplored:orange_coneflower",
        "biomeswevegone:alpine_bellflower", "biomeswevegone:incan_lily", "biomeswevegone:kovan_flower",
        "biomeswevegone:lollipop_flower", "mysticsbiomes:wildflower", "biomesoplenty:wildflower"
    );
    private static final List<String> GROVE_PLANTS = List.of(
        "minecraft:fern", "minecraft:short_grass", "minecraft:azure_bluet",
        "natures_spirit:lush_fern", "natures_spirit:flaxen_fern", "natures_spirit:melic_grass",
        "regions_unexplored:medium_grass", "regions_unexplored:orange_coneflower",
        "biomeswevegone:prairie_grass", "biomeswevegone:alpine_bellflower",
        "biomesoplenty:high_grass", "biomesoplenty:wildflower"
    );
    private static final List<String> WATER_PLANTS = List.of(
        "minecraft:lily_pad", "minecraft:lily_pad",
        "biomesoplenty:waterlily", "biomesoplenty:waterlily",
        "biomesoplenty:huge_lily_pad",
        "biomeswevegone:tiny_lily_pads", "biomeswevegone:flowering_tiny_lily_pads",
        "regions_unexplored:flowering_lily_pad", "natures_spirit:lotus_flower"
    );
    private static final List<String> MIDDLE_TREES = List.of(
        "minecraft:oak", "minecraft:birch", "minecraft:fancy_oak", "minecraft:cherry",
        "biomesoplenty:origin_tree", "biomesoplenty:rainbow_birch_tree",
        "biomesoplenty:jacaranda_tree", "biomesoplenty:orange_maple_tree",
        "biomesoplenty:yellow_maple_tree", "biomeswevegone:aspen_tree3",
        "biomeswevegone:silver_maple_tree3", "biomeswevegone:rainbow_eucalyptus_tree1",
        "biomeswevegone:white_sakura_tree3", "biomeswevegone:jacaranda_tree2",
        "biomeswevegone:orchard_tree2", "regions_unexplored:tree/big_flowering_oak",
        "regions_unexplored:tree/big_maple", "regions_unexplored:tree/silver_birch_tall",
        "regions_unexplored:tree/wisteria_large_lavender", "natures_spirit:blue_wisteria_tree",
        "natures_spirit:yellow_aspen_tree", "mysticsbiomes:pink_cherry_tree",
        "mysticsbiomes:lavender_tree", "mysticsbiomes:maple_tree"
    );
    private static final List<String> OUTER_TREES = List.of(
        "minecraft:oak", "minecraft:birch", "minecraft:fancy_oak", "minecraft:dark_oak",
        "minecraft:cherry", "biomesoplenty:big_origin_tree", "biomesoplenty:big_rainbow_birch_tree",
        "biomesoplenty:big_jacaranda_tree", "biomesoplenty:big_red_maple_tree",
        "biomesoplenty:big_yellow_maple_tree", "biomesoplenty:cypress_tree",
        "biomesoplenty:willow_tree", "biomesoplenty:redwood_tree_medium",
        "biomeswevegone:rainbow_eucalyptus_large_tree1", "biomeswevegone:large_oak_tree2",
        "biomeswevegone:spirit_tree2", "biomeswevegone:cypress_tree2",
        "biomeswevegone:white_sakura_tree6", "biomeswevegone:ironwood_tree3",
        "biomeswevegone:skyris_tree3", "regions_unexplored:tree/big_willow",
        "regions_unexplored:tree/giant_cypress", "regions_unexplored:tree/redwood_medium",
        "regions_unexplored:tree/big_magnolia", "regions_unexplored:tree/wisteria_large_sky",
        "regions_unexplored:tree/eucalyptus", "natures_spirit:willow_tree",
        "natures_spirit:cypress_tree", "natures_spirit:large_redwood_tree",
        "mysticsbiomes:yellow_maple_tree", "mysticsbiomes:white_cherry_tree"
    );
    private static final List<String> TALL_TREES = List.of(
        "biomesoplenty:big_origin_tree", "biomesoplenty:big_rainbow_birch_tree",
        "biomesoplenty:big_jacaranda_tree", "biomesoplenty:big_red_maple_tree",
        "biomesoplenty:big_yellow_maple_tree", "biomesoplenty:redwood_tree_medium",
        "biomeswevegone:rainbow_eucalyptus_large_tree1", "biomeswevegone:large_oak_tree2",
        "biomeswevegone:spirit_tree2", "biomeswevegone:white_sakura_tree6",
        "regions_unexplored:tree/big_willow", "regions_unexplored:tree/giant_cypress",
        "regions_unexplored:tree/redwood_medium", "regions_unexplored:tree/big_magnolia",
        "regions_unexplored:tree/wisteria_large_sky", "natures_spirit:large_redwood_tree"
    );
    private static final List<String> SLOPE_TREES = List.of(
        "biomesoplenty:cypress_tree", "biomesoplenty:redwood_tree_medium",
        "biomeswevegone:cypress_tree2", "regions_unexplored:tree/giant_cypress",
        "regions_unexplored:tree/redwood_medium", "natures_spirit:cypress_tree",
        "natures_spirit:large_redwood_tree"
    );
    
    // v2 新增：主题林区
    private static final List<String> WHITE_BIRCH_GROVE = List.of(
        "minecraft:birch", "minecraft:birch", "minecraft:birch",
        "biomeswevegone:white_sakura_tree3", "biomeswevegone:white_sakura_tree6"
    );
    private static final List<String> SAKURA_GROVE = List.of(
        "biomeswevegone:white_sakura_tree3", "biomeswevegone:white_sakura_tree6",
        "minecraft:cherry", "mysticsbiomes:pink_cherry_tree", "mysticsbiomes:white_cherry_tree"
    );
    private static final List<String> RAINBOW_EUCALYPTUS = List.of(
        "biomeswevegone:rainbow_eucalyptus_tree1", "biomeswevegone:rainbow_eucalyptus_large_tree1"
    );
    private static final List<String> WILLOW_WETLAND = List.of(
        "natures_spirit:willow_tree", "biomesoplenty:willow_tree",
        "regions_unexplored:tree/big_willow", "natures_spirit:cypress_tree"
    );
    private static final List<String> REDWOOD_FOREST = List.of(
        "biomesoplenty:redwood_tree_medium", "natures_spirit:large_redwood_tree",
        "biomeswevegone:large_oak_tree2", "regions_unexplored:tree/redwood_medium"
    );
    private static final List<String> MIXED_DECIDUOUS = List.of(
        "minecraft:oak", "minecraft:birch", "minecraft:fancy_oak", "minecraft:cherry",
        "minecraft:dark_oak", "biomesoplenty:origin_tree", "biomesoplenty:jacaranda_tree",
        "biomeswevegone:aspen_tree3", "biomeswevegone:silver_maple_tree3"
    );

    private SanctuaryFinalDecorator() {
    }

    public static void decorate(WorldGenLevel level, ChunkAccess chunk, ChunkGenerator generator,
                                SanctuaryRuntime.Context context) {
        SanctuaryLayout layout = context.layout();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        int centerX = minX + 8;
        int centerZ = minZ + 8;
        if (!context.intersectsTerrainChunk(minX, minZ)) return;
        long chunkSeed = mix(layout.seed() ^ chunk.getPos().toLong() * 0x9E3779B97F4A7C15L);
        RandomSource random = RandomSource.create(chunkSeed);
        if (layout.intersectsChunk(minX, minZ)) {
            applyGroundMosaic(level, layout, minX, minZ);
            placeMixedTree(level, generator, layout, minX, minZ, random);
            placeMiniGoldenTree(level, chunk, layout, minX, minZ, random);
            placeFlowerField(level, layout, minX, minZ, random);
            placeGroundDecoration(level, layout, minX, minZ, random);
            placeMossyRocks(level, chunk, layout, minX, minZ, random);
            placeNaturalLandmark(level, chunk, layout, minX, minZ, random);
        }
        placeRiverDecoration(level, chunk, context, minX, minZ, random);
    }

    private static void applyGroundMosaic(WorldGenLevel level, SanctuaryLayout layout, int minX, int minZ) {
        Block originGrass = block("biomesoplenty:origin_grass_block").orElse(null);
        Block lushGrass = block("biomeswevegone:lush_grass_block").orElse(null);
        Block alphaGrass = block("regions_unexplored:alpha_grass_block").orElse(null);
        for (int localX = 0; localX < 16; localX++) {
            for (int localZ = 0; localZ < 16; localZ++) {
                int blockX = minX + localX;
                int blockZ = minZ + localZ;
                if (!layout.contains(blockX, blockZ) || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                    || layout.trailStrength(blockX, blockZ) >= 0.58 || layout.riverStrength(blockX, blockZ) > 0.0) {
                    continue;
                }
                double distance = layout.distanceToCenter(blockX, blockZ);
                double patch = layout.groundPatchStrength(blockX, blockZ);
                double meadow = layout.meadowStrength(blockX, blockZ);
                double forest = layout.forestStrength(blockX, blockZ);
                Block replacement = null;
                if (patch > 0.54 && distance > 430.0) replacement = originGrass != null ? originGrass : lushGrass;
                else if (patch > 0.28 && meadow > 0.18) replacement = lushGrass != null ? lushGrass : originGrass;
                else if (patch < -0.62 && forest > 0.08 && distance > 720.0) replacement = Blocks.MOSS_BLOCK;
                else if (patch < -0.42 && forest > 0.28 && distance > 820.0) replacement = Blocks.PODZOL;
                else if (Math.abs(patch) < 0.08 && meadow > 0.42) replacement = alphaGrass;
                if (replacement == null) continue;
                int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ) - 1;
                BlockPos ground = new BlockPos(blockX, surfaceY, blockZ);
                BlockState groundState = level.getBlockState(ground);
                if (groundState.is(Blocks.GRASS_BLOCK) || groundState.is(Blocks.DIRT)) {
                    level.setBlock(ground, replacement.defaultBlockState(), 2);
                }
            }
        }
    }

    private static void placeMixedTree(WorldGenLevel level, ChunkGenerator generator, SanctuaryLayout layout,
                                       int minX, int minZ, RandomSource random) {
        double centerDistance = layout.distanceToCenter(minX + 8, minZ + 8);
        int attempts = centerDistance < 700.0 ? 2 : centerDistance < 1450.0 ? 3
            : centerDistance < 2100.0 ? 4 : 3;
        for (int attempt = 0; attempt < attempts; attempt++) {
            int blockX = minX + 3 + random.nextInt(10);
            int blockZ = minZ + 3 + random.nextInt(10);
            double distance = layout.distanceToCenter(blockX, blockZ);
            if (distance < 360.0 || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                || layout.trailStrength(blockX, blockZ) > 0.0) continue;
            double chance = distance < 700.0 ? 0.20 : distance < 1450.0 ? 0.52
                : distance < 2000.0 ? 0.68 : 0.48;
            SanctuaryLayout.LandscapeZone zone = layout.dryLandscapeZone(blockX, blockZ);
            chance += switch (zone) {
                case GROVE -> 0.22;
                case FLOWER_MEADOW -> -0.16;
                case OPEN_MEADOW -> -0.04;
                case ROCKY_SLOPE -> -0.08;
                case WETLAND -> -0.35;
            };
            chance += Math.max(-0.04, Math.min(0.14, layout.forestStrength(blockX, blockZ) * 0.16));
            if (random.nextDouble() >= chance || layout.riverStrength(blockX, blockZ) > 0.0) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            if (!isGentleSurface(level, blockX, surfaceY, blockZ, 4)) continue;
            double tallChance = zone == SanctuaryLayout.LandscapeZone.ROCKY_SLOPE ? 0.56
                : zone == SanctuaryLayout.LandscapeZone.GROVE ? 0.42
                : distance > 1450.0 ? 0.32 : 0.18;
            
            // v2: 主题林区选择
            int forestRegionId = (int)(layout.forestStrength(blockX, blockZ) * 3.0 + 3.0);
            forestRegionId = Math.floorMod(forestRegionId + (int)(distance / 400.0), 6);
            List<String> choices;
            if (zone == SanctuaryLayout.LandscapeZone.ROCKY_SLOPE) {
                choices = SLOPE_TREES;
            } else if (random.nextDouble() < tallChance) {
                choices = switch (forestRegionId) {
                    case 0 -> WHITE_BIRCH_GROVE;
                    case 1 -> SAKURA_GROVE;
                    case 2 -> RAINBOW_EUCALYPTUS;
                    case 3 -> REDWOOD_FOREST;
                    default -> MIXED_DECIDUOUS;
                };
            } else {
                choices = switch (forestRegionId) {
                    case 0 -> WHITE_BIRCH_GROVE;
                    case 1 -> SAKURA_GROVE;
                    case 4 -> WILLOW_WETLAND;
                    default -> distance < 1450.0 ? MIDDLE_TREES : OUTER_TREES;
                };
            }
            
            int start = random.nextInt(choices.size());
            for (int choice = 0; choice < Math.min(3, choices.size()); choice++) {
                String featureId = choices.get((start + choice) % choices.size());
                if (placeConfiguredFeature(level, generator, random,
                    new BlockPos(blockX, surfaceY, blockZ), featureId)) break;
            }
        }
    }

    private static void placeMiniGoldenTree(WorldGenLevel level, ChunkAccess chunk, SanctuaryLayout layout,
                                            int minX, int minZ, RandomSource random) {
        int blockX = minX + 7 + random.nextInt(3);
        int blockZ = minZ + 7 + random.nextInt(3);
        double distance = layout.distanceToCenter(blockX, blockZ);
        if (distance < 260.0 || distance > 1850.0) return;
        double chance = distance < 900.0 ? 0.006 : distance < 1450.0 ? 0.0025 : 0.0012;
        if (random.nextDouble() >= chance || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
            || layout.riverStrength(blockX, blockZ) > 0.0 || layout.trailStrength(blockX, blockZ) > 0.0) return;
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
        if (!isGentleSurface(level, blockX, surfaceY, blockZ, 3)) return;
        int height = distance < 900.0 ? 18 + random.nextInt(28) : 12 + random.nextInt(22);
        if (surfaceY + height + 9 >= level.getMaxBuildHeight()) return;
        for (int offsetY = 0; offsetY <= height + 4; offsetY++) {
            BlockState state = level.getBlockState(new BlockPos(blockX, surfaceY + offsetY, blockZ));
            if (!state.isAir() && !state.is(Blocks.SHORT_GRASS) && !state.is(Blocks.FERN)) return;
        }
        buildMiniGoldenTree(level, chunk, new BlockPos(blockX, surfaceY, blockZ), height, random);
    }

    private static void buildMiniGoldenTree(WorldGenLevel level, ChunkAccess chunk, BlockPos base, int height,
                                            RandomSource random) {
        boolean thick = height >= 30;
        for (int offsetY = 0; offsetY < height; offsetY++) {
            BlockState trunk = offsetY % 9 == 5 ? Blocks.CALCITE.defaultBlockState()
                : offsetY % 13 == 9 ? Blocks.OCHRE_FROGLIGHT.defaultBlockState()
                : Blocks.STRIPPED_BIRCH_LOG.defaultBlockState();
            setChunkBlock(level, chunk, base.offset(0, offsetY, 0), trunk);
            if (thick) {
                setChunkBlock(level, chunk, base.offset(1, offsetY, 0), trunk);
                setChunkBlock(level, chunk, base.offset(0, offsetY, 1), trunk);
                setChunkBlock(level, chunk, base.offset(1, offsetY, 1), trunk);
            }
        }
        BlockPos crown = base.above(height - 3);
        int branchCount = 5 + random.nextInt(4);
        for (int branch = 0; branch < branchCount; branch++) {
            double angle = branch * Math.PI * 2.0 / branchCount + random.nextDouble() * 0.45;
            int length = 4 + random.nextInt(4);
            int rise = 1 + random.nextInt(4);
            BlockPos tip = crown.offset(
                (int)Math.round(Math.cos(angle) * length),
                rise,
                (int)Math.round(Math.sin(angle) * length)
            );
            placeBranch(level, chunk, crown, tip);
            placeGoldenCanopy(level, chunk, tip, 3 + random.nextInt(3), random);
        }
        placeGoldenCanopy(level, chunk, base.above(height), 4 + random.nextInt(3), random);
    }

    private static void placeBranch(WorldGenLevel level, ChunkAccess chunk, BlockPos start, BlockPos end) {
        int deltaX = end.getX() - start.getX();
        int deltaY = end.getY() - start.getY();
        int deltaZ = end.getZ() - start.getZ();
        int steps = Math.max(Math.abs(deltaX), Math.max(Math.abs(deltaY), Math.abs(deltaZ)));
        Direction.Axis axis = Math.abs(deltaY) >= Math.max(Math.abs(deltaX), Math.abs(deltaZ))
            ? Direction.Axis.Y : Math.abs(deltaX) >= Math.abs(deltaZ) ? Direction.Axis.X : Direction.Axis.Z;
        BlockState log = Blocks.STRIPPED_BIRCH_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
        for (int step = 0; step <= steps; step++) {
            double progress = step / (double)Math.max(steps, 1);
            BlockPos position = new BlockPos(
                (int)Math.round(start.getX() + deltaX * progress),
                (int)Math.round(start.getY() + deltaY * progress),
                (int)Math.round(start.getZ() + deltaZ * progress)
            );
            setChunkBlock(level, chunk, position, log);
        }
    }

    private static void placeGoldenCanopy(WorldGenLevel level, ChunkAccess chunk, BlockPos center, int radius,
                                          RandomSource random) {
        for (int offsetX = -radius; offsetX <= radius; offsetX++) {
            for (int offsetY = -radius / 2; offsetY <= radius / 2 + 1; offsetY++) {
                for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                    double distance = offsetX * offsetX + offsetZ * offsetZ + offsetY * offsetY * 2.4;
                    if (distance > radius * radius + random.nextDouble() * 2.5) continue;
                    BlockState state;
                    double roll = random.nextDouble();
                    if (roll < 0.035) state = Blocks.OCHRE_FROGLIGHT.defaultBlockState();
                    else if (roll < 0.17) state = Blocks.HONEYCOMB_BLOCK.defaultBlockState();
                    else if (roll < 0.24) state = Blocks.YELLOW_STAINED_GLASS.defaultBlockState();
                    else {
                        state = (roll < 0.62 ? Blocks.FLOWERING_AZALEA_LEAVES : Blocks.AZALEA_LEAVES)
                            .defaultBlockState().setValue(BlockStateProperties.PERSISTENT, true);
                    }
                    BlockPos position = center.offset(offsetX, offsetY, offsetZ);
                    if (level.getBlockState(position).isAir()) setChunkBlock(level, chunk, position, state);
                }
            }
        }
    }

    private static void placeFlowerField(WorldGenLevel level, SanctuaryLayout layout, int minX, int minZ,
                                         RandomSource random) {
        double centerStrength = layout.flowerFieldStrength(minX + 8, minZ + 8);
        // v2: 密度翻倍
        int attempts = centerStrength > 0.58 ? 92 : centerStrength > 0.24 ? 64
            : centerStrength > 0.08 ? 36 : 12;
        for (int attempt = 0; attempt < attempts; attempt++) {
            int blockX = minX + random.nextInt(16);
            int blockZ = minZ + random.nextInt(16);
            if (!layout.contains(blockX, blockZ)
                || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                || layout.trailStrength(blockX, blockZ) > 0.12
                || layout.riverStrength(blockX, blockZ) > 0.04) continue;
            double strength = layout.flowerFieldStrength(blockX, blockZ);
            // v2: 通过率提高
            if (strength <= 0.02 || random.nextDouble() >= 0.18 + strength * 0.82) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            if (!isGentleSurface(level, blockX, surfaceY, blockZ, 3)) continue;
            BlockPos position = new BlockPos(blockX, surfaceY, blockZ);
            if (!level.getBlockState(position).isAir()) continue;
            Block flower = block(FLOWER_FIELD_PLANTS.get(random.nextInt(FLOWER_FIELD_PLANTS.size()))).orElse(null);
            if (flower == null || flower instanceof DoublePlantBlock) continue;
            BlockState state = flower.defaultBlockState();
            if (state.canSurvive(level, position)) level.setBlock(position, state, 2);
        }
    }

    private static void placeGroundDecoration(WorldGenLevel level, SanctuaryLayout layout, int minX, int minZ,
                                               RandomSource random) {
        double centerDistance = layout.distanceToCenter(minX + 8, minZ + 8);
        // v2: 密度提升
        int attempts = centerDistance < 560.0 ? 52 : centerDistance < 1450.0 ? 82 : 96;
        SanctuaryLayout.LandscapeZone centerZone = layout.landscapeZone(minX + 8, minZ + 8);
        if (centerZone == SanctuaryLayout.LandscapeZone.FLOWER_MEADOW) attempts += 52;
        else if (centerZone == SanctuaryLayout.LandscapeZone.GROVE) attempts += 16;
        else if (centerZone == SanctuaryLayout.LandscapeZone.ROCKY_SLOPE) attempts -= 24;
        for (int attempt = 0; attempt < attempts; attempt++) {
            int blockX = minX + random.nextInt(16);
            int blockZ = minZ + random.nextInt(16);
            if (!layout.contains(blockX, blockZ)
                || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                || layout.trailStrength(blockX, blockZ) > 0.12) continue;
            double riverStrength = layout.riverStrength(blockX, blockZ);
            if (riverStrength > 0.0) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            BlockPos position = new BlockPos(blockX, surfaceY, blockZ);
            if (!level.getBlockState(position).isAir()) continue;
            SanctuaryLayout.LandscapeZone zone = layout.dryLandscapeZone(blockX, blockZ);
            List<String> choices = centerDistance < 560.0 ? CORE_PLANTS
                : zone == SanctuaryLayout.LandscapeZone.GROVE ? GROVE_PLANTS
                : zone == SanctuaryLayout.LandscapeZone.FLOWER_MEADOW ? FLOWER_FIELD_PLANTS : MEADOW_PLANTS;
            Block plant = block(choices.get(random.nextInt(choices.size()))).orElse(null);
            if (plant == null || plant instanceof DoublePlantBlock) continue;
            BlockState state = plant.defaultBlockState();
            if (state.canSurvive(level, position)) level.setBlock(position, state, 2);
        }
        // v2: 新增地被层
        placeGroundCover(level, layout, minX, minZ, random);
    }

    // v2 新增：地被层装饰
    private static void placeGroundCover(WorldGenLevel level, SanctuaryLayout layout, int minX, int minZ,
                                         RandomSource random) {
        double centerDistance = layout.distanceToCenter(minX + 8, minZ + 8);
        int attempts = centerDistance < 700.0 ? 24 : centerDistance < 1450.0 ? 36 : 28;
        for (int attempt = 0; attempt < attempts; attempt++) {
            int blockX = minX + random.nextInt(16);
            int blockZ = minZ + random.nextInt(16);
            if (!layout.contains(blockX, blockZ)
                || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
                || layout.trailStrength(blockX, blockZ) > 0.12) continue;
            double riverStrength = layout.riverStrength(blockX, blockZ);
            if (riverStrength > 0.0) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            BlockPos position = new BlockPos(blockX, surfaceY, blockZ);
            if (!level.getBlockState(position).isAir()) continue;
            double coverRoll = random.nextDouble();
            BlockState cover;
            if (coverRoll < 0.25) {
                cover = Blocks.MOSS_CARPET.defaultBlockState();
            } else if (coverRoll < 0.45) {
                cover = Blocks.SHORT_GRASS.defaultBlockState();
            } else if (coverRoll < 0.60) {
                cover = Blocks.FERN.defaultBlockState();
            } else if (coverRoll < 0.70) {
                cover = Blocks.AZALEA.defaultBlockState();
            } else if (coverRoll < 0.78) {
                cover = Blocks.FLOWERING_AZALEA.defaultBlockState();
            } else {
                continue;
            }
            if (cover.canSurvive(level, position)) {
                level.setBlock(position, cover, 2);
            }
        }
    }

    private static void placeRiverDecoration(WorldGenLevel level, ChunkAccess chunk, SanctuaryRuntime.Context context,
                                               int minX, int minZ, RandomSource random) {
        for (int attempt = 0; attempt < 12; attempt++) {
            int blockX = minX + random.nextInt(16);
            int blockZ = minZ + random.nextInt(16);
            double strength = context.riverStrength(blockX, blockZ);
            if (strength <= 0.0) continue;
            if (!context.externalHydrologyAt(blockX, blockZ)
                && context.layout().riverTunnelStrength(blockX, blockZ, level.getSeaLevel())
                    > SanctuaryLayout.RIVER_TUNNEL_THRESHOLD) continue;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            if (strength <= SanctuaryLayout.RIVER_WATER_THRESHOLD) continue;
            BlockPos waterSurface = new BlockPos(blockX, surfaceY, blockZ);
            if (level.getBlockState(waterSurface.below()).getFluidState().isEmpty()) continue;
            double decoration = random.nextDouble();
            double floatingPlantChance = context.externalHydrologyAt(blockX, blockZ) ? 0.10 : 0.22;
            if (decoration < floatingPlantChance && level.getBlockState(waterSurface).isAir()) {
                Block plant = block(WATER_PLANTS.get(random.nextInt(WATER_PLANTS.size()))).orElse(null);
                if (plant != null && !(plant instanceof DoublePlantBlock)) {
                    BlockState state = plant.defaultBlockState();
                    if (state.canSurvive(level, waterSurface)) level.setBlock(waterSurface, state, 2);
                }
            } else if (decoration < 0.78) {
                int floorY = riverFloorY(level, blockX, surfaceY, blockZ);
                BlockPos underwater = new BlockPos(blockX, floorY + 1, blockZ);
                Block plant = block(random.nextBoolean() ? "minecraft:seagrass" : "biomesoplenty:watergrass")
                    .orElse(Blocks.SEAGRASS);
                BlockState state = plant.defaultBlockState();
                if (state.canSurvive(level, underwater)) level.setBlock(underwater, state, 2);
            } else if (decoration < 0.88 && strength > 0.42) {
                int floorY = riverFloorY(level, blockX, surfaceY, blockZ);
                BlockState accent = random.nextInt(4) == 0 ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                    : random.nextBoolean() ? Blocks.CLAY.defaultBlockState() : Blocks.GRAVEL.defaultBlockState();
                setChunkBlock(level, chunk, new BlockPos(blockX, floorY, blockZ), accent);
            }
        }
    }

    private static int riverFloorY(WorldGenLevel level, int blockX, int waterSurfaceY, int blockZ) {
        int floorY = waterSurfaceY - 1;
        BlockPos.MutableBlockPos search = new BlockPos.MutableBlockPos(blockX, floorY, blockZ);
        while (floorY > level.getMinBuildHeight() + 1
            && !level.getBlockState(search.setY(floorY)).getFluidState().isEmpty()) {
            floorY--;
        }
        return floorY;
    }

    private static void placeMossyRocks(WorldGenLevel level, ChunkAccess chunk, SanctuaryLayout layout,
                                        int minX, int minZ, RandomSource random) {
        double distance = layout.distanceToCenter(minX + 8, minZ + 8);
        if (distance < 900.0 || random.nextInt(distance > 1900.0 ? 12 : 24) != 0) return;
        int blockX = minX + 4 + random.nextInt(8);
        int blockZ = minZ + 4 + random.nextInt(8);
        if (layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
            || layout.riverStrength(blockX, blockZ) > 0.0 || layout.trailStrength(blockX, blockZ) > 0.0) return;
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
        BlockPos base = new BlockPos(blockX, surfaceY, blockZ);
        int radius = 1 + random.nextInt(2);
        for (int offsetX = -radius; offsetX <= radius; offsetX++) {
            for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                if (offsetX * offsetX + offsetZ * offsetZ > radius * radius + 1) continue;
                BlockState state = random.nextBoolean() ? Blocks.MOSSY_COBBLESTONE.defaultBlockState()
                    : Blocks.MOSS_BLOCK.defaultBlockState();
                BlockPos position = base.offset(offsetX, random.nextInt(2), offsetZ);
                if (level.getBlockState(position).isAir()) setChunkBlock(level, chunk, position, state);
            }
        }
    }

    private static void placeNaturalLandmark(WorldGenLevel level, ChunkAccess chunk, SanctuaryLayout layout,
                                             int minX, int minZ, RandomSource random) {
        if (random.nextInt(700) != 0) return;
        int blockX = minX + 8;
        int blockZ = minZ + 8;
        double distance = layout.distanceToCenter(blockX, blockZ);
        if (distance < 620.0 || distance > 1980.0
            || layout.fieldKind(blockX, blockZ) != SanctuaryLayout.FieldKind.NONE
            || layout.riverStrength(blockX, blockZ) > 0.0
            || layout.trailStrength(blockX, blockZ) > 0.0) return;
        int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
        if (!isGentleSurface(level, blockX, surfaceY, blockZ, 4)) return;
        BlockPos center = new BlockPos(blockX, surfaceY, blockZ);
        switch (random.nextInt(4)) {
            case 0 -> buildStoneCircle(level, chunk, center, random);
            case 1 -> buildFallenLog(level, chunk, center, random);
            case 2 -> buildBoulderCluster(level, chunk, center, random);
            default -> buildSmallRuin(level, chunk, center, random);
        }
    }

    private static void buildStoneCircle(WorldGenLevel level, ChunkAccess chunk, BlockPos center,
                                         RandomSource random) {
        int radius = 3 + random.nextInt(2);
        int stones = 8 + random.nextInt(4);
        for (int stone = 0; stone < stones; stone++) {
            double angle = stone * Math.PI * 2.0 / stones + random.nextDouble() * 0.18;
            int offsetX = (int)Math.round(Math.cos(angle) * radius);
            int offsetZ = (int)Math.round(Math.sin(angle) * radius);
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                center.getX() + offsetX, center.getZ() + offsetZ);
            BlockState state = stone % 4 == 0 ? Blocks.CALCITE.defaultBlockState()
                : random.nextBoolean() ? Blocks.MOSSY_COBBLESTONE.defaultBlockState() : Blocks.COBBLESTONE.defaultBlockState();
            setChunkBlock(level, chunk, new BlockPos(center.getX() + offsetX, surfaceY, center.getZ() + offsetZ), state);
            if (stone % 5 == 0) {
                setChunkBlock(level, chunk,
                    new BlockPos(center.getX() + offsetX, surfaceY + 1, center.getZ() + offsetZ), state);
            }
        }
    }

    private static void buildFallenLog(WorldGenLevel level, ChunkAccess chunk, BlockPos center,
                                       RandomSource random) {
        Direction.Axis axis = random.nextBoolean() ? Direction.Axis.X : Direction.Axis.Z;
        int length = 5 + random.nextInt(4);
        BlockState log = Blocks.STRIPPED_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis);
        for (int step = -length / 2; step <= length / 2; step++) {
            int blockX = center.getX() + (axis == Direction.Axis.X ? step : 0);
            int blockZ = center.getZ() + (axis == Direction.Axis.Z ? step : 0);
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
            setChunkBlock(level, chunk, new BlockPos(blockX, surfaceY, blockZ), log);
            if (Math.floorMod(step, 3) == 0) {
                BlockPos moss = new BlockPos(blockX, surfaceY + 1, blockZ);
                if (level.getBlockState(moss).isAir()) setChunkBlock(level, chunk, moss, Blocks.MOSS_CARPET.defaultBlockState());
            }
        }
    }

    private static void buildBoulderCluster(WorldGenLevel level, ChunkAccess chunk, BlockPos center,
                                            RandomSource random) {
        for (int boulder = 0; boulder < 5 + random.nextInt(4); boulder++) {
            int offsetX = random.nextInt(7) - 3;
            int offsetZ = random.nextInt(7) - 3;
            int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                center.getX() + offsetX, center.getZ() + offsetZ);
            BlockState state = boulder % 3 == 0 ? Blocks.CALCITE.defaultBlockState()
                : random.nextBoolean() ? Blocks.ANDESITE.defaultBlockState() : Blocks.MOSSY_COBBLESTONE.defaultBlockState();
            setChunkBlock(level, chunk,
                new BlockPos(center.getX() + offsetX, surfaceY, center.getZ() + offsetZ), state);
        }
    }

    private static void buildSmallRuin(WorldGenLevel level, ChunkAccess chunk, BlockPos center,
                                       RandomSource random) {
        for (int offsetX = -2; offsetX <= 2; offsetX++) {
            for (int offsetZ = -2; offsetZ <= 2; offsetZ++) {
                if (Math.abs(offsetX) != 2 && Math.abs(offsetZ) != 2) continue;
                if (random.nextDouble() < 0.38) continue;
                int blockX = center.getX() + offsetX;
                int blockZ = center.getZ() + offsetZ;
                int surfaceY = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, blockX, blockZ);
                BlockState state = random.nextBoolean() ? Blocks.MOSSY_STONE_BRICKS.defaultBlockState()
                    : Blocks.CRACKED_STONE_BRICKS.defaultBlockState();
                setChunkBlock(level, chunk, new BlockPos(blockX, surfaceY, blockZ), state);
                if ((offsetX == -2 || offsetX == 2) && (offsetZ == -2 || offsetZ == 2)
                    && random.nextBoolean()) {
                    setChunkBlock(level, chunk, new BlockPos(blockX, surfaceY + 1, blockZ), state);
                }
            }
        }
    }

    private static boolean isGentleSurface(WorldGenLevel level, int blockX, int surfaceY, int blockZ,
                                           int maximumDifference) {
        int minimum = surfaceY;
        int maximum = surfaceY;
        for (int offsetX = -3; offsetX <= 3; offsetX += 3) {
            for (int offsetZ = -3; offsetZ <= 3; offsetZ += 3) {
                int sample = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    blockX + offsetX, blockZ + offsetZ);
                minimum = Math.min(minimum, sample);
                maximum = Math.max(maximum, sample);
            }
        }
        return maximum - minimum <= maximumDifference;
    }

    private static boolean placeConfiguredFeature(WorldGenLevel level, ChunkGenerator generator,
                                                  RandomSource random, BlockPos position, String id) {
        HolderLookup.RegistryLookup<ConfiguredFeature<?, ?>> lookup =
            level.registryAccess().lookupOrThrow(Registries.CONFIGURED_FEATURE);
        ResourceKey<ConfiguredFeature<?, ?>> key = ResourceKey.create(
            Registries.CONFIGURED_FEATURE, ResourceLocation.parse(id)
        );
        Optional<Holder.Reference<ConfiguredFeature<?, ?>>> feature = lookup.get(key);
        return feature.isPresent() && feature.get().value().place(level, generator, random, position);
    }

    private static Optional<Block> block(String id) {
        return BuiltInRegistries.BLOCK.getOptional(ResourceLocation.parse(id));
    }

    private static void setChunkBlock(WorldGenLevel level, ChunkAccess chunk, BlockPos position, BlockState state) {
        if (position.getX() < chunk.getPos().getMinBlockX() || position.getX() > chunk.getPos().getMaxBlockX()
            || position.getZ() < chunk.getPos().getMinBlockZ() || position.getZ() > chunk.getPos().getMaxBlockZ()) {
            return;
        }
        level.setBlock(position, state, 2);
    }

    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        value ^= value >>> 27;
        value *= 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }
}
