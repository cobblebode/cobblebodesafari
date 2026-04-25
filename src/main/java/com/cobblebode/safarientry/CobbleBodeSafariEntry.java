package com.cobblebode.safarientry;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Collection;
import java.util.List;
import java.util.Random;

public class CobbleBodeSafariEntry implements ModInitializer {
    private static final Identifier TICKET_ID = Identifier.of("cobblesafari", "ticket_dungeon");
    private static final String[] DUNGEONS = new String[] {
            "dungeon_underground",
            "dungeon_distortion"
    };
    private static final int DUNGEON_SECONDS = 1800;
    private static final int DUNGEON_TICKS = DUNGEON_SECONDS * 20;
    private static final Random RANDOM = new Random();

    @Override
    public void onInitialize() {
        registerPortalInterceptors();
        registerCommands();
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) -> register(dispatcher));
    }

    private static void register(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(
                CommandManager.literal("cobblebode")
                        .requires(source -> source.hasPermissionLevel(2))
                        .then(CommandManager.literal("dungeon")
                                .then(CommandManager.literal("enter")
                                        .then(CommandManager.argument("player", EntityArgumentType.players())
                                                .executes(ctx -> {
                                                    Collection<ServerPlayerEntity> players = EntityArgumentType.getPlayers(ctx, "player");
                                                    int success = 0;
                                                    for (ServerPlayerEntity player : players) {
                                                        if (enterByCommand(ctx.getSource(), player)) {
                                                            success++;
                                                        }
                                                    }
                                                    return success;
                                                })
                                        )
                                )
                                .then(CommandManager.literal("test_ticket")
                                        .then(CommandManager.argument("player", EntityArgumentType.player())
                                                .executes(ctx -> {
                                                    ServerPlayerEntity player = EntityArgumentType.getPlayer(ctx, "player");
                                                    boolean has = hasItem(player, TICKET_ID);
                                                    ctx.getSource().sendFeedback(() -> Text.literal("Ticket Dungeon de " + player.getName().getString() + ": " + (has ? "SIM" : "NÃO")), false);
                                                    return has ? 1 : 0;
                                                })
                                        )
                                )
                        )
        );
    }

    /**
     * Command mode:
     * - consumes ticket
     * - sets timer
     * - calls CobbleSafari's native force portal spawn command
     *
     * Note: CobbleSafari itself may require this portal spawn to happen in the overworld.
     * If so, use the portal interceptor mode below for physical portals, or put the NPC in the overworld.
     */
    private static boolean enterByCommand(ServerCommandSource source, ServerPlayerEntity player) {
        if (!consumeItem(player, TICKET_ID, 1)) {
            player.sendMessage(Text.literal("§cVocê precisa de um Ticket Dungeon para entrar na Mina Safari."), false);
            return false;
        }

        String dungeonId = randomDungeonId();
        setDungeonTimer(player, dungeonId, DUNGEON_TICKS);

        // Use the native CobbleSafari command in the player's context.
        // Syntax from CobbleSafari command tree:
        // /cobblesafari dungeon spawn force <dungeon_id>
        String command = "cobblesafari dungeon spawn force " + dungeonId;

        try {
            ServerCommandSource playerSource = player.getCommandSource().withSilent();
            player.getServer().getCommandManager().executeWithPrefix(playerSource, command);
            player.sendMessage(Text.literal("§aTicket consumido! Sua Mina Safari foi aberta por 30 minutos."), false);
            return true;
        } catch (Throwable t) {
            // Refund ticket if command bridge fails.
            giveItem(player, TICKET_ID, 1);
            player.sendMessage(Text.literal("§cNão foi possível abrir a Mina Safari. O ticket foi devolvido."), false);
            return false;
        }
    }

    /**
     * Portal mode:
     * Intercepts CobbleSafari dungeon portals.
     *
     * If the player has no ticket, blocks the portal.
     * If the player has ticket, consumes it, sets timer to 30 minutes and marks entry fee paid,
     * then returns false so CobbleSafari continues with its normal teleport/generation flow.
     */
    private static void registerPortalInterceptors() {
        try {
            Class<?> apiClass = Class.forName("maxigregrze.cobblesafari.api.DungeonRegistrationAPI");
            Class<?> interceptorClass = Class.forName("maxigregrze.cobblesafari.api.PortalInterceptor");
            Method registerPortalInterceptor = apiClass.getMethod("registerPortalInterceptor", String.class, interceptorClass);

            Object proxy = Proxy.newProxyInstance(
                    CobbleBodeSafariEntry.class.getClassLoader(),
                    new Class<?>[] { interceptorClass },
                    (proxyObject, method, args) -> {
                        if (!"handlePortalInteraction".equals(method.getName())) {
                            return false;
                        }

                        ServerPlayerEntity player = (ServerPlayerEntity) args[0];
                        Object config = args[2];

                        String dimensionId = getDimensionIdFromConfig(config);
                        if (dimensionId == null || dimensionId.isBlank()) {
                            dimensionId = "cobblesafari:dungeon_underground";
                        }

                        if (!consumeItem(player, TICKET_ID, 1)) {
                            player.sendMessage(Text.literal("§cVocê precisa de um Ticket Dungeon para entrar na Mina Safari."), false);
                            return true; // handled: block CobbleSafari default flow
                        }

                        setDungeonTimer(player, dimensionId, DUNGEON_TICKS);
                        markEntryFeePaid(player, dimensionId);

                        player.sendMessage(Text.literal("§aTicket consumido! Você tem 30 minutos na Mina Safari."), false);
                        return false; // allow CobbleSafari to continue normal dungeon teleport flow
                    }
            );

            // Register for both current dungeon ids.
            registerPortalInterceptor.invoke(null, "dungeon_underground", proxy);
            registerPortalInterceptor.invoke(null, "dungeon_distortion", proxy);
        } catch (ClassNotFoundException e) {
            System.out.println("[CobbleBode Safari Entry] CobbleSafari API not found. Portal interceptor disabled.");
        } catch (Throwable t) {
            System.out.println("[CobbleBode Safari Entry] Failed to register portal interceptors: " + t.getMessage());
        }
    }

    private static String getDimensionIdFromConfig(Object config) {
        try {
            Method getDimensionId = config.getClass().getMethod("getDimensionId");
            Object result = getDimensionId.invoke(config);
            return result == null ? null : result.toString();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String randomDungeonId() {
        return DUNGEONS[RANDOM.nextInt(DUNGEONS.length)];
    }

    private static void setDungeonTimer(ServerPlayerEntity player, String dimensionIdOrDungeonId, int ticks) {
        String dimensionId = normalizeDimensionId(dimensionIdOrDungeonId);

        // First try direct CobbleSafari TimerManager API by reflection.
        try {
            Class<?> timerManager = Class.forName("maxigregrze.cobblesafari.manager.TimerManager");
            Method getOrCreateData = timerManager.getMethod("getOrCreateData", ServerPlayerEntity.class, String.class);
            Object data = getOrCreateData.invoke(null, player, dimensionId);

            data.getClass().getMethod("setRemainingTicks", int.class).invoke(data, ticks);
            data.getClass().getMethod("setActive", boolean.class).invoke(data, true);
            try {
                data.getClass().getMethod("setNeedsEvacuation", boolean.class).invoke(data, false);
            } catch (NoSuchMethodException ignored) {}

            try {
                timerManager.getMethod("savePlayerData", ServerPlayerEntity.class, data.getClass()).invoke(null, player, data);
            } catch (Throwable ignored) {}

            try {
                timerManager.getMethod("syncToClient", ServerPlayerEntity.class, data.getClass()).invoke(null, player, data);
            } catch (Throwable ignored) {}
            return;
        } catch (Throwable ignored) {
            // Fallback to CobbleSafari command if reflection path changes.
        }

        try {
            String command = "cobblesafari dimension set " + player.getGameProfile().getName() + " " + DUNGEON_SECONDS + " " + dimensionId;
            ServerCommandSource serverSource = player.getServer().getCommandSource().withLevel(4).withSilent();
            player.getServer().getCommandManager().executeWithPrefix(serverSource, command);
        } catch (Throwable ignored) {}
    }

    private static void markEntryFeePaid(ServerPlayerEntity player, String dimensionIdOrDungeonId) {
        String dimensionId = normalizeDimensionId(dimensionIdOrDungeonId);
        try {
            Class<?> timerManager = Class.forName("maxigregrze.cobblesafari.manager.TimerManager");
            Method getOrCreateData = timerManager.getMethod("getOrCreateData", ServerPlayerEntity.class, String.class);
            Object data = getOrCreateData.invoke(null, player, dimensionId);
            data.getClass().getMethod("markEntryFeePaidToday").invoke(data);
        } catch (Throwable ignored) {}
    }

    private static String normalizeDimensionId(String id) {
        if (id == null || id.isBlank()) {
            return "cobblesafari:dungeon_underground";
        }
        if (id.startsWith("cobblesafari:")) {
            return id;
        }
        if ("dungeon_underground".equals(id)) {
            return "cobblesafari:dungeon_underground";
        }
        if ("dungeon_distortion".equals(id)) {
            return "cobblesafari:dungeon_distortion";
        }
        return id;
    }

    private static boolean hasItem(ServerPlayerEntity player, Identifier itemId) {
        Item target = Registries.ITEM.get(itemId);
        for (ItemStack stack : player.getInventory().main) {
            if (!stack.isEmpty() && stack.isOf(target)) return true;
        }
        for (ItemStack stack : player.getInventory().armor) {
            if (!stack.isEmpty() && stack.isOf(target)) return true;
        }
        for (ItemStack stack : player.getInventory().offHand) {
            if (!stack.isEmpty() && stack.isOf(target)) return true;
        }
        return false;
    }

    private static boolean consumeItem(ServerPlayerEntity player, Identifier itemId, int amount) {
        Item target = Registries.ITEM.get(itemId);
        int remaining = amount;

        List<ItemStack> all = player.getInventory().main;
        for (ItemStack stack : all) {
            if (remaining <= 0) break;
            if (!stack.isEmpty() && stack.isOf(target)) {
                int remove = Math.min(remaining, stack.getCount());
                stack.decrement(remove);
                remaining -= remove;
            }
        }

        if (remaining > 0) {
            for (ItemStack stack : player.getInventory().offHand) {
                if (remaining <= 0) break;
                if (!stack.isEmpty() && stack.isOf(target)) {
                    int remove = Math.min(remaining, stack.getCount());
                    stack.decrement(remove);
                    remaining -= remove;
                }
            }
        }

        if (remaining == 0) {
            player.getInventory().markDirty();
            return true;
        }

        // Not enough items: refund anything partially consumed.
        int consumed = amount - remaining;
        if (consumed > 0) {
            giveItem(player, itemId, consumed);
        }
        return false;
    }

    private static void giveItem(ServerPlayerEntity player, Identifier itemId, int amount) {
        Item item = Registries.ITEM.get(itemId);
        ItemStack stack = new ItemStack(item, amount);
        boolean inserted = player.getInventory().insertStack(stack);
        if (!inserted) {
            player.dropItem(stack, false);
        }
    }
}
