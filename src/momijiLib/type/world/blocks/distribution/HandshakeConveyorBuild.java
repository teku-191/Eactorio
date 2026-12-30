package momijiLib.type.world.blocks.distribution;

import arc.math.Mathf;
import mindustry.gen.Building;
import mindustry.world.blocks.distribution.StackConveyor;
import mindustry.world.blocks.distribution.StackConveyor.StackConveyorBuild;

/**
 * 打包传送带的"新协议"建筑实现, 供两处复用:
 * <ul>
 *   <li>{@link PackedConveyorPatch} —— 换掉原版塑钢/surge 打包带的建筑类;</li>
 *   <li>{@link PackedConveyor} —— 可以在 JSON 里定义的自家打包带方块.</li>
 * </ul>
 *
 * <h3>行为</h3>
 * <ul>
 *   <li>正前方是 {@link StackConveyorJunction} 的交叉器时: 用<b>按方向握手</b>代替原版的
 *       {@code link == -1} 推送 —— 收不下就这一 tick 不推, 下 tick 免费重试;</li>
 *   <li>其余任何情况(前方不是交叉器, 或自己处于 {@code stateUnload} 拆包状态): 原样调用
 *       原版 {@code super.updateTile()}, 行为与 vanilla 逐字节一致.</li>
 * </ul>
 *
 * <p>本类<b>不新增任何持久化字段</b>: {@code version()} 仍是 0, {@code write()} 字节数与
 * 原版完全相同, 因此换用它的原版打包带在移除模组后依然能读档.</p>
 *
 * @author teku191, deepseek-flash
 * @see StackConveyorJunction
 * @since 2026-12-09
 */
public abstract class HandshakeConveyorBuild extends StackConveyorBuild{

    protected HandshakeConveyorBuild(StackConveyor outer){
        outer.super();
    }

    @Override
    public void updateTile(){
        Building f = front();
        StackConveyor sc = (StackConveyor)block;

        //只有"前方是我们的交叉器"且"自己处于正常推进状态"时才走新协议
        if(!(f instanceof StackConveyorJunction.StackConveyorJunctionBuild cross) || state == StackConveyorJunction.STATE_UNLOAD){
            super.updateTile();
            return;
        }

        //下面这段照抄原版 updateTile, 只把"整包交接"换成按方向握手
        float eff = enabled ? (efficiency + sc.baseEfficiency) : 1f;

        if(cooldown > 0f) cooldown = Mathf.clamp(cooldown - sc.speed * eff * delta(), 0f, sc.recharge);
        if(link == -1) return;
        if(cooldown > 0f) return;

        if(lastItem == null || !items.has(lastItem)) lastItem = items.first();

        if(!enabled) return;

        if(state != StackConveyorJunction.STATE_LOAD || (items.total() >= getMaximumAccepted(lastItem))){
            if(cross.tryAcceptFrom(this, items, lastItem)){
                //交叉器收下了整包: 自己清空并进入冷却(和原版交接后的状态一致)
                link = -1;
                items.clear();
                cooldown = sc.recharge;
            }
            //收不下就什么都不做: 下一 tick 免费重试(不付 recharge 的代价)
        }
    }
}
