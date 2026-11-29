package com.ghost.cheatmenu.helper;

import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.ai.TargetPredicate;
import net.minecraft.entity.mob.HostileEntity;
import net.minecraft.entity.mob.CreeperEntity;
import net.minecraft.entity.passive.IronGolemEntity;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Vec3d;

/**
 * 铁傀儡索敌增强
 *
 * 原版 1.16.5 的 IronGolemEntity 索敌条件里写着：
 *     entity instanceof Monster && !(entity instanceof CreeperEntity)
 * —— 明确排除了苦力怕。所以原版铁傀儡永远不打苦力怕。
 *
 * 本类不修改原版代码（不碰 mixin，避免崩溃/联机被判定非法），
 * 而是在客户端每 tick 给附近的铁傀儡手动 setTarget：
 *   - 范围内所有 HostileEntity（含 CreeperEntity / 蜘蛛 / 骷髅 / 僵尸 / 女巫…）
 *   - 距离最近的优先
 *   - 只对玩家 48 格内的铁傀儡生效（不影响远处村庄）
 * 客户端 setTarget 对单机内置服务端直接生效；联机时只是本地表现，
 * 服务端仍按原版逻辑（这点猫娘不隐瞒）。
 */
public class IronGolemTargeting {

    /** 铁傀儡索敌半径（格） */
    private static final double GOLEM_RANGE = 32.0;
    /** 只在玩家这个半径内处理铁傀儡，避免遍历全图 */
    private static final double PLAYER_RANGE = 48.0;
    /** 每隔几 tick 刷新一次（2 tick = 0.1 秒，够快又不卡） */
    private static final int INTERVAL = 2;

    private static int counter = 0;

    public static void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null) return;
        if (++counter % INTERVAL != 0) return;

        Vec3d pp = mc.player.getPos();
        Box playerBox = new Box(
                pp.x - PLAYER_RANGE, pp.y - PLAYER_RANGE, pp.z - PLAYER_RANGE,
                pp.x + PLAYER_RANGE, pp.y + PLAYER_RANGE, pp.z + PLAYER_RANGE);

        // 1) 收集附近的铁傀儡
        java.util.List<IronGolemEntity> golems = mc.world.getEntitiesByClass(
                IronGolemEntity.class, playerBox, e -> e.isAlive());

        if (golems.isEmpty()) return;

        // 2) 收集附近的敌对生物（含苦力怕）
        java.util.List<HostileEntity> hostiles = mc.world.getEntitiesByClass(
                HostileEntity.class, playerBox, e -> e.isAlive());

        if (hostiles.isEmpty()) return;

        // 3) 每个铁傀儡锁定最近的敌对生物
        for (IronGolemEntity golem : golems) {
            // 已经有目标且目标还活着 + 在范围内 → 不打断（避免每 tick 抖动）
            LivingEntity cur = golem.getTarget();
            if (cur != null && cur.isAlive()
                    && cur.squaredDistanceTo(golem) <= GOLEM_RANGE * GOLEM_RANGE) {
                continue;
            }

            HostileEntity best = null;
            double bestD = Double.MAX_VALUE;
            for (HostileEntity h : hostiles) {
                double d = h.squaredDistanceTo(golem);
                if (d > GOLEM_RANGE * GOLEM_RANGE) continue;
                // 苦力怕优先（原版完全不打它，威胁最大）
                double score = (h instanceof CreeperEntity) ? d * 0.25 : d;
                if (score < bestD) {
                    bestD = score;
                    best = h;
                }
            }
            if (best != null) {
                golem.setTarget(best);
            }
        }
    }
}