package local.plaincraft.acnailong1;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.biome.Climate;

public final class SanctuarySavedData extends SavedData {
    public static final String ID = "ac_nailong_1_sanctuary";
    private static final int EXTERNAL_HYDROLOGY_VERSION = 1;
    private long seed;
    private int centerX;
    private int centerZ;
    private boolean initialized;
    private boolean snapshotInjected;
    // 仅在本次主世界加载的两个阶段之间持有，一次取走，不写入存档。
    private Runnable pendingVoxyImport;
    private String snapshotFormat = "";
    private boolean externalHydrologyInitialized;
    private SanctuaryExternalHydrology externalHydrology = SanctuaryExternalHydrology.empty();

    public static SanctuarySavedData create() {
        return new SanctuarySavedData();
    }

    void deferVoxyImport(Runnable task) {
        pendingVoxyImport = task;
    }

    void finishVoxyImport() {
        Runnable task = pendingVoxyImport;
        pendingVoxyImport = null;
        if (task != null) task.run();
    }

    public static SanctuarySavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        SanctuarySavedData data = new SanctuarySavedData();
        data.seed = tag.getLong("Seed");
        data.centerX = tag.getInt("CenterX");
        data.centerZ = tag.getInt("CenterZ");
        data.initialized = tag.getBoolean("Initialized");
        data.snapshotInjected = tag.getBoolean("SnapshotInjected");
        data.snapshotFormat = tag.getString("SnapshotFormat");
        data.externalHydrologyInitialized = tag.getInt("ExternalHydrologyVersion") == EXTERNAL_HYDROLOGY_VERSION;
        if (data.externalHydrologyInitialized && tag.contains("ExternalHydrology")) {
            data.externalHydrology = SanctuaryExternalHydrology.load(tag.getCompound("ExternalHydrology"));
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
        setDirty();
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("Seed", seed);
        tag.putInt("CenterX", centerX);
        tag.putInt("CenterZ", centerZ);
        tag.putBoolean("Initialized", initialized);
        tag.putBoolean("SnapshotInjected", snapshotInjected);
        tag.putString("SnapshotFormat", snapshotFormat);
        tag.putInt("ExternalHydrologyVersion", EXTERNAL_HYDROLOGY_VERSION);
        tag.put("ExternalHydrology", externalHydrology.save());
        return tag;
    }
}
