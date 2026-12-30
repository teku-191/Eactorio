package momijiLib.planet;

import arc.graphics.Color;
import arc.graphics.Gl;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.graphics.Pal;
import mindustry.graphics.g3d.PlanetRenderer;
import mindustry.type.Planet;
import mindustry.type.Sector;

/**
 * 星球实验室里的"行星间转移轨道"绘制.
 *
 * <p>几何用<b>两端切线可控的三次贝塞尔</b>: 起点/终点的切线分别等于各自圆轨道的切线方向,
 * 所以曲线与轨道圆<b>相切</b>而不是直挺挺扎进去, 观感上等价于霍曼转移椭圆
 * (真正的霍曼椭圆是日心轨道, 与圆轨道相切于拱点; 这里是同样的切线条件, 只是换了参数化).</p>
 *
 * <p>中段做星球避让(离别的星球太近就往外推), 两头 8% 不参与避让, 以免破坏相切.</p>
 *
 * @since 2026-11-29
 * @author Momiji142857 (with DeepSeek)
 */
public final class TransferRenderer{
    /** 轨道半径 = 星球半径 × 这个倍数. */
    public static float orbitRadiusFactor = 2.5f;
    /** 曲线采样的段数. */
    public static int segments = 96;
    /** 控制点沿切线伸出的长度(相对两点距离的比例). 越大曲线越"鼓", 会明显地绕过太阳. */
    public static float tangentPull = 0.62f;
    /** 箭头跑完一圈的毫秒数. */
    public static float cycleMillis = 4000f;

    private TransferRenderer(){
    }

    /** 当前是否应该显示转移轨道. */
    public static boolean active(){
        //除了"有跨天体目标", 还要求当前确实有星球界面开着:
        //否则发射请求残留时, 这条特效会跑到普通展开图/实验室界面上.
        boolean uiOpen = PlanetUnwrap.visible
            || (PlanetLab.preview != null && PlanetLab.preview.isShown());

        return uiOpen && LabLaunchHook.isCrossPlanet();
    }

    public static Planet sourcePlanet(){
        Sector from = LabLaunchHook.from();
        return from == null ? null : from.planet;
    }

    public static Planet targetPlanet(){
        Sector target = LabLaunchHook.target();
        return target == null ? null : target.planet;
    }

    /**
     * 画环形轨道 + 转移曲线 + 箭头.
     *
     * @param phase  0..1 的箭头进度
     * @param camDir 相机到场景的方向(用于把箭头朝向相机)
     */
    public static void render(PlanetRenderer planets, Vec3 camDir, Planet source, Planet target, float phase){
        if(source == null || target == null || source == target) return;

        float ra = Math.max(source.radius * orbitRadiusFactor, source.radius * 1.5f);
        float rb = Math.max(target.radius * orbitRadiusFactor, target.radius * 1.5f);

        //两条圆轨道(赤道平面)
        ring(planets, source.position, ra, Pal.accent.write(Tmp.c1).a(0.35f));
        ring(planets, target.position, rb, Pal.accent.write(Tmp.c1).a(0.35f));

        //直线版: 取两条圆轨道的<b>外公切线</b> —— 由构造本身保证同时与两个圆相切.
        //曲线版(两端与圆轨道相切的三次贝塞尔)保留在 buildCurvePath() 里, 想要就打开 USE_CURVE.
        Vec3[] points;

        if(USE_CURVE){
            points = buildCurvePath(planets, source, target, ra, rb);
        }else{
            points = tangentLine(source, target, ra, rb);
        }

        for(int i = 0; i < points.length - 1; i++){
            line(planets, points[i], points[i + 1], Pal.accent.write(Tmp.c1).a(0.9f));
        }

        //箭头: 沿线移动, 朝向就是线的方向(直线的情况下非常好算)
        float alpha = Mathf.clamp(Math.min(phase / 0.08f, (1f - phase) / 0.08f), 0f, 1f);

        if(alpha > 0.01f){
            int count = points.length - 1;
            int idx = Mathf.clamp((int)(phase * count), 0, count - 1);

            float t = phase * count - idx;
            Vec3 head = new Vec3(points[idx]).lerp(points[idx + 1], Mathf.clamp(t, 0f, 1f));

            Vec3 dir = Tmp.v31.set(points[idx + 1]).sub(points[idx]);

            if(dir.len() > 0.0001f){
                dir.nor();
                float size = Math.max(source.radius * 0.6f, 0.25f);
                arrow(planets, head, dir, camDir == null ? Vec3.Y : camDir, size, Pal.accent.write(Tmp.c1).a(alpha));
            }
        }
    }

