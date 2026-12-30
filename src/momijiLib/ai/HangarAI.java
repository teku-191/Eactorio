/* 作者: teku191, deepseek-flash */
package momijiLib.ai;

import arc.math.Mathf;
import arc.math.geom.Position;
import arc.math.geom.Vec2;
import arc.util.Nullable;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.ai.types.CommandAI;
import mindustry.entities.Units;
import mindustry.entities.units.AIController;
import mindustry.entities.units.BuildPlan;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Call;
import mindustry.gen.Groups;
import mindustry.gen.Healthc;
import mindustry.gen.Teamc;
import mindustry.gen.Unit;
import momijiLib.entities.abilities.HangarAbility;
import momijiLib.entities.abilities.HangarMode;
import momijiLib.io.HangarSaveManager;

import java.lang.reflect.Field;

/**
 * 舰载机控制器. 所有模式都由父单位的 {@link HangarAbility} 决定.
 *
 * <p>这个控制器只在服务端更新 (UnitComp 的 controller 更新本身就有 net.client 判断),
 * 客户端只负责同步后的移动/开火表现.</p>
 */
public class HangarAI extends AIController{

    /** 父单位; 释放时由机库写入, 读档后靠 parentId 恢复. */
    public @Nullable Unit parent;
    public int parentId = -1;

    /** 当前绑定的机库; 父单位可能挂多个机库. */
    public @Nullable HangarAbility hangar;

    /** 进/出库时用于绕过寻路/推挤的辅助计时. */
    public float collisionIgnoreTimer;

    /** ControlPathfinder 每次调用复用一个 Vec, 避免每 tick 分配. */
    private final Vec2 pathDestination = new Vec2();

    /** 当前是否因低血量正在返航维修. */
    protected boolean returningForRepair;

    /** AIController.target 是 protected; 用来读取母体 AI 当前锁定的目标. */
    private static @Nullable Field aiTargetField;

    static{
        try{
            aiTargetField = AIController.class.getDeclaredField("target");
            aiTargetField.setAccessible(true);
        }catch(Throwable ignored){
            aiTargetField = null;
        }
    }

    @Override
    public boolean keepState(){
        return true;
    }

    @Override
    public void afterRead(Unit unit){
        if(parentId != -1){
            parent = Groups.unit.getByID(parentId);
        }
    }

    @Override
    public void unit(Unit unit){
        super.unit(unit);

        // 玩家退出 Ctrl+右键操控时, UnitType.createController 会创建新的 HangarAI;
        // 这里按舰载机反查它绑定的机库, 恢复父单位/机库引用.
        if(unit != null && parent == null){
            HangarAbility found = HangarAbility.findForAircraft(unit);
            if(found != null && found.owner != null){
                hangar = found;
                parent = found.owner;
                parentId = parent.id;
            }
        }
    }

    @Override
    public void updateUnit(){
        resolveParent();

        // 读档恢复槽位期间暂停 AI; 避免在 parent/hangar 恢复前被 despawn.
        if(HangarSaveManager.pendingLoad()){
            return;
        }

        if(parent == null || !parent.isValid() || parent.team != unit.team){
            despawn();
            return;
        }

        if(hangar == null || !hangar.hasAircraft(unit)){
            hangar = HangarAbility.forAircraft(parent, unit);
        }
        if(hangar == null){
            despawn();
            return;
        }

        if(collisionIgnoreTimer > 0f){
            collisionIgnoreTimer -= Time.delta;
        }

        parentId = parent.id;
        super.updateUnit();
    }

    @Override
    public void updateTargeting(){
        if(hangar != null && hangar.currentMode() == HangarMode.attack){
            super.updateTargeting();
        }else{
            target = null;
            stopShooting();
        }
    }

