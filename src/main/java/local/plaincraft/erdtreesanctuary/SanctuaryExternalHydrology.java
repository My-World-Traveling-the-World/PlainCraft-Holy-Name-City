package local.plaincraft.erdtreesanctuary;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class SanctuaryExternalHydrology {
    public static final int SEARCH_RADIUS = 4200;
    private static final Logger LOGGER = LoggerFactory.getLogger("plaincraft_erdtree_sanctuary/external_hydrology");
    private static final int OUTLET_RADIUS = 2470;
    private static final int OUTLET_SAMPLES = 720;
    private static final int MAX_ROUTES = 4;
    private static final int MIN_ROUTES = 2;
    private static final SanctuaryExternalHydrology EMPTY = new SanctuaryExternalHydrology(new Route[0]);

    private final Route[] routes;

    private SanctuaryExternalHydrology(Route[] routes) {
        this.routes = routes;
    }

    public static SanctuaryExternalHydrology empty() {
        return EMPTY;
    }

    public static SanctuaryExternalHydrology plan(ServerLevel level, SanctuaryLayout layout) {
        long started = System.nanoTime();
        try {
            SanctuaryExternalHydrology result = planInternal(level, layout);
            LOGGER.info("Golden Erdtree external hydrology ready in {} ms with {} connector(s): {}",
                (System.nanoTime() - started) / 1_000_000L, result.routeCount(), result.describeRoutes());
            return result;
        } catch (Throwable failure) {
            if (failure instanceof VirtualMachineError virtualMachineError) throw virtualMachineError;
            LOGGER.error("Golden Erdtree external river planning failed; keeping the safe sanctuary-edge deltas.", failure);
            return EMPTY;
        }
    }

    private static SanctuaryExternalHydrology planInternal(ServerLevel level, SanctuaryLayout layout) {
        ChunkGenerator generator = level.getChunkSource().getGenerator();
        BiomeSource biomeSource = generator.getBiomeSource();
        Climate.Sampler sampler = level.getChunkSource().randomState().sampler();
        RandomState randomState = level.getChunkSource().randomState();
        HeightCache heights = new HeightCache(level, generator, randomState);
        List<Outlet> outlets = detectOutlets(layout, level.getSeaLevel());
        List<Target> naturalTargets = new ArrayList<>();
        for (Outlet outlet : outlets) {
            Target target = findNaturalTarget(level, biomeSource, sampler, heights, layout, outlet);
            if (target != null) naturalTargets.add(target);
        }
        naturalTargets.sort(Comparator.comparingDouble(Target::score));
        List<Route> routes = new ArrayList<>();
        for (Target target : naturalTargets) {
            if (routes.size() >= MAX_ROUTES || overlapsTarget(routes, target, 640.0)) continue;
            routes.add(buildRoute(level, biomeSource, sampler, heights, layout, target));
        }
        if (routes.size() < MIN_ROUTES) {
            for (Outlet outlet : outlets) {
                if (routes.size() >= MIN_ROUTES || usesOutlet(routes, outlet)) continue;
                Target fallback = findLowlandDelta(level, biomeSource, sampler, heights, layout, outlet);
                if (fallback == null || overlapsTarget(routes, fallback, 720.0)) continue;
                routes.add(buildRoute(level, biomeSource, sampler, heights, layout, fallback));
            }
        }
        return routes.isEmpty() ? EMPTY : new SanctuaryExternalHydrology(routes.toArray(Route[]::new));
    }

    public int routeCount() {
        return routes.length;
    }

    public boolean intersectsChunk(int minBlockX, int minBlockZ) {
        int maxBlockX = minBlockX + 15;
        int maxBlockZ = minBlockZ + 15;
        for (Route route : routes) {
            if (route.intersects(minBlockX, minBlockZ, maxBlockX, maxBlockZ)) return true;
        }
        return false;
    }

    public double strength(int blockX, int blockZ) {
        double best = 0.0;
        for (Route route : routes) {
            if (!route.near(blockX, blockZ)) continue;
            best = Math.max(best, route.strength(blockX, blockZ));
        }
        return best;
    }

    public int waterLevel(int blockX, int blockZ, int seaLevel) {
        Route bestRoute = null;
        double bestStrength = 0.0;
        for (Route route : routes) {
            if (!route.near(blockX, blockZ)) continue;
            double strength = route.strength(blockX, blockZ);
            if (strength > bestStrength) {
                bestStrength = strength;
                bestRoute = route;
            }
        }
        return bestRoute == null ? seaLevel : bestRoute.waterLevel(blockX, blockZ);
    }

    public int targetSurfaceTop(int blockX, int blockZ, int seaLevel, int originalTop) {
        double strength = strength(blockX, blockZ);
        if (strength <= 0.0) return originalTop;
        int waterLevel = waterLevel(blockX, blockZ, seaLevel);
        int bedTop = waterLevel - 2 - (int)Math.round(strength * 3.0);
        double valley = SanctuaryLayout.smoothstepValue(Mth.clamp(strength / 0.52, 0.0, 1.0));
        int carved = (int)Math.round(originalTop + (bedTop - originalTop) * valley);
        return Math.min(originalTop, carved);
    }

    public int foundationY(int blockX, int blockZ, int targetTop, int minimumY) {
        if (strength(blockX, blockZ) <= 0.0) return targetTop - 4;
        return Mth.clamp(targetTop - 9, minimumY, targetTop - 4);
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        ListTag routeTags = new ListTag();
        for (Route route : routes) routeTags.add(route.save());
        tag.put("Routes", routeTags);
        return tag;
    }

    public static SanctuaryExternalHydrology load(CompoundTag tag) {
        ListTag routeTags = tag.getList("Routes", Tag.TAG_COMPOUND);
        if (routeTags.isEmpty()) return EMPTY;
        List<Route> routes = new ArrayList<>();
        for (int index = 0; index < routeTags.size(); index++) {
            Route route = Route.load(routeTags.getCompound(index));
            if (route != null) routes.add(route);
        }
        return routes.isEmpty() ? EMPTY : new SanctuaryExternalHydrology(routes.toArray(Route[]::new));
    }

    private String describeRoutes() {
        if (routes.length == 0) return "none";
        StringBuilder description = new StringBuilder();
        for (int index = 0; index < routes.length; index++) {
            if (index > 0) description.append(", ");
            Route route = routes[index];
            description.append(route.targetKind).append('@').append(route.targetBiome)
                .append('(').append(route.x[route.x.length - 1]).append(',')
                .append(route.z[route.z.length - 1]).append(')');
        }
        return description.toString();
    }

    private static List<Outlet> detectOutlets(SanctuaryLayout layout, int seaLevel) {
        double[] strengths = new double[OUTLET_SAMPLES];
        for (int sample = 0; sample < OUTLET_SAMPLES; sample++) {
            double angle = sample * Math.PI * 2.0 / OUTLET_SAMPLES;
            int blockX = layout.centerX() + (int)Math.round(Math.cos(angle) * OUTLET_RADIUS);
            int blockZ = layout.centerZ() + (int)Math.round(Math.sin(angle) * OUTLET_RADIUS);
            strengths[sample] = layout.riverStrength(blockX, blockZ);
        }
        List<Outlet> candidates = new ArrayList<>();
        for (int sample = 0; sample < OUTLET_SAMPLES; sample++) {
            double strength = strengths[sample];
            if (strength < 0.58) continue;
            boolean maximum = true;
            for (int offset = -4; offset <= 4; offset++) {
                if (offset == 0) continue;
                int neighbor = Math.floorMod(sample + offset, OUTLET_SAMPLES);
                if (strengths[neighbor] > strength) {
                    maximum = false;
                    break;
                }
            }
            if (!maximum) continue;
            double angle = sample * Math.PI * 2.0 / OUTLET_SAMPLES;
            int blockX = layout.centerX() + (int)Math.round(Math.cos(angle) * OUTLET_RADIUS);
            int blockZ = layout.centerZ() + (int)Math.round(Math.sin(angle) * OUTLET_RADIUS);
            candidates.add(new Outlet(blockX, blockZ, angle, strength,
                layout.riverWaterLevel(blockX, blockZ, seaLevel)));
        }
        candidates.sort(Comparator.comparingDouble(Outlet::strength).reversed());
        List<Outlet> outlets = new ArrayList<>();
        for (Outlet candidate : candidates) {
            boolean separated = true;
            for (Outlet existing : outlets) {
                if (Math.hypot(candidate.x - existing.x, candidate.z - existing.z) < 420.0) {
                    separated = false;
                    break;
                }
            }
            if (separated) outlets.add(candidate);
            if (outlets.size() >= 12) break;
        }
        return outlets;
    }

    private static Target findNaturalTarget(ServerLevel level, BiomeSource biomeSource, Climate.Sampler sampler,
                                            HeightCache heights, SanctuaryLayout layout, Outlet outlet) {
        Target best = null;
        int seaLevel = level.getSeaLevel();
        for (int radius = 2820; radius <= SEARCH_RADIUS; radius += 96) {
            for (int angleStep = -12; angleStep <= 12; angleStep++) {
                double angleOffset = angleStep * 0.055;
                double angle = outlet.angle + angleOffset;
                int blockX = layout.centerX() + (int)Math.round(Math.cos(angle) * radius);
                int blockZ = layout.centerZ() + (int)Math.round(Math.sin(angle) * radius);
                Holder<Biome> biome = sampleBiome(biomeSource, sampler, blockX, seaLevel, blockZ);
                String biomeId = biomeId(biome);
                if (!isRiverLike(biomeId)) continue;
                int top = heights.top(blockX, blockZ);
                if (top > seaLevel + 30 || top > outlet.startWater + 2) continue;
                double routeLength = Math.hypot(blockX - outlet.x, blockZ - outlet.z);
                double score = routeLength + Math.abs(angleOffset) * 520.0
                    + Math.max(0, top - seaLevel - 3) * 28.0 + Math.abs(top - seaLevel) * 2.5;
                Target candidate = new Target(outlet, blockX, blockZ, top, score, true, biomeId);
                if (best == null || candidate.score < best.score) best = candidate;
            }
        }
        if (best == null) return null;
        Target refined = best;
        for (int offsetX = -96; offsetX <= 96; offsetX += 32) {
            for (int offsetZ = -96; offsetZ <= 96; offsetZ += 32) {
                int blockX = best.x + offsetX;
                int blockZ = best.z + offsetZ;
                Holder<Biome> biome = sampleBiome(biomeSource, sampler, blockX, seaLevel, blockZ);
                String biomeId = biomeId(biome);
                if (!isRiverLike(biomeId)) continue;
                int top = heights.top(blockX, blockZ);
                if (top > outlet.startWater + 2) continue;
                double score = Math.hypot(blockX - outlet.x, blockZ - outlet.z)
                    + Math.max(0, top - seaLevel - 3) * 30.0 + Math.abs(top - seaLevel) * 2.5;
                if (score < refined.score) {
                    refined = new Target(outlet, blockX, blockZ, top, score, true, biomeId);
                }
            }
        }
        return refined;
    }

    private static Target findLowlandDelta(ServerLevel level, BiomeSource biomeSource, Climate.Sampler sampler,
                                           HeightCache heights, SanctuaryLayout layout, Outlet outlet) {
        Target best = null;
        int seaLevel = level.getSeaLevel();
        for (int radius = 2860; radius <= 3440; radius += 96) {
            for (int angleStep = -7; angleStep <= 7; angleStep++) {
                double angleOffset = angleStep * 0.07;
                double angle = outlet.angle + angleOffset;
                int blockX = layout.centerX() + (int)Math.round(Math.cos(angle) * radius);
                int blockZ = layout.centerZ() + (int)Math.round(Math.sin(angle) * radius);
                int top = heights.top(blockX, blockZ);
                if (top > seaLevel + 9) continue;
                String biomeId = biomeId(sampleBiome(biomeSource, sampler, blockX, seaLevel, blockZ));
                double score = Math.hypot(blockX - outlet.x, blockZ - outlet.z)
                    + Math.abs(angleOffset) * 420.0 + Math.max(0, top - seaLevel) * 42.0;
                Target candidate = new Target(outlet, blockX, blockZ, top, score, false, biomeId);
                if (best == null || candidate.score < best.score) best = candidate;
            }
        }
        return best;
    }

    private static Route buildRoute(ServerLevel level, BiomeSource biomeSource, Climate.Sampler sampler,
                                    HeightCache heights, SanctuaryLayout layout, Target target) {
        Outlet outlet = target.outlet;
        double directX = target.x - outlet.x;
        double directZ = target.z - outlet.z;
        double directLength = Math.hypot(directX, directZ);
        double normalX = -directZ / directLength;
        double normalZ = directX / directLength;
        int pointCount = Math.max(5, (int)Math.ceil(directLength / 96.0) + 1);
        int[] pointsX = new int[pointCount];
        int[] pointsZ = new int[pointCount];
        pointsX[0] = outlet.x;
        pointsZ[0] = outlet.z;
        pointsX[pointCount - 1] = target.x;
        pointsZ[pointCount - 1] = target.z;
        double previousOffset = 0.0;
        int seaLevel = level.getSeaLevel();
        for (int point = 1; point < pointCount - 1; point++) {
            double progress = point / (double)(pointCount - 1);
            double baseX = outlet.x + directX * progress;
            double baseZ = outlet.z + directZ * progress;
            double maximumOffset = Math.sin(progress * Math.PI) * 360.0;
            double expectedTop = outlet.startWater + (target.top - outlet.startWater) * progress;
            double bestCost = Double.POSITIVE_INFINITY;
            double bestOffset = previousOffset;
            int bestX = (int)Math.round(baseX);
            int bestZ = (int)Math.round(baseZ);
            for (int offsetStep = -6; offsetStep <= 6; offsetStep++) {
                double offset = Mth.clamp(previousOffset + offsetStep * 48.0, -maximumOffset, maximumOffset);
                int blockX = (int)Math.round(baseX + normalX * offset);
                int blockZ = (int)Math.round(baseZ + normalZ * offset);
                int top = heights.top(blockX, blockZ);
                String biomeId = biomeId(sampleBiome(biomeSource, sampler, blockX, seaLevel, blockZ));
                double heightCost = Math.abs(top - expectedTop) * 2.4
                    + Math.max(0.0, top - expectedTop) * 7.5;
                double movementCost = Math.abs(offset - previousOffset) * 0.075 + Math.abs(offset) * 0.008;
                double riverReward = isRiverLike(biomeId) ? 72.0 : 0.0;
                double cost = heightCost + movementCost - riverReward;
                if (cost < bestCost) {
                    bestCost = cost;
                    bestOffset = offset;
                    bestX = blockX;
                    bestZ = blockZ;
                }
            }
            pointsX[point] = bestX;
            pointsZ[point] = bestZ;
            previousOffset = bestOffset;
        }
        smooth(pointsX, pointsZ, 2);
        int targetWater = Mth.clamp(target.top, seaLevel - 4, outlet.startWater);
        double startWidth = 28.0 + outlet.strength * 8.0;
        double endWidth = target.naturalRiver ? 21.0 : 28.0;
        return new Route(pointsX, pointsZ, outlet.startWater, targetWater, startWidth, endWidth,
            target.naturalRiver ? "river" : "lowland_delta", target.biomeId);
    }

    private static void smooth(int[] pointsX, int[] pointsZ, int passes) {
        for (int pass = 0; pass < passes; pass++) {
            int[] sourceX = pointsX.clone();
            int[] sourceZ = pointsZ.clone();
            for (int point = 1; point < pointsX.length - 1; point++) {
                pointsX[point] = (int)Math.round(sourceX[point - 1] * 0.25
                    + sourceX[point] * 0.5 + sourceX[point + 1] * 0.25);
                pointsZ[point] = (int)Math.round(sourceZ[point - 1] * 0.25
                    + sourceZ[point] * 0.5 + sourceZ[point + 1] * 0.25);
            }
        }
    }

    private static Holder<Biome> sampleBiome(BiomeSource biomeSource, Climate.Sampler sampler,
                                              int blockX, int blockY, int blockZ) {
        return biomeSource.getNoiseBiome(
            QuartPos.fromBlock(blockX), QuartPos.fromBlock(blockY), QuartPos.fromBlock(blockZ), sampler
        );
    }

    private static String biomeId(Holder<Biome> biome) {
        return biome.unwrapKey().map(key -> key.location().toString()).orElse("unknown");
    }

    private static boolean isRiverLike(String biomeId) {
        String path = biomeId.toLowerCase(Locale.ROOT);
        return path.contains("river") || path.contains("stream") || path.contains("creek")
            || path.contains("brook") || path.contains("delta") || path.contains("waterway")
            || path.contains("lake");
    }

    private static boolean overlapsTarget(List<Route> routes, Target target, double minimumDistance) {
        for (Route route : routes) {
            int last = route.x.length - 1;
            if (Math.hypot(route.x[last] - target.x, route.z[last] - target.z) < minimumDistance) return true;
        }
        return false;
    }

    private static boolean usesOutlet(List<Route> routes, Outlet outlet) {
        for (Route route : routes) {
            if (Math.hypot(route.x[0] - outlet.x, route.z[0] - outlet.z) < 96.0) return true;
        }
        return false;
    }

    private static double smoothstep(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    private record Outlet(int x, int z, double angle, double strength, int startWater) {
    }

    private record Target(Outlet outlet, int x, int z, int top, double score,
                          boolean naturalRiver, String biomeId) {
    }

    private static final class HeightCache {
        private final ServerLevel level;
        private final ChunkGenerator generator;
        private final RandomState randomState;
        private final Map<Long, Integer> heights = new HashMap<>();

        private HeightCache(ServerLevel level, ChunkGenerator generator, RandomState randomState) {
            this.level = level;
            this.generator = generator;
            this.randomState = randomState;
        }

        private int top(int blockX, int blockZ) {
            long key = ((long)blockX << 32) ^ (blockZ & 0xffffffffL);
            return heights.computeIfAbsent(key, ignored -> generator.getBaseHeight(
                blockX, blockZ, Heightmap.Types.WORLD_SURFACE_WG, level, randomState
            ) - 1);
        }
    }

    private static final class Route {
        private final int[] x;
        private final int[] z;
        private final double[] cumulative;
        private final double totalLength;
        private final int startWater;
        private final int targetWater;
        private final double startWidth;
        private final double endWidth;
        private final String targetKind;
        private final String targetBiome;
        private final int minX;
        private final int maxX;
        private final int minZ;
        private final int maxZ;
        private final int margin;

        private Route(int[] x, int[] z, int startWater, int targetWater, double startWidth, double endWidth,
                      String targetKind, String targetBiome) {
            this.x = x;
            this.z = z;
            this.startWater = startWater;
            this.targetWater = targetWater;
            this.startWidth = startWidth;
            this.endWidth = endWidth;
            this.targetKind = targetKind;
            this.targetBiome = targetBiome;
            this.cumulative = new double[x.length];
            int minimumX = x[0];
            int maximumX = x[0];
            int minimumZ = z[0];
            int maximumZ = z[0];
            for (int point = 1; point < x.length; point++) {
                cumulative[point] = cumulative[point - 1]
                    + Math.hypot(x[point] - x[point - 1], z[point] - z[point - 1]);
                minimumX = Math.min(minimumX, x[point]);
                maximumX = Math.max(maximumX, x[point]);
                minimumZ = Math.min(minimumZ, z[point]);
                maximumZ = Math.max(maximumZ, z[point]);
            }
            this.totalLength = Math.max(1.0, cumulative[cumulative.length - 1]);
            int margin = (int)Math.ceil(Math.max(startWidth, endWidth) + 28.0);
            this.margin = margin;
            this.minX = minimumX - margin;
            this.maxX = maximumX + margin;
            this.minZ = minimumZ - margin;
            this.maxZ = maximumZ + margin;
        }

        private boolean near(int blockX, int blockZ) {
            return blockX >= minX && blockX <= maxX && blockZ >= minZ && blockZ <= maxZ;
        }

        private boolean intersects(int minimumX, int minimumZ, int maximumX, int maximumZ) {
            if (maxX < minimumX || minX > maximumX || maxZ < minimumZ || minZ > maximumZ) return false;
            for (int point = 0; point < x.length - 1; point++) {
                int segmentMinX = Math.min(x[point], x[point + 1]) - margin;
                int segmentMaxX = Math.max(x[point], x[point + 1]) + margin;
                int segmentMinZ = Math.min(z[point], z[point + 1]) - margin;
                int segmentMaxZ = Math.max(z[point], z[point + 1]) + margin;
                if (segmentMaxX >= minimumX && segmentMinX <= maximumX
                    && segmentMaxZ >= minimumZ && segmentMinZ <= maximumZ) return true;
            }
            return false;
        }

        private double strength(int blockX, int blockZ) {
            Projection projection = project(blockX, blockZ);
            double width = startWidth + (endWidth - startWidth) * projection.progress;
            double confluence = smoothstep(Mth.clamp((0.20 - projection.progress) / 0.20, 0.0, 1.0));
            width *= 1.0 + confluence * 0.32;
            double channel = smoothstep(Mth.clamp((width + 16.0 - projection.distance) / 32.0, 0.0, 1.0));
            if ("lowland_delta".equals(targetKind)) {
                int last = x.length - 1;
                double deltaDistance = Math.hypot(blockX - x[last], blockZ - z[last]);
                double delta = smoothstep(Mth.clamp((104.0 - deltaDistance) / 76.0, 0.0, 1.0)) * 0.82;
                channel = Math.max(channel, delta);
            }
            return channel;
        }

        private int waterLevel(int blockX, int blockZ) {
            double progress = smoothstep(project(blockX, blockZ).progress);
            return (int)Math.round(startWater + (targetWater - startWater) * progress);
        }

        private Projection project(int blockX, int blockZ) {
            double bestDistanceSquared = Double.POSITIVE_INFINITY;
            double bestProgress = 0.0;
            for (int point = 0; point < x.length - 1; point++) {
                double deltaX = x[point + 1] - x[point];
                double deltaZ = z[point + 1] - z[point];
                double lengthSquared = deltaX * deltaX + deltaZ * deltaZ;
                double local = lengthSquared <= 0.0 ? 0.0 : Mth.clamp(
                    ((blockX - x[point]) * deltaX + (blockZ - z[point]) * deltaZ) / lengthSquared,
                    0.0, 1.0
                );
                double nearestX = x[point] + deltaX * local;
                double nearestZ = z[point] + deltaZ * local;
                double distanceSquared = (blockX - nearestX) * (blockX - nearestX)
                    + (blockZ - nearestZ) * (blockZ - nearestZ);
                if (distanceSquared < bestDistanceSquared) {
                    bestDistanceSquared = distanceSquared;
                    double segmentLength = Math.sqrt(lengthSquared);
                    bestProgress = (cumulative[point] + segmentLength * local) / totalLength;
                }
            }
            return new Projection(Math.sqrt(bestDistanceSquared), Mth.clamp(bestProgress, 0.0, 1.0));
        }

        private CompoundTag save() {
            CompoundTag tag = new CompoundTag();
            int[] points = new int[x.length * 2];
            for (int point = 0; point < x.length; point++) {
                points[point * 2] = x[point];
                points[point * 2 + 1] = z[point];
            }
            tag.putIntArray("Points", points);
            tag.putInt("StartWater", startWater);
            tag.putInt("TargetWater", targetWater);
            tag.putInt("StartWidth", (int)Math.round(startWidth * 100.0));
            tag.putInt("EndWidth", (int)Math.round(endWidth * 100.0));
            tag.putString("TargetKind", targetKind);
            tag.putString("TargetBiome", targetBiome);
            return tag;
        }

        private static Route load(CompoundTag tag) {
            int[] points = tag.getIntArray("Points");
            if (points.length < 4 || points.length % 2 != 0) return null;
            int[] x = new int[points.length / 2];
            int[] z = new int[points.length / 2];
            for (int point = 0; point < x.length; point++) {
                x[point] = points[point * 2];
                z[point] = points[point * 2 + 1];
            }
            return new Route(x, z, tag.getInt("StartWater"), tag.getInt("TargetWater"),
                tag.getInt("StartWidth") / 100.0, tag.getInt("EndWidth") / 100.0,
                tag.getString("TargetKind"), tag.getString("TargetBiome"));
        }
    }

    private record Projection(double distance, double progress) {
    }
}
