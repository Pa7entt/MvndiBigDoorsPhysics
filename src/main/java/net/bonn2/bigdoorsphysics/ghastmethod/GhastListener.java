package net.bonn2.bigdoorsphysics.ghastmethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.BigDoors;
import nl.pim16aap2.bigDoors.Door;
import nl.pim16aap2.bigDoors.events.DoorEventToggle;
import nl.pim16aap2.bigDoors.events.DoorEventToggleEnd;
import nl.pim16aap2.bigDoors.events.DoorEventToggleStart;
import nl.pim16aap2.bigDoors.moveBlocks.BlockMover;
import nl.pim16aap2.bigDoors.util.DoorType;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class GhastListener implements Listener {

    private static final double SINGLE_BLOCK_GHAST_SCALE = 0.25; // 4.0 * 0.25 = 1x1x1 block

    private final Map<Long, List<ColliderGhast>> COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> INIT_TASKS = new ConcurrentHashMap<>();
    private final Set<Long> ACTIVE_DOORS = ConcurrentHashMap.newKeySet();

    public GhastListener() {
        if (Config.useGhastCollisionTeam()) {
            for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
                ColliderGhast.addEntityToCollisionTeam(player);
            }
        }
    }

    private record BlockCell(int x, int y, int z, Entity fBlock, Location loc) {
    }

    private record CellKey(int x, int y, int z) {
    }

    @EventHandler
    public void onBigDoorsToggleStart(@NotNull DoorEventToggleStart startEvent) {
        Door door = startEvent.getDoor();
        if (!Config.getCollisionMethod().getOrDefault(door.getType(), CollisionMethod.NONE).equals(CollisionMethod.HAPPY_GHAST)) {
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

        boolean isDrawbridgeClose = (Config.debugDrawbridgeCloseLog()
                && door.getType() == DoorType.DRAWBRIDGE
                && startEvent.getToggleType() == DoorEventToggle.ToggleType.CLOSE);

        ACTIVE_DOORS.add(doorUid);
        ScheduledTask existingInit = INIT_TASKS.remove(doorUid);
        if (existingInit != null) {
            existingInit.cancel();
        }

        AtomicInteger attempts = new AtomicInteger(0);
        ScheduledTask initTask = SchedulerUtil.runRegionAtFixedRate(
                PLUGIN,
                door.getMinimum(),
                task -> tryInitializeDoorColliders(doorUid, mover, isDrawbridgeClose, task, attempts),
                1L,
                1L
        );
        INIT_TASKS.put(doorUid, initTask);
    }

    @EventHandler
    public void onBigDoorsToggleEnd(@NotNull DoorEventToggleEnd endEvent) {
        Door door = endEvent.getDoor();
        if (!Config.getCollisionMethod().getOrDefault(door.getType(), CollisionMethod.NONE).equals(CollisionMethod.HAPPY_GHAST)) {
            return;
        }
        if (endEvent.instantOpen()) {
            return;
        }

        long doorUid = door.getDoorUID();
        ACTIVE_DOORS.remove(doorUid);
        ScheduledTask initTask = INIT_TASKS.remove(doorUid);
        if (initTask != null) {
            initTask.cancel();
        }

        List<ColliderGhast> colliders = COLLIDERS.remove(doorUid);
        if (colliders != null) {
            List<ColliderGhast> snapshot;
            synchronized (colliders) {
                snapshot = new ArrayList<>(colliders);
            }
            if (Config.ghastDelayedRemoval()) {
                Set<UUID> adjustedEntities = ConcurrentHashMap.newKeySet();
                for (ColliderGhast collider : snapshot) {
                    collider.finishAndRemoveAfterDelay(adjustedEntities);
                }
            } else {
                for (ColliderGhast collider : snapshot) {
                    collider.remove();
                }
            }
        }
    }

    private void tryInitializeDoorColliders(
            long doorUid,
            @NotNull BlockMover mover,
            boolean isDrawbridgeClose,
            @NotNull ScheduledTask initTask,
            @NotNull AtomicInteger attempts
    ) {
        if (!ACTIVE_DOORS.contains(doorUid) || attempts.incrementAndGet() > 40) {
            initTask.cancel();
            INIT_TASKS.remove(doorUid, initTask);
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        List<Entity> readyFBlocks = new ArrayList<>(doorBlocks.size());
        for (MyBlockData blockData : doorBlocks) {
            Entity fBlock = blockData.getFBlock();
            if (fBlock != null) {
                readyFBlocks.add(fBlock);
            }
        }

        if (readyFBlocks.isEmpty()) {
            return;
        }

        initTask.cancel();
        INIT_TASKS.remove(doorUid, initTask);

        Door door = mover.getDoor();
        DoorType doorType = door.getType();
        boolean isRotatingDoor = (doorType == DoorType.DRAWBRIDGE || doorType == DoorType.DOOR);

        boolean allInCurrentRegion = true;
        for (Entity fBlock : readyFBlocks) {
            if (!Bukkit.isOwnedByCurrentRegion(fBlock)) {
                allInCurrentRegion = false;
                break;
            }
        }

        if (!isRotatingDoor && Config.mergeGhastBoxes() && allInCurrentRegion) {
            List<ColliderGhast> merged = buildMergedColliders(readyFBlocks);
            COLLIDERS.put(doorUid, merged);
            for (ColliderGhast collider : merged) {
                SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), collider::spawnAndStart);
            }
            return;
        }

        Entity tipBlock = isDrawbridgeClose ? selectFurthestBlock(readyFBlocks, door.getEngine()) : null;

        List<ColliderGhast> unitColliders = new ArrayList<>(readyFBlocks.size());
        List<ColliderGhast> syncedList = Collections.synchronizedList(unitColliders);
        COLLIDERS.put(doorUid, syncedList);

        for (Entity fBlock : readyFBlocks) {
            boolean logThisBlock = (tipBlock != null && fBlock == tipBlock);
            if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                Location blockBottomCenter = toBlockBottomCenter(fBlock.getLocation());
                ColliderGhast collider = new ColliderGhast(
                        blockBottomCenter,
                        SINGLE_BLOCK_GHAST_SCALE,
                        fBlock,
                        new Vector(0, 0, 0),
                        logThisBlock
                );
                syncedList.add(collider);
                SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), collider::spawnAndStart);
            } else {
                fBlock.getScheduler().run(PLUGIN, task -> {
                    if (!fBlock.isValid() || !ACTIVE_DOORS.contains(doorUid) || !COLLIDERS.containsKey(doorUid)) {
                        return;
                    }
                    Location blockBottomCenter = toBlockBottomCenter(fBlock.getLocation());
                    ColliderGhast collider = new ColliderGhast(
                            blockBottomCenter,
                            SINGLE_BLOCK_GHAST_SCALE,
                            fBlock,
                            new Vector(0, 0, 0),
                            logThisBlock
                    );
                    syncedList.add(collider);
                    collider.spawnAndStart();
                }, null);
            }
        }
    }

    private static @Nullable Entity selectFurthestBlock(@NotNull List<Entity> fBlocks, @Nullable Location engine) {
        if (fBlocks.isEmpty()) {
            return null;
        }
        if (engine == null) {
            return fBlocks.get(fBlocks.size() - 1);
        }
        Entity furthest = fBlocks.get(0);
        double bestDistSq = -1.0;
        for (Entity fBlock : fBlocks) {
            if (!Bukkit.isOwnedByCurrentRegion(fBlock)) {
                continue;
            }
            Location loc = fBlock.getLocation();
            if (loc.getWorld() != engine.getWorld()) {
                continue;
            }
            double distSq = loc.distanceSquared(engine);
            if (distSq > bestDistSq) {
                bestDistSq = distSq;
                furthest = fBlock;
            }
        }
        return furthest;
    }

    private static @NotNull Location toBlockBottomCenter(@NotNull Location loc) {
        Location aligned = loc.clone();
        aligned.setX(loc.getBlockX() + 0.5);
        aligned.setZ(loc.getBlockZ() + 0.5);
        aligned.setYaw(0.0f);
        aligned.setPitch(0.0f);
        return aligned;
    }

    /**
     * Merges adjacent blocks on linear doors (Portcullis / Sliding Door) into maximal k x k x k
     * cubic HappyGhast boxes (scale = k * 0.25) so fewer entities cover the door without protruding.
     */
    private List<ColliderGhast> buildMergedColliders(@NotNull List<Entity> fBlocks) {
        Map<CellKey, BlockCell> remaining = new ConcurrentHashMap<>(fBlocks.size());
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;

        for (Entity fBlock : fBlocks) {
            Location loc = fBlock.getLocation();
            int bx = loc.getBlockX();
            int by = loc.getBlockY();
            int bz = loc.getBlockZ();
            remaining.put(new CellKey(bx, by, bz), new BlockCell(bx, by, bz, fBlock, loc));
            if (bx < minX) minX = bx;
            if (by < minY) minY = by;
            if (bz < minZ) minZ = bz;
            if (bx > maxX) maxX = bx;
            if (by > maxY) maxY = by;
            if (bz > maxZ) maxZ = bz;
        }

        List<ColliderGhast> result = new ArrayList<>();
        int maxSize = Math.max(1, Math.min(4, Config.maxGhastBoxSize()));

        for (int size = maxSize; size >= 2; size--) {
            for (int x = minX; x <= maxX - size + 1; x++) {
                for (int y = minY; y <= maxY - size + 1; y++) {
                    for (int z = minZ; z <= maxZ - size + 1; z++) {
                        if (!hasFullCube(remaining, x, y, z, size)) {
                            continue;
                        }
                        BlockCell anchor = remaining.get(new CellKey(x, y, z));
                        consumeCube(remaining, x, y, z, size);

                        double halfExtra = (size - 1) / 2.0;
                        Vector offset = new Vector(halfExtra, 0.0, halfExtra);
                        Location spawnLoc = anchor.loc().clone().add(offset);
                        result.add(new ColliderGhast(spawnLoc, size * 0.25, anchor.fBlock(), offset));
                    }
                }
            }
        }

        for (BlockCell cell : remaining.values()) {
            result.add(new ColliderGhast(
                    cell.loc(),
                    SINGLE_BLOCK_GHAST_SCALE,
                    cell.fBlock(),
                    new Vector(0, 0, 0)
            ));
        }

        return result;
    }

    private static boolean hasFullCube(
            @NotNull Map<CellKey, BlockCell> remaining,
            int startX,
            int startY,
            int startZ,
            int size
    ) {
        for (int dx = 0; dx < size; dx++) {
            for (int dy = 0; dy < size; dy++) {
                for (int dz = 0; dz < size; dz++) {
                    if (!remaining.containsKey(new CellKey(startX + dx, startY + dy, startZ + dz))) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private static void consumeCube(
            @NotNull Map<CellKey, BlockCell> remaining,
            int startX,
            int startY,
            int startZ,
            int size
    ) {
        for (int dx = 0; dx < size; dx++) {
            for (int dy = 0; dy < size; dy++) {
                for (int dz = 0; dz < size; dz++) {
                    remaining.remove(new CellKey(startX + dx, startY + dy, startZ + dz));
                }
            }
        }
    }

    @EventHandler
    public void onGhastDamage(@NotNull EntityDamageEvent event) {
        if (ColliderGhast.isOwnedUUID(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onGhastMount(@NotNull EntityMountEvent event) {
        if (ColliderGhast.isOwnedUUID(event.getMount().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onVehicleEnter(@NotNull VehicleEnterEvent event) {
        if (ColliderGhast.isOwnedUUID(event.getVehicle().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onGhastInteract(@NotNull PlayerInteractEntityEvent event) {
        if (ColliderGhast.isOwnedUUID(event.getRightClicked().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        if (Config.useGhastCollisionTeam()) {
            ColliderGhast.addEntityToCollisionTeam(event.getPlayer());
        }
    }

    public void shutdown() {
        ACTIVE_DOORS.clear();
        for (ScheduledTask task : INIT_TASKS.values()) {
            task.cancel();
        }
        INIT_TASKS.clear();

        for (List<ColliderGhast> colliders : COLLIDERS.values()) {
            List<ColliderGhast> snapshot;
            synchronized (colliders) {
                snapshot = new ArrayList<>(colliders);
            }
            for (ColliderGhast collider : snapshot) {
                collider.removeImmediate();
            }
        }
        COLLIDERS.clear();
    }
}
