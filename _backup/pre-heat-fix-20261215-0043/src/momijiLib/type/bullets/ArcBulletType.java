package momijiLib.type.bullets;

import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.math.Angles;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Rect;
import arc.math.geom.Vec2;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.content.Fx;
import mindustry.core.World;
import mindustry.entities.Effect;
import mindustry.entities.Sized;
import mindustry.entities.Units;
import mindustry.entities.bullet.BulletType;
import mindustry.gen.Building;
import mindustry.gen.Bullet;
import mindustry.gen.Healthc;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.world.blocks.ConstructBlock;

import static mindustry.Vars.*;

/**
 * 混合版瞬发电弧子弹:
 *
 * <ul>
 *     <li><b>命中方式 / 伤害分布 / 阻挡 / 多目标</b>: 用我们自己的 —
 *     终点由 {@code aimX/aimY} 决定, 终点吃 {@link #damage}, 折线节点吃 {@link #arcDamage},
 *     逐段检测绝缘/吸光建筑, {@code chains} 可以打不同目标;</li>
 *     <li><b>射程</b>: 用 New Horizon {@code PosLightningType} 的语义 —
 *     {@code scaleLife = true}, {@link #maxRange} 作为归一化基准,
 *     实际弧长 {@code length = b.lifetime * maxRange / lifetime},
 *     不再用 {@code Ranged.range()} 硬截断;</li>
 *     <li><b>生命周期</b>: 用我们自己的 — 子弹存活 {@link #visualLifetime} 并在 {@code draw} 里画;</li>
 *     <li><b>视觉效果</b>: 用 New Horizon {@code PosLightning} 的风格 —
 *     颜色向白色过渡、线宽随寿命收缩、节点圆点、{@code Layer.effect - 0.001} 层, 以及可选的电火花。</li>
 *     <li><b>一致化</b>: 每条折线的顶点同时就是伤害点、特效点和可见连接点;
 *     {@link #boltNum} 条折线都是真实伤害折线, 因此它不再是纯视觉效果, 而是伤害倍率。</li>
 *     <li><b>友方治疗</b>: 每个连接点在 {@link #arcDamageRadius} 内治疗 {@code b.team} 的受损建筑;
 *     只有 {@code collidesTeam == true} 且 {@link #heals()} 为真时才生效,
 *     治疗量按原版语义 {@code healPercent / 100 * maxHealth + healAmount}。</li>
 * </ul>
 *
 * <p><b>形状控制:</b> {@link #segmentLength} 是基础段长, {@link #arcJitter} 是基础抖动;
 * 每条折线还会乘一个 {@link #boltLengthScaleMin}..{@link #boltLengthScaleMax} 的随机段长倍率,
 * 并额外加上 {@link #boltRangeRand} 的抖动。因为只有一套几何, 这些字段同时决定伤害点密度和可见折线形状。</p>
 *
 * <p><b>射程细节:</b> {@code maxRange} 默认 200。炮台/单位武器通过 {@code scaleLife}
 * 把 {@code b.lifetime} 缩放成距离, 因此炮台实际长度会被炮台射程限制,
 * 而不是被 {@code maxRange} 直接截断; 额外目标则以 {@code max(maxRange, 实际弧长)} 为上限筛选。</p>
 *
 * <p><b>注意:</b> {@code speed = 0}, 所以不要对这个类型调用 {@code ItemTurret.limitRange()}
 * (会除以 0 得到无限 lifetime; 视觉时长会被 {@link #visualLifetime} 拉回, 但射程语义会乱)。</p>
 *
 * <p>JSON 用法示例:</p>
 * <pre>{@code
 * "ammoTypes": {
 *   "surge-alloy": {
 *     "type": "ArcBulletType",
 *     "maxRange": 200,
 *     "damage": 30,
 *     "arcDamage": 9,
 *     "arcDamageRadius": 9,
 *     "segmentLength": 14,
 *     "arcJitter": 7,
 *     "chains": 3,
 *     "targetSearchRadius": 72,
 *     "boltNum": 2,
 *     "boltRangeRand": 5,
 *     "collidesTeam": true,
 *     "healPercent": 2,
 *     "color": "f3e979",
 *     "hitEffect": "hitLancer",
 *     "arcHitEffect": "hitLancer"
 *   }
 * }
 * }</pre>
 *
 * @since 2026-11-18
 * @author Momiji142857 (with DeepSeek)
 */
