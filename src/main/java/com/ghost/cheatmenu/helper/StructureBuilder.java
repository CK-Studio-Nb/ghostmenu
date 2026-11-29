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

    /** 锚点：玩家前方 5 格（业主指定） */
    private static int[] center5(MinecraftClient mc) {
        double ex = mc.player.getX();
        double ez = mc.player.getZ();
        Vec3d dir = mc.player.getRotationVec(1.0f);
        Vec3d h = new Vec3d(dir.x, 0, dir.z);
        if (h.lengthSquared() < 1.0E-4) h = new Vec3d(0, 0, -1);
        h = h.normalize().multiply(5);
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
        return MinecraftClient.getInstance().getServer();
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

    private static void set(int x, int y, int z, String b) {
        IntegratedServer srv = integrated();
        if (srv != null) { writeDirect(srv, x, y, z, b); return; }
        if (!QUEUE.isEmpty()) {
            String last = QUEUE.get(QUEUE.size() - 1);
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
                    } catch (NumberFormatException ignored) {}
                }
            } else if (last.startsWith("/fill ")) {
                String[] f = last.split(" ", 8);
                if (f.length == 8 && !f[7].contains(" ")) {
                    try {
                        int y1 = Integer.parseInt(f[2]);
                        int z1 = Integer.parseInt(f[3]);
                        int x2 = Integer.parseInt(f[4]);
                        int y2 = Integer.parseInt(f[5]);
                        int z2 = Integer.parseInt(f[6]);
                        if (y1 == y && z1 == z && y2 == y && z2 == z && x2 + 1 == x && f[7].equals(b)) {
                            f[4] = String.valueOf(x);
                            QUEUE.set(QUEUE.size() - 1, String.join(" ", f));
                            total++;
                            return;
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


    // =====================================================================
    //  刷怪塔 —— 业主优化版（等效 4 核）1:1 复刻
    //  来源：新的世界 (7).zip  塔心 X-211 / 地面 Y4 / Z-22
    //  结构（存档实测）：
    //    Y4  地面：陷阱箱 25 + 漏斗 24 + 红石火把 11
    //    Y6  灵魂营火 25
    //    Y7  白混凝土主平台 21x21（中心洞）
    //    Y8  水膜 416 + 玻璃围墙 88
    //    Y9  收口 玻璃12+水12
    //    Y33/34 底盘 白混凝土 + 水锥（基础刷怪面，不重复）
    //    Y36/39/42/45  四个带观察者的刷怪盘（层距 3）★ 等效4核
    //    Y37/40/43/46  对应水层；Y35/38/41/44 对应发射器
    //    Y48 顶盘 白混凝土 + 丛林树叶圆边 + 观察者
    //    Y52 平滑石英伞盖 + Y53 红石环（20中继器+12红石线+拉杆）
    //    脚手架：Y5..Y52 一根立柱（存档原样，位置 X-230附近外角）
    //  =====================================================================
    // ===== 业主优化版存档（等效4核）逐格数据 =====
    private static final String[] MT_BLOCKS = {
        "minecraft:dispenser[facing=down,triggered=false]",
        "minecraft:glass",
        "minecraft:hopper[enabled=true,facing=down]",
        "minecraft:hopper[enabled=true,facing=south]",
        "minecraft:jungle_leaves[distance=7,persistent=true]",
        "minecraft:lever[face=floor,facing=north,powered=false]",
        "minecraft:observer[facing=up,powered=false]",
        "minecraft:redstone_torch[lit=true]",
        "minecraft:redstone_wire[east=none,north=none,power=0,south=side,west=side]",
        "minecraft:redstone_wire[east=none,north=side,power=0,south=none,west=side]",
        "minecraft:redstone_wire[east=none,north=side,power=0,south=side,west=none]",
        "minecraft:redstone_wire[east=side,north=none,power=0,south=side,west=none]",
        "minecraft:redstone_wire[east=side,north=side,power=0,south=none,west=none]",
        "minecraft:redstone_wire[east=side,north=side,power=0,south=none,west=side]",
        "minecraft:repeater[delay=4,facing=east,locked=false,powered=false]",
        "minecraft:repeater[delay=4,facing=north,locked=false,powered=false]",
        "minecraft:repeater[delay=4,facing=south,locked=false,powered=false]",
        "minecraft:repeater[delay=4,facing=south,locked=false,powered=true]",
        "minecraft:scaffolding[bottom=false,distance=0,waterlogged=false]",
        "minecraft:smooth_quartz_slab[type=bottom,waterlogged=false]",
        "minecraft:smooth_quartz_slab[type=double,waterlogged=false]",
        "minecraft:smooth_quartz_slab[type=top,waterlogged=false]",
        "minecraft:soul_campfire[facing=east,lit=true,signal_fire=false,waterlogged=false]",
        "minecraft:soul_campfire[facing=south,lit=true,signal_fire=false,waterlogged=false]",
        "minecraft:soul_campfire[facing=west,lit=true,signal_fire=false,waterlogged=false]",
        "minecraft:trapped_chest[facing=east,type=left,waterlogged=false]",
        "minecraft:trapped_chest[facing=east,type=right,waterlogged=false]",
        "minecraft:trapped_chest[facing=east,type=single,waterlogged=false]",
        "minecraft:water[level=0]",
        "minecraft:water[level=1]",
        "minecraft:water[level=2]",
        "minecraft:water[level=3]",
        "minecraft:water[level=4]",
        "minecraft:water[level=5]",
        "minecraft:water[level=6]",
        "minecraft:water[level=7]",
        "minecraft:water[level=8]",
        "minecraft:white_concrete",
    };
    private static final int[] MT_TOWER = {
        0,-3,2,2,37,0,-2,-2,-1,27,0,-2,0,0,25,0,-2,1,1,27,0,-2,2,2,25,0,-1,-2,-1,25,0,-1,0,0,26,0,-1,1,1,25,0,-1,2,2,26,0,0,-2,-1,26,
        0,0,0,0,25,0,0,1,1,26,0,0,2,2,27,0,1,-2,-1,25,0,1,0,0,26,0,1,1,2,25,0,1,4,4,37,0,2,-2,-1,26,0,2,0,0,27,0,2,1,2,26,
        0,3,-3,-2,37,0,3,3,3,37,0,5,-1,-1,37,0,14,-19,-19,37,1,-5,2,2,7,1,-5,5,5,7,1,-4,-2,-2,7,1,-3,-6,-6,7,1,-2,-2,0,2,1,-2,1,1,3,
        1,-2,2,2,2,1,-1,-2,2,2,1,-1,8,8,7,1,0,-8,-8,7,1,0,-2,-1,2,1,0,0,0,37,1,0,1,2,2,1,1,-2,2,2,1,2,-2,2,2,1,3,-8,-8,7,
        1,6,5,5,7,1,6,6,6,18,1,7,-8,-8,7,1,7,-4,-4,7,1,7,-1,-1,7,1,11,15,15,18,2,-2,-2,-2,22,2,-2,-1,1,23,2,-2,2,2,24,2,-1,-2,0,22,
        2,-1,1,1,23,2,-1,2,2,24,2,0,-2,0,22,2,0,1,2,24,2,1,-2,-2,23,2,1,-1,-1,22,2,1,0,2,24,2,2,-2,1,22,2,2,2,2,24,2,6,6,6,18,
        2,11,15,15,18,3,-10,-10,10,37,3,-9,-10,10,37,3,-8,-10,10,37,3,-7,-10,10,37,3,-6,-10,10,37,3,-5,-10,10,37,3,-4,-10,10,37,3,-3,-10,10,37,3,-2,-10,-3,37,
        3,-2,3,10,37,3,-1,-10,-3,37,3,-1,3,10,37,3,0,-10,-3,37,3,0,3,10,37,3,1,-10,-3,37,3,1,3,10,37,3,2,-10,-3,37,3,2,3,10,37,3,3,-10,10,37,
        3,4,-10,10,37,3,5,-10,10,37,3,6,-10,5,37,3,6,6,6,18,3,6,7,10,37,3,7,-10,10,37,3,8,-10,10,37,3,9,-10,10,37,3,10,-10,10,37,3,11,15,15,18,
        4,-11,-11,11,1,4,-10,-11,-11,1,4,-10,-10,-9,36,4,-10,-8,8,28,4,-10,9,10,36,4,-10,11,11,1,4,-9,-11,-11,1,4,-9,-10,-10,36,4,-9,-9,9,29,4,-9,10,10,36,
        4,-9,11,11,1,4,-8,-11,-11,1,4,-8,-10,-10,28,4,-8,-9,-9,29,4,-8,-8,8,30,4,-8,9,9,29,4,-8,10,10,28,4,-8,11,11,1,4,-7,-11,-11,1,4,-7,-10,-10,28,
        4,-7,-9,-9,29,4,-7,-8,-8,30,4,-7,-7,7,31,4,-7,8,8,30,4,-7,9,9,29,4,-7,10,10,28,4,-7,11,11,1,4,-6,-11,-11,1,4,-6,-10,-10,28,4,-6,-9,-9,29,
        4,-6,-8,-8,30,4,-6,-7,-7,31,4,-6,-6,6,32,4,-6,7,7,31,4,-6,8,8,30,4,-6,9,9,29,4,-6,10,10,28,4,-6,11,11,1,4,-5,-11,-11,1,4,-5,-10,-10,28,
        4,-5,-9,-9,29,4,-5,-8,-8,30,4,-5,-7,-7,31,4,-5,-6,-6,32,4,-5,-5,5,33,4,-5,6,6,32,4,-5,7,7,31,4,-5,8,8,30,4,-5,9,9,29,4,-5,10,10,28,
        4,-5,11,11,1,4,-4,-11,-11,1,4,-4,-10,-10,28,4,-4,-9,-9,29,4,-4,-8,-8,30,4,-4,-7,-7,31,4,-4,-6,-6,32,4,-4,-5,-5,33,4,-4,-4,4,34,4,-4,5,5,33,
        4,-4,6,6,32,4,-4,7,7,31,4,-4,8,8,30,4,-4,9,9,29,4,-4,10,10,28,4,-4,11,11,1,4,-3,-11,-11,1,4,-3,-10,-10,28,4,-3,-9,-9,29,4,-3,-8,-8,30,
        4,-3,-7,-7,31,4,-3,-6,-6,32,4,-3,-5,-5,33,4,-3,-4,-4,34,4,-3,-3,3,35,4,-3,4,4,34,4,-3,5,5,33,4,-3,6,6,32,4,-3,7,7,31,4,-3,8,8,30,
        4,-3,9,9,29,4,-3,10,10,28,4,-3,11,11,1,4,-2,-11,-11,1,4,-2,-10,-10,28,4,-2,-9,-9,29,4,-2,-8,-8,30,4,-2,-7,-7,31,4,-2,-6,-6,32,4,-2,-5,-5,33,
        4,-2,-4,-4,34,4,-2,-3,-3,35,4,-2,3,3,35,4,-2,4,4,34,4,-2,5,5,33,4,-2,6,6,32,4,-2,7,7,31,4,-2,8,8,30,4,-2,9,9,29,4,-2,10,10,28,
        4,-2,11,11,1,4,-1,-11,-11,1,4,-1,-10,-10,28,4,-1,-9,-9,29,4,-1,-8,-8,30,4,-1,-7,-7,31,4,-1,-6,-6,32,4,-1,-5,-5,33,4,-1,-4,-4,34,4,-1,-3,-3,35,
        4,-1,3,3,35,4,-1,4,4,34,4,-1,5,5,33,4,-1,6,6,32,4,-1,7,7,31,4,-1,8,8,30,4,-1,9,9,29,4,-1,10,10,28,4,-1,11,11,1,4,0,-11,-11,1,
        4,0,-10,-10,28,4,0,-9,-9,29,4,0,-8,-8,30,4,0,-7,-7,31,4,0,-6,-6,32,4,0,-5,-5,33,4,0,-4,-4,34,4,0,-3,-3,35,4,0,3,3,35,4,0,4,4,34,
        4,0,5,5,33,4,0,6,6,32,4,0,7,7,31,4,0,8,8,30,4,0,9,9,29,4,0,10,10,28,4,0,11,11,1,4,1,-11,-11,1,4,1,-10,-10,28,4,1,-9,-9,29,
        4,1,-8,-8,30,4,1,-7,-7,31,4,1,-6,-6,32,4,1,-5,-5,33,4,1,-4,-4,34,4,1,-3,-3,35,4,1,3,3,35,4,1,4,4,34,4,1,5,5,33,4,1,6,6,32,
        4,1,7,7,31,4,1,8,8,30,4,1,9,9,29,4,1,10,10,28,4,1,11,11,1,4,2,-11,-11,1,4,2,-10,-10,28,4,2,-9,-9,29,4,2,-8,-8,30,4,2,-7,-7,31,
        4,2,-6,-6,32,4,2,-5,-5,33,4,2,-4,-4,34,4,2,-3,-3,35,4,2,3,3,35,4,2,4,4,34,4,2,5,5,33,4,2,6,6,32,4,2,7,7,31,4,2,8,8,30,
        4,2,9,9,29,4,2,10,10,28,4,2,11,11,1,4,3,-11,-11,1,4,3,-10,-10,28,4,3,-9,-9,29,4,3,-8,-8,30,4,3,-7,-7,31,4,3,-6,-6,32,4,3,-5,-5,33,
        4,3,-4,-4,34,4,3,-3,3,35,4,3,4,4,34,4,3,5,5,33,4,3,6,6,32,4,3,7,7,31,4,3,8,8,30,4,3,9,9,29,4,3,10,10,28,4,3,11,11,1,
        4,4,-11,-11,1,4,4,-10,-10,28,4,4,-9,-9,29,4,4,-8,-8,30,4,4,-7,-7,31,4,4,-6,-6,32,4,4,-5,-5,33,4,4,-4,4,34,4,4,5,5,33,4,4,6,6,32,
        4,4,7,7,31,4,4,8,8,30,4,4,9,9,29,4,4,10,10,28,4,4,11,11,1,4,5,-11,-11,1,4,5,-10,-10,28,4,5,-9,-9,29,4,5,-8,-8,30,4,5,-7,-7,31,
        4,5,-6,-6,32,4,5,-5,5,33,4,5,6,6,32,4,5,7,7,31,4,5,8,8,30,4,5,9,9,29,4,5,10,10,28,4,5,11,11,1,4,6,-11,-11,1,4,6,-10,-10,28,
        4,6,-9,-9,29,4,6,-8,-8,30,4,6,-7,-7,31,4,6,-6,6,32,4,6,7,7,31,4,6,8,8,30,4,6,9,9,29,4,6,10,10,28,4,6,11,11,1,4,7,-11,-11,1,
        4,7,-10,-10,28,4,7,-9,-9,29,4,7,-8,-8,30,4,7,-7,7,31,4,7,8,8,30,4,7,9,9,29,4,7,10,10,28,4,7,11,11,1,4,8,-11,-11,1,4,8,-10,-10,28,
        4,8,-9,-9,29,4,8,-8,8,30,4,8,9,9,29,4,8,10,10,28,4,8,11,11,1,4,9,-11,-11,1,4,9,-10,-10,36,4,9,-9,-9,29,4,9,-8,-8,30,4,9,-7,9,29,
        4,9,10,10,36,4,9,11,11,1,4,10,-11,-11,1,4,10,-10,-9,36,4,10,-8,-8,29,4,10,-7,8,28,4,10,9,10,36,4,10,11,11,1,4,11,-11,11,1,4,11,15,15,18,
        5,-11,-11,-10,1,5,-11,10,11,1,5,-10,-11,-11,1,5,-10,-10,-10,28,5,-10,-9,-9,29,5,-10,9,9,29,5,-10,10,10,28,5,-10,11,11,1,5,-9,-10,-10,29,5,-9,10,10,29,
        5,9,-10,-10,29,5,9,10,10,29,5,10,-11,-11,1,5,10,-10,-10,28,5,10,-9,-9,29,5,10,9,9,29,5,10,10,10,28,5,10,11,11,1,5,11,-11,-10,1,5,11,10,11,1,
        5,11,15,15,18,6,11,15,15,18,7,11,15,15,18,8,11,15,15,18,9,11,15,15,18,10,11,15,15,18,11,11,15,15,18,12,11,15,15,18,13,11,15,15,18,14,11,15,15,18,
        15,11,15,15,18,16,11,15,15,18,17,11,15,15,18,18,11,15,15,18,19,11,15,15,18,20,11,15,15,18,21,11,15,15,18,22,11,15,15,18,23,11,15,15,18,24,11,15,15,18,
        25,11,15,15,18,26,11,15,15,18,27,11,15,15,18,28,11,15,15,18,29,-7,0,0,37,29,-6,-1,1,37,29,-5,-2,2,37,29,-4,-3,3,37,29,-3,-4,4,37,29,-2,-5,5,37,
        29,-1,-6,6,37,29,0,-7,7,37,29,1,-6,6,37,29,2,-5,5,37,29,3,-4,4,37,29,4,-3,3,37,29,5,-2,2,37,29,6,-1,1,37,29,7,0,0,37,29,11,15,15,18,
        30,-7,0,0,35,30,-6,-1,-1,35,30,-6,0,0,34,30,-6,1,1,35,30,-5,-2,-2,35,30,-5,-1,-1,34,30,-5,0,0,33,30,-5,1,1,34,30,-5,2,2,35,30,-4,-3,-3,35,
        30,-4,-2,-2,34,30,-4,-1,-1,33,30,-4,0,0,32,30,-4,1,1,33,30,-4,2,2,34,30,-4,3,3,35,30,-3,-4,-4,35,30,-3,-3,-3,34,30,-3,-2,-2,33,30,-3,-1,-1,32,
        30,-3,0,0,31,30,-3,1,1,32,30,-3,2,2,33,30,-3,3,3,34,30,-3,4,4,35,30,-2,-5,-5,35,30,-2,-4,-4,34,30,-2,-3,-3,33,30,-2,-2,-2,32,30,-2,-1,-1,31,
        30,-2,0,0,30,30,-2,1,1,31,30,-2,2,2,32,30,-2,3,3,33,30,-2,4,4,34,30,-2,5,5,35,30,-1,-6,-6,35,30,-1,-5,-5,34,30,-1,-4,-4,33,30,-1,-3,-3,32,
        30,-1,-2,-2,31,30,-1,-1,-1,30,30,-1,0,0,29,30,-1,1,1,30,30,-1,2,2,31,30,-1,3,3,32,30,-1,4,4,33,30,-1,5,5,34,30,-1,6,6,35,30,0,-7,-7,35,
        30,0,-6,-6,34,30,0,-5,-5,33,30,0,-4,-4,32,30,0,-3,-3,31,30,0,-2,-2,30,30,0,-1,-1,29,30,0,0,0,28,30,0,1,1,29,30,0,2,2,30,30,0,3,3,31,
        30,0,4,4,32,30,0,5,5,33,30,0,6,6,34,30,0,7,7,35,30,1,-6,-6,35,30,1,-5,-5,34,30,1,-4,-4,33,30,1,-3,-3,32,30,1,-2,-2,31,30,1,-1,-1,30,
        30,1,0,0,29,30,1,1,1,30,30,1,2,2,31,30,1,3,3,32,30,1,4,4,33,30,1,5,5,34,30,1,6,6,35,30,2,-5,-5,35,30,2,-4,-4,34,30,2,-3,-3,33,
        30,2,-2,-2,32,30,2,-1,-1,31,30,2,0,0,30,30,2,1,1,31,30,2,2,2,32,30,2,3,3,33,30,2,4,4,34,30,2,5,5,35,30,3,-4,-4,35,30,3,-3,-3,34,
        30,3,-2,-2,33,30,3,-1,-1,32,30,3,0,0,31,30,3,1,1,32,30,3,2,2,33,30,3,3,3,34,30,3,4,4,35,30,4,-3,-3,35,30,4,-2,-2,34,30,4,-1,-1,33,
        30,4,0,0,32,30,4,1,1,33,30,4,2,2,34,30,4,3,3,35,30,5,-2,-2,35,30,5,-1,-1,34,30,5,0,0,33,30,5,1,1,34,30,5,2,2,35,30,6,-1,-1,35,
        30,6,0,0,34,30,6,1,1,35,30,7,0,0,35,30,11,15,15,18,31,0,0,0,0,31,11,15,15,18,32,-7,0,0,37,32,-6,-1,1,37,32,-5,-2,2,37,32,-4,-3,3,37,
        32,-3,-4,4,37,32,-2,-5,5,37,32,-1,-6,6,37,32,0,-7,-1,37,32,0,0,0,6,32,0,1,7,37,32,1,-6,6,37,32,2,-5,5,37,32,3,-4,4,37,32,4,-3,3,37,
        32,5,-2,2,37,32,6,-1,1,37,32,7,0,0,37,32,11,15,15,18,33,-1,0,0,29,33,0,-1,-1,29,33,0,0,0,28,33,0,1,1,29,33,1,0,0,29,33,11,15,15,18,
        34,0,0,0,0,34,11,15,15,18,35,-7,0,0,37,35,-6,-1,1,37,35,-5,-2,2,37,35,-4,-3,3,37,35,-3,-4,4,37,35,-2,-5,5,37,35,-1,-6,6,37,35,0,-7,-1,37,
        35,0,0,0,6,35,0,1,7,37,35,1,-6,6,37,35,2,-5,5,37,35,3,-4,4,37,35,4,-3,3,37,35,5,-2,2,37,35,6,-1,1,37,35,7,0,0,37,35,11,15,15,18,
        36,-7,0,0,35,36,-6,-1,-1,35,36,-6,0,0,34,36,-6,1,1,35,36,-5,-2,-2,35,36,-5,-1,-1,34,36,-5,0,0,33,36,-5,1,1,34,36,-5,2,2,35,36,-4,-3,-3,35,
        36,-4,-2,-2,34,36,-4,-1,-1,33,36,-4,0,0,34,36,-4,1,1,33,36,-4,2,2,34,36,-4,3,3,35,36,-3,-4,-4,35,36,-3,-3,-3,34,36,-3,-2,-2,33,36,-3,-1,-1,34,
        36,-3,0,0,33,36,-3,1,1,34,36,-3,2,2,33,36,-3,3,3,34,36,-3,4,4,35,36,-2,-5,-5,35,36,-2,-4,-4,34,36,-2,-3,-3,33,36,-2,-2,-2,34,36,-2,-1,-1,33,
        36,-2,0,0,34,36,-2,1,1,33,36,-2,2,2,34,36,-2,3,3,33,36,-2,4,4,34,36,-2,5,5,35,36,-1,-6,-6,35,36,-1,-5,-5,34,36,-1,-4,-4,33,36,-1,-3,-3,34,
        36,-1,-2,-2,33,36,-1,-1,-1,34,36,-1,0,0,33,36,-1,1,1,34,36,-1,2,2,33,36,-1,3,3,34,36,-1,4,4,33,36,-1,5,5,34,36,-1,6,6,35,36,0,-7,-7,35,
        36,0,-6,-6,34,36,0,-5,-5,33,36,0,-4,-4,34,36,0,-3,-3,33,36,0,-2,-2,34,36,0,-1,-1,33,36,0,0,0,34,36,0,1,1,33,36,0,2,2,34,36,0,3,3,33,
        36,0,4,4,34,36,0,5,5,33,36,0,6,6,34,36,0,7,7,35,36,1,-6,-6,35,36,1,-5,-5,34,36,1,-4,-4,33,36,1,-3,-3,34,36,1,-2,-2,33,36,1,-1,-1,34,
        36,1,0,0,33,36,1,1,1,34,36,1,2,2,33,36,1,3,3,34,36,1,4,4,33,36,1,5,5,34,36,1,6,6,35,36,2,-5,-5,35,36,2,-4,-4,34,36,2,-3,-3,33,
        36,2,-2,-2,34,36,2,-1,-1,33,36,2,0,0,34,36,2,1,1,33,36,2,2,2,34,36,2,3,3,33,36,2,4,4,34,36,2,5,5,35,36,3,-4,-4,35,36,3,-3,-3,34,
        36,3,-2,-2,33,36,3,-1,-1,34,36,3,0,0,33,36,3,1,1,34,36,3,2,2,33,36,3,3,3,34,36,3,4,4,35,36,4,-3,-3,35,36,4,-2,-2,34,36,4,-1,-1,33,
        36,4,0,0,34,36,4,1,1,33,36,4,2,2,34,36,4,3,3,35,36,5,-2,-2,35,36,5,-1,-1,34,36,5,0,0,33,36,5,1,1,34,36,5,2,2,35,36,6,-1,-1,35,
        36,6,0,0,34,36,6,1,1,35,36,7,0,0,35,36,11,15,15,18,37,0,0,0,0,37,11,15,15,18,38,-7,0,0,37,38,-6,-1,1,37,38,-5,-2,2,37,38,-4,-3,3,37,
        38,-3,-4,4,37,38,-2,-5,5,37,38,-1,-6,6,37,38,0,-7,-1,37,38,0,0,0,6,38,0,1,7,37,38,1,-6,6,37,38,2,-5,5,37,38,3,-4,4,37,38,4,-3,3,37,
        38,5,-2,2,37,38,6,-1,1,37,38,7,0,0,37,38,11,15,15,18,39,-5,0,0,33,39,-4,-1,-1,33,39,-4,0,0,32,39,-4,1,1,33,39,-3,-2,-2,33,39,-3,-1,-1,32,
        39,-3,0,0,31,39,-3,1,1,32,39,-3,2,2,33,39,-2,-3,-3,33,39,-2,-2,-2,32,39,-2,-1,-1,31,39,-2,0,0,30,39,-2,1,1,31,39,-2,2,2,32,39,-2,3,3,33,
        39,-1,-4,-4,33,39,-1,-3,-3,32,39,-1,-2,-2,31,39,-1,-1,-1,30,39,-1,0,0,29,39,-1,1,1,30,39,-1,2,2,31,39,-1,3,3,32,39,-1,4,4,33,39,0,-5,-5,33,
        39,0,-4,-4,32,39,0,-3,-3,31,39,0,-2,-2,30,39,0,-1,-1,29,39,0,0,0,28,39,0,1,1,29,39,0,2,2,30,39,0,3,3,31,39,0,4,4,32,39,0,5,5,33,
        39,1,-4,-4,33,39,1,-3,-3,32,39,1,-2,-2,31,39,1,-1,-1,30,39,1,0,0,29,39,1,1,1,30,39,1,2,2,31,39,1,3,3,32,39,1,4,4,33,39,2,-3,-3,33,
        39,2,-2,-2,32,39,2,-1,-1,31,39,2,0,0,30,39,2,1,1,31,39,2,2,2,32,39,2,3,3,33,39,3,-2,-2,33,39,3,-1,-1,32,39,3,0,0,31,39,3,1,1,32,
        39,3,2,2,33,39,4,-1,-1,33,39,4,0,0,32,39,4,1,1,33,39,5,0,0,33,39,11,15,15,18,40,0,0,0,0,40,11,15,15,18,41,-7,0,0,37,41,-6,-1,1,37,
        41,-5,-2,2,37,41,-4,-3,3,37,41,-3,-4,4,37,41,-2,-5,5,37,41,-1,-6,6,37,41,0,-7,-1,37,41,0,0,0,6,41,0,1,7,37,41,1,-6,6,37,41,2,-5,5,37,
        41,3,-4,4,37,41,4,-3,3,37,41,5,-2,2,37,41,6,-1,1,37,41,7,0,0,37,41,11,15,15,18,42,-7,0,0,35,42,-6,-1,-1,35,42,-6,0,0,34,42,-6,1,1,35,
        42,-5,-2,-2,35,42,-5,-1,-1,34,42,-5,0,0,33,42,-5,1,1,34,42,-5,2,2,35,42,-4,-3,-3,35,42,-4,-2,-2,34,42,-4,-1,-1,33,42,-4,0,0,32,42,-4,1,1,33,
        42,-4,2,2,34,42,-4,3,3,35,42,-3,-4,-4,35,42,-3,-3,-3,34,42,-3,-2,-2,33,42,-3,-1,-1,32,42,-3,0,0,31,42,-3,1,1,32,42,-3,2,2,33,42,-3,3,3,34,
        42,-3,4,4,35,42,-2,-5,-5,35,42,-2,-4,-4,34,42,-2,-3,-3,33,42,-2,-2,-2,32,42,-2,-1,-1,31,42,-2,0,0,30,42,-2,1,1,31,42,-2,2,2,32,42,-2,3,3,33,
        42,-2,4,4,34,42,-2,5,5,35,42,-1,-6,-6,35,42,-1,-5,-5,34,42,-1,-4,-4,33,42,-1,-3,-3,32,42,-1,-2,-2,31,42,-1,-1,-1,30,42,-1,0,0,29,42,-1,1,1,30,
        42,-1,2,2,31,42,-1,3,3,32,42,-1,4,4,33,42,-1,5,5,34,42,-1,6,6,35,42,0,-7,-7,35,42,0,-6,-6,34,42,0,-5,-5,33,42,0,-4,-4,32,42,0,-3,-3,31,
        42,0,-2,-2,30,42,0,-1,-1,29,42,0,0,0,28,42,0,1,1,29,42,0,2,2,30,42,0,3,3,31,42,0,4,4,32,42,0,5,5,33,42,0,6,6,34,42,0,7,7,35,
        42,1,-6,-6,35,42,1,-5,-5,34,42,1,-4,-4,33,42,1,-3,-3,32,42,1,-2,-2,31,42,1,-1,-1,30,42,1,0,0,29,42,1,1,1,30,42,1,2,2,31,42,1,3,3,32,
        42,1,4,4,33,42,1,5,5,34,42,1,6,6,35,42,2,-5,-5,35,42,2,-4,-4,34,42,2,-3,-3,33,42,2,-2,-2,32,42,2,-1,-1,31,42,2,0,0,30,42,2,1,1,31,
        42,2,2,2,32,42,2,3,3,33,42,2,4,4,34,42,2,5,5,35,42,3,-4,-4,35,42,3,-3,-3,34,42,3,-2,-2,33,42,3,-1,-1,32,42,3,0,0,31,42,3,1,1,32,
        42,3,2,2,33,42,3,3,3,34,42,3,4,4,35,42,4,-3,-3,35,42,4,-2,-2,34,42,4,-1,-1,33,42,4,0,0,32,42,4,1,1,33,42,4,2,2,34,42,4,3,3,35,
        42,5,-2,-2,35,42,5,-1,-1,34,42,5,0,0,33,42,5,1,1,34,42,5,2,2,35,42,6,-1,-1,35,42,6,0,0,34,42,6,1,1,35,42,7,0,0,35,42,11,15,15,18,
        43,0,0,0,0,43,11,15,15,18,
    };
    private static final int[] MT_TOP = {
        0,-8,0,0,4,0,-7,-1,-1,4,0,-7,0,0,37,0,-7,1,1,4,0,-6,-2,-2,4,0,-6,-1,1,37,0,-6,2,2,4,0,-5,-3,-3,4,0,-5,-2,2,37,0,-5,3,3,4,
        0,-4,-4,-4,4,0,-4,-3,3,37,0,-4,4,4,4,0,-3,-5,-5,4,0,-3,-4,4,37,0,-3,5,5,4,0,-2,-6,-6,4,0,-2,-5,5,37,0,-2,6,6,4,0,-1,-7,-7,4,
        0,-1,-6,6,37,0,-1,7,7,4,0,0,-8,-8,4,0,0,-7,-1,37,0,0,0,0,6,0,0,1,7,37,0,0,8,8,4,0,1,-7,-7,4,0,1,-6,6,37,0,1,7,7,4,
        0,2,-6,-6,4,0,2,-5,5,37,0,2,6,6,4,0,3,-5,-5,4,0,3,-4,4,37,0,3,5,5,4,0,4,-4,-4,4,0,4,-3,3,37,0,4,4,4,4,0,5,-3,-3,4,
        0,5,-2,2,37,0,5,3,3,4,0,6,-2,-2,4,0,6,-1,1,37,0,6,2,2,4,0,7,-1,-1,4,0,7,0,0,37,0,7,1,1,4,0,8,0,0,4,0,11,15,15,18,
        1,11,15,15,18,2,11,15,15,18,3,11,15,15,18,4,-17,0,0,19,4,-16,-1,1,19,4,-15,-2,2,19,4,-14,-3,3,19,4,-13,-4,4,19,4,-12,-5,5,19,4,-11,-6,6,19,
        4,-10,-7,7,19,4,-9,-8,8,19,4,-8,-9,9,19,4,-7,-10,-1,19,4,-7,0,0,20,4,-7,1,1,21,4,-7,2,2,20,4,-7,3,10,19,4,-6,-11,-1,19,4,-6,0,2,20,
        4,-6,3,11,19,4,-5,-12,-1,19,4,-5,0,1,20,4,-5,2,12,19,4,-4,-13,-1,19,4,-4,0,1,20,4,-4,2,13,19,4,-3,-14,-1,19,4,-3,0,1,20,4,-3,2,14,19,
        4,-2,-15,-1,19,4,-2,0,1,20,4,-2,2,15,19,4,-1,-16,-2,19,4,-1,-1,1,20,4,-1,2,16,19,4,0,-17,-2,19,4,0,-1,-1,20,4,0,0,0,0,4,0,1,1,20,
        4,0,2,17,19,4,1,-16,-2,19,4,1,-1,1,20,4,1,2,16,19,4,2,-15,-1,19,4,2,0,1,20,4,2,2,15,19,4,3,-14,-1,19,4,3,0,1,20,4,3,2,14,19,
        4,4,-13,-1,19,4,4,0,1,20,4,4,2,13,19,4,5,-12,-1,19,4,5,0,1,20,4,5,2,12,19,4,6,-11,-1,19,4,6,0,2,20,4,6,3,11,19,4,7,-10,11,19,
        4,8,-9,12,19,4,9,-8,8,19,4,9,11,13,19,4,10,-7,7,19,4,10,12,14,19,4,11,-6,6,19,4,11,13,14,19,4,12,-5,5,19,4,13,-4,4,19,4,14,-3,3,19,
        4,15,-2,2,19,4,16,-1,1,19,4,17,0,0,19,5,-7,0,0,11,5,-7,1,1,14,5,-7,2,2,8,5,-6,0,0,15,5,-6,1,1,11,5,-6,2,2,9,5,-5,0,0,15,
        5,-5,1,1,16,5,-4,0,0,15,5,-4,1,1,16,5,-3,0,0,15,5,-3,1,1,17,5,-2,0,0,15,5,-2,1,1,16,5,-1,-1,-1,11,5,-1,0,0,9,5,-1,1,1,16,
        5,0,-1,-1,10,5,0,1,1,16,5,1,-1,-1,12,5,1,0,0,8,5,1,1,1,16,5,2,0,0,15,5,2,1,1,16,5,3,0,0,15,5,3,1,1,16,5,4,0,0,15,
        5,4,1,1,16,5,5,0,0,15,5,5,1,1,10,5,6,0,0,12,5,6,1,1,13,5,6,2,2,5,
    };

    public static void mobTower(MinecraftClient mc) {
        if (mc.player == null) return;
        int[] c = center5(mc);
        int bx = c[0], by = c[1], bz = c[2];

        begin("刷怪塔-4核优化版");
        StructureUndo.snapshot(mc, bx - 22, by - 1, bz - 20, bx + 22, by + 56, bz + 20);

        // 清场 + 平整地面
        fill(bx - 22, by + 1, bz - 20, bx + 22, by + 56, bz + 20, "minecraft:air");
        fill(bx - 22, by, bz - 20, bx + 22, by, bz + 20, "minecraft:grass_block");

        // 塔体（含基地、主平台、4 个刷怪核）
        emitSeg(bx, by, bz, MT_TOWER, 0);
        // 顶盘 + 伞盖 + 红石环
        emitSeg(bx, by, bz, MT_TOP, 44);

        mc.player.sendMessage(new net.minecraft.text.LiteralText(
                "§e[GhostMenu] 刷怪塔完成：业主优化版 4 核复刻（" + (MT_TOWER.length / 5 + MT_TOP.length / 5) + " 段）。"
                        + "4 个刷怪盘各带观察者+发射器，伞盖红石环拉杆启动。"
                        + (integrated() != null ? "单机：发射器已装水桶。" : "联机：给 5 个发射器手动放水桶。")), false);
    }

    /** 按段表重建：offY 为高度偏移 */
    private static void emitSeg(int bx, int by, int bz, int[] data, int offY) {
        for (int i = 0; i + 4 < data.length; i += 5) {
            int dy = data[i] + offY, dz = data[i + 1];
            int x1 = data[i + 2], x2 = data[i + 3];
            String b = MT_BLOCKS[data[i + 4]];
            int y = by + dy, z = bz + dz;
            if (x1 == x2) set(bx + x1, y, z, b);
            else fill(bx + x1, y, z, bx + x2, y, z, b);
        }
    }
    // ===== 业主存档精确复刻数据（X51,Y3,Z-20 为锚点，逐格来自 新的世界(4).zip）=====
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