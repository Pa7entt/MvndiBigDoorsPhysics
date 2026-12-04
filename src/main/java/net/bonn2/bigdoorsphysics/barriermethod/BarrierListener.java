package net.bonn2.bigdoorsphysics.barriermethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.BigDoors;
import nl.pim16aap2.bigDoors.events.DoorEventToggleEnd;
import nl.pim16aap2.bigDoors.events.DoorEventToggleStart;
import nl.pim16aap2.bigDoors.moveBlocks.BlockMover;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class BarrierListener implements Listener {

    private final Map<Long, BlockMover> BLOCK_MOVERS = new ConcurrentHashMap<>();
    private final Map<Long, List<ColliderBlock>> COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> DOOR_TASKS = new ConcurrentHashMap<>();

    public Map<Long, List<ColliderBlock>> getColliders() {
        return COLLIDERS;
    }

    @EventHandler
    public void onBigDoorsToggleStart(@NotNull DoorEventToggleStart startEvent) {
        if (startEvent.instantOpen()) {
            return;
        }
        if (!Config.getCollisionMethod().getOrDefault(startEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.BARRIER)) {
            return;
        }
        long doorUid = startEvent.getDoor().getDoorUID();
        BlockMover mover = BigDoors.get().getCommander().getBlockMover(doorUid);
        if (mover == null) {
            return;
        }
        BLOCK_MOVERS.put(doorUid, mover);
        ScheduledTask existing = DOOR_TASKS.remove(doorUid);
        if (existing != null) {
            existing.cancel();
        }
        ScheduledTask task = SchedulerUtil.runRegionAtFixedRate(
                PLUGIN,
                startEvent.getDoor().getMinimum(),
                scheduledTask -> updateDoor(doorUid, scheduledTask),
                1L,
                1L
        );
        DOOR_TASKS.put(doorUid, task);
    }

    @EventHandler
    public void onBigDoorsToggleEnd(@NotNull DoorEventToggleEnd endEvent) {
        if (endEvent.instantOpen()) {
            return;
        }
        if (!Config.getCollisionMethod().getOrDefault(endEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.BARRIER)) {
            return;
        }
        long doorUid = endEvent.getDoor().getDoorUID();
        ScheduledTask task = DOOR_TASKS.remove(doorUid);
        if (task != null) {
            task.cancel();
        }
        BLOCK_MOVERS.remove(doorUid);

        List<ColliderBlock> blocks = COLLIDERS.remove(doorUid);
        if (blocks != null) {
            for (ColliderBlock block : blocks) {
                SchedulerUtil.runOnRegion(PLUGIN, block.location, block::remove);
            }
        }
    }

    private void updateDoor(long id, @NotNull ScheduledTask task) {
        BlockMover mover = BLOCK_MOVERS.get(id);
        if (mover == null) {
            task.cancel();
            return;
        }
        if (!Config.getCollisionMethod().getOrDefault(mover.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.BARRIER)) {
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        List<ColliderBlock> oldBlocks = COLLIDERS.get(id);
        if (oldBlocks != null) {
            List<ColliderBlock> blocks = new ArrayList<>(doorBlocks.size());
            for (MyBlockData doorBlock : doorBlocks) {
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                Location fLoc = doorBlock.getFBlock().getLocation();
                Location direction = new Location(fLoc.getWorld(), 0, 0, 0);
                if (Config.movePlayerWithBarrier()) {
                    Vector velocity = doorBlock.getFBlock().getVelocity();
                    if (velocity.getX() > 0) direction.add(1, 0, 0);
                    if (velocity.getX() < 0) direction.add(-1, 0, 0);
                    if (velocity.getY() > 0) direction.add(0, 1, 0);
                    if (velocity.getY() < 0) direction.add(0, -1, 0);
                    if (velocity.getZ() > 0) direction.add(0, 0, 1);
                    if (velocity.getZ() < 0) direction.add(0, 0, -1);
                }
                Location blockLoc = fLoc.clone().add(0, 0.1, 0).getBlock().getLocation().add(0.5, 0.5, 0.5);
                blocks.add(new ColliderBlock(blockLoc, direction));
            }
            COLLIDERS.put(id, blocks);

            for (ColliderBlock oldBlock : oldBlocks) {
                SchedulerUtil.runOnRegion(PLUGIN, oldBlock.location, oldBlock::remove);
            }
            for (ColliderBlock newBlock : blocks) {
                SchedulerUtil.runOnRegion(PLUGIN, newBlock.location, newBlock::place);
            }
        } else {
            List<ColliderBlock> blocks = new ArrayList<>(doorBlocks.size());
            for (MyBlockData doorBlock : doorBlocks) {
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                Location fLoc = doorBlock.getFBlock().getLocation();
                Location blockLoc = fLoc.clone().add(0, 0.1, 0).getBlock().getLocation().add(0.5, 0.5, 0.5);
                blocks.add(new ColliderBlock(blockLoc, new Location(fLoc.getWorld(), 0, 0, 0)));
            }
            COLLIDERS.put(id, blocks);

            for (ColliderBlock newBlock : blocks) {
                SchedulerUtil.runOnRegion(PLUGIN, newBlock.location, newBlock::place);
            }
        }
    }

    public void shutdown() {
        for (ScheduledTask task : DOOR_TASKS.values()) {
            task.cancel();
        }
        DOOR_TASKS.clear();
        BLOCK_MOVERS.clear();
        for (List<ColliderBlock> blocks : COLLIDERS.values()) {
            for (ColliderBlock block : blocks) {
                try {
                    block.remove();
                } catch (Throwable ignored) {
                }
            }
        }
        COLLIDERS.clear();
    }
}
