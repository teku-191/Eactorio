package momijiLib.ai;

import arc.math.Angles;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.math.geom.Vec2;
import arc.struct.IntFloatMap;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.core.World;
import mindustry.entities.Units;
import mindustry.entities.units.AIController;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.type.UnitType;

import static mindustry.Vars.*;

/**
 * 给毛毛虫/爬行类单位(Crawlc, 如原版 latum / renale)用的碾压 AI.
 *
 * <p>碾压伤害只在 {@code CrawlComp.update()} 里、单位 {@code moving()} 为真时结算,
 * 而且只伤害单位脚下的敌方建筑. 所以这个 AI 要让单位在目标建筑附近一直移动.</p>
 *
 * <p>移动方式照搬原版 {@code AIController.circleAttack()} 的"狗斗"逻辑(原版 flare / horizon
 * 的 {@code circleTarget} 攻击用的就是它):</p>
 * <ul>
 *     <li>平时把机头转向目标建筑, 沿当前朝向往前冲(非全向单位要靠转向才能改变移动方向);</li>
 *     <li>当目标已经贴近({@code dist < circleLength})并且位于机头侧后方超过 70° 时,
 *     不强行掉头, 而是保持当前速度方向直飞越过目标(overshoot), 飞出圈外再转头回来;</li>
 *     <li>近距离时按 {@code rotateSpeed} 限制速度, 让转弯半径不超过碾压覆盖范围,
 *     否则像毛毛虫这种转向慢的单位会绕着建筑外面转大圈, 根本压不到建筑;</li>
 *     <li>远距离用 {@link mindustry.ai.ControlPathfinder} 绕开无法爬过的地形.</li>
 * </ul>
 *
 * <p>可以用 {@link #install(UnitType...)} 给单位类型换上这个 AI; JSON 里用
 * {@code "controller": "CrawlOrbitAI"} 设置 AI 控制器(160.7 的 ContentParser 中
 * {@code "aiController"} 键有解析 bug, 不要用; 想连玩家队伍也强制用这个 AI 可写
 * {@code "defaultController": "CrawlOrbitAI"}), 见 LibLoad 的 ClassMap 注册.</p>
 *
 * @author teku191, deepseek-flash
 * @since 2026-12-29
 */
public class CrawlOrbitAI extends AIController{

    /** 搜索最近敌方建筑的半径(世界单位). 没找到时会退回敌方核心. */
    public static float searchRange = 640f;
    /** 没有目标时重新搜索的间隔(tick). */
    public static float retargetInterval = 20f;
    /** 目标不可达/反复卡住后排除多久(tick). */
    public static float unreachableCooldown = 60f * 30f;
    /** 期望的绕圈/转弯半径 = 碾压覆盖半径 * 该比例. */
    public static float orbitRadiusScale = 0.7f;
    /** 非全向单位狗斗时速度上限 = 绕圈半径 * 最大转向角速度 * 该比例(<1 让转弯半径小于覆盖半径). */
    public static float turnSpeedScale = 0.75f;
    /** 连续多慢算"卡住"(tick). */
    public static float stuckTime = 50f;

    /** 当前锁定的目标建筑. */
    protected @Nullable Building targetBuilding;
    /** 不可达建筑: building.pos() -> 解禁时间(Time.time, tick). */
    protected final IntFloatMap unreachable = new IntFloatMap();
    /** 绕过地形时发给寻路器的目标点, 复用避免每帧分配. */
    protected final Vec2 pathDestination = new Vec2();
    /** 上一次寻路结果的路点. */
    protected final Vec2 lastPathDest = new Vec2();
    /** 当前这一帧要交给 unit.movePref 的速度向量. */
    protected final Vec2 steer = new Vec2();

    protected float searchTimer;
    protected boolean hasPathDest;
    /** 已经低速卡住了多久(tick). */
    protected float stalledTime;
    /** 卡住后的宽限期, 等非全向单位把方向转过来. */
    protected float stuckGrace;
    protected int stuckFlips;
    /** 正常移动持续了多久, 用来重置连续卡住计数. */
    protected float movingTime;
    /** 卡住时临时强制走寻路的时间(tick). */
    protected float forcePath;

