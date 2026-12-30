/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.math.Mathf;
import arc.scene.ui.layout.Table;
import arc.util.Log;
import arc.util.Strings;
import mindustry.Vars;
import mindustry.entities.abilities.Ability;
import mindustry.entities.abilities.ShieldArcAbility;
import mindustry.gen.Unit;
import mindustry.graphics.Pal;
import mindustry.type.UnitType;
import mindustry.ui.Bar;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * 分段旋转弧形护盾.
 *
 * <p>配置总弧度 {@link #arc}、段数 {@link #segments}、段间隔 {@link #gap} 后,
 * 在 {@link #init(UnitType)} 里自动算出每一段的弧度, 并把 N 个
 * {@link SpinningShieldArcAbility} 追加到该单位类型的 ability 列表.</p>
 *
 * <p>为什么是"追加 N 个能力"而不是"一个能力管 N 段": Ability 只有 {@code data}
 * 一个字段会被同步, 一个实例只能携带一份护盾值. 拆成 N 个能力后, 每段都直接复用
 * 原版 ShieldArcAbility 的 {@code data}, 于是护盾值、破盾冷却、回复全部天然独立,
 * 联机和存档也不需要额外处理.</p>
 *
 * <p>这个类本身不产生护盾, 只负责展开几何参数和显示汇总信息.</p>
 */
public class SegmentedShieldArcAbility extends ShieldArcAbility{

    /** 段数, 会被 clamp 到 1..64. */
    public int segments = 3;
    /** 所有段加起来的总弧度 (度), 含段间隔. 1..360. */
    public float arc = 120f;
    /** 相邻段之间的角度间隔 (度). */
    public float gap = 10f;
    /** 自转速度, 度/秒. 负值反向. */
    public float spinSpeed = 30f;
    /** 开火时的转速倍率. */
    public float attackSpinMultiplier = 2f;
    /** 转速平滑系数. <= 0 表示立即切换. */
    public float spinSmooth = 0.15f;

    protected transient boolean expanded;
    /** 本组合能力的 id; 每段会带上同一个值. */
    public transient int group;

    private static int nextGroup = 0;

    public SegmentedShieldArcAbility(){
        //旋转护盾默认常驻, 而不是像原版那样只在开火时出现.
        whenShooting = false;
    }

    @Override
    public void init(UnitType type){
        if(expanded) return;
        expanded = true;
        group = nextGroup++;

        int count = segmentCount();
        float span = Math.max(1f, Math.min(arc, 360f));
        int gapCount = span >= 359.999f ? count : Math.max(0, count - 1);
        float useGap = Math.max(0f, gap);
        float usable = span - useGap * gapCount;

        //总弧度不够分: 把间隔压到一半, 保证每段还有正弧度.
        if(usable <= 0.0001f){
            useGap = gapCount > 0 ? span * 0.5f / gapCount : 0f;
            usable = span - useGap * gapCount;
            Log.warn("[segmented-shield] arc " + arc + " is too small for " + count + " segments with gap " + gap
                + "; gap clamped to " + useGap + ".");
        }
        if(usable <= 0.0001f) usable = span;

        float segAngle = usable / count;

        float start = angleOffset - span / 2f;

        for(int i = 0; i < count; i++){
            SpinningShieldArcAbility leaf = new SpinningShieldArcAbility();
            copyShieldFields(this, leaf);

            leaf.angle = segAngle;
            leaf.angleOffset = start + segAngle / 2f + i * (segAngle + useGap);
            leaf.baseOffset = leaf.angleOffset;
            leaf.spinSpeed = spinSpeed;
            leaf.attackSpinMultiplier = attackSpinMultiplier;
            leaf.spinSmooth = spinSmooth;
            leaf.group = group;
            //段本身不进入核心数据库, 也不单独出护盾条.
            leaf.display = false;

            type.abilities.add(leaf);
        }

        //子段已经拿到了"每段 max"; 组合能力本身不产生护盾, 但 HudFragment 会取
        //单位身上第一个 ShieldArcAbility 来画护盾条, 所以把它变成汇总条.
        max = max * count;
    }

    /**
     * 这个能力自身不产生护盾, 只把各段护盾值汇总到自己的 {@code data} 上,
     * 让 {@code HudFragment} 的护盾侧条显示整体剩余量.
     */
    @Override
    public void update(Unit unit){
        if(Vars.net.client()) return;

        float sum = 0f;
        for(Ability ability : unit.abilities){
            if(ability instanceof SpinningShieldArcAbility segment && segment.group == group){
                sum += Math.max(segment.data, 0f);
            }
        }
        data = Math.min(sum, max);
    }

    @Override
    public void created(Unit unit){
    }

    @Override
    public void displayBars(Unit unit, Table bars){
        bars.add(new Bar("stat.shieldhealth", Pal.accent, () -> {
            float current = 0f, max = 0f;
            for(Ability ability : unit.abilities){
                if(ability instanceof SpinningShieldArcAbility segment && segment.group == group){
                    current += Math.max(segment.data, 0f);
                    max += segment.scaledMax(unit);
                }
            }
            return max <= 0f ? 0f : current / max;
        })).row();
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        int count = segmentCount();
        float perSegment = expanded && count > 0 ? max / count : max;

        t.row();
        t.add(abilityStat("segments", count));
        t.row();
        t.add(abilityStat("segmenthealth", Strings.autoFixed(perSegment, 1)));
        t.row();
        t.add(abilityStat("arc", Strings.autoFixed(arc, 1)));
    }

    protected int segmentCount(){
        return Mathf.clamp(segments, 1, 64);
    }

    /** 把父能力上所有 ShieldArcAbility 的公开配置字段复制给子段, 新字段自动跟随. */
    private static void copyShieldFields(ShieldArcAbility from, ShieldArcAbility to){
        for(Field field : ShieldArcAbility.class.getFields()){
            int mod = field.getModifiers();
            if(Modifier.isStatic(mod) || Modifier.isFinal(mod)) continue;
            if(field.getName().equals("data") || field.getName().equals("display")) continue;

            try{
                field.set(to, field.get(from));
            }catch(IllegalAccessException e){
                Log.warn("[segmented-shield] failed to copy field " + field.getName());
            }
        }
    }
}
