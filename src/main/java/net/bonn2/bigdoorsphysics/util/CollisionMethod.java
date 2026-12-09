package net.bonn2.bigdoorsphysics.util;

import net.bonn2.bigdoorsphysics.versions.VersionUtil;

import java.util.Arrays;
import java.util.Locale;

public enum CollisionMethod {
    HAPPY_GHAST, SHULKER, BARRIER, NONE;

    public static CollisionMethod safeValueOf(String string) {
        if (string == null) {
            return getDefaultValue();
        }
        String normalized = string.trim().toUpperCase(Locale.ROOT);
        if ("GHAST".equals(normalized) || "HAPPYGHAST".equals(normalized)) {
            return HAPPY_GHAST;
        }
        if (Arrays.stream(values()).anyMatch(value -> value.name().equals(normalized))) {
            return valueOf(normalized);
        }
        return getDefaultValue();
    }

    public static CollisionMethod getDefaultValue() {
        if (VersionUtil.getMajorVersion() <= 19 || VersionUtil.isSpigot()) {
            return BARRIER;
        }
        if (VersionUtil.supportsHappyGhast()) {
            return HAPPY_GHAST;
        }
        return SHULKER;
    }
}
