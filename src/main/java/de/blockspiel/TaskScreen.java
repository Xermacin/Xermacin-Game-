package de.blockspiel;

import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class TaskScreen extends Screen {
    TaskScreen() {
        super(Component.literal("Aufgabe"));
    }

    @Override
    protected void init() {
        addRenderableWidget(new StringWidget(width / 2 - 150, height / 2 - 40, 300, 12,
                Component.literal("Das Spiel steht. Wähle!"), font));
        // Die Seiten werden zufällig vertauscht.
        boolean swap = Math.random() < 0.5;
        add("?", swap ? "wuerfel" : "aufgabe", -105);
        add("?", swap ? "aufgabe" : "wuerfel", 5);
    }

    private void add(String label, String command, int offset) {
        addRenderableWidget(Button.builder(Component.literal(label), b -> {
            minecraft.player.connection.sendCommand("blockspiel " + command);
            onClose();
        }).bounds(width / 2 + offset, height / 2, 100, 20).build());
    }

    @Override
    public boolean shouldCloseOnEsc() {
        return false;
    }
}