    @Override
    public void init(){
        // 每次分配/切换到这个 AI 时立刻搜索一次, 不要等首个 retargetInterval
        searchTimer = retargetInterval;
        targetBuilding = null;
        target = null;
        hasPathDest = false;
        stalledTime = 0f;
        stuckGrace = 0f;
        stuckFlips = 0;
        movingTime = 0f;
        forcePath = 0f;
    }

    @Override
    public void updateTargeting(){
        // 目标没了/换队了/变成别的队伍的, 立刻放弃
        if(targetBuilding != null && (!targetBuilding.isValid()
            || targetBuilding.team == unit.team
            || targetBuilding.team == Team.derelict)){
            clearTarget();
        }

        searchTimer += Time.delta;
        if(targetBuilding == null && searchTimer >= retargetInterval){
            searchTimer = 0f;
            targetBuilding = findTargetBuilding();
            target = targetBuilding;
            hasPathDest = false;
            stalledTime = 0f;
            stuckGrace = 0f;
            stuckFlips = 0;
            movingTime = 0f;
            forcePath = 0f;
        }
    }

    @Override
    public void updateMovement(){
        if(targetBuilding == null || !targetBuilding.isValid()) return;

        Building build = targetBuilding;

        // ---------- 卡住检测 ----------
        if(forcePath > 0f){
            forcePath -= Time.delta;
        }

        if(stuckGrace > 0f){
            stuckGrace -= Time.delta;
        }else if(unit.vel.len2() < 0.0009f){
            // 速度低于 0.03, 说明被墙/地形/其他单位挡住了, 或者转向没跟上
            stalledTime += Time.delta;
            movingTime = 0f;

            if(stalledTime >= stuckTime){
                stalledTime = 0f;
                stuckFlips++;
                if(stuckFlips >= 3){
                    // 试了几次都不行: 拉黑这个目标, 换下一个
                    markUnreachable(build);
                    clearTarget();
                    return;
                }
                // 卡住了: 先试着用寻路绕一段, 别一直顶着同一个方向
                forcePath = Math.max(forcePath, 90f);
                hasPathDest = false;
                // 非全向单位掉头需要时间, 这段时间别再判它卡住
                stuckGrace = 180f / Math.max(unit.type.rotateSpeed, 0.1f) + 30f;
            }
        }else{
            stalledTime = 0f;
            movingTime += Time.delta;
            if(movingTime >= 120f) stuckFlips = 0;
        }

        // ---------- 移动 ----------
        float orbitR = orbitRadius();
        boolean clear = canReachDirect(build);

        if(forcePath <= 0f && clear){
            hasPathDest = false;

            if(unit.within(build, dogfightRange(build, orbitR))){
                // 进入狗斗: 和原版 flare/horizon 一样绕目标兜圈/掠过
                circleAttackBuilding(build, circleLength(build, orbitR));
            }else{
                // 还远: 全速直线靠近, 等进圈再转入狗斗
                moveToward(build.x, build.y);
            }
        }else{
            // 被地形挡住, 或卡住后尝试绕路
            approach(build, orbitR);
        }
    }

    /** 放弃当前目标. 会标记下次 updateTargeting 立刻重新搜索. */
    protected void clearTarget(){
        targetBuilding = null;
        target = null;
        hasPathDest = false;
        stalledTime = 0f;
        stuckGrace = 0f;
        stuckFlips = 0;
        movingTime = 0f;
        forcePath = 0f;
        searchTimer = retargetInterval;
    }

