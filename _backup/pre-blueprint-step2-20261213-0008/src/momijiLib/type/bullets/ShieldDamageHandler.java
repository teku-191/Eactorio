package momijiLib.type.bullets;

import mindustry.Vars;
import mindustry.entities.Damage;
import mindustry.entities.bullet.BulletType;
import mindustry.gen.Bullet;
import mindustry.gen.Hitboxc;
import mindustry.gen.Unit;

/**
 * 让原版的单位护盾 ({@code ShieldComp}, 也就是 {@code ShieldRegenFieldAbility} 加上的那层盾)
 * 吃 {@link BulletType#shieldDamageMultiplier}.
 *
 * <p>原版的问题: {@code ShieldComp.rawDamage(float)} 只拿到一个已经过完护甲的伤害数字,
 * 看不到子弹, 所以只能按 1:1 吸盾; 倍率只有 {@code ForceFieldAbility} / {@code ForceProjector}
 * 这类"自己管护盾"的东西在用.</p>
 *
 * <p><b>实现方式:</b> 不去重写整个伤害流程, 而是在调用父类 {@code hitEntity} 之前,
 * 把单位的护盾临时换成一个"原版 1:1 算法恰好能算出正确结果"的等效值;
 * 父类照常结算后, 护盾和血量就已经是对的, 不需要事后修补.
 * 这样击退、状态、命中特效、事件、穿透衰减、击杀判定全部保持原版行为.</p>
 *
 * <p><b>语义(语义 1):</b> 子弹对护盾造成 {@code 伤害 × 倍率} 点护盾伤害;
 * 护盾被打空后, 没消耗掉的部分按 {@code 伤害 − 已吸盾量 / 倍率} 折算回血量.
 * 例: 倍率 0.2 的子弹, 10 点伤害打 100 点盾 → 只掉 2 点盾, 血量不变;
 * 同样的子弹打 1 点盾 → 盾碎, 血量掉 {@code 10 − 1 / 0.2 = 5} 点.</p>
 *
 * @since 2026-10-31
 * @author Momiji142857 (with DeepSeek)
 */
public final class ShieldDamageHandler{

    private ShieldDamageHandler(){
    }

    /**
     * 在 {@code hitEntity} 里调用, 返回应当传给父类 {@code hitEntity} 的 health 参数.
     * 不满足接管条件时原样返回 {@code health}, 因此调用方可以无条件套用.
     *
     * @param type   当前子弹类型 (用来读倍率/穿甲/护甲倍率)
     * @param b      当前子弹
     * @param entity 被命中的实体
     * @param health 父类原本会收到的 health 参数 (只用于穿透衰减计算)
     * @return 调整后的 health 参数; 同时可能就地修改 {@code unit.shield}
     */
    public static float prepare(BulletType type, Bullet b, Hitboxc entity, float health){
        if(!(entity instanceof Unit unit)) return health;

        float mult = type.shieldDamageMultiplier;
        float originalShield = unit.shield;

        //倍率为 1 或者没盾: 直接走原版, 零额外开销
        if(mult == 1f || !(originalShield > 0f)) return health;

        float amount = b.damage;
        if(!(amount > 0f)) return health;

        //maxDamageFraction 的上限是按 shield() 现值算的, 和下面的等效替换会互相干扰, 这种少见情况交回原版
        if(type.maxDamageFraction > 0f) return health;

        //复刻 ShieldComp.damage() 的归一化: 护甲 -> healthMultiplier -> 规则里的单位血量倍率
        float armor = unit.armorOverride >= 0f ? unit.armorOverride : unit.armor;
        float effective;
        if(type.pierceArmor){
            effective = amount / unit.healthMultiplier / Vars.state.rules.unitHealth(unit.team);
        }else{
            //armorMultiplier == 1 时就是普通的 applyArmor(amount, armor), 与父类一致
            effective = Damage.applyArmor(amount, armor * type.armorMultiplier) / unit.healthMultiplier / Vars.state.rules.unitHealth(unit.team);
        }

        if(!(effective > 0f) || Float.isNaN(effective)) return health;

        //按倍率应当被吸掉的护盾点数
        float wanted = effective * mult;

        //父类 rawDamage 会吸掉 min(护盾, effective) 点盾, 余下的进血. 反推一个等效护盾值:
        // - 护盾够用: 设成 shield - wanted + effective, 父类正好吸掉 effective 点,
        //   结束后剩 shield - wanted, 血量不变;
        // - 护盾不够: 设成 shield / mult, 父类把它吸光并溢出 effective - shield/mult 进血,
        //   正好等于语义 1 里"未消耗部分折算回伤害".
        float virtualShield = originalShield >= wanted
            ? originalShield - wanted + effective
            : originalShield / mult;

        unit.shield = virtualShield;

        //父类会用 health + shield 计算穿透衰减; 把差值补回去, 保证 pierce 行为和原来完全一致
        return health + originalShield - virtualShield;
    }
}
