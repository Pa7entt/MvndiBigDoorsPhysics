package net.bonn2.bigdoorsphysics.shulkermethod;

import io.papermc.paper.entity.TeleportFlag;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.BigDoors;
import nl.pim16aap2.bigDoors.Door;
import nl.pim16aap2.bigDoors.events.DoorEventToggle;
import nl.pim16aap2.bigDoors.events.DoorEventToggleEnd;
import nl.pim16aap2.bigDoors.events.DoorEventToggleStart;
import nl.pim16aap2.bigDoors.moveBlocks.BlockMover;
import nl.pim16aap2.bigDoors.reflection.BukkitReflectionUtil;
import nl.pim16aap2.bigDoors.util.DoorDirection;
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
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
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
    private final Map<Long, Map<UUID, ColliderShulker>> COLLIDERS_BY_BLOCK = new ConcurrentHashMap<>();
    private final Map<Long, List<PacketColliderShulker>> PACKET_COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, Map<UUID, PacketColliderShulker>> PACKET_BY_BLOCK = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> DOOR_TASKS = new ConcurrentHashMap<>();
    private final Map<Long, AtomicLong> DOOR_TICKS = new ConcurrentHashMap<>();
    private final Map<Long, Map<UUID, Long>> ENTITY_HANDLED_TICK = new ConcurrentHashMap<>();
    private final Set<UUID> ENTITY_UUIDS = ConcurrentHashMap.newKeySet();

    private enum RotationPlane {
        YZ, // Drawbridge with NORTH/SOUTH engine side
        XY, // Drawbridge with EAST/WEST engine side
        XZ  // Cylindrical swinging door rotating around Y axis
    }

    private record RotationStep(
            RotationPlane plane,
            double pivotX,
            double pivotY,
            double pivotZ,
            double deltaAngle
    ) {
        Vector computeDeltaAt(@NotNull Location point) {
            double cos = Math.cos(deltaAngle);
            double sin = Math.sin(deltaAngle);
            return switch (plane) {
                case YZ -> {
                    double dy = point.getY() - pivotY;
                    double dz = point.getZ() - pivotZ;
                    double newY = pivotY + (dy * cos - dz * sin);
                    double newZ = pivotZ + (dz * cos + dy * sin);
                    yield new Vector(0.0, newY - point.getY(), newZ - point.getZ());
                }
                case XY -> {
                    double dx = point.getX() - pivotX;
                    double dy = point.getY() - pivotY;
                    double newY = pivotY + (dy * cos - dx * sin);
                    double newX = pivotX + (dx * cos + dy * sin);
                    yield new Vector(newX - point.getX(), newY - point.getY(), 0.0);
                }
                case XZ -> {
                    double dx = point.getX() - pivotX;
                    double dz = point.getZ() - pivotZ;
                    double newZ = pivotZ + (dz * cos - dx * sin);
                    double newX = pivotX + (dx * cos + dz * sin);
                    yield new Vector(newX - point.getX(), 0.0, newZ - point.getZ());
                }
            };
        }
    }

    private static final class ContactCandidate {
        final Entity entity;
        double maxTopSurfaceY = -Double.MAX_VALUE;
        Vector fallbackDelta = new Vector(0, 0, 0);

        ContactCandidate(Entity entity) {
            this.entity = entity;
        }
    }

    public Map<Long, List<ColliderShulker>> getColliders() {
        return COLLIDERS;
    }

    @EventHandler
    public void onBigDoorsToggleStart(@NotNull DoorEventToggleStart startEvent) {
        Door door = startEvent.getDoor();
        if (!Config.getCollisionMethod().getOrDefault(door.getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (startEvent.instantOpen()) {
            return;
        }
        long doorUid = door.getDoorUID();
        BlockMover mover = BigDoors.get().getCommander().getBlockMover(doorUid);
        if (mover == null) {
            return;
        }
        boolean isClosingDrawbridge = (door.getType() == DoorType.DRAWBRIDGE
                && startEvent.getToggleType() == DoorEventToggle.ToggleType.CLOSE);
        DoorPlayerPhysics.registerDoor(doorUid, door, CollisionMethod.SHULKER, isClosingDrawbridge);

        BLOCK_MOVERS.put(doorUid, mover);
        DOOR_TICKS.put(doorUid, new AtomicLong(0));
        ENTITY_HANDLED_TICK.put(doorUid, new ConcurrentHashMap<>());
        ScheduledTask existing = DOOR_TASKS.remove(doorUid);
        if (existing != null) {
            existing.cancel();
        }
        ScheduledTask task = SchedulerUtil.runRegionAtFixedRate(
                PLUGIN,
                door.getMinimum(),
                scheduledTask -> updateDoor(doorUid, scheduledTask),
                1L,
                1L
        );
        DOOR_TASKS.put(doorUid, task);
    }

    @EventHandler
    public void onBigDoorsToggleEnd(@NotNull DoorEventToggleEnd endEvent) {
        Door door = endEvent.getDoor();
        if (!Config.getCollisionMethod().getOrDefault(door.getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (endEvent.instantOpen()) {
            return;
        }
        long doorUid = door.getDoorUID();
        ScheduledTask task = DOOR_TASKS.remove(doorUid);
        if (task != null) {
            task.cancel();
        }
        BLOCK_MOVERS.remove(doorUid);
        DOOR_TICKS.remove(doorUid);
        ENTITY_HANDLED_TICK.remove(doorUid);
        COLLIDERS_BY_BLOCK.remove(doorUid);
        PACKET_BY_BLOCK.remove(doorUid);

        DoorPlayerPhysics.markDoorEnding(doorUid);

        List<PacketColliderShulker> packetShulkers = PACKET_COLLIDERS.remove(doorUid);
        if (packetShulkers != null) {
            List<PacketColliderShulker> snapshot;
            synchronized (packetShulkers) {
                snapshot = new ArrayList<>(packetShulkers);
            }
            SchedulerUtil.runRegionDelayed(PLUGIN, door.getMinimum(), () -> {
                DoorPlayerPhysics.resolveEndingClippingForDoor(door);
                DoorPlayerPhysics.unregisterDoor(doorUid);
                for (PacketColliderShulker ps : snapshot) {
                    ps.stopAndDestroy();
                }
            }, 2L);
        } else {
            DoorPlayerPhysics.unregisterDoor(doorUid);
        }

        List<ColliderShulker> blocks = COLLIDERS.remove(doorUid);
        if (blocks != null) {
            Set<UUID> adjustedEntities = ConcurrentHashMap.newKeySet();
            List<ColliderShulker> snapshot;
            synchronized (blocks) {
                snapshot = new ArrayList<>(blocks);
            }
            for (ColliderShulker block : snapshot) {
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
        Door door = mover.getDoor();
        DoorType doorType = door.getType();
        if (!Config.getCollisionMethod().getOrDefault(doorType, CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        if (Config.usePacketColliders()) {
            updatePacketShulkers(id, door, doorType, doorBlocks);
            return;
        }

        List<ColliderShulker> existingShulkers = COLLIDERS.get(id);
        Map<UUID, ColliderShulker> byBlock = COLLIDERS_BY_BLOCK.get(id);
        if (existingShulkers != null && byBlock != null) {
            List<CompletableFuture<Boolean>> moveFutures = new ArrayList<>(doorBlocks.size());
            for (MyBlockData doorBlock : doorBlocks) {
                Entity fBlock = doorBlock.getFBlock();
                if (fBlock == null) {
                    continue;
                }
                ColliderShulker collider = byBlock.get(fBlock.getUniqueId());
                if (collider == null) {
                    continue;
                }
                if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                    moveFutures.add(collider.moveCollider(fBlock.getLocation()));
                } else {
                    CompletableFuture<Boolean> moveFuture = new CompletableFuture<>();
                    fBlock.getScheduler().run(PLUGIN, fTask -> {
                        if (!fBlock.isValid()) {
                            moveFuture.complete(false);
                            return;
                        }
                        collider.moveCollider(fBlock.getLocation())
                                .whenComplete((res, err) -> moveFuture.complete(err == null && Boolean.TRUE.equals(res)));
                    }, () -> moveFuture.complete(false));
                    moveFutures.add(moveFuture);
                }
            }

            if (!Config.movePlayerWithShulker() && !Config.moveEntityWithShulker()) {
                return;
            }

            AtomicLong tickCounter = DOOR_TICKS.get(id);
            long tickId = tickCounter != null ? tickCounter.incrementAndGet() : 0L;

            CompletableFuture.allOf(moveFutures.toArray(new CompletableFuture[0]))
                    .thenRun(() -> {
                        List<ColliderShulker> snapshot;
                        synchronized (existingShulkers) {
                            snapshot = new ArrayList<>(existingShulkers);
                        }
                        RotationStep rotationStep = computeRotationStep(door, snapshot);
                        carryStandingEntities(id, snapshot, rotationStep, tickId);
                    });
        } else {
            List<ColliderShulker> shulkers = Collections.synchronizedList(new ArrayList<>(doorBlocks.size()));
            Map<UUID, ColliderShulker> blockMap = new ConcurrentHashMap<>();
            COLLIDERS.put(id, shulkers);
            COLLIDERS_BY_BLOCK.put(id, blockMap);

            for (MyBlockData doorBlock : doorBlocks) {
                Entity fBlock = doorBlock.getFBlock();
                if (fBlock == null) {
                    continue;
                }
                UUID blockId = fBlock.getUniqueId();
                if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                    ColliderShulker collider = new ColliderShulker(fBlock.getLocation(), doorType);
                    blockMap.put(blockId, collider);
                    shulkers.add(collider);
                    SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), () -> {
                        collider.place();
                        ENTITY_UUIDS.addAll(collider.getUUIDs());
                    });
                } else {
                    fBlock.getScheduler().run(PLUGIN, fTask -> {
                        if (!fBlock.isValid()) {
                            return;
                        }
                        ColliderShulker collider = new ColliderShulker(fBlock.getLocation(), doorType);
                        blockMap.put(blockId, collider);
                        shulkers.add(collider);
                        collider.place();
                        ENTITY_UUIDS.addAll(collider.getUUIDs());
                    }, null);
                }
            }
        }
    }

    private void updatePacketShulkers(
            long id,
            @NotNull Door door,
            @NotNull DoorType doorType,
            @NotNull List<MyBlockData> doorBlocks
    ) {
        List<PacketColliderShulker> existing = PACKET_COLLIDERS.get(id);
        Map<UUID, PacketColliderShulker> byBlock = PACKET_BY_BLOCK.get(id);
        if (existing != null && byBlock != null) {
            for (MyBlockData doorBlock : doorBlocks) {
                Entity fBlock = doorBlock.getFBlock();
                if (fBlock == null) {
                    continue;
                }
                PacketColliderShulker ps = byBlock.get(fBlock.getUniqueId());
                if (ps == null) {
                    continue;
                }
                if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                    ps.moveTo(fBlock.getLocation());
                } else {
                    fBlock.getScheduler().run(PLUGIN, t -> {
                        if (fBlock.isValid()) {
                            ps.moveTo(fBlock.getLocation());
                        }
                    }, null);
                }
            }

            List<PacketColliderShulker> snapshot;
            synchronized (existing) {
                snapshot = new ArrayList<>(existing);
            }
            DoorPlayerPhysics.RotationStep step = computePacketRotationStep(door, snapshot);
            DoorPlayerPhysics.setRotationStep(id, step);
        } else {
            List<PacketColliderShulker> packetList = Collections.synchronizedList(new ArrayList<>(doorBlocks.size()));
            Map<UUID, PacketColliderShulker> blockMap = new ConcurrentHashMap<>();
            PACKET_COLLIDERS.put(id, packetList);
            PACKET_BY_BLOCK.put(id, blockMap);

            for (MyBlockData doorBlock : doorBlocks) {
                Entity fBlock = doorBlock.getFBlock();
                if (fBlock == null) {
                    continue;
                }
                UUID blockId = fBlock.getUniqueId();
                if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                    PacketColliderShulker ps = new PacketColliderShulker(id, fBlock.getLocation(), doorType);
                    blockMap.put(blockId, ps);
                    packetList.add(ps);
                    ps.place();
                } else {
                    fBlock.getScheduler().run(PLUGIN, t -> {
                        if (!fBlock.isValid() || !PACKET_COLLIDERS.containsKey(id)) {
                            return;
                        }
                        PacketColliderShulker ps = new PacketColliderShulker(id, fBlock.getLocation(), doorType);
                        blockMap.put(blockId, ps);
                        packetList.add(ps);
                        ps.place();
                    }, null);
                }
            }
        }
    }

    private @Nullable DoorPlayerPhysics.RotationStep computePacketRotationStep(
            @NotNull Door door,
            @NotNull List<PacketColliderShulker> colliders
    ) {
        DoorType type = door.getType();
        if (type != DoorType.DRAWBRIDGE && type != DoorType.DOOR) {
            return null;
        }
        Location engine = door.getEngine();
        if (engine == null) {
            return null;
        }

        double pivotX = engine.getBlockX() + 0.5;
        double pivotY = engine.getBlockY();
        double pivotZ = engine.getBlockZ() + 0.5;

        DoorPlayerPhysics.RotationPlane plane;
        if (type == DoorType.DOOR) {
            plane = DoorPlayerPhysics.RotationPlane.XZ;
        } else {
            DoorDirection engSide = door.getEngSide();
            if (engSide == null) {
                engSide = door.getLookingDir();
            }
            boolean ns = (engSide == DoorDirection.NORTH || engSide == DoorDirection.SOUTH);
            plane = ns ? DoorPlayerPhysics.RotationPlane.YZ : DoorPlayerPhysics.RotationPlane.XY;
        }

        double bestRadiusSq = 0.25;
        double bestDeltaAngle = 0.0;
        boolean found = false;

        for (PacketColliderShulker collider : colliders) {
            Location prev = collider.getPrevBlockLocation();
            Location curr = collider.getCurrBlockLocation();
            double radiusSq = switch (plane) {
                case YZ -> square(curr.getY() - pivotY) + square(curr.getZ() - pivotZ);
                case XY -> square(curr.getX() - pivotX) + square(curr.getY() - pivotY);
                case XZ -> square(curr.getX() - pivotX) + square(curr.getZ() - pivotZ);
            };
            if (radiusSq <= bestRadiusSq) {
                continue;
            }
            double prevAngle = angleInPlane(RotationPlane.valueOf(plane.name()), prev, pivotX, pivotY, pivotZ);
            double currAngle = angleInPlane(RotationPlane.valueOf(plane.name()), curr, pivotX, pivotY, pivotZ);
            double dTheta = normalizeAngle(currAngle - prevAngle);
            bestRadiusSq = radiusSq;
            bestDeltaAngle = dTheta;
            found = true;
        }

        if (!found || Math.abs(bestDeltaAngle) < 1e-7) {
            return null;
        }
        return new DoorPlayerPhysics.RotationStep(plane, pivotX, pivotY, pivotZ, bestDeltaAngle);
    }

    /**
     * Computes the exact angular step of a rotating door (Drawbridge or Cylindrical Door)
     * from the widest-radius moving block so we can rotate the exact point under the player's feet.
     */
    private @Nullable RotationStep computeRotationStep(@NotNull Door door, @NotNull List<ColliderShulker> colliders) {
        DoorType type = door.getType();
        if (type != DoorType.DRAWBRIDGE && type != DoorType.DOOR) {
            return null;
        }
        Location engine = door.getEngine();
        if (engine == null) {
            return null;
        }

        double pivotX = engine.getBlockX() + 0.5;
        double pivotY = engine.getBlockY();
        double pivotZ = engine.getBlockZ() + 0.5;

        RotationPlane plane;
        if (type == DoorType.DOOR) {
            plane = RotationPlane.XZ;
        } else {
            DoorDirection engSide = door.getEngSide();
            if (engSide == null) {
                engSide = door.getLookingDir();
            }
            boolean ns = (engSide == DoorDirection.NORTH || engSide == DoorDirection.SOUTH);
            plane = ns ? RotationPlane.YZ : RotationPlane.XY;
        }

        double bestRadiusSq = 0.25;
        double bestDeltaAngle = 0.0;
        boolean found = false;

        for (ColliderShulker collider : colliders) {
            Location prev = collider.getPrevBlockLocation();
            Location curr = collider.getCurrBlockLocation();
            double radiusSq = switch (plane) {
                case YZ -> square(curr.getY() - pivotY) + square(curr.getZ() - pivotZ);
                case XY -> square(curr.getX() - pivotX) + square(curr.getY() - pivotY);
                case XZ -> square(curr.getX() - pivotX) + square(curr.getZ() - pivotZ);
            };
            if (radiusSq <= bestRadiusSq) {
                continue;
            }
            double prevAngle = angleInPlane(plane, prev, pivotX, pivotY, pivotZ);
            double currAngle = angleInPlane(plane, curr, pivotX, pivotY, pivotZ);
            double dTheta = normalizeAngle(currAngle - prevAngle);
            bestRadiusSq = radiusSq;
            bestDeltaAngle = dTheta;
            found = true;
        }

        if (!found || Math.abs(bestDeltaAngle) < 1e-7) {
            return null;
        }
        return new RotationStep(plane, pivotX, pivotY, pivotZ, bestDeltaAngle);
    }

    private static double angleInPlane(
            @NotNull RotationPlane plane,
            @NotNull Location loc,
            double pivotX,
            double pivotY,
            double pivotZ
    ) {
        return switch (plane) {
            case YZ -> Math.atan2(loc.getZ() - pivotZ, loc.getY() - pivotY);
            case XY -> Math.atan2(loc.getX() - pivotX, loc.getY() - pivotY);
            case XZ -> Math.atan2(loc.getX() - pivotX, loc.getZ() - pivotZ);
        };
    }

    private static double normalizeAngle(double angle) {
        while (angle > Math.PI) angle -= 2.0 * Math.PI;
        while (angle < -Math.PI) angle += 2.0 * Math.PI;
        return angle;
    }

    private static double square(double v) {
        return v * v;
    }

    private void carryStandingEntities(
            long doorId,
            @NotNull List<ColliderShulker> colliders,
            @Nullable RotationStep rotationStep,
            long tickId
    ) {
        Map<UUID, ContactCandidate> localCandidates = new HashMap<>();

        for (ColliderShulker collider : colliders) {
            Shulker shulker = collider.getShulker();
            if (shulker == null) {
                continue;
            }
            if (Bukkit.isOwnedByCurrentRegion(shulker)) {
                collectStandingCandidates(collider, shulker, localCandidates);
            } else {
                SchedulerUtil.runOnEntity(PLUGIN, shulker, () -> {
                    Map<UUID, ContactCandidate> remoteCandidates = new HashMap<>();
                    collectStandingCandidates(collider, shulker, remoteCandidates);
                    dispatchToEntitySchedulers(doorId, tickId, rotationStep, remoteCandidates);
                });
            }
        }

        if (!localCandidates.isEmpty()) {
            dispatchToEntitySchedulers(doorId, tickId, rotationStep, localCandidates);
        }
    }

    private void collectStandingCandidates(
            @NotNull ColliderShulker collider,
            @NotNull Shulker shulker,
            @NotNull Map<UUID, ContactCandidate> candidates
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
        // Probe just around the top surface of the shulker where feet rest
        BoundingBox supportProbe = new BoundingBox(
                shulkerBox.getMinX() - 0.05,
                shulkerBox.getMaxY() - 0.25,
                shulkerBox.getMinZ() - 0.05,
                shulkerBox.getMaxX() + 0.05,
                shulkerBox.getMaxY() + 0.25,
                shulkerBox.getMaxZ() + 0.05
        );

        for (Entity entity : world.getNearbyEntities(shulkerLoc, 2.0, 2.0, 2.0)) {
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

            if (!entity.getBoundingBox().overlaps(supportProbe)) {
                continue;
            }

            ContactCandidate candidate = candidates.computeIfAbsent(entity.getUniqueId(), uuid -> new ContactCandidate(entity));
            if (shulkerBox.getMaxY() >= candidate.maxTopSurfaceY) {
                candidate.maxTopSurfaceY = shulkerBox.getMaxY();
                candidate.fallbackDelta = collider.getLastDelta();
            }
        }
    }

    private void dispatchToEntitySchedulers(
            long doorId,
            long tickId,
            @Nullable RotationStep rotationStep,
            @NotNull Map<UUID, ContactCandidate> candidates
    ) {
        Map<UUID, Long> handledMap = ENTITY_HANDLED_TICK.get(doorId);
        if (handledMap == null) {
            return;
        }

        for (ContactCandidate candidate : candidates.values()) {
            UUID entityId = candidate.entity.getUniqueId();
            Long previousTick = handledMap.put(entityId, tickId);
            if (previousTick != null && previousTick >= tickId) {
                continue;
            }

            Entity entity = candidate.entity;
            Vector fallbackDelta = candidate.fallbackDelta.clone();
            double surfaceTopY = candidate.maxTopSurfaceY;

            // Always run on the entity/player's own scheduler (never global/async)
            entity.getScheduler().run(PLUGIN, scheduledTask -> {
                if (!entity.isValid()) {
                    return;
                }

                // Skip players/entities who are in the air so jumping is never blocked
                if (!entity.isOnGround()) {
                    return;
                }

                Location currentLoc = entity.getLocation();
                if (currentLoc.getY() < surfaceTopY - 0.30) {
                    return;
                }

                if (entity instanceof Player player) {
                    try {
                        BukkitReflectionUtil.resetFlyingCounters(player);
                    } catch (Throwable ignored) {
                    }
                }

                // Compute movement delta for the exact point under the player's feet
                Vector delta = (rotationStep != null)
                        ? rotationStep.computeDeltaAt(currentLoc)
                        : fallbackDelta;

                if (delta.lengthSquared() < 1e-10) {
                    return;
                }

                Location targetLoc = currentLoc.clone().add(delta);
                entity.teleportAsync(
                        targetLoc,
                        PlayerTeleportEvent.TeleportCause.PLUGIN,
                        TeleportFlag.Relative.VELOCITY_X,
                        TeleportFlag.Relative.VELOCITY_Y,
                        TeleportFlag.Relative.VELOCITY_Z
                );
            }, null);
        }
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
        COLLIDERS_BY_BLOCK.clear();
        PACKET_BY_BLOCK.clear();
        for (List<PacketColliderShulker> packetShulkers : PACKET_COLLIDERS.values()) {
            List<PacketColliderShulker> snapshot;
            synchronized (packetShulkers) {
                snapshot = new ArrayList<>(packetShulkers);
            }
            for (PacketColliderShulker ps : snapshot) {
                ps.stopAndDestroy();
            }
        }
        PACKET_COLLIDERS.clear();
        for (List<ColliderShulker> shulkers : COLLIDERS.values()) {
            List<ColliderShulker> snapshot;
            synchronized (shulkers) {
                snapshot = new ArrayList<>(shulkers);
            }
            for (ColliderShulker shulker : snapshot) {
                ENTITY_UUIDS.removeAll(shulker.getUUIDs());
                shulker.removeImmediate();
            }
        }
        COLLIDERS.clear();
        ENTITY_UUIDS.clear();
    }
}
