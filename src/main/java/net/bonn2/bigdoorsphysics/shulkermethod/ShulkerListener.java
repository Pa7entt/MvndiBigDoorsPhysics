package net.bonn2.bigdoorsphysics.shulkermethod;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.bonn2.bigdoorsphysics.util.CollisionMethod;
import net.bonn2.bigdoorsphysics.util.Config;
import net.bonn2.bigdoorsphysics.util.SchedulerUtil;
import nl.pim16aap2.bigDoors.BigDoors;
import nl.pim16aap2.bigDoors.events.DoorEventToggleEnd;
import nl.pim16aap2.bigDoors.events.DoorEventToggleStart;
import nl.pim16aap2.bigDoors.moveBlocks.BlockMover;
import nl.pim16aap2.bigDoors.util.MyBlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static net.bonn2.bigdoorsphysics.BigDoorsPhysics.PLUGIN;

public class ShulkerListener implements Listener {

    private final Map<Long, BlockMover> BLOCK_MOVERS = new ConcurrentHashMap<>();
    private final Map<Long, List<ColliderShulker>> COLLIDERS = new ConcurrentHashMap<>();
    private final Map<Long, ScheduledTask> DOOR_TASKS = new ConcurrentHashMap<>();
    private final Set<UUID> ENTITY_UUIDS = ConcurrentHashMap.newKeySet();

    public Map<Long, List<ColliderShulker>> getColliders() {
        return COLLIDERS;
    }

    @EventHandler
    public void onBigDoorsToggleStart(@NotNull DoorEventToggleStart startEvent) {
        if (!Config.getCollisionMethod().getOrDefault(startEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (startEvent.instantOpen()) {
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
        if (!Config.getCollisionMethod().getOrDefault(endEvent.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }
        if (endEvent.instantOpen()) {
            return;
        }
        long doorUid = endEvent.getDoor().getDoorUID();
        ScheduledTask task = DOOR_TASKS.remove(doorUid);
        if (task != null) {
            task.cancel();
        }
        BLOCK_MOVERS.remove(doorUid);

        List<ColliderShulker> blocks = COLLIDERS.remove(doorUid);
        if (blocks != null) {
            for (ColliderShulker block : blocks) {
                ENTITY_UUIDS.removeAll(block.getUUIDs());
                block.finishAndRemove();
            }
        }
    }

    private void updateDoor(long id, @NotNull ScheduledTask task) {
        BlockMover mover = BLOCK_MOVERS.get(id);
        if (mover == null) {
            task.cancel();
            return;
        }
        if (!Config.getCollisionMethod().getOrDefault(mover.getDoor().getType(), CollisionMethod.NONE).equals(CollisionMethod.SHULKER)) {
            return;
        }

        List<MyBlockData> doorBlocks = mover.getSavedBlocks();
        if (doorBlocks.isEmpty()) {
            return;
        }

        List<ColliderShulker> existingShulkers = COLLIDERS.get(id);
        if (existingShulkers != null) {
            int count = Math.min(existingShulkers.size(), doorBlocks.size());
            for (int i = 0; i < count; i++) {
                MyBlockData doorBlock = doorBlocks.get(i);
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                existingShulkers.get(i).move(doorBlock.getFBlock().getLocation(), doorBlock.getFBlock().getVelocity());
            }
        } else {
            List<ColliderShulker> shulkers = new ArrayList<>(doorBlocks.size());
            for (MyBlockData doorBlock : doorBlocks) {
                if (doorBlock.getFBlock() == null) {
                    continue;
                }
                ColliderShulker collider = new ColliderShulker(doorBlock.getFBlock().getLocation());
                shulkers.add(collider);
            }
            COLLIDERS.put(id, shulkers);
            for (ColliderShulker collider : shulkers) {
                SchedulerUtil.runOnRegion(PLUGIN, collider.getSpawnLocation(), () -> {
                    collider.place();
                    ENTITY_UUIDS.addAll(collider.getUUIDs());
                });
            }
        }
    }

    @EventHandler
    public void protectShulkers(@NotNull EntityDamageEvent event) {
        if (ENTITY_UUIDS.contains(event.getEntity().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    public void shutdown() {
        for (ScheduledTask task : DOOR_TASKS.values()) {
            task.cancel();
        }
        DOOR_TASKS.clear();
        BLOCK_MOVERS.clear();
        for (List<ColliderShulker> shulkers : COLLIDERS.values()) {
            for (ColliderShulker shulker : shulkers) {
                ENTITY_UUIDS.removeAll(shulker.getUUIDs());
                shulker.removeImmediate();
            }
        }
        COLLIDERS.clear();
        ENTITY_UUIDS.clear();
    }
}
