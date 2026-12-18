package net.bonn2.bigdoorsphysics.util;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

public final class SchedulerUtil {

    private static final boolean FOLIA = checkFolia();

    private SchedulerUtil() {
    }

    private static boolean checkFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }

    public static boolean isFolia() {
        return FOLIA;
    }

    public static void runOnRegion(@NotNull Plugin plugin, @NotNull Location location, @NotNull Runnable task) {
        if (Bukkit.isOwnedByCurrentRegion(location)) {
            task.run();
        } else {
            Bukkit.getRegionScheduler().execute(plugin, location, task);
        }
    }

    public static void runOnRegion(@NotNull Plugin plugin, @NotNull World world, int chunkX, int chunkZ, @NotNull Runnable task) {
        if (Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            task.run();
        } else {
            Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, task);
        }
    }

    public static @NotNull ScheduledTask runRegionAtFixedRate(
            @NotNull Plugin plugin,
            @NotNull Location location,
            @NotNull Consumer<ScheduledTask> task,
            long initialDelayTicks,
            long periodTicks
    ) {
        return Bukkit.getRegionScheduler().runAtFixedRate(plugin, location, task, initialDelayTicks, periodTicks);
    }

    public static @NotNull ScheduledTask runRegionDelayed(
            @NotNull Plugin plugin,
            @NotNull Location location,
            @NotNull Runnable task,
            long delayTicks
    ) {
        return Bukkit.getRegionScheduler().runDelayed(plugin, location, t -> task.run(), Math.max(1L, delayTicks));
    }

    public static void runOnEntity(@NotNull Plugin plugin, @NotNull Entity entity, @NotNull Runnable task) {
        runOnEntity(plugin, entity, task, null);
    }

    public static void runOnEntity(
            @NotNull Plugin plugin,
            @NotNull Entity entity,
            @NotNull Runnable task,
            @Nullable Runnable retired
    ) {
        if (Bukkit.isOwnedByCurrentRegion(entity)) {
            if (entity.isValid() || !entity.isDead()) {
                task.run();
            } else if (retired != null) {
                retired.run();
            }
        } else {
            entity.getScheduler().run(plugin, scheduledTask -> task.run(), retired);
        }
    }

    public static void runAsync(@NotNull Plugin plugin, @NotNull Runnable task) {
        Bukkit.getAsyncScheduler().runNow(plugin, scheduledTask -> task.run());
    }

    public static void cancelAllTasks(@NotNull Plugin plugin) {
        Bukkit.getGlobalRegionScheduler().cancelTasks(plugin);
        Bukkit.getAsyncScheduler().cancelTasks(plugin);
    }
}
