package de.blockspiel;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public class BlockspielClient implements ClientModInitializer {
    private int seenTask;
    private int seenDice;

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category = KeyMapping.Category.register(
                Identifier.fromNamespaceAndPath("blockspiel", "main"));
        KeyMapping key = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.blockspiel.start", InputConstants.Type.KEYBOARD, InputConstants.KEY_K, category));

        KeyMapping list = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.blockspiel.list", InputConstants.Type.KEYBOARD, InputConstants.KEY_M, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (seenTask != Blockspiel.taskPopups && client.player != null && client.gui.screen() == null) {
                seenTask = Blockspiel.taskPopups;
                if (Blockspiel.taskOpen) client.gui.setScreen(new TaskScreen());
            }
            if (seenDice != Blockspiel.dicePopups && client.player != null && client.gui.screen() == null) {
                seenDice = Blockspiel.dicePopups;
                client.gui.setScreen(new DiceScreen());
            }
            while (list.consumeClick()) {
                if (client.player != null && client.gui.screen() == null && Blockspiel.history.size() >= 2)
                    client.gui.setScreen(new HistoryScreen(0));
            }
            while (key.consumeClick()) {
                if (client.player == null) continue;
                if (Blockspiel.started) client.player.connection.sendCommand("blockspiel");
                else client.gui.setScreen(new DifficultyScreen());
            }
        });
    }
}
