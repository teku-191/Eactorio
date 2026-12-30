/* 作者: teku191, deepseek-flash */
package momijiLib.entities.abilities;

import arc.Core;
import arc.math.Angles;
import arc.scene.ui.layout.Table;
import arc.util.Strings;
import arc.util.Time;
import mindustry.content.StatusEffects;
import mindustry.entities.Units;
import mindustry.entities.abilities.StatusFieldAbility;
import mindustry.game.Team;
import mindustry.gen.Unit;
import mindustry.type.StatusEffect;

/**
 * 与 {@link StatusFieldAbility} 的区别:
 * <ul>
 *   <li>状态施加给范围内的敌方单位, 而不是友军;</li>
 *   <li>范围内没有可作用的敌人时不播放波特效, 避免空放 (见 {@link #retryInterval}).</li>
 * </ul>
 *
 * <p>继承而不是复制, 这样 {@code effect / duration / reload / range / onShoot /
 * applyEffect / activeEffect / effectX / effectY / parentizeEffects / effectSizeParam / color}
 * 全部沿用原版字段, JSON 配置方式也完全一样.</p>
 */
public class EnemyStatusFieldAbility extends StatusFieldAbility{

    /** 是否影响空中单位. */
    public boolean targetAir = true;
    /** 是否影响地面/海军单位. */
    public boolean targetGround = true;
    /** 是否影响 derelict (废墟) 阵营单位. 默认不影响. */
    public boolean targetDerelict = false;
    /** 是否跳过 targetable() 为 false 的单位 (无敌/隐匿单位). */
    public boolean requireTargetable = true;

    /**
     * 范围内没有可作用的敌人时, 多久之后重新检测一次 (tick).
     * 用来避免"空放波", 同时不用每 tick 都做一次范围搜索.
     */
    public float retryInterval = 10f;

    /** 本次脉冲是否找到了目标; 只用于决定要不要放波. */
    protected transient boolean anyTarget;

    /** JSON / 反射实例化用. 状态默认 none, 由配置覆盖. */
    public EnemyStatusFieldAbility(){
        super(StatusEffects.none, 60f, 100f, 20f);
    }

    public EnemyStatusFieldAbility(StatusEffect effect, float duration, float reload, float range){
        super(effect, duration, reload, range);
    }

    @Override
    public void update(Unit unit){
        timer += Time.delta;

        if(timer >= reload && (!onShoot || unit.isShooting)){
            anyTarget = false;

            Units.nearbyEnemies(unit.team, unit.x, unit.y, range, other -> {
                if(!isValidTarget(unit, other)) return;

                anyTarget = true;
                other.apply(effect, duration);
                applyEffect.at(other, parentizeEffects);
            });

            //范围内没有可作用的敌人: 不放波, 但也不消耗这次脉冲.
            //把计时器压回 reload - retryInterval, 过一小段时间再检测, 避免空放和每 tick 搜索.
            if(!anyTarget){
                timer = Math.max(0f, reload - Math.max(1f, retryInterval));
                return;
            }

            float x = unit.x + Angles.trnsx(unit.rotation, effectY, effectX);
            float y = unit.y + Angles.trnsy(unit.rotation, effectY, effectX);
            activeEffect.at(x, y, effectSizeParam ? range : unit.rotation, color, parentizeEffects ? unit : null);

            timer = 0f;
        }
    }

    /** 敌方目标过滤: 排除自己/同队/废墟/不可选中/空海层不匹配. */
    protected boolean isValidTarget(Unit source, Unit other){
        if(other == null || other == source || other.dead || !other.isValid()) return false;
        if(other.team == source.team) return false;
        if(!targetDerelict && other.team == Team.derelict) return false;
        if(requireTargetable && !other.targetable(source.team)) return false;
        if(!other.checkTarget(targetAir, targetGround)) return false;
        return true;
    }

    @Override
    public void addStats(Table t){
        super.addStats(t);

        t.row();
        t.add(abilityStat("duration", Strings.autoFixed(duration / 60f, 2)));

        //只在限制了一半目标层时提示, 避免默认配置多一行噪音.
        if(!(targetAir && targetGround)){
            t.row();
            t.add(Core.bundle.get(targetAir ? "ability.enemystatusfield.targetair" : "ability.enemystatusfield.targetground"));
        }
    }
}
