package com.example.donutclient.modules;

import com.example.donutclient.hud.HudContext;
import com.example.donutclient.module.Category;
import com.example.donutclient.module.Module;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Clicks per second for left and right mouse. Press edges are detected each
 * frame from the attack/use key state, so it never eats vanilla's clicks.
 */
public class CpsModule extends Module {
    private final Deque<Long> left = new ArrayDeque<>();
    private final Deque<Long> right = new ArrayDeque<>();
    private boolean wasLeft, wasRight;

    public CpsModule() {
        super("CPS", "Shows left/right clicks per second.", Category.HUD, -1);
    }

    @Override
    public void onRenderHud(HudContext ctx) {
        long now = System.currentTimeMillis();
        boolean l = mc.options.keyAttack.isDown();
        boolean r = mc.options.keyUse.isDown();
        if (l && !wasLeft) left.addLast(now);
        if (r && !wasRight) right.addLast(now);
        wasLeft = l;
        wasRight = r;
        while (!left.isEmpty() && now - left.peekFirst() > 1000) left.removeFirst();
        while (!right.isEmpty() && now - right.peekFirst() > 1000) right.removeFirst();

        ctx.infoLine(left.size() + " | " + right.size() + " CPS", 0xFFFFFFFF);
    }
}
