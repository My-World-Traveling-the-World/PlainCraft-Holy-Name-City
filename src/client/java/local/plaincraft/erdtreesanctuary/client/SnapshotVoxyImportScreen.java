package local.plaincraft.erdtreesanctuary.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SnapshotVoxyImportScreen extends Screen {
    SnapshotVoxyImportScreen() {
        super(Component.literal("正在写入圣名之城远景数据"));
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 24, 0xFFFFD978);
        long processed = SnapshotVoxyImporter.processedSections();
        long total = SnapshotVoxyImporter.totalSections();
        String detail = total > 0L
            ? String.format("正在导入 Voxy LOD：%,d / %,d（%.1f%%）", processed, total, processed * 100.0 / total)
            : "正在等待 Voxy 存储就绪，请勿退出世界";
        graphics.drawCenteredString(font, Component.literal(detail), width / 2, height / 2, 0xFFE8DDB8);
        graphics.drawCenteredString(font,
            Component.literal("只在首次连接此世界时执行；完成后会自动恢复 VSS 和远景渲染"),
            width / 2, height / 2 + 20, 0xFFB8B8B8);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
