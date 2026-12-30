package momijiLib.type.world.blocks.defense.turrets;

import arc.math.Angles;
import arc.math.Mathf;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.content.StatusEffects;
import mindustry.entities.Units;
import mindustry.type.Liquid;
import mindustry.world.blocks.defense.turrets.TractorBeamTurret;

import static mindustry.Vars.*;

/**
 * 原版“差扰”(parallax / {@link TractorBeamTurret})的“带符号拉力”版本。
 *
 * <p>原版直接把这个值塞给 {@code Vec2.limit(...)}:
 * {@code force + (1 - dist / range) * scaledForce}。
 * 负数会翻转 {@code limit} 的方向, 和正的 {@code scaledForce} 叠加后,
 * 实际拉力方向取决于两者之和的正负, 很难稳定地把负 {@code force} 当成“推力”使用。</p>
 *
 * <p>本类把 {@code force} 和 {@code scaledForce} 先求和, 再明确拆成:</p>
 * <ul>
 *     <li>方向: 和为正 -> 拉向炮台; 和为负 -> 推离炮台;</li>
 *     <li>大小: {@code abs(和)}。</li>
 * </ul>
 *
 * <p>因此 {@code force: -16, scaledForce: -9} 会稳定地推;
 * {@code force: 16, scaledForce: 9} 会稳定地吸;
 * 一正一负时会在某个距离发生方向翻转 (这是两者相加的自然结果)。</p>
 *
 * @since 2026-12-06
 * @author Momiji142857 (with DeepSeek)
 */
public class SignedTractorBeamTurret extends TractorBeamTurret{

    public SignedTractorBeamTurret(String name){
        super(name);
    }

    public class SignedTractorBeamBuild extends TractorBeamBuild{

        @Override
        public void updateTile(){
            if(activationTimer > 0){
                activationTimer -= Time.delta;
                return;
            }

            float eff = efficiency * coolantMultiplier, edelta = eff * delta();

            //retarget
            if(timer(timerTarget, retargetTime)){
                target = Units.closestEnemy(team, x, y, range, u -> u.checkTarget(targetAir, targetGround));
            }

            //consume coolant
            if(target != null && coolant != null){
                float maxUsed = coolant.amount;

                Liquid liquid = liquids.current();
                float used = Math.min(Math.min(liquids.get(liquid), maxUsed * Time.delta), Math.max(0, (1f / coolantMultiplier) / liquid.heatCapacity));

                liquids.remove(liquid, used);

                if(Mathf.chance(0.06 * used)){
                    coolEffect.at(x + Mathf.range(size * tilesize / 2f), y + Mathf.range(size * tilesize / 2f));
                }

                coolantMultiplier = 1f + (used * liquid.heatCapacity * coolantMultiplier);
            }

            any = false;

            //look at target
            if(target != null && target.within(this, range + target.hitSize/2f) && target.team() != team && target.checkTarget(targetAir, targetGround) && efficiency > 0.02f){
                if(!headless){
                    control.sound.loop(shootSound, this, shootSoundVolume);
                }

                float dest = angleTo(target);
                rotation = Angles.moveToward(rotation, dest, rotateSpeed * edelta);
                lastX = target.x;
                lastY = target.y;
                strength = Mathf.lerpDelta(strength, 1f, 0.1f);

                //shoot when possible
                if(Angles.within(rotation, dest, shootCone)){
                    if(damage > 0){
                        target.damageContinuousPierce(damage * eff * timeScale * state.rules.blockDamage(team));
                    }

                    if(status != StatusEffects.none && Mathf.chance(statusChance)){
                        target.apply(status, statusDuration);
                    }

                    any = true;

                    //带符号拉力: 正=拉, 负=推; limit 永远只接收正数
                    float signed = force + (1f - target.dst(this) / range) * scaledForce;
                    float magnitude = Math.abs(signed);

                    if(magnitude > 0.0001f){
                        //从目标指向炮台 = 拉拽方向
                        Tmp.v1.set(this).sub(target);

                        //负值翻成推力方向
                        if(signed < 0f){
                            Tmp.v1.scl(-1f);
                        }

                        target.impulseNet(Tmp.v1.limit(magnitude * edelta));
                    }
                }
            }else{
                strength = Mathf.lerpDelta(strength, 0, 0.1f);
            }
        }
    }
}
