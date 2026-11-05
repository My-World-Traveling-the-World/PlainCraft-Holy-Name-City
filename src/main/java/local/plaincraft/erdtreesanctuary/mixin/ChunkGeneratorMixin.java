package local.plaincraft.erdtreesanctuary.mixin;

import local.plaincraft.erdtreesanctuary.SanctuaryBiomeWriter;
import local.plaincraft.erdtreesanctuary.SanctuaryFinalDecorator;
import local.plaincraft.erdtreesanctuary.SanctuaryRuntime;
import local.plaincraft.erdtreesanctuary.SanctuaryTerrainFinalizer;
import java.util.concurrent.atomic.AtomicBoolean;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ChunkGenerator.class)
public abstract class ChunkGeneratorMixin {
    private static final Logger PLAINCRAFT_LOGGER = LoggerFactory.getLogger("plaincraft_erdtree_sanctuary/hydrology");
    private static final AtomicBoolean PLAINCRAFT_LOGGED_LEVEL_TYPE = new AtomicBoolean();

    @Inject(method = "applyBiomeDecoration", at = @At("HEAD"))
    private void plaincraft$restoreSanctuaryBiomeBeforeFeatures(WorldGenLevel level, ChunkAccess chunk,
                                                                 StructureManager structures, CallbackInfo callback) {
        SanctuaryRuntime.Context context = plaincraft$context(level);
        if (context != null) {
            SanctuaryBiomeWriter.apply(chunk, level.getLevel().getChunkSource().randomState().sampler());
            SanctuaryTerrainFinalizer.apply(level, chunk, context, structures);
        }
    }

    @Inject(method = "applyBiomeDecoration", at = @At("TAIL"))
    private void plaincraft$decorateFinishedSanctuarySurface(WorldGenLevel level, ChunkAccess chunk,
                                                              StructureManager structures, CallbackInfo callback) {
        SanctuaryRuntime.Context context = plaincraft$context(level);
        if (context != null) {
            SanctuaryTerrainFinalizer.sealHydrology(level, chunk, context, structures);
            SanctuaryFinalDecorator.decorate(level, chunk, (ChunkGenerator)(Object)this, context);
        }
    }

    private static SanctuaryRuntime.Context plaincraft$context(WorldGenLevel level) {
        if (level.getLevel().dimension() != Level.OVERWORLD) return null;
        SanctuaryRuntime.Context context = SanctuaryRuntime.get(
            level.getLevel().getChunkSource().randomState().sampler()
        );
        if (context != null && PLAINCRAFT_LOGGED_LEVEL_TYPE.compareAndSet(false, true)) {
            PLAINCRAFT_LOGGER.info("Golden Erdtree hydrology active through worldgen level implementation {}.",
                level.getClass().getName());
        }
        return context;
    }
}
