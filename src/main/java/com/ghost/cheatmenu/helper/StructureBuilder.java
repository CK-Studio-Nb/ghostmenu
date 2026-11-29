package com.ghost.cheatmenu.helper;

import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.block.entity.DispenserBlockEntity;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtDouble;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.StringNbtReader;
import net.minecraft.network.packet.c2s.play.ChatMessageC2SPacket;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.registry.Registry;
import net.minecraft.world.World;

import java.util.ArrayList;
import java.util.List;

/**
 * 结构生成器 v5
 *
 * 本版按原版 1.16.5 真实机制推演（用户指正后修正）：
 *
 * ── 水的流动距离 ──
 *   水源在水平方向最多流 7 格（第 8 格消失）。
 *   所以"平台半径 ≥ 8"时，从墙边放的水流到中心前就自然断了，中心洞口保持干燥。
 *   → 生成平台取 17×17（半径 8），水源贴墙内缘，水最远到距墙 7 格处停止，
 *     中心 1×1 洞口永远是干的，熔岩块全程有效。
 *   不需要 waterlogged 半砖，也不会有水柱往下灌。
 *
 * ── 摔落伤害 ──
 *   1.16.5: 伤害 = 落差 - 3。僵尸 20 血。
 *   落差 21 → 18 伤害 → 剩 2 血。井深取 21。
 *
 * ── 岩浆块 ──
 *   只对"站在上面"的实体造成伤害；泡在水里不受伤。
 *   因为水在中心前就断流了，井底干燥，岩浆块正常生效。
 *
 * ── 照明抑制刷怪 ──
 *   塔外所有可站立表面插火把（光照 ≥8 不刷怪），只留塔内黑暗。
 *   平台外沿一圈 + 地面一圈 + 屋顶。
 *
 * ── 床 ──
 *   facing = 玩家躺下时"脚朝向头"的方向。head 必须在 facing 方向的下一格。
 *   facing=east → head 在 x+1、foot 在 x。
 */
public class StructureBuilder {

    private static int[] center(MinecraftClient mc) {
        double ex = mc.player.getX();
        double ez = mc.player.getZ();
        Vec3d dir = mc.player.getRotationVec(1.0f);
        Vec3d h = new Vec3d(dir.x, 0, dir.z);
        if (h.lengthSquared() < 1.0E-4) h = new Vec3d(0, 0, -1);
        h = h.normalize().multiply(8);
        return new int[]{
                (int) Math.floor(ex + h.x),
                (int) Math.floor(mc.player.getY()),
                (int) Math.floor(ez + h.z)
        };
    }

    private static final List<String> QUEUE = new ArrayList<>();
    private static final int PER_TICK = 4;
    private static int gate = 0;
    private static String label = "";
    private static int total = 0;

    public static void tick(MinecraftClient mc) {
        if (QUEUE.isEmpty()) return;
        if (mc.player == null || mc.getNetworkHandler() == null) return;
        // 反刷屏保护：每 10 tick 发 1 条 = 2 条/秒（联机反刷屏安全线）
        gate++;
        if (gate % 10 != 0) return;
        mc.getNetworkHandler().sendPacket(new ChatMessageC2SPacket(QUEUE.remove(0)));
        if (QUEUE.isEmpty() && mc.player != null) {
            mc.player.sendMessage(new net.minecraft.text.LiteralText(
                    "\u00a7a[GhostMenu] " + label + " 生成完毕（" + total + " 条指令）"), false);
        }
    }

    public static boolean busy() { return !QUEUE.isEmpty(); }
    public static void clear() { QUEUE.clear(); label = ""; total = 0; }

    private static void begin(String n) { QUEUE.clear(); label = n; total = 0; }
    private static void add(String c) { QUEUE.add(c); total++; }

    // ============ 直写模式（单机内置服务端）：不走指令，直接 setBlockState ============
    private static IntegratedServer integrated() {
        return MinecraftClient.getInstance().getServer();   // 单机有内置服务端；联机为 null
    }

