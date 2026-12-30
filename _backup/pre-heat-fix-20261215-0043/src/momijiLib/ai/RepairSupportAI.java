package momijiLib.ai;

import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.struct.IntFloatMap;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.ai.UnitStance;
import mindustry.entities.units.AIController;
import mindustry.entities.units.WeaponMount;
import mindustry.gen.Building;
import mindustry.type.Weapon;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock.ConstructBuild;

import static mindustry.Vars.*;

/**
 * 给"非飞行单位"用的建筑维修 AI.
 *
 * <p>原版 {@link mindustry.ai.types.RepairAI} 是给空军写的: 用 {@code moveTo} 直线飞过去,
 * 不经过寻路, 因为空军可以直接飞越地形. 地面/海军单位如果照搬会直接撞墙卡住,
 * 所以这里改成:</p>
 * <ul>
 *     <li>地面/海军单位走 {@link mindustry.ai.ControlPathfinder} (和 {@link mindustry.ai.types.CommandAI} 一样的思路);</li>
 *     <li>目标建筑满血时不会立刻丢失目标(治疗弹会瞬间奶满, 满血/残血反复跳变会让移动一顿一顿的),
 *     而是保留一段时间, 期间继续留在原地待命, 建筑一掉血就继续修;</li>
 *     <li>路径还在计算时沿上一个路点继续走, 不会停下来等结果;</li>
 *     <li>只瞄准"治疗武器"的炮塔, 不会把战斗武器也对着友方建筑浪费输出;</li>
 *     <li>默认不助推 (本版本 {@code canBoost && isFlying()} 时无法开火); 只有玩家手动打开
 *     "助推"立场、且还在赶路时才会升空, 进入维修射程后会自动落地;</li>
 *     <li>目标不可达时记住它一段时间, 避免每帧重复对同一个建筑寻路.</li>
 * </ul>
 *
 * <p>这个控制器只在服务端更新 (UnitComp 里本来就有 net.client 判断), 客户端只负责表现.</p>
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-11-16
 */
public class RepairSupportAI extends AIController{

    /** 重新搜索受损建筑的间隔 (tick). */
    public static float retargetInterval = 15f;
    /** 目标不可达后, 多久不再选择它 (tick, 60 tick = 1 秒). */
    public static float unreachableCooldown = 60f * 30f;
    /** 接近目标时保持的距离比例 (相对治疗武器射程). */
    public static float stopFraction = 0.65f;
    /** 目标持续满血多久后放弃维修 (tick). 治疗弹会瞬间奶满, 需要给"再次被打坏"留一点时间. */
    public static float fullHealthGrace = 60f * 3f;

    /** 当前正在维修的建筑. */
    protected @Nullable Building repairing;
    /** 不可达建筑: building.pos() -> 解禁时间 (Time.time, tick). */
    protected final IntFloatMap unreachable = new IntFloatMap();
    /** ControlPathfinder 复用的目标点, 避免每帧分配. */
    protected final Vec2 pathDestination = new Vec2();
    /** 上一次拿到的路点; 路径正在计算时沿它继续走, 避免走走停停. */
    protected final Vec2 lastPathDest = new Vec2();
    protected boolean hasPathDest;
    /** 当前实际要去的点(实心建筑会改成它旁边的空位). */
    protected final Vec2 travelDest = new Vec2();
    /** 自己的搜索计时, 不复用 AIController.timer, 否则会把原版索敌的 timer 重置掉. */
    protected float searchTimer;
    /** 目标已经满血的时间. */
    protected float fullTime;

    @Override
    public void init(){
        //刚切换到维修指令时立刻找一次目标, 否则前 15 tick 处于"无目标"状态会先落地再重新升空
        searchTimer = retargetInterval;
    }

    @Override
    public void updateTargeting(){
        if((searchTimer += Time.delta) >= retargetInterval){
            searchTimer = 0f;

            //当前目标还受损就继续修它, 避免在多个受损建筑之间来回切换导致抖动
            boolean currentDamaged = repairing != null && repairing.isValid() && repairing.healthf() < 1f;

            if(!currentDamaged){
                Building found = findDamagedBuilding();
                if(found != null){
                    if(found != repairing){
                        repairing = found;
                        hasPathDest = false;
                    }
                    fullTime = 0f;
                }
            }
        }

        //满血宽限: 治疗弹把目标瞬间奶满时先不要丢目标, 否则目标会在"有/无"之间反复跳
        if(repairing != null){
            if(!repairing.isValid()){
                repairing = null;
                fullTime = 0f;
                hasPathDest = false;
            }else if(repairing.healthf() >= 1f){
                fullTime += Time.delta;
                if(fullTime >= fullHealthGrace){
                    repairing = null;
                    fullTime = 0f;
                    hasPathDest = false;
                }
            }else{
                fullTime = 0f;
            }
        }

        if(repairing == null){
            //没有可修建筑时退回普通索敌, 维修单位也能自卫
            super.updateTargeting();
        }else{
            target = repairing;
        }
    }

    @Override
    public void updateMovement(){
        if(repairing != null && repairing.isValid()){
            repair(repairing);
            return;
        }

        if(unit.type.canBoost){
            //没有维修目标时不要强行落地: 玩家开着助推就保持当前状态,
            //否则"切到维修 -> 落地 -> 找到目标 -> 再升空"会明显闪一下
            unit.updateBoosting(hasStance(UnitStance.boost));
        }

        if(target == null){
            unit.controlWeapons(false);
        }else{
            faceTarget();
        }
    }

