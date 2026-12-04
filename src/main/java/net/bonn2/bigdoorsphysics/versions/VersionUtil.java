package net.bonn2.bigdoorsphysics.versions;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.concurrent.CompletableFuture;

public interface VersionUtil {

    /**
     * Test if a VersionUtil will work in the loaded environment.
     *
     * @return True if all checks pass, False if they fail.
     */
    boolean test();

    /**
     * Teleports an entity that has another entity riding it using async region-safe teleportation.
     *
     * @param entity    The entity at the bottom of the stack.
     * @param passenger The entity on top of the stack.
     * @param location  The location to teleport the bottom entity.
     * @return Future completing with whether the teleport succeeded.
     */
    CompletableFuture<Boolean> teleportWithPassenger(Entity entity, Entity passenger, Location location);

    void setEntityInvisible(LivingEntity entity);

    /**
     * Gets the version appropriate vertical offset to teleport shulkers riding armor stands.
     *
     * @return A positive double representing the offset.
     */
    double getShulkerOffset();

    static int getMajorVersion() {
        String mcVersion = Bukkit.getMinecraftVersion();
        String[] parts = mcVersion.split("\\.");
        if (parts.length >= 2) {
            try {
                return Integer.parseInt(parts[1].split("-")[0]);
            } catch (NumberFormatException ignored) {
            }
        }
        return 21;
    }

    static boolean isSpigot() {
        return Bukkit.getVersion().toLowerCase().contains("spigot");
    }
}
