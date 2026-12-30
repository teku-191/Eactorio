/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.scene.ui.layout.Table;
import mindustry.gen.Unit;

/**
 * 与 {@link OffsetForceFieldAbility} 完全相同, 唯一区别是护盾容量不走单位的
 * {@code unit.shield} 共享池, 而是存放在能力自己的 {@code data} 里.
 *
 * <p>因此:</p>
 * <ul>
 *   <li>每个实例都有独立的护盾值、破盾冷却和回复, 和 {@code ShieldArcAbility} 一样;</li>
 *   <li>同一个单位可以叠加多个本能力, 它们不会互相覆盖;</li>
 *   <li>{@code data} 是 {@code Ability} 唯一会自动同步的字段, 所以联机/存档都和原版护盾一致.</li>
 * </ul>
 *
 * <p>注意: 原版 HUD 的护盾侧条对 {@code ForceFieldAbility} 固定读取
 * {@code unit.shield}, 所以操控该单位时侧条可能显示 0; 单位信息面板里的护盾条
 * ({@link #displayBars}) 是正确的. 需要的话可以再改成隐藏侧条或换基类.</p>
 */
public class IndependentForceFieldAbility extends OffsetForceFieldAbility{

    @Override
    protected float getShield(Unit unit){
        return data;
    }

    @Override
    protected void setShield(Unit unit, float value){
        data = value;
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        t.row();
        t.add(Core.bundle.get("ability.stat.independent"));
    }
}
