package de.blockspiel;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.HashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.Mth;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;

public class Blockspiel implements ModInitializer {
    private int interval = 10 * 60 * 20;              // Wechselzeit in Ticks
    private int range;                                // 0 = alle Blöcke
    private boolean ultra;                            // Blöcke sammeln sich an
    private final List<Target> older = new ArrayList<>();
    static volatile boolean started;                 // läuft oder pausiert
    private static final int RADIUS = 8;              // Chunks um den Spieler

    private final Random random = new Random();
    private final Set<Block> banned = new LinkedHashSet<>();
    private boolean running;
    private boolean paused;
    private int ticksLeft;
    private int sweep;
    private Target current;  // das Geheimnis: ein Block oder eine Gruppe seltener Blöcke
    private Target previous;
    private Target lost;

    private record Target(String name, Set<Block> blocks) {}

    // Für das Menü (Einzelspieler / LAN-Host).
    static final List<String> history = new CopyOnWriteArrayList<>();
    static volatile int popups;

    // Ereignis: Spiel stoppt, zwei verdeckte Optionen.
    static volatile int taskPopups;
    static volatile boolean taskOpen;
    static volatile int dicePopups;
    static volatile String diceResult = "";
    static volatile int diceChance;
    private static final int[] DICE = {10, 25, 40, 50, 60, 75, 90};
    private int eventEvery = 7 * 60 * 20;
    private int untilEvent = eventEvery;
    private boolean diceUsed;             // beim ersten Würfeln passiert nichts
    private UUID culprit;                 // Spieler mit der laufenden Aufgabe
    private int taskLeft;
    private int mobTicks;                 // Strafe: Extra-Monster
    private Task task;
    private int startCount;

    // type: "erfolg", "item" oder "mob"
    private record Task(String type, String id, int amount, int minutes, String text) {}

    private static final List<Task> TASKS = List.of(
            new Task("erfolg", "story/smelt_iron", 1, 4, "Erfolg: Eisen schmelzen"),
            new Task("erfolg", "story/iron_tools", 1, 5, "Erfolg: Eisenspitzhacke"),
            new Task("erfolg", "husbandry/plant_seed", 1, 3, "Erfolg: Saat pflanzen"),
            new Task("erfolg", "husbandry/breed_an_animal", 1, 4, "Erfolg: Tiere züchten"),
            new Task("erfolg", "adventure/trade", 1, 5, "Erfolg: Mit Dorfbewohner handeln"),
            new Task("item", "torch", 16, 3, "Crafte 16 Fackeln"),
            new Task("item", "bread", 3, 4, "Crafte 3 Brote"),
            new Task("item", "bucket", 1, 4, "Crafte einen Eimer"),
            new Task("item", "shield", 1, 3, "Crafte ein Schild"),
            new Task("item", "arrow", 8, 4, "Crafte 8 Pfeile"),
            new Task("mob", "cow", 1, 2, "Finde eine Kuh"),
            new Task("mob", "sheep", 1, 2, "Finde ein Schaf"),
            new Task("mob", "creeper", 1, 3, "Finde einen Creeper"),
            new Task("mob", "witch", 1, 4, "Finde eine Hexe"),
            new Task("mob", "villager", 1, 4, "Finde einen Dorfbewohner"));

    private static final List<String> REWARDS = List.of(
            "iron_sword", "diamond_sword", "netherite_sword", "iron_pickaxe",
            "diamond_pickaxe", "diamond_chestplate", "netherite_chestplate");

    // Blockrun: den angesagten Block rechtzeitig craften.
    private boolean runMode;
    private Block runBlock;
    private boolean runDone;
    private final Map<UUID, Integer> crafted = new HashMap<>();
    private final Set<Integer> locked = new LinkedHashSet<>();   // gesperrte Slots (0-35, ohne Rüstung)

