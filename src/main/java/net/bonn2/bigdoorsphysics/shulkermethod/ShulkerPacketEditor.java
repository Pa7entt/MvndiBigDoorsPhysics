package net.bonn2.bigdoorsphysics.shulkermethod;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.entity.EntityPositionData;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityPositionSync;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityRelativeMoveAndRotation;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityTeleport;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import net.bonn2.bigdoorsphysics.BigDoorsPhysics;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ShulkerPacketEditor implements Listener {

    private static final double HIDE_Y_OFFSET = 10000.0;

    private record TrackedEntity(String worldName, double x, double y, double z, int worldMaxHeight, DoorType doorType) {
    }

    private record PlayerPos(String worldName, double x, double y, double z) {
    }

    private static final Map<Integer, TrackedEntity> TRACKED_ARMOR_STANDS = new ConcurrentHashMap<>();
    private static final Map<UUID, PlayerPos> PLAYER_POSITIONS = new ConcurrentHashMap<>();
    private static PacketListenerCommon registeredListener;

    public static void trackArmorStand(int entityId, @NotNull Location location, @NotNull DoorType doorType) {
        if (location.getWorld() == null) {
            return;
        }
        TRACKED_ARMOR_STANDS.put(
                entityId,
                new TrackedEntity(
                        location.getWorld().getName(),
                        location.getX(),
                        location.getY(),
                        location.getZ(),
                        location.getWorld().getMaxHeight(),
                        doorType
                )
        );
    }

    public static void untrackArmorStand(int entityId) {
        TRACKED_ARMOR_STANDS.remove(entityId);
    }

    public static void clearTrackedEntities() {
        TRACKED_ARMOR_STANDS.clear();
    }

    public static void register() {
        boolean handleShulkers = Config.getCollisionMethod().containsValue(CollisionMethod.SHULKER);
        if (!handleShulkers || (!Config.spawnShulkersOnDoor() && !Config.cullDistantShulkers())) {
            return;
        }

        ShulkerPacketEditor listener = new ShulkerPacketEditor();
        PLUGIN.getServer().getPluginManager().registerEvents(listener, PLUGIN);

        for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
            SchedulerUtil.runOnEntity(PLUGIN, player, () -> updatePlayerPos(player));
        }

        registeredListener = PacketEvents.getAPI().getEventManager().registerListener(
                new PacketListenerAbstract(PacketListenerPriority.HIGHEST) {
                    @Override
                    public void onPacketSend(PacketSendEvent event) {
                        if (BigDoorsPhysics.SHULKER_LISTENER == null
                                || BigDoorsPhysics.SHULKER_LISTENER.getColliders().isEmpty()) {
                            return;
                        }

                        if (event.getPacketType() == PacketType.Play.Server.SPAWN_ENTITY) {
                            if (!Config.spawnShulkersOnDoor()) {
                                return;
                            }
                            WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
                            UUID uuid = spawn.getUUID().orElse(null);
                            if (uuid != null && ColliderShulker.isOwnedUUID(uuid)) {
                                Vector3d pos = spawn.getPosition();
                                spawn.setPosition(new Vector3d(pos.getX(), pos.getY() + HIDE_Y_OFFSET, pos.getZ()));
                                event.markForReEncode(true);
                            }
                            return;
                        }

                        if (!Config.cullDistantShulkers()) {
                            return;
                        }

                        UUID playerUuid = event.getUser().getUUID();
                        if (playerUuid == null) {
                            return;
                        }
                        PlayerPos playerPos = PLAYER_POSITIONS.get(playerUuid);
                        if (playerPos == null) {
                            return;
                        }

                        if (event.getPacketType() == PacketType.Play.Server.ENTITY_TELEPORT) {
                            WrapperPlayServerEntityTeleport wrapper = new WrapperPlayServerEntityTeleport(event);
                            TrackedEntity info = TRACKED_ARMOR_STANDS.get(wrapper.getEntityId());
                            if (info != null && shouldCull(playerPos, info)) {
                                Vector3d pos = wrapper.getPosition();
                                wrapper.setPosition(new Vector3d(pos.getX(), info.worldMaxHeight() + HIDE_Y_OFFSET, pos.getZ()));
                                event.markForReEncode(true);
                            }
                        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_POSITION_SYNC) {
                            WrapperPlayServerEntityPositionSync wrapper = new WrapperPlayServerEntityPositionSync(event);
                            TrackedEntity info = TRACKED_ARMOR_STANDS.get(wrapper.getId());
                            if (info != null && shouldCull(playerPos, info)) {
                                EntityPositionData values = wrapper.getValues();
                                Vector3d pos = values.getPosition();
                                values.setPosition(new Vector3d(pos.getX(), info.worldMaxHeight() + HIDE_Y_OFFSET, pos.getZ()));
                                event.markForReEncode(true);
                            }
                        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE) {
                            WrapperPlayServerEntityRelativeMove wrapper = new WrapperPlayServerEntityRelativeMove(event);
                            handleRelativeMove(event, wrapper.getEntityId(), playerPos);
                        } else if (event.getPacketType() == PacketType.Play.Server.ENTITY_RELATIVE_MOVE_AND_ROTATION) {
                            WrapperPlayServerEntityRelativeMoveAndRotation wrapper = new WrapperPlayServerEntityRelativeMoveAndRotation(event);
                            handleRelativeMove(event, wrapper.getEntityId(), playerPos);
                        }
                    }
                }
        );
    }

    public static void unregister() {
        if (registeredListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(registeredListener);
            registeredListener = null;
        }
        TRACKED_ARMOR_STANDS.clear();
        PLAYER_POSITIONS.clear();
    }

    private static void handleRelativeMove(PacketSendEvent event, int entityId, PlayerPos playerPos) {
        TrackedEntity info = TRACKED_ARMOR_STANDS.get(entityId);
        if (info == null) {
            return;
        }
        event.setCancelled(true);
        double targetY = shouldCull(playerPos, info) ? info.y() + HIDE_Y_OFFSET : info.y();
        EntityPositionData syncData = new EntityPositionData(
                new Vector3d(info.x(), targetY, info.z()),
                Vector3d.zero(),
                0.0f,
                0.0f
        );
        event.getUser().sendPacketSilently(new WrapperPlayServerEntityPositionSync(entityId, syncData, false));
    }

    private static boolean shouldCull(@NotNull PlayerPos playerPos, @NotNull TrackedEntity info) {
        int cullDistance = info.doorType() == DoorType.DRAWBRIDGE
                ? Config.drawbridgeShulkerCullDistance()
                : Config.shulkerCullDistance();
        if (cullDistance < 0) {
            return true;
        }
        if (!Objects.equals(playerPos.worldName(), info.worldName())) {
            return false;
        }
        double dx = playerPos.x() - info.x();
        double dy = playerPos.y() - (info.y() + BigDoorsPhysics.VERSION_UTIL.getShulkerOffset());
        double dz = playerPos.z() - info.z();
        return (dx * dx + dy * dy + dz * dz) > ((double) cullDistance * cullDistance);
    }

    private static void updatePlayerPos(@NotNull Player player) {
        Location loc = player.getLocation();
        if (loc.getWorld() == null) {
            return;
        }
        PLAYER_POSITIONS.put(
                player.getUniqueId(),
                new PlayerPos(loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ())
        );
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerJoin(@NotNull PlayerJoinEvent event) {
        updatePlayerPos(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(@NotNull PlayerMoveEvent event) {
        if (event.hasChangedBlock() || event.getFrom().distanceSquared(event.getTo()) > 0.25) {
            Location to = event.getTo();
            if (to.getWorld() != null) {
                PLAYER_POSITIONS.put(
                        event.getPlayer().getUniqueId(),
                        new PlayerPos(to.getWorld().getName(), to.getX(), to.getY(), to.getZ())
                );
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(@NotNull PlayerTeleportEvent event) {
        Location to = event.getTo();
        if (to.getWorld() != null) {
            PLAYER_POSITIONS.put(
                    event.getPlayer().getUniqueId(),
                    new PlayerPos(to.getWorld().getName(), to.getX(), to.getY(), to.getZ())
            );
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(@NotNull PlayerChangedWorldEvent event) {
        updatePlayerPos(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        PLAYER_POSITIONS.remove(event.getPlayer().getUniqueId());
    }
}
