package com.ghost.cheatmenu.helper;

import com.ghost.cheatmenu.Cheats;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;

/**
 * 区块边框显示
 *
 * 手搓红石机器（刷铁机、刷怪塔）时最需要的功能：一眼看清 16×16 区块边界，
 * 判断机器跨了几个区块、村民/僵尸/床是否在同一村庄范围内。
 *
 * 画法：
 *  - 玩家所在区块 + 周围 R 个区块（默认 4，即 9×9=81 个区块）
 *  - 每个区块在 y=0..256 画 4 条竖直棱（用玩家脚下的高度范围压缩到 ±32 格）
 *  - 玩家所在区块用亮黄色高亮，其余用淡青
 *  - 只在 48 格范围内绘制，远的自动跳过（省性能）
 */
public class ChunkBorder {

    /** 显示半径（区块数）：4 = 玩家周围 9×9 个区块 */
    private static final int R = 4;
    /** 竖直方向绘制高度（格）：从玩家脚下往上/往下各这么多 */
    private static final int V_UP = 40;
    private static final int V_DOWN = 8;

    private static final float[] COL_SELF = {1.00f, 0.95f, 0.25f, 0.95f};   // 玩家所在区块：亮黄
    private static final float[] COL_NEAR = {0.40f, 0.85f, 1.00f, 0.55f};   // 相邻区块：淡青
    private static final float[] COL_FAR  = {0.40f, 0.85f, 1.00f, 0.28f};   // 外围：更淡

    public static void render(MatrixStack ms, VertexConsumerProvider consumers, Vec3d cam) {
        if (!Cheats.CHUNK_BORDER.on) return;
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        if (ms == null || consumers == null) return;

        int pcx = mc.player.getBlockPos().getX() >> 4;
        int pcz = mc.player.getBlockPos().getZ() >> 4;
        int py = (int) Math.floor(mc.player.getY());

        double yLo = py - V_DOWN;
        double yHi = py + V_UP;

        VertexConsumer vc = consumers.getBuffer(RenderLayer.getLines());
        ms.push();
        ms.translate(-cam.x, -cam.y, -cam.z);
        MatrixStack.Entry entry = ms.peek();

        for (int cx = pcx - R; cx <= pcx + R; cx++) {
            for (int cz = pcz - R; cz <= pcz + R; cz++) {
                int bx = cx << 4;
                int bz = cz << 4;

                // 距离剔除：中心距玩家超 5 个区块就不画
                int ddx = cx - pcx, ddz = cz - pcz;
                if (ddx * ddx + ddz * ddz > 25) continue;

                boolean self = (cx == pcx && cz == pcz);
                int ring = Math.max(Math.abs(ddx), Math.abs(ddz));
                float[] col = self ? COL_SELF : (ring == 1 ? COL_NEAR : COL_FAR);

                float r = col[0], g = col[1], b = col[2], a = col[3];

                // 4 条竖直棱
                edge(vc, entry, bx, yLo, bz, bx, yHi, bz, r, g, b, a);
                edge(vc, entry, bx + 16, yLo, bz, bx + 16, yHi, bz, r, g, b, a);
                edge(vc, entry, bx, yLo, bz + 16, bx, yHi, bz + 16, r, g, b, a);
                edge(vc, entry, bx + 16, yLo, bz + 16, bx + 16, yHi, bz + 16, r, g, b, a);

                // 顶部矩形（yLo 和 yHi 各一圈，方便俯视时看清格子）
                edge(vc, entry, bx, yLo, bz, bx + 16, yLo, bz, r, g, b, a);
                edge(vc, entry, bx + 16, yLo, bz, bx + 16, yLo, bz + 16, r, g, b, a);
                edge(vc, entry, bx + 16, yLo, bz + 16, bx, yLo, bz + 16, r, g, b, a);
                edge(vc, entry, bx, yLo, bz + 16, bx, yLo, bz, r, g, b, a);

                edge(vc, entry, bx, yHi, bz, bx + 16, yHi, bz, r, g, b, a);
                edge(vc, entry, bx + 16, yHi, bz, bx + 16, yHi, bz + 16, r, g, b, a);
                edge(vc, entry, bx + 16, yHi, bz + 16, bx, yHi, bz + 16, r, g, b, a);
                edge(vc, entry, bx, yHi, bz + 16, bx, yHi, bz, r, g, b, a);
            }
        }

        ms.pop();
        ((VertexConsumerProvider.Immediate) consumers).draw(RenderLayer.getLines());
    }

    private static void edge(VertexConsumer vc, MatrixStack.Entry e,
                             double x1, double y1, double z1,
                             double x2, double y2, double z2,
                             float r, float g, float b, float a) {
        vc.vertex(e.getModel(), (float) x1, (float) y1, (float) z1).color(r, g, b, a).next();
        vc.vertex(e.getModel(), (float) x2, (float) y2, (float) z2).color(r, g, b, a).next();
    }

    /** 斜杠命令用：输出玩家所在区块坐标与本地坐标 */
    public static String info() {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null) return "无玩家";
        int x = mc.player.getBlockPos().getX(), z = mc.player.getBlockPos().getZ();
        int cx = x >> 4, cz = z >> 4;
        int lx = x & 15, lz = z & 15;
        return String.format("区块 (%d, %d) | 区块内偏移 (%d, %d) | 世界坐标 (%d, %d)",
                cx, cz, lx, lz, x, z);
    }
}