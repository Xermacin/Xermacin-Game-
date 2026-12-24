package de.blockspiel;

import java.util.Random;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.StringWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public class DiceScreen extends Screen {
    private static final int[] FACES = {10, 25, 40, 50, 60, 75, 90};
    private final Random random = new Random();
    private int ticks;
    private StringWidget dice;
    private StringWidget result;

    DiceScreen() {
        super(Component.literal("Würfel"));
    }

    @Override
    protected void init() {
        result = addRenderableWidget(new StringWidget(width / 2 - 150, height / 2 - 50, 300, 12,
                Component.literal("Der Würfel rollt..."), font));
        dice = addRenderableWidget(new StringWidget(width / 2 - 150, height / 2 - 20, 300, 12,
                face(Blockspiel.diceChance), font));
        addRenderableWidget(Button.builder(Component.literal("OK"), b -> onClose())
                .bounds(width / 2 - 50, height / 2 + 10, 100, 20).build());
    }

    // Der Würfel rollt 2 Sekunden und bleibt dann stehen.
    @Override
    public void tick() {
        if (ticks >= 40) return;
        ticks++;
        if (ticks == 40) {
            dice.setMessage(face(Blockspiel.diceChance));
            result.setMessage(Component.literal(Blockspiel.diceResult));
        }
        else if (ticks % 3 == 0) dice.setMessage(face(FACES[random.nextInt(FACES.length)]));
    }

    private Component face(int percent) {
        return Component.literal("Würfel: " + percent + " %");
    }
}