public class ArcBulletType extends BulletType{

    /** 每条折线链的段长 (世界单位)。越小, 折线点伤害越密。 */
    public float segmentLength = 16f;
    /** 折线横向抖动幅度 (世界单位); 0 表示严格沿直线。 */
    public float arcJitter = 6f;

    /** 折线链数量; 1 表示只有一条。 */
    public int chains = 1;
    /** 是否让第 1 条之后的链去选择瞄准点附近的不同目标。 */
    public boolean distributeTargets = true;
    /** 搜索"附近其他目标"的半径 (世界单位)。 */
    public float targetSearchRadius = 64f;
    /** 是否把已经被第 0 条链覆盖到的目标从额外目标里剔除, 避免同一目标被重复打。 */
    public boolean avoidPrimaryTarget = true;
    /** 额外目标是否包含建筑。 */
    public boolean targetBuildings = true;

    /** 折线点伤害: 每个中间连接点结算一次。 */
    public float arcDamage = 8f;
    /** 折线点伤害半径 (世界单位); 0 表示只在点上结算。 */
    public float arcDamageRadius = 8f;
    /** 是否对建筑结算连接点/终点伤害。 */
    public boolean damageBuildings = true;
    /** 是否被绝缘/吸光建筑阻挡。 */
    public boolean blockable = true;
    /** 折线被阻挡时, 阻挡它的建筑是否吃一次伤害 (使用 {@link #damage})。 */
    public boolean damageBlockers = false;

    /** 折线在屏幕上停留的 tick 数 (会覆盖 Bullet 的 lifetime)。 */
    public float visualLifetime = 12f;

    /** 主折线宽度; 会随 Bullet 寿命收缩。 */
    public float width = 2.5f;
    /** 主折线颜色; alpha 来自十六进制色码, 例如 "f3e97980" 是半透明。 */
    public Color color = Pal.surge.cpy();

    /** 每条伤害链生成几条真实折线。每条折线都会独立结算伤害, 因此它同时是伤害倍率。 */
    public int boltNum = 2;
    /** 每条折线额外的横向抖动幅度 (在 {@link #arcJitter} 基础上再加)。 */
    public float boltRangeRand = 5f;
    /** 每条折线的段长倍率下限; 实际间距 = {@link #segmentLength} * 随机(min, max)。 */
    public float boltLengthScaleMin = 1f;
    /** 每条折线的段长倍率上限。 */
    public float boltLengthScaleMax = 7f;

    /** 折线节点上的电火花特效; 节点同时是伤害点。设为 Fx.none 可关闭。 */
    public Effect boltSparkEffect = new Effect(20f, e -> {
        Draw.color(Color.white, e.color, e.fin() + 0.25f);
        Lines.stroke(0.65f + e.fout());
        Fill.circle(e.x, e.y, 2.5f * e.fout());
    });
    /** 每个折线节点触发 {@link #boltSparkEffect} 的概率。 */
    public float boltSparkChance = 0.0855f;

    /** 折线中间点专用命中特效 (终点仍用继承的 {@link #hitEffect})。 */
    public Effect arcHitEffect = Fx.hitLancer;
    /** 折线中间点专用特效颜色。 */
    public Color arcHitColor = Pal.surge.cpy();
    /** 每个中间点播放 {@link #arcHitEffect} 的概率。 */
    public float arcEffectChance = 0.35f;
    /** 为 true 时, 中间点只有真的打中单位/建筑才播放特效。 */
    public boolean arcEffectOnHitOnly = true;

    /** 终点 {@link #hitEffect} 的播放概率。 */
    public float hitEffectChance = 1f;
    /** 为 true 时, 终点只有真的打中单位/建筑才播放 {@link #hitEffect}。 */
    public boolean hitEffectOnHitOnly = true;
    /** 终点特效旋转 (对应 New Horizon 的 hitEffectRotation)。 */
    public float hitEffectRotation = 12f;

