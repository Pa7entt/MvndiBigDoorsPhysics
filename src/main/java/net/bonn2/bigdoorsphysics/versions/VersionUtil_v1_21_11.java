package net.bonn2.bigdoorsphysics.versions;

import io.papermc.paper.entity.TeleportFlag;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;

import java.util.concurrent.CompletableFuture;

public class VersionUtil_v1_21_11 implements VersionUtil {

    @Override
    public boolean test() {
        String[] version = Bukkit.getMinecraftVersion().split("\\.");
        if (version.length < 2) {
            return false;
        }
        int minor = Integer.parseInt(version[1].split("-")[0]);
        if (minor < 20) {
            return false;
        }
        if (minor == 20) {
            if (version.length < 3) {
                return false;
            }
            int patch = Integer.parseInt(version[2].split("-")[0]);
            if (patch < 2) {
                return false;
            }
        }
        try {
            Class.forName("io.papermc.paper.entity.TeleportFlag");
            Class.forName("io.papermc.paper.threadedregions.scheduler.RegionScheduler");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public CompletableFuture<Boolean> teleportWithPassenger(Entity entity, Entity passenger, Location location) {
        return entity.teleportAsync(location, TeleportFlag.EntityState.RETAIN_PASSENGERS);
    }

    @Override
    public void setEntityInvisible(LivingEntity entity) {
        entity.setInvisible(true);
    }

    @Override
    public double getShulkerOffset() {
        return 0.9875;
    }
}