    /** 是否使用曲线版路径(相切贝塞尔). 现在是直线外公切线, 曲线算法保留以便以后启用. */
    public static boolean USE_CURVE = false;

    /**
     * 两条圆轨道的外公切线.
     *
     * <p>设圆心为 A、B, 半径 ra、rb, 法线 n(单位向量). 外公切线要求
     * {@code (B - A)·n = ra - rb}, 于是 {@code n = d·sin + m·cos}, 其中 {@code sin = (ra-rb)/L},
     * {@code d} 是 AB 方向, {@code m} 是赤道平面内与 d 垂直的方向. 切点分别是
     * {@code A + n·ra} 与 {@code B + n·rb} —— 由构造保证两个切点都在圆上且连线垂直于 n, 即相切.</p>
     *
     * <p>m 取哪一侧由"顺行方向"决定, 这样直线不会从两颗星球中间穿过去.</p>
     */
    private static Vec3[] tangentLine(Planet source, Planet target, float ra, float rb){
        Vec3 ac = source.position, bc = target.position;

        Vec3 d = new Vec3(bc).sub(ac);
        float len = d.len();

        //两圆相交/包含时没有外公切线, 退回圆心连线
        if(len < Math.abs(ra - rb) + 0.001f || len < 0.001f){
            return new Vec3[]{new Vec3(ac), new Vec3(bc)};
        }

        d.nor();

        float sin = (ra - rb) / len;
        float cos = Mathf.sqrt(Math.max(0f, 1f - sin * sin));

        //赤道平面内与 d 垂直的方向
        Vec3 m = new Vec3(-d.z, 0f, d.x);

        if(m.len() < 0.0001f){
            m.set(1f, 0f, 0f);
        }else{
            m.nor();
        }

        //选"顺行侧": 与出发圆轨道的顺行切线同向
        Vec3 aPoint = ringPoint(ac, ra);
        Vec3 aTan = new Vec3();
        ringTangent(ac, aPoint, aTan);

        if(m.dot(aTan) < 0f) m.scl(-1f);

        Vec3 n = new Vec3(d).scl(sin).add(Tmp.v32.set(m).scl(cos));

        Vec3 p0 = new Vec3(ac).add(n.x * ra, n.y * ra, n.z * ra);
        Vec3 p1 = new Vec3(bc).add(n.x * rb, n.y * rb, n.z * rb);

        //方向: 让线段从出发星球走向目标星球
        if(new Vec3(p1).sub(p0).dot(new Vec3(bc).sub(ac)) < 0f){
            return new Vec3[]{p1, p0};
        }

        return new Vec3[]{p0, p1};
    }

    /** 曲线版路径: 两端与行星圆轨道相切的三次贝塞尔(当前未启用). */
    private static Vec3[] buildCurvePath(PlanetRenderer planets, Planet source, Planet target, float ra, float rb){
        Vec3 a = ringPoint(source.position, ra);
        Vec3 b = ringPoint(target.position, rb);

        Vec3 ta = new Vec3(), tb = new Vec3();
        ringTangent(source.position, a, ta);
        ringTangent(target.position, b, tb);

        Vec3 ab = new Vec3(b).sub(a);
        if(ta.dot(ab) < 0f) ta.scl(-1f);
        if(tb.dot(ab) < 0f) tb.scl(-1f);

        float pull = Math.max(a.dst(b) * tangentPull, (ra + rb) * 0.5f);
        Vec3 c0 = new Vec3(a).add(ta.x * pull, ta.y * pull, ta.z * pull);
        Vec3 c1 = new Vec3(b).add(-tb.x * pull, -tb.y * pull, -tb.z * pull);

        Vec3[] points = new Vec3[segments + 1];

        for(int i = 0; i <= segments; i++){
            float t = i / (float)segments;
            Vec3 p = cubic(a, c0, c1, b, t);

            if(t > 0.08f && t < 0.92f){
                avoid(p, source, target);
            }

            points[i] = p;
        }

        return points;
    }

