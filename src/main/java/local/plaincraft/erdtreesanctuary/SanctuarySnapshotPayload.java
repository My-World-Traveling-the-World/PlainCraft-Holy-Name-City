package local.plaincraft.erdtreesanctuary;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

public record SanctuarySnapshotPayload(
    int protocol,
    boolean snapshotInjected,
    String dimension,
    int centerX,
    int centerZ,
    String snapshotFormat,
    String snapshotHash
) implements CustomPacketPayload {
    public static final int PROTOCOL = 1;
    public static final Type<SanctuarySnapshotPayload> TYPE = new Type<>(
        ResourceLocation.fromNamespaceAndPath(GoldenErdtreeSanctuaryMod.MOD_ID, "snapshot_metadata")
    );
    public static final StreamCodec<FriendlyByteBuf, SanctuarySnapshotPayload> CODEC = CustomPacketPayload.codec(
        SanctuarySnapshotPayload::write,
        SanctuarySnapshotPayload::new
    );

    private SanctuarySnapshotPayload(FriendlyByteBuf buffer) {
        this(
            buffer.readVarInt(),
            buffer.readBoolean(),
            buffer.readUtf(128),
            buffer.readInt(),
            buffer.readInt(),
            buffer.readUtf(128),
            buffer.readUtf(128)
        );
    }

    private void write(FriendlyByteBuf buffer) {
        buffer.writeVarInt(protocol);
        buffer.writeBoolean(snapshotInjected);
        buffer.writeUtf(dimension, 128);
        buffer.writeInt(centerX);
        buffer.writeInt(centerZ);
        buffer.writeUtf(snapshotFormat, 128);
        buffer.writeUtf(snapshotHash, 128);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
