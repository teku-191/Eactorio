package momijiLib.type.world.blocks.distribution;

import arc.func.Prov;
import arc.util.Log;
import mindustry.content.Blocks;
import mindustry.gen.Building;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.StackConveyor;

/**
 * 把原版两条打包传送带的 <b>Building 类</b>换成我们的版本, 让它们能和
 * {@link StackConveyorJunction} 用"按方向握手"的新协议协作 —— 玩家不需要换任何方块.<p>
 *
 * <h3>为什么能这么做</h3>
 * 决定"每格建筑跑什么逻辑"的是 {@link Block#buildType}(一个公开的 {@code Prov<Building>}),
 * 而不是 Block 类本身. 换掉它只影响 {@code newBuilding()}, 所以:
 * <ul>
 *   <li>Block 类、图集、图标、科技树、蓝图、存档内容 ID <b>全都不变</b>;</li>
 *   <li>原版打包带的存档格式也不变 —— 我们<b>不新增任何持久化字段</b>,
 *       {@code version()} 仍是 0, {@code write()} 字节数完全一致, 移除模组也不会坏档.</li>
 * </ul>
 *
 * <h3>改了什么</h3>
 * 只改"整包交接"那一刻: 前方若是我们的交叉器, 改用
 * {@link StackConveyorJunction.StackConveyorJunctionBuild#tryAcceptFrom(Building, ItemModule, Item)} 询问;
 * 对方收不下就<b>这一 tick 不推</b>, 下一 tick 免费重试(不付 {@code recharge} 的代价).
 * <b>其余情况(前方不是我们的交叉器, 或自己处于拆包状态)一律原样调用 {@code super.updateTile()},
 * 保证 99% 的打包带行为与 vanilla 完全一致.</b>
 *
 * <h3>已知边界</h3>
 * <ul>
 *   <li>{@code buildType} 是"最后写者赢": 若别的模组也换同一个方块, 谁后 init 谁生效;</li>
 *   <li>必须客户端+服务端都装, 否则模拟不同步;</li>
 *   <li>替换只影响之后创建的建筑; 我们在 {@code Mod.init()} 里安装, 那时还没有任何世界被加载.</li>
 * </ul>
 *
 * @author teku191, deepseek-flash
 * @since 2026-12-09
 */
public final class PackedConveyorPatch{

    /** 是否启用. 关掉则原版打包带完全不变, 交叉器退回"伪装成打包带"的兼容模式. */
    public static boolean enabled = true;

    private static boolean installed;

    private PackedConveyorPatch(){
    }

    /** 替换原版两条打包带的 Building 类. 可重复调用. */
    public static void install(){
        if(!enabled) return;

        int patched = 0;
        patched += patch(Blocks.plastaniumConveyor);
        patched += patch(Blocks.surgeConveyor);

        if(patched > 0){
            installed = true;
            Log.info("[MomijiLib] 打包带补丁: 已替换 @ 个原版打包带的建筑类(存档格式不变).", patched);
        }
    }

    /** 检查补丁是否仍然生效(别的模组可能覆盖了 buildType). */
    public static void verify(){
        if(!enabled) return;

        boolean ok = isPatched(Blocks.plastaniumConveyor) && isPatched(Blocks.surgeConveyor);
        if(ok){
            Log.info("[MomijiLib] 打包带补丁: 生效中.");
        }else{
            Log.warn("[MomijiLib] 打包带补丁: 已被其它模组覆盖, 交叉器将退回兼容模式.");
        }
    }

    private static boolean isPatched(Block block){
        return block instanceof StackConveyor sc && sc.buildType instanceof PatchedBuildProv;
    }

    private static int patch(Block block){
        if(!(block instanceof StackConveyor sc)) return 0;
        if(sc.buildType instanceof PatchedBuildProv) return 0;

        sc.buildType = new PatchedBuildProv(sc);
        return 1;
    }

    /** 持有原版方块实例的 {@code Prov}, 顺便可用它判断"是否已打过补丁". */
    public static class PatchedBuildProv implements Prov<Building>{
        private final StackConveyor block;

        public PatchedBuildProv(StackConveyor block){
            this.block = block;
        }

        @Override
        public Building get(){
            return new PatchedConveyorBuild(block);
        }
    }

    /** 原版打包带的替代建筑类: 逻辑全部在 {@link HandshakeConveyorBuild} 里. */
    public static class PatchedConveyorBuild extends HandshakeConveyorBuild{

        public PatchedConveyorBuild(StackConveyor outer){
            super(outer);
        }
    }
}