    private static final Rect blockRect = new Rect();

    public ArcBulletType(){
        //speed=0 让炮台/武器不预判; 实际弧长由 scaleLife + maxRange 决定
        speed = 0f;
        lifetime = 100f;
        scaleLife = true;
        maxRange = 200f;

        collides = false;
        collidesTiles = false;
        collidesAir = true;
        collidesGround = true;

        pierce = true;
        removeAfterPierce = false;
        pierceDamageFactor = 0f;

        hittable = false;
        absorbable = false;
        reflectable = false;
        keepVelocity = false;

        despawnEffect = Fx.none;
        shootEffect = Fx.none;
        smokeEffect = Fx.none;
        hitEffect = Fx.hitLancer;
        hitShake = 2f;

        hitColor = Pal.surge.cpy();
        lightColor = Pal.surge.cpy();
        lightRadius = 40f;
        lightOpacity = 0.5f;

        width = 2.5f;
        layer = Layer.effect - 0.001f;

        drawSize = 1000f;
    }

    /** 粗略估计: 终点 1 次 + 每条链假设 2 个中间连接点, 再乘以折线股数。 */
    @Override
    public float estimateDPS(){
        return (damage + arcDamage * 2f) * Math.max(1, chains) * Math.max(1, boltNum);
    }

    @Override
    public void init(){
        if(maxRange <= 0f) maxRange = 200f;

        super.init();

        segmentLength = Math.max(1f, segmentLength);
        arcJitter = Math.max(0f, arcJitter);
        visualLifetime = Math.max(1f, visualLifetime);

        boltNum = Math.max(1, boltNum);
        boltRangeRand = Math.max(0f, boltRangeRand);
        boltLengthScaleMin = Math.max(0.1f, boltLengthScaleMin);
        boltLengthScaleMax = Math.max(boltLengthScaleMin, boltLengthScaleMax);
        boltSparkChance = Mathf.clamp(boltSparkChance);

        drawSize = Math.max(drawSize, maxRange * 2f);
    }

    @Override
    public void init(Bullet b){
        super.init(b);

        if(maxRange <= 0f) maxRange = 200f;

        float mx = b.aimX, my = b.aimY;

        //没有 aim 时沿开火方向取 maxRange
        if(mx == -1f && my == -1f){
            mx = b.x + Angles.trnsx(b.rotation(), maxRange);
            my = b.y + Angles.trnsy(b.rotation(), maxRange);
        }

        //New Horizon 的射程语义: b.lifetime 由 scaleLife 缩放, 再换算成实际弧长
        float dstToAim = Mathf.dst(b.x, b.y, mx, my);
        float length = b.lifetime * maxRange / Math.max(1f, lifetime);

        if(!Float.isFinite(length) || length <= 0.001f){
            length = dstToAim;
        }

        float angle = dstToAim > 0.001f ? Angles.angle(b.x, b.y, mx, my) : b.rotation();
        float ex = b.x + Angles.trnsx(angle, length);
        float ey = b.y + Angles.trnsy(angle, length);

        //额外目标的上限: maxRange 或本次实际弧长中较大的那个
        float effectiveRange = Math.max(maxRange, length);

        int count = Math.max(1, chains);
        int strands = Math.max(1, boltNum);
        Seq<Healthc> targets = distributeTargets && count > 1 ? collectTargets(b, ex, ey, effectiveRange) : null;

        Seq<Arc> arcs = new Seq<>(count * strands);
        for(int i = 0; i < count; i++){
            float tx = ex, ty = ey;

            //第 0 条链永远指向瞄准点; 之后的链依次选择不同目标
            if(i > 0 && targets != null && i - 1 < targets.size){
                Healthc target = targets.get(i - 1);
                tx = target.getX();
                ty = target.getY();
            }

            //额外目标以 effectiveRange 为上限; 第 0 条链保留 scaleLife 的弧长语义
            if(i > 0){
                Vec2 targetEnd = clampMax(b.x, b.y, tx, ty, effectiveRange);
                tx = targetEnd.x;
                ty = targetEnd.y;
            }

            //每条链生成 strands 条真实折线; 每条都独立伤害/特效
            for(int j = 0; j < strands; j++){
                Arc arc = buildArc(b, b.x, b.y, tx, ty);
                arcs.add(arc);
                damageArc(b, arc);
            }
        }

        b.data = arcs;
        b.vel.setZero();

        if(!instantDisappear){
            b.lifetime = Math.max(1f, visualLifetime);
            b.time = 0f;
        }
    }