    /** 维修一栋建筑: 在射程内就瞄准开火, 否则走过去. */
    protected void repair(Building build){
        float range = healRange();
        //子弹从炮口出发, 打到建筑边缘就算命中, 所以判定距离要加上建筑半径
        float reach = range + build.block.size * tilesize / 2f;
        boolean inRange = unit.within(build, reach);

        //已经在射程内, 且不是"助推中无法开火"的状态: 停下瞄准
        if(inRange && (!unit.type.canBoost || !unit.isFlying())){
            if(unit.type.canBoost) unit.updateBoosting(false);

            //已经修满: 立刻停火. 治疗弹在满血友方建筑上会直接穿过, 继续开火只会打到后面的敌人,
            //看起来像"修好了还在打". 目标本身仍然保留(见 fullHealthGrace), 掉血后下一 tick 继续修.
            if(build.healthf() >= 1f){
                unit.controlWeapons(false);
                unit.lookAt(build);
                return;
            }

            aimHealWeapons(build);
            unit.lookAt(build);
            return;
        }

        //已经到射程内但还在空中: 继续贴近, 等它落到地面
        if(inRange){
            if(unit.type.canBoost) unit.updateBoosting(false);
            moveToTravel(build, 8f, 20f);
            faceMovement();
            return;
        }

        //坚守阵地: 够不到就原地待命, 不追出去
        if(hasStance(UnitStance.holdPosition)){
            if(unit.type.canBoost) unit.updateBoosting(false);
            unit.lookAt(build);
            return;
        }

        //赶路阶段: 有助推能力的单位只在玩家主动打开"助推"立场时升空, 进射程会自动落地
        if(unit.type.canBoost){
            unit.updateBoosting(hasStance(UnitStance.boost));
        }

        if(unit.isFlying()){
            moveToTravel(build, Math.max(range * stopFraction, 0f), 50f);
        }else{
            pathTo(build, range);
        }

        //机甲/悬浮单位是 omni 移动, moveTo 不会自动转身, 这里补上"朝移动方向"
        faceMovement();
    }

    /** 只让治疗武器瞄准并开火, 其余可控武器保持停火. */
    protected void aimHealWeapons(Building build){
        boolean any = false;

        for(WeaponMount mount : unit.mounts){
            Weapon weapon = mount.weapon;
            if(!weapon.controllable) continue;

            boolean heal = RepairCommandSupport.isRepairWeapon(weapon);

            mount.rotate = heal;
            mount.shoot = heal;

            if(heal){
                mount.aimX = build.x;
                mount.aimY = build.y;
                any = true;
            }
        }

        //维修时单位处于"开火"状态(影响迷雾中的可见性同步)
        unit.isShooting = any;
        unit.aimX = build.x;
        unit.aimY = build.y;
    }

    /** 地面/海军用 ControlPathfinder 走到目标附近. */
    protected void pathTo(Building build, float range){
        float keep = Math.max(range * stopFraction, 0f);
        updateTravelDest(build);

        if(controlPath == null || unit.type.pathCost == null){
            moveTo(travelDest, keep, 100f);
            return;
        }

        pathDestination.set(travelDest);
        var result = controlPath.getPathPosition(unit, pathDestination);

        if(result.unreachable){
            //记下来, 一段时间内不再对这个建筑寻路
            unreachable.put(build.pos(), Time.time + unreachableCooldown);
            repairing = null;
            target = null;
            hasPathDest = false;
            return;
        }

        if(result.move){
            lastPathDest.set(result.dest);
            hasPathDest = true;
        }

        //路径还在计算时不要停住, 否则每一批寻路请求之间都会顿一下
        if(hasPathDest && !unit.within(lastPathDest, 12f)){
            boolean finalPoint = Mathf.dst(lastPathDest.x, lastPathDest.y, travelDest.x, travelDest.y) < 8f;
            moveTo(lastPathDest, finalPoint ? keep : 0f, 100f, finalPoint, null);
        }else{
            moveTo(travelDest, keep, 100f);
        }
    }

    /** 直接朝目标移动(空军/已升空的单位). */
    protected void moveToTravel(Building build, float circleLength, float smooth){
        updateTravelDest(build);
        moveTo(travelDest, circleLength, smooth);
    }

    /** 计算实际要去的点: 实心建筑走到它旁边最近的空位, 否则就是建筑中心. */
    protected void updateTravelDest(Building build){
        travelDest.set(build.x, build.y);

        if(build.tile != null && build.tile.solid()){
            Tile edge = build.findClosestEdge(unit, Tile::solid);
            if(edge != null){
                travelDest.set(edge.worldx(), edge.worldy());
            }
        }
    }

    /** 最短的治疗武器射程; 没有可识别武器时退回单位射程. */
    protected float healRange(){
        float range = Float.MAX_VALUE;

        for(Weapon weapon : unit.type.weapons){
            if(RepairCommandSupport.isRepairWeapon(weapon)){
                range = Math.min(range, weapon.range());
            }
        }

        return range == Float.MAX_VALUE ? unit.type.range : range;
    }

    /** 找最近的受损友方建筑, 跳过建造中/不可达/已满血的. */
    protected @Nullable Building findDamagedBuilding(){
        float now = Time.time;
        Building best = null;
        float bestDst = Float.MAX_VALUE;

        for(Building build : indexer.getDamaged(unit.team)){
            if(build == null || !build.isValid() || build.healthf() >= 1f) continue;
            if(build instanceof ConstructBuild) continue;
            if(unreachable.get(build.pos()) > now) continue;

            float dst = build.dst2(unit);
            if(dst < bestDst){
                bestDst = dst;
                best = build;
            }
        }

        return best;
    }
}