    /** 找最近的敌方建筑; 找不到就退回敌方核心(不管多远, 靠寻路过去). */
    protected @Nullable Building findTargetBuilding(){
        if(unit.team == Team.derelict) return null;

        Building found = Units.findEnemyTile(unit.team, unit.x, unit.y, searchRange, b ->
            b.isValid() && b.team != unit.team && b.team != Team.derelict
                && b.block.targetable && !isUnreachable(b));

        if(found != null) return found;

        Building core = unit.closestEnemyCore();
        if(core != null && core.isValid() && core.team != unit.team
            && core.block.targetable && !isUnreachable(core)){
            return core;
        }

        return null;
    }

    protected boolean isUnreachable(Building build){
        return unreachable.get(build.pos()) > Time.time;
    }

    protected void markUnreachable(Building build){
        unreachable.put(build.pos(), Time.time + unreachableCooldown);
    }

    /**
     * 期望的绕圈/转弯半径.
     *
     * <p>和 CrawlComp 保持一致: 它用
     * {@code radius = (int) max(0, hitSize / tilesize * 2)} 作为循环上限,
     * 检查 {@code cx*cx + cy*cy <= radius} 的格子. 这里用
     * {@code sqrt(radius) * tilesize} 估算覆盖半径, 再乘一个比例作为期望半径,
     * 这样单位的碾压覆盖圈始终压得住目标建筑.</p>
     */
    protected float orbitRadius(){
        int crushTiles = (int)Math.max(0f, unit.hitSize / tilesize * 2f);

        if(crushTiles <= 0){
            // 极小单位只会伤到自己脚下的那一格: 贴着目标中心转才能踩到它
            return tilesize * 0.25f;
        }

        float reach = Mathf.sqrt(crushTiles) * tilesize;
        return Math.max(tilesize * 0.5f, reach * orbitRadiusScale);
    }

    /** 和原版 circleAttack 里用的 circleLength 对应, 按目标大小/单位转弯半径取值. */
    protected float circleLength(Building build, float orbitR){
        return Math.max(build.hitSize() / 2f + tilesize, orbitR * 2f * turnSpeedScale);
    }

    /** 进入狗斗的距离: 太远时还按全速接近, 近到一定范围再减速绕目标. */
    protected float dogfightRange(Building build, float orbitR){
        return Math.max(circleLength(build, orbitR) * 2f, build.hitSize() / 2f + orbitR * 2f);
    }

    /**
     * 狗斗核心: 复刻原版 {@code AIController.circleAttack(circleLength)} 的转向规则.
     *
     * <p>原版内容: 目标方向与机头夹角大于 70° 且距离小于 circleLength 时保持当前速度方向,
     * 否则(非全向单位)让机头持续朝目标方向转. 对 non-omni 单位来说,
     * {@code movePref(vec)} 走的是 {@code rotateMove}: 速度沿当前 rotation,
     * rotation 以 rotateSpeed 转向 vec 方向 —— 这正是 flare/horizon 的狗斗轨迹.</p>
     *
     * <p>和原版唯一区别: 速度按绕圈半径做了限制, 保证转弯半径不超过碾压覆盖范围;
     * 另外在正踩目标中心时沿当前速度方向继续走, 避免原版零向量导致 unit.movePref(0) 停下.</p>
     */
    protected void circleAttackBuilding(Building build, float circleLength){
        float dx = build.x - unit.x;
        float dy = build.y - unit.y;
        float dist = Mathf.sqrt(dx * dx + dy * dy);

        float speed = dogfightSpeed(orbitRadius());

        // 正好踩在建筑中心: 沿当前速度(没有就沿朝向)继续前进, 下一帧就有方向了
        if(dist < 0.001f){
            if(unit.vel.len2() > 0.0001f){
                steer.set(unit.vel);
            }else{
                steer.set(Angles.trnsx(unit.rotation, 1f), Angles.trnsy(unit.rotation, 1f));
            }
            steer.nor().scl(speed);
            unit.movePref(steer);
            return;
        }

        steer.set(dx, dy);

        float ang = Angles.angle(dx, dy);
        float diff = Angles.angleDist(ang, unit.rotation);

        if(diff > 70f && dist < circleLength){
            // 目标已经贴在机头侧后方: 不强行掉头, 沿当前速度直线飞出去(overshoot),
            // 等飞出 circleLength 再回头 —— 与 circleAttack 完全一致的狗斗规则
            if(unit.vel.len2() > 0.0001f){
                steer.set(unit.vel);
            }else{
                steer.set(Angles.trnsx(unit.rotation, 1f), Angles.trnsy(unit.rotation, 1f));
            }
        }else if(unit.type.omniMovement){
            // 全向单位(非毛毛虫默认): 和原版一样把当前速度方向和目标方向平滑混合
            float velAngle = unit.vel.len2() > 0.0001f ? unit.vel.angle() : unit.rotation;
            float newAngle = Angles.moveToward(velAngle, ang, 6f);
            steer.set(Angles.trnsx(newAngle, 1f), Angles.trnsy(newAngle, 1f));
        }

        // 非全向单位保持 steer = 指向目标的方向; movePref -> rotateMove 会边前进边转向目标

        if(steer.len2() < 0.0001f){
            steer.set(Angles.trnsx(unit.rotation, 1f), Angles.trnsy(unit.rotation, 1f));
        }
        steer.nor().scl(speed);
        unit.movePref(steer);

        if(unit.type.omniMovement && speed > 0.01f){
            unit.lookAt(steer.angle());
        }
    }