    /** 把终点沿 (x1,y1) 到 (x2,y2) 的方向截断到 max 内。 */
    private Vec2 clampMax(float x1, float y1, float x2, float y2, float max){
        float dx = x2 - x1, dy = y2 - y1;
        float dst = Mathf.dst(dx, dy);

        if(max <= 0f || dst <= max || dst <= 0.001f){
            return new Vec2(x2, y2);
        }

        return new Vec2(x1 + dx / dst * max, y1 + dy / dst * max);
    }

    /** 收集瞄准点附近的额外目标, 按到瞄准点的距离排序。 */
    private Seq<Healthc> collectTargets(Bullet b, float px, float py, float range){
        Seq<Healthc> list = new Seq<>();

        if(targetSearchRadius <= 0f) return list;

        Units.nearbyEnemies(b.team, px, py, targetSearchRadius, unit -> {
            if(unit.dead() || !unit.checkTarget(collidesAir, collidesGround) || !unit.hittable() || !unit.targetable(b.team)){
                return;
            }

            if(range > 0f && Mathf.dst(b.x, b.y, unit.getX(), unit.getY()) > range + unit.hitSize / 2f){
                return;
            }

            list.add(unit);
        });

        if(targetBuildings && damageBuildings && collidesGround){
            indexer.eachBlock(null, px, py, targetSearchRadius,
                build -> build.team != b.team && !build.dead() && build.block.targetable && build.collide(b)
                    && (range <= 0f || Mathf.dst(b.x, b.y, build.getX(), build.getY()) <= range + build.block.size * tilesize / 2f),
                build -> list.add(build));
        }

        list.sort(h -> h.dst2(px, py));

        if(avoidPrimaryTarget && arcDamageRadius > 0f){
            list.removeAll(h -> h.dst(px, py) <= arcDamageRadius + (h instanceof Sized sized ? sized.hitSize() / 2f : 0f));
        }

        return list;
    }

    /** 从 (x1,y1) 到 (x2,y2) 生成一条真实伤害折线; 它同时用于绘制、伤害和特效。 */
    private Arc buildArc(Bullet b, float x1, float y1, float x2, float y2){
        float dx = x2 - x1, dy = y2 - y1;
        float dst = Mathf.dst(dx, dy);

        //每条折线有自己的段长倍率, 但仍以 segmentLength 为基准
        float len = Mathf.random(boltLengthScaleMin, boltLengthScaleMax);
        float spacing = Math.max(1f, segmentLength * len);
        int links = Math.max(1, Mathf.ceil(dst / spacing));

        Seq<Vec2> points = new Seq<>(links + 1);
        points.add(new Vec2(x1, y1));

        float nx = 0f, ny = 0f;
        if(dst > 0.001f){
            nx = -dy / dst;
            ny = dx / dst;
        }

        //在 arcJitter 基础上再加 boltRangeRand, 让每条折线形态不同
        float jitter = arcJitter + Mathf.random(0f, boltRangeRand);

        Building[] blocker = new Building[1];
        boolean blocked = false;

        for(int i = 1; i <= links; i++){
            float t = i / (float)links;
            float bx = x1 + dx * t, by = y1 + dy * t;

            //端点上偏移为 0, 中间最大, 形成"两头收拢"的折线
            if(i < links && jitter > 0f){
                float offset = Mathf.random(-jitter, jitter) * Mathf.sin(Mathf.pi * t);
                bx += nx * offset;
                by += ny * offset;
            }

            Vec2 prev = points.peek();
            Vec2 hit = truncate(b, prev.x, prev.y, bx, by, blocker);

            if(hit != null){
                points.add(hit);
                blocked = true;
                break;
            }

            points.add(new Vec2(bx, by));
        }

        //火花直接打在这条折线的节点上, 和伤害点/特效点完全一致; 起点不结算伤害, 所以从 1 开始
        if(!headless && boltSparkEffect != Fx.none && boltSparkChance > 0f){
            for(int i = 1; i < points.size; i++){
                if(Mathf.chance(boltSparkChance)){
                    Vec2 point = points.get(i);
                    boltSparkEffect.at(point.x, point.y, Mathf.random(2f + width, 4f + width), color);
                }
            }
        }

        return new Arc(points, blocked, blocker[0]);
    }