    // Nur craftbare Blöcke. Werkbank, Bretter und Ofen fehlen absichtlich.
    private static final List<String> RUN_BLOCKS = List.of(
            "torch", "ladder", "chest", "composter", "barrel", "oak_fence", "oak_door", "oak_stairs",
            "oak_slab", "oak_trapdoor", "cobblestone_stairs", "cobblestone_wall", "sandstone",
            "white_wool", "white_bed", "white_carpet", "lantern", "campfire", "bookshelf", "lectern",
            "loom", "smithing_table", "fletching_table", "cartography_table", "grindstone",
            "stonecutter", "blast_furnace", "smoker", "hopper", "rail", "tnt", "note_block",
            "jukebox", "piston", "lever", "hay_block", "scaffolding", "flower_pot", "iron_bars");

    @Override
    public void onInitialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
                dispatcher.register(Commands.literal("blockspiel")
                        .executes(ctx -> {
                            start(ctx.getSource().getServer());
                            return 1;
                        })
                        .then(Commands.literal("run")
                                .then(Commands.literal("einfach").executes(ctx -> chooseRun(ctx.getSource().getServer(), 10)))
                                .then(Commands.literal("mittel").executes(ctx -> chooseRun(ctx.getSource().getServer(), 7)))
                                .then(Commands.literal("schwer").executes(ctx -> chooseRun(ctx.getSource().getServer(), 5)))
                                .then(Commands.literal("ultra").executes(ctx -> chooseRun(ctx.getSource().getServer(), 3))))
                        .then(Commands.literal("aufgabe").executes(ctx -> answer(ctx.getSource().getServer(), true)))
                        .then(Commands.literal("wuerfel").executes(ctx -> answer(ctx.getSource().getServer(), false)))
                        .then(Commands.literal("einfach").executes(ctx -> choose(ctx.getSource().getServer(), 10, 0, false, 7)))
                        .then(Commands.literal("mittel").executes(ctx -> choose(ctx.getSource().getServer(), 7, 16 * 16, false, 10)))
                        .then(Commands.literal("schwer").executes(ctx -> choose(ctx.getSource().getServer(), 5, 11 * 16, false, 15)))
                        .then(Commands.literal("ultra").executes(ctx -> choose(ctx.getSource().getServer(), 3, 11 * 16, true, 20)))));
        ServerLifecycleEvents.SERVER_STARTED.register(this::load);
        ServerTickEvents.END_SERVER_TICK.register(this::tick);
    }

    // Schwierigkeit zählt nur beim ersten Start.
    private int choose(MinecraftServer server, int minutes, int radius, boolean isUltra, int eventMinutes) {
        if (!running && !paused) {
            interval = minutes * 60 * 20;
            range = radius;
            ultra = isUltra;
            eventEvery = untilEvent = eventMinutes * 60 * 20;
            start(server);
        }
        return 1;
    }

    private int answer(MinecraftServer server, boolean wantsTask) {
        if (!taskOpen) return 0;
        taskOpen = false;
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) return 0;
        ServerPlayer player = players.get(0);   // Host
        if (!wantsTask) {
            roll(server, player);
            return 1;
        }
        List<Task> possible = new ArrayList<>(TASKS);
        possible.removeIf(t -> t.type().equals("erfolg") && achieved(server, player, t.id())
                || t.type().equals("item") && banned.stream().anyMatch(b -> b.asItem() == item(t.id())));
        task = possible.get(random.nextInt(possible.size()));
        culprit = player.getUUID();
        if (task.type().equals("item")) startCount = count(player, item(task.id()));
        // Schwer: 75 % der Zeit, Ultra Hard: 50 %.
        int percent = minutes() == 3 ? 50 : minutes() == 5 ? 75 : 100;
        taskLeft = task.minutes() * 60 * 20 * percent / 100;
        int seconds = taskLeft / 20;
        say(server, "Aufgabe: " + task.text() + " in " + String.format("%d:%02d", seconds / 60, seconds % 60) + " Minuten");
        return 1;
    }

    private Item item(String id) {
        return BuiltInRegistries.ITEM.getValue(Identifier.parse(id));
    }

    private boolean achieved(MinecraftServer server, ServerPlayer player, String id) {
        var holder = server.getAdvancements().get(Identifier.parse(id));
        return holder != null && player.getAdvancements().getOrStartProgress(holder).isDone();
    }

    private boolean done(MinecraftServer server, ServerPlayer player) {
        if (task.type().equals("erfolg")) return achieved(server, player, task.id());
        if (task.type().equals("item")) return count(player, item(task.id())) - startCount >= task.amount();
        return !player.level().getEntities(player, player.getBoundingBox().inflate(8),
                e -> BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath().equals(task.id())).isEmpty();
    }

    private void tickEvent(MinecraftServer server) {
        if (mobTicks > 0 && --mobTicks % (15 * 20) == 0) {
            String[] mobs = {"zombie", "skeleton", "spider", "creeper"};
            for (ServerPlayer player : server.getPlayerList().getPlayers())
                run(server, "execute at " + player.getStringUUID() + " run summon "
                        + mobs[random.nextInt(mobs.length)] + " ~8 ~1 ~");
        }
        if (taskLeft > 0) {
            ServerPlayer player = server.getPlayerList().getPlayer(culprit);
            if (player == null) return;
            if (done(server, player)) {
                taskLeft = 0;
                reward(server, player);
            } else if (--taskLeft == 0) {
                say(server, "Aufgabe nicht geschafft!");
                loseHeart(server, player);
                roll(server, player);
            }
        } else if (--untilEvent <= 0) {
            untilEvent = eventEvery;
            taskOpen = true;
            taskPopups++;
        }
    }

    // Genau eine Belohnung, zur Hälfte verzaubert.
    private void reward(MinecraftServer server, ServerPlayer player) {
        String id = REWARDS.get(random.nextInt(REWARDS.size()));
        String enchant = id.endsWith("sword") ? "sharpness" : id.endsWith("pickaxe") ? "efficiency" : "protection";
        String extra = !ultra && random.nextBoolean() ? "[enchantments={\"minecraft:" + enchant + "\":3}]" : "";
        run(server, "give " + player.getStringUUID() + " minecraft:" + id + extra);
        say(server, "Aufgabe geschafft! Du bekommst eine Belohnung.");
    }

    // Modus anhand der Wechselzeit: 10, 7, 5 oder 3 Minuten.
    private int minutes() {
        return interval / (60 * 20);
    }

    // Dauerhaft Herzen verlieren (2 Lebenspunkte = 1 Herz).
    private void loseHeart(MinecraftServer server, ServerPlayer player) {
        int mode = minutes();
        if (mode == 10) return;                              // Einfach: keine Herzstrafe
        int floor = mode == 7 ? 10 : mode == 5 ? 6 : 2;      // 5, 3 oder 1 Herz
        int loss = mode == 3 ? 2 : 1;                        // Ultra: 1 Herz, sonst ein halbes
        int now = Math.round(player.getMaxHealth());
        if (now <= floor) return;
        run(server, "attribute " + player.getStringUUID() + " minecraft:max_health base set "
                + Math.max(floor, now - loss));
        say(server, "Du verlierst dauerhaft " + (loss == 2 ? "ein Herz!" : "ein halbes Herz!"));
    }

    private void roll(MinecraftServer server, ServerPlayer player) {
        diceChance = DICE[random.nextInt(DICE.length)];
        boolean hit = diceUsed && random.nextInt(100) < diceChance;
        diceResult = "Glück gehabt, nichts passiert!";
        if (hit) {
            int bad = random.nextInt(3);
            if (bad == 0) {
                player.getInventory().clearContent();
                player.inventoryMenu.getCraftSlots().clearContent();
                player.containerMenu.setCarried(ItemStack.EMPTY);
                diceResult = "Dein Inventar ist weg!";
            } else if (bad == 1) {
                mobTicks = 5 * 60 * 20;
                diceResult = "5 Minuten lang extra Monster!";
            } else {
                run(server, "effect give " + player.getStringUUID() + " minecraft:slowness 180 1");
                run(server, "effect give " + player.getStringUUID() + " minecraft:mining_fatigue 180 1");
                diceResult = "3 Minuten Langsamkeit und Abbaulähmung!";
            }
        }
        diceUsed = true;
        dicePopups++;
        write(diceFile(server), List.of("benutzt"));
    }

    private void run(MinecraftServer server, String command) {
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput(), command);
    }

    private Path diceFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("blockspiel-wuerfel.txt");
    }

    private int count(ServerPlayer player, Item item) {
        int total = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == item) total += stack.getCount();
        }
        ItemStack carried = player.containerMenu.getCarried();
        if (carried.getItem() == item) total += carried.getCount();
        return total;
    }

    // Gesperrte Blöcke auch aus Inventar, Crafting-Feld und Mauszeiger löschen.
    private void removeBannedItems(MinecraftServer server) {
        Set<Item> items = new HashSet<>();
        for (Block block : banned) {
            Item item = block.asItem();
            items.add(item);
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            clear(player.getInventory(), items);
            clear(player.inventoryMenu.getCraftSlots(), items);
            if (items.contains(player.containerMenu.getCarried().getItem()))
                player.containerMenu.setCarried(ItemStack.EMPTY);
        }
    }

    private void clear(Container container, Set<Item> items) {
        for (int i = 0; i < container.getContainerSize(); i++)
            if (items.contains(container.getItem(i).getItem())) container.setItem(i, ItemStack.EMPTY);
    }

    private int chooseRun(MinecraftServer server, int minutes) {
        if (!running && !paused) {
            runMode = true;
            interval = minutes * 60 * 20;
            range = 0;
            ultra = false;
            start(server);
        }
        return 1;
    }

    private void nextRunBlock(MinecraftServer server) {
        ticksLeft = interval;
        runDone = false;
        crafted.clear();
        List<Block> possible = new ArrayList<>();
        for (String id : RUN_BLOCKS) {
            Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(id));
            if (!banned.contains(block) && block != runBlock) possible.add(block);
        }
        runBlock = possible.isEmpty() ? null : possible.get(random.nextInt(possible.size()));
        if (runBlock == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            crafted.put(player.getUUID(), craftCount(player));
        say(server, "Crafte: " + runBlock.getName().getString());
    }

    private int craftCount(ServerPlayer player) {
        return player.getStats().getValue(Stats.ITEM_CRAFTED.get(runBlock.asItem()));
    }

    private void tickRun(MinecraftServer server) {
        if (runBlock == null) return;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (runDone) break;
            int now = craftCount(player);
            if (now > crafted.computeIfAbsent(player.getUUID(), id -> now)) {
                runDone = true;
                say(server, "Geschafft!");
            }
        }
        if (--ticksLeft <= 0) {
            String name = runBlock.getName().getString();
            history.add(name);
            write(historyFile(server), history);
            if (!runDone) failRun(server);
            nextRunBlock(server);
            return;
        }
        if (ticksLeft % 20 == 0) {
            int s = ticksLeft / 20;
            String text = String.format("%02d:%02d | ", s / 60, s % 60)
                    + (runDone ? "Geschafft" : "Crafte: " + runBlock.getName().getString());
            for (ServerPlayer player : server.getPlayerList().getPlayers())
                player.sendOverlayMessage(Component.literal(text));
        }
    }

    // Block löschen, Slot sperren, in Hard und Ultra Hard ein halbes Herz weg.
    private void failRun(MinecraftServer server) {
        say(server, "Nicht geschafft! " + runBlock.getName().getString() + " wird gelöscht.");
        banned.add(runBlock);
        save(server);
        List<Integer> free = new ArrayList<>();
        for (int i = 0; i < 36; i++) if (!locked.contains(i)) free.add(i);
        if (free.size() > 1) {
            locked.add(free.get(random.nextInt(free.size())));
            write(lockFile(server), locked.stream().map(String::valueOf).toList());
        }
        int mode = minutes();
        if (mode > 5) return;
        int floor = mode == 5 ? 6 : 2;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            int now = Math.round(player.getMaxHealth());
            if (now > floor) run(server, "attribute " + player.getStringUUID()
                    + " minecraft:max_health base set " + (now - 1));
        }
    }

    // Gesperrte Slots sind mit einem Buch der Erkenntnis belegt (kann man nicht platzieren).
    private void keepLocks(MinecraftServer server) {
        Item blocker = item("knowledge_book");
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            var inventory = player.getInventory();
            if (player.containerMenu.getCarried().getItem() == blocker)
                player.containerMenu.setCarried(ItemStack.EMPTY);
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                ItemStack stack = inventory.getItem(i);
                if (!locked.contains(i)) {
                    if (stack.getItem() == blocker) inventory.setItem(i, ItemStack.EMPTY);
                } else if (stack.getItem() != blocker || stack.getCount() != 1) {
                    ItemStack old = stack.copy();
                    inventory.setItem(i, new ItemStack(blocker));
                    if (!old.isEmpty() && old.getItem() != blocker) {
                        inventory.add(old);
                        if (!old.isEmpty()) player.drop(old, false);
                    }
                }
            }
        }
    }

    private Path lockFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("blockspiel-slots.txt");
    }

    // K: starten -> pausieren -> weiter
    private void start(MinecraftServer server) {
        if (running) {
            running = false;
            paused = true;
            say(server, "Game paused");
            return;
        }
        if (!paused) {
            previous = null;
            ticksLeft = interval;
            current = runMode ? null : pick(server);
            if (runMode) nextRunBlock(server);
        }
        running = true;
        paused = false;
        started = true;
        say(server, "Game started");
    }

    // Technische Blöcke, die nicht normal in der Welt vorkommen, plus Endportal und Spawner.
    private static final Set<String> EXCLUDED = Set.of(
            "dragon_egg", "end_portal", "end_portal_frame", "end_gateway", "nether_portal", "spawner",
            "command_block", "chain_command_block", "repeating_command_block",
            "barrier", "light", "structure_block", "structure_void", "jigsaw",
            "test_block", "test_instance_block", "moving_piston", "piston_head",
            "petrified_oak_slab", "frosted_ice");

    // Seltene Blöcke werden zu Gruppen zusammengefasst.
    private static String group(String n) {
        if (n.startsWith("suspicious_")) return "Verdächtiger Sand / Kies";
        if (n.endsWith("diamond_ore")) return "Diamanterz";
        if (n.endsWith("emerald_ore")) return "Smaragderz";
        if (n.endsWith("gold_ore")) return "Golderz";
        if (n.endsWith("lapis_ore")) return "Lapiserz";
        if (n.startsWith("infested_")) return "Befallene Steine";
        if (n.contains("amethyst_bud") || n.equals("budding_amethyst") || n.equals("amethyst_cluster")) return "Amethystknospen";
        if (n.endsWith("_head") && !n.equals("piston_head") || n.endsWith("_skull")) return "Köpfe und Schädel";
        if (n.equals("sculk_sensor") || n.equals("sculk_shrieker") || n.equals("sculk_catalyst")) return "Seltener Sculk";
        if (n.equals("trial_spawner") || n.equals("vault")) return "Prüfungskammer-Blöcke";
        return null;
    }

    private Target pick(MinecraftServer server) {
        Set<Block> near = range > 0 ? nearby(server) : null;
        // Gruppe -> Blockname -> Varianten
        Map<String, Map<String, Set<Block>>> targets = new LinkedHashMap<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            Identifier id = BuiltInRegistries.BLOCK.getKey(block);
            String n = id.getPath();
            if (!id.getNamespace().equals("minecraft") || block.defaultBlockState().isAir()) continue;
            if (EXCLUDED.contains(n) || n.endsWith("_concrete") || n.endsWith("_concrete_powder")) continue;
            if (near != null && !near.contains(block)) continue;
            if (older.stream().anyMatch(t -> t.blocks().contains(block))) continue;
            if (banned.contains(block) || previous != null && previous.blocks().contains(block)) continue;
            String name = block.getName().getString();
            String key = group(n) != null ? group(n) : name;
            // Gleichnamige Varianten (z. B. Wandfackel) zählen als ein Block.
            targets.computeIfAbsent(key, k -> new LinkedHashMap<>())
                    .computeIfAbsent(name, k -> new LinkedHashSet<>()).add(block);
        }
        if (targets.isEmpty()) return null;
        List<Map<String, Set<Block>>> groups = new ArrayList<>(targets.values());
        Map<String, Set<Block>> chosen = groups.get(random.nextInt(groups.size()));
        List<String> options = new ArrayList<>(chosen.keySet());
        String first = options.get(random.nextInt(options.size()));
        Set<Block> blocks = new LinkedHashSet<>(chosen.get(first));
        List<String> names = new ArrayList<>(List.of(first));

        // Häufig: 1 Block. Selten: 2-3. Ultra selten: immer 3.
        int tier = tier(blocks.iterator().next());
        int wanted = tier == 0 ? 1 : tier == 1 ? 2 + random.nextInt(2) : 3;
        List<Block> others = new ArrayList<>();
        for (Block block : BuiltInRegistries.BLOCK) {
            String n = BuiltInRegistries.BLOCK.getKey(block).getPath();
            if (!EXCLUDED.contains(n) && tier(block) == tier && !banned.contains(block)
                    && older.stream().noneMatch(t -> t.blocks().contains(block))) others.add(block);
        }
        Collections.shuffle(others, random);
        for (Block block : others) {
            if (names.size() >= wanted) break;
            String name = block.getName().getString();
            if (names.contains(name)) continue;
            names.add(name);
            blocks.add(block);
        }
        return new Target(String.join(", ", names), blocks);
    }

    // 0 = häufig, 1 = selten, 2 = ultra selten
    private static int tier(Block block) {
        String n = BuiltInRegistries.BLOCK.getKey(block).getPath();
        if (n.matches(".*(emerald|diamond|netherite)_(ore|block)|ancient_debris|(wet_)?sponge|heavy_core|vault"
                + "|trial_spawner|sniffer_egg|beacon|conduit|budding_amethyst|suspicious_.*|.*(_head|_skull)")) return 2;
        // Nur diese sind häufig, alles andere (Blumen, Komposter, Kerzen ...) ist selten.
        if (n.matches("stone|deepslate|tuff|andesite|granite|diorite|grass_block|dirt|sand|sandstone|gravel|clay"
                + "|water|lava|bedrock|snow|ice|short_grass|tall_grass|fern|kelp(_plant)?|(tall_)?seagrass"
                + "|netherrack|basalt|blackstone|end_stone|(deepslate_)?(coal|iron|copper)_ore"
                + "|.*_log|.*_leaves")) return 0;
        return 1;
    }

    // Blöcke im Umkreis der Spieler (nur geladene Chunks).
    private Set<Block> nearby(MinecraftServer server) {
        Set<Block> found = new HashSet<>();
        int chunks = range >> 4;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            ServerLevel level = (ServerLevel) player.level();
            int px = player.blockPosition().getX() >> 4;
            int pz = player.blockPosition().getZ() >> 4;
            for (int dx = -chunks; dx <= chunks; dx++)
                for (int dz = -chunks; dz <= chunks; dz++) {
                    if (dx * dx + dz * dz > chunks * chunks) continue;
                    LevelChunk chunk = level.getChunkSource().getChunkNow(px + dx, pz + dz);
                    if (chunk == null) continue;
                    for (LevelChunkSection section : chunk.getSections())
                        if (!section.hasOnlyAir())
                            section.getStates().getAll(state -> found.add(state.getBlock()));
                }
        }
        return found;
    }

    private void tick(MinecraftServer server) {
        if (!banned.isEmpty()) {
            removeBanned(server);
            removeBannedItems(server);
        }
        if (!locked.isEmpty()) keepLocks(server);
        if (!running || taskOpen) return;   // beim Popup steht das Spiel
        if (runMode) {
            tickRun(server);
            return;
        }
        tickEvent(server);
        if (taskOpen) return;

        if (--ticksLeft <= 0) {
            previous = current != null ? current : lost;
            if (ultra && current != null) older.add(current);
            current = pick(server);
            ticksLeft = interval;
            if (previous != null) {
                say(server, "Der letzte Block war: " + previous.name());
                history.add(previous.name());
                if (history.size() % 2 == 0) popups++;
                write(historyFile(server), history);
            }
        }

        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (ticksLeft % 20 == 0) {
                int s = ticksLeft / 20;
                String text = String.format("%02d:%02d", s / 60, s % 60);
                if (taskLeft > 0) text += " | " + task.text() + ": " + (taskLeft + 19) / 20 + "s";
                player.sendOverlayMessage(Component.literal(text));
            }
            if (player.isSpectator() || !player.isAlive()) continue;
            if (current != null && touches(player, current.blocks())) {
                lose(server, player, current);
                lost = current;
                current = null;
            }
            for (Target target : new ArrayList<>(older)) {
                if (touches(player, target.blocks())) {
                    lose(server, player, target);
                    older.remove(target);
                }
            }
        }
    }

    private boolean touches(ServerPlayer player, Set<Block> blocks) {
        AABB box = player.getBoundingBox().inflate(0.05);
        for (BlockPos pos : BlockPos.betweenClosed(
                Mth.floor(box.minX), Mth.floor(box.minY), Mth.floor(box.minZ),
                Mth.floor(box.maxX), Mth.floor(box.maxY), Mth.floor(box.maxZ))) {
            if (blocks.contains(player.level().getBlockState(pos).getBlock())) return true;
        }
        return false;
    }

    private void lose(MinecraftServer server, ServerPlayer player, Target target) {
        banned.addAll(target.blocks());
        save(server);
        // Mit 50 % Chance kommt auch hier die Auswahl.
        if (!taskOpen && taskLeft <= 0 && random.nextBoolean()) {
            taskOpen = true;
            taskPopups++;
        }
    }

    // Entfernt verbotene Blöcke: pro Tick 4 Chunks um jeden Spieler.
    private void removeBanned(MinecraftServer server) {
        int width = RADIUS * 2 + 1;
        for (int i = 0; i < 4; i++) {
            sweep = (sweep + 1) % (width * width);
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                ServerLevel level = (ServerLevel) player.level();
                int cx = (player.blockPosition().getX() >> 4) + sweep % width - RADIUS;
                int cz = (player.blockPosition().getZ() >> 4) + sweep / width - RADIUS;
                LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
                if (chunk != null) clean(level, chunk, cx, cz);
            }
        }
    }

    private void clean(ServerLevel level, LevelChunk chunk, int cx, int cz) {
        LevelChunkSection[] sections = chunk.getSections();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int i = 0; i < sections.length; i++) {
            LevelChunkSection section = sections[i];
            if (section.hasOnlyAir() || !section.maybeHas(state -> banned.contains(state.getBlock()))) continue;
            int baseY = level.getSectionYFromSectionIndex(i) << 4;
            for (int x = 0; x < 16; x++)
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        if (banned.contains(section.getBlockState(x, y, z).getBlock())) {
                            pos.set((cx << 4) + x, baseY + y, (cz << 4) + z);
                            level.setBlock(pos, Blocks.AIR.defaultBlockState(),
                                    Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
                        }
        }
    }

    private void say(MinecraftServer server, String text) {
        server.getPlayerList().broadcastSystemMessage(Component.literal(text), false);
    }

    // Verbotene Blöcke werden im Weltordner gespeichert.
    private Path file(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("blockspiel.txt");
    }

    private void load(MinecraftServer server) {
        running = false;
        paused = false;
        banned.clear();
        started = false;
        interval = 10 * 60 * 20;
        range = 0;
        ultra = false;
        older.clear();
        taskLeft = 0;
        mobTicks = 0;
        taskOpen = false;
        eventEvery = untilEvent = 7 * 60 * 20;
        history.clear();
        runMode = false;
        runBlock = null;
        locked.clear();
        current = previous = lost = null;
        try {
            diceUsed = Files.exists(diceFile(server));
            if (Files.exists(lockFile(server)))
                for (String slot : Files.readAllLines(lockFile(server))) locked.add(Integer.parseInt(slot));
            if (Files.exists(historyFile(server))) history.addAll(Files.readAllLines(historyFile(server)));
            if (Files.exists(file(server))) {
                for (String id : Files.readAllLines(file(server))) {
                    banned.add(BuiltInRegistries.BLOCK.getValue(Identifier.parse(id)));
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    private Path historyFile(MinecraftServer server) {
        return server.getWorldPath(LevelResource.ROOT).resolve("blockspiel-verlauf.txt");
    }

    private void save(MinecraftServer server) {
        write(file(server), banned.stream()
                .map(b -> BuiltInRegistries.BLOCK.getKey(b).toString()).toList());
    }

    private void write(Path path, List<String> lines) {
        try {
            Files.write(path, lines);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
