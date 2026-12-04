package com.example.donutclient.modules;

import com.example.donutclient.gui.ClickGuiScreen;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import org.lwjgl.glfw.GLFW;

/** Opens the click menu (Right Shift). Turns itself straight back off. */
public class ClickGuiModule extends Module {
    public ClickGuiModule() {
        super("Click GUI", "Opens this menu.", Category.MISC, GLFW.GLFW_KEY_RIGHT_SHIFT);
    }

    @Override
    protected void onEnable() {
        if (mc.gui.screen() == null) {
            mc.gui.setScreen(new ClickGuiScreen());
        }
        setEnabled(false);
    }
}
