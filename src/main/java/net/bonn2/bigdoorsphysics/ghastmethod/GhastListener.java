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
import nl.pim16aap2.bigDoors.util.DoorDirection;
import nl.pim16aap2.bigDoors.util.DoorType;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class GhastListener implements Listener {

    private final Map<Long, List<ColliderGhast>> COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, List<PacketColliderGhast>> PACKET_COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> INIT_TASKS = new ConcurrentHashMap<>();
    private final Map<Long, Set<Integer>> INITIALIZED_BLOCKS = new ConcurrentHashMap<>();
    private final Set<Long> SUBDIVISIONS_ADDED = ConcurrentHashMap.newKeySet();
    private final Map<Long, Boolean> CLOSING_DRAWBRIDGES = new ConcurrentHashMap<>();
    private final Set<Long> ACTIVE_DOORS = ConcurrentHashMap.newKeySet();

    public GhastListener() {
        boolean registerPacketTeam = Config.usePacketColliders();
        boolean registerBukkitTeam = Config.useGhastCollisionTeam();
        if (registerPacketTeam || registerBukkitTeam) {
            ColliderGhast.ensureCollisionTeamExists();
        }
        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            if (registerPacketTeam || registerBukkitTeam) {
                ColliderGhast.ensureCollisionTeamExistsForPlayer(player);
            }
            if (registerBukkitTeam) {
                ColliderGhast.addEntityToCollisionTeam(player);
            }
            SchedulerUtil.runOnEntity(PLUGIN, player, () -> PacketColliderGhast.updatePlayerPos(player));
        }
    }

    private record BlockCell(int x, int y, int z, Entity fBlock, Location loc) {
    }

    private record ReadyBlock(MyBlockData blockData, Entity fBlock) {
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

        boolean isClosingDrawbridge = (door.getType() == DoorType.DRAWBRIDGE
                && startEvent.getToggleType() == DoorEventToggle.ToggleType.CLOSE);
        boolean logClose = (Config.debugDrawbridgeCloseLog() && isClosingDrawbridge);

        if (Config.usePacketColliders() || Config.useGhastCollisionTeam()) {
            for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
                ColliderGhast.ensureCollisionTeamExistsForPlayer(player);
            }
        }

        net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.registerDoor(
                doorUid,
                door,
                CollisionMethod.HAPPY_GHAST,
                isClosingDrawbridge
        );

        ACTIVE_DOORS.add(doorUid);
        CLOSING_DRAWBRIDGES.put(doorUid, isClosingDrawbridge);
        INITIALIZED_BLOCKS.put(doorUid, ConcurrentHashMap.newKeySet());
        SUBDIVISIONS_ADDED.remove(doorUid);
        ScheduledTask existingInit = INIT_TASKS.remove(doorUid);
        if (existingInit != null) {
            existingInit.cancel();
        }

        ScheduledTask doorTask = SchedulerUtil.runRegionAtFixedRate(
                PLUGIN,
                door.getMinimum(),
                task -> tickPacketOrInitDoor(doorUid, mover, logClose, task),
                1L,
                1L
        );
        INIT_TASKS.put(doorUid, doorTask);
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
        INITIALIZED_BLOCKS.remove(doorUid);
        SUBDIVISIONS_ADDED.remove(doorUid);
        boolean isClosingDrawbridge = Boolean.TRUE.equals(CLOSING_DRAWBRIDGES.remove(doorUid));
        ScheduledTask initTask = INIT_TASKS.remove(doorUid);
        if (initTask != null) {
            initTask.cancel();
        }

        net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.markDoorEnding(doorUid);

        List<PacketColliderGhast> packetColliders = PACKET_COLLIDERS.remove(doorUid);
        if (packetColliders != null) {
            List<PacketColliderGhast> snapshot;
            synchronized (packetColliders) {
                snapshot = new ArrayList<>(packetColliders);
            }
            if (isClosingDrawbridge || Config.ghastDelayedRemoval()) {
                SchedulerUtil.runRegionDelayed(PLUGIN, door.getMinimum(), () -> {
                    net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.resolveEndingClippingForDoor(door);
                    net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.unregisterDoor(doorUid);
                    for (PacketColliderGhast pc : snapshot) {
                        pc.stopAndDestroy();
                    }
                    if (Config.useGhastCollisionTeam()) {
                        List<String> teamEntries = new ArrayList<>(snapshot.size());
                        for (PacketColliderGhast pc : snapshot) {
                            teamEntries.add(pc.getTeamEntry());
                        }
                        ColliderGhast.removeEntriesFromCollisionTeam(teamEntries, false);
                    }
                }, 2L);
            } else {
                net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.unregisterDoor(doorUid);
                for (PacketColliderGhast pc : snapshot) {
                    pc.stopAndDestroy();
                }
                if (Config.useGhastCollisionTeam()) {
                    List<String> teamEntries = new ArrayList<>(snapshot.size());
                    for (PacketColliderGhast pc : snapshot) {
                        teamEntries.add(pc.getTeamEntry());
                    }
                    ColliderGhast.removeEntriesFromCollisionTeam(teamEntries, false);
                }
            }
        } else {
            net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics.unregisterDoor(doorUid);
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

    private void tickPacketOrInitDoor(
            long doorUid,
            @NotNull BlockMover mover,
            boolean isDrawbridgeClose,
            @NotNull ScheduledTask doorTask
    ) {
        if (!ACTIVE_DOORS.contains(doorUid)) {
            doorTask.cancel();
            INIT_TASKS.remove(doorUid, doorTask);
            return;
        }

        tryInitializeDoorColliders(doorUid, mover, isDrawbridgeClose, doorTask);

        if (Config.usePacketColliders()) {
            List<PacketColliderGhast> packetList = PACKET_COLLIDERS.get(doorUid);
            if (packetList != null) {
                List<PacketColliderGhast> snapshot;
                synchronized (packetList) {
                    snapshot = new ArrayList<>(packetList);
                }
                for (PacketColliderGhast pc : snapshot) {
                    pc.tickFromRegion();
                }
            }
        }
    }

    private void tryInitializeDoorColliders(
            long doorUid,
            @NotNull BlockMover mover,
            boolean isDrawbridgeClose,
            @NotNull ScheduledTask initTask
    ) {
        if (!ACTIVE_DOORS.contains(doorUid)) {
            initTask.cancel();
            INIT_TASKS.remove(doorUid, initTask);
            return;
        }

        Set<Integer> initialized = INITIALIZED_BLOCKS.get(doorUid);
        if (initialized == null) {
            initTask.cancel();
            INIT_TASKS.remove(doorUid, initTask);
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        if (initialized.size() >= doorBlocks.size()
                && (!Config.usePacketColliders() || mover.getDoor().getType() != DoorType.DRAWBRIDGE
                || Config.ghastDrawbridgeSubdivisions() <= 1 || SUBDIVISIONS_ADDED.contains(doorUid))) {
            if (!Config.usePacketColliders()) {
                initTask.cancel();
                INIT_TASKS.remove(doorUid, initTask);
            }
            return;
        }

        List<ReadyBlock> newlyReadyBlocks = new ArrayList<>(doorBlocks.size());
        int totalReadyCount = 0;
        for (int i = 0; i < doorBlocks.size(); i++) {
            MyBlockData blockData = doorBlocks.get(i);
            Entity fBlock = blockData.getFBlock();
            if (fBlock != null) {
                totalReadyCount++;
                if (initialized.add(i)) {
                    newlyReadyBlocks.add(new ReadyBlock(blockData, fBlock));
                }
            }
        }

        boolean allBlocksReady = totalReadyCount >= doorBlocks.size();
        if (allBlocksReady && !Config.usePacketColliders()) {
            initTask.cancel();
            INIT_TASKS.remove(doorUid, initTask);
        }

        if (newlyReadyBlocks.isEmpty() && (!allBlocksReady || SUBDIVISIONS_ADDED.contains(doorUid))) {
            return;
        }

        Door door = mover.getDoor();
        DoorType doorType = door.getType();
        boolean isRotatingDoor = (doorType == DoorType.DRAWBRIDGE || doorType == DoorType.DOOR);

        boolean allInCurrentRegion = true;
        List<Entity> newlyReadyFBlocks = new ArrayList<>(newlyReadyBlocks.size());
        for (ReadyBlock ready : newlyReadyBlocks) {
            Entity fBlock = ready.fBlock();
            newlyReadyFBlocks.add(fBlock);
            if (!Bukkit.isOwnedByCurrentRegion(fBlock)) {
                allInCurrentRegion = false;
            }
        }

        if (!Config.usePacketColliders() && !isRotatingDoor && Config.mergeGhastBoxes() && allInCurrentRegion && allBlocksReady && !COLLIDERS.containsKey(doorUid)) {
            List<ColliderGhast> merged = buildMergedColliders(newlyReadyFBlocks);
            COLLIDERS.put(doorUid, merged);
            for (ColliderGhast collider : merged) {
                SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), collider::spawnAndStart);
            }
            return;
        }

        Entity tipBlock = isDrawbridgeClose ? selectFurthestBlock(newlyReadyFBlocks, door.getEngine()) : null;
        double unitScale = Config.ghastScale();

        if (Config.usePacketColliders()) {
            List<PacketColliderGhast> packetList = PACKET_COLLIDERS.computeIfAbsent(
                    doorUid,
                    k -> Collections.synchronizedList(new ArrayList<>(doorBlocks.size()))
            );
            List<String> teamEntries = Collections.synchronizedList(new ArrayList<>(newlyReadyBlocks.size()));

            for (ReadyBlock ready : newlyReadyBlocks) {
                MyBlockData blockData = ready.blockData();
                Entity fBlock = ready.fBlock();
                boolean logThisBlock = (tipBlock != null && fBlock == tipBlock);
                if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                    Location blockBottomCenter = toBlockBottomCenter(fBlock.getLocation());
                    PacketColliderGhast pc = new PacketColliderGhast(
                            doorUid,
                            blockBottomCenter,
                            unitScale,
                            fBlock,
                            blockData,
                            null,
                            null,
                            0.0,
                            new Vector(0, 0, 0),
                            logThisBlock
                    );
                    packetList.add(pc);
                    if (Config.useGhastCollisionTeam()) {
                        teamEntries.add(pc.getTeamEntry());
                    }
                    pc.start();
                } else {
                    fBlock.getScheduler().run(PLUGIN, task -> {
                        if (!fBlock.isValid() || !ACTIVE_DOORS.contains(doorUid) || !PACKET_COLLIDERS.containsKey(doorUid)) {
                            return;
                        }
                        Location blockBottomCenter = toBlockBottomCenter(fBlock.getLocation());
                        PacketColliderGhast pc = new PacketColliderGhast(
                                doorUid,
                                blockBottomCenter,
                                unitScale,
                                fBlock,
                                blockData,
                                null,
                                null,
                                0.0,
                                new Vector(0, 0, 0),
                                logThisBlock
                        );
                        packetList.add(pc);
                        if (Config.useGhastCollisionTeam()) {
                            ColliderGhast.addEntriesToCollisionTeam(List.of(pc.getTeamEntry()), false);
                        }
                        pc.start();
                    }, null);
                }
            }

            if (allBlocksReady
                    && doorType == DoorType.DRAWBRIDGE
                    && Config.ghastDrawbridgeSubdivisions() > 1
                    && SUBDIVISIONS_ADDED.add(doorUid)) {
                addPacketDrawbridgeSubdivisions(doorUid, door, doorBlocks, unitScale, packetList, teamEntries);
            }

            if (Config.useGhastCollisionTeam()) {
                synchronized (teamEntries) {
                    if (!teamEntries.isEmpty()) {
                        ColliderGhast.addEntriesToCollisionTeam(teamEntries, false);
                    }
                }
            }
            return;
        }

        List<ColliderGhast> syncedList = COLLIDERS.computeIfAbsent(
                doorUid,
                k -> Collections.synchronizedList(new ArrayList<>(doorBlocks.size()))
        );

        for (Entity fBlock : newlyReadyFBlocks) {
            boolean logThisBlock = (tipBlock != null && fBlock == tipBlock);
            if (Bukkit.isOwnedByCurrentRegion(fBlock)) {
                Location blockBottomCenter = toBlockBottomCenter(fBlock.getLocation());
                ColliderGhast collider = new ColliderGhast(
                        blockBottomCenter,
                        unitScale,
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
                            unitScale,
                            fBlock,
                            new Vector(0, 0, 0),
                            logThisBlock
                    );
                    syncedList.add(collider);
                    collider.spawnAndStart();
                }, null);
            }
        }

        if (allBlocksReady
                && doorType == DoorType.DRAWBRIDGE
                && Config.ghastDrawbridgeSubdivisions() > 1
                && SUBDIVISIONS_ADDED.add(doorUid)) {
            addDrawbridgeSubdivisions(door, doorBlocks, unitScale, syncedList);
        }
    }

    private void addPacketDrawbridgeSubdivisions(
            long doorUid,
            @NotNull Door door,
            @NotNull List<MyBlockData> doorBlocks,
            double unitScale,
            @NotNull List<PacketColliderGhast> packetList,
            @NotNull List<String> teamEntries
    ) {
        int subdivisions = Config.ghastDrawbridgeSubdivisions();
        if (subdivisions <= 1) {
            return;
        }
        World world = door.getMinimum().getWorld();
        if (world == null) {
            return;
        }

        Map<CellKey, MyBlockData> blockGrid = new HashMap<>(doorBlocks.size());
        for (MyBlockData blockData : doorBlocks) {
            Entity fBlock = blockData.getFBlock();
            if (fBlock == null) {
                continue;
            }
            int bx = (int) Math.floor(blockData.getStartX());
            int by = (int) Math.floor(blockData.getStartY());
            int bz = (int) Math.floor(blockData.getStartZ());
            blockGrid.put(new CellKey(bx, by, bz), blockData);
        }

        if (blockGrid.size() < 2) {
            return;
        }

        int pairsX = countPairs(blockGrid, 1, 0, 0);
        int pairsY = countPairs(blockGrid, 0, 1, 0);
        int pairsZ = countPairs(blockGrid, 0, 0, 1);

        int lenDx = 0;
        int lenDy = 0;
        int lenDz = 0;
        if (!door.isOpen() && pairsY > 0) {
            lenDy = 1;
        } else {
            DoorDirection engSide = door.getEngSide();
            if (engSide == null) {
                engSide = door.getLookingDir();
            }
            boolean hingeNS = (engSide == DoorDirection.NORTH || engSide == DoorDirection.SOUTH);
            if (hingeNS) {
                if (pairsZ > 0 || pairsX == 0) {
                    lenDz = 1;
                } else {
                    lenDx = 1;
                }
            } else {
                if (pairsX > 0 || pairsZ == 0) {
                    lenDx = 1;
                } else {
                    lenDz = 1;
                }
            }
        }

        if (countPairs(blockGrid, lenDx, lenDy, lenDz) == 0) {
            return;
        }

        for (Map.Entry<CellKey, MyBlockData> entry : blockGrid.entrySet()) {
            CellKey key = entry.getKey();
            MyBlockData blockDataA = entry.getValue();
            MyBlockData blockDataB = blockGrid.get(new CellKey(key.x() + lenDx, key.y() + lenDy, key.z() + lenDz));
            if (blockDataB == null) {
                continue;
            }
            Entity fBlockA = blockDataA.getFBlock();
            Entity fBlockB = blockDataB.getFBlock();
            if (fBlockA == null || fBlockB == null) {
                continue;
            }

            double ax = key.x() + 0.5;
            double ay = key.y();
            double az = key.z() + 0.5;
            double bx = key.x() + lenDx + 0.5;
            double by = key.y() + lenDy;
            double bz = key.z() + lenDz + 0.5;

            double unitBoxHeight = 4.0 * unitScale;
            double subScale = Math.max(0.0625, unitScale * 0.62);
            double subBoxHeight = 4.0 * subScale;
            Vector subTopOffset = new Vector(0.0, unitBoxHeight - subBoxHeight, 0.0);

            for (int s = 1; s < subdivisions; s++) {
                double weight = (double) s / subdivisions;
                double wA = 1.0 - weight;
                Location spawnMid = new Location(
                        world,
                        ax * wA + bx * weight,
                        (ay * wA + by * weight) + subTopOffset.getY(),
                        az * wA + bz * weight,
                        0.0f,
                        0.0f
                );
                PacketColliderGhast midCollider = new PacketColliderGhast(
                        doorUid,
                        spawnMid,
                        subScale,
                        fBlockA,
                        blockDataA,
                        fBlockB,
                        blockDataB,
                        weight,
                        subTopOffset,
                        false
                );
                packetList.add(midCollider);
                teamEntries.add(midCollider.getTeamEntry());
                if (Bukkit.isOwnedByCurrentRegion(fBlockA)) {
                    midCollider.start();
                } else {
                    SchedulerUtil.runOnEntity(PLUGIN, fBlockA, midCollider::start);
                }
            }
        }
    }

    private void addDrawbridgeSubdivisions(
            @NotNull Door door,
            @NotNull List<MyBlockData> doorBlocks,
            double unitScale,
            @NotNull List<ColliderGhast> syncedList
    ) {
        int subdivisions = Config.ghastDrawbridgeSubdivisions();
        if (subdivisions <= 1) {
            return;
        }
        World world = door.getMinimum().getWorld();
        if (world == null) {
            return;
        }

        Map<CellKey, Entity> blockGrid = new HashMap<>(doorBlocks.size());
        for (MyBlockData blockData : doorBlocks) {
            Entity fBlock = blockData.getFBlock();
            if (fBlock == null) {
                continue;
            }
            int bx = (int) Math.floor(blockData.getStartX());
            int by = (int) Math.floor(blockData.getStartY());
            int bz = (int) Math.floor(blockData.getStartZ());
            blockGrid.put(new CellKey(bx, by, bz), fBlock);
        }

        if (blockGrid.size() < 2) {
            return;
        }

        int pairsX = countPairs(blockGrid, 1, 0, 0);
        int pairsY = countPairs(blockGrid, 0, 1, 0);
        int pairsZ = countPairs(blockGrid, 0, 0, 1);

        int lenDx = 0;
        int lenDy = 0;
        int lenDz = 0;
        if (!door.isOpen() && pairsY > 0) {
            lenDy = 1;
        } else {
            DoorDirection engSide = door.getEngSide();
            if (engSide == null) {
                engSide = door.getLookingDir();
            }
            boolean hingeNS = (engSide == DoorDirection.NORTH || engSide == DoorDirection.SOUTH);
            if (hingeNS) {
                if (pairsZ > 0 || pairsX == 0) {
                    lenDz = 1;
                } else {
                    lenDx = 1;
                }
            } else {
                if (pairsX > 0 || pairsZ == 0) {
                    lenDx = 1;
                } else {
                    lenDz = 1;
                }
            }
        }

        if (countPairs(blockGrid, lenDx, lenDy, lenDz) == 0) {
            return;
        }

        for (Map.Entry<CellKey, Entity> entry : blockGrid.entrySet()) {
            CellKey key = entry.getKey();
            Entity fBlockA = entry.getValue();
            Entity fBlockB = blockGrid.get(new CellKey(key.x() + lenDx, key.y() + lenDy, key.z() + lenDz));
            if (fBlockB == null) {
                continue;
            }

            double ax = key.x() + 0.5;
            double ay = key.y();
            double az = key.z() + 0.5;
            double bx = key.x() + lenDx + 0.5;
            double by = key.y() + lenDy;
            double bz = key.z() + lenDz + 0.5;

            for (int s = 1; s < subdivisions; s++) {
                double weight = (double) s / subdivisions;
                double wA = 1.0 - weight;
                Location spawnMid = new Location(
                        world,
                        ax * wA + bx * weight,
                        ay * wA + by * weight,
                        az * wA + bz * weight,
                        0.0f,
                        0.0f
                );
                ColliderGhast midCollider = new ColliderGhast(
                        spawnMid,
                        unitScale,
                        fBlockA,
                        fBlockB,
                        weight,
                        new Vector(0, 0, 0),
                        false
                );
                syncedList.add(midCollider);
                SchedulerUtil.runOnRegion(PLUGIN, spawnMid, midCollider::spawnAndStart);
            }
        }
    }

    private static int countPairs(@NotNull Map<CellKey, ?> grid, int dx, int dy, int dz) {
        int count = 0;
        for (CellKey key : grid.keySet()) {
            if (grid.containsKey(new CellKey(key.x() + dx, key.y() + dy, key.z() + dz))) {
                count++;
            }
        }
        return count;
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

        double unitScale = Config.ghastScale();
        for (BlockCell cell : remaining.values()) {
            result.add(new ColliderGhast(
                    cell.loc(),
                    unitScale,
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

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        Player player = event.getPlayer();
        if (Config.usePacketColliders() || Config.useGhastCollisionTeam()) {
            ColliderGhast.ensureCollisionTeamExistsForPlayer(player);
        }
        if (Config.useGhastCollisionTeam()) {
            ColliderGhast.addEntityToCollisionTeam(player);
        }
        PacketColliderGhast.updatePlayerPos(player);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(@NotNull PlayerMoveEvent event) {
        if ((event.hasChangedBlock() || event.getFrom().distanceSquared(event.getTo()) > 0.25)) {
            PacketColliderGhast.updatePlayerPos(event.getPlayer().getUniqueId(), event.getTo());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(@NotNull PlayerTeleportEvent event) {
        PacketColliderGhast.updatePlayerPos(event.getPlayer().getUniqueId(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(@NotNull PlayerChangedWorldEvent event) {
        PacketColliderGhast.updatePlayerPos(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        PacketColliderGhast.removePlayerPos(uuid);
        PacketColliderGhast.clearPlayerTeamState(uuid);
    }

    public void shutdown() {
        ACTIVE_DOORS.clear();
        INITIALIZED_BLOCKS.clear();
        SUBDIVISIONS_ADDED.clear();
        CLOSING_DRAWBRIDGES.clear();
        for (ScheduledTask task : INIT_TASKS.values()) {
            task.cancel();
        }
        INIT_TASKS.clear();

        for (List<PacketColliderGhast> packetColliders : PACKET_COLLIDERS.values()) {
            List<PacketColliderGhast> snapshot;
            synchronized (packetColliders) {
                snapshot = new ArrayList<>(packetColliders);
            }
            List<String> entries = new ArrayList<>(snapshot.size());
            for (PacketColliderGhast pc : snapshot) {
                if (Config.useGhastCollisionTeam()) {
                    entries.add(pc.getTeamEntry());
                }
                pc.stopAndDestroy();
            }
            if (!entries.isEmpty()) {
                ColliderGhast.removeEntriesFromCollisionTeam(entries, false);
            }
        }
        PACKET_COLLIDERS.clear();
        PacketColliderGhast.clearPlayerPositions();
        PacketColliderGhast.clearAllPlayerTeamStates();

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
