package net.bonn2.bigdoorsphysics.util;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.ghastmethod.PacketColliderGhast;
import nl.pim16aap2.bigDoors.Door;
import nl.pim16aap2.bigDoors.reflection.BukkitReflectionUtil;
import nl.pim16aap2.bigDoors.util.DoorDirection;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class DoorPlayerPhysics implements Listener {

    public record ActiveColliderBox(
            double minX,
            double minY,
            double minZ,
            double maxX,
            double maxY,
            double maxZ,
            double dx,
            double dy,
            double dz
    ) {
    }

    public enum RotationPlane {
        YZ,
        XY,
        XZ
    }

    public record RotationStep(
            RotationPlane plane,
            double pivotX,
            double pivotY,
            double pivotZ,
            double deltaAngle
    ) {
        public Vector computeDeltaAt(@NotNull Location point) {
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

    private static final class DoorPhysicsState {
        final long doorUid;
        final DoorType doorType;
        final CollisionMethod method;
        final boolean isDrawbridge;
        final boolean isClosingDrawbridge;
        final String worldName;
        final double centerX;
        final double centerY;
        final double centerZ;
        final double activeRadiusSq;
        final @Nullable RotationPlane rotationPlane;
        final double pivotX;
        final double pivotY;
        final double pivotZ;
        final Map<Object, ActiveColliderBox> boxes = new ConcurrentHashMap<>();
        volatile @Nullable RotationStep rotationStep;
        volatile boolean ending = false;

        DoorPhysicsState(
                long doorUid,
                @NotNull Door door,
                @NotNull CollisionMethod method,
                boolean isClosingDrawbridge
        ) {
            this.doorUid = doorUid;
            this.doorType = door.getType();
            this.method = method;
            this.isDrawbridge = (doorType == DoorType.DRAWBRIDGE);
            this.isClosingDrawbridge = isClosingDrawbridge;

            Location min = door.getMinimum();
            Location max = door.getMaximum();
            World world = min.getWorld();
            this.worldName = world != null ? world.getName() : "";
            this.centerX = (min.getX() + max.getX() + 1.0) * 0.5;
            this.centerY = (min.getY() + max.getY() + 1.0) * 0.5;
            this.centerZ = (min.getZ() + max.getZ() + 1.0) * 0.5;

            double spanX = Math.abs(max.getX() - min.getX()) + 1.0;
            double spanY = Math.abs(max.getY() - min.getY()) + 1.0;
            double spanZ = Math.abs(max.getZ() - min.getZ()) + 1.0;
            double maxSpan = Math.max(spanX, Math.max(spanY, spanZ)) + 8.0;
            this.activeRadiusSq = maxSpan * maxSpan;

            Location engine = door.getEngine();
            if ((doorType == DoorType.DRAWBRIDGE || doorType == DoorType.DOOR) && engine != null) {
                this.pivotX = engine.getBlockX() + 0.5;
                this.pivotY = engine.getBlockY();
                this.pivotZ = engine.getBlockZ() + 0.5;
                if (doorType == DoorType.DOOR) {
                    this.rotationPlane = RotationPlane.XZ;
                } else {
                    DoorDirection engSide = door.getEngSide();
                    if (engSide == null) {
                        engSide = door.getLookingDir();
                    }
                    boolean ns = (engSide == DoorDirection.NORTH || engSide == DoorDirection.SOUTH);
                    this.rotationPlane = ns ? RotationPlane.YZ : RotationPlane.XY;
                }
            } else {
                this.pivotX = centerX;
                this.pivotY = centerY;
                this.pivotZ = centerZ;
                this.rotationPlane = null;
            }
        }
    }

    private static final class PlayerMotionState {
        double prevY;
        double lastSentLiftY;
        boolean initialized;
    }

    private static final Map<Long, DoorPhysicsState> ACTIVE_DOORS = new ConcurrentHashMap<>();
    private static final Map<UUID, ScheduledTask> PLAYER_TASKS = new ConcurrentHashMap<>();
    private static final Map<UUID, Double> SAVED_STEP_HEIGHTS = new ConcurrentHashMap<>();
    private static final Map<UUID, PlayerMotionState> MOTION_STATES = new ConcurrentHashMap<>();

    public static void registerDoor(
            long doorUid,
            @NotNull Door door,
            @NotNull CollisionMethod method,
            boolean isClosingDrawbridge
    ) {
        DoorPhysicsState state = new DoorPhysicsState(doorUid, door, method, isClosingDrawbridge);
        ACTIVE_DOORS.put(doorUid, state);
        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            ensurePlayerTask(player);
        }
    }

    public static void updateColliderBox(long doorUid, @NotNull Object key, @NotNull ActiveColliderBox box) {
        DoorPhysicsState state = ACTIVE_DOORS.get(doorUid);
        if (state != null) {
            state.boxes.put(key, box);
        }
    }

    public static void setRotationStep(long doorUid, @Nullable RotationStep step) {
        DoorPhysicsState state = ACTIVE_DOORS.get(doorUid);
        if (state != null) {
            state.rotationStep = step;
        }
    }

    public static @Nullable RotationPlane getRotationPlane(long doorUid) {
        DoorPhysicsState state = ACTIVE_DOORS.get(doorUid);
        return state != null ? state.rotationPlane : null;
    }

    public static double[] getPivot(long doorUid) {
        DoorPhysicsState state = ACTIVE_DOORS.get(doorUid);
        if (state == null) {
            return null;
        }
        return new double[]{state.pivotX, state.pivotY, state.pivotZ};
    }

    public static void markDoorEnding(long doorUid) {
        DoorPhysicsState state = ACTIVE_DOORS.get(doorUid);
        if (state != null) {
            state.ending = true;
        }
    }

    public static void unregisterDoor(long doorUid) {
        ACTIVE_DOORS.remove(doorUid);
    }

    public static void ensurePlayerTask(@NotNull Player player) {
        if (ACTIVE_DOORS.isEmpty() || !player.isOnline()) {
            return;
        }
        UUID uuid = player.getUniqueId();
        if (PLAYER_TASKS.containsKey(uuid)) {
            return;
        }
        ScheduledTask task = player.getScheduler().runAtFixedRate(
                PLUGIN,
                scheduled -> tickPlayer(player, scheduled),
                () -> cleanupPlayerState(uuid),
                1L,
                1L
        );
        if (task != null) {
            ScheduledTask previous = PLAYER_TASKS.putIfAbsent(uuid, task);
            if (previous != null) {
                task.cancel();
            }
        }
    }

    private static void tickPlayer(@NotNull Player player, @NotNull ScheduledTask task) {
        UUID uuid = player.getUniqueId();
        if (!player.isOnline() || ACTIVE_DOORS.isEmpty()) {
            restoreStepHeight(player);
            MOTION_STATES.remove(uuid);
            PLAYER_TASKS.remove(uuid, task);
            task.cancel();
            return;
        }

        Location playerLoc = player.getLocation();
        World world = playerLoc.getWorld();
        if (world == null) {
            return;
        }
        PacketColliderGhast.updatePlayerPos(uuid, playerLoc);
        String worldName = world.getName();
        double px = playerLoc.getX();
        double py = playerLoc.getY();
        double pz = playerLoc.getZ();

        boolean nearAnyDoor = false;
        boolean nearAnyDrawbridge = false;

        DoorPhysicsState bestShulkerDoor = null;
        ActiveColliderBox bestShulkerBox = null;
        double bestShulkerTopY = -Double.MAX_VALUE;

        ActiveColliderBox bestRisingGhastBox = null;
        double bestRisingGhastTopY = -Double.MAX_VALUE;

        double bestPushX = 0.0;
        double bestPushZ = 0.0;
        double bestPushDistSq = 0.0;

        for (DoorPhysicsState door : ACTIVE_DOORS.values()) {
            if (!door.worldName.equals(worldName)) {
                continue;
            }
            double dcx = px - door.centerX;
            double dcy = py - door.centerY;
            double dcz = pz - door.centerZ;
            if ((dcx * dcx + dcy * dcy + dcz * dcz) > door.activeRadiusSq) {
                continue;
            }

            nearAnyDoor = true;
            if (door.isDrawbridge) {
                nearAnyDrawbridge = true;
            }

            if (door.ending) {
                continue;
            }

            for (ActiveColliderBox box : door.boxes.values()) {
                if (px < box.minX() - 0.35 || px > box.maxX() + 0.35
                        || pz < box.minZ() - 0.35 || pz > box.maxZ() + 0.35) {
                    continue;
                }

                if (door.method == CollisionMethod.HAPPY_GHAST) {
                    boolean rising = box.dy() > 0.0005 || (door.isClosingDrawbridge && box.dy() >= 0.0);
                    if (!rising) {
                        continue;
                    }
                    if (px < box.minX() - 0.15 || px > box.maxX() + 0.15
                            || pz < box.minZ() - 0.15 || pz > box.maxZ() + 0.15) {
                        continue;
                    }
                    double dy = Math.max(0.0, box.dy());
                    if (py >= box.maxY() - 0.28 && py < box.maxY() + dy * 0.25 - 0.015) {
                        if (box.maxY() >= bestRisingGhastTopY) {
                            bestRisingGhastTopY = box.maxY();
                            bestRisingGhastBox = box;
                        }
                    }
                } else if (door.method == CollisionMethod.SHULKER) {
                    if (py >= box.minY() + 0.05 && py <= box.maxY() + Math.max(0.0, box.dy()) + 0.22) {
                        if (box.maxY() >= bestShulkerTopY) {
                            bestShulkerTopY = box.maxY();
                            bestShulkerBox = box;
                            bestShulkerDoor = door;
                        }
                    } else if (py < box.maxY() - 0.12
                            && (py + 1.75) > box.minY() + 0.05
                            && ((box.dx() * box.dx()) + (box.dz() * box.dz())) > 0.000025) {
                        double pMinX = px - 0.28;
                        double pMaxX = px + 0.28;
                        double pMinZ = pz - 0.28;
                        double pMaxZ = pz + 0.28;
                        if (pMaxX > box.minX() + 0.02 && pMinX < box.maxX() - 0.02
                                && pMaxZ > box.minZ() + 0.02 && pMinZ < box.maxZ() - 0.02) {
                            double pushNegX = box.minX() - pMaxX - 0.02;
                            double pushPosX = box.maxX() - pMinX + 0.02;
                            double pushNegZ = box.minZ() - pMaxZ - 0.02;
                            double pushPosZ = box.maxZ() - pMinZ + 0.02;
                            double candX = Math.abs(pushNegX) < Math.abs(pushPosX) ? pushNegX : pushPosX;
                            double candZ = Math.abs(pushNegZ) < Math.abs(pushPosZ) ? pushNegZ : pushPosZ;
                            double stepX = 0.0;
                            double stepZ = 0.0;
                            if (Math.abs(box.dx()) > 1e-4 && Math.signum(candX) == Math.signum(box.dx()) && Math.abs(candX) <= 0.65) {
                                stepX = candX;
                            } else if (Math.abs(box.dz()) > 1e-4 && Math.signum(candZ) == Math.signum(box.dz()) && Math.abs(candZ) <= 0.65) {
                                stepZ = candZ;
                            } else if (Math.abs(candX) < Math.abs(candZ)) {
                                stepX = candX;
                            } else {
                                stepZ = candZ;
                            }
                            double lenSq = stepX * stepX + stepZ * stepZ;
                            if (lenSq > bestPushDistSq && lenSq <= 0.65 * 0.65) {
                                bestPushDistSq = lenSq;
                                bestPushX = stepX;
                                bestPushZ = stepZ;
                            }
                        }
                    }
                }
            }
        }

        if (nearAnyDrawbridge && Config.drawbridgeStepHeight() > 0.6) {
            applyStepHeight(player, Config.drawbridgeStepHeight());
        } else {
            restoreStepHeight(player);
        }

        if (!nearAnyDoor) {
            MOTION_STATES.remove(uuid);
            return;
        }

        try {
            BukkitReflectionUtil.resetFlyingCounters(player);
        } catch (Throwable ignored) {
        }

        PlayerMotionState motion = MOTION_STATES.computeIfAbsent(uuid, k -> new PlayerMotionState());
        double actualClientDy = 0.0;
        if (motion.initialized) {
            actualClientDy = (py - motion.prevY) - motion.lastSentLiftY;
        }
        motion.prevY = py;
        motion.lastSentLiftY = 0.0;
        motion.initialized = true;

        boolean jumpingUp = !player.isOnGround() && actualClientDy > 0.16;
        if (jumpingUp || !Config.usePacketColliders()) {
            return;
        }

        if (bestRisingGhastBox != null && Config.drawbridgeRisingLift()) {
            double dy = Math.max(0.0, bestRisingGhastBox.dy());
            double targetFeetY = bestRisingGhastBox.maxY() + dy * 0.25 + 0.002;
            if (py < targetFeetY - 0.015) {
                double liftY = Math.max(0.002, Math.min(0.35, targetFeetY - py));
                RelativeTeleportUtil.sendRelativeOffset(player, 0.0, liftY, 0.0);
                motion.lastSentLiftY = liftY;
            }
        } else if (bestShulkerBox != null && bestShulkerDoor != null && Config.movePlayerWithShulker()) {
            double dy = bestShulkerBox.dy();
            boolean shouldCarry = player.isOnGround() || (dy > 0.0005 && py <= bestShulkerBox.maxY() + dy + 0.02);
            if (shouldCarry) {
                Vector horiz = (bestShulkerDoor.rotationStep != null)
                        ? bestShulkerDoor.rotationStep.computeDeltaAt(playerLoc)
                        : new Vector(bestShulkerBox.dx(), dy, bestShulkerBox.dz());
                double carryY;
                if (dy > 0.0005 || py < bestShulkerBox.maxY()) {
                    double targetFeetY = bestShulkerBox.maxY() + Math.min(0.04, 0.25 * Math.max(0.0, dy)) + 0.002;
                    carryY = (py < targetFeetY) ? Math.min(0.55, targetFeetY - py) : 0.0;
                } else {
                    carryY = horiz.getY();
                }
                double carryX = horiz.getX();
                double carryZ = horiz.getZ();
                if ((carryX * carryX + carryY * carryY + carryZ * carryZ) > 1e-8) {
                    RelativeTeleportUtil.sendRelativeOffset(player, carryX, carryY, carryZ);
                    motion.lastSentLiftY = Math.max(0.0, carryY);
                }
            }
        } else if (bestPushDistSq > 1e-6) {
            RelativeTeleportUtil.sendRelativeOffset(player, bestPushX, 0.0, bestPushZ);
        }
    }

    /**
     * Nudges any player standing near a finished door safely onto the newly placed solid block
     * on the player's own Folia scheduler if their feet ended slightly inside it.
     */
    public static void resolveEndingClippingForDoor(@NotNull Door door) {
        if (!Config.correctEndingClipping()) {
            return;
        }
        Location min = door.getMinimum();
        Location max = door.getMaximum();
        World world = min.getWorld();
        if (world == null) {
            return;
        }
        String worldName = world.getName();
        double minX = Math.min(min.getX(), max.getX()) - 2.0;
        double maxX = Math.max(min.getX(), max.getX()) + 3.0;
        double minY = Math.min(min.getY(), max.getY()) - 2.0;
        double maxY = Math.max(min.getY(), max.getY()) + 3.0;
        double minZ = Math.min(min.getZ(), max.getZ()) - 2.0;
        double maxZ = Math.max(min.getZ(), max.getZ()) + 3.0;

        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            player.getScheduler().run(PLUGIN, task -> {
                if (!player.isOnline()) {
                    return;
                }
                Location loc = player.getLocation();
                if (loc.getWorld() == null || !loc.getWorld().getName().equals(worldName)) {
                    return;
                }
                double px = loc.getX();
                double py = loc.getY();
                double pz = loc.getZ();
                if (px < minX || px > maxX || py < minY || py > maxY || pz < minZ || pz > maxZ) {
                    return;
                }
                int bx = loc.getBlockX();
                int by = loc.getBlockY();
                int bz = loc.getBlockZ();
                double safeTopY = -Double.MAX_VALUE;
                for (int checkY = by; checkY <= by + 2; checkY++) {
                    if (world.getBlockAt(bx, checkY, bz).getType().isSolid()) {
                        safeTopY = Math.max(safeTopY, checkY + 1.0);
                    }
                }
                if (safeTopY > py && (safeTopY - py) <= 1.25) {
                    double lift = (safeTopY - py) + Config.playerSunkenIntoShulkerYExtra();
                    if (Config.usePacketColliders()) {
                        RelativeTeleportUtil.sendRelativeOffset(player, 0.0, lift, 0.0);
                    } else {
                        player.teleportAsync(loc.add(0.0, lift, 0.0));
                    }
                } else if (world.getBlockAt(bx, by, bz).getType().isSolid()
                        || world.getBlockAt(bx, by + 1, bz).getType().isSolid()) {
                    double[] offsets = {1.0, 0.0, -1.0, 0.0, 0.0, 1.0, 0.0, -1.0};
                    double bestMoveX = 0.0;
                    double bestMoveZ = 0.0;
                    double bestScore = Double.MAX_VALUE;
                    for (int i = 0; i < offsets.length; i += 2) {
                        int tx = bx + (int) offsets[i];
                        int tz = bz + (int) offsets[i + 1];
                        if (!world.getBlockAt(tx, by, tz).getType().isSolid()
                                && !world.getBlockAt(tx, by + 1, tz).getType().isSolid()) {
                            double targetCenterX = tx + 0.5;
                            double targetCenterZ = tz + 0.5;
                            double dx = targetCenterX - px;
                            double dz = targetCenterZ - pz;
                            double dSq = dx * dx + dz * dz;
                            if (dSq < bestScore) {
                                bestScore = dSq;
                                bestMoveX = dx;
                                bestMoveZ = dz;
                            }
                        }
                    }
                    if (bestScore < Double.MAX_VALUE) {
                        if (Config.usePacketColliders()) {
                            RelativeTeleportUtil.sendRelativeOffset(player, bestMoveX, 0.0, bestMoveZ);
                        } else {
                            player.teleportAsync(loc.add(bestMoveX, 0.0, bestMoveZ));
                        }
                    }
                }
            }, null);
        }
    }

    private static void applyStepHeight(@NotNull Player player, double targetStepHeight) {
        AttributeInstance attr = player.getAttribute(Attribute.STEP_HEIGHT);
        if (attr == null) {
            return;
        }
        SAVED_STEP_HEIGHTS.computeIfAbsent(player.getUniqueId(), id -> attr.getBaseValue());
        if (Math.abs(attr.getBaseValue() - targetStepHeight) > 1e-4) {
            attr.setBaseValue(targetStepHeight);
        }
    }

    private static void restoreStepHeight(@NotNull Player player) {
        Double original = SAVED_STEP_HEIGHTS.remove(player.getUniqueId());
        if (original == null) {
            return;
        }
        AttributeInstance attr = player.getAttribute(Attribute.STEP_HEIGHT);
        if (attr != null) {
            attr.setBaseValue(original);
        }
    }

    private static void cleanupPlayerState(@NotNull UUID uuid) {
        PLAYER_TASKS.remove(uuid);
        SAVED_STEP_HEIGHTS.remove(uuid);
        MOTION_STATES.remove(uuid);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        PacketColliderGhast.updatePlayerPos(event.getPlayer());
        ensurePlayerTask(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(@NotNull PlayerMoveEvent event) {
        if (!ACTIVE_DOORS.isEmpty()) {
            PacketColliderGhast.updatePlayerPos(event.getPlayer().getUniqueId(), event.getTo());
            ensurePlayerTask(event.getPlayer());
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
        Player player = event.getPlayer();
        UUID uuid = player.getUniqueId();
        ScheduledTask task = PLAYER_TASKS.remove(uuid);
        if (task != null) {
            task.cancel();
        }
        restoreStepHeight(player);
        MOTION_STATES.remove(uuid);
    }

    public void shutdown() {
        ACTIVE_DOORS.clear();
        for (ScheduledTask task : PLAYER_TASKS.values()) {
            task.cancel();
        }
        PLAYER_TASKS.clear();
        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            player.getScheduler().run(PLUGIN, t -> restoreStepHeight(player), null);
        }
        SAVED_STEP_HEIGHTS.clear();
        MOTION_STATES.clear();
    }
}
