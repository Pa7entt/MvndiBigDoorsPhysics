package net.bonn2.bigdoorsphysics.ghastmethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.Config;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.HappyGhast;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ColliderGhast {

    public static final String CUSTOM_NAME = "BigDoorsPhysicsG";
    public static final String COLLISION_TEAM_NAME = "bdp_ghast_nocollide";
    private static final double MAX_LEAD_DELTA_SQ = 4.0;
    private static final Set<UUID> OWNED_UUIDS = ConcurrentHashMap.newKeySet();

    private final Location spawnLocation;
    private final double scale;
    private final Entity anchorBlock;
    private final @Nullable Entity secondAnchorBlock;
    private final double secondAnchorWeight;
    private final Vector anchorOffset;
    private final boolean logCloseError;
    private final AtomicInteger tickCounter = new AtomicInteger(0);

    private volatile HappyGhast ghast;
    private volatile ScheduledTask tickTask;
    private volatile Location prevAnchorLoc;
    private volatile Location lastTargetLoc;
    private volatile boolean stopped = false;

    public ColliderGhast(
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @NotNull Vector anchorOffset
    ) {
        this(spawnLocation, scale, anchorBlock, null, 0.0, anchorOffset, false);
    }

    public ColliderGhast(
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @NotNull Vector anchorOffset,
            boolean logCloseError
    ) {
        this(spawnLocation, scale, anchorBlock, null, 0.0, anchorOffset, logCloseError);
    }

    public ColliderGhast(
            @NotNull Location spawnLocation,
            double scale,
            @NotNull Entity anchorBlock,
            @Nullable Entity secondAnchorBlock,
            double secondAnchorWeight,
            @NotNull Vector anchorOffset,
            boolean logCloseError
    ) {
        this.spawnLocation = spawnLocation.clone();
        this.scale = scale;
        this.anchorBlock = anchorBlock;
        this.secondAnchorBlock = secondAnchorBlock;
        this.secondAnchorWeight = secondAnchorWeight;
        this.anchorOffset = anchorOffset.clone();
        this.logCloseError = logCloseError;
    }

    public @NotNull Location getSpawnLocation() {
        return spawnLocation;
    }

    public @Nullable HappyGhast getGhast() {
        return ghast;
    }

    public static boolean isOwnedUUID(@NotNull UUID uuid) {
        return OWNED_UUIDS.contains(uuid);
    }

    public static void trackOwnedUUID(@NotNull UUID uuid) {
        OWNED_UUIDS.add(uuid);
    }

    public static void untrackOwnedUUID(@NotNull UUID uuid) {
        OWNED_UUIDS.remove(uuid);
    }

    public static void configurePlatformGhast(@NotNull HappyGhast entity, double scale) {
        OWNED_UUIDS.add(entity.getUniqueId());
        entity.setAdult();
        entity.setAgeLock(true);
        entity.setBreed(false);
        entity.setCustomName(CUSTOM_NAME);
        entity.setCustomNameVisible(false);
        entity.setInvisible(true);
        entity.setSilent(true);
        entity.setAI(false);
        entity.setAware(false);
        entity.setGravity(false);
        entity.setInvulnerable(true);
        entity.setCanPickupItems(false);
        entity.setRemoveWhenFarAway(false);
        entity.setPersistent(false);

        if (Config.useGhastCollisionTeam()) {
            entity.setCollidable(!Config.ghastForceNonCollidable());
            addEntityToCollisionTeam(entity);
        } else {
            entity.setCollidable(false);
        }

        AttributeInstance scaleAttr = entity.getAttribute(Attribute.SCALE);
        if (scaleAttr != null) {
            scaleAttr.setBaseValue(scale);
        }

        AttributeInstance knockbackAttr = entity.getAttribute(Attribute.KNOCKBACK_RESISTANCE);
        if (knockbackAttr != null) {
            knockbackAttr.setBaseValue(1.0);
        }
    }

    public static void ensureCollisionTeamExists() {
        Bukkit.getGlobalRegionScheduler().execute(PLUGIN, () -> {
            Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            Team team = board.getTeam(COLLISION_TEAM_NAME);
            if (team == null) {
                team = board.registerNewTeam(COLLISION_TEAM_NAME);
                team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            } else if (team.getOption(Team.Option.COLLISION_RULE) != Team.OptionStatus.NEVER) {
                team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            }
        });
    }

    public static void ensureCollisionTeamExistsForPlayer(@NotNull Player player) {
        ensureCollisionTeamExists();
        player.getScheduler().run(PLUGIN, task -> {
            if (!player.isOnline()) {
                return;
            }
            Scoreboard mainBoard = Bukkit.getScoreboardManager().getMainScoreboard();
            Scoreboard playerBoard = player.getScoreboard();
            if (playerBoard != mainBoard) {
                Team team = playerBoard.getTeam(COLLISION_TEAM_NAME);
                if (team == null) {
                    team = playerBoard.registerNewTeam(COLLISION_TEAM_NAME);
                    team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
                } else if (team.getOption(Team.Option.COLLISION_RULE) != Team.OptionStatus.NEVER) {
                    team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
                }
            }
        }, null);
    }

    public static void addEntityToCollisionTeam(@NotNull Entity entity) {
        if (!Config.useGhastCollisionTeam()) {
            return;
        }
        String entry = (entity instanceof Player player) ? player.getName() : entity.getUniqueId().toString();
        addEntriesToCollisionTeam(java.util.List.of(entry), false);
    }

    public static void removeEntityFromCollisionTeam(@NotNull Entity entity) {
        if (!Config.useGhastCollisionTeam()) {
            return;
        }
        String entry = (entity instanceof Player player) ? player.getName() : entity.getUniqueId().toString();
        removeEntriesFromCollisionTeam(java.util.List.of(entry), false);
    }

    public static void addEntriesToCollisionTeam(@NotNull java.util.Collection<String> entries, boolean force) {
        if ((!force && !Config.useGhastCollisionTeam()) || entries.isEmpty()) {
            return;
        }
        java.util.List<String> snapshot = new java.util.ArrayList<>(entries);
        Bukkit.getGlobalRegionScheduler().execute(PLUGIN, () -> {
            Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            Team team = board.getTeam(COLLISION_TEAM_NAME);
            if (team == null) {
                team = board.registerNewTeam(COLLISION_TEAM_NAME);
                team.setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
            }
            team.addEntries(snapshot);
        });
    }

    public static void removeEntriesFromCollisionTeam(@NotNull java.util.Collection<String> entries, boolean force) {
        if ((!force && !Config.useGhastCollisionTeam()) || entries.isEmpty()) {
            return;
        }
        java.util.List<String> snapshot = new java.util.ArrayList<>(entries);
        Bukkit.getGlobalRegionScheduler().execute(PLUGIN, () -> {
            Scoreboard board = Bukkit.getScoreboardManager().getMainScoreboard();
            Team team = board.getTeam(COLLISION_TEAM_NAME);
            if (team != null) {
                team.removeEntries(snapshot);
            }
        });
    }

    public void spawnAndStart() {
        if (stopped) {
            return;
        }
        World world = spawnLocation.getWorld();
        if (world == null) {
            return;
        }

        double yBias = Config.ghastTopYBias();
        Location initialTarget = yBias != 0.0
                ? spawnLocation.clone().add(0.0, yBias, 0.0)
                : spawnLocation.clone();
        if (secondAnchorBlock == null) {
            if (Bukkit.isOwnedByCurrentRegion(anchorBlock) && anchorBlock.isValid()) {
                this.prevAnchorLoc = anchorBlock.getLocation().clone();
            }
        } else if (Bukkit.isOwnedByCurrentRegion(anchorBlock) && anchorBlock.isValid()
                && Bukkit.isOwnedByCurrentRegion(secondAnchorBlock) && secondAnchorBlock.isValid()) {
            this.prevAnchorLoc = interpolateLocation(
                    anchorBlock.getLocation(),
                    secondAnchorBlock.getLocation(),
                    secondAnchorWeight
            );
        }

        HappyGhast spawned = world.spawn(initialTarget, HappyGhast.class, entity -> configurePlatformGhast(entity, scale));
        if (stopped) {
            OWNED_UUIDS.remove(spawned.getUniqueId());
            removeEntityFromCollisionTeam(spawned);
            spawned.remove();
            return;
        }
        this.ghast = spawned;
        this.lastTargetLoc = initialTarget.clone();
        this.tickTask = spawned.getScheduler().runAtFixedRate(
                PLUGIN,
                task -> tick(spawned, task),
                this::cleanupAfterRetired,
                1L,
                1L
        );
    }

    private void tick(@NotNull HappyGhast currentGhast, @NotNull ScheduledTask task) {
        if (stopped || !currentGhast.isValid()) {
            task.cancel();
            cleanupAfterRetired();
            return;
        }

        if (secondAnchorBlock == null) {
            if (Bukkit.isOwnedByCurrentRegion(anchorBlock)) {
                if (!anchorBlock.isValid()) {
                    return;
                }
                updateFromAnchorLocation(currentGhast, anchorBlock.getLocation());
            } else {
                anchorBlock.getScheduler().run(PLUGIN, anchorTask -> {
                    if (stopped || !anchorBlock.isValid()) {
                        return;
                    }
                    Location anchorLoc = anchorBlock.getLocation();
                    currentGhast.getScheduler().run(PLUGIN, ghastTask -> {
                        if (!stopped && currentGhast.isValid()) {
                            updateFromAnchorLocation(currentGhast, anchorLoc);
                        }
                    }, null);
                }, null);
            }
            return;
        }

        if (Bukkit.isOwnedByCurrentRegion(anchorBlock) && Bukkit.isOwnedByCurrentRegion(secondAnchorBlock)) {
            if (!anchorBlock.isValid() || !secondAnchorBlock.isValid()) {
                return;
            }
            Location interp = interpolateLocation(
                    anchorBlock.getLocation(),
                    secondAnchorBlock.getLocation(),
                    secondAnchorWeight
            );
            updateFromAnchorLocation(currentGhast, interp);
        } else {
            anchorBlock.getScheduler().run(PLUGIN, firstTask -> {
                if (stopped || !anchorBlock.isValid()) {
                    return;
                }
                Location firstLoc = anchorBlock.getLocation();
                secondAnchorBlock.getScheduler().run(PLUGIN, secondTask -> {
                    if (stopped || !secondAnchorBlock.isValid()) {
                        return;
                    }
                    Location interp = interpolateLocation(
                            firstLoc,
                            secondAnchorBlock.getLocation(),
                            secondAnchorWeight
                    );
                    currentGhast.getScheduler().run(PLUGIN, ghastTask -> {
                        if (!stopped && currentGhast.isValid()) {
                            updateFromAnchorLocation(currentGhast, interp);
                        }
                    }, null);
                }, null);
            }, null);
        }
    }

    private static @NotNull Location interpolateLocation(@NotNull Location a, @NotNull Location b, double weight) {
        double wA = 1.0 - weight;
        return new Location(
                a.getWorld(),
                a.getX() * wA + b.getX() * weight,
                a.getY() * wA + b.getY() * weight,
                a.getZ() * wA + b.getZ() * weight,
                0.0f,
                0.0f
        );
    }

    private void updateFromAnchorLocation(@NotNull HappyGhast currentGhast, @NotNull Location anchorLoc) {
        boolean useLead = Config.ghastLeadPrediction();
        double yBias = Config.ghastTopYBias();

        Vector delta = new Vector(0.0, 0.0, 0.0);
        if (useLead || logCloseError) {
            Location prevAnchor = this.prevAnchorLoc;
            if (prevAnchor != null && prevAnchor.getWorld() == anchorLoc.getWorld()) {
                delta.setX(anchorLoc.getX() - prevAnchor.getX());
                delta.setY(anchorLoc.getY() - prevAnchor.getY());
                delta.setZ(anchorLoc.getZ() - prevAnchor.getZ());
                if (delta.lengthSquared() > MAX_LEAD_DELTA_SQ) {
                    delta.zero();
                }
            }
            this.prevAnchorLoc = anchorLoc.clone();
        }

        Location idealBlockLoc = anchorLoc.clone().add(anchorOffset);
        if (logCloseError) {
            int tick = tickCounter.incrementAndGet();
            Location currentGhastLoc = currentGhast.getLocation();
            double dx = currentGhastLoc.getX() - idealBlockLoc.getX();
            double dy = (currentGhastLoc.getY() - yBias) - idealBlockLoc.getY();
            double dz = currentGhastLoc.getZ() - idealBlockLoc.getZ();
            double err = Math.sqrt(dx * dx + dy * dy + dz * dz);
            PLUGIN.getLogger().info(String.format(
                    "[Drawbridge CLOSE t=%d] err=%.4f (dx=%.4f dy=%.4f dz=%.4f) ghast=(%.3f,%.3f,%.3f) block=(%.3f,%.3f,%.3f) delta=(%.4f,%.4f,%.4f)",
                    tick,
                    err,
                    dx,
                    dy,
                    dz,
                    currentGhastLoc.getX(),
                    currentGhastLoc.getY(),
                    currentGhastLoc.getZ(),
                    idealBlockLoc.getX(),
                    idealBlockLoc.getY(),
                    idealBlockLoc.getZ(),
                    delta.getX(),
                    delta.getY(),
                    delta.getZ()
            ));
        }

        Location nextTarget = idealBlockLoc;
        if (useLead) {
            nextTarget.add(delta);
        }
        if (yBias != 0.0) {
            nextTarget.add(0.0, yBias, 0.0);
        }
        moveIfNeeded(currentGhast, nextTarget);
    }

    private void moveIfNeeded(@NotNull HappyGhast currentGhast, @NotNull Location nextLoc) {
        nextLoc.setYaw(0.0f);
        nextLoc.setPitch(0.0f);
        Location prev = this.lastTargetLoc;
        if (prev != null && prev.getWorld() == nextLoc.getWorld() && prev.distanceSquared(nextLoc) < 1e-8) {
            return;
        }
        this.lastTargetLoc = nextLoc.clone();
        currentGhast.teleportAsync(nextLoc);
    }

    /**
     * Delays removal until BigDoors finishes placing solid blocks, then pushes any overlapping
     * entities safely out of the placed blocks on each entity's own Folia scheduler.
     */
    public void finishAndRemoveAfterDelay(@NotNull Set<UUID> adjustedEntities) {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        HappyGhast current = this.ghast;
        if (current == null) {
            return;
        }

        current.getScheduler().runDelayed(PLUGIN, delayedTask -> {
            if (!current.isValid()) {
                cleanupAfterRetired();
                return;
            }

            if (Config.correctEndingClipping()) {
                Location ghastLoc = current.getLocation();
                World world = ghastLoc.getWorld();
                if (world != null) {
                    BoundingBox ghastBox = current.getBoundingBox();
                    BoundingBox probeBox = ghastBox.clone().shift(new Vector(0.0, 0.1, 0.0));
                    double centerY = ghastBox.getCenterY();

                    double topY = ghastBox.getMaxY();
                    int bx = ghastLoc.getBlockX();
                    int bz = ghastLoc.getBlockZ();
                    int startY = (int) Math.floor(ghastBox.getMaxY() - 0.05);
                    for (int checkY = startY; checkY <= startY + 2; checkY++) {
                        if (world.getBlockAt(bx, checkY, bz).getType().isSolid()) {
                            topY = Math.max(topY, checkY + 1.0);
                        }
                    }

                    final double resolvedTopY = topY;
                    for (Entity entity : world.getNearbyEntities(ghastLoc, 2.0, 2.0, 2.0)) {
                        if (entity instanceof FallingBlock
                                || entity instanceof HappyGhast
                                || Objects.equals(entity.getCustomName(), CUSTOM_NAME)
                                || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsS")
                                || Objects.equals(entity.getCustomName(), "BigDoorsPhysicsAS")) {
                            continue;
                        }
                        if (entity.getBoundingBox().overlaps(probeBox) && adjustedEntities.add(entity.getUniqueId())) {
                            double extra = (entity instanceof Player) ? Config.playerSunkenIntoShulkerYExtra() : 0.05;
                            entity.getScheduler().run(PLUGIN, entityTask -> {
                                if (!entity.isValid()) {
                                    return;
                                }
                                Location entityLoc = entity.getLocation();
                                double entityY = entityLoc.getY();
                                double safeTopY = resolvedTopY;
                                int ebX = entityLoc.getBlockX();
                                int ebY = entityLoc.getBlockY();
                                int ebZ = entityLoc.getBlockZ();
                                for (int checkY = ebY; checkY <= ebY + 2; checkY++) {
                                    if (world.getBlockAt(ebX, checkY, ebZ).getType().isSolid()) {
                                        safeTopY = Math.max(safeTopY, checkY + 1.0);
                                    }
                                }
                                if (entityY > centerY - 0.15 && entityY < safeTopY - 0.02) {
                                    double deltaY = (safeTopY - entityY) + extra;
                                    entity.teleportAsync(entityLoc.add(0.0, deltaY, 0.0));
                                }
                            }, null);
                        }
                    }
                }
            }

            OWNED_UUIDS.remove(current.getUniqueId());
            removeEntityFromCollisionTeam(current);
            current.remove();
        }, this::cleanupAfterRetired, 2L);
    }

    private void cleanupAfterRetired() {
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
            removeEntityFromCollisionTeam(current);
        }
    }

    public void remove() {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
            removeEntityFromCollisionTeam(current);
            current.getScheduler().run(PLUGIN, scheduledTask -> {
                if (current.isValid()) {
                    current.remove();
                }
            }, null);
        }
    }

    public void removeImmediate() {
        stopped = true;
        ScheduledTask task = this.tickTask;
        if (task != null) {
            task.cancel();
        }
        HappyGhast current = this.ghast;
        if (current != null) {
            OWNED_UUIDS.remove(current.getUniqueId());
            try {
                if (current.isValid()) {
                    current.remove();
                }
            } catch (Throwable ignored) {
            }
        }
    }
}
