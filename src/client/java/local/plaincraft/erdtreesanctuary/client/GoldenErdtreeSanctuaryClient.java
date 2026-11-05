package local.plaincraft.erdtreesanctuary.client;

import local.plaincraft.erdtreesanctuary.GoldenErdtreeSanctuaryMod;
import local.plaincraft.erdtreesanctuary.SanctuarySnapshotPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.particle.v1.ParticleFactoryRegistry;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.KeyMapping;
import com.mojang.blaze3d.platform.InputConstants;
import org.lwjgl.glfw.GLFW;

public final class GoldenErdtreeSanctuaryClient implements ClientModInitializer {
    private static final KeyMapping SETTINGS_KEY = new KeyMapping(
        "key.plaincraft_erdtree_sanctuary.settings", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G,
        "key.categories.plaincraft_erdtree_sanctuary"
    );

    @Override
    public void onInitializeClient() {
        ParticleFactoryRegistry registry = ParticleFactoryRegistry.getInstance();
        registry.register(GoldenErdtreeSanctuaryMod.GOLD_LEAF,
            sprites -> new GoldenParticle.Provider(sprites, GoldenParticle.Kind.LEAF));
        registry.register(GoldenErdtreeSanctuaryMod.WHITE_GOLD_MOTE,
            sprites -> new GoldenParticle.Provider(sprites, GoldenParticle.Kind.MOTE));
        registry.register(GoldenErdtreeSanctuaryMod.GOLD_SPARK,
            sprites -> new GoldenParticle.Provider(sprites, GoldenParticle.Kind.SPARK));
        registry.register(GoldenErdtreeSanctuaryMod.GOLD_WISP,
            sprites -> new GoldenParticle.Provider(sprites, GoldenParticle.Kind.WISP));
        KeyBindingHelper.registerKeyBinding(SETTINGS_KEY);
        ClientPlayNetworking.registerGlobalReceiver(SanctuarySnapshotPayload.TYPE, (payload, context) ->
            context.client().execute(() -> SnapshotVoxyImporter.onServerSnapshot(context.client(), payload))
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
            SnapshotVoxyImporter.onDisconnect(client)
        );
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, world) ->
            SnapshotVoxyImporter.onWorldChanged(client)
        );
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (SETTINGS_KEY.consumeClick()) {
                client.setScreen(new SanctuarySettingsScreen());
            }
        });
    }
}