    /** 三次贝塞尔. */
    private static Vec3 cubic(Vec3 p0, Vec3 c0, Vec3 c1, Vec3 p1, float t){
        float it = 1f - t;
        float w0 = it * it * it;
        float w1 = 3f * it * it * t;
        float w2 = 3f * it * t * t;
        float w3 = t * t * t;

        return new Vec3(
            p0.x * w0 + c0.x * w1 + c1.x * w2 + p1.x * w3,
            p0.y * w0 + c0.y * w1 + c1.y * w2 + p1.y * w3,
            p0.z * w0 + c0.z * w1 + c1.z * w2 + p1.z * w3);
    }

    private static void ring(PlanetRenderer planets, Vec3 center, float radius, Color color){
        int points = Math.max(64, (int)(radius * 10));

        for(int i = 0; i <= points; i++){
            float a = i * (Mathf.pi * 2f) / points;
            Tmp.v31.set(center).add(Mathf.cos(a) * radius, 0f, Mathf.sin(a) * radius);
            planets.batch.vertex(Tmp.v31, color);
        }

        planets.batch.flush(Gl.lineLoop);
    }

    /** 轨道上顺行方向的点. */
    private static Vec3 ringPoint(Vec3 center, float radius){
        Vec3 tan = new Vec3();
        tangential(center, tan);

        return new Vec3(center).add(tan.x * radius, tan.y * radius, tan.z * radius);
    }

    /** 行星圆轨道在某点处的切线(赤道平面内, 顺行): Y × 半径方向. */
    private static void ringTangent(Vec3 center, Vec3 point, Vec3 out){
        out.set(point.x - center.x, 0f, point.z - center.z);

        if(out.len() < 0.0001f){
            out.set(1f, 0f, 0f);
        }else{
            out.nor();
        }

        float rx = out.x, rz = out.z;
        out.set(-rz, 0f, rx);
    }

    /** 赤道平面内的顺行切向: Y × radial(归一化). */
    private static void tangential(Vec3 position, Vec3 out){
        out.set(-position.z, 0f, position.x);

        if(out.len() < 0.0001f){
            out.set(1f, 0f, 0f);
        }else{
            out.nor();
        }
    }

    /** 简易避让: 离其它星球太近就往外推(也顺带避开环带天体的中心). */
    private static void avoid(Vec3 point, Planet source, Planet target){
        if(Vars.content == null) return;

        for(Planet p : Vars.content.planets()){
            if(p == null || p == source || p == target || p.removed) continue;

            float clear = Math.max(p.radius * 1.8f, p.radius + 0.5f);
            float dist = point.dst(p.position);

            if(dist < clear && dist > 0.0001f){
                float push = clear - dist;
                point.add(
                    (point.x - p.position.x) / dist * push,
                    (point.y - p.position.y) / dist * push,
                    (point.z - p.position.z) / dist * push);
            }
        }
    }

    private static void line(PlanetRenderer planets, Vec3 a, Vec3 b, Color color){
        planets.batch.vertex(a, color);
        planets.batch.vertex(b, color);
        planets.batch.flush(Gl.lines);
    }

    /** 朝向相机的小三角箭头. */
    private static void arrow(PlanetRenderer planets, Vec3 head, Vec3 dir, Vec3 camDir, float size, Color color){
        //侧面方向: 与前进方向、相机方向都垂直 => 三角面朝向相机
        Vec3 side = Tmp.v32.set(dir).crs(camDir);

        if(side.len() < 0.0001f) side.set(1f, 0f, 0f);
        side.nor();

        Vec3 back = Tmp.v33.set(head).add(-dir.x * size, -dir.y * size, -dir.z * size);
        Vec3 left = Tmp.v34.set(back).add(side.x * size * 0.55f, side.y * size * 0.55f, side.z * size * 0.55f);
        Vec3 right = new Vec3(back).add(-side.x * size * 0.55f, -side.y * size * 0.55f, -side.z * size * 0.55f);

        //双面绘制: 背面剔除开着时, 绕序反过来会让三角形"看起来朝后", 所以两个方向都画一遍
        planets.batch.tri2(head, left, right, color);
        planets.batch.tri2(head, right, left, color);
        planets.batch.flush(Gl.triangles);
    }
}
