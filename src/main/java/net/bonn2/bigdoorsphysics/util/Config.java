package net.bonn2.bigdoorsphysics.util;

import nl.pim16aap2.bigDoors.util.DoorType;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class Config {

    static final File configFile = new File(PLUGIN.getDataFolder(), "config.yml");

    static volatile int configVersion = 2;
    static final Map<DoorType, CollisionMethod> collisionMethod = new ConcurrentHashMap<>(4);
    static volatile double ghastScale = 0.25;
    static volatile int ghastDrawbridgeSubdivisions = 2;
    static volatile boolean mergeGhastBoxes = false;
    static volatile int maxGhastBoxSize = 4;
    static volatile boolean useGhastCollisionTeam = false;
    static volatile boolean ghastForceNonCollidable = false;
    static volatile boolean ghastLeadPrediction = false;
    static volatile boolean ghastDelayedRemoval = false;
    static volatile double ghastTopYBias = 0.0;
    static volatile boolean debugDrawbridgeCloseLog = false;
    static volatile boolean usePacketColliders = PLUGIN.getServer().getPluginManager().isPluginEnabled("packetevents");
    static volatile double drawbridgeStepHeight = 1.05;
    static volatile boolean drawbridgeRisingLift = true;
    static volatile double packetColliderLead = 1.0;
    static volatile boolean movePlayerWithShulker = true;
    static volatile boolean moveEntityWithShulker = true;
    static volatile boolean correctEndingClipping = true;
    static volatile boolean cullDistantShulkers = true;
    static volatile int shulkerCullDistance = 24;
    static volatile int drawbridgeShulkerCullDistance = 24;
    static volatile boolean spawnShulkersOnDoor = PLUGIN.getServer().getPluginManager().isPluginEnabled("packetevents");
    static volatile double playerSunkenIntoShulkerYExtra = 0.05;
    static volatile boolean hideBarriers = true;
    static volatile boolean movePlayerWithBarrier = true;
    static volatile boolean checkForUpdates = true;

    static final String collisionMethodComment =
            "# How the plugin should create the colliders\n" +
            "# Valid options: HAPPY_GHAST, SHULKER, BARRIER, NONE\n" +
            "# HAPPY_GHAST is the default for drawbridges on 1.21.6+; SHULKER is the default for swinging doors, portcullises, and sliding doors\n" +
            "# Any invalid selection will be set to the default for your version\n";

    static final String ghastScaleComment =
            "### Happy Ghast Options\n" +
            "\n" +
            "# Scale attribute for single-block happy ghast colliders (0.25 = exact 1x1x1 hitbox; try 0.26 for slight overlap)\n";

    static final String ghastDrawbridgeSubdivisionsComment =
            "# Drawbridge length subdivisions between adjacent blocks (1 = none, 2 = 1 midpoint box between each pair)\n";

    static final String mergeGhastBoxesComment =
            "# Merge adjacent blocks on linear doors (portcullis, sliding) into fewer larger happy ghast boxes\n";

    static final String maxGhastBoxSizeComment =
            "# Maximum merged happy ghast box size in blocks (1 to 4, where 4 = scale 1.0)\n";

    static final String useGhastCollisionTeamComment =
            "# If true, add happy ghasts and players to a scoreboard team with COLLISION_RULE=NEVER instead of using setCollidable(false)\n";

    static final String ghastForceNonCollidableComment =
            "# If true, setCollidable(false) on happy ghasts even when use-ghast-collision-team is true\n";

    static final String ghastLeadPredictionComment =
            "# If true, lead the anchor falling block by its per-tick movement delta\n";

    static final String ghastDelayedRemovalComment =
            "# If true, delay happy ghast removal by 2 ticks on toggle end and run ending clipping cleanup\n";

    static final String ghastTopYBiasComment =
            "# Vertical offset added to happy ghast height (e.g. 0.01 to raise the top surface slightly; 0.0 for none)\n";

    static final String debugDrawbridgeCloseLogComment =
            "# If true, log tip ghast-to-block position error every tick while a drawbridge closes\n";

    static final String usePacketCollidersComment =
            "### Packet Physics & Rising Drawbridge Options\n" +
            "\n" +
            "# Send colliders via PacketEvents only (requires packetevents) so the server has no hitbox to rubberband against when bridges rise\n";

    static final String drawbridgeStepHeightComment =
            "# Temporary player STEP_HEIGHT attribute near active drawbridges so tilted blocks can be walked smoothly (0.6 = vanilla default)\n";

    static final String drawbridgeRisingLiftComment =
            "# Lift grounded players vertically with relative-Y packets on rising drawbridges so jumping works without teleporting X/Z back\n";

    static final String packetColliderLeadComment =
            "# Ticks of velocity lead applied to packet colliders to counter client 3-tick entity interpolation lag\n";

    static final String movePlayerWithShulkerComment =
            "### Shulker Options\n" +
            "\n" +
            "# Make the player move with the shulker, this only has an effect when the shulker and player clip into one another.\n" +
            "# It will not have an effect when the shulker and player are not clipped into each other\n" +
            "# Potential tps impact on larger player and door counts\n";

    static final String moveEntityWithShulkerComment =
            "# Make all non-player entities move with the shulker, this only has an effect when the shulker and entity clip into one another.\n" +
            "# It will not have an effect when the shulker and entity are not clipped into each other\n" +
            "# Larger performance impact than with players, due to the usually larger amount of entities on a server\n";

    static final String correctEndingClippingComment =
            "# Verify that the moved entity is not clipping into the door when it finishes moving\n" +
            "# If an entity is standing on top of a door when it finishes moving they will be\n" +
            "# teleported up a small amount to prevent them from falling through the door\n" +
            "# This will only apply to entities / players if they are enabled above\n" +
            "# This should have a minimal performance impact\n";

    static final String cullDistantShulkersComment =
            "# Hide shulkers that are far away from the player\n" +
            "# NOTE: This requires PacketEvents to work\n";

    static final String shulkerCullDistanceComment =
            "# How many blocks away a shulker needs to be to be culled\n" +
            "# Set to a number less than 0 to always cull shulkers\n" +
            "# NOTE: If a player interacts with a culled shulker it will behave similarly to a ghost block\n";

    static final String drawbridgeShulkerCullDistanceComment =
            "# How many blocks away a drawbridge shulker needs to be to be culled\n" +
            "# Kept larger than shulker-cull-distance so drawbridges remain solid while running and jumping across them\n";

    static final String spawnShulkersOnDoorComment =
            "# If shulkers should be spawned on the door, or far away\n" +
            "# When this is set to true the shulkers will be spawned near their final locations\n" +
            "# When this is set to false the shulkers will be spawned ~100k blocks above the world height to hide them while they are being set up\n" +
            "# Enabling this can help with compatibility with region plugins (Specifically if you are using regions to control mob spawning)\n" +
            "# By default this is enabled if PacketEvents is on the server and shulkers will instead be hidden during setup using packets\n";

    static final String playerSunkenIntoShulkerYExtraComment =
            "# Only change this setting if you are having issues with players being stuck inside of shulkers that are *not* moving upwards!\n" +
            "# This changes the extra distance that BDP will move a player upwards when they are detected to have sunken into a moving shulker\n" +
            "# This *may* help players who have poor ping.\n" +
            "# A reasonable value to begin testing at should be 0.1 rather than the default 0.05, however the optimal number will be different for every server.\n";

    static final String hideBarriersComment =
            "### Barrier Options\n" +
            "\n" +
            "# Use extra packets to hide barriers when they are far away\n" +
            "# This may have a medium performance impact, primarily fps\n";

    static final String movePlayerWithBarrierComment =
            "# Move players who are near the door in accordance with the direction of the door\n" +
            "# This may have a small performance impact, primarily tps\n";

    static final String checkForUpdatesComment =
            "### Other Options\n" +
            "\n" +
            "# Whether or not to check for updates via https://modrinth.com/\n" +
            "# Updates will only be checked for on startup\n";

    public static void load() {
        YamlConfiguration config = new YamlConfiguration();
        try {
            if (PLUGIN.getDataFolder().mkdirs()) {
                PLUGIN.getLogger().info("Created data folder");
            }
            if (!configFile.createNewFile()) {
                try (FileInputStream input = new FileInputStream(configFile)) {
                    config.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
                } catch (InvalidConfigurationException e) {
                    throw new RuntimeException(e);
                }
            } else {
                write();
                try (FileInputStream input = new FileInputStream(configFile)) {
                    config.loadFromString(new String(input.readAllBytes(), StandardCharsets.UTF_8));
                } catch (InvalidConfigurationException e) {
                    throw new RuntimeException(e);
                }
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }

        boolean needToUpgrade = false;
        int loadedConfigVersion = config.getInt("config-version", 1);
        if (!config.contains("config-version") || loadedConfigVersion < 2) {
            needToUpgrade = true;
        }
        configVersion = 2;

        if (config.isConfigurationSection("method")) {
            collisionMethod.put(DoorType.DOOR, CollisionMethod.safeValueOf(config.getString("method.door"), CollisionMethod.getDefaultValue(DoorType.DOOR)));
            collisionMethod.put(DoorType.DRAWBRIDGE, CollisionMethod.safeValueOf(config.getString("method.drawbridge"), CollisionMethod.getDefaultValue(DoorType.DRAWBRIDGE)));
            collisionMethod.put(DoorType.PORTCULLIS, CollisionMethod.safeValueOf(config.getString("method.portcullis"), CollisionMethod.getDefaultValue(DoorType.PORTCULLIS)));
            collisionMethod.put(DoorType.SLIDINGDOOR, CollisionMethod.safeValueOf(config.getString("method.sliding"), CollisionMethod.getDefaultValue(DoorType.SLIDINGDOOR)));
            if (loadedConfigVersion < 2) {
                for (DoorType dt : new DoorType[]{DoorType.DOOR, DoorType.PORTCULLIS, DoorType.SLIDINGDOOR}) {
                    if (collisionMethod.get(dt) == CollisionMethod.HAPPY_GHAST) {
                        collisionMethod.put(dt, CollisionMethod.getDefaultValue(dt));
                    }
                }
            }
        } else if (config.contains("method") && config.isString("method")) {
            CollisionMethod parsed = CollisionMethod.safeValueOf(config.getString("method"));
            collisionMethod.put(DoorType.DOOR, loadedConfigVersion < 2 && parsed == CollisionMethod.HAPPY_GHAST ? CollisionMethod.getDefaultValue(DoorType.DOOR) : parsed);
            collisionMethod.put(DoorType.DRAWBRIDGE, parsed);
            collisionMethod.put(DoorType.PORTCULLIS, loadedConfigVersion < 2 && parsed == CollisionMethod.HAPPY_GHAST ? CollisionMethod.getDefaultValue(DoorType.PORTCULLIS) : parsed);
            collisionMethod.put(DoorType.SLIDINGDOOR, loadedConfigVersion < 2 && parsed == CollisionMethod.HAPPY_GHAST ? CollisionMethod.getDefaultValue(DoorType.SLIDINGDOOR) : parsed);
            needToUpgrade = true;
        } else {
            warnMissing("method");
            collisionMethod.put(DoorType.DOOR, CollisionMethod.getDefaultValue(DoorType.DOOR));
            collisionMethod.put(DoorType.DRAWBRIDGE, CollisionMethod.getDefaultValue(DoorType.DRAWBRIDGE));
            collisionMethod.put(DoorType.PORTCULLIS, CollisionMethod.getDefaultValue(DoorType.PORTCULLIS));
            collisionMethod.put(DoorType.SLIDINGDOOR, CollisionMethod.getDefaultValue(DoorType.SLIDINGDOOR));
            needToUpgrade = true;
        }

        if (config.contains("ghast-scale")) {
            ghastScale = Math.max(0.0625, Math.min(2.0, config.getDouble("ghast-scale")));
        } else {
            warnMissing("ghast-scale");
            needToUpgrade = true;
        }

        if (config.contains("ghast-drawbridge-subdivisions")) {
            ghastDrawbridgeSubdivisions = Math.max(1, Math.min(8, config.getInt("ghast-drawbridge-subdivisions")));
        } else {
            warnMissing("ghast-drawbridge-subdivisions");
            needToUpgrade = true;
        }

        if (config.contains("merge-ghast-boxes")) {
            mergeGhastBoxes = config.getBoolean("merge-ghast-boxes");
        } else {
            warnMissing("merge-ghast-boxes");
            needToUpgrade = true;
        }

        if (config.contains("max-ghast-box-size")) {
            maxGhastBoxSize = Math.max(1, Math.min(4, config.getInt("max-ghast-box-size")));
        } else {
            warnMissing("max-ghast-box-size");
            needToUpgrade = true;
        }

        if (config.contains("use-ghast-collision-team")) {
            useGhastCollisionTeam = config.getBoolean("use-ghast-collision-team");
        } else {
            warnMissing("use-ghast-collision-team");
            needToUpgrade = true;
        }

        if (config.contains("ghast-force-non-collidable")) {
            ghastForceNonCollidable = config.getBoolean("ghast-force-non-collidable");
        } else {
            warnMissing("ghast-force-non-collidable");
            needToUpgrade = true;
        }

        if (config.contains("ghast-lead-prediction")) {
            ghastLeadPrediction = config.getBoolean("ghast-lead-prediction");
        } else {
            warnMissing("ghast-lead-prediction");
            needToUpgrade = true;
        }

        if (config.contains("ghast-delayed-removal")) {
            ghastDelayedRemoval = config.getBoolean("ghast-delayed-removal");
        } else {
            warnMissing("ghast-delayed-removal");
            needToUpgrade = true;
        }

        if (config.contains("ghast-top-y-bias")) {
            ghastTopYBias = config.getDouble("ghast-top-y-bias");
        } else {
            warnMissing("ghast-top-y-bias");
            needToUpgrade = true;
        }

        if (config.contains("debug-drawbridge-close-log")) {
            debugDrawbridgeCloseLog = config.getBoolean("debug-drawbridge-close-log");
        } else {
            warnMissing("debug-drawbridge-close-log");
            needToUpgrade = true;
        }

        if (config.contains("use-packet-colliders")) {
            usePacketColliders = config.getBoolean("use-packet-colliders");
        } else {
            warnMissing("use-packet-colliders");
            needToUpgrade = true;
        }

        if (config.contains("drawbridge-step-height")) {
            drawbridgeStepHeight = Math.max(0.6, Math.min(2.0, config.getDouble("drawbridge-step-height")));
        } else {
            warnMissing("drawbridge-step-height");
            needToUpgrade = true;
        }

        if (config.contains("drawbridge-rising-lift")) {
            drawbridgeRisingLift = config.getBoolean("drawbridge-rising-lift");
        } else {
            warnMissing("drawbridge-rising-lift");
            needToUpgrade = true;
        }

        if (config.contains("packet-collider-lead")) {
            packetColliderLead = Math.max(0.0, Math.min(3.0, config.getDouble("packet-collider-lead")));
        } else {
            warnMissing("packet-collider-lead");
            needToUpgrade = true;
        }

        if (config.contains("move-player-with-shulker")) {
            movePlayerWithShulker = config.getBoolean("move-player-with-shulker");
        } else {
            warnMissing("move-player-with-shulker");
            needToUpgrade = true;
        }

        if (config.contains("move-entity-with-shulker")) {
            moveEntityWithShulker = config.getBoolean("move-entity-with-shulker");
        } else {
            warnMissing("move-entity-with-shulker");
            needToUpgrade = true;
        }

        if (config.contains("correct-ending-clipping")) {
            correctEndingClipping = config.getBoolean("correct-ending-clipping");
        } else {
            warnMissing("correct-ending-clipping");
            needToUpgrade = true;
        }

        if (config.contains("cull-distant-shulkers")) {
            cullDistantShulkers = config.getBoolean("cull-distant-shulkers");
        } else {
            warnMissing("cull-distant-shulkers");
            needToUpgrade = true;
        }

        if (config.contains("shulker-cull-distance")) {
            int loadedCull = config.getInt("shulker-cull-distance");
            shulkerCullDistance = (loadedConfigVersion < 2 && loadedCull == 4) ? 24 : loadedCull;
        } else {
            warnMissing("shulker-cull-distance");
            needToUpgrade = true;
        }

        if (config.contains("drawbridge-shulker-cull-distance")) {
            drawbridgeShulkerCullDistance = config.getInt("drawbridge-shulker-cull-distance");
        } else {
            warnMissing("drawbridge-shulker-cull-distance");
            needToUpgrade = true;
        }

        if (config.contains("spawn-shulkers-on-door")) {
            spawnShulkersOnDoor = config.getBoolean("spawn-shulkers-on-door");
        } else {
            warnMissing("spawn-shulkers-on-door");
            needToUpgrade = true;
        }

        if (config.contains("player-sunken-into-shulker-y-extra")) {
            playerSunkenIntoShulkerYExtra = config.getDouble("player-sunken-into-shulker-y-extra");
        } else {
            warnMissing("player-sunken-into-shulker-y-extra");
            needToUpgrade = true;
        }

        if (config.contains("hide-barriers")) {
            hideBarriers = config.getBoolean("hide-barriers");
        } else {
            warnMissing("hide-barriers");
            needToUpgrade = true;
        }

        if (config.contains("move-players")) {
            warnUpgrade("move-players", "move-player-with-barrier");
            movePlayerWithBarrier = config.getBoolean("move-players");
            needToUpgrade = true;
        } else if (config.contains("move-player-with-barrier")) {
            movePlayerWithBarrier = config.getBoolean("move-player-with-barrier");
        } else {
            warnMissing("move-player-with-barrier");
            needToUpgrade = true;
        }

        if (config.contains("check-for-updates")) {
            checkForUpdates = config.getBoolean("check-for-updates");
        } else {
            warnMissing("check-for-updates");
            needToUpgrade = true;
        }

        if (needToUpgrade) {
            write();
        }
    }

    private static void warnUpgrade(String oldKey, String newKey) {
        PLUGIN.getLogger().warning("Found legacy key: " + oldKey);
        PLUGIN.getLogger().warning("It will be upgraded to: " + newKey);
    }

    private static void warnMissing(String key) {
        PLUGIN.getLogger().warning("Failed to find key: " + key);
        PLUGIN.getLogger().warning("The config will be refreshed with the default value for this key");
    }

    private static void write() {
        try (FileOutputStream output = new FileOutputStream(configFile, false)) {
            String builder =
                    "config-version: " + configVersion + "\n\n" +
                    collisionMethodComment +
                    "method:" +
                    "\n  door: " + collisionMethod.getOrDefault(DoorType.DOOR, CollisionMethod.getDefaultValue(DoorType.DOOR)) +
                    "\n  drawbridge: " + collisionMethod.getOrDefault(DoorType.DRAWBRIDGE, CollisionMethod.getDefaultValue(DoorType.DRAWBRIDGE)) +
                    "\n  portcullis: " + collisionMethod.getOrDefault(DoorType.PORTCULLIS, CollisionMethod.getDefaultValue(DoorType.PORTCULLIS)) +
                    "\n  sliding: " + collisionMethod.getOrDefault(DoorType.SLIDINGDOOR, CollisionMethod.getDefaultValue(DoorType.SLIDINGDOOR)) +
                    "\n\n" +
                    ghastScaleComment +
                    "ghast-scale: " + ghastScale +
                    "\n\n" +
                    ghastDrawbridgeSubdivisionsComment +
                    "ghast-drawbridge-subdivisions: " + ghastDrawbridgeSubdivisions +
                    "\n\n" +
                    mergeGhastBoxesComment +
                    "merge-ghast-boxes: " + mergeGhastBoxes +
                    "\n\n" +
                    maxGhastBoxSizeComment +
                    "max-ghast-box-size: " + maxGhastBoxSize +
                    "\n\n" +
                    useGhastCollisionTeamComment +
                    "use-ghast-collision-team: " + useGhastCollisionTeam +
                    "\n\n" +
                    ghastForceNonCollidableComment +
                    "ghast-force-non-collidable: " + ghastForceNonCollidable +
                    "\n\n" +
                    ghastLeadPredictionComment +
                    "ghast-lead-prediction: " + ghastLeadPrediction +
                    "\n\n" +
                    ghastDelayedRemovalComment +
                    "ghast-delayed-removal: " + ghastDelayedRemoval +
                    "\n\n" +
                    ghastTopYBiasComment +
                    "ghast-top-y-bias: " + ghastTopYBias +
                    "\n\n" +
                    debugDrawbridgeCloseLogComment +
                    "debug-drawbridge-close-log: " + debugDrawbridgeCloseLog +
                    "\n\n" +
                    usePacketCollidersComment +
                    "use-packet-colliders: " + usePacketColliders +
                    "\n\n" +
                    drawbridgeStepHeightComment +
                    "drawbridge-step-height: " + drawbridgeStepHeight +
                    "\n\n" +
                    drawbridgeRisingLiftComment +
                    "drawbridge-rising-lift: " + drawbridgeRisingLift +
                    "\n\n" +
                    packetColliderLeadComment +
                    "packet-collider-lead: " + packetColliderLead +
                    "\n\n" +
                    movePlayerWithShulkerComment +
                    "move-player-with-shulker: " + movePlayerWithShulker +
                    "\n\n" +
                    moveEntityWithShulkerComment +
                    "move-entity-with-shulker: " + moveEntityWithShulker +
                    "\n\n" +
                    correctEndingClippingComment +
                    "correct-ending-clipping: " + correctEndingClipping +
                    "\n\n" +
                    cullDistantShulkersComment +
                    "cull-distant-shulkers: " + cullDistantShulkers +
                    "\n\n" +
                    shulkerCullDistanceComment +
                    "shulker-cull-distance: " + shulkerCullDistance +
                    "\n\n" +
                    drawbridgeShulkerCullDistanceComment +
                    "drawbridge-shulker-cull-distance: " + drawbridgeShulkerCullDistance +
                    "\n\n" +
                    spawnShulkersOnDoorComment +
                    "spawn-shulkers-on-door: " + spawnShulkersOnDoor +
                    "\n\n" +
                    playerSunkenIntoShulkerYExtraComment +
                    "player-sunken-into-shulker-y-extra: " + playerSunkenIntoShulkerYExtra +
                    "\n\n" +
                    hideBarriersComment +
                    "hide-barriers: " + hideBarriers +
                    "\n\n" +
                    movePlayerWithBarrierComment +
                    "move-player-with-barrier: " + movePlayerWithBarrier +
                    "\n\n" +
                    checkForUpdatesComment +
                    "check-for-updates: " + checkForUpdates +
                    "\n";
            output.write(builder.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    public static Map<DoorType, CollisionMethod> getCollisionMethod() {
        return collisionMethod;
    }

    public static boolean movePlayerWithShulker() {
        return movePlayerWithShulker;
    }

    public static boolean moveEntityWithShulker() {
        return moveEntityWithShulker;
    }

    public static boolean correctEndingClipping() {
        return correctEndingClipping;
    }

    public static boolean cullDistantShulkers() {
        return cullDistantShulkers;
    }

    public static int shulkerCullDistance() {
        return shulkerCullDistance;
    }

    public static int drawbridgeShulkerCullDistance() {
        return drawbridgeShulkerCullDistance;
    }

    public static boolean spawnShulkersOnDoor() {
        return spawnShulkersOnDoor;
    }

    public static double playerSunkenIntoShulkerYExtra() {
        return playerSunkenIntoShulkerYExtra;
    }

    public static boolean hideBarriers() {
        return hideBarriers;
    }

    public static boolean movePlayerWithBarrier() {
        return movePlayerWithBarrier;
    }

    public static double ghastScale() {
        return ghastScale;
    }

    public static int ghastDrawbridgeSubdivisions() {
        return ghastDrawbridgeSubdivisions;
    }

    public static boolean mergeGhastBoxes() {
        return mergeGhastBoxes;
    }

    public static int maxGhastBoxSize() {
        return maxGhastBoxSize;
    }

    public static boolean useGhastCollisionTeam() {
        return useGhastCollisionTeam;
    }

    public static boolean ghastForceNonCollidable() {
        return ghastForceNonCollidable;
    }

    public static boolean ghastLeadPrediction() {
        return ghastLeadPrediction;
    }

    public static boolean ghastDelayedRemoval() {
        return ghastDelayedRemoval;
    }

    public static double ghastTopYBias() {
        return ghastTopYBias;
    }

    public static boolean debugDrawbridgeCloseLog() {
        return debugDrawbridgeCloseLog;
    }

    public static boolean usePacketColliders() {
        return usePacketColliders && PLUGIN.getServer().getPluginManager().isPluginEnabled("packetevents");
    }

    public static double drawbridgeStepHeight() {
        return drawbridgeStepHeight;
    }

    public static boolean drawbridgeRisingLift() {
        return drawbridgeRisingLift;
    }

    public static double packetColliderLead() {
        return packetColliderLead;
    }

    public static boolean checkForUpdates() {
        return checkForUpdates;
    }
}
