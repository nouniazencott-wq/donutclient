package com.example.donutclient.schematic;

import com.example.donutclient.DonutClient;
import com.example.donutclient.schematic.SchematicManager.Material;
import com.example.donutclient.schematic.SchematicManager.Stats;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommands.literal;

/**
 * Client-side /schem command. Runs entirely on your client; nothing is sent
 * to the server.
 *
 *   /schem list                       schematics in .minecraft/schematics
 *   /schem load <file>                load and place at your feet
 *   /schem unload
 *   /schem here                       move it to where you stand
 *   /schem move <dx> <dy> <dz>        nudge it
 *   /schem rotate                     turn 90° clockwise
 *   /schem layer <y> | /schem layer all
 *   /schem materials                  full materials list in chat
 *   /schem info
 */
public final class SchematicCommands {
    private SchematicCommands() {}

    /** Same folder Litematica uses, so existing schematics just work. */
    public static Path folder() {
        return FabricLoader.getInstance().getGameDir().resolve("schematics");
    }

    public static void register(CommandDispatcher<FabricClientCommandSource> d) {
        d.register(literal("schem")
                .then(literal("list").executes(SchematicCommands::list))
                .then(literal("load").then(argument("file", StringArgumentType.greedyString())
                        .suggests((ctx, b) -> {
                            for (String f : files()) if (f.toLowerCase().startsWith(b.getRemainingLowerCase())) b.suggest(f);
                            return b.buildFuture();
                        })
                        .executes(SchematicCommands::load)))
                .then(literal("unload").executes(ctx -> {
                    SchematicManager.get().unload();
                    ok(ctx, "Schematic unloaded.");
                    return 1;
                }))
                .then(literal("here").executes(ctx -> {
                    if (!requireLoaded(ctx)) return 0;
                    SchematicManager.get().setOrigin(ctx.getSource().getPlayer().blockPosition());
                    ok(ctx, "Moved to " + fmt(SchematicManager.get().origin()));
                    return 1;
                }))
                .then(literal("move")
                        .then(argument("dx", IntegerArgumentType.integer())
                        .then(argument("dy", IntegerArgumentType.integer())
                        .then(argument("dz", IntegerArgumentType.integer())
                        .executes(ctx -> {
                            if (!requireLoaded(ctx)) return 0;
                            SchematicManager.get().move(
                                    IntegerArgumentType.getInteger(ctx, "dx"),
                                    IntegerArgumentType.getInteger(ctx, "dy"),
                                    IntegerArgumentType.getInteger(ctx, "dz"));
                            ok(ctx, "Moved to " + fmt(SchematicManager.get().origin()));
                            return 1;
                        })))))
                .then(literal("rotate").executes(ctx -> {
                    if (!requireLoaded(ctx)) return 0;
                    SchematicManager.get().rotateClockwise();
                    ok(ctx, "Rotation: " + SchematicManager.get().rotation().getSerializedName());
                    return 1;
                }))
                .then(literal("layer")
                        .then(literal("all").executes(ctx -> {
                            SchematicManager.get().setLayer(-1);
                            ok(ctx, "Showing all layers.");
                            return 1;
                        }))
                        .then(argument("y", IntegerArgumentType.integer(0)).executes(ctx -> {
                            if (!requireLoaded(ctx)) return 0;
                            int y = IntegerArgumentType.getInteger(ctx, "y");
                            int max = SchematicManager.get().schematic().sizeY - 1;
                            SchematicManager.get().setLayer(Math.min(y, max));
                            ok(ctx, "Showing layer " + Math.min(y, max) + " of " + max + ".");
                            return 1;
                        })))
                .then(literal("materials").executes(SchematicCommands::materials))
                .then(literal("info").executes(SchematicCommands::info)));
    }

    private static int list(CommandContext<FabricClientCommandSource> ctx) {
        List<String> files = files();
        if (files.isEmpty()) {
            ok(ctx, "No schematics found. Put .litematic / .schem / .nbt files in: " + folder());
        } else {
            ok(ctx, "Schematics (" + files.size() + "): " + String.join(", ", files));
        }
        return files.size();
    }

