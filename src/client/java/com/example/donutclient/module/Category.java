package com.example.donutclient.module;

public enum Category {
    HUD("HUD"),
    MOVEMENT("Movement"),
    RENDER("Render"),
    BUILD("Build"),
    MISC("Misc");

    public final String displayName;

    Category(String displayName) {
        this.displayName = displayName;
    }
}
