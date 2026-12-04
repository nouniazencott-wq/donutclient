package com.example.donutclient.modules;

import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;

/**
 * Keeps the sprint key held for you, like vanilla's "Sprint: Toggle" option.
 * You still only sprint when you walk forward, exactly as if you held Ctrl.
 */
public class ToggleSprintModule extends Module {
    public ToggleSprintModule() {
        super("Toggle Sprint", "Always sprint when moving forward.", Category.MOVEMENT, -1);
    }

    @Override
    public void onTick() {
        if (mc.player != null && mc.gui.screen() == null) {
            mc.options.keySprint.setDown(true);
        }
    }

    @Override
    protected void onDisable() {
        mc.options.keySprint.setDown(false);
    }
}