    /**
     * 舰载机的索敌不经过 {@link Units#closestTarget} 的战争迷雾过滤.
     * 服务端 AI 在没有玩家视野的地图上也应该能正常工作.
     */
    @Override
    public Teamc findTarget(float x, float y, float range, boolean air, boolean ground){
        // 母体锁定的目标优先; 有武器的攻击模式舰载机直接追击/攻击.
        Teamc carrierTarget = carrierTarget();
        if(validCarrierTarget(carrierTarget, air, ground) && withinRange(carrierTarget, x, y, range)){
            return carrierTarget;
        }

        Unit[] bestUnit = {null};
        float[] bestDst = {range * range};

        Units.nearbyEnemies(unit.team, x, y, range, u -> {
            if(u.dead() || u.team == Team.derelict || !u.targetable(unit.team) || !u.checkTarget(air, ground)) return;
            if(hangar != null && parent != null && hangar.maxAttackRadius > 0f
                && Mathf.dst(u.x, u.y, parent.x, parent.y) > hangar.maxAttackRadius) return;

            float dst = u.dst2(x, y);
            if(dst < bestDst[0]){
                bestDst[0] = dst;
                bestUnit[0] = u;
            }
        });

        if(bestUnit[0] != null) return bestUnit[0];
        if(!ground) return null;

        Building[] bestBuilding = {null};
        float[] bestBuildDst = {range * range};

        Units.nearbyBuildings(x, y, range, b -> {
            if(b.team == unit.team || b.team == Team.derelict || !b.block.targetable) return;
            if(!unit.type.targetUnderBlocks && b.block.underBullets) return;
            if(hangar != null && parent != null && hangar.maxAttackRadius > 0f
                && Mathf.dst(b.x, b.y, parent.x, parent.y) > hangar.maxAttackRadius) return;

            float dst = b.dst2(x, y);
            if(dst < bestBuildDst[0]){
                bestBuildDst[0] = dst;
                bestBuilding[0] = b;
            }
        });

        return bestBuilding[0];
    }

    /**
     * 主目标搜索范围扩大到最大攻击半径, 这样舰载机会主动去追母舰半径内的敌人,
     * 而不是等敌人进入自身武器射程才反应.
     */
    @Override
    public Teamc findMainTarget(float x, float y, float range, boolean air, boolean ground){
        // 母体目标即使在自身射程外, 只要在最大攻击半径内也先追击.
        Teamc carrierTarget = carrierTarget();
        if(validCarrierTarget(carrierTarget, air, ground)){
            return carrierTarget;
        }

        float search = hangar != null && hangar.maxAttackRadius > 0f
            ? Math.max(range, hangar.maxAttackRadius)
            : range;
        return findTarget(x, y, search, air, ground);
    }

    /**
     * 读取母体当前锁定的目标.
     * CommandAI 用 public attackTarget; 其它 AI 用反射读 protected target.
     */
    private @Nullable Teamc carrierTarget(){
        if(parent == null || hangar == null || !unit.type.hasWeapons() || hangar.currentMode() != HangarMode.attack){
            return null;
        }

        if(parent.controller() instanceof CommandAI command && command.attackTarget != null){
            return command.attackTarget;
        }

        if(parent.controller() instanceof AIController ai && aiTargetField != null){
            try{
                Object value = aiTargetField.get(ai);
                if(value instanceof Teamc teamc) return teamc;
            }catch(Throwable ignored){
            }
        }

        return null;
    }

    private boolean validCarrierTarget(@Nullable Teamc target, boolean air, boolean ground){
        if(target == null || hangar == null || parent == null) return false;
        if(target instanceof Healthc health && !health.isValid()) return false;

        if(target instanceof Unit u){
            if(u.dead() || u.team == unit.team || u.team == Team.derelict
                || !u.targetable(unit.team) || !u.checkTarget(air, ground)){
                return false;
            }
        }else if(target instanceof Building b){
            if(b.team == unit.team || b.team == Team.derelict || !ground || !b.block.targetable) return false;
            if(!unit.type.targetUnderBlocks && b.block.underBullets) return false;
        }else{
            return false;
        }

        if(hangar.maxAttackRadius > 0f){
            Position pos = (Position)target;
            if(Mathf.dst(pos.getX(), pos.getY(), parent.x, parent.y) > hangar.maxAttackRadius){
                return false;
            }
        }

        return true;
    }

