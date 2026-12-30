package momijiLib.type.world.blocks.distribution;

import arc.Events;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.input.InputHandler;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.StackConveyor;

import static mindustry.Vars.*;

/**
 * <b>兼容层</b>: 让<b>原版</b>打包带在拖动放置时也能自动换成交叉器.<p>
 *
 * <h3>为什么只做"兼容"</h3>
 * 自动替换的官方入口是 {@code Block.getReplacement(req, plans)}, 由 {@link PackedConveyor}
 * 这类"我们自己的打包带方块"按原版 {@code junctionReplacement} 字段实现, 走的是原版流程,
 * 不需要这个类.<p>
 *
 * <p>但原版 {@code plastanium-conveyor} / {@code surge-conveyor} 的 Block 类换不了,
 * 没有那个字段. 于是这里补救一下: 勾稽关系反过来写在<b>交叉器</b>上
 * ({@link StackConveyorJunction#replaces}), 只在"拖的方块自己没有 junctionReplacement"时生效.</p>
 *
 * <h3>生效条件(全部满足)</h3>
 * <ul>
 *   <li>正在铺的方块是 {@link StackConveyor}, 且<b>不是</b> {@link PackedConveyor};</li>
 *   <li>存在某个交叉器在 {@code replaces} 里点名了这条打包带;</li>
 *   <li>这一格处在十字交叉点上(判定与 {@link PackedConveyor#junctionFor} 完全一致).</li>
 * </ul>
 *
 * <p>没有"全局回退": 没点名就不替换, 和原版普通传送带"方块自己声明"的行为保持一致.</p>
 *
 * @author teku191, deepseek-flash
 * @see StackConveyorJunction#replaces
 * @see PackedConveyor#junctionReplacement
 * @since 2026-12-11
 */
public final class PackedJunctionCompat{

    /** 是否启用兼容层. */
    public static boolean enabled = true;

    private static boolean installed;
    private static boolean sawPlans;
    private static float lastLog = -999f;

    private PackedJunctionCompat(){
    }

    /** 挂上 {@link Trigger#draw} 钩子. 在 {@code Mod.init()} 里调用. */
    public static void install(){
        if(installed) return;
        installed = true;

        Events.run(Trigger.draw, PackedJunctionCompat::beforeDraw);
        Log.info("[MomijiLib] 原版打包带兼容: 已挂载(仅处理 replaces 声明过的打包带).");
    }

    private static void beforeDraw(){
        if(!enabled || headless) return;
        if(Vars.state == null || !Vars.state.isGame()) return;

        InputHandler input = Vars.control == null ? null : Vars.control.input;
        if(input == null) return;

        Seq<BuildPlan> plans = input.linePlans;
        if(plans.size < 2) return;

        Block placing = input.block;

        //我们的打包带走原版 getReplacement 流程, 这里不插手
        if(!(placing instanceof StackConveyor) || placing instanceof PackedConveyor) return;

        if(!sawPlans){
            sawPlans = true;
            Log.info("[MomijiLib] 原版打包带兼容: 钩子已激活(检测到正在铺设的线路).");
        }

        Block junction = junctionFor(placing);
        if(junction == null) return;   //没有交叉器点名这条打包带 → 不替换(无全局回退)

        int replaced = 0;

        for(int i = 0; i < plans.size; i++){
            BuildPlan plan = plans.get(i);
            if(plan == null || plan.block == null) continue;
            if(plan.block != placing) continue;

            Block result = PackedConveyor.junctionFor(plan, plans, junction);
            if(result != null){
                plan.block = result;
                replaced++;
            }
        }

        if(replaced > 0 && Time.time > lastLog + 60f){
            lastLog = Time.time;
            Log.info("[MomijiLib] 原版打包带兼容: 本次拖拽替换了 @ 格.", replaced);
        }
    }

    /** 找一个"点名了这条打包带"的交叉器. */
    private static Block junctionFor(Block conveyor){
        for(Block b : content.blocks()){
            if(b instanceof StackConveyorJunction j && j.replaces(conveyor)){
                return b;
            }
        }
        return null;
    }
}
