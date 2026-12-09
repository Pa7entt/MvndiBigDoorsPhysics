package net.bonn2.bigdoorsphysics.ghastmethod;

import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class TestGhastCommand implements CommandExecutor {

    private static final Map<UUID, HappyGhast> ACTIVE_TEST_GHASTS = new ConcurrentHashMap<>();

    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command, @NotNull String label, @NotNull String[] args) {
        if (!sender.hasPermission("bigdoorsphysics.admin.testghast") && !sender.isOp()) {
            sender.sendMessage("You do not have permission to use this command!");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("This test command can only be run by an in-game player.");
            return true;
        }

        if (args.length > 0 && args[0].equalsIgnoreCase("stop")) {
            removeExistingTestGhast(player.getUniqueId());
            player.sendMessage("Stopped and removed your test happy ghast platform.");
            return true;
        }

        double scale = 0.25;  // 1x1x1 block platform (base HappyGhast hitbox is 4x4x4)
        double speed = 0.1;   // small consistent step per tick
        int totalTicks = 200; // 10 seconds

        try {
            if (args.length >= 1) {
                scale = Math.max(0.125, Math.min(2.0, Double.parseDouble(args[0])));
            }
            if (args.length >= 2) {
                speed = Math.max(0.02, Math.min(1.0, Double.parseDouble(args[1])));
            }
            if (args.length >= 3) {
                totalTicks = Math.max(40, Math.min(600, Integer.parseInt(args[2])));
            }
        } catch (NumberFormatException e) {
            player.sendMessage("Usage: /testghastplatform [scale|stop] [speed] [ticks]");
            return true;
        }

        removeExistingTestGhast(player.getUniqueId());

        final double chosenScale = scale;
        final double chosenSpeed = speed;
        final int chosenTicks = totalTicks;

        player.getScheduler().run(PLUGIN, pTask -> {
            if (!player.isOnline()) {
                return;
            }
            if (Config.useGhastCollisionTeam()) {
                ColliderGhast.addEntityToCollisionTeam(player);
            }
            Location playerLoc = player.getLocation();
            World world = playerLoc.getWorld();
            if (world == null) {
                return;
            }

            double boxSize = 4.0 * chosenScale;
            // Spawn at the block's bottom center so the top surface aligns at the player's feet without teleporting the player
            Location spawnLoc = new Location(
                    world,
                    playerLoc.getBlockX() + 0.5,
                    playerLoc.getY() - boxSize,
                    playerLoc.getBlockZ() + 0.5,
                    0.0f,
                    0.0f
            );

            Vector dir = playerLoc.getDirection().setY(0);
            if (dir.lengthSquared() < 1e-4) {
                dir = new Vector(1, 0, 0);
            } else {
                dir.normalize();
            }
            final Vector stepDelta = dir.multiply(chosenSpeed);

            SchedulerUtil.runOnRegion(PLUGIN, spawnLoc, () -> {
                HappyGhast ghast = world.spawn(spawnLoc, HappyGhast.class, entity -> ColliderGhast.configurePlatformGhast(entity, chosenScale));
                ACTIVE_TEST_GHASTS.put(player.getUniqueId(), ghast);

                double halfSize = boxSize / 2.0;
                player.sendMessage(String.format(
                        "Spawned %.1fx%.1fx%.1f test HappyGhast platform (scale %.2f). Moving in 1s — walk and jump freely!",
                        boxSize, boxSize, boxSize, chosenScale
                ));

                AtomicInteger tickCount = new AtomicInteger(0);
                final Location currentTarget = spawnLoc.clone();
                ghast.getScheduler().runAtFixedRate(PLUGIN, task -> {
                    if (!ghast.isValid() || ACTIVE_TEST_GHASTS.get(player.getUniqueId()) != ghast) {
                        task.cancel();
                        ColliderGhast.untrackOwnedUUID(ghast.getUniqueId());
                        ColliderGhast.removeEntityFromCollisionTeam(ghast);
                        if (ghast.isValid()) {
                            ghast.remove();
                        }
                        return;
                    }

                    int t = tickCount.incrementAndGet();
                    if (t > chosenTicks) {
                        task.cancel();
                        ACTIVE_TEST_GHASTS.remove(player.getUniqueId(), ghast);
                        ColliderGhast.untrackOwnedUUID(ghast.getUniqueId());
                        ColliderGhast.removeEntityFromCollisionTeam(ghast);
                        ghast.remove();
                        player.getScheduler().run(PLUGIN, pt -> {
                            if (player.isOnline()) {
                                player.sendMessage("Test HappyGhast platform finished and removed.");
                            }
                        }, null);
                        return;
                    }

                    if (t > 20) {
                        currentTarget.add(stepDelta);
                        currentTarget.setYaw(0.0f);
                        currentTarget.setPitch(0.0f);
                        ghast.teleportAsync(currentTarget.clone());
                    }

                    // Show corner particles on the top surface every 4 ticks so the invisible box edges are visible
                    if (t % 4 == 0) {
                        double topY = currentTarget.getY() + boxSize + 0.05;
                        world.spawnParticle(Particle.HAPPY_VILLAGER, currentTarget.getX() - halfSize, topY, currentTarget.getZ() - halfSize, 1, 0, 0, 0, 0);
                        world.spawnParticle(Particle.HAPPY_VILLAGER, currentTarget.getX() + halfSize, topY, currentTarget.getZ() - halfSize, 1, 0, 0, 0, 0);
                        world.spawnParticle(Particle.HAPPY_VILLAGER, currentTarget.getX() - halfSize, topY, currentTarget.getZ() + halfSize, 1, 0, 0, 0, 0);
                        world.spawnParticle(Particle.HAPPY_VILLAGER, currentTarget.getX() + halfSize, topY, currentTarget.getZ() + halfSize, 1, 0, 0, 0, 0);
                    }
                }, () -> {
                    ColliderGhast.untrackOwnedUUID(ghast.getUniqueId());
                    ColliderGhast.removeEntityFromCollisionTeam(ghast);
                }, 1L, 1L);
            });
        }, null);

        return true;
    }

    private static void removeExistingTestGhast(@NotNull UUID playerId) {
        HappyGhast existing = ACTIVE_TEST_GHASTS.remove(playerId);
        if (existing != null) {
            ColliderGhast.untrackOwnedUUID(existing.getUniqueId());
            ColliderGhast.removeEntityFromCollisionTeam(existing);
            existing.getScheduler().run(PLUGIN, task -> {
                if (existing.isValid()) {
                    existing.remove();
                }
            }, null);
        }
    }

    public static void shutdown() {
        for (HappyGhast ghast : ACTIVE_TEST_GHASTS.values()) {
            ColliderGhast.untrackOwnedUUID(ghast.getUniqueId());
            try {
                if (ghast.isValid()) {
                    ghast.remove();
                }
            } catch (Throwable ignored) {
            }
        }
        ACTIVE_TEST_GHASTS.clear();
    }
}