    private boolean withinRange(@Nullable Teamc target, float x, float y, float range){
        if(target == null) return false;

        float extra = target instanceof Unit u ? u.hitSize / 2f
            : target instanceof Building b ? b.block.size * Vars.tilesize / 2f
            : 0f;
        Position pos = (Position)target;
        return Mathf.dst(pos.getX(), pos.getY(), x, y) <= range + extra;
    }

    private boolean isDerelict(@Nullable Teamc target){
        return target instanceof Unit u ? u.team == Team.derelict
            : target instanceof Building b && b.team == Team.derelict;
    }

    @Override
    public boolean invalid(Teamc target){
        return super.invalid(target) || outOfLeash(target) || isDerelict(target);
    }

    @Override
    public boolean checkTarget(Teamc target, float x, float y, float range){
        return super.checkTarget(target, x, y, range) || outOfLeash(target) || isDerelict(target);
    }

    /** 目标是否已经超出以母舰为中心的最大攻击半径. */
    private boolean outOfLeash(Teamc target){
        if(hangar == null || parent == null || hangar.maxAttackRadius <= 0f) return false;
        if(target instanceof Position){
            Position position = (Position)target;
            return Mathf.dst(position.getX(), position.getY(), parent.x, parent.y) > hangar.maxAttackRadius;
        }
        return false;
    }

    @Override
    public void updateMovement(){
        if(parent == null || hangar == null) return;

        // 低血量返航维修是最高优先级, 优先于攻击/跟随/辅助.
        updateRepairReturn();
        if(returningForRepair){
            dock();
            return;
        }

        // 离开助推辅助模式后自动落地; boostAssist 由 assist(true) 自己抬高.
        if(unit.type.canBoost && hangar.currentMode() != HangarMode.boostAssist){
            unit.updateBoosting(false);
        }

        switch(hangar.currentMode()){
            case idle -> dock();
            case attack -> attack();
            case follow -> follow(hangar.followDistance);
            case assist -> assist(false);
            case boostAssist -> assist(true);
            default -> dock();
        }
    }

    @Override
    public boolean shouldFire(){
        return hangar != null && hangar.currentMode() == HangarMode.attack;
    }

    @Override
    public boolean shouldShoot(){
        return hangar != null && hangar.currentMode() == HangarMode.attack;
    }

    // ==================== 行为 ====================

    /** 低血量返航维修; 开关关闭或维修功能关闭时立即解除. */
    protected void updateRepairReturn(){
        if(hangar == null) return;

        if(!hangar.repairReturn || !hangar.autoRepair){
            returningForRepair = false;
            return;
        }

        float low = Mathf.clamp(hangar.repairReturnHealth, 0f, 1f);
        float high = Mathf.clamp(hangar.repairLaunchHealth, low, 1f);
        float health = unit.healthf();

        if(health < low){
            returningForRepair = true;
        }else if(returningForRepair && health >= high){
            returningForRepair = false;
        }
    }

    /** 回库: 近距离直接归位, 保证不会被碰撞卡在机库外. */
    protected void dock(){
        float x = hangar.hangarX(parent), y = hangar.hangarY(parent);
        float dst = Mathf.dst(unit.x, unit.y, x, y);

        if(dst <= hangar.dockRange){
            unit.vel.setZero();
            unit.set(x, y);
            hangar.dock(this);
            return;
        }

        if(collisionIgnoreTimer > 0f || dst <= hangar.dockRange * 3f){
            if(collisionIgnoreTimer <= 0f){
                collisionIgnoreTimer = hangar.collisionIgnoreTime;
            }

            // 直接位移而不是依赖加速度: 每 tick 把速度清零再加速会让单位几乎不动.
            unit.vel.setZero();
            Tmp.v1.set(x - unit.x, y - unit.y);
            float step = Math.min(Tmp.v1.len(), unit.speed() * 1.5f);
            if(step > 0.001f){
                unit.move(Tmp.v1.setLength(step));
            }

            if(dst <= hangar.dockRange * 1.5f){
                unit.set(x, y);
                hangar.dock(this);
            }
        }else{
            moveToPath(Tmp.v1.set(x, y), 4f, 100f, false);
        }
    }

