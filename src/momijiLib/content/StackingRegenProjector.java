/* 作者: teku191, deepseek-flash */
package momijiLib.content;

import mindustry.world.blocks.defense.RegenProjector;
import mindustry.world.consumers.ConsumeItems;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import mindustry.world.meta.StatValues;

import static mindustry.Vars.*;

/**
 * 原版再生投影仪 (regen-projector) 的替换本体.
 *
 * <p>为什么需要这个子类: 详情面板每次都会 {@code computeStats() -> setStats()}, 而原版
 * {@code RegenProjector.setStats()} 里的强化说明写死了 0f 范围
 * ({@code StatValues.itemBoosters(..., optionalMultiplier, 0f, items)}) —— 不改这个类就没法把强化范围
 * 写进详情面板. 另外放置预览 {@code drawPlace()} 也要补画强化后的范围.</p>
 *
 * <p>实例由 {@link RegenProjectorStacking} 换进来 (保留原 id / 名字 / 科技树节点, 字段从旧实例复制),
 * 建筑类仍然通过 {@code Block.buildType} 换成 {@link RegenProjectorStacking.StackingRegenBuild}.</p>
 */
public class StackingRegenProjector extends RegenProjector{

    public StackingRegenProjector(String name){
        super(name);
    }

    @Override
    public void setStats(){
        //照抄原版 RegenProjector.setStats, 只把强化说明里的范围 0f 换成 rangeBoost
        stats.timePeriod = optionalUseTime;
        super.setStats();

        if(findConsumer(c -> c instanceof ConsumeItems) instanceof ConsumeItems cons){
            stats.remove(Stat.booster);
            stats.add(Stat.booster, StatValues.itemBoosters(
                "{0}" + StatUnit.timesSpeed.localized(),
                stats.timePeriod, optionalMultiplier,
                //itemBoosters 里的 rangeBoost 是世界单位(像素), 显示时除以 tilesize 换算成格;
                //而 RegenProjector 的 range / rangeBoost 是格数 —— 所以这里要乘 tilesize, 否则显示成 +0.88 格
                RegenProjectorStacking.rangeBoost * tilesize,
                cons.items
            ));
        }
    }

    @Override
    public void drawPlace(int x, int y, int rotation, boolean valid){
        super.drawPlace(x, y, rotation, valid);
        RegenProjectorStacking.drawBoostedPlace(this, x, y);
    }
}
