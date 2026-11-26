package shardmods.shard_dev;

import com.mojang.blaze3d.platform.InputConstants;

/** Client-side differences of Minecraft 26.2. See Compat. */
final class ClientCompat {
    /** The input type of an ordinary keyboard key. */
    static final InputConstants.Type KEYBOARD = InputConstants.Type.KEYSYM;

    private ClientCompat() {}
}
