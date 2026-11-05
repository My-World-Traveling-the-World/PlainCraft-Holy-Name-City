package local.plaincraft.erdtreesanctuary;

import net.minecraft.util.Mth;
import net.minecraft.world.level.biome.Climate;
import java.util.Map;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

public record SanctuaryLayout(long seed, int centerX, int centerZ) {
    public static final int CORE_CLEARING_RADIUS = 480;
    public static final int BASE_RADIUS = 2000;
    public static final int MAX_RADIUS = 2600;
    public static final int TRANSITION_START_RADIUS = 2000;
    public static final double RIVER_WATER_THRESHOLD = 0.52;
    public static final double RIVER_TUNNEL_THRESHOLD = 0.55;
    public static final int RIVER_AIR_CLEARANCE_BLOCKS = 15;
    public static final int RIVER_WATER_DEPTH_BLOCKS = 10;
    public static final int RIVER_MIN_ROOF_BLOCKS = 4;
    private static final int MIN_RADIUS = 1900;
    private static final long MIN_RADIUS_SQUARED = (long) MIN_RADIUS * MIN_RADIUS;
    private static final long MAX_RADIUS_SQUARED = (long) MAX_RADIUS * MAX_RADIUS;
    private static final int FIELD_COUNT = 8;
    private static final int MAIN_RIVER_COUNT = 2;
    private static final int MID_RIVER_COUNT = 4;
    private static final int CREEK_COUNT = 10;
    private static final int TRIBUTARY_COUNT = 6;
    private static final int HILL_COUNT = 7;
    private static final int OXBOW_COUNT = 2;
    private static final int POND_COUNT = 8;
    private static final double RIVER_OUTER_FADE_START = 2420.0;
    private static final double RIVER_TERRAIN_BLEND_START = 2500.0;
    private static final double TRIBUTARY_TARGET_RADIUS = 2520.0;
    private static final double TRIBUTARY_TUNNEL_RIDGE_HEIGHT = 12.0;
    private static final double TRIBUTARY_TUNNEL_CENTER_BASE = 0.430;
    private static final double TRIBUTARY_TUNNEL_HALF_SPAN = 0.071;
    private static final double TRIBUTARY_TUNNEL_EDGE_FEATHER = 0.006;
    private static final long AUTHORING_TEMPLATE_SEED = 7887246939698452824L;
    private static final double AUTHORED_TUNNEL_RIDGE_HEIGHT = 22.0;
    // v2 新增：地形特征参数
    private static final int RIDGE_COUNT = 5;
    private static final double CLIFF_AMPLITUDE = 14.0;
    private static final double CANYON_AMPLITUDE = 22.0;
    private static final double MESA_AMPLITUDE = 16.0;
    private static final Map<SanctuaryLayout, FieldDescriptor[]> FIELD_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, LakeDescriptor[]> LAKE_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, TributaryDescriptor[]> TRIBUTARY_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, HillDescriptor[]> HILL_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, OxbowDescriptor[]> OXBOW_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, PondDescriptor[]> POND_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, RidgeDescriptor[]> RIDGE_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, CliffDescriptor[]> CLIFF_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, CanyonDescriptor[]> CANYON_CACHE = new ConcurrentHashMap<>();
    private static final Map<SanctuaryLayout, MesaDescriptor[]> MESA_CACHE = new ConcurrentHashMap<>();

    public static SanctuaryLayout select(long seed) {
        return candidate(seed, 0);
    }

