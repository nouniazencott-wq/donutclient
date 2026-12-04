package com.example.donutclient.modules;

import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;
import org.lwjgl.glfw.GLFW;

/** See in the dark. The actual work is in LightmapMixin. */
public class FullbrightModule extends Module {
    public FullbrightModule() {
        super("Fullbright", "Makes everything fully lit (visual only).", Category.RENDER, GLFW.GLFW_KEY_G);
    }
}
