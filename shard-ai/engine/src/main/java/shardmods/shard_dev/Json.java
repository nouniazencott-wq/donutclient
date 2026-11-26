package shardmods.shard_dev;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.Identifier;

/** Forgiving readers for the mod description: a missing or odd value falls back to a default. */
final class Json {
    static String str(JsonObject o, String key, String fallback) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : fallback;
    }

    static double num(JsonObject o, String key, double fallback) {
        JsonElement e = o == null ? null : o.get(key);
        if (e == null || !e.isJsonPrimitive()) return fallback;
        try {
            return e.getAsDouble();
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    static int integer(JsonObject o, String key, int fallback) {
        return (int) Math.round(num(o, key, fallback));
    }

    static boolean bool(JsonObject o, String key, boolean fallback) {
        JsonElement e = o == null ? null : o.get(key);
        if (e == null || !e.isJsonPrimitive()) return fallback;
        return e.getAsJsonPrimitive().isBoolean() ? e.getAsBoolean() : "true".equalsIgnoreCase(e.getAsString());
    }

    static JsonArray arr(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        if (e == null) return new JsonArray();
        if (e.isJsonArray()) return e.getAsJsonArray();
        JsonArray single = new JsonArray();
        single.add(e);
        return single;
    }

    static JsonObject obj(JsonObject o, String key) {
        JsonElement e = o == null ? null : o.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    static boolean has(JsonObject o, String key) {
        return o != null && o.has(key) && !o.get(key).isJsonNull();
    }

    /** "storm_shard" means this mod's storm_shard; "minecraft:stick" is taken as written. */
    static Identifier id(String text) {
        String value = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("#")) value = value.substring(1);
        Identifier parsed = value.contains(":") ? Identifier.tryParse(value) : Identifier.tryBuild(ShardEngine.MOD_ID, value);
        return parsed != null ? parsed : Identifier.fromNamespaceAndPath(ShardEngine.MOD_ID, "invalid");
    }

    /** Like id(), but a bare name that is not one of this mod's things means a vanilla thing. */
    static Identifier ref(String text, java.util.Set<String> own) {
        String value = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
        if (value.startsWith("#")) value = value.substring(1);
        if (value.contains(":")) return id(value);
        Identifier parsed = own.contains(value) ? Identifier.tryBuild(ShardEngine.MOD_ID, value) : Identifier.tryBuild("minecraft", value);
        return parsed != null ? parsed : Identifier.withDefaultNamespace("air");
    }

    private Json() {}
}
