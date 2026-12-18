package net.bonn2.bigdoorsphysics.shulkermethod;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import io.github.retrooper.packetevents.util.SpigotReflectionUtil;
import net.bonn2.bigdoorsphysics.BigDoorsPhysics;
import net.bonn2.bigdoorsphysics.ghastmethod.PacketColliderGhast;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class PacketColliderShulker {

    private final long doorUid;
    private final DoorType doorType;
    private final int standId;
    private final UUID standUuid;
    private final int shulkerId;
    private final UUID shulkerUuid;
    private final Set<UUID> viewers = ConcurrentHashMap.newKeySet();

    private volatile Location prevBlockLoc;
    private volatile Location currBlockLoc;
    private volatile Vector3d lastSentStandPos;
    private volatile boolean stopped = false;

    public PacketColliderShulker(long doorUid, @NotNull Location spawnBlockLoc, @NotNull DoorType doorType) {
        this.doorUid = doorUid;
        this.doorType = doorType;
        this.standId = SpigotReflectionUtil.generateEntityId();
        this.standUuid = UUID.randomUUID();
        this.shulkerId = SpigotReflectionUtil.generateEntityId();
        this.shulkerUuid = UUID.randomUUID();
        this.prevBlockLoc = spawnBlockLoc.clone();
        this.currBlockLoc = spawnBlockLoc.clone();
    }

    public @NotNull Location getPrevBlockLocation() {
        return prevBlockLoc;
    }

    public @NotNull Location getCurrBlockLocation() {
        return currBlockLoc;
    }

    public void place() {
        if (stopped) {
            return;
        }
        World world = currBlockLoc.getWorld();
        if (world == null) {
            return;
        }
        double offset = BigDoorsPhysics.VERSION_UTIL.getShulkerOffset();
        Vector3d standPos = new Vector3d(currBlockLoc.getX(), currBlockLoc.getY() - offset, currBlockLoc.getZ());
        this.lastSentStandPos = standPos;
        updatePhysicsBox(currBlockLoc, 0.0, 0.0, 0.0);
        syncViewers(world.getName(), standPos, false);
    }

    public void moveTo(@NotNull Location nextBlockLoc) {
        if (stopped || nextBlockLoc.getWorld() == null) {
            return;
        }
        Location prev = this.currBlockLoc != null ? this.currBlockLoc : nextBlockLoc;
        this.prevBlockLoc = prev;
        this.currBlockLoc = nextBlockLoc.clone();

        double dx = nextBlockLoc.getX() - prev.getX();
        double dy = nextBlockLoc.getY() - prev.getY();
        double dz = nextBlockLoc.getZ() - prev.getZ();
        if ((dx * dx + dy * dy + dz * dz) > 4.0) {
            dx = 0.0;
            dy = 0.0;
            dz = 0.0;
        }

        updatePhysicsBox(nextBlockLoc, dx, dy, dz);

        double lead = Config.packetColliderLead();
        double offset = BigDoorsPhysics.VERSION_UTIL.getShulkerOffset();
        Vector3d standPos = new Vector3d(
                nextBlockLoc.getX() + dx * lead,
                nextBlockLoc.getY() + dy * lead - offset,
                nextBlockLoc.getZ() + dz * lead
        );
        syncViewers(nextBlockLoc.getWorld().getName(), standPos, true);
    }

    private void updatePhysicsBox(@NotNull Location blockLoc, double dx, double dy, double dz) {
        double cx = blockLoc.getX();
        double minY = blockLoc.getY();
        double cz = blockLoc.getZ();
        DoorPlayerPhysics.updateColliderBox(
                doorUid,
                shulkerUuid,
                new DoorPlayerPhysics.ActiveColliderBox(
                        cx - 0.5,
                        minY,
                        cz - 0.5,
                        cx + 0.5,
                        minY + 1.0,
                        cz + 0.5,
                        dx,
                        dy,
                        dz
                )
        );
    }

    private void syncViewers(@NotNull String worldName, @NotNull Vector3d standPos, boolean allowMovePacket) {
        Vector3d prev = this.lastSentStandPos;
        boolean moved = allowMovePacket && (prev == null || distSq(prev, standPos) >= 1e-8);
        if (moved) {
            this.lastSentStandPos = standPos;
        }

        WrapperPlayServerEntityPositionSync movePacket = moved
                ? new WrapperPlayServerEntityPositionSync(
                standId,
                new EntityPositionData(standPos, Vector3d.zero(), 0.0f, 0.0f),
                false
        )
                : null;

        int cullDistance = (doorType == DoorType.DRAWBRIDGE)
                ? Config.drawbridgeShulkerCullDistance()
                : Config.shulkerCullDistance();
        double cullDistSq = cullDistance < 0 ? -1.0 : (double) cullDistance * cullDistance;

        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            if (!player.isOnline()) {
                continue;
            }
            UUID playerUuid = player.getUniqueId();
            PacketColliderGhast.PlayerPos playerPos = PacketColliderGhast.getPlayerPos(playerUuid);
            if (playerPos == null) {
                continue;
            }
            boolean inWorld = worldName.equals(playerPos.worldName());
            double dx = playerPos.x() - standPos.getX();
            double dy = playerPos.y() - (standPos.getY() + BigDoorsPhysics.VERSION_UTIL.getShulkerOffset());
            double dz = playerPos.z() - standPos.getZ();
            double distSq = dx * dx + dy * dy + dz * dz;
            boolean shouldCull = Config.cullDistantShulkers() && (cullDistSq < 0 || distSq > cullDistSq);

            if (!inWorld || shouldCull) {
                if (viewers.remove(playerUuid)) {
                    sendDestroy(player);
                }
                continue;
            }

            if (viewers.contains(playerUuid)) {
                if (movePacket != null) {
                    PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, movePacket);
                }
            } else {
                if (viewers.add(playerUuid)) {
                    sendSpawnPackets(player, standPos);
                }
            }
        }
    }

    private void sendSpawnPackets(@NotNull Player player, @NotNull Vector3d standPos) {
        var pm = PacketEvents.getAPI().getPlayerManager();
        WrapperPlayServerSpawnEntity spawnStand = new WrapperPlayServerSpawnEntity(
                standId,
                Optional.of(standUuid),
                EntityTypes.ARMOR_STAND,
                standPos,
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.of(Vector3d.zero())
        );
        List<EntityData<?>> standMeta = List.of(
                new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x20),
                new EntityData<>(4, EntityDataTypes.BOOLEAN, true),
                new EntityData<>(5, EntityDataTypes.BOOLEAN, true),
                new EntityData<>(15, EntityDataTypes.BYTE, (byte) 0x01)
        );
        WrapperPlayServerEntityMetadata standMetaPacket = new WrapperPlayServerEntityMetadata(standId, standMeta);

        WrapperPlayServerSpawnEntity spawnShulker = new WrapperPlayServerSpawnEntity(
                shulkerId,
                Optional.of(shulkerUuid),
                EntityTypes.SHULKER,
                standPos,
                0.0f,
                0.0f,
                0.0f,
                0,
                Optional.of(Vector3d.zero())
        );
        List<EntityData<?>> shulkerMeta = List.of(
                new EntityData<>(0, EntityDataTypes.BYTE, (byte) 0x20),
                new EntityData<>(4, EntityDataTypes.BOOLEAN, true),
                new EntityData<>(5, EntityDataTypes.BOOLEAN, true)
        );
        WrapperPlayServerEntityMetadata shulkerMetaPacket = new WrapperPlayServerEntityMetadata(shulkerId, shulkerMeta);
        WrapperPlayServerSetPassengers mountPacket = new WrapperPlayServerSetPassengers(standId, new int[]{shulkerId});

        pm.sendPacketSilently(player, spawnStand);
        pm.sendPacketSilently(player, standMetaPacket);
        pm.sendPacketSilently(player, spawnShulker);
        pm.sendPacketSilently(player, shulkerMetaPacket);
        pm.sendPacketSilently(player, mountPacket);
    }

    private void sendDestroy(@NotNull Player player) {
        PacketEvents.getAPI().getPlayerManager().sendPacketSilently(
                player,
                new WrapperPlayServerDestroyEntities(shulkerId, standId)
        );
    }

    private static double distSq(@NotNull Vector3d a, @NotNull Vector3d b) {
        double dx = a.getX() - b.getX();
        double dy = a.getY() - b.getY();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz;
    }

    public void stopAndDestroy() {
        stopped = true;
        WrapperPlayServerDestroyEntities destroy = new WrapperPlayServerDestroyEntities(shulkerId, standId);
        for (UUID viewerId : viewers) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && viewer.isOnline()) {
                PacketEvents.getAPI().getPlayerManager().sendPacketSilently(viewer, destroy);
            }
        }
        viewers.clear();
    }
}
