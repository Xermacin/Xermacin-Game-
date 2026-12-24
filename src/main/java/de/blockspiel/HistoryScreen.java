package de.blockspiel;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class HistoryScreen extends Screen {
    private final int page;

    HistoryScreen(int page) {
        super(Component.literal("Bisherige Blöcke"));
        this.page = page;
    }

    @Override
    protected void init() {
        int left = width / 2 - 100;
        int textWidth = Math.min(360, width - 20);
        int textLeft = width / 2 - textWidth / 2;
        addRenderableWidget(new StringWidget(left, 15, 200, 12, title, font));
        int rows = Math.max(1, (height - 75) / 12);
        int size = Blockspiel.history.size();
        // Neueste zuerst.
        for (int i = page * rows; i < Math.min(size, (page + 1) * rows); i++) {
            String line = (size - i) + ". " + Blockspiel.history.get(size - 1 - i);
            addRenderableWidget(new StringWidget(textLeft, 35 + (i - page * rows) * 12, textWidth, 12,
                    Component.literal(line), font));
        }
        if ((page + 1) * rows < size) {
            addRenderableWidget(Button.builder(Component.literal("Ältere"),
                    b -> minecraft.gui.setScreen(new HistoryScreen(page + 1)))
                    .bounds(left, height - 30, 95, 20).build());
        }
        addRenderableWidget(Button.builder(Component.literal("OK"), b -> onClose())
                .bounds(left + 105, height - 30, 95, 20).build());
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