    public static SanctuaryLayout select(long seed, Climate.Sampler sampler) {
        SanctuaryLayout best = select(seed);
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int candidate = 0; candidate < 64; candidate++) {
            SanctuaryLayout layout = candidate(seed, candidate);
            double score = climateScore(sampler, layout.centerX, layout.centerZ);
            score += climateScore(sampler, layout.centerX + 1200, layout.centerZ) * 0.35;
            score += climateScore(sampler, layout.centerX - 1200, layout.centerZ) * 0.35;
            score += climateScore(sampler, layout.centerX, layout.centerZ + 1200) * 0.35;
            score += climateScore(sampler, layout.centerX, layout.centerZ - 1200) * 0.35;
            if (score > bestScore) {
                bestScore = score;
                best = layout;
            }
        }
        return best;
    }

    public static SanctuaryLayout candidate(long seed, int candidate) {
        long state = mix(seed ^ 0x455244545245454CL ^ candidate * 0x9E3779B97F4A7C15L);
        double angle = unit(state) * Math.PI * 2.0;
        state = mix(state);
        double distance = Math.sqrt(unit(state)) * 13000.0 + 10000.0;
        int centerX = (int)Math.round(Math.cos(angle) * distance / 512.0) * 512;
        int centerZ = (int)Math.round(Math.sin(angle) * distance / 512.0) * 512;
        return new SanctuaryLayout(seed, centerX, centerZ);
    }

    private static double climateScore(Climate.Sampler sampler, int blockX, int blockZ) {
        Climate.TargetPoint point = sampler.sample(blockX >> 2, 16, blockZ >> 2);
        double continentalness = Climate.unquantizeCoord(point.continentalness());
        double erosion = Climate.unquantizeCoord(point.erosion());
        double weirdness = Climate.unquantizeCoord(point.weirdness());
        double inland = continentalness < -0.12 ? -8.0 : -Math.abs(continentalness - 0.35) * 1.8;
        return inland + erosion * 1.7 - Math.abs(weirdness) * 1.35;
    }

    public double distanceToCenter(int blockX, int blockZ) {
        return Math.hypot(blockX - centerX, blockZ - centerZ);
    }

    public boolean contains(int blockX, int blockZ) {
        long dx = (long) blockX - centerX;
        long dz = (long) blockZ - centerZ;
        if (Math.abs(dx) > MAX_RADIUS || Math.abs(dz) > MAX_RADIUS) {
            return false;
        }
        long distanceSquared = dx * dx + dz * dz;
        if (distanceSquared > MAX_RADIUS_SQUARED) {
            return false;
        }
        return distanceSquared <= MAX_RADIUS_SQUARED;
    }

    public boolean intersectsChunk(int minBlockX, int minBlockZ) {
        int nearestX = Mth.clamp(centerX, minBlockX, minBlockX + 15);
        int nearestZ = Mth.clamp(centerZ, minBlockZ, minBlockZ + 15);
        return contains(nearestX, nearestZ);
    }

    public double riverStrength(int blockX, int blockZ) {
        double dx = blockX - centerX;
        double dz = blockZ - centerZ;
        double radius = Math.sqrt(dx * dx + dz * dz);
        if (radius > MAX_RADIUS) return 0.0;
        double best = Double.MAX_VALUE;
        for (int river = 0; river < MAIN_RIVER_COUNT; river++) {
            double angle = unit(mix(seed + river * 0x9E3779B97F4A7C15L)) * Math.PI;
            double along = dx * Math.cos(angle) + dz * Math.sin(angle);
            double across = -dx * Math.sin(angle) + dz * Math.cos(angle);
            best = Math.min(best, Math.abs(across - mainRiverAcross(river, along)));
        }
        double width = 42.0 + 34.0 * (0.5 + 0.5 * Math.sin((blockX + blockZ) * 0.0017 + seed));
        double strength = smoothstep(Mth.clamp((width - best) / 38.0, 0.0, 1.0));
        double islandNoise = Math.sin(blockX * 0.0107 + seed * 0.0000013)
            * Math.sin(blockZ * 0.0089 - seed * 0.0000017);
        double islandSuppression = smoothstep(Mth.clamp((islandNoise - 0.76) / 0.20, 0.0, 1.0))
            * smoothstep(Mth.clamp((radius - 1550.0) / 260.0, 0.0, 1.0))
            * smoothstep(Mth.clamp((strength - 0.46) / 0.30, 0.0, 1.0));
        strength *= 1.0 - islandSuppression;
        
        // v2: 增加中级河流
        double midRiver = midRiverStrength(blockX, blockZ, radius);
        strength = Math.max(strength, midRiver);
        
        // v2: 增加小溪
        double creek = creekStrength(blockX, blockZ, radius);
        strength = Math.max(strength, creek);
        
        double combined = Math.max(
            Math.max(Math.max(strength, lakeStrength(blockX, blockZ)), tributaryStrength(blockX, blockZ)),
            Math.max(oxbowStrength(blockX, blockZ), Math.max(pondStrength(blockX, blockZ), deltaWetlandStrength(blockX, blockZ)))
        );
        combined = Math.max(combined, authoredOpenWaterStrength(blockX, blockZ));
        double coreFade = smoothstep(Mth.clamp(
            (radius - CORE_CLEARING_RADIUS) / 220.0, 0.0, 1.0
        ));
        double outerFade = smoothstep(Mth.clamp(
            (MAX_RADIUS - radius) / (MAX_RADIUS - RIVER_OUTER_FADE_START), 0.0, 1.0
        ));
        return combined * coreFade * outerFade;
    }
    
    // v2 新增：中级河流强度
    private double midRiverStrength(int blockX, int blockZ, double radius) {
        double best = Double.MAX_VALUE;
        for (int river = 0; river < MID_RIVER_COUNT; river++) {
            long state = mix(seed ^ 0x4D49445249564552L ^ river * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double offset = (unit(state) - 0.5) * 1600.0;
            double along = (blockX - centerX) * Math.cos(angle) + (blockZ - centerZ) * Math.sin(angle) + offset;
            double across = -(blockX - centerX) * Math.sin(angle) + (blockZ - centerZ) * Math.cos(angle);
            double meander = Math.sin(along / (180.0 + river * 40.0) + unit(mix(state ^ 0x632BE59BD9B4E019L)) * Math.PI * 2.0) * (60.0 + river * 20.0);
            double dist = Math.abs(across - meander);
            double width = 16.0 + river * 4.0;
            best = Math.min(best, dist / width);
        }
        return smoothstep(Mth.clamp(1.0 - best, 0.0, 1.0)) * 0.55;
    }
    
    // v2 新增：小溪强度
    private double creekStrength(int blockX, int blockZ, double radius) {
        double best = Double.MAX_VALUE;
        for (int creek = 0; creek < CREEK_COUNT; creek++) {
            long state = mix(seed ^ 0x435245454B53534CL ^ creek * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double startRadius = 400.0 + unit(state) * 800.0;
            double startX = centerX + Math.cos(angle) * startRadius;
            double startZ = centerZ + Math.sin(angle) * startRadius;
            double endAngle = angle + (unit(mix(state ^ 0x632BE59BD9B4E019L)) - 0.5) * 2.0;
            double endRadius = startRadius + 400.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 600.0;
            double endX = centerX + Math.cos(endAngle) * endRadius;
            double endZ = centerZ + Math.sin(endAngle) * endRadius;
            double deltaX = endX - startX;
            double deltaZ = endZ - startZ;
            double lengthSquared = deltaX * deltaX + deltaZ * deltaZ;
            double relativeX = blockX - startX;
            double relativeZ = blockZ - startZ;
            double projection = Mth.clamp(
                (relativeX * deltaX + relativeZ * deltaZ) / lengthSquared, 0.0, 1.0
            );
            double curve = Math.sin(projection * Math.PI * 2.0 + unit(mix(state ^ 0xC6BC279692B5CC83L)) * Math.PI * 2.0) * 30.0;
            double nearestX = startX + deltaX * projection - deltaZ * curve / Math.sqrt(lengthSquared);
            double nearestZ = startZ + deltaZ * projection + deltaX * curve / Math.sqrt(lengthSquared);
            double distance = Math.hypot(blockX - nearestX, blockZ - nearestZ);
            double width = 5.0 + unit(mix(state ^ 0xA24BAED4963EE407L)) * 4.0;
            best = Math.min(best, distance / width);
        }
        return smoothstep(Mth.clamp(1.0 - best, 0.0, 1.0)) * 0.35;
    }

    public double tributaryStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (TributaryDescriptor tributary
            : TRIBUTARY_CACHE.computeIfAbsent(this, SanctuaryLayout::createTributaries)) {
            double relativeX = blockX - tributary.startX();
            double relativeZ = blockZ - tributary.startZ();
            double projection = Mth.clamp(
                (relativeX * tributary.deltaX() + relativeZ * tributary.deltaZ())
                    / tributary.lengthSquared(), 0.0, 1.0
            );
            double taper = Math.sin(projection * Math.PI);
            double curve = (
                Math.sin(projection * Math.PI * 2.0 + tributary.phase()) * tributary.meander()
                    + Math.sin(projection * Math.PI * 4.0 - tributary.phase() * 0.61)
                    * tributary.meander() * 0.34
            ) * taper;
            double nearestX = tributary.startX() + tributary.deltaX() * projection
                - tributary.directionZ() * curve;
            double nearestZ = tributary.startZ() + tributary.deltaZ() * projection
                + tributary.directionX() * curve;
            double distance = Math.hypot(blockX - nearestX, blockZ - nearestZ);
            double confluence = smoothstep(Mth.clamp((0.22 - projection) / 0.22, 0.0, 1.0));
            double effectiveWidth = tributary.width() * (1.0 - projection * 0.28) * (1.0 + confluence * 0.34);
            double channel = smoothstep(Mth.clamp(
                (effectiveWidth + 18.0 - distance) / 36.0, 0.0, 1.0
            ));
            best = Math.max(best, channel);
        }
        return best;
    }

    public double oxbowStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (OxbowDescriptor oxbow : OXBOW_CACHE.computeIfAbsent(this, SanctuaryLayout::createOxbows)) {
            double offsetX = blockX - oxbow.centerX();
            double offsetZ = blockZ - oxbow.centerZ();
            double angle = Math.atan2(offsetZ / oxbow.radiusZ(), offsetX / oxbow.radiusX());
            double normalized = Math.sqrt(
                offsetX * offsetX / (oxbow.radiusX() * oxbow.radiusX())
                    + offsetZ * offsetZ / (oxbow.radiusZ() * oxbow.radiusZ())
            );
            double ring = smoothstep(Mth.clamp(
                (0.38 - Math.abs(normalized - 1.0)) / 0.34, 0.0, 1.0
            ));
            double gap = Math.cos(angle - oxbow.gapAngle());
            if (gap > 0.38) ring *= Mth.clamp((0.82 - gap) / 0.44, 0.0, 1.0);
            best = Math.max(best, ring);
        }
        return best;
    }

    public double pondStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (PondDescriptor pond : POND_CACHE.computeIfAbsent(this, SanctuaryLayout::createPonds)) {
            double offsetX = blockX - pond.centerX();
            double offsetZ = blockZ - pond.centerZ();
            double normalized = Math.sqrt(
                offsetX * offsetX / (pond.radiusX() * pond.radiusX())
                    + offsetZ * offsetZ / (pond.radiusZ() * pond.radiusZ())
            );
            double edge = 1.0 + (valueNoise(blockX, blockZ, 19, pond.salt()) - 0.5) * 0.32;
            double pondProfile = smoothstep(Mth.clamp((edge - normalized) / 0.80, 0.0, 1.0));
            best = Math.max(best, pondProfile);
        }
        return best;
    }

    public double deltaWetlandStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (TributaryDescriptor tributary
            : TRIBUTARY_CACHE.computeIfAbsent(this, SanctuaryLayout::createTributaries)) {
            double endX = tributary.startX() + tributary.deltaX();
            double endZ = tributary.startZ() + tributary.deltaZ();
            double radius = 72.0 + tributary.width() * 1.8;
            double distance = Math.hypot(blockX - endX, blockZ - endZ);
            double profile = smoothstep(Mth.clamp((radius - distance) / 42.0, 0.0, 1.0));
            double pockets = valueNoise(blockX, blockZ, 24, 0x44454C5441574554L ^ Double.doubleToLongBits(endX));
            double wetland = smoothstep(Mth.clamp((pockets - 0.24) / 0.56, 0.0, 1.0));
            best = Math.max(best, profile * wetland * 0.36);
        }
        return best;
    }

    public int riverWaterLevel(int blockX, int blockZ, int seaLevel) {
        double distance = distanceToCenter(blockX, blockZ);
        int dryTop = drySurfaceTop(blockX, blockZ, seaLevel, distance);
        return flowingWaterLevel(blockX, blockZ, seaLevel, distance, dryTop);
    }

    public double sandbarStrength(int blockX, int blockZ) {
        double channel = riverStrength(blockX, blockZ);
        if (channel < 0.32 || channel > 0.72) return 0.0;
        double patch = valueNoise(blockX, blockZ, 68, 0x53414E4442415253L);
        double channelProfile = 1.0 - Math.abs(channel - 0.50) / 0.22;
        return Mth.clamp((patch - 0.68) / 0.24, 0.0, 1.0) * Mth.clamp(channelProfile, 0.0, 1.0);
    }

    public double lakeStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (LakeDescriptor lake : LAKE_CACHE.computeIfAbsent(this, SanctuaryLayout::createLakes)) {
            double offsetX = blockX - lake.centerX();
            double offsetZ = blockZ - lake.centerZ();
            double angle = Math.atan2(offsetZ / lake.radiusZ(), offsetX / lake.radiusX());
            double normalizedDistance = Math.sqrt(
                offsetX * offsetX / (lake.radiusX() * lake.radiusX())
                    + offsetZ * offsetZ / (lake.radiusZ() * lake.radiusZ())
            );
            double warpedEdge = 1.0
                + Math.sin(angle * 3.0 + lake.phase()) * 0.16
                + Math.sin(angle * 7.0 - lake.phase() * 0.6) * 0.09
                + (valueNoise(blockX, blockZ, 54, lake.salt()) - 0.5) * 0.18;
            best = Math.max(best, smoothstep(Mth.clamp(
                (warpedEdge - normalizedDistance) / 0.34, 0.0, 1.0
            )));
        }
        return best;
    }

    public int targetSurfaceTop(int blockX, int blockZ, int seaLevel, int originalTop) {
        double distance = distanceToCenter(blockX, blockZ);
        if (distance >= MAX_RADIUS) {
            return originalTop;
        }
        int sanctuaryTop = drySurfaceTop(blockX, blockZ, seaLevel, distance);
        double tunnelTerrain = riverTunnelTerrainStrength(blockX, blockZ);
        if (tunnelTerrain > 0.0 && originalTop > sanctuaryTop) {
            double preservation = smoothstep(Mth.clamp(tunnelTerrain, 0.0, 1.0));
            sanctuaryTop = (int)Math.round(sanctuaryTop + (originalTop - sanctuaryTop) * preservation);
        }
        double channel = riverStrength(blockX, blockZ);
        int waterLevel = flowingWaterLevel(blockX, blockZ, seaLevel, distance, sanctuaryTop);
        double tunnel = riverTunnelStrength(
            blockX, blockZ, seaLevel, channel, sanctuaryTop, waterLevel, distance
        );
        double tunnelPreservation = tunnel > RIVER_TUNNEL_THRESHOLD
            ? smoothstep(Mth.clamp(tunnel / RIVER_TUNNEL_THRESHOLD, 0.0, 1.0)) : 0.0;
        double valley = smoothstep(Mth.clamp(channel / 0.55, 0.0, 1.0))
            * 0.95 * (1.0 - tunnelPreservation * 0.98);
        sanctuaryTop = (int)Math.round(sanctuaryTop + (waterLevel - 2 - sanctuaryTop) * valley);
        if (distance <= TRANSITION_START_RADIUS) {
            return sanctuaryTop;
        }
        double baseTransition = smoothstep(Mth.clamp(
            (distance - TRANSITION_START_RADIUS) / (MAX_RADIUS - TRANSITION_START_RADIUS), 0.0, 1.0
        ));
        double riverTransition = smoothstep(Mth.clamp(
            (distance - RIVER_TERRAIN_BLEND_START) / (MAX_RADIUS - RIVER_TERRAIN_BLEND_START), 0.0, 1.0
        ));
        double riverHold = smoothstep(Mth.clamp(channel / 0.42, 0.0, 1.0));
        double transition = baseTransition + (riverTransition - baseTransition) * riverHold;
        return (int)Math.round(sanctuaryTop + (originalTop - sanctuaryTop) * transition);
    }

    public double riverTunnelStrength(int blockX, int blockZ, int seaLevel) {
        double distance = distanceToCenter(blockX, blockZ);
        if (distance >= TRANSITION_START_RADIUS) return 0.0;
        double channel = riverStrength(blockX, blockZ);
        if (channel <= RIVER_WATER_THRESHOLD) return 0.0;
        int dryTop = drySurfaceTop(blockX, blockZ, seaLevel, distance);
        int waterLevel = flowingWaterLevel(blockX, blockZ, seaLevel, distance, dryTop);
        return riverTunnelStrength(blockX, blockZ, seaLevel, channel, dryTop, waterLevel, distance);
    }

    private double riverTunnelStrength(int blockX, int blockZ, int seaLevel, double channel,
                                       int dryTop, int waterLevel, double distance) {
        double strength = rawRiverTunnelStrength(
            blockX, blockZ, seaLevel, channel, dryTop, waterLevel, distance
        );
        if (strength <= RIVER_TUNNEL_THRESHOLD) return strength;
        int support = 0;
        int cardinalSupport = 0;
        for (int offsetX = -4; offsetX <= 4; offsetX += 4) {
            for (int offsetZ = -4; offsetZ <= 4; offsetZ += 4) {
                if (offsetX == 0 && offsetZ == 0) continue;
                int sampleX = blockX + offsetX;
                int sampleZ = blockZ + offsetZ;
                double sampleDistance = distanceToCenter(sampleX, sampleZ);
                double sampleChannel = riverStrength(sampleX, sampleZ);
                if (sampleChannel <= RIVER_WATER_THRESHOLD) continue;
                int sampleDryTop = drySurfaceTop(sampleX, sampleZ, seaLevel, sampleDistance);
                int sampleWaterLevel = flowingWaterLevel(
                    sampleX, sampleZ, seaLevel, sampleDistance, sampleDryTop
                );
                if (rawRiverTunnelStrength(
                    sampleX, sampleZ, seaLevel, sampleChannel, sampleDryTop, sampleWaterLevel, sampleDistance
                ) > RIVER_TUNNEL_THRESHOLD) {
                    support++;
                    if (offsetX == 0 || offsetZ == 0) cardinalSupport++;
                }
            }
        }
        return support >= 3 && cardinalSupport >= 2 ? strength : 0.0;
    }

    private double rawRiverTunnelStrength(int blockX, int blockZ, int seaLevel, double channel,
                                          int dryTop, int waterLevel, double distance) {
        if (channel <= RIVER_WATER_THRESHOLD) return 0.0;
        double outerFade = smoothstep(Mth.clamp((TRANSITION_START_RADIUS - distance) / 260.0, 0.0, 1.0));
        double tributary = tributaryStrength(blockX, blockZ);
        double oxbow = oxbowStrength(blockX, blockZ);
        double lake = lakeStrength(blockX, blockZ);
        double pond = pondStrength(blockX, blockZ);
        double delta = deltaWetlandStrength(blockX, blockZ);
        double special = Math.max(Math.max(tributary, oxbow), Math.max(lake, Math.max(pond, delta)));
        if (special >= channel - 0.08
            && (oxbow >= special - 1.0E-6 || lake >= special - 1.0E-6
                || pond >= special - 1.0E-6 || delta >= special - 1.0E-6)) {
            return 0.0;
        }
        double roofThickness = dryTop - waterLevel - RIVER_AIR_CLEARANCE_BLOCKS;
        double clearance = smoothstep(Mth.clamp(
            (roofThickness - (RIVER_MIN_ROOF_BLOCKS - 1.0)) / 2.0, 0.0, 1.0
        ));
        return clearance * outerFade;
    }

    private double tributaryTunnelRidgeStrength(int blockX, int blockZ) {
        double best = 0.0;
        for (TributaryDescriptor tributary
            : TRIBUTARY_CACHE.computeIfAbsent(this, SanctuaryLayout::createTributaries)) {
            double relativeX = blockX - tributary.startX();
            double relativeZ = blockZ - tributary.startZ();
            double projection = Mth.clamp(
                (relativeX * tributary.deltaX() + relativeZ * tributary.deltaZ())
                    / tributary.lengthSquared(), 0.0, 1.0
            );
            double taper = Math.sin(projection * Math.PI);
            double curve = (
                Math.sin(projection * Math.PI * 2.0 + tributary.phase()) * tributary.meander()
                    + Math.sin(projection * Math.PI * 4.0 - tributary.phase() * 0.61)
                    * tributary.meander() * 0.34
            ) * taper;
            double nearestX = tributary.startX() + tributary.deltaX() * projection
                - tributary.directionZ() * curve;
            double nearestZ = tributary.startZ() + tributary.deltaZ() * projection
                + tributary.directionX() * curve;
            double channelDistance = Math.hypot(blockX - nearestX, blockZ - nearestZ);
            double confluence = smoothstep(Mth.clamp((0.22 - projection) / 0.22, 0.0, 1.0));
            double effectiveWidth = tributary.width() * (1.0 - projection * 0.28) * (1.0 + confluence * 0.34);
            double crossProfile = smoothstep(Mth.clamp(
                (effectiveWidth + 72.0 - channelDistance) / 48.0, 0.0, 1.0
            ));
            double tunnelCenter = TRIBUTARY_TUNNEL_CENTER_BASE
                + Math.sin(tributary.phase()) * 0.02;
            double tunnelStart = tunnelCenter - TRIBUTARY_TUNNEL_HALF_SPAN;
            double tunnelEnd = tunnelCenter + TRIBUTARY_TUNNEL_HALF_SPAN;
            double longitudinal = smoothstep(Mth.clamp(
                (projection - (tunnelStart - TRIBUTARY_TUNNEL_EDGE_FEATHER))
                    / TRIBUTARY_TUNNEL_EDGE_FEATHER, 0.0, 1.0
            )) * smoothstep(Mth.clamp(
                ((tunnelEnd + TRIBUTARY_TUNNEL_EDGE_FEATHER) - projection)
                    / TRIBUTARY_TUNNEL_EDGE_FEATHER, 0.0, 1.0
            ));
            best = Math.max(best, crossProfile * longitudinal);
        }
        return best;
    }

    private double riverTunnelTerrainStrength(int blockX, int blockZ) {
        return Math.max(
            tributaryTunnelRidgeStrength(blockX, blockZ),
            authoredTunnelRidgeStrength(blockX, blockZ)
        );
    }

    private double authoredTunnelRidgeStrength(int blockX, int blockZ) {
        if (seed != AUTHORING_TEMPLATE_SEED) return 0.0;
        double relativeX = blockX - centerX;
        double relativeZ = blockZ - centerZ;
        if (relativeX < 363.0 || relativeX > 755.0
                || relativeZ < -1508.0 || relativeZ > -1138.0) {
            return 0.0;
        }
        double mountain = featheredRange(relativeX, 391.0, 700.0, 28.0)
            * featheredRange(relativeZ, -1480.0, -1166.0, 28.0);
        double easternPassage = segmentStrength(
            relativeX, relativeZ, 696.0, -1407.0, 735.0, -1405.0,
            58.0, 22.0, 20.0
        );
        double channel = smoothstep(Mth.clamp((riverStrength(blockX, blockZ) - 0.28) / 0.34, 0.0, 1.0));
        return Math.max(mountain, easternPassage) * channel;
    }

    private double authoredOpenWaterStrength(int blockX, int blockZ) {
        if (seed != AUTHORING_TEMPLATE_SEED) return 0.0;
        double relativeX = blockX - centerX - 791.0;
        double relativeZ = blockZ - centerZ + 1580.0;
        if (Math.abs(relativeX) > 109.0 || Math.abs(relativeZ) > 93.0) return 0.0;
        double normalized = Math.sqrt(
            square(relativeX / 92.0) + square(relativeZ / 78.0)
        );
        return smoothstep(Mth.clamp((1.18 - normalized) / 0.30, 0.0, 1.0));
    }

    private int drySurfaceTop(int blockX, int blockZ, int seaLevel, double distance) {
        // v2: 更丰富的地形层次
        double broad = (valueNoise(blockX, blockZ, 720, 0x51A7E2D319B4C60FL) - 0.5) * 30.0
            + (valueNoise(blockX, blockZ, 390, 0x78C4B13D9E2056AFL) - 0.5) * 16.0;
        double detail = (valueNoise(blockX, blockZ, 168, 0x29D85A4C73E1B60FL) - 0.5) * 7.0;
        double centralCalm = smoothstep(Mth.clamp((distance - 220.0) / 760.0, 0.0, 1.0));
        double radialLift = smoothstep(Mth.clamp((distance - 760.0) / 1160.0, 0.0, 1.0)) * 9.0;
        
        // v2: 5 条山脊（原来只有 2 条）
        double ridgeA = ridge(blockX, blockZ, 0.54, 0.31, 1180.0, 290.0, 7.5);
        double ridgeB = ridge(blockX, blockZ, -0.48, -0.39, 1320.0, 330.0, 6.0);
        double ridgeC = ridge(blockX, blockZ, 0.12, -0.67, 980.0, 240.0, 11.0);
        double ridgeD = ridge(blockX, blockZ, -0.83, 0.21, 1450.0, 380.0, 9.0);
        double ridgeE = ridge(blockX, blockZ, 0.67, 0.72, 860.0, 200.0, 13.0);
        
        double rollingRelief = rollingRelief(blockX, blockZ);
        double tributaryTunnelRidge = tributaryTunnelRidgeStrength(blockX, blockZ)
            * TRIBUTARY_TUNNEL_RIDGE_HEIGHT;
        double authoredTunnelRidge = authoredTunnelRidgeStrength(blockX, blockZ)
            * AUTHORED_TUNNEL_RIDGE_HEIGHT;
        
        // v2: 新增地形特征
        double cliff = cliffStrength(blockX, blockZ) * CLIFF_AMPLITUDE;
        double canyon = canyonStrength(blockX, blockZ) * CANYON_AMPLITUDE;
        double mesa = mesaStrength(blockX, blockZ) * MESA_AMPLITUDE;
        
        double microRelief = ((valueNoise(blockX, blockZ, 96, 0x4D4943524F52454CL) - 0.5) * 4.2
            + (valueNoise(blockX, blockZ, 52, 0x5348414C4C4F5753L) - 0.5) * 2.0) * centralCalm;
        double outerRise = smoothstep(Mth.clamp((distance - 1450.0) / 500.0, 0.0, 1.0)) * 4.5;
        
        int sanctuaryTop = (int)Math.round(seaLevel + 8.0 + broad * (0.20 + centralCalm * 0.80)
            + detail * centralCalm + radialLift
            + ridgeA + ridgeB + ridgeC + ridgeD + ridgeE
            + rollingRelief
            + tributaryTunnelRidge + authoredTunnelRidge
            + cliff + canyon + mesa
            + microRelief + outerRise);
        return Mth.clamp(sanctuaryTop, seaLevel + 4, seaLevel + 52);
    }

    public int solidFoundationY(int blockX, int blockZ, int seaLevel, int targetTop, int minimumY) {
        double distance = distanceToCenter(blockX, blockZ);
        double transition = distance <= TRANSITION_START_RADIUS ? 0.0 : smoothstep(Mth.clamp(
            (distance - TRANSITION_START_RADIUS) / (MAX_RADIUS - TRANSITION_START_RADIUS), 0.0, 1.0
        ));
        int innerFoundation = seaLevel - 18;
        int outerFoundation = targetTop - 10;
        int foundation = (int)Math.round(innerFoundation + (outerFoundation - innerFoundation) * transition);
        return Mth.clamp(foundation, minimumY, targetTop - 4);
    }

    public double trailStrength(int blockX, int blockZ) {
        double offsetX = blockX - centerX;
        double offsetZ = blockZ - centerZ;
        double radius = Math.hypot(offsetX, offsetZ);
        if (radius < 320.0 || radius > 2140.0) return 0.0;
        double angle = Math.atan2(offsetZ, offsetX);
        double bestDistance = Double.MAX_VALUE;
        for (int trail = 0; trail < 7; trail++) {
            long state = mix(seed ^ 0x545241494C534C4FL ^ trail * 0x9E3779B97F4A7C15L);
            double baseAngle = unit(state) * Math.PI * 2.0;
            double phase = unit(mix(state ^ 0xD1B54A32D192ED03L)) * Math.PI * 2.0;
            double warpedAngle = baseAngle
                + Math.sin(radius / 310.0 + phase) * 0.085
                + Math.sin(radius / 760.0 - phase) * 0.055
                + (valueNoise(blockX, blockZ, 240, state) - 0.5) * 0.10;
            double difference = Math.atan2(Math.sin(angle - warpedAngle), Math.cos(angle - warpedAngle));
            bestDistance = Math.min(bestDistance, Math.abs(difference) * radius);
        }
        double ringPhase = unit(mix(seed ^ 0x52494E4750415448L)) * Math.PI * 2.0;
        double ringRadius = 640.0 + Math.sin(angle * 3.0 + ringPhase) * 54.0
            + (valueNoise(blockX, blockZ, 190, 0x52494E4757415250L) - 0.5) * 72.0;
        bestDistance = Math.min(bestDistance, Math.abs(radius - ringRadius));
        double outerRingNoise = valueNoise(blockX, blockZ, 310, 0x4F5554455252494EL);
        if (outerRingNoise > 0.36) {
            double outerRing = 1430.0 + Math.sin(angle * 4.0 - ringPhase) * 86.0
                + (outerRingNoise - 0.5) * 130.0;
            bestDistance = Math.min(bestDistance, Math.abs(radius - outerRing));
        }
        return Mth.clamp((7.0 - bestDistance) / 6.0, 0.0, 1.0);
    }

    public double groundPatchStrength(int blockX, int blockZ) {
        return (valueNoise(blockX, blockZ, 112, 0x47524F554E445041L) - 0.5) * 2.0
            + (valueNoise(blockX, blockZ, 47, 0x4D4F534149435041L) - 0.5) * 0.42;
    }

    public double flowerPatchStrength(int blockX, int blockZ) {
        return (valueNoise(blockX, blockZ, 136, 0x464C4F5745525041L) - 0.5) * 2.0;
    }

    public double flowerFieldStrength(int blockX, int blockZ) {
        double distance = distanceToCenter(blockX, blockZ);
        if (distance < 420.0 || distance > 2250.0) return 0.0;
        double phase = unit(mix(seed ^ 0x464C4F5745524644L)) * Math.PI * 2.0;
        double broad = (valueNoise(blockX, blockZ, 260, 0x464C4F5742524F41L) - 0.5) * 2.0;
        double secondary = (valueNoise(blockX, blockZ, 118, 0x464C4F575345434FL) - 0.5) * 1.1;
        double detail = (valueNoise(blockX, blockZ, 54, 0x464C4F5744455441L) - 0.5) * 0.38;
        double ribbon = Math.sin(
            (blockX - centerX) * 0.0043 + (blockZ - centerZ) * 0.0029 + phase
        ) * 0.16;
        double score = broad * 0.58 + secondary * 0.30 + detail
            + flowerPatchStrength(blockX, blockZ) * 0.34
            + meadowStrength(blockX, blockZ) * 0.15 + ribbon;
        double innerFade = smoothstep(Mth.clamp((distance - 420.0) / 240.0, 0.0, 1.0));
        double outerFade = smoothstep(Mth.clamp((2250.0 - distance) / 300.0, 0.0, 1.0));
        return Mth.clamp((score - 0.08) / 0.82, 0.0, 1.0) * innerFade * outerFade;
    }

    public double rockPatchStrength(int blockX, int blockZ) {
        return (valueNoise(blockX, blockZ, 124, 0x524F434B50415443L) - 0.5) * 2.0;
    }

    public LandscapeZone landscapeZone(int blockX, int blockZ) {
        if (riverStrength(blockX, blockZ) > 0.0) return LandscapeZone.WETLAND;
        return dryLandscapeZone(blockX, blockZ);
    }

    public LandscapeZone dryLandscapeZone(int blockX, int blockZ) {
        if (rockPatchStrength(blockX, blockZ) > 0.48 && distanceToCenter(blockX, blockZ) > 850.0) {
            return LandscapeZone.ROCKY_SLOPE;
        }
        if (forestStrength(blockX, blockZ) > 0.30) return LandscapeZone.GROVE;
        if (flowerFieldStrength(blockX, blockZ) > 0.24) return LandscapeZone.FLOWER_MEADOW;
        return LandscapeZone.OPEN_MEADOW;
    }

    public int rainbowSandIndex(int blockX, int blockZ) {
        double broadPatch = valueNoise(blockX, blockZ, 52, 0x5241494E424F5753L) * 5.0;
        double finePatch = (valueNoise(blockX, blockZ, 21, 0x53414E4450415443L) - 0.5) * 1.7;
        return Math.floorMod((int)Math.floor(broadPatch + finePatch), 5);
    }

    public double rainbowShoreStrength(int blockX, int blockZ) {
        double broad = (valueNoise(blockX, blockZ, 280, 0x5241494E53484F52L) - 0.5) * 2.0;
        double detail = (valueNoise(blockX, blockZ, 96, 0x434F4C4F5242414EL) - 0.5) * 1.25;
        double ribbon = Math.sin((blockX - centerX) * 0.0061 + (blockZ - centerZ) * 0.0047
            + unit(mix(seed ^ 0x5241494E424F574CL)) * Math.PI * 2.0) * 0.22;
        return smoothstep(Mth.clamp((broad * 0.72 + detail * 0.28 + ribbon - 0.10) / 0.72, 0.0, 1.0));
    }

    public FieldKind fieldKind(int blockX, int blockZ) {
        double distance = distanceToCenter(blockX, blockZ);
        if (distance < 650.0 || distance > 1850.0) {
            return FieldKind.NONE;
        }
        for (FieldDescriptor field : FIELD_CACHE.computeIfAbsent(this, SanctuaryLayout::createFields)) {
            double offsetX = blockX - field.centerX();
            double offsetZ = blockZ - field.centerZ();
            double along = offsetX * field.cosRotation() + offsetZ * field.sinRotation();
            double across = -offsetX * field.sinRotation() + offsetZ * field.cosRotation();
            double bend = Math.sin(along / 118.0 + field.phase()) * 34.0
                + Math.sin(along / 53.0 - field.phase()) * 11.0;
            double warpedAcross = across - bend
                - (valueNoise(blockX, blockZ, 92, field.salt()) - 0.5) * 34.0;
            double warpedAlong = along
                + Math.sin(warpedAcross / 86.0 + field.phase()) * 24.0
                + (valueNoise(blockX, blockZ, 148, field.salt() ^ 0x5DEECE66DL) - 0.5) * 42.0;
            double normalized = warpedAlong * warpedAlong / (field.halfLength() * field.halfLength())
                + warpedAcross * warpedAcross / (field.halfWidth() * field.halfWidth());
            double organicEdge = 1.0
                + (valueNoise(blockX, blockZ, 66, field.salt() ^ 0xA24BAED4963EE407L) - 0.5) * 0.30;
            if (normalized > organicEdge) continue;
            if (riverStrength(blockX, blockZ) > 0.08) {
                return FieldKind.NONE;
            }
            double pocket = valueNoise(blockX, blockZ, 58, field.salt() ^ 0x9E3779B97F4A7C15L);
            if (pocket > 0.84 && normalized > 0.24) return FieldKind.NONE;
            double meanderingPath = Math.sin(warpedAlong / 145.0 + field.phase()) * 13.0;
            if (normalized > organicEdge - 0.075 || Math.abs(warpedAcross - meanderingPath) < 2.2) {
                return FieldKind.PATH;
            }
            return FieldKind.WHEAT;
        }
        return FieldKind.NONE;
    }

    public double forestStrength(int blockX, int blockZ) {
        return (valueNoise(blockX, blockZ, 420, 0x464F52455354534CL) - 0.5) * 2.0;
    }

    public double meadowStrength(int blockX, int blockZ) {
        return (valueNoise(blockX, blockZ, 260, 0x4D4541444F57534CL) - 0.5) * 2.0;
    }

    private FieldDescriptor[] createFields() {
        FieldDescriptor[] fields = new FieldDescriptor[FIELD_COUNT];
        int fieldCount = 0;
        for (int candidateIndex = 0; candidateIndex < 128 && fieldCount < FIELD_COUNT; candidateIndex++) {
            long state = mix(seed ^ 0x4649454C44534C4FL ^ candidateIndex * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 760.0 + unit(state) * 920.0;
            state = mix(state);
            double rotation = unit(mix(state)) * Math.PI;
            FieldDescriptor candidate = new FieldDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                Math.cos(rotation),
                Math.sin(rotation),
                150.0 + unit(mix(state ^ 0x3141592653589793L)) * 170.0,
                72.0 + unit(mix(state ^ 0x2718281828459045L)) * 92.0,
                unit(mix(state ^ 0xD1B54A32D192ED03L)) * Math.PI * 2.0,
                mix(state ^ 0x94D049BB133111EBL)
            );
            boolean overlaps = false;
            for (int existingIndex = 0; existingIndex < fieldCount; existingIndex++) {
                FieldDescriptor existing = fields[existingIndex];
                double deltaX = candidate.centerX() - existing.centerX();
                double deltaZ = candidate.centerZ() - existing.centerZ();
                double minimumSpacing = (candidate.halfLength() + existing.halfLength()) * 0.72;
                if (deltaX * deltaX + deltaZ * deltaZ < minimumSpacing * minimumSpacing) {
                    overlaps = true;
                    break;
                }
            }
            if (!overlaps) {
                fields[fieldCount++] = candidate;
            }
        }
        return fieldCount == fields.length ? fields : Arrays.copyOf(fields, fieldCount);
    }

    private LakeDescriptor[] createLakes() {
        LakeDescriptor[] lakes = new LakeDescriptor[3];
        for (int index = 0; index < lakes.length; index++) {
            long state = mix(seed ^ 0x4C414B45534C4F4EL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 930.0 + unit(state) * 850.0;
            double radiusX = 125.0 + unit(mix(state ^ 0x632BE59BD9B4E019L)) * 155.0;
            double radiusZ = 80.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 110.0;
            lakes[index] = new LakeDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                radiusX,
                radiusZ,
                unit(mix(state ^ 0xC6BC279692B5CC83L)) * Math.PI * 2.0,
                mix(state ^ 0xA24BAED4963EE407L)
            );
        }
        return lakes;
    }

    private TributaryDescriptor[] createTributaries() {
        TributaryDescriptor[] tributaries = new TributaryDescriptor[TRIBUTARY_COUNT];
        for (int index = 0; index < tributaries.length; index++) {
            int river = index % MAIN_RIVER_COUNT;
            int branch = index / MAIN_RIVER_COUNT;
            long state = mix(seed ^ 0x5452494255544152L ^ index * 0x9E3779B97F4A7C15L);
            double mainAngle = unit(mix(seed + river * 0x9E3779B97F4A7C15L)) * Math.PI;
            double signedAlong = (branch == 1 ? -1.0 : 1.0) * (620.0 + unit(state) * 930.0);
            double mainAcross = mainRiverAcross(river, signedAlong);
            double startX = centerX + Math.cos(mainAngle) * signedAlong - Math.sin(mainAngle) * mainAcross;
            double startZ = centerZ + Math.sin(mainAngle) * signedAlong + Math.cos(mainAngle) * mainAcross;
            state = mix(state);
            double radialAngle = Math.atan2(startZ - centerZ, startX - centerX);
            double targetAngle = radialAngle + tributaryDirectionOffset(index)
                + (unit(mix(state ^ 0x3C6EF372FE94F82AL)) - 0.5) * 0.16;
            double targetX = centerX + Math.cos(targetAngle) * TRIBUTARY_TARGET_RADIUS;
            double targetZ = centerZ + Math.sin(targetAngle) * TRIBUTARY_TARGET_RADIUS;
            double deltaX = targetX - startX;
            double deltaZ = targetZ - startZ;
            double length = Math.hypot(deltaX, deltaZ);
            double directionX = deltaX / length;
            double directionZ = deltaZ / length;
            tributaries[index] = new TributaryDescriptor(
                startX, startZ, deltaX, deltaZ, directionX, directionZ, length * length,
                16.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 12.0,
                70.0 + unit(mix(state ^ 0xA24BAED4963EE407L)) * 60.0,
                unit(mix(state ^ 0xC6BC279692B5CC83L)) * Math.PI * 2.0
            );
        }
        return tributaries;
    }

    private static double tributaryDirectionOffset(int index) {
        return switch (index) {
            case 0 -> 0.45;
            case 1 -> -0.84;
            case 2 -> -0.77;
            case 3 -> 0.60;
            case 4 -> 0.94;
            case 5 -> -1.57;
            default -> 0.0;
        };
    }

    private HillDescriptor[] createHills() {
        HillDescriptor[] hills = new HillDescriptor[HILL_COUNT];
        for (int index = 0; index < hills.length; index++) {
            long state = mix(seed ^ 0x48494C4C534C4F4EL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 680.0 + unit(state) * 1160.0;
            hills[index] = new HillDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                220.0 + unit(mix(state ^ 0x632BE59BD9B4E019L)) * 270.0,
                180.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 240.0,
                5.0 + unit(mix(state ^ 0xA24BAED4963EE407L)) * 8.0
            );
        }
        return hills;
    }

    private OxbowDescriptor[] createOxbows() {
        OxbowDescriptor[] oxbows = new OxbowDescriptor[OXBOW_COUNT];
        for (int index = 0; index < oxbows.length; index++) {
            long state = mix(seed ^ 0x4F58424F574C414BL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 920.0 + unit(state) * 760.0;
            oxbows[index] = new OxbowDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                92.0 + unit(mix(state ^ 0x632BE59BD9B4E019L)) * 76.0,
                56.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 58.0,
                unit(mix(state ^ 0xA24BAED4963EE407L)) * Math.PI * 2.0
            );
        }
        return oxbows;
    }

    private PondDescriptor[] createPonds() {
        PondDescriptor[] ponds = new PondDescriptor[POND_COUNT];
        for (int index = 0; index < ponds.length; index++) {
            long state = mix(seed ^ 0x504F4E44534C4F4EL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 620.0 + unit(state) * 1260.0;
            ponds[index] = new PondDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                14.0 + unit(mix(state ^ 0x632BE59BD9B4E019L)) * 24.0,
                12.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 22.0,
                mix(state ^ 0xA24BAED4963EE407L)
            );
        }
        return ponds;
    }

    private double mesaStrength(int blockX, int blockZ) {
        // v2: 台地效果 — 4 级台阶
        double noise = valueNoise(blockX, blockZ, 480, 0x4D4553414E4F4953L);
        double step = Math.floor(noise * 4.0) / 4.0;
        return smoothstep(Mth.clamp((noise - step) / 0.08, 0.0, 1.0)) * 0.8;
    }

    // v2 新增：创建悬崖描述符
    private CliffDescriptor[] createCliffs() {
        CliffDescriptor[] cliffs = new CliffDescriptor[6];
        for (int index = 0; index < cliffs.length; index++) {
            long state = mix(seed ^ 0x434C494646534C4FL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 700.0 + unit(state) * 1200.0;
            double cliffAngle = unit(mix(state ^ 0x632BE59BD9B4E019L)) * Math.PI * 2.0;
            cliffs[index] = new CliffDescriptor(
                centerX + Math.cos(angle) * radius,
                centerZ + Math.sin(angle) * radius,
                80.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 120.0,
                cliffAngle,
                0.3 + unit(mix(state ^ 0xC6BC279692B5CC83L)) * 0.5,
                20.0 + unit(mix(state ^ 0xA24BAED4963EE407L)) * 30.0
            );
        }
        return cliffs;
    }

    // v2 新增：创建峡谷描述符
    private CanyonDescriptor[] createCanyons() {
        CanyonDescriptor[] canyons = new CanyonDescriptor[3];
        for (int index = 0; index < canyons.length; index++) {
            long state = mix(seed ^ 0x43414E594F4E534CL ^ index * 0x9E3779B97F4A7C15L);
            double angle = unit(state) * Math.PI * 2.0;
            state = mix(state);
            double radius = 900.0 + unit(state) * 1000.0;
            double startX = centerX + Math.cos(angle) * radius;
            double startZ = centerZ + Math.sin(angle) * radius;
            double endAngle = angle + (unit(mix(state ^ 0x632BE59BD9B4E019L)) - 0.5) * 1.2;
            double length = 300.0 + unit(mix(state ^ 0xDB4F0B9175AE2165L)) * 400.0;
            double endX = startX + Math.cos(endAngle) * length;
            double endZ = startZ + Math.sin(endAngle) * length;
            double deltaX = endX - startX;
            double deltaZ = endZ - startZ;
            double lengthSquared = deltaX * deltaX + deltaZ * deltaZ;
            canyons[index] = new CanyonDescriptor(
                startX, startZ, deltaX, deltaZ, lengthSquared,
                18.0 + unit(mix(state ^ 0xC6BC279692B5CC83L)) * 22.0,
                0.6 + unit(mix(state ^ 0xA24BAED4963EE407L)) * 0.4
            );
        }
        return canyons;
    }

    public double cliffStrength(int blockX, int blockZ) {
        // v2: 悬崖 — 局部陡坎
        for (CliffDescriptor cliff : CLIFF_CACHE.computeIfAbsent(this, SanctuaryLayout::createCliffs)) {
            double offsetX = blockX - cliff.centerX();
            double offsetZ = blockZ - cliff.centerZ();
            double distance = Math.hypot(offsetX, offsetZ);
            if (distance > cliff.radius()) continue;
            double angle = Math.atan2(offsetZ, offsetX);
            double difference = Math.atan2(Math.sin(angle - cliff.angle()), Math.cos(angle - cliff.angle()));
            if (Math.abs(difference) < cliff.arc()) {
                double edge = smoothstep(Mth.clamp((cliff.radius() - distance) / cliff.falloff(), 0.0, 1.0));
                return Math.max(0.0, edge * (1.0 - Math.abs(difference) / cliff.arc()));
            }
        }
        return 0.0;
    }

    private double canyonStrength(int blockX, int blockZ) {
        // v2: 峡谷 — 深窄裂缝
        for (CanyonDescriptor canyon : CANYON_CACHE.computeIfAbsent(this, SanctuaryLayout::createCanyons)) {
            double relativeX = blockX - canyon.startX();
            double relativeZ = blockZ - canyon.startZ();
            double projection = Mth.clamp(
                (relativeX * canyon.deltaX() + relativeZ * canyon.deltaZ())
                    / canyon.lengthSquared(), 0.0, 1.0
            );
            double nearestX = canyon.startX() + canyon.deltaX() * projection;
            double nearestZ = canyon.startZ() + canyon.deltaZ() * projection;
            double distance = Math.hypot(blockX - nearestX, blockZ - nearestZ);
            if (distance > canyon.width() * 2.0) continue;
            double depth = smoothstep(Mth.clamp(
                (canyon.width() - distance) / canyon.width(), 0.0, 1.0
            ));
            double taper = Math.sin(projection * Math.PI);
            return Math.max(0.0, depth * taper * canyon.depth());
        }
        return 0.0;
    }

    private double rollingRelief(int blockX, int blockZ) {
        double relief = 0.0;
        for (HillDescriptor hill : HILL_CACHE.computeIfAbsent(this, SanctuaryLayout::createHills)) {
            double offsetX = blockX - hill.centerX();
            double offsetZ = blockZ - hill.centerZ();
            relief += Math.exp(-(
                offsetX * offsetX / (hill.radiusX() * hill.radiusX())
                    + offsetZ * offsetZ / (hill.radiusZ() * hill.radiusZ())
            )) * hill.height();
        }
        return relief;
    }

    private double ridge(int blockX, int blockZ, double normalizedX, double normalizedZ,
                         double length, double width, double height) {
        double centerOffsetX = blockX - (centerX + normalizedX * BASE_RADIUS);
        double centerOffsetZ = blockZ - (centerZ + normalizedZ * BASE_RADIUS);
        double angle = Math.atan2(normalizedZ, normalizedX) + Math.PI * 0.5;
        double along = centerOffsetX * Math.cos(angle) + centerOffsetZ * Math.sin(angle);
        double across = -centerOffsetX * Math.sin(angle) + centerOffsetZ * Math.cos(angle);
        double profile = Math.exp(-(along * along / (length * length) + across * across / (width * width)));
        return profile * height;
    }

    private double mainRiverAcross(int river, double along) {
        double phase = unit(mix(seed ^ 0x4D45414E44455253L ^ river * 0x9E3779B97F4A7C15L)) * Math.PI * 2.0;
        return Math.sin(along / (430.0 + river * 75.0) + phase) * (225.0 + river * 38.0)
            + Math.sin(along / (940.0 + river * 115.0) - phase * 0.63) * (112.0 + river * 24.0)
            + Math.sin(along / (205.0 + river * 31.0) + phase * 1.47) * 34.0;
    }

    private int flowingWaterLevel(int blockX, int blockZ, int seaLevel, double distance, int dryTop) {
        double broad = (valueNoise(blockX, blockZ, 720, 0x51A7E2D319B4C60FL) - 0.5) * 22.0
            + (valueNoise(blockX, blockZ, 390, 0x78C4B13D9E2056AFL) - 0.5) * 10.0;
        double centralCalm = smoothstep(Mth.clamp((distance - 220.0) / 760.0, 0.0, 1.0));
        double radialLift = smoothstep(Mth.clamp((distance - 760.0) / 1160.0, 0.0, 1.0)) * 7.5;
        double outerRise = smoothstep(Mth.clamp((distance - 1450.0) / 500.0, 0.0, 1.0)) * 3.5;
        int adaptiveGround = (int)Math.round(
            seaLevel + 8.0 + broad * (0.20 + centralCalm * 0.80) + radialLift + outerRise
        );
        // v2: 阶梯式水位下降，产生瀑布
        double slopeNoise = valueNoise(blockX, blockZ, 340, 0x574154455246414CL);
        int terrace = (int)(slopeNoise * 5.0);
        int targetWater = Math.min(adaptiveGround - 3, dryTop - 3) - terrace;
        return Mth.clamp(targetWater, seaLevel + 1, seaLevel + 39);
    }

    private static double square(double value) {
        return value * value;
    }

    private static double featheredRange(double value, double minimum, double maximum, double feather) {
        return smoothstep(Mth.clamp((value - (minimum - feather)) / feather, 0.0, 1.0))
            * smoothstep(Mth.clamp(((maximum + feather) - value) / feather, 0.0, 1.0));
    }

    private static double segmentStrength(double x, double z, double startX, double startZ,
                                          double endX, double endZ, double halfWidth,
                                          double crossFeather, double endFeather) {
        double deltaX = endX - startX;
        double deltaZ = endZ - startZ;
        double length = Math.hypot(deltaX, deltaZ);
        double directionX = deltaX / length;
        double directionZ = deltaZ / length;
        double relativeX = x - startX;
        double relativeZ = z - startZ;
        double along = relativeX * directionX + relativeZ * directionZ;
        double across = Math.abs(-relativeX * directionZ + relativeZ * directionX);
        double longitudinal = smoothstep(Mth.clamp((along + endFeather) / endFeather, 0.0, 1.0))
            * smoothstep(Mth.clamp((length + endFeather - along) / endFeather, 0.0, 1.0));
        double crossProfile = smoothstep(Mth.clamp(
            (halfWidth + crossFeather - across) / crossFeather, 0.0, 1.0
        ));
        return longitudinal * crossProfile;
    }

    private double valueNoise(int blockX, int blockZ, int scale, long salt) {
        int cellX = Math.floorDiv(blockX, scale);
        int cellZ = Math.floorDiv(blockZ, scale);
        double fractionX = Math.floorMod(blockX, scale) / (double)scale;
        double fractionZ = Math.floorMod(blockZ, scale) / (double)scale;
        double blendX = smoothstep(fractionX);
        double blendZ = smoothstep(fractionZ);
        double northWest = latticeValue(cellX, cellZ, salt);
        double northEast = latticeValue(cellX + 1, cellZ, salt);
        double southWest = latticeValue(cellX, cellZ + 1, salt);
        double southEast = latticeValue(cellX + 1, cellZ + 1, salt);
        double north = northWest + (northEast - northWest) * blendX;
        double south = southWest + (southEast - southWest) * blendX;
        return north + (south - north) * blendZ;
    }

    private double latticeValue(int cellX, int cellZ, long salt) {
        long value = seed ^ salt;
        value ^= (long)cellX * 0x632BE59BD9B4E019L;
        value ^= (long)cellZ * 0x9E3779B97F4A7C15L;
        return unit(mix(value));
    }

    private static double smoothstep(double value) {
        return value * value * (3.0 - 2.0 * value);
    }

    public static double smoothstepValue(double value) {
        return smoothstep(value);
    }

    private static long mix(long value) {
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        value ^= value >>> 27;
        value *= 0x94d049bb133111ebL;
        return value ^ value >>> 31;
    }

    private static double unit(long value) {
        return (value >>> 11) * 0x1.0p-53;
    }

    public enum FieldKind {
        NONE,
        WHEAT,
        PATH
    }

    public enum LandscapeZone {
        OPEN_MEADOW,
        FLOWER_MEADOW,
        GROVE,
        WETLAND,
        ROCKY_SLOPE
    }

    private record FieldDescriptor(double centerX, double centerZ, double cosRotation, double sinRotation,
                                   double halfLength, double halfWidth, double phase, long salt) {
    }

    private record LakeDescriptor(double centerX, double centerZ, double radiusX, double radiusZ,
                                   double phase, long salt) {
    }

    private record TributaryDescriptor(double startX, double startZ, double deltaX, double deltaZ,
                                       double directionX, double directionZ, double lengthSquared,
                                       double width, double meander, double phase) {
    }

    private record HillDescriptor(double centerX, double centerZ, double radiusX, double radiusZ,
                                  double height) {
    }

    private record OxbowDescriptor(double centerX, double centerZ, double radiusX, double radiusZ,
                                   double gapAngle) {
    }

    private record PondDescriptor(double centerX, double centerZ, double radiusX, double radiusZ,
                                  long salt) {
    }

    // v2 新增：地形特征描述符
    private record RidgeDescriptor(double dirX, double dirZ, double length, double width, double height) {
    }

    private record CliffDescriptor(double centerX, double centerZ, double radius, double angle,
                                   double arc, double falloff) {
    }

    private record CanyonDescriptor(double startX, double startZ, double deltaX, double deltaZ,
                                    double lengthSquared, double width, double depth) {
    }

    private record MesaDescriptor(double centerX, double centerZ, double radius, double height) {
    }
}