    private static ServerWorld overworld(IntegratedServer srv) {
        return srv.getWorld(World.OVERWORLD);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static BlockState parseState(String id) {
        try {
            String bid = id;
            String props = null;
            int br = id.indexOf('[');
            if (br >= 0) {
                bid = id.substring(0, br);
                props = id.substring(br + 1, id.length() - 1);
            }
            Block block = Registry.BLOCK.get(new Identifier(bid));
            BlockState st = block.getDefaultState();
            if (props != null && !props.isEmpty()) {
                for (String kv : props.split(",")) {
                    int eq = kv.indexOf('=');
                    if (eq <= 0) continue;
                    Property prop = st.getBlock().getStateManager().getProperty(kv.substring(0, eq));
                    if (prop == null) continue;
                    java.util.Optional val = prop.parse(kv.substring(eq + 1));
                    if (val.isPresent()) st = st.with(prop, (Comparable) val.get());
                }
            }
            return st;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void writeDirect(IntegratedServer srv, int x, int y, int z, String b) {
        srv.execute(() -> {
            ServerWorld w = overworld(srv);
            if (w == null) return;
            BlockState st = parseState(b);
            if (st == null) return;
            BlockPos pos = new BlockPos(x, y, z);
            w.setBlockState(pos, st);
            if (b.startsWith("minecraft:dispenser")) {
                BlockEntity be = w.getBlockEntity(pos);
                if (be instanceof DispenserBlockEntity) {
                    ((DispenserBlockEntity) be).setStack(4, new ItemStack(Items.WATER_BUCKET));
                }
            }
        });
    }

    private static void fillDirect(IntegratedServer srv, int x1, int y1, int z1, int x2, int y2, int z2, String b) {
        srv.execute(() -> {
            ServerWorld w = overworld(srv);
            if (w == null) return;
            BlockState st = parseState(b);
            if (st == null) return;
            for (int xx = Math.min(x1, x2); xx <= Math.max(x1, x2); xx++)
                for (int yy = Math.min(y1, y2); yy <= Math.max(y1, y2); yy++)
                    for (int zz = Math.min(z1, z2); zz <= Math.max(z1, z2); zz++)
                        w.setBlockState(new BlockPos(xx, yy, zz), st);
        });
    }

    private static void fill(int x1, int y1, int z1, int x2, int y2, int z2, String b) {
        IntegratedServer srv = integrated();
        if (srv != null) { fillDirect(srv, x1, y1, z1, x2, y2, z2, b); return; }
        add(String.format("/fill %d %d %d %d %d %d %s", x1, y1, z1, x2, y2, z2, b));
    }
    // 连续同方块合并：与队列末条同 y/z、x 连续 +1 且方块相同 → 改写为 fill
    private static void set(int x, int y, int z, String b) {
        IntegratedServer srv = integrated();
        if (srv != null) { writeDirect(srv, x, y, z, b); return; }
        if (!QUEUE.isEmpty()) {
            String last = QUEUE.get(QUEUE.size() - 1);
            // 匹配 /setblock X Y Z BLOCK（BLOCK 无空格）
            if (last.startsWith("/setblock ")) {
                String[] p = last.split(" ", 5);
                if (p.length == 5 && !p[4].contains(" ")) {
                    try {
                        int lx = Integer.parseInt(p[1]);
                        int ly = Integer.parseInt(p[2]);
                        int lz = Integer.parseInt(p[3]);
                        if (ly == y && lz == z && lx + 1 == x && p[4].equals(b)) {
                            QUEUE.set(QUEUE.size() - 1,
                                String.format("/fill %d %d %d %d %d %d %s", lx, ly, lz, x, y, z, b));
                            total++;
                            return;
                        }
                        // 末条已是 fill 且可延伸
                        if (last.startsWith("/fill ")) {
                            String[] f = last.split(" ", 8);
                            if (f.length == 8 && !f[7].contains(" ")
                                    && Integer.parseInt(f[2]) == y && Integer.parseInt(f[3]) == z
                                    && Integer.parseInt(f[5]) == y && Integer.parseInt(f[6]) == z
                                    && Integer.parseInt(f[4]) + 1 == x && f[7].equals(b)) {
                                f[4] = String.valueOf(x);
                                QUEUE.set(QUEUE.size() - 1, String.join(" ", f));
                                total++;
                                return;
                            }
                        }
                    } catch (NumberFormatException ignored) {}
                }
            }
        }
        add(String.format("/setblock %d %d %d %s", x, y, z, b));
    }
    private static void summon(String e, int x, int y, int z, String nbt) {
        IntegratedServer srv = integrated();
        if (srv != null) {
            final String eid = e;
            final String tag = nbt;
            srv.execute(() -> {
                ServerWorld w = overworld(srv);
                if (w == null) return;
                try {
                    NbtCompound n = (tag == null || tag.isEmpty()) ? new NbtCompound() : StringNbtReader.parse(tag);
                    n.putString("id", eid);
                    NbtList pos = new NbtList();
                    pos.add(NbtDouble.of(x + 0.5));
                    pos.add(NbtDouble.of(y));
                    pos.add(NbtDouble.of(z + 0.5));
                    n.put("Pos", pos);
                    Entity ent = EntityType.loadEntityWithPassengers(n, w, (ee) -> ee); 
                    if (ent != null) w.spawnEntity(ent);
                } catch (Throwable ignored) {}
            });
            return;
        }
        add(nbt == null || nbt.isEmpty()
                ? String.format("/summon %s %d %d %d", e, x, y, z)
                : String.format("/summon %s %d %d %d %s", e, x, y, z, nbt));
    }

    public static void mobTower(MinecraftClient mc) {
        if (mc.player == null) return;
        int[] c = center(mc);
        int bx = c[0], by = c[1], bz = c[2];   // 塔心锚点（对应存档 X51,Z-20,Y3）
        int TH = 4;                            // 线程数

        begin("刷怪塔v12-四线程");
        StructureUndo.snapshot(mc, bx - 19, by - 4, bz - 19, bx + 19, by + 130, bz + 19);
        String WC = "minecraft:white_concrete";

        // =====================================================
        // 0. 清场 + 平整地面
        // =====================================================
        fill(bx - 20, by + 1, bz - 20, bx + 20, by + 5, bz + 20, "minecraft:air");
        fill(bx - 20, by - 1, bz - 20, bx + 20, by - 1, bz + 20, "minecraft:dirt");

        // =====================================================
        // 1. y0 收集层：陷阱箱 5×5（朝东）
        // =====================================================
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(bx + dx, by, bz + dz, "minecraft:trapped_chest[facing=east,type=single]");

        // =====================================================
        // 2. y1 漏斗 5×5（中心朝南出口 → 箱）+ 红石火把照明圈
        // =====================================================
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(bx + dx, by + 1, bz + dz, "minecraft:hopper[facing=down,enabled=true]");
        set(bx, by + 1, bz + 2, "minecraft:hopper[facing=south,enabled=true]");
        int[][] rt = {{7,0},{4,3},{0,6},{-4,3},{-7,0},{-4,-3},{-7,-4},{0,-7},{4,-3},{8,-5},{-1,9}};
        for (int[] p : rt) set(bx + p[0], by + 1, bz + p[1], "minecraft:redstone_torch[lit=true]");

        // =====================================================
        // 3. y2 处死层：灵魂营火 5×5
        // =====================================================
        String[] cf = {"east","west","south","north"};
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                String f = cf[(dx + dz + 8) % 4];
                set(bx + dx, by + 2, bz + dz, "minecraft:soul_campfire[facing=" + f + ",lit=true,signal_fire=false]");
            }

        // =====================================================
        // 4. y3 白混凝土平台 21×21（中心 5×5 洞）
        // =====================================================
        for (int dx = -10; dx <= 10; dx++)
            for (int dz = -10; dz <= 10; dz++) {
                if (Math.abs(dx) <= 2 && Math.abs(dz) <= 2) continue;
                set(bx + dx, by + 3, bz + dz, WC);
            }

        // =====================================================
        // 5. y4 冲洗水膜：整个平台面铺一层静态水（傀儡/怪落进即被推向中心洞）
        //    四周玻璃墙（y4-y5，21×21 边框）挡水挡怪
        // =====================================================
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(bx + dx, by + 4, bz + dz, "minecraft:water[level=0]");
        for (int i = -10; i <= 10; i++) {
            set(bx + i, by + 4, bz - 10, "minecraft:glass");
            set(bx + i, by + 4, bz + 10, "minecraft:glass");
            set(bx - 10, by + 4, bz + i, "minecraft:glass");
            set(bx + 10, by + 4, bz + i, "minecraft:glass");
            set(bx + i, by + 5, bz - 10, "minecraft:glass");
            set(bx + i, by + 5, bz + 10, "minecraft:glass");
            set(bx - 10, by + 5, bz + i, "minecraft:glass");
            set(bx + 10, by + 5, bz + i, "minecraft:glass");
        }
        // y5 洞口正上收口：玻璃环 + 中心水
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                boolean edge = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                if (edge) set(bx + dx, by + 5, bz + dz, "minecraft:glass");
                else set(bx + dx, by + 5, bz + dz, "minecraft:water[level=0]");
            }

        // =====================================================
        // 6. 线程模块 ×TH（层距 30）
        //    +0 白混凝土圆盘 r7（实心，怪刷面上）
        //    +1 浅水层 r7（发射器触发后漫流吹怪下盘）★常态已铺好水
        //    +2 中心发射器（朝下，预装水桶——仅直写模式）
        //    +3 白盘 r8（承接上一层吹落的怪）+ 树叶圆边 + 圆心观察者（朝上）
        //    循环：观察者检测到顶层怪 → 触发同层发射器 → 水漫圆盘 → 怪滑落到下层盘
        //    → 最终从最底线程的盘边被吹到主平台水膜 → 推进中心洞 → 营火
        // =====================================================
        int firstBase = by + 29;
        for (int t = 0; t < TH; t++) {
            int base = firstBase + t * 30;
            for (int dx = -7; dx <= 7; dx++)
                for (int dz = -7; dz <= 7; dz++)
                    if (dx * dx + dz * dz <= 49) set(bx + dx, base, bz + dz, WC);
            for (int dx = -7; dx <= 7; dx++)
                for (int dz = -7; dz <= 7; dz++)
                    if (dx * dx + dz * dz <= 49) set(bx + dx, base + 1, bz + dz, "minecraft:water[level=0]");
            set(bx, base + 2, bz, "minecraft:dispenser[facing=down,triggered=false]");
            for (int dx = -8; dx <= 8; dx++)
                for (int dz = -8; dz <= 8; dz++) {
                    int d2 = dx * dx + dz * dz;
                    if (d2 <= 56) set(bx + dx, base + 3, bz + dz, WC);
                    else if (d2 <= 64) set(bx + dx, base + 3, bz + dz, "minecraft:jungle_leaves[persistent=true,distance=7]");
                }
            set(bx, base + 3, bz, "minecraft:observer[facing=up,powered=false]");
            if (t > 0) fill(bx, by + 6, bz, bx, base - 1, bz, "minecraft:white_concrete");
        }

        // =====================================================
        // 7. 伞盖（顶线程之上 +6）：双屋平滑石英台阶 3×3 中心区
        //    ★主人存档实测：红石环全部立在双台阶上——只有 double 台阶才有完整上表面
        //    ★伞盖圆心 = 最后一个线程的发射器上方，中心水柱 2 格连接（冲伞盖落怪回顶层盘）
        // =====================================================
        int topModule = firstBase + (TH - 1) * 30;
        int canopy = topModule + 6;
        // 中心水柱（从最顶线程水层上方连到伞盖心）
        set(bx, topModule + 4, bz, "minecraft:water[level=0]");
        set(bx, topModule + 5, bz, "minecraft:water[level=0]");
        // 伞盖主体：r17 大圆盘（石英台阶，底半砖）
        for (int dx = -17; dx <= 17; dx++)
            for (int dz = -17; dz <= 17; dz++)
                if (dx * dx + dz * dz <= 289) set(bx + dx, canopy, bz + dz, "minecraft:smooth_quartz_slab[type=bottom]");
        // 中心区 3×3 换成双台阶（上表面完整，红石可放）
        for (int dx = -1; dx <= 1; dx++)
            for (int dz = -1; dz <= 1; dz++)
                set(bx + dx, canopy, bz + dz, "minecraft:smooth_quartz_slab[type=double]");
        // 伞盖心开口：中心 1 格去掉（水柱通道）
        set(bx, canopy, bz, "minecraft:air");
        set(bx, canopy + 1, bz, "minecraft:dispenser[facing=down,triggered=false]");

        // =====================================================
        // 8. 伞盖顶面红石脉冲环：直线段组成（南→东→北→西 四段）
        //    16 中继器(4刻) + 红石线补段 + 拉杆开关——全在双台阶上
        // =====================================================
        int ry = canopy + 1;
        // 南段：x -13..13（z=+13）
        for (int x = -13; x <= 13; x++) {
            if (x % 2 == 0) set(bx + x, ry, bz + 13, "minecraft:repeater[delay=4,facing=east,locked=false,powered=false]");
            else set(bx + x, ry, bz + 13, "minecraft:redstone_wire[east=none,north=none,south=none,west=none,power=0]");
        }
        // 东段：z 13..-13（x=+13）
        for (int z = 13; z >= -13; z--) {
            if (z % 2 == 0) set(bx + 13, ry, bz + z, "minecraft:repeater[delay=4,facing=north,locked=false,powered=false]");
            else set(bx + 13, ry, bz + z, "minecraft:redstone_wire[east=none,north=none,south=none,west=none,power=0]");
        }
        // 北段：x 13..-13（z=-13）
        for (int x = 13; x >= -13; x--) {
            if (x % 2 == 0) set(bx + x, ry, bz - 13, "minecraft:repeater[delay=4,facing=west,locked=false,powered=false]");
            else set(bx + x, ry, bz - 13, "minecraft:redstone_wire[east=none,north=none,south=none,west=none,power=0]");
        }
        // 西段：z -13..13（x=-13）
        for (int z = -13; z <= 13; z++) {
            if (z % 2 == 0) set(bx - 13, ry, bz + z, "minecraft:repeater[delay=4,facing=south,locked=false,powered=false]");
            else set(bx - 13, ry, bz + z, "minecraft:redstone_wire[east=none,north=none,south=none,west=none,power=0]");
        }
        // 环心连线：四边中点向中心发射器的引线（从南边中点进）
        for (int z = 13; z >= 2; z--) set(bx, ry, bz + z, "minecraft:redstone_wire[east=none,north=none,south=none,west=none,power=0]");
        // 拉杆（南段东端起点旁）
        set(bx + 14, ry, bz + 13, "minecraft:lever[face=floor,facing=south,powered=false]");

        // =====================================================
        // 9. 塔心立柱 + 梯子 + 火把（直通伞盖顶面，出口在红石环内圈安全区）
        // =====================================================
        fill(bx + 2, by + 6, bz, bx + 2, canopy - 1, bz, "minecraft:white_concrete");   // 柱偏东2格，避开中心水柱
        for (int y = by + 6; y <= canopy; y++) {
            set(bx + 3, y, bz, "minecraft:ladder[facing=east]");
            set(bx + 1, y, bz, "minecraft:ladder[facing=west]");
        }
        for (int y = by + 6; y <= canopy - 1; y += 5) {
            set(bx + 3, y, bz - 1, "minecraft:torch");
            set(bx + 1, y, bz + 1, "minecraft:torch");
        }
        // 梯子出口平台：伞盖上 x+2..x+4, z-2..z+2 双台阶平台（安全区，怪下不来）
        for (int dx = 2; dx <= 4; dx++)
            for (int dz = -2; dz <= 2; dz++)
                set(bx + dx, canopy, bz + dz, "minecraft:smooth_quartz_slab[type=double]");

        // =====================================================
        // 10. 入口：主平台北面玻璃开 1×2 门（进去是箱子层）
        // =====================================================
        set(bx, by + 4, bz - 10, "minecraft:air");
        set(bx, by + 5, bz - 10, "minecraft:air");

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "\u00a7e[GhostMenu] 刷怪塔v12-四线程：底座水膜井+营火+25箱；" + TH + "线程自触发圆台；"
                        + "伞盖双台阶红石环（拉杆启动）+中心水柱+梯子直通顶层安全区。"
                        + (integrated() != null ? "单机模式：发射器已自动装水桶！" : "联机模式：给5个发射器手动放水桶！")), false);
    }
    // ============ 9. 入口：Y6 平台北侧开 1×2 门洞（进箱子区） ============
        set(bx, by + 3, bz - 10, "minecraft:air");
        set(bx, by + 4, bz - 10, "minecraft:air");

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "\u00a7e[GhostMenu] 刷怪塔v11-四线程复刻扩建：底层水膜井+营火+25箱；"
                        + TH + " 个自触发线程模块（盘+水+发射器+观察者）；伞盖+时钟+中心水柱；"
                        + "塔心梯子直通顶层（火把照明）。给 5 个发射器手动放水桶（中继器上方伞盖心+每层圆台心），拉伞盖拉杆即启动！"), false);
    }

