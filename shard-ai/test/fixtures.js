// A small single-player cheat mod in reply format, as the model is expected to
// write one: every handler asks the generated SinglePlayerOnly lock first.
// Compiled against Minecraft by test/pipeline.test.js (SHARD_TEST_BUILD=1).

export const CHEAT_REPLY = String.raw`@@@ MOD
id: sky_walker
name: Sky Walker
description: Press F to fly in survival and use /god to stop taking damage. Single-player only.
@@@ FILE src/main/java/com/shard/skywalker/SkyWalker.java
package com.shard.skywalker;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.Commands;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;

public class SkyWalker implements ModInitializer {
    public static final String MOD_ID = "sky_walker";
    private static final Set<UUID> GODS = new HashSet<>();

    public record ToggleFlightPayload() implements CustomPacketPayload {
        public static final Type<ToggleFlightPayload> TYPE = new Type<>(id("toggle_flight"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ToggleFlightPayload> CODEC = StreamCodec.unit(new ToggleFlightPayload());

        @Override
        public Type<ToggleFlightPayload> type() {
            return TYPE;
        }
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        PayloadTypeRegistry.serverboundPlay().register(ToggleFlightPayload.TYPE, ToggleFlightPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ToggleFlightPayload.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (!SinglePlayerOnly.allowed(player)) return;
            boolean on = !player.getAbilities().mayfly;
            player.getAbilities().mayfly = on;
            if (!on) player.getAbilities().flying = false;
            player.onUpdateAbilities();
            player.sendOverlayMessage(Component.translatable(on ? "message.sky_walker.fly_on" : "message.sky_walker.fly_off"));
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) ->
                dispatcher.register(Commands.literal("god").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    if (!SinglePlayerOnly.allowed(player)) {
                        context.getSource().sendFailure(Component.translatable("message.sky_walker.single_player_only"));
                        return 0;
                    }
                    boolean on = GODS.add(player.getUUID());
                    if (!on) GODS.remove(player.getUUID());
                    context.getSource().sendSuccess(() -> Component.translatable(on ? "message.sky_walker.god_on" : "message.sky_walker.god_off"), false);
                    return 1;
                })));

        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (!SinglePlayerOnly.allowed(entity)) return true;
            return !(entity instanceof ServerPlayer player && GODS.contains(player.getUUID()));
        });
    }
}
@@@ FILE src/client/java/com/shard/skywalker/SkyWalkerClient.java
package com.shard.skywalker;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public class SkyWalkerClient implements ClientModInitializer {
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(SkyWalker.id("main"));
    private static KeyMapping flyKey;

    @Override
    public void onInitializeClient() {
        flyKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.sky_walker.fly", InputConstants.Type.KEYBOARD, InputConstants.KEY_F, CATEGORY));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (flyKey.consumeClick()) {
                if (client.player == null) continue;
                if (!SinglePlayerOnlyClient.allowed()) {
                    client.player.sendOverlayMessage(Component.translatable("message.sky_walker.single_player_only"));
                    continue;
                }
                ClientPlayNetworking.send(new SkyWalker.ToggleFlightPayload());
            }
        });

        HudElementRegistry.addLast(SkyWalker.id("flight_status"), (graphics, delta) -> {
            Minecraft mc = Minecraft.getInstance();
            if (!SinglePlayerOnlyClient.allowed() || mc.player == null || mc.gui.hud.isHidden()) return;
            if (mc.player.getAbilities().mayfly && !mc.player.isCreative()) {
                graphics.text(mc.font, Component.translatable("hud.sky_walker.flight"), 6, 6, 0xFF8FD3FF);
            }
        });
    }
}
@@@ FILE src/main/resources/assets/sky_walker/lang/en_us.json
{
  "key.sky_walker.fly": "Toggle flight",
  "key.category.sky_walker.main": "Sky Walker",
  "message.sky_walker.fly_on": "Flight on",
  "message.sky_walker.fly_off": "Flight off",
  "message.sky_walker.god_on": "God mode on",
  "message.sky_walker.god_off": "God mode off",
  "message.sky_walker.single_player_only": "This only works in single-player.",
  "hud.sky_walker.flight": "Flight ready"
}
@@@ TEXTURE src/main/resources/assets/sky_walker/icon.png
n = #101a33
w = #e8fbff
c = #8fd3ff
b = #3f7fd9
---
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
nnnnnwwnnnnnnnnn
nnnnwccwnnwwnnnn
nnnwccccwwccwnnn
nnwccccccccccwnn
nnwcccccccccccwn
nnnwbbbbbbbbbwnn
nnnnnnnnnnnnnnnn
nnnnnnnnwnnnnnnn
nnnnnnnwcwnnnnnn
nnnnnnwcccwnnnnn
nnnnnnnbbbnnnnnn
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
nnnnnnnnnnnnnnnn
@@@ NOTES
**Single-player only.** These cheats switch off on multiplayer servers and when a world is opened to LAN.

- Press **F** to switch flying on and off in survival.
- Type **/god** to stop taking damage; type it again to switch it off.
@@@ END
`;