    private static int load(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "file");
        Path file = folder().resolve(name).normalize();
        if (!file.startsWith(folder().normalize()) || !Files.isRegularFile(file)) {
            ctx.getSource().sendError(Component.literal("Not found: " + name + " (see /schem list)"));
            return 0;
        }
        try {
            Schematic s = SchematicLoader.load(file);
            BlockPos at = ctx.getSource().getPlayer().blockPosition();
            SchematicManager.get().load(s, at);
            ok(ctx, "Loaded " + s.name + " (" + s.sizeX + "x" + s.sizeY + "x" + s.sizeZ + ", "
                    + s.solidCount() + " blocks) at " + fmt(at) + ". Use /schem move, /schem rotate to line it up.");
            if (s.unknownBlocks > 0) {
                ctx.getSource().sendError(Component.literal(s.unknownBlocks
                        + " block type(s) aren't in this Minecraft version and were skipped."));
            }
            return 1;
        } catch (IOException | RuntimeException e) {
            DonutClient.LOGGER.error("Failed to load schematic {}", file, e);
            ctx.getSource().sendError(Component.literal("Couldn't load " + name + ": " + e.getMessage()));
            return 0;
        }
    }

    private static int materials(CommandContext<FabricClientCommandSource> ctx) {
        if (!requireLoaded(ctx)) return 0;
        Stats stats = SchematicManager.get().stats();
        if (!stats.ready()) {
            ok(ctx, "Still scanning, try again in a second.");
            return 0;
        }
        if (stats.materials().isEmpty()) {
            ok(ctx, "Nothing left to place!");
            return 1;
        }
        ok(ctx, "Materials still needed (have / need):");
        for (Material m : stats.materials()) {
            ChatFormatting color = m.missing() == 0 ? ChatFormatting.GREEN : ChatFormatting.RED;
            ctx.getSource().sendFeedback(Component.literal("  " + m.name() + ": ")
                    .append(Component.literal(m.have() + " / " + m.needed()).withStyle(color))
                    .append(m.missing() > 0
                            ? Component.literal("  (" + stacks(m.missing()) + " short)").withStyle(ChatFormatting.GRAY)
                            : Component.empty()));
        }
        return 1;
    }

    private static int info(CommandContext<FabricClientCommandSource> ctx) {
        if (!requireLoaded(ctx)) return 0;
        SchematicManager sm = SchematicManager.get();
        Schematic s = sm.schematic();
        Stats st = sm.stats();
        ok(ctx, s.name + ": " + s.sizeX + "x" + s.sizeY + "x" + s.sizeZ + " at " + fmt(sm.origin())
                + ", rotation " + sm.rotation().getSerializedName()
                + (st.ready() ? ", " + st.percent() + "% done, " + st.wrong() + " wrong" : ""));
        return 1;
    }

    // ---- helpers -------------------------------------------------------------------

    private static List<String> files() {
        Path dir = folder();
        if (!Files.isDirectory(dir)) {
            try { Files.createDirectories(dir); } catch (IOException ignored) {}
            return List.of();
        }
        try (Stream<Path> walk = Files.walk(dir, 3)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.endsWith(".litematic") || n.endsWith(".schem") || n.endsWith(".nbt");
                    })
                    .map(p -> dir.relativize(p).toString().replace('\\', '/'))
                    .sorted()
                    .toList();
        } catch (IOException e) {
            return List.of();
        }
    }

    private static boolean requireLoaded(CommandContext<FabricClientCommandSource> ctx) {
        if (SchematicManager.get().isLoaded()) return true;
        ctx.getSource().sendError(Component.literal("No schematic loaded. Use /schem load <file>."));
        return false;
    }

    private static void ok(CommandContext<FabricClientCommandSource> ctx, String msg) {
        ctx.getSource().sendFeedback(Component.literal("[Donut] ").withStyle(ChatFormatting.LIGHT_PURPLE)
                .append(Component.literal(msg).withStyle(ChatFormatting.WHITE)));
    }

    private static String fmt(BlockPos p) {
        return p.getX() + " " + p.getY() + " " + p.getZ();
    }

    private static String stacks(int count) {
        int st = count / 64, rest = count % 64;
        if (st == 0) return String.valueOf(count);
        return st + "x64" + (rest > 0 ? " + " + rest : "");
    }
}