    /**
     * 检查一段折线是否被敌方绝缘/吸光建筑挡住。
     *
     * @return 命中点; 没有阻挡时返回 null
     */
    private @Nullable Vec2 truncate(Bullet b, float x1, float y1, float x2, float y2, Building[] blocker){
        if(!blockable || !collidesGround) return null;

        int[] hit = {-1, -1};

        World.raycastEach(World.toTile(x1), World.toTile(y1), World.toTile(x2), World.toTile(y2), (tx, ty) -> {
            Building build = world.build(tx, ty);

            if(build != null && build.team != b.team && (build.isInsulated() || (laserAbsorb && build.absorbLasers()))){
                hit[0] = tx;
                hit[1] = ty;
                return true;
            }

            return false;
        });

        if(hit[0] == -1) return null;

        blocker[0] = world.build(hit[0], hit[1]);

        blockRect.setCentered(hit[0] * tilesize, hit[1] * tilesize, tilesize, tilesize);
        Vec2 point = Geometry.raycastRect(x1, y1, x2, y2, blockRect);

        return point == null ? new Vec2(hit[0] * tilesize, hit[1] * tilesize) : new Vec2(point);
    }

    /**
     * 结算一条折线: 终点用 {@link #damage}, 中间点用 {@link #arcDamage}。
     */
    private void damageArc(Bullet b, Arc arc){
        float endpointDamage = b.damage;
        float arcBase = arcDamage * b.damageMultiplier();

        for(int i = 1; i < arc.points.size; i++){
            Vec2 point = arc.points.get(i);
            boolean last = i == arc.points.size - 1;

            if(last && arc.blocked){
                boolean hit = true;

                //即使被敌方墙挡住, 也允许治疗附近的友方受损建筑
                healPoint(b, point.x, point.y);

                if(damageBlockers && collidesGround && arc.blocker != null && !arc.blocker.dead()){
                    b.damage = endpointDamage;
                    arc.blocker.collision(b);
                    b.damage = endpointDamage;
                }

                showArcEffect(point.x, point.y, hit);
                continue;
            }

            float dmg = last ? endpointDamage : arcBase;
            boolean hit = damagePoint(b, point.x, point.y, dmg);

            //每个连接点同时结算友方建筑治疗
            healPoint(b, point.x, point.y);

            if(last){
                showHitEffect(point.x, point.y, hit);
            }else{
                showArcEffect(point.x, point.y, hit);
            }
        }

        b.damage = endpointDamage;
    }

    /** 在一个点上结算伤害; 返回是否真的命中/伤害到了单位或建筑。 */
    private boolean damagePoint(Bullet b, float x, float y, float dmg){
        if(dmg <= 0f) return false;

        float original = b.damage;
        float queryRadius = Math.max(arcDamageRadius, 0.5f);
        boolean[] hit = {false};

        Units.nearbyEnemies(b.team, x, y, queryRadius, unit -> {
            if(unit.dead() || !unit.checkTarget(collidesAir, collidesGround) || !unit.hittable()){
                return;
            }

            float dst = Math.max(0f, unit.dst(x, y) - unit.hitSize / 2f);
            b.damage = dmg * falloff(dst, arcDamageRadius);
            unit.collision(b, x, y);
            hitEntity(b, unit, unit.health());
            hit[0] = true;
        });

        if(damageBuildings && collidesGround){
            indexer.eachBlock(null, x, y, queryRadius,
                build -> build.team != b.team && !build.dead() && build.collide(b),
                build -> {
                    float dst = Math.max(0f, build.dst(x, y) - build.block.size * tilesize / 2f);
                    b.damage = dmg * falloff(dst, arcDamageRadius);
                    build.collision(b);
                    hit[0] = true;
                });
        }

        b.damage = original;
        return hit[0];
    }