    /** 狗斗时允许的速度: 非全向单位按转向速度限制, 保证转弯半径 <= orbitR * turnSpeedScale. */
    protected float dogfightSpeed(float orbitR){
        float speed = unit.speed();

        if(!unit.type.omniMovement){
            // rotateMove 每帧最多转 rotateSpeed * delta * speedMultiplier 度
            float turnRad = unit.type.rotateSpeed * Mathf.degRad * Time.delta * Math.max(0.05f, unit.speedMultiplier());
            speed = Math.min(speed, orbitR * turnRad * turnSpeedScale);
        }

        if(speed < 0.05f){
            speed = Math.min(unit.speed(), 0.05f);
        }
        return speed;
    }

    /** 到目标建筑的直线方向没有不可爬地形. */
    protected boolean canReachDirect(Building build){
        return !World.raycast(unit.tileX(), unit.tileY(), build.tileX(), build.tileY(), (x, y) -> {
            for(Point2 p : Geometry.d4c){
                if(!unit.canPass(x + p.x, y + p.y)) return true;
            }
            return false;
        });
    }

    /** 远距离接近: 用 ControlPathfinder 走到能直线接近目标为止. */
    protected void approach(Building build, float orbitR){
        pathDestination.set(build.x, build.y);
        var result = controlPath.getPathPosition(unit, pathDestination);

        if(result.unreachable){
            markUnreachable(build);
            clearTarget();
            return;
        }

        if(result.move){
            lastPathDest.set(result.dest);
            hasPathDest = true;
        }

        if(hasPathDest && !unit.within(lastPathDest, 10f)){
            moveToward(lastPathDest.x, lastPathDest.y);
        }else{
            // 路径还没算好/刚走到路点: 直接朝目标靠近, 不要停住 (停住就没有碾压伤害)
            moveToward(build.x, build.y);
        }
    }

    /** 朝指定点移动: 全向单位直接设速度, 非全向单位交给 rotateMove 自然转向. */
    protected void moveToward(float tx, float ty){
        float dx = tx - unit.x, dy = ty - unit.y;
        float len = Mathf.sqrt(dx * dx + dy * dy);
        if(len < 0.001f) return;

        steer.set(dx / len, dy / len).scl(unit.speed());
        unit.movePref(steer);

        if(unit.type.omniMovement){
            unit.lookAt(steer.angle());
        }
    }

    /** 给单位类型换上这个 AI. 一般用于原版 latum / renale, 或自定义 Crawlc 单位. */
    public static void install(UnitType... types){
        for(UnitType type : types){
            if(type == null) continue;
            type.aiController = CrawlOrbitAI::new;
            Log.info("[crawl-ai] '@' 已换用 CrawlOrbitAI.", type.name);
        }
    }
}
