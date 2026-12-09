package net.bonn2.bigdoorsphysics.shulkermethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.BigDoors;
import nl.pim16aap2.bigDoors.events.DoorEventToggleEnd;
import nl.pim16aap2.bigDoors.events.DoorEventToggleStart;
import nl.pim16aap2.bigDoors.moveBlocks.BlockMover;
import nl.pim16aap2.bigDoors.reflection.BukkitReflectionUtil;
import nl.pim16aap2.bigDoors.util.DoorType;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ShulkerListener implements Listener {

    private final Map<Long, BlockMover> BLOCK_MOVERS = new ConcurrentHashMap<>();
    private final Map<Long, List<ColliderShulker>> COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> DOOR_TASKS = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> DOOR_TICKS = new ConcurrentHashMap<>();
    private final Map<Long, Map<UUID, Long>> ENTITY_HANDLED_TICK = new ConcurrentHashMap<>();
    private final Set<UUID> ENTITY_UUIDS = ConcurrentHashMap.newKeySet();

    private static final class ContactSummary {
        final Entity entity;
        boolean hasTopSupport = false;
        double maxTopSurfaceY = -Double.MAX_VALUE;
        Vector topSupportVelocity = new Vector(0, 0, 0);

        boolean hasCoreEmbed = false;
        double maxEmbedTopY = -Double.MAX_VALUE;
        Vector embedVelocity = new Vector(0, 0, 0);

        double highestOverlapMaxY = -Double.MAX_VALUE;

        ContactSummary(Entity entity) {
            this.entity = entity;
        }
    }

    public Map<Long, List<ColliderShulker>> getColliders() {
        return COLLIDERS;
    }

    @EventHandler
    public void onBigDoorsToggleStart(@NotNull DoorEventToggleStart startEvent) {
        if (!Config.getCollisionMethod().getOrDefault(startEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (startEvent.instantOpen()) {
            return;
        }
        long doorUid = startEvent.getDoor().getDoorUID();
        BlockMover mover = BigDoors.get().getCommander().getBlockMover(doorUid);
        if (mover == null) {
            return;
        }
        BLOCK_MOVERS.put(doorUid, mover);
        DOOR_TICKS.put(doorUid, new AtomicLong(0));
        ENTITY_HANDLED_TICK.put(doorUid, new ConcurrentHashMap<>());
        ScheduledTask existing = DOOR_TASKS.remove(doorUid);
        if (existing != null) {
            existing.cancel();
        }
        ScheduledTask task = SchedulerUtil.runRegionAtFixedRate(
                PLUGIN,
                startEvent.getDoor().getMinimum(),
                scheduledTask -> updateDoor(doorUid, scheduledTask),
                1L,
                1L
        );
        DOOR_TASKS.put(doorUid, task);
    }

    @EventHandler
    public void onBigDoorsToggleEnd(@NotNull DoorEventToggleEnd endEvent) {
        if (!Config.getCollisionMethod().getOrDefault(endEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (endEvent.instantOpen()) {
            return;
        }
        long doorUid = endEvent.getDoor().getDoorUID();
        ScheduledTask task = DOOR_TASKS.remove(doorUid);
        if (task != null) {
            task.cancel();
        }
        BLOCK_MOVERS.remove(doorUid);
        DOOR_TICKS.remove(doorUid);
        ENTITY_HANDLED_TICK.remove(doorUid);

        List<ColliderShulker> blocks = COLLIDERS.remove(doorUid);
        if (blocks != null) {
            Set<UUID> adjustedEntities = ConcurrentHashMap.newKeySet();
            for (ColliderShulker block : blocks) {
                ENTITY_UUIDS.removeAll(block.getUUIDs());
                block.finishAndRemove(adjustedEntities);
            }
        }
    }

    private void updateDoor(long id, @NotNull ScheduledTask task) {
        BlockMover mover = BLOCK_MOVERS.get(id);
        if (mover == null) {
            task.cancel();
            return;
        }
        DoorType doorType = mover.getDoor().getType();
        if (!Config.getCollisionMethod().getOrDefault(doorType, CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        List<ColliderShulker> existingShulkers = COLLIDERS.get(id);
        if (existingShulkers != null) {
            int count = Math.min(existingShulkers.size(), doorBlocks.size());
            List<CompletableFuture<Boolean>> moveFutures = new ArrayList<>(count);
            for (int i = 0; i < count; i++) {
                MyBlockData doorBlock = doorBlocks.get(i);
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                moveFutures.add(existingShulkers.get(i).moveCollider(
                        doorBlock.getFBlock().getLocation(),
                        doorBlock.getFBlock().getVelocity()
                ));
            }

            if (!Config.movePlayerWithShulker() && !Config.moveEntityWithShulker()) {
                return;
            }

            AtomicLong tickCounter = DOOR_TICKS.get(id);
            long tickId = tickCounter != null ? tickCounter.incrementAndGet() : 0L;
            CompletableFuture.allOf(moveFutures.toArray(new CompletableFuture[0]))
                    .thenRun(() -> resolveDoorContacts(id, existingShulkers, tickId));
        } else {
            List<ColliderShulker> shulkers = new ArrayList<>(doorBlocks.size());
            for (MyBlockData doorBlock : doorBlocks) {
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                ColliderShulker collider = new ColliderShulker(doorBlock.getFBlock().getLocation(), doorType);
                shulkers.add(collider);
            }
            COLLIDERS.put(id, shulkers);
            for (ColliderShulker collider : shulkers) {
                SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), () -> {
                    collider.place();
                    ENTITY_UUIDS.addAll(collider.getUUIDs());
                });
            }
        }
    }

    private void resolveDoorContacts(long doorId, @NotNull List<ColliderShulker> colliders, long tickId) {
        Map<UUID, ContactSummary> localContacts = new HashMap<>();

        for (ColliderShulker collider : colliders) {
            Shulker shulker = collider.getShulker();
            if (shulker == null) {
                continue;
            }
            if (Bukkit.isOwnedByCurrentRegion(shulker)) {
                collectColliderContacts(collider, shulker, localContacts);
            } else {
                SchedulerUtil.runOnEntity(PLUGIN, shulker, () -> {
                    Map<UUID, ContactSummary> remoteContacts = new HashMap<>();
                    collectColliderContacts(collider, shulker, remoteContacts);
                    applyContactsForTick(doorId, tickId, remoteContacts);
                });
            }
        }

        if (!localContacts.isEmpty()) {
            applyContactsForTick(doorId, tickId, localContacts);
        }
    }

    private void collectColliderContacts(
            @NotNull ColliderShulker collider,
            @NotNull Shulker shulker,
            @NotNull Map<UUID, ContactSummary> contacts
    ) {
        if (!shulker.isValid()) {
            return;
        }
        Location shulkerLoc = shulker.getLocation();
        World world = shulkerLoc.getWorld();
        if (world == null) {
            return;
        }

        BoundingBox shulkerBox = shulker.getBoundingBox();
        BoundingBox topProbeBox = shulkerBox.clone().expand(0.02, 0.06, 0.02);
        BoundingBox coreBox = shulkerBox.clone().expand(-0.05, -0.02, -0.05);
        double shulkerMaxY = shulkerBox.getMaxY();
        Vector colliderVel = collider.getLatestVelocity();

        for (Entity entity : world.getNearbyEntities(shulkerLoc, 2.5, 2.5, 2.5)) {
            if (entity instanceof FallingBlock
                    || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsS")
                    || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsAS")) {
                continue;
            }
            if (entity instanceof Player) {
                if (!Config.movePlayerWithShulker()) {
                    continue;
                }
            } else if (!Config.moveEntityWithShulker()) {
                continue;
            }

            BoundingBox entityBox = entity.getBoundingBox();
            if (!entityBox.overlaps(topProbeBox)) {
                continue;
            }

            double entityY = entity.getLocation().getY();
            ContactSummary summary = contacts.computeIfAbsent(entity.getUniqueId(), uuid -> new ContactSummary(entity));
            if (shulkerMaxY > summary.highestOverlapMaxY) {
                summary.highestOverlapMaxY = shulkerMaxY;
            }

            if (entityY >= shulkerMaxY - 0.20) {
                summary.hasTopSupport = true;
                if (shulkerMaxY >= summary.maxTopSurfaceY) {
                    summary.maxTopSurfaceY = shulkerMaxY;
                    summary.topSupportVelocity = colliderVel;
                }
            } else if (entityBox.overlaps(coreBox)) {
                summary.hasCoreEmbed = true;
                if (shulkerMaxY >= summary.maxEmbedTopY) {
                    summary.maxEmbedTopY = shulkerMaxY;
                    summary.embedVelocity = colliderVel;
                }
            }
        }
    }

    private void applyContactsForTick(long doorId, long tickId, @NotNull Map<UUID, ContactSummary> contacts) {
        Map<UUID, Long> handledMap = ENTITY_HANDLED_TICK.get(doorId);
        if (handledMap == null) {
            return;
        }

        for (ContactSummary contact : contacts.values()) {
            UUID entityId = contact.entity.getUniqueId();
            Long previousTick = handledMap.put(entityId, tickId);
            if (previousTick != null && previousTick >= tickId) {
                continue;
            }

            Entity entity = contact.entity;
            SchedulerUtil.runOnEntity(PLUGIN, entity, () -> resolveEntityContact(entity, contact));
        }
    }

    private void resolveEntityContact(@NotNull Entity entity, @NotNull ContactSummary contact) {
        if (!entity.isValid()) {
            return;
        }
        if (entity instanceof Player player) {
            try {
                BukkitReflectionUtil.resetFlyingCounters(player);
            } catch (Throwable ignored) {
            }
        }

        Vector currentVel = entity.getVelocity();
        double entityY = entity.getLocation().getY();

        // Active Jump Guard: never fight a player or entity jumping off the moving structure
        if (currentVel.getY() > 0.10 && entityY >= contact.highestOverlapMaxY - 0.35) {
            return;
        }

        if (contact.hasTopSupport) {
            double carryX = clamp(contact.topSupportVelocity.getX(), -0.35, 0.35);
            double carryZ = clamp(contact.topSupportVelocity.getZ(), -0.35, 0.35);
            double newY = currentVel.getY();

            if (currentVel.getY() <= 0.08
                    && contact.topSupportVelocity.getY() > 0.015
                    && entityY < contact.maxTopSurfaceY + 0.02) {
                newY = Math.max(currentVel.getY(), Math.min(contact.topSupportVelocity.getY() * 1.05, 0.32));
            }

            double horizSpeedSq = currentVel.getX() * currentVel.getX() + currentVel.getZ() * currentVel.getZ();
            double newX;
            double newZ;
            if (horizSpeedSq < 0.0025) {
                newX = carryX;
                newZ = carryZ;
            } else {
                newX = blendHorizontalWalk(currentVel.getX(), carryX);
                newZ = blendHorizontalWalk(currentVel.getZ(), carryZ);
            }

            if (Math.abs(newX - currentVel.getX()) > 0.002
                    || Math.abs(newY - currentVel.getY()) > 0.002
                    || Math.abs(newZ - currentVel.getZ()) > 0.002) {
                entity.setVelocity(new Vector(newX, newY, newZ));
            }
            return;
        }

        if (contact.hasCoreEmbed) {
            double embedDepth = contact.maxEmbedTopY - entityY;
            if (embedDepth > 0.35) {
                double lift = Math.min(embedDepth + 0.03, 0.65);
                entity.teleportAsync(entity.getLocation().add(0, lift, 0));
            } else if (embedDepth > 0.0) {
                double liftVel = Math.max(currentVel.getY(), Math.min(0.28, embedDepth * 0.75 + 0.08));
                double pushX = currentVel.getX() + clamp(contact.embedVelocity.getX(), -0.25, 0.25) * 0.4;
                double pushZ = currentVel.getZ() + clamp(contact.embedVelocity.getZ(), -0.25, 0.25) * 0.4;
                entity.setVelocity(new Vector(pushX, liftVel, pushZ));
            }
        }
    }

    private static double blendHorizontalWalk(double currentComponent, double carryComponent) {
        if (Math.abs(carryComponent) < 0.005) {
            return currentComponent;
        }
        // Only add light carry when aligned or gentle, never reversing the player's own movement
        if (currentComponent * carryComponent < 0) {
            return currentComponent;
        }
        double blended = currentComponent + carryComponent * 0.30;
        double maxSigned = Math.max(Math.abs(currentComponent), Math.abs(carryComponent));
        return clamp(blended, -maxSigned, maxSigned);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    @EventHandler
    public void protectShulkers(@NotNull EntityDamageEvent event) {
        if (ENTITY_UUIDS.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    public void shutdown() {
        for (ScheduledTask task : DOOR_TASKS.values()) {
            task.cancel();
        }
        DOOR_TASKS.clear();
        BLOCK_MOVERS.clear();
        DOOR_TICKS.clear();
        ENTITY_HANDLED_TICK.clear();
        for (List<ColliderShulker> shulkers : COLLIDERS.values()) {
            for (ColliderShulker shulker : shulkers) {
                ENTITY_UUIDS.removeAll(shulker.getUUIDs());
                shulker.removeImmediate();
            }
        }
        COLLIDERS.clear();
        ENTITY_UUIDS.clear();
    }
}
