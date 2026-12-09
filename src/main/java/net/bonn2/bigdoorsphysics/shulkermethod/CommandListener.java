package net.bonn2.bigdoorsphysics.shulkermethod;

import net.bonn2.bigdoorsphysics.ghastmethod.ColliderGhast;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Shulker;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class CommandListener implements CommandExecutor {

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("bigdoorsphysics.admin.killentities") && !sender.isOp()) {
            sender.sendMessage("You do not have permission to use this command!");
            return true;
        }

        AtomicLong removedCount = new AtomicLong(0);
        AtomicInteger pendingChunks = new AtomicInteger(0);

        for (World world : PLUGIN.getServer().getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                pendingChunks.incrementAndGet();
            }
        }

        if (pendingChunks.get() == 0) {
            sender.sendMessage("Removed 0 entities!");
            return true;
        }

        for (World world : PLUGIN.getServer().getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) {
                int chunkX = chunk.getX();
                int chunkZ = chunk.getZ();
                SchedulerUtil.runOnRegion(PLUGIN, world, chunkX, chunkZ, () -> {
                    try {
                        if (world.isChunkLoaded(chunkX, chunkZ)) {
                            for (Entity entity : world.getChunkAt(chunkX, chunkZ).getEntities()) {
                                if ((entity instanceof Shulker && Objects.equals(entity.getCustomName(), "BigDoorsPhysicsS"))
                                        || (entity instanceof ArmorStand && Objects.equals(entity.getCustomName(), "BigDoorsPhysicsAS"))
                                        || (entity instanceof HappyGhast && Objects.equals(entity.getCustomName(), ColliderGhast.CUSTOM_NAME))) {
                                    ColliderGhast.untrackOwnedUUID(entity.getUniqueId());
                                    entity.remove();
                                    removedCount.incrementAndGet();
                                }
                            }
                        }
                    } finally {
                        if (pendingChunks.decrementAndGet() == 0) {
                            sender.sendMessage("Removed " + removedCount.get() + " entities!");
                        }
                    }
                });
            }
        }

        return true;
    }
}
