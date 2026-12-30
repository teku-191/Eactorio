/* 作者: teku191, deepseek-flash */
package momijiLib.type.status;

import arc.math.Mathf;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.content.Fx;
import mindustry.entities.units.StatusEntry;
import mindustry.gen.Unit;
import mindustry.type.StatusEffect;

/**
 * 可以单独控制"直接伤害"与"反应伤害"是否穿甲的状态效果。
 *
 * <p>原版 {@link StatusEffect} 有两处写死了穿甲方式:</p>
 * <ul>
 *   <li>{@code damage} 字段每帧固定调用 {@code unit.damageContinuousPierce(damage)},
 *       永远无视护甲, 没有开关;</li>
 *   <li>{@code transitionDamage} 只是一个数字, 真正打出去时是穿甲还是走护甲,
 *       取决于注册反应时写死的那一句 {@code unit.damagePierce(...)} 或 {@code unit.damage(...)}。</li>
 * </ul>
 *
 * <p>本类把这两处都变成可配置的:</p>
 * <ul>
 *   <li>{@link #damagePierce} 控制 {@code damage} 字段;</li>
 *   <li>{@link #transitionDamagePierce} 控制 {@link #reactionDamage(Unit)} 打出的反应伤害。</li>
 * </ul>
 *
 * <p>注意: {@code intervalDamage} 是第三条独立路径, 原版已经有 {@code intervalDamagePierce}
 * 开关, 本类原样沿用, 不受上面两个字段影响。</p>
 *
 * <p>用法示例:</p>
 * <pre>{@code
 * // 每帧 0.2 伤害但会被护甲减伤, 与潮湿反应时打出 30 点穿甲伤害
 * StatusEffect frostbite = new ArmorStatusEffect("frostbite"){{
 *     color = Color.valueOf("8fd7ff");
 *     damage = 0.2f;
 *     damagePierce = false;
 *     transitionDamage = 30f;
 *     transitionDamagePierce = true;
 *
 *     init(() -> affinity(wet, (unit, result, time) -> {
 *         reactionDamage(unit); // 按 transitionDamagePierce 决定穿不穿甲
 *         Fx.hitLancer.at(unit.x, unit.y);
 *     }));
 * }};
 * }</pre>
 *
 * <p>提醒: 反应是否触发由"单位身上已有的效果"那张 transition 表决定
 * ({@code affinities} 是单向登记反应的), 想让两个方向都由本类控制, 需要两个方向各登记一次。</p>
 */
public class ArmorStatusEffect extends StatusEffect{
    /** {@code damage} 字段(每帧伤害)是否无视护甲。false = 走护甲减伤(默认)。 */
    public boolean damagePierce = false;

    /** 反应伤害({@code transitionDamage})是否无视护甲。false = 走护甲减伤(默认)。 */
    public boolean transitionDamagePierce = false;

    public ArmorStatusEffect(String name){
        super(name);
    }

    /**
     * 原版 {@link StatusEffect#update(Unit, StatusEntry)} 的复制,
     * 只把 {@code damage} 的穿甲分支改成由 {@link #damagePierce} 决定;
     * 间隔伤害与粒子表现保持原版行为。
     */
    @Override
    public void update(Unit unit, StatusEntry entry){
        if(damage > 0f){
            if(damagePierce){
                unit.damageContinuousPierce(damage);
            }else{
                unit.damageContinuous(damage);
            }
        }else if(damage < 0f){ //heal unit
            unit.heal(-1f * damage * Time.delta);
        }

        if(intervalDamageTime > 0f){
            entry.damageTime += Time.delta;
            if(entry.damageTime >= intervalDamageTime){
                entry.damageTime %= intervalDamageTime;
                if(intervalDamagePierce){
                    unit.damagePierce(intervalDamage);
                }else{
                    unit.damage(intervalDamage);
                }
            }
        }

        if(!Vars.headless && effect != Fx.none && Mathf.chanceDelta(effectChance) && !unit.inFogTo(Vars.player.team())){
            Tmp.v1.rnd(Mathf.range(unit.type.hitSize / 2f));
            effect.at(unit.x + Tmp.v1.x, unit.y + Tmp.v1.y, 0, color, parentizeEffect ? unit : null);
        }
    }

    /** 用本效果的 {@link #transitionDamage} 打一次反应伤害, 按 {@link #transitionDamagePierce} 决定穿甲。 */
    public void reactionDamage(Unit unit){
        reactionDamage(unit, transitionDamage);
    }

    /** 打一次指定数值的反应伤害, 按 {@link #transitionDamagePierce} 决定穿甲。 */
    public void reactionDamage(Unit unit, float amount){
        if(amount <= 0f) return;

        if(transitionDamagePierce){
            unit.damagePierce(amount);
        }else{
            unit.damage(amount);
        }
    }
}
