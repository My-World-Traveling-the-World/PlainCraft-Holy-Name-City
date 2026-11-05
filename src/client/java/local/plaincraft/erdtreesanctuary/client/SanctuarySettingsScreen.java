package local.plaincraft.erdtreesanctuary.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class SanctuarySettingsScreen extends Screen {
    SanctuarySettingsScreen() {
        super(Component.translatable("screen.plaincraft_erdtree_sanctuary.settings"));
    }

    @Override
    protected void init() {
        int left = width / 2 - 102;
        int top = height / 2 - 54;
        addQualityButton(left, top, "关闭", "off");
        addQualityButton(left + 104, top, "低", "low");
        addQualityButton(left, top + 26, "中", "medium");
        addQualityButton(left + 104, top + 26, "高", "high");
        addQualityButton(left + 52, top + 52, "电影级", "cinematic");
        addRenderableWidget(Button.builder(Component.translatable("gui.done"), button -> onClose())
            .bounds(width / 2 - 50, top + 86, 100, 20).build());
    }

    private void addQualityButton(int x, int y, String label, String commandValue) {
        addRenderableWidget(Button.builder(Component.literal(label), button -> setQuality(commandValue))
            .bounds(x, y, 100, 20).build());
    }

    private void setQuality(String quality) {
        if (minecraft != null && minecraft.player != null) {
            minecraft.player.connection.sendCommand("erdtree sanctuary particles " + quality);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        renderBackground(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(font, title, width / 2, height / 2 - 82, 0xFFFFD978);
        graphics.drawCenteredString(font, Component.translatable("screen.plaincraft_erdtree_sanctuary.hint"),
            width / 2, height / 2 - 68, 0xFFE8DDB8);
        super.render(graphics, mouseX, mouseY, partialTick);
    }
}
