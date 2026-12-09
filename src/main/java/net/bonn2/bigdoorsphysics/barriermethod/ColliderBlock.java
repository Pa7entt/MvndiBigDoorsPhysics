package net.bonn2.bigdoorsphysics.barriermethod;

import io.papermc.paper.entity.TeleportFlag;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.util.BoundingBox;
import org.jetbrains.annotations.NotNull;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ColliderBlock {

    public final Location location;
    public final Location direction;
    private volatile BlockData oldBlock;

    /**
     * @param location  The position to place the block.
     * @param direction A vector-like offset describing the direction that the block should try to push the player.
     */
    public ColliderBlock(@NotNull Location location, @NotNull Location direction) {
        this.location = location;
        this.direction = direction;
    }

    public void place() {
        World world = location.getWorld();
        if (world == null) {
            return;
        }
        Block targetBlock = world.getBlockAt(location);
        oldBlock = targetBlock.getBlockData();
        if (targetBlock.getType().isSolid()) {
            return;
        }
        targetBlock.setBlockData(Material.BARRIER.createBlockData(), false);

        if (Config.hideBarriers()) {
            BlockData airData = Material.AIR.createBlockData();
            for (Player player : PLUGIN.getServer().getOnlinePlayers()) {
                SchedulerUtil.runOnEntity(PLUGIN, player, () -> {
                    if (!player.isOnline() || !player.getWorld().equals(world)) {
                        return;
                    }
                    double distance = location.distance(player.getLocation());
                    if (distance > 3 && distance < 128) {
                        player.sendBlockChange(location, airData);
                    }
                });
            }
        }

        if (direction.getX() == 0 && direction.getY() == 0 && direction.getZ() == 0) {
            return;
        }

        Location pushTargetBlockLoc = location.clone().add(direction);
        boolean pushDestinationFree = !Bukkit.isOwnedByCurrentRegion(pushTargetBlockLoc)
                || !world.getBlockAt(pushTargetBlockLoc).getType().isSolid();
        if (!pushDestinationFree) {
            return;
        }

        BoundingBox blockBox = new BoundingBox(
                location.getBlockX(),
                location.getBlockY(),
                location.getBlockZ(),
                location.getBlockX() + 1,
                location.getBlockY() + 1,
                location.getBlockZ() + 1
        );

        for (Player player : world.getNearbyPlayers(location, 2.0, 2.0, 2.0)) {
            if (blockBox.overlaps(player.getBoundingBox())) {
                player.getScheduler().run(PLUGIN, task -> {
                    if (player.isOnline()) {
                        player.teleportAsync(
                                player.getLocation().add(direction),
                                PlayerTeleportEvent.TeleportCause.PLUGIN,
                                TeleportFlag.Relative.VELOCITY_X,
                                TeleportFlag.Relative.VELOCITY_Y,
                                TeleportFlag.Relative.VELOCITY_Z
                        );
                    }
                }, null);
            }
        }
    }

    public void remove() {
        World world = location.getWorld();
        if (world == null || oldBlock == null) {
            return;
        }
        Block block = world.getBlockAt(location);
        if (block.getType() == Material.BARRIER && !oldBlock.getMaterial().isSolid()) {
            block.setBlockData(oldBlock, false);
        }
    }
}
