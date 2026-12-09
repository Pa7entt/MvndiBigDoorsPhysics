package net.bonn2.bigdoorsphysics.ghastmethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HappyGhast;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ColliderGhast {

    public static final String CUSTOM_NAME = "BigDoorsPhysicsG";
    private static final Set<UUID> OWNED_UUIDS = ConcurrentHashMap.newKeySet();

    private final Location spawnLocation;
    private final double scale;
    private final Entity anchorBlock;
    private final Vector anchorOffset;

    private volatile HappyGhast ghast;
    private volatile ScheduledTask tickTask;
    private volatile boolean stopped = false;

    public ColliderGhast(
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @NotNull Vector anchorOffset
    ) {
        this.spawnLocation = spawnLocation.clone();
        this.scale = scale;
        this.anchorBlock = anchorBlock;
        this.anchorOffset = anchorOffset.clone();
    }

    public @NotNull Location getSpawnLocation() {
        return spawnLocation;
    }

    public @Nullable HappyGhast getGhast() {
        return ghast;
    }

    public static boolean isOwnedUUID(@NotNull UUID uuid) {
        return OWNED_UUIDS.contains(uuid);
    }

    public static void trackOwnedUUID(@NotNull UUID uuid) {
        OWNED_UUIDS.add(uuid);
    }

    public static void untrackOwnedUUID(@NotNull UUID uuid) {
        OWNED_UUIDS.remove(uuid);
    }

    public static void configurePlatformGhast(@NotNull HappyGhast entity, double scale) {
        OWNED_UUIDS.add(entity.getUniqueId());
        entity.setAdult();
        entity.setAgeLock(true);
        entity.setBreed(false);
        entity.setCustomName(CUSTOM_NAME);
        entity.setCustomNameVisible(false);
        entity.setInvisible(true);
        entity.setSilent(true);
        entity.setAI(false);
        entity.setAware(false);
        entity.setGravity(false);
        entity.setInvulnerable(true);
        entity.setCanPickupItems(false);
        entity.setRemoveWhenFarAway(false);
        entity.setPersistent(false);

        AttributeInstance scaleAttr = entity.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(scale);
        }
    }

    public void spawnAndStart() {
        if (stopped) {
            return;
        }
        World world = spawnLocation.getWorld();
        if (world == null) {
            return;
        }

        HappyGhast spawned = world.spawn(spawnLocation, HappyGhast.class, entity -> configurePlatformGhast(entity, scale));
        if (stopped) {
            OWNED_UUIDS.remove(spawned.getUniqueId());
            spawned.remove();
            return;
        }
        this.ghast = spawned;
        this.tickTask = spawned.getScheduler().runAtFixedRate(
                PLUGIN,
                task -> tick(spawned, task),
                this::cleanupAfterRetired,
                1L,
                1L
        );
    }

    private void tick(@NotNull HappyGhast currentGhast, @NotNull ScheduledTask task) {
        if (stopped || !currentGhast.isValid()) {
            task.cancel();
            cleanupAfterRetired();
            return;
        }

        if (Bukkit.isOwnedByCurrentRegion(anchorBlock)) {
            if (!anchorBlock.isValid()) {
                return;
            }
            Location nextLoc = anchorBlock.getLocation().add(anchorOffset);
            nextLoc.setYaw(0.0f);
            nextLoc.setPitch(0.0f);
            currentGhast.teleportAsync(nextLoc);
        } else {
            anchorBlock.getScheduler().run(PLUGIN, anchorTask -> {
                if (stopped || !anchorBlock.isValid()) {
                    return;
                }
                Location nextLoc = anchorBlock.getLocation().add(anchorOffset);
                nextLoc.setYaw(0.0f);
                nextLoc.setPitch(0.0f);
                currentGhast.getScheduler().run(PLUGIN, ghastTask -> {
                    if (!stopped && currentGhast.isValid()) {
                        currentGhast.teleportAsync(nextLoc);
                    }
                }, null);
            }, null);
        }
    }

    private void cleanupAfterRetired() {
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
        }
    }

    public void remove() {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
            current.getScheduler().run(PLUGIN, scheduledTask -> {
                if (current.isValid()) {
                    current.remove();
                }
            }, null);
        }
    }

    public void removeImmediate() {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
            try {
                if (current.isValid()) {
                    current.remove();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