    /** 攻击: 有目标追目标; 没有目标在机库附近待命 (不自动回闲置). */
    protected void attack(){
        // 最大攻击半径: 超出后先回收到母舰附近, 不继续追.
        if(hangar.maxAttackRadius > 0f && Mathf.dst(unit.x, unit.y, parent.x, parent.y) > hangar.maxAttackRadius){
            moveToPath(parent, hangar.maxAttackRadius * 0.75f, 50f, true);
            if(target != null){
                unit.lookAt(target);
            }else{
                unit.lookAt(parent.rotation);
            }
            return;
        }

        if(target != null && !invalid(target)){
            if(unit.type.circleTarget){
                circleAttack(unit.type.circleTargetRadius);
            }else{
                // 躲避距离必须落在武器射程内, 否则后撤会打不到人.
                float dodge = Mathf.clamp(hangar.attackDodgeDistance, 0f, Math.max(0f, unit.type.range));
                boolean keepDistance = dodge > 0.001f;

                moveToPath(target, keepDistance ? dodge : 0f, 50f, keepDistance);
                unit.lookAt(target);
            }
        }else{
            // 没有目标: 不要留在最大攻击半径边缘; 先回 0.75R, 再回机库附近.
            if(hangar.maxAttackRadius > 0f && Mathf.dst(unit.x, unit.y, parent.x, parent.y) > hangar.maxAttackRadius * 0.75f){
                moveToPath(parent, hangar.maxAttackRadius * 0.75f, 50f, true);
            }else{
                moveToPath(Tmp.v1.set(hangar.hangarX(parent), hangar.hangarY(parent)), 50f, 50f, false);
            }
            unit.lookAt(parent.rotation);
        }
    }

    /** 跟随: 只保持距离. */
    protected void follow(float distance){
        moveToPath(parent, distance, 50f, unit.isFlying());
        unit.lookAt(parent);
    }

    /** 辅助: 复制父单位当前的建造计划, 靠近并贡献建造速度. */
    protected void assist(boolean boost){
        // 助推不依赖"正在建造"; 选中助推辅助就应该保持升空.
        if(unit.type.canBoost){
            unit.updateBoosting(boost);
        }

        if(!unit.canBuild()){
            follow(hangar.followDistance);
            return;
        }

        BuildPlan plan = parent.buildPlan();
        if(plan != null && plan.tile() != null){
            unit.plans.clear();
            unit.plans.addFirst(plan);
            unit.updateBuilding = true;

            float range = Math.min(Math.max(unit.type.buildRange * 0.8f, 40f), 90f);
            moveToPath(plan.tile(), range, 30f, false);
            unit.lookAt(plan.tile());
        }else{
            unit.plans.clear();
            unit.updateBuilding = false;
            follow(hangar.followDistance);
        }
    }

    // ==================== 辅助 ====================

    /**
     * 空军直接 moveTo; 非空军走原版 ControlPathfinder.
     * 这样地面/悬浮/海军舰载机不会无视墙体直线穿过去.
     */
    protected void moveToPath(Position target, float circleLength, float smooth, boolean keepDistance){
        if(target == null) return;

        if(!unit.type.flying && Vars.controlPath != null && unit.type.pathCost != null){
            pathDestination.set(target.getX(), target.getY());
            var result = Vars.controlPath.getPathPosition(unit, pathDestination);

            if(result.move){
                // 中间路点不要提前按 keepDistance 停下, 否则会卡在半路.
                boolean finalPoint = Mathf.dst(result.dest.x, result.dest.y, target.getX(), target.getY()) < 8f;
                moveTo(result.dest, finalPoint ? circleLength : 0f, smooth, finalPoint && keepDistance, null);
                return;
            }

            // 路径还在计算: 这一 tick 先不动, 避免退化成直线寻路.
            if(!result.unreachable){
                return;
            }
        }

        moveTo(target, circleLength, smooth, keepDistance, null);
    }

    protected void resolveParent(){
        if(parent == null && parentId != -1){
            parent = Groups.unit.getByID(parentId);
        }
    }

    protected void despawn(){
        if(Vars.net.client() || unit == null || !unit.isValid()) return;
        Call.unitDespawn(unit);
    }

    @Override
    public void removed(Unit unit){
        parent = null;
        hangar = null;
    }
}
