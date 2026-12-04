package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;

/** Real-world time, so you know when to log off. */
public class ClockModule extends Module {
    private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    public ClockModule() {
        super("Clock", "Shows the real-world time.", Category.HUD, -1);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        ctx.infoLine(LocalTime.now().format(FORMAT), 0xFFFFFFFF);
    }
}
