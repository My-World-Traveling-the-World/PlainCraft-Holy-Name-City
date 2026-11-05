package local.plaincraft.erdtreesanctuary;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.biome.Climate;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class SanctuarySavedData extends SavedData {
    public static final String ID = "plaincraft_erdtree_sanctuary";
    private static final int EXTERNAL_HYDROLOGY_VERSION = 1;
    private long seed;
    private int centerX;
    private int centerZ;
    private boolean initialized;
    private boolean treeStarted;
    private boolean lazyTreeMode;
    private boolean snapshotInjected;
    private String snapshotFormat = "";
    private boolean externalHydrologyInitialized;
    private SanctuaryExternalHydrology externalHydrology = SanctuaryExternalHydrology.empty();
    private final Map<UUID, ParticleQuality> playerParticleQuality = new HashMap<>();

    public static SanctuarySavedData create() {
        return new SanctuarySavedData();
    }

    public static SanctuarySavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        SanctuarySavedData data = new SanctuarySavedData();
        data.seed = tag.getLong("Seed");
        data.centerX = tag.getInt("CenterX");
        data.centerZ = tag.getInt("CenterZ");
        data.initialized = tag.getBoolean("Initialized");
        data.treeStarted = tag.getBoolean("TreeStarted");
        data.lazyTreeMode = tag.contains("LazyTreeMode") ? tag.getBoolean("LazyTreeMode") : !data.treeStarted;
        data.snapshotInjected = tag.getBoolean("SnapshotInjected");
        data.snapshotFormat = tag.getString("SnapshotFormat");
        data.externalHydrologyInitialized = tag.getInt("ExternalHydrologyVersion") == EXTERNAL_HYDROLOGY_VERSION;
        if (data.externalHydrologyInitialized && tag.contains("ExternalHydrology")) {
            data.externalHydrology = SanctuaryExternalHydrology.load(tag.getCompound("ExternalHydrology"));
        }
        CompoundTag qualities = tag.getCompound("PlayerParticleQuality");
        for (String key : qualities.getAllKeys()) {
            try {
                data.playerParticleQuality.put(UUID.fromString(key), ParticleQuality.byName(qualities.getString(key)));
            } catch (IllegalArgumentException ignored) {
            }
        }
        return data;
    }

    public SanctuaryLayout initialize(long worldSeed) {
        return initialize(worldSeed, (Climate.Sampler) null);
    }

    public SanctuaryLayout initialize(long worldSeed, Climate.Sampler sampler) {
        if (!initialized) {
            SanctuaryLayout layout = sampler == null ? SanctuaryLayout.select(worldSeed) : SanctuaryLayout.select(worldSeed, sampler);
            seed = worldSeed;
            centerX = layout.centerX();
            centerZ = layout.centerZ();
            initialized = true;
            lazyTreeMode = true;
            setDirty();
        }
        return layout();
    }

    public SanctuaryLayout initializeSelected(long worldSeed, SanctuaryLayout selected) {
        if (!initialized) {
            seed = worldSeed;
            centerX = selected.centerX();
            centerZ = selected.centerZ();
            initialized = true;
            lazyTreeMode = true;
            setDirty();
        }
        return layout();
    }

    public SanctuaryLayout layout() {
        return new SanctuaryLayout(seed, centerX, centerZ);
    }

    public boolean initialized() {
        return initialized;
    }

    public boolean treeStarted() {
        return treeStarted;
    }

    public void markTreeStarted() {
        treeStarted = true;
        setDirty();
    }

    public boolean lazyTreeMode() {
        return lazyTreeMode;
    }

    public boolean snapshotInjected() {
        return snapshotInjected;
    }

    public String snapshotFormat() {
        return snapshotFormat;
    }

    public synchronized SanctuaryExternalHydrology externalHydrology(ServerLevel level, SanctuaryLayout layout) {
        if (!externalHydrologyInitialized) {
            externalHydrology = SanctuaryExternalHydrology.plan(level, layout);
            externalHydrologyInitialized = true;
            setDirty();
        }
        return externalHydrology;
    }

    public void markSnapshotInjected(String format) {
        snapshotInjected = true;
        snapshotFormat = format;
        treeStarted = true;
        lazyTreeMode = false;
        setDirty();
    }

    public ParticleQuality particleQuality(UUID playerId) {
        return playerParticleQuality.getOrDefault(playerId, ParticleQuality.HIGH);
    }

    public void setParticleQuality(UUID playerId, ParticleQuality quality) {
        playerParticleQuality.put(playerId, quality);
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("Seed", seed);
        tag.putInt("CenterX", centerX);
        tag.putInt("CenterZ", centerZ);
        tag.putBoolean("Initialized", initialized);
        tag.putBoolean("TreeStarted", treeStarted);
        tag.putBoolean("LazyTreeMode", lazyTreeMode);
        tag.putBoolean("SnapshotInjected", snapshotInjected);
        tag.putString("SnapshotFormat", snapshotFormat);
        tag.putInt("ExternalHydrologyVersion", EXTERNAL_HYDROLOGY_VERSION);
        tag.put("ExternalHydrology", externalHydrology.save());
        CompoundTag qualities = new CompoundTag();
        playerParticleQuality.forEach((playerId, quality) -> qualities.putString(playerId.toString(), quality.name()));
        tag.put("PlayerParticleQuality", qualities);
        return tag;
    }
}