    /**
     * 在连接点治疗范围内受损的友方建筑。
     * 只有 {@code collidesTeam == true} 且 {@link #heals()} 为真时才生效;
     * 治疗量按原版语义: {@code healPercent / 100 * maxHealth + healAmount}。
     */
    private void healPoint(Bullet b, float x, float y){
        if(!collidesTeam || !heals()) return;

        float queryRadius = Math.max(arcDamageRadius, 0.5f);

        indexer.eachBlock(b.team, x, y, queryRadius, build -> build.damaged() && !(build.block instanceof ConstructBlock), build -> {
            float amount = healPercent / 100f * build.maxHealth() + healAmount;
            if(amount <= 0f) return;

            healEffect.at(build.x, build.y, 0f, healColor, build.block);
            build.heal(amount);
            healSound.at(build, 1f + Mathf.range(0.1f), healSoundVolume);
        });
    }

    private void showHitEffect(float x, float y, boolean hit){
        if(hitEffect == Fx.none || !Mathf.chance(hitEffectChance)) return;
        if(hitEffectOnHitOnly && !hit) return;

        hitEffect.at(x, y, hitEffectRotation, hitColor);

        if(hitShake > 0f){
            Effect.shake(hitShake, hitShake, x, y);
        }
    }

    private void showArcEffect(float x, float y, boolean hit){
        if(arcHitEffect == Fx.none || !Mathf.chance(arcEffectChance)) return;
        if(arcEffectOnHitOnly && !hit) return;

        arcHitEffect.at(x, y, Mathf.random(360f), arcHitColor);
    }

    /** 与原版溅射一致的衰减曲线。 */
    private float falloff(float dst, float radius){
        if(radius <= 0.0001f) return 1f;
        return Mathf.lerp(1f - Mathf.clamp(dst / radius), 1f, 0.4f);
    }

    @Override
    public void draw(Bullet b){
        if(!(b.data instanceof Seq<?> arcs)) return;

        float fout = b.fout();
        if(fout <= 0.001f) return;

        Draw.z(layer);

        //PosLightning 风格: 颜色向白色过渡, 线宽随寿命收缩
        Draw.color(color, Color.white, fout * 0.6f);
        Lines.stroke(width * fout);

        for(Object object : arcs){
            if(object instanceof Arc arc){
                drawBolt(arc.points);
            }
        }

        Draw.reset();
    }

    private void drawBolt(Seq<Vec2> points){
        if(points.isEmpty()) return;

        Vec2 first = points.first();
        Fill.circle(first.x, first.y, Lines.getStroke() / 2f);

        for(int i = 0; i < points.size - 1; i++){
            Vec2 from = points.get(i), to = points.get(i + 1);

            Lines.line(from.x, from.y, to.x, to.y, false);
            Fill.circle(to.x, to.y, Lines.getStroke() / 2f);
        }
    }

    @Override
    public void drawLight(Bullet b){
        if(!(b.data instanceof Seq<?> arcs) || lightRadius <= 0f || lightOpacity <= 0f) return;

        float fout = b.fout();

        for(Object object : arcs){
            if(object instanceof Arc arc && arc.points.size > 0){
                Vec2 end = arc.points.peek();
                Drawf.light(end.x, end.y, lightRadius, lightColor, lightOpacity * fout);
            }
        }
    }

    /** 一条真实伤害折线: 顶点同时用于绘制、伤害和特效。 */
    public static class Arc{
        public final Seq<Vec2> points;
        public final boolean blocked;
        public final @Nullable Building blocker;

        public Arc(Seq<Vec2> points, boolean blocked, @Nullable Building blocker){
            this.points = points;
            this.blocked = blocked;
            this.blocker = blocker;
        }
    }
}
