package local.plaincraft.acnailong1;

import java.util.Map;
import java.util.function.Supplier;
import net.fabricmc.loader.api.FabricLoader;

/** 加载线程发布只读快照。可选菜单只取标量，不持有存档或客户端对象。 */
final class SnapshotProgress {
    private static volatile Map<String, Object> current = Map.of();

    private SnapshotProgress() {}

    static void register() {
        Supplier<Map<String, Object>> read = () -> current;
        FabricLoader.getInstance().getObjectShare().put(GoldenErdtreeSanctuaryMod.MOD_ID + ":import_progress_v1", read);
    }

    static void stage(String label) {
        count(label, 0, 0);
    }

    static void count(String label, long done, long total) {
        current = Map.of("stage", label, "done", done, "total", total, "time", System.nanoTime());
    }

    private static void finish(String label) {
        current = Map.of("stage", label, "finished", true, "time", System.nanoTime());
    }

    static void terrainResult(ErdtreeSnapshotInstaller.Result result) {
        switch (result) {
            case ALREADY_INJECTED -> finish("沿用已安装地形");
            case SNAPSHOT_MISSING -> finish("缺少地形快照，已跳过");
            case EXISTING_WORLD -> finish("沿用原有存档");
            case TARGET_OCCUPIED -> finish("区域已占用，已跳过");
            case FAILED -> finish("地形导入失败");
            case INJECTED -> { /* 还有独立的远景阶段。 */ }
        }
    }

    static void voxyResult(VoxyLodSnapshotInstaller.Result result) {
        voxyStatus(switch (result) {
            case INSTALLED -> "地形与远景已就绪";
            case DISABLED, MOD_MISSING -> "地形已就绪，远景跳过";
            case SNAPSHOT_MISSING, TARGET_OCCUPIED -> "准备转交 MCA 远景";
            case FAILED -> "地形已就绪，远景直写失败";
        });
    }

    static void voxyStatus(String label) {
        finish(label);
    }
}