// =====================================================================
    //  刷铁机 v9 —— 八核水运式（修复版）
    //  v8 三大问题 → 修复：
    //   1. 村民塔在围墙外草地 → 傀儡刷在农场外，永远进不了水道
    //      → 塔移入刷怪带内（边距14），紧贴僵尸坑（外向开窗），傀儡刷在台面即被水推
    //   2. 平台四角无光照 → 夜间杂怪刷在台面上
    //      → 四角各插 36 支火把
    //   3. 围墙无门 → 玩家进不去
    //      → 四边正中各开 1 格栅栏门（怪不开门）
    //  另：生成前先清场（半径50村民/傀儡/僵尸）并拆除 v8 遗留的外围塔
    // =====================================================================
    public static void ironFarm(MinecraftClient mc) {
        if (mc.player == null) return;
        int[] c = center(mc);
        int cx = c[0], cy = c[1], cz = c[2];

        begin("刷铁机v9-八核");
        StructureUndo.snapshot(mc, cx - 22, cy - 16, cz - 22, cx + 22, cy + 9, cz + 22);
        String SLAB = "minecraft:smooth_stone_slab[type=bottom]";
        String VNBT = "{PersistenceRequired:1b,Silent:1b,VillagerData:{profession:\"minecraft:farmer\",level:2,type:\"minecraft:plains\"}}";
        String ZNBT = "{PersistenceRequired:1b,Silent:1b}";

        // ---------- 0. 清场：清掉旧版残留（含 v8 外围塔上的村民） ----------
        add("/kill @e[type=minecraft:villager,distance=..50]");
        add("/kill @e[type=minecraft:iron_golem,distance=..50]");
        add("/kill @e[type=minecraft:zombie,distance=..50]");

        // ---------- 1. 地基与台面 ----------
        fill(cx - 20, cy - 16, cz - 20, cx + 20, cy - 3, cz + 20, "minecraft:stone");
        fill(cx - 20, cy - 2, cz - 20, cx + 20, cy - 2, cz + 20, "minecraft:stone");
        fill(cx - 20, cy - 1, cz - 20, cx + 20, cy - 1, cz + 20, "minecraft:air");
        fill(cx - 20, cy, cz - 20, cx + 20, cy + 9, cz + 20, "minecraft:air");

        // ---------- 2. 水道层挖空（外圈 max 3..8 → 站立层 cy-2） ----------
        fill(cx - 8, cy - 2, cz + 3, cx + 8, cy - 2, cz + 8, "minecraft:air");
        fill(cx - 8, cy - 2, cz - 8, cx + 8, cy - 2, cz - 3, "minecraft:air");
        fill(cx + 3, cy - 2, cz - 2, cx + 8, cy - 2, cz + 2, "minecraft:air");
        fill(cx - 8, cy - 2, cz - 2, cx - 3, cy - 2, cz + 2, "minecraft:air");

        // ---------- 3. 竖井 + 岩浆池 + 漏斗底 + 地下收集 ----------
        fill(cx - 2, cy - 2, cz - 2, cx + 2, cy - 13, cz + 2, "minecraft:air");
        fill(cx - 2, cy - 14, cz - 2, cx + 2, cy - 14, cz + 2, "minecraft:lava");
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                set(cx + x, cy - 15, cz + z, "minecraft:hopper[facing=south]");
        for (int x = -1; x <= 1; x++)
            set(cx + x, cy - 15, cz + 3, "minecraft:hopper[facing=south]");
        for (int z = 4; z <= 5; z++)
            for (int x = -1; x <= 1; x++)
                set(cx + x, cy - 15, cz + z, "minecraft:chest");

        // ---------- 4. 井沿下半砖（挡水放傀儡） ----------
        for (int i = -3; i <= 3; i++) {
            set(cx + i, cy - 3, cz - 3, SLAB);
            set(cx + i, cy - 3, cz + 3, SLAB);
            if (i > -3 && i < 3) {
                set(cx - 3, cy - 3, cz + i, SLAB);
                set(cx + 3, cy - 3, cz + i, SLAB);
            }
        }

        // ---------- 5. 四向含水楼梯（水向井流） ----------
        for (int i = -8; i <= 8; i++) {
            set(cx + i, cy - 2, cz + 8, "minecraft:stone_brick_stairs[facing=south,half=bottom,waterlogged=true]");
            set(cx + i, cy - 2, cz - 8, "minecraft:stone_brick_stairs[facing=north,half=bottom,waterlogged=true]");
            if (i > -8 && i < 8) {
                set(cx + 8, cy - 2, cz + i, "minecraft:stone_brick_stairs[facing=east,half=bottom,waterlogged=true]");
                set(cx - 8, cy - 2, cz + i, "minecraft:stone_brick_stairs[facing=west,half=bottom,waterlogged=true]");
            }
        }

        // ---------- 6. 四向僵尸坑 + 外墙栅栏门 + 全台火把 ----------
        int[][] dirs = {{0, 1}, {0, -1}, {1, 0}, {-1, 0}};
        for (int[] d : dirs) {
            int dx = d[0], dz = d[1];
            if (dx == 0) {
                int z1 = Math.min(16 * dz, 18 * dz), z2 = Math.max(16 * dz, 18 * dz);
                int zo = 18 * dz, zm = 17 * dz;
                fill(cx - 1, cy - 1, cz + z1, cx + 1, cy - 4, cz + z2, "minecraft:air");
                fill(cx - 1, cy - 5, cz + z1, cx + 1, cy - 5, cz + z2, "minecraft:soul_sand");
                fill(cx - 1, cy - 4, cz + z1, cx + 1, cy - 4, cz + z2, "minecraft:water");
                fill(cx - 1, cy - 1, cz + z1, cx + 1, cy - 1, cz + z2, SLAB);
                set(cx - 1, cy, cz + zo, SLAB); set(cx, cy, cz + zo, SLAB); set(cx + 1, cy, cz + zo, SLAB);
                set(cx - 1, cy, cz + zm, SLAB); set(cx + 1, cy, cz + zm, SLAB);
                summon("minecraft:zombie", cx, cy - 4, cz + zm, ZNBT);
            } else {
                int x1 = Math.min(16 * dx, 18 * dx), x2 = Math.max(16 * dx, 18 * dx);
                int xo = 18 * dx, xm = 17 * dx;
                fill(cx + x1, cy - 1, cz - 1, cx + x2, cy - 4, cz + 1, "minecraft:air");
                fill(cx + x1, cy - 5, cz - 1, cx + x2, cy - 5, cz + 1, "minecraft:soul_sand");
                fill(cx + x1, cy - 4, cz - 1, cx + x2, cy - 4, cz + 1, "minecraft:water");
                fill(cx + x1, cy - 1, cz - 1, cx + x2, cy - 1, cz + 1, SLAB);
                set(cx + xo, cy, cz - 1, SLAB); set(cx + xo, cy, cz, SLAB); set(cx + xo, cy, cz + 1, SLAB);
                set(cx + xm, cy, cz - 1, SLAB); set(cx + xm, cy, cz + 1, SLAB);
                summon("minecraft:zombie", cx + xm, cy - 4, cz, ZNBT);
            }
            for (int t = -8; t <= 8; t += 4) {
                if (dx == 0) {
                    set(cx + t, cy - 1, cz + 10 * dz, "minecraft:torch");
                    if (t != 0) set(cx + t, cy - 1, cz + 18 * dz, "minecraft:torch");
                } else {
                    set(cx + 10 * dx, cy - 1, cz + t, "minecraft:torch");
                    if (t != 0) set(cx + 18 * dx, cy - 1, cz + t, "minecraft:torch");
                }
            }
        }
        // 外沿石墙 + 栅栏 + 四边正中栅栏门（怪打不开，主人一点就开）
        fill(cx - 19, cy - 1, cz - 19, cx + 19, cy - 1, cz - 19, "minecraft:stone");
        fill(cx - 19, cy - 1, cz + 19, cx + 19, cy - 1, cz + 19, "minecraft:stone");
        fill(cx - 19, cy - 1, cz - 18, cx - 19, cy - 1, cz + 18, "minecraft:stone");
        fill(cx + 19, cy - 1, cz - 18, cx + 19, cy - 1, cz + 18, "minecraft:stone");
        fill(cx - 19, cy, cz - 19, cx + 19, cy, cz - 19, "minecraft:oak_fence");
        fill(cx - 19, cy, cz + 19, cx + 19, cy, cz + 19, "minecraft:oak_fence");
        fill(cx - 19, cy, cz - 18, cx - 19, cy, cz + 18, "minecraft:oak_fence");
        fill(cx + 19, cy, cz - 18, cx + 19, cy, cz + 18, "minecraft:oak_fence");
        set(cx, cy, cz - 19, "minecraft:oak_fence_gate[facing=south,open=false]");
        set(cx, cy, cz + 19, "minecraft:oak_fence_gate[facing=south,open=false]");
        set(cx - 19, cy, cz, "minecraft:oak_fence_gate[facing=east,open=false]");
        set(cx + 19, cy, cz, "minecraft:oak_fence_gate[facing=east,open=false]");
        // 四角平台火把（防夜间杂怪）
        int[] cs = {-18, -14, -10, 10, 14, 18};
        for (int gx : cs)
            for (int gz : cs)
                set(cx + gx, cy - 1, cz + gz, "minecraft:torch");

        // ---------- 7. 八座村民塔（在刷怪带内，紧贴僵尸坑） ----------
        for (int[] d : dirs) {
            int dx = d[0], dz = d[1];
            for (int s = -1; s <= 1; s += 2) {
                int tx = (dx == 0) ? cx + 4 * s : cx + 14 * dx;
                int tz = (dx == 0) ? cz + 14 * dz : cz + 4 * s;
                String f = (dx > 0) ? "east" : (dx < 0) ? "west" : (dz > 0) ? "south" : "north";
                fill(tx, cy - 2, tz, tx, cy + 1, tz, "minecraft:stone");                  // 柱
                fill(tx - 1, cy + 2, tz - 1, tx + 1, cy + 2, tz + 1, "minecraft:stone");  // 3×3 台
                for (int b = -1; b <= 1; b++) {                                            // 3 床，头朝坑
                    if (dx == 0) {
                        set(tx + b, cy + 3, tz, "minecraft:red_bed[facing=" + f + ",part=foot]");
                        set(tx + b, cy + 3, tz + dz, "minecraft:red_bed[facing=" + f + ",part=head]");
                    } else {
                        set(tx, cy + 3, tz + b, "minecraft:red_bed[facing=" + f + ",part=foot]");
                        set(tx + dx, cy + 3, tz + b, "minecraft:red_bed[facing=" + f + ",part=head]");
                    }
                }
                for (int b = -1; b <= 1; b++) {                                            // 侧向面玻璃
                    if (dx == 0) {
                        set(tx - 1, cy + 4, tz + b, "minecraft:glass");
                        set(tx + 1, cy + 4, tz + b, "minecraft:glass");
                    } else {
                        set(tx + b, cy + 4, tz - 1, "minecraft:glass");
                        set(tx + b, cy + 4, tz + 1, "minecraft:glass");
                    }
                }
                if (dx == 0) {                                                             // 内向全玻璃，外向留1格
                    fill(tx - 1, cy + 4, tz - dz, tx + 1, cy + 4, tz - dz, "minecraft:glass");
                    set(tx - 1, cy + 4, tz + dz, "minecraft:glass");
                } else {
                    fill(tx - dx, cy + 4, tz - 1, tx - dx, cy + 4, tz + 1, "minecraft:glass");
                    set(tx + dx, cy + 4, tz - 1, "minecraft:glass");
                }
                fill(tx - 1, cy + 5, tz - 1, tx + 1, cy + 5, tz + 1, "minecraft:oak_slab[type=bottom]");
                for (int b = -1; b <= 1; b++) {                                            // 3 村民
                    if (dx == 0) summon("minecraft:villager", tx + b, cy + 3, tz, VNBT);
                    else summon("minecraft:villager", tx, cy + 3, tz + b, VNBT);
                }
            }
        }

        // ---------- 8. 拆 v8 遗留的外围塔（|20| 草地上八座） ----------
        int[][] olds = {{4, 20}, {-4, 20}, {4, -20}, {-4, -20}, {20, 4}, {-20, 4}, {20, -4}, {-20, -4}};
        for (int[] o : olds)
            fill(cx + o[0] - 1, cy - 1, cz + o[1] - 1, cx + o[0] + 1, cy + 8, cz + o[1] + 1, "minecraft:air");

        // ---------- 9. 检修井：半砖封口，挖开下梯子取铁 ----------
        fill(cx + 2, cy - 1, cz + 10, cx + 2, cy - 15, cz + 10, "minecraft:air");
        fill(cx + 2, cy - 2, cz + 10, cx + 2, cy - 14, cz + 10, "minecraft:ladder[facing=south]");
        set(cx + 2, cy - 1, cz + 10, SLAB);
        fill(cx + 1, cy - 15, cz + 6, cx + 2, cy - 14, cz + 9, "minecraft:air");

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "\u00a7e[GhostMenu] 刷铁机v9-八核修复：村民塔移入台内贴僵尸坑、四角插满火把、"
                        + "四边正中栅栏门进出、已清场并拆除外围旧塔。天黑村民睡觉后出铁；"
                        + "取铁：南侧内圈半砖挖开下梯子（箱子在井底旁地下）。"), false);
    }
    // =====================================================================
    //  刷石机 v5
    // =====================================================================
    public static void cobbleGen(MinecraftClient mc) {
        if (mc.player == null) return;
        int[] c = center(mc);
        int cx = c[0], cy = c[1], cz = c[2];

        begin("刷石机v5");
        StructureUndo.snapshot(mc, cx - 4, cy - 2, cz - 4, cx + 4, cy + 3, cz + 4);

        // 整平
        fill(cx - 4, cy + 1, cz - 4, cx + 4, cy + 4, cz + 4, "minecraft:air");
        fill(cx - 4, cy - 2, cz - 4, cx + 4, cy - 1, cz + 4, "minecraft:stone");

        // 主槽（东西）：水 - 生成位 - 熔岩
        set(cx - 1, cy, cz, "minecraft:water");
        set(cx + 1, cy, cz, "minecraft:lava");
        // 四周围石，只留南面出口
        set(cx - 2, cy, cz, "minecraft:stone");
        set(cx + 2, cy, cz, "minecraft:stone");
        set(cx, cy, cz - 1, "minecraft:stone");
        // 南面 (cz+1) 留空 = 石头被推出去的方向

        // 活塞：放在生成位北面，朝南推
        set(cx, cy, cz - 2, "minecraft:piston[facing=south]");
        // 活塞后方红石块（持续供电 → 活塞常伸）
        set(cx, cy, cz - 3, "minecraft:redstone_block");

        // 收集：南面漏斗 + 箱子
        set(cx, cy - 1, cz + 1, "minecraft:hopper[facing=down]");
        set(cx, cy - 2, cz + 1, "minecraft:chest");

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "\u00a7e[GhostMenu] 刷石机v5：水熔岩相遇长石，活塞常伸推开。"
                        + "挖掉活塞后面红石块再放回，即可做一次脉冲。"), false);
    }

    // =====================================================================
    //  小木屋 v5
    // =====================================================================
    public static void cabin(MinecraftClient mc) {
        if (mc.player == null) return;
        int[] c = center(mc);
        int cx = c[0], cy = c[1], cz = c[2];

        begin("小木屋v5");
        StructureUndo.snapshot(mc, cx - 6, cy - 2, cz - 6, cx + 6, cy + 6, cz + 6);

        // 整平
        fill(cx - 6, cy, cz - 6, cx + 6, cy + 6, cz + 6, "minecraft:air");
        fill(cx - 6, cy - 2, cz - 6, cx + 6, cy - 1, cz + 6, "minecraft:stone");

        // 地板
        fill(cx - 4, cy - 1, cz - 4, cx + 4, cy - 1, cz + 4, "minecraft:oak_planks");

        // 四面墙
        fill(cx - 4, cy, cz - 4, cx + 4, cy + 3, cz - 4, "minecraft:oak_log");
        fill(cx - 4, cy, cz + 4, cx + 4, cy + 3, cz + 4, "minecraft:oak_log");
        fill(cx - 4, cy, cz - 4, cx - 4, cy + 3, cz + 4, "minecraft:oak_log");
        fill(cx + 4, cy, cz - 4, cx + 4, cy + 3, cz + 4, "minecraft:oak_log");

        // 门（南墙正中）
        set(cx, cy, cz + 4, "minecraft:oak_door[facing=north,hinge=left,half=lower]");
        set(cx, cy + 1, cz + 4, "minecraft:oak_door[facing=north,hinge=left,half=upper]");

        // 窗
        set(cx, cy + 1, cz - 4, "minecraft:glass");
        set(cx - 4, cy + 1, cz, "minecraft:glass");
        set(cx + 4, cy + 1, cz, "minecraft:glass");

        // 屋顶
        fill(cx - 4, cy + 4, cz - 4, cx + 4, cy + 4, cz + 4, "minecraft:oak_planks");

        // ★床：facing=south → head 在 z+1、foot 在 z（头朝南）
        set(cx - 3, cy, cz - 3, "minecraft:red_bed[facing=south,part=foot]");
        set(cx - 3, cy, cz - 2, "minecraft:red_bed[facing=south,part=head]");

        // 家具
        set(cx + 3, cy, cz - 3, "minecraft:crafting_table");
        set(cx + 3, cy, cz - 2, "minecraft:furnace[facing=south]");
        set(cx + 3, cy, cz - 1, "minecraft:chest[facing=south]");

        // 火把（防屋内刷怪）
        set(cx, cy + 2, cz - 3, "minecraft:torch");
        set(cx, cy + 2, cz + 3, "minecraft:torch");

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "\u00a7e[GhostMenu] 小木屋v5 完成。"), false);
    }
}