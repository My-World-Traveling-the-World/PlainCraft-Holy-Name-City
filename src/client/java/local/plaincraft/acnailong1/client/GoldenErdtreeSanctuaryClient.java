package local.plaincraft.acnailong1.client;

import local.plaincraft.acnailong1.SanctuarySnapshotPayload;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientWorldEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class GoldenErdtreeSanctuaryClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(SanctuarySnapshotPayload.TYPE, (payload, context) ->
            context.client().execute(() -> SnapshotVoxyImporter.onServerSnapshot(context.client(), payload))
        );
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
            SnapshotVoxyImporter.onDisconnect(client)
        );
        ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE.register((client, world) ->
            SnapshotVoxyImporter.onWorldChanged(client)
        );
    }
}
