package net.bonn2.bigdoorsphysics.util;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.teleport.RelativeFlag;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.atomic.AtomicInteger;

public final class RelativeTeleportUtil {

    private static final AtomicInteger TELEPORT_ID = new AtomicInteger(-100000);

    private static final RelativeFlag ALL_RELATIVE = RelativeFlag.X
            .combine(RelativeFlag.Y)
            .combine(RelativeFlag.Z)
            .combine(RelativeFlag.YAW)
            .combine(RelativeFlag.PITCH)
            .combine(RelativeFlag.DELTA_X)
            .combine(RelativeFlag.DELTA_Y)
            .combine(RelativeFlag.DELTA_Z);

    private RelativeTeleportUtil() {
    }

    /**
     * Sends a purely relative position offset to the client while keeping the player's
     * live X/Z walking position, camera yaw/pitch, and jump/walk velocity untouched.
     */
    public static void sendRelativeOffset(@NotNull Player player, double dx, double dy, double dz) {
        if (!Config.usePacketColliders()) {
            return;
        }
        int id = TELEPORT_ID.decrementAndGet();
        if (id < -1999999999) {
            TELEPORT_ID.compareAndSet(id, -100000);
        }
        WrapperPlayServerPlayerPositionAndLook packet = new WrapperPlayServerPlayerPositionAndLook(
                id,
                new Vector3d(dx, dy, dz),
                Vector3d.zero(),
                0.0f,
                0.0f,
                ALL_RELATIVE
        );
        PacketEvents.getAPI().getPlayerManager().sendPacketSilently(player, packet);
    }
}
