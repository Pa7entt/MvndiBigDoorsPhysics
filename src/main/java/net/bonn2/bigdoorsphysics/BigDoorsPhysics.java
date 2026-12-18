package net.bonn2.bigdoorsphysics;

import net.bonn2.bigdoorsphysics.barriermethod.BarrierListener;
import net.bonn2.bigdoorsphysics.bstats.Metrics;
import net.bonn2.bigdoorsphysics.ghastmethod.GhastListener;
import net.bonn2.bigdoorsphysics.ghastmethod.TestGhastCommand;
import net.bonn2.bigdoorsphysics.shulkermethod.CommandListener;
import net.bonn2.bigdoorsphysics.shulkermethod.ShulkerListener;
import net.bonn2.bigdoorsphysics.shulkermethod.ShulkerPacketEditor;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.DoorPlayerPhysics;
import net.bonn2.bigdoorsphysics.util.ModrinthUpdateChecker;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import net.bonn2.bigdoorsphysics.versions.VersionUtil;
import net.bonn2.bigdoorsphysics.versions.VersionUtil_v1_21_11;
import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class BigDoorsPhysics extends JavaPlugin {

    public static BigDoorsPhysics PLUGIN;
    public static VersionUtil VERSION_UTIL;
    public static BarrierListener BARRIER_LISTENER;
    public static ShulkerListener SHULKER_LISTENER;
    public static GhastListener GHAST_LISTENER;
    public static DoorPlayerPhysics DOOR_PLAYER_PHYSICS;

    @Override
    public void onEnable() {
        PLUGIN = this;

        getLogger().info("Loading Config");
        Config.load();

        VERSION_UTIL = new VersionUtil_v1_21_11();
        if (!VERSION_UTIL.test()) {
            getLogger().severe("Failed to load VersionUtil for 1.21.11 Folia/Paper!");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        Metrics metrics = new Metrics(this, 17236);

        getLogger().info("Registering Events");
        if (Config.getCollisionMethod().containsValue(CollisionMethod.BARRIER)) {
            BARRIER_LISTENER = new BarrierListener();
            getServer().getPluginManager().registerEvents(BARRIER_LISTENER, this);
        }
        if (Config.getCollisionMethod().containsValue(CollisionMethod.SHULKER)) {
            SHULKER_LISTENER = new ShulkerListener();
            getServer().getPluginManager().registerEvents(SHULKER_LISTENER, this);
        }
        // Always register GhastListener so HAPPY_GHAST doors and /testghastplatform entities are protected
        GHAST_LISTENER = new GhastListener();
        getServer().getPluginManager().registerEvents(GHAST_LISTENER, this);

        DOOR_PLAYER_PHYSICS = new DoorPlayerPhysics();
        getServer().getPluginManager().registerEvents(DOOR_PLAYER_PHYSICS, this);

        metrics.addCustomChart(new Metrics.SimplePie("door_method", () -> Config.getCollisionMethod().getOrDefault(DoorType.DOOR, CollisionMethod.NONE).name()));
        metrics.addCustomChart(new Metrics.SimplePie("drawbridge_method", () -> Config.getCollisionMethod().getOrDefault(DoorType.DRAWBRIDGE, CollisionMethod.NONE).name()));
        metrics.addCustomChart(new Metrics.SimplePie("portcullis_method", () -> Config.getCollisionMethod().getOrDefault(DoorType.PORTCULLIS, CollisionMethod.NONE).name()));
        metrics.addCustomChart(new Metrics.SimplePie("sliding_method", () -> Config.getCollisionMethod().getOrDefault(DoorType.SLIDINGDOOR, CollisionMethod.NONE).name()));

        getLogger().info("Registering Commands");
        PluginCommand killCmd = getCommand("killbigdoorsphysicsentities");
        if (killCmd != null) {
            killCmd.setExecutor(new CommandListener());
        }
        PluginCommand testGhastCmd = getCommand("testghastplatform");
        if (testGhastCmd != null) {
            testGhastCmd.setExecutor(new TestGhastCommand());
        }

        if (getServer().getPluginManager().isPluginEnabled("packetevents")) {
            getLogger().info("Enabling PacketEvents Support");
            ShulkerPacketEditor.register();
        }

        if (Config.checkForUpdates()) {
            ModrinthUpdateChecker.check(this);
        }
    }

    @Override
    public void onDisable() {
        getLogger().info("Removing leftover colliders");
        SchedulerUtil.cancelAllTasks(this);
        ShulkerPacketEditor.unregister();
        TestGhastCommand.shutdown();
        if (BARRIER_LISTENER != null) {
            BARRIER_LISTENER.shutdown();
        }
        if (SHULKER_LISTENER != null) {
            SHULKER_LISTENER.shutdown();
        }
        if (GHAST_LISTENER != null) {
            GHAST_LISTENER.shutdown();
        }
        if (DOOR_PLAYER_PHYSICS != null) {
            DOOR_PLAYER_PHYSICS.shutdown();
        }
    }
}
