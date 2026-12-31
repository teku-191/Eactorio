package momijiLib.entities.abilities;

import arc.Core;
import arc.scene.ui.layout.Table;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import mindustry.Vars;
import mindustry.entities.abilities.Ability;
import mindustry.gen.Unit;
import mindustry.type.StatusEffect;
import mindustry.type.UnitType;
import mindustry.world.meta.StatValues;

/**
 * 状态影响: 单位拥有指定状态效果时, 修改其基础属性; 状态消失后恢复.
 *
 * <p>叠加规则: 多个同类、不同触发状态的效果同时生效时, 生命上限、移动/转向速度、造成伤害、
 * 护甲、开火速率、建造速度、受到伤害都按乘法叠加; 自修复速度按加法叠加.</p>
 *
 * <p>实现要点(160.7):</p>
 * <ul>
 *   <li>{@code StatusComp.update()} 每 tick 先把 {@code speedMultiplier / damageMultiplier /
 *       reloadMultiplier / buildSpeedMultiplier / healthMultiplier / armorOverride} 重置为
 *       状态效果算出的值, 之后才执行 Ability.update(), 所以这里直接乘上去即可, 默认会叠加
 *       状态效果自身的倍率, 不需要管状态是何时加上的.</li>
 *   <li>生命倍率: 160.7 的状态 {@code healthMultiplier} 实际是伤害除数, 不会改 {@code maxHealth}.
 *       所以本能力自己缩放 {@code unit.maxHealth}, 并在倍率变化时按同一比例缩放当前血量.</li>
 *   <li>受到伤害倍率: 原版 {@code ShieldComp.damage} 除以 {@code unit.healthMultiplier},
 *       所以把 {@code unit.healthMultiplier} 乘以 {@code 1 / damageTakenMultiplier}.</li>
 *   <li>开火速率: 对应原版 {@code reloadMultiplier}, 数值越大射得越快.</li>
 *   <li>自修复: 原版单位没有统一的"自修复速度"字段, 由本能力直接提供 HP/秒 的生命变化;
 *       正数回复, 负数持续掉血. 同一个单位上的多个本能力会把生效中的 regen 相加后只结算一次.</li>
 * </ul>
 *
 * <p>护甲倍率作用在当前有效护甲上(优先 {@code armorOverride}, 否则 {@code armor}),
 * 并写回 {@code armorOverride}; 原版每 tick 会重置它, 所以状态结束后会自动恢复.</p>
 */
public class StatusInfluenceAbility extends Ability{

    /** 触发这个能力的状态效果. */
    public @Nullable StatusEffect status;
    /** JSON 用: 状态效果名 (延迟到 init() 解析, 避免内容加载顺序问题). */
    public @Nullable String statusName;

    /** 生命上限倍率. 变化时当前血量按同比例缩放(恢复时也缩回去). */
    public float healthMultiplier = 1f;
    /** 自修复速度, 生命值/秒. 可为负(持续掉血). 多个生效时相加. */
    public float regen = 0f;
    /** 移动与转向速度倍率 (对应原版 unit.speedMultiplier). */
    public float speedMultiplier = 1f;
    /** 造成伤害倍率 (对应原版 unit.damageMultiplier). */
    public float damageMultiplier = 1f;
    /** 护甲值倍率 (乘在当前有效护甲上). */
    public float armorMultiplier = 1f;
    /** 开火速率倍率 (对应原版 unit.reloadMultiplier, 越大越快). */
    public float reloadMultiplier = 1f;
    /** 建造速度倍率 (对应原版 unit.buildSpeedMultiplier). */
    public float buildSpeedMultiplier = 1f;
    /** 受到伤害的倍率 (0.5 = 只受一半, 2 = 受双倍). */
    public float damageTakenMultiplier = 1f;

    /** 上一次已经乘进 maxHealth 的生命倍率. 存放在 data 里, 这样读档/同步后能恢复. */
    protected transient float appliedHealthMul = 1f;
    protected transient boolean initialized;

    public StatusInfluenceAbility(){
    }

    @Override
    public void init(UnitType type){
        if(status == null && statusName != null && !statusName.isEmpty()){
            status = Vars.content.statusEffect(statusName);
        }
    }

    @Override
    public void created(Unit unit){
        initialized = true;
        appliedHealthMul = 1f;
        //data 会被 TypeIO 存档/同步, 用来保存"当前 maxHealth 已被缩放到的倍率".
        data = 1f;
    }

    /** 当前单位是否拥有触发状态. */
    public boolean isActive(Unit unit){
        return status != null && unit.hasEffect(status);
    }

    @Override
    public String localized(){
        return Core.bundle.get("ability.statusinfluence");
    }

