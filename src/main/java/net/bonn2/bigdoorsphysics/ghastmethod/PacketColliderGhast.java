package net.bonn2.bigdoorsphysics.ghastmethod;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class PacketColliderGhast {

    private static final double VIEW_DISTANCE_SQ = 64.0 * 64.0;
    private static final double CULL_DISTANCE_SQ = 72.0 * 72.0;
    private static final double MAX_LEAD_DELTA_SQ = 4.0;

    public record PlayerPos(String worldName, double x, double y, double z) {
    }

    private static final Map<UUID, PlayerPos> PLAYER_POSITIONS = new ConcurrentHashMap<>();

    private final long doorUid;
    private final Location spawnLocation;
    private final double scale;
    private final double boxSize;
    private final double halfSize;
    private final @Nullable MyBlockData anchorBlockData;
    private final @Nullable MyBlockData secondAnchorBlockData;
    private volatile Entity anchorBlock;
    private volatile @Nullable Entity secondAnchorBlock;
    private final double secondAnchorWeight;
    private final Vector anchorOffset;
    private final boolean logCloseError;
    private final int entityId;
    private final UUID entityUuid;
    private final Set<UUID> viewers = ConcurrentHashMap.newKeySet();
    private final AtomicInteger tickCounter = new AtomicInteger(0);

    private volatile ScheduledTask tickTask;
    private volatile Location prevAnchorLoc;
    private volatile Vector3d lastSentPos;
    private volatile boolean stopped = false;

    public PacketColliderGhast(
            long doorUid,
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @Nullable Entity secondAnchorBlock,
            double secondAnchorWeight,
            @NotNull Vector anchorOffset,
            boolean logCloseError
    ) {
        this(doorUid, spawnLocation, scale, anchorBlock, null, secondAnchorBlock, null, secondAnchorWeight, anchorOffset, logCloseError);
    }

    public PacketColliderGhast(
            long doorUid,
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @Nullable MyBlockData anchorBlockData,
            @Nullable Entity secondAnchorBlock,
            @Nullable MyBlockData secondAnchorBlockData,
            double secondAnchorWeight,
            @NotNull Vector anchorOffset,
            boolean logCloseError
    ) {
        this.doorUid = doorUid;
        this.spawnLocation = spawnLocation.clone();
        this.scale = scale;
        this.boxSize = 4.0 * scale;
        this.halfSize = boxSize * 0.5;
        this.anchorBlock = anchorBlock;
        this.anchorBlockData = anchorBlockData;
        this.secondAnchorBlock = secondAnchorBlock;
        this.secondAnchorBlockData = secondAnchorBlockData;
        this.secondAnchorWeight = secondAnchorWeight;
        this.anchorOffset = anchorOffset.clone();
        this.logCloseError = logCloseError;
        this.entityId = SpigotReflectionUtil.generateEntityId();
        this.entityUuid = UUID.randomUUID();
    }

    public static void updatePlayerPos(@NotNull Player player) {
        Location loc = player.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        PLAYER_POSITIONS.put(
                player.getUniqueId(),
                new PlayerPos(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ())
        );
    }

    public static void updatePlayerPos(@NotNull UUID uuid, @NotNull Location loc) {
        if (loc.getWorld() == null) {
            return;
        }
        PLAYER_POSITIONS.put(uuid, new PlayerPos(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ()));
    }

    public static void removePlayerPos(@NotNull UUID uuid) {
        PLAYER_POSITIONS.remove(uuid);
    }

    public static @Nullable PlayerPos getPlayerPos(@NotNull UUID uuid) {
        return PLAYER_POSITIONS.get(uuid);
    }

    public static void clearPlayerPositions() {
        PLAYER_POSITIONS.clear();
    }

    public static void clearPlayerTeamState(@NotNull UUID uuid) {
    }

    public static void clearAllPlayerTeamStates() {
    }

    public int getEntityId() {
        return entityId;
    }

    public @NotNull String getTeamEntry() {
        return entityUuid.toString();
    }

    public void start() {
        if (stopped) {
            return;
        }
        double yBias = Config.ghastTopYBias();
        Location initial = yBias != 0.0
                ? spawnLocation.clone().add(0.0, yBias, 0.0)
                : spawnLocation.clone();

        Vector3d initVec = new Vector3d(initial.getX(), initial.getY(), initial.getZ());
        this.lastSentPos = initVec;

        World world = initial.getWorld();
        if (world != null) {
            DoorPlayerPhysics.updateColliderBox(
                    doorUid,
                    entityUuid,
                    new DoorPlayerPhysics.ActiveColliderBox(
                            initVec.getX() - halfSize,
                            initVec.getY(),
                            initVec.getZ() - halfSize,
                            initVec.getX() + halfSize,
                            initVec.getY() + boxSize,
                            initVec.getZ() + halfSize,
                            0.0,
                            0.0,
                            0.0
                    )
            );
            syncViewers(world.getName(), initVec, false);
        }

        scheduleTickTask(this.anchorBlock);
    }

    private void scheduleTickTask(@NotNull Entity anchor) {
        if (stopped) {
            return;
        }
        ScheduledTask task = anchor.getScheduler().runAtFixedRate(
                PLUGIN,
                scheduled -> tick(anchor, scheduled),
                null,
                1L,
                1L
        );
        this.tickTask = task;
    }

    private void tick(@NotNull Entity currentAnchor, @NotNull ScheduledTask task) {
        if (stopped) {
            task.cancel();
            return;
        }
        if (!currentAnchor.isValid()) {
            Entity replacement = (anchorBlockData != null) ? anchorBlockData.getFBlock() : null;
            if (replacement != null && replacement != currentAnchor && replacement.isValid()) {
                this.anchorBlock = replacement;
                if (Bukkit.isOwnedByCurrentRegion(replacement)) {
                    updateFromAnchorLocation(replacement.getLocation());
                }
                task.cancel();
                scheduleTickTask(replacement);
                return;
            }
            task.cancel();
            return;
        }

        Entity second = this.secondAnchorBlock;
        if (second != null && !second.isValid() && secondAnchorBlockData != null) {
            Entity secondReplacement = secondAnchorBlockData.getFBlock();
            if (secondReplacement != null && secondReplacement.isValid()) {
                second = secondReplacement;
                this.secondAnchorBlock = secondReplacement;
            }
        }

        if (second == null) {
            updateFromAnchorLocation(currentAnchor.getLocation());
            return;
        }

        if (Bukkit.isOwnedByCurrentRegion(second)) {
            if (!second.isValid()) {
                return;
            }
            updateFromAnchorLocation(interpolateLocation(
                    currentAnchor.getLocation(),
                    second.getLocation(),
                    secondAnchorWeight
            ));
        } else {
            Location firstLoc = currentAnchor.getLocation();
            final Entity finalSecond = second;
            finalSecond.getScheduler().run(PLUGIN, secondTask -> {
                if (stopped || !finalSecond.isValid()) {
                    return;
                }
                updateFromAnchorLocation(interpolateLocation(
                        firstLoc,
                        finalSecond.getLocation(),
                        secondAnchorWeight
                ));
            }, null);
        }
    }

    private static @NotNull Location interpolateLocation(@NotNull Location a, @NotNull Location b, double weight) {
        double wA = 1.0 - weight;
        return new Location(
                a.getWorld(),
                a.getX() * wA + b.getX() * weight,
                a.getY() * wA + b.getY() * weight,
                a.getZ() * wA + b.getZ() * weight,
                0.0f,
                0.0f
        );
    }

    private void updateFromAnchorLocation(@NotNull Location anchorLoc) {
        if (stopped || anchorLoc.getWorld() == null) {
            return;
        }

        Vector delta = new Vector(0.0, 0.0, 0.0);
        Location prevAnchor = this.prevAnchorLoc;
        if (prevAnchor != null && prevAnchor.getWorld() == anchorLoc.getWorld()) {
            delta.setX(anchorLoc.getX() - prevAnchor.getX());
            delta.setY(anchorLoc.getY() - prevAnchor.getY());
            delta.setZ(anchorLoc.getZ() - prevAnchor.getZ());
            if (delta.lengthSquared() > MAX_LEAD_DELTA_SQ) {
                delta.zero();
            }
        }
        this.prevAnchorLoc = anchorLoc.clone();

        double yBias = Config.ghastTopYBias();
        Location baseLoc = anchorLoc.clone().add(anchorOffset);
        double baseX = baseLoc.getX();
        double baseY = baseLoc.getY() + yBias;
        double baseZ = baseLoc.getZ();

        DoorPlayerPhysics.updateColliderBox(
                doorUid,
                entityUuid,
                new DoorPlayerPhysics.ActiveColliderBox(
                        baseX - halfSize,
                        baseY,
                        baseZ - halfSize,
                        baseX + halfSize,
                        baseY + boxSize,
                        baseZ + halfSize,
                        delta.getX(),
                        delta.getY(),
                        delta.getZ()
                )
        );

        double lead = (Config.ghastLeadPrediction() || delta.getY() > 0.0005)
                ? Config.packetColliderLead()
                : 0.0;
        double sendX = baseX + delta.getX() * lead;
        double sendY = baseY + delta.getY() * lead;
        double sendZ = baseZ + delta.getZ() * lead;

        if (logCloseError) {
            int tick = tickCounter.incrementAndGet();
            PLUGIN.getLogger().info(String.format(
                    "[PacketDrawbridge CLOSE t=%d] base=(%.3f,%.3f,%.3f) send=(%.3f,%.3f,%.3f) delta=(%.4f,%.4f,%.4f)",
                    tick,
                    baseX, baseY, baseZ,
                    sendX, sendY, sendZ,
                    delta.getX(), delta.getY(), delta.getZ()
            ));
        }

        Vector3d nextVec = new Vector3d(sendX, sendY, sendZ);
        syncViewers(anchorLoc.getWorld().getName(), nextVec, true);
    }

    private void syncViewers(@NotNull String worldName, @NotNull Vector3d pos, boolean allowMovePacket) {
        Vector3d prev = this.lastSentPos;
        boolean moved = allowMovePacket && (prev == null || distSq(prev, pos) >= 1e-8);
        if (moved) {
            this.lastSentPos = pos;
        }

        WrapperPlayServerEntityPositionSync movePacket = moved
                ? new WrapperPlayServerEntityPositionSync(
                entityId,
                new EntityPositionData(pos, Vector3d.zero(), 0.0f, 0.0f),
                false
        )
                : null;

        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            if (!player.isOnline()) {
                continue;
            }
            UUID playerUuid = player.getUniqueId();
            PlayerPos playerPos = PLAYER_POSITIONS.get(playerUuid);
            if (playerPos == null && Bukkit.isOwnedByCurrentRegion(player)) {
                updatePlayerPos(player);
                playerPos = PLAYER_POSITIONS.get(playerUuid);
            }
            if (playerPos == null) {
                continue;
            }
            boolean inWorld = worldName.equals(playerPos.worldName());
            double dx = playerPos.x() - pos.getX();
            double dy = playerPos.y() - pos.getY();
            double dz = playerPos.z() - pos.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;

            if (!inWorld || distSq > CULL_DISTANCE_SQ) {
                if (viewers.remove(playerUuid)) {
                    sendDestroy(player);
                }
                continue;
            }

            if (viewers.contains(playerUuid)) {
                if (movePacket != null) {
                    PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, movePacket);
                }
            } else if (distSq <= VIEW_DISTANCE_SQ) {
                if (viewers.add(playerUuid)) {
                    sendSpawnPackets(player, pos);
                }
            }
        }
    }

    private void sendSpawnPackets(@NotNull Player player, @NotNull Vector3d pos) {
        var pm = PacketEvents.getAPI().getPlayerManager();
        try {
            WrapperPlayServerTeams addTeam = new WrapperPlayServerTeams(
                    ColliderGhast.COLLISION_TEAM_NAME,
                    WrapperPlayServerTeams.TeamMode.ADD_ENTITIES,
                    Optional.empty(),
                    List.of(entityUuid.toString())
            );
            pm.sendPacketSilently(player, addTeam);
        } catch (Throwable ignored) {
        }
        WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(
                entityId,
                Optional.of(entityUuid),
                EntityTypes.HAPPY_GHAST,
                pos,
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.of(Vector3d.zero())
        );
        List<EntityData<?>> metadata = List.of(
                new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x20),
                new EntityData<>(4, EntityDataTypes.BOOLEAN, true),
                new EntityData<>(5, EntityDataTypes.BOOLEAN, true),
                new EntityData<>(15, EntityDataTypes.BYTE, (byte) 0x01)
        );
        WrapperPlayServerEntityMetadata metaPacket = new WrapperPlayServerEntityMetadata(entityId, metadata);
        WrapperPlayServerUpdateAttributes scalePacket = new WrapperPlayServerUpdateAttributes(
                entityId,
                List.of(new WrapperPlayServerUpdateAttributes.Property(
                        Attributes.SCALE,
                        scale,
                        Collections.emptyList()
                ))
        );
        pm.sendPacketSilently(player, spawn);
        pm.sendPacketSilently(player, metaPacket);
        pm.sendPacketSilently(player, scalePacket);
    }

    private void sendDestroy(@NotNull Player player) {
        var pm = PacketEvents.getAPI().getPlayerManager();
        pm.sendPacketSilently(player, new WrapperPlayServerDestroyEntities(entityId));
        try {
            pm.sendPacketSilently(player, new WrapperPlayServerTeams(
                    ColliderGhast.COLLISION_TEAM_NAME,
                    WrapperPlayServerTeams.TeamMode.REMOVE_ENTITIES,
                    Optional.empty(),
                    List.of(entityUuid.toString())
            ));
        } catch (Throwable ignored) {
        }
    }

    private static double distSq(@NotNull Vector3d a, @NotNull Vector3d b) {
        double dx = a.getX() - b.getX();
        double dy = a.getY() - b.getY();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    public void stopAndDestroy() {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        WrapperPlayServerDestroyEntities destroy = new WrapperPlayServerDestroyEntities(entityId);
        WrapperPlayServerTeams removeTeam = new WrapperPlayServerTeams(
                ColliderGhast.COLLISION_TEAM_NAME,
                WrapperPlayServerTeams.TeamMode.REMOVE_ENTITIES,
                Optional.empty(),
                List.of(entityUuid.toString())
        );
        var pm = PacketEvents.getAPI().getPlayerManager();
        for (UUID viewerId : viewers) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && viewer.isOnline()) {
                pm.sendPacketSilently(viewer, destroy);
                try {
                    pm.sendPacketSilently(viewer, removeTeam);
                } catch (Throwable ignored) {
                }
            }
        }
        viewers.clear();
    }
}
