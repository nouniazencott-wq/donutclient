package com.example.donutclient.util;

import net.minecraft.client.KeyMapping;

public final class Keys {
    private Keys() {}

    /** Sets a key's held state, also when the player uses the "toggle" control mode. */
    public static void press(KeyMapping key, boolean down) {
        if (key.isDown() == down) return;
        key.setDown(down);
        if (key.isDown() != down) key.setDown(true);
    }
}