    @Override
    public void update(Unit unit){
        if(!initialized){
            //读档/联机首次同步: afterRead -> setType 会把 maxHealth 重置为 type.health,
            //而存档里的 health 是按上次缩放后的上限存的. data 里记着上次的倍率.
            initialized = true;
            float prev = data > 0.001f ? data : 1f;
            appliedHealthMul = prev;
            if(prev != 1f){
                unit.maxHealth *= prev;
                if(unit.health > unit.maxHealth) unit.health = unit.maxHealth;
            }
        }

        boolean active = isActive(unit);
        float target = active ? healthMultiplier : 1f;
        if(!(target > 0f) || Float.isNaN(target) || Float.isInfinite(target)){
            target = 1f;
        }

        if(target != appliedHealthMul){
            float ratio = target / appliedHealthMul;
            float newMax = unit.maxHealth * ratio;
            if(newMax > 0.01f && !Float.isNaN(newMax) && !Float.isInfinite(newMax)){
                unit.maxHealth = newMax;
                if(!unit.dead && unit.health > 0f){
                    unit.health = Math.min(newMax, unit.health * ratio);
                }
                appliedHealthMul = target;
            }
        }
        data = appliedHealthMul;

        if(active){
            if(speedMultiplier != 1f) unit.speedMultiplier *= speedMultiplier;
            if(damageMultiplier != 1f) unit.damageMultiplier *= damageMultiplier;
            if(reloadMultiplier != 1f) unit.reloadMultiplier *= reloadMultiplier;
            if(buildSpeedMultiplier != 1f) unit.buildSpeedMultiplier *= buildSpeedMultiplier;

            if(damageTakenMultiplier != 1f){
                if(damageTakenMultiplier <= 0f){
                    unit.healthMultiplier = Float.POSITIVE_INFINITY;
                }else{
                    unit.healthMultiplier *= 1f / damageTakenMultiplier;
                }
            }

            if(armorMultiplier != 1f){
                float armor = unit.armorOverride >= 0f ? unit.armorOverride : unit.armor;
                unit.armorOverride = armor * armorMultiplier;
            }
        }

        //自修复速度: 只有第一个本能力实例负责结算, 汇总所有生效中的 regen 后只改变一次血量.
        if(isRegenLeader(unit)){
            float rate = 0f;
            for(Ability ability : unit.abilities){
                if(ability instanceof StatusInfluenceAbility other && other.isActive(unit)){
                    rate += other.regen;
                }
            }

            if(rate != 0f && !unit.dead){
                float delta = rate * Time.delta / 60f;
                if(delta > 0f){
                    unit.heal(delta);
                }else if(unit.health > 0f){
                    unit.health += delta;
                    if(unit.health <= 0f && !unit.dead){
                        unit.kill();
                    }
                }
            }
        }
    }

    protected boolean isRegenLeader(Unit unit){
        for(Ability ability : unit.abilities){
            if(ability instanceof StatusInfluenceAbility){
                return ability == this;
            }
        }
        return false;
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        t.row();
        if(status != null){
            String statusText = (status.hasEmoji() ? status.emoji() + " " : "") + "[stat]" + status.localizedName;
            t.add(Core.bundle.format("statusinfluence.status", statusText))
                .with(l -> StatValues.withTooltip(l, status));
        }else{
            t.add(Core.bundle.format("statusinfluence.status", statusName == null ? "?" : statusName));
        }

        if(healthMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.health", statText(healthMultiplier, true)));
        }
        if(regen != 0f){
            t.row();
            String color = regen > 0 ? "[stat]" : "[negstat]";
            String value = (regen > 0 ? "+" : "") + Strings.autoFixed(regen, 2);
            t.add(Core.bundle.format("statusinfluence.regen", color + value));
        }
        if(speedMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.speed", statText(speedMultiplier, true)));
        }
        if(damageMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.damage", statText(damageMultiplier, true)));
        }
        if(armorMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.armor", statText(armorMultiplier, true)));
        }
        if(reloadMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.reload", statText(reloadMultiplier, true)));
        }
        if(buildSpeedMultiplier != 1f){
            t.row();
            t.add(Core.bundle.format("statusinfluence.build", statText(buildSpeedMultiplier, true)));
        }
        if(damageTakenMultiplier != 1f){
            t.row();
            //受到伤害是越低越好: >1 为负面(红), <1 为正面.
            t.add(Core.bundle.format("statusinfluence.taken", statText(damageTakenMultiplier, false)));
        }
    }

    /**
     * 与子弹数据里 multStat 一致: 负面值用 [negstat] 红色, 正面/中性用 [stat].
     * @param higherIsBetter false 时越低越好(例如受到伤害倍率)
     */
    private static String statText(float value, boolean higherIsBetter){
        boolean good = higherIsBetter ? value >= 1f : value <= 1f;
        return (good ? "[stat]" : "[negstat]") + Strings.autoFixed(value, 2) + "x";
    }
}
