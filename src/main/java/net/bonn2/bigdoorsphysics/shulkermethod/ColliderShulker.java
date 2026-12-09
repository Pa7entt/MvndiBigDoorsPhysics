package net.bonn2.bigdoorsphysics.shulkermethod;

import net.bonn2.bigdoorsphysics.BigDoorsPhysics;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ColliderShulker {

    private final Location spawnLocation;
    private final DoorType doorType;
    private volatile Shulker shulker;
    private volatile ArmorStand armorStand;
    private volatile Vector latestVelocity = new Vector(0, 0, 0);
    private static final Set<UUID> ownedUUIDs = ConcurrentHashMap.newKeySet();

    public ColliderShulker(@NotNull Location spawnLocation, @NotNull DoorType doorType) {
        this.spawnLocation = spawnLocation.clone();
        this.doorType = doorType;
    }

    public Location getSpawnLocation() {
        return spawnLocation;
    }

    public DoorType getDoorType() {
        return doorType;
    }

    public @Nullable Shulker getShulker() {
        return shulker;
    }

    public @NotNull Vector getLatestVelocity() {
        return latestVelocity;
    }

    public List<UUID> getUUIDs() {
        if (armorStand == null || shulker == null) {
            return List.of();
        }
        return List.of(armorStand.getUniqueId(), shulker.getUniqueId());
    }

    public static boolean isOwnedUUID(@NotNull UUID uuid) {
        return ownedUUIDs.contains(uuid);
    }

    public static Set<UUID> getOwnedUUIDs() {
        return ownedUUIDs;
    }

    public void place() {
        World world = spawnLocation.getWorld();
        if (world == null) {
            return;
        }
        double offset = BigDoorsPhysics.VERSION_UTIL.getShulkerOffset();
        Location targetLocation = spawnLocation.clone().subtract(0, offset, 0);
        Location adjustedSpawnLocation = Config.spawnShulkersOnDoor()
                ? targetLocation
                : spawnLocation.clone().add(0, 100000.0 + world.getMaxHeight(), 0);

        ArmorStand spawnedStand = world.spawn(adjustedSpawnLocation, ArmorStand.class, entity -> {
            ownedUUIDs.add(entity.getUniqueId());
            entity.setPersistent(true);
            entity.setCustomName("BigDoorsPhysicsAS");
            entity.setCustomNameVisible(false);
            entity.setGravity(false);
            entity.setBasePlate(false);
            entity.setInvisible(true);
            entity.setInvulnerable(true);
            entity.setAI(false);
            entity.setSilent(true);
            entity.setCanPickupItems(false);
            entity.setSmall(true);
        });
        this.armorStand = spawnedStand;
        ShulkerPacketEditor.trackArmorStand(spawnedStand.getEntityId(), targetLocation, doorType);

        this.shulker = world.spawn(adjustedSpawnLocation, Shulker.class, entity -> {
            ownedUUIDs.add(entity.getUniqueId());
            entity.setPersistent(true);
            entity.setCustomName("BigDoorsPhysicsS");
            entity.setPeek(0);
            entity.setAware(false);
            entity.setCustomNameVisible(false);
            entity.setGravity(false);
            entity.setInvisible(true);
            entity.setInvulnerable(true);
            entity.setAI(false);
            entity.setSilent(true);
            entity.setCanPickupItems(false);
            spawnedStand.addPassenger(entity);
            if (!Config.spawnShulkersOnDoor()) {
                BigDoorsPhysics.VERSION_UTIL.teleportWithPassenger(spawnedStand, entity, targetLocation);
            }
        });
    }

    public CompletableFuture<Boolean> moveCollider(@NotNull Location location, @NotNull Vector velocity) {
        ArmorStand currentStand = this.armorStand;
        Shulker currentShulker = this.shulker;
        if (currentStand == null || currentShulker == null) {
            return CompletableFuture.completedFuture(false);
        }

        this.latestVelocity = velocity.clone();
        double offset = BigDoorsPhysics.VERSION_UTIL.getShulkerOffset();
        Location newLocation = location.clone().subtract(0, offset, 0);
        ShulkerPacketEditor.trackArmorStand(currentStand.getEntityId(), newLocation, doorType);

        CompletableFuture<Boolean> future = new CompletableFuture<>();
        SchedulerUtil.runOnEntity(PLUGIN, currentStand, () -> {
            if (!currentStand.isValid() || !currentShulker.isValid()) {
                future.complete(false);
                return;
            }
            BigDoorsPhysics.VERSION_UTIL.teleportWithPassenger(currentStand, currentShulker, newLocation)
                    .whenComplete((result, err) -> future.complete(err == null && Boolean.TRUE.equals(result)));
        }, () -> future.complete(false));
        return future;
    }

    public void finishAndRemove(@NotNull Set<UUID> adjustedEntities) {
        Shulker currentShulker = this.shulker;
        ArmorStand currentStand = this.armorStand;
        if (currentShulker == null || currentStand == null) {
            return;
        }

        if ((Config.movePlayerWithShulker() || Config.moveEntityWithShulker()) && Config.correctEndingClipping()) {
            SchedulerUtil.runOnEntity(PLUGIN, currentShulker, () -> {
                if (currentShulker.isValid()) {
                    Location shulkerLoc = currentShulker.getLocation();
                    World world = shulkerLoc.getWorld();
                    if (world != null) {
                        BoundingBox shulkerBox = currentShulker.getBoundingBox();
                        BoundingBox shiftedBox = shulkerBox.clone().shift(new Vector(0, 0.1, 0));
                        double centerY = shulkerBox.getCenterY();
                        double topY = shulkerBox.getMaxY();
                        for (Entity entity : world.getNearbyEntities(shulkerLoc, 2, 2, 2)) {
                            if (entity instanceof FallingBlock
                                    || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsS")
                                    || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsAS")) {
                                continue;
                            }
                            boolean isPlayer = entity instanceof Player;
                            if (isPlayer && !Config.movePlayerWithShulker()) {
                                continue;
                            }
                            if (!isPlayer && !Config.moveEntityWithShulker()) {
                                continue;
                            }
                            double entityY = entity.getLocation().getY();
                            if (entity.getBoundingBox().overlaps(shiftedBox)
                                    && entityY > centerY - 0.1
                                    && entityY < topY - 0.02
                                    && adjustedEntities.add(entity.getUniqueId())) {
                                double extra = isPlayer ? Config.playerSunkenIntoShulkerYExtra() : 0.05;
                                double deltaY = (topY - entityY) + extra;
                                SchedulerUtil.runOnEntity(PLUGIN, entity, () -> {
                                    if (entity.isValid()) {
                                        entity.teleportAsync(entity.getLocation().add(0, deltaY, 0));
                                    }
                                });
                            }
                        }
                    }
                }
                remove();
            }, this::remove);
        } else {
            remove();
        }
    }

    public void remove() {
        Shulker currentShulker = this.shulker;
        ArmorStand currentStand = this.armorStand;
        if (currentShulker != null) {
            ownedUUIDs.remove(currentShulker.getUniqueId());
            SchedulerUtil.runOnEntity(PLUGIN, currentShulker, () -> {
                if (currentShulker.isValid()) {
                    currentShulker.remove();
                }
            });
        }
        if (currentStand != null) {
            ShulkerPacketEditor.untrackArmorStand(currentStand.getEntityId());
            ownedUUIDs.remove(currentStand.getUniqueId());
            SchedulerUtil.runOnEntity(PLUGIN, currentStand, () -> {
                if (currentStand.isValid()) {
                    currentStand.remove();
                }
            });
        }
    }

    public void removeImmediate() {
        Shulker currentShulker = this.shulker;
        ArmorStand currentStand = this.armorStand;
        if (currentShulker != null) {
            ownedUUIDs.remove(currentShulker.getUniqueId());
            try {
                currentShulker.remove();
            } catch (Throwable ignored) {
            }
        }
        if (currentStand != null) {
            ShulkerPacketEditor.untrackArmorStand(currentStand.getEntityId());
            ownedUUIDs.remove(currentStand.getUniqueId());
            try {
                currentStand.remove();
            } catch (Throwable ignored) {
            }
        }
    }
}
