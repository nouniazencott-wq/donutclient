package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.PlayerInfo;

/** Your latency to the server, from the tab list. Hidden in singleplayer. */
public class PingModule extends Module {
    public PingModule() {
        super("Ping", "Shows your ping to the server.", Category.HUD, -1);
        setEnabled(true);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        if (mc.player == null || mc.hasSingleplayerServer()) return;
        ClientPacketListener conn = mc.getConnection();
        if (conn == null) return;
        PlayerInfo info = conn.getPlayerInfo(mc.player.getUUID());
        if (info == null) return;

        int ms = info.getLatency();
        int color = ms < 80 ? 0xFF55FF55 : ms < 160 ? 0xFFFFFF55 : 0xFFFF5555;
        ctx.infoLine(ms + " ms", color);
    }
}
