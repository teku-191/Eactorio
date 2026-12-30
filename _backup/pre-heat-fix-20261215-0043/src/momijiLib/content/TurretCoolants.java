package momijiLib.content;

import arc.struct.ObjectSet;
import arc.util.Log;
import mindustry.Vars;
import mindustry.content.TechTree.TechNode;
import mindustry.ctype.UnlockableContent;
import mindustry.gen.Building;
import mindustry.type.Planet;
import mindustry.world.Block;
import mindustry.world.blocks.defense.turrets.BaseTurret;
import mindustry.world.blocks.defense.turrets.ItemTurret;
import mindustry.world.consumers.ConsumeCoolant;
import mindustry.world.consumers.ConsumeLiquid;

/**
 * 把某颗星球科技树里物品炮台的"固定液体冷却"换成"任意冷却液".
 *
 * <p>原版两种冷却写法:</p>
 * <ul>
 *     <li>Serpulo 的物品炮台: {@code coolant = consumeCoolant(x)}, 即 {@link ConsumeCoolant},
 *     它继承 {@code ConsumeLiquidFilter}, 按
 *     {@code liquid.coolant && !gas && temperature <= 0.5 && flammability < 0.1} 过滤,
 *     冷却速度还会乘液体自己的 {@code heatCapacity};</li>
 *     <li>Erekir 的物品炮台: {@code coolant = consume(new ConsumeLiquid(Liquids.water, x))},
 *     只认水.</li>
 * </ul>
 *
 * <p>这个类把后者换成同流量的 {@link ConsumeCoolant}, 于是它们也能吃 cryofluid 之类的冷却液
 * (冷却倍率随热容量变化, 和 Serpulo 一致). 注意 {@link ConsumeCoolant} 不是"任意有热容量的液体",
 * 它仍然要求液体带 {@code coolant} 标记且满足温度/易燃性上限 —— 这正是 Serpulo 炮台的实际行为.</p>
 *
 * @since 2026-11-06
 * @author Momiji142857 (with DeepSeek)
 */
public final class TurretCoolants{

    private TurretCoolants(){
    }

    /**
     * 处理某颗星球科技树里的全部物品炮台.
     *
     * @return 实际改动的方块数
     */
    public static int convertPlanet(Planet planet){
        if(planet == null || planet.techTree == null){
            Log.warn("[turret-coolant] 星球没有科技树, 跳过.");
            return 0;
        }

        //先收集这棵科技树里的全部内容, 再按内容反查方块, 避免依赖方块上的其他标记
        ObjectSet<UnlockableContent> inTree = new ObjectSet<>();
        collect(planet.techTree, inTree);

        int changed = 0;
        for(Block block : Vars.content.blocks()){
            if(!(block instanceof ItemTurret) || !inTree.contains(block)) continue;
            if(convert(block)) changed++;
        }

        Log.info("[turret-coolant] '@' 科技树里的物品炮台: 已改 @ 个.", planet.name, changed);
        return changed;
    }

    /**
     * 把单个炮台的固定液体冷却换成任意冷却液.
     * 已经是 {@link ConsumeCoolant} 的会原样跳过.
     *
     * @return 是否发生了改动
     */
    public static boolean convert(Block block){
        if(!(block instanceof BaseTurret turret)) return false;
        if(!(turret.coolant instanceof ConsumeLiquid fixed)) return false;

        float amount = fixed.amount;
        ConsumeCoolant coolant = new ConsumeCoolant(amount);

        //先把旧的固定液体从消费者构建器里摘掉
        block.removeConsumers(c -> c == turret.coolant);
        turret.coolant = coolant;
        //BaseTurret.reinitializeConsumers() 里的 checkInitCoolant() 会把新消费者加回列表,
        //然后重建 consumers / liquidFilter / hasLiquids 等数组
        block.reinitializeConsumers();

        //换完消费者后, 左侧信息栏里的液体条还是 init 时按"只喝水"登记的(名字是 liquid-water),
        //必须重建一次 bars; afterPatch() 就是原版给"内容被补丁修改"准备的刷新入口:
        //清空 barMap -> setBars() 按新消费者重新登记, 同时重建 itemFilter / liquidFilter
        block.afterPatch();

        //有些炮台还挂着别的固定液体消费者(比如 titan 的氢气), 这时 setBars() 不会加"动态液体条",
        //冷却液就完全没有条了; 手动补一个, 显示当前液体
        block.addLiquidBar((Building build) -> build.liquids.current());

        Log.info("[turret-coolant] '@': 固定冷却液 -> 任意冷却液 (@/tick).", block.name, amount);
        return true;
    }

    private static void collect(TechNode node, ObjectSet<UnlockableContent> out){
        if(node == null) return;
        if(node.content != null) out.add(node.content);
        for(TechNode child : node.children){
            collect(child, out);
        }
    }
}
