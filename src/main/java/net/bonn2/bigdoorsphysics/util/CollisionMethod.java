package net.bonn2.bigdoorsphysics.util;

import net.bonn2.bigdoorsphysics.versions.VersionUtil;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.jetbrains.annotations.NotNull;

import java.util.Arrays;
import java.util.Locale;

public enum CollisionMethod {
    HAPPY_GHAST, SHULKER, BARRIER, NONE;

    public static CollisionMethod safeValueOf(String string) {
        return safeValueOf(string, getDefaultValue());
    }

    public static CollisionMethod safeValueOf(String string, @NotNull CollisionMethod fallback) {
        if (string == null) {
            return fallback;
        }
        String normalized = string.trim().toUpperCase(Locale.ROOT);
        if ("GHAST".equals(normalized) || "HAPPYGHAST".equals(normalized)) {
            return HAPPY_GHAST;
        }
        if (Arrays.stream(values()).anyMatch(value -> value.name().equals(normalized))) {
            return valueOf(normalized);
        }
        return fallback;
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

    public static CollisionMethod getDefaultValue(@NotNull DoorType doorType) {
        if (VersionUtil.getMajorVersion() <= 19 || VersionUtil.isSpigot()) {
            return BARRIER;
        }
        if (doorType == DoorType.DRAWBRIDGE && VersionUtil.supportsHappyGhast()) {
            return HAPPY_GHAST;
        }
        return SHULKER;
    }
}
