package momijiLib.planet;

import arc.graphics.Color;
import arc.graphics.Gl;
import arc.math.Angles;
import arc.math.Rand;
import arc.math.geom.Mat3D;
import arc.math.geom.Vec3;
import arc.struct.Seq;
import mindustry.graphics.Shaders;
import mindustry.graphics.g3d.GenericMesh;
import mindustry.graphics.g3d.NoiseMesh;
import mindustry.graphics.g3d.PlanetParams;
import mindustry.type.Planet;

/**
 * 环带网格: 把一颗天体变成"绕恒星转的一整条小行星带".
 *
 * <p>不新增任何内容对象——整条带子都是同一个星球的网格, 只是顶点按"以恒星为圆心、
 * {@code planet.orbitRadius} 为半径"的位置铺开.</p>
 *
 * <p>几个关键点:</p>
 * <ul>
 *     <li><b>随轨道转</b>: 每块石头的角度 = {@code planet.getOrbitAngle() + 固定偏移},
 *     所以带上所有石头和星球本身共享同一个公转周期(半径相同, 周期自然相同),
 *     不需要另外维护自转速度;</li>
 *     <li><b>每块单独受光</b>: 原版 {@code HexMesh.preRender} 用的是
 *     "从星球指向恒星"的方向, 对一整条带子来说是错的. 这里每次画石头之前重设
 *     {@code Shaders.planet.lightDir} 为"从这块石头指向恒星", 所以背光侧会自然变暗;</li>
 *     <li><b>只平移不旋转</b>: 每块石头用自己的平移矩阵渲染, 模型空间和世界空间同向,
 *     因此光照方向可以直接按世界向量传进去;</li>
 *     <li><b>编号 0 那块就是星球本体</b>: 位置与 {@code planet.position} 重合, 半径用
 *     {@code planet.radius}, 其它石头更小, 所以这颗星球自己仍然是可见的.</li>
 * </ul>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public class BeltMesh implements GenericMesh{
    public final Planet planet;
    private final Seq<Rock> rocks = new Seq<>();
    private final Mat3D mat = new Mat3D();
    private final Vec3 pos = new Vec3();

    private BeltMesh(Planet planet){
        this.planet = planet;
    }

    /**
     * 构建一条环带.
     *
     * @param count       石头的数量(含本体)
     * @param rockSizeMin 石头半径下限, 单位是 {@code planet.radius} 的倍数
     * @param rockSizeMax 石头半径上限, 单位同上. 每块石头在 [min, max] 之间独立随机,
     *                    这样环带才有"大小不一"的岩块感
     * @param thickness   垂直于轨道面的抖动, 相对 {@code orbitRadius}
     * @param jitter      半径方向的抖动, 相对 {@code orbitRadius}
     * @param thresh      染色阈值
     */
    public static BeltMesh build(Planet planet, Color base, Color tint, Color icon, int seed,
                                 int count, float rockSizeMin, float rockSizeMax,
                                 float thickness, float jitter, float thresh){
        planet.iconColor = icon;

        BeltMesh belt = new BeltMesh(planet);
        Rand rand = new Rand(planet.id + 7);

        int total = Math.max(1, count);
        float min = Math.max(0.01f, Math.min(rockSizeMin, rockSizeMax));
        float max = Math.max(min, Math.max(rockSizeMin, rockSizeMax));

        for(int i = 0; i < total; i++){
            boolean main = i == 0;

            //第 0 块就是星球本体: 角度偏移 0, 位置与 planet.position 重合
            float angle = main ? 0f : i * 360f / total + rand.random(-0.6f, 0.6f);

            //每块石头在 [min, max] 之间独立随机, 这是"大小不一"的唯一来源
            float size = planet.radius * rand.random(min, max);

            float y = main ? 0f : rand.random(-1f, 1f) * thickness * planet.orbitRadius;
            float radiusScale = main ? 1f : 1f + rand.random(-1f, 1f) * jitter;

            BeltRock rock = new BeltRock(planet, seed + i * 13, size, base, tint, thresh);
            belt.rocks.add(new Rock(rock, angle, radiusScale, y));
        }

        return belt;
    }

    /** 环带最外缘的半径, 用来设置 {@code clipRadius}. */
    public float extent(){
        return planet.orbitRadius * 1.4f;
    }

    @Override
    public void render(PlanetParams params, Mat3D projection, Mat3D transform){
        //没有轨道就没有"绕轨道一圈"可言
        if(planet.parent == null) return;

        float orbitAngle = planet.getOrbitAngle();
        Vec3 star = planet.parent.position;

        Shaders.planet.planet = planet;
        Shaders.planet.emissive = false;
        Shaders.planet.ambientColor.set(planet.solarSystem.lightColor);

        for(Rock rock : rocks){
            float angle = orbitAngle + rock.angle;
            float radius = planet.orbitRadius * rock.radiusScale;

            //星球空间里轨道面是 XZ 平面(y 朝上), 和 Universe.addParentOffset 的约定一致
            pos.set(star).add(Angles.trnsx(angle, radius), rock.y, Angles.trnsy(angle, radius));

            //每块石头单独算受光: 从石头指向恒星. 模型只做平移, 所以世界向量可以直接用
            Shaders.planet.lightDir.set(star).sub(pos).nor();

            mat.setToTranslation(pos);
            rock.mesh.render(params, projection, mat);
        }
    }

    @Override
    public void dispose(){
        for(Rock rock : rocks){
            rock.mesh.dispose();
        }
        rocks.clear();
    }

    private static class Rock{
        final BeltRock mesh;
        final float angle, radiusScale, y;

        Rock(BeltRock mesh, float angle, float radiusScale, float y){
            this.mesh = mesh;
            this.angle = angle;
            this.radiusScale = radiusScale;
            this.y = y;
        }
    }

    /**
     * 单块石头.
     *
     * <p>必须重写 {@code render}: 父类 {@code PlanetMesh.render} 会先调 {@code preRender},
     * 而 {@code HexMesh.preRender} 会把 {@code lightDir} 覆写成"从星球指向恒星"。
     * 环带里每块石头的位置不同, 受光方向也不同, 所以要由 {@link BeltMesh} 在每次绘制前
     * 单独设置, 这里只负责绑定与提交.</p>
     */
    private static class BeltRock extends NoiseMesh{
        BeltRock(Planet planet, int seed, float radius, Color base, Color tint, float thresh){
            super(planet, seed, 1, radius, 2, 0.6f, 0.38f, 20f, base, tint, 3, 0.6f, 0.38f, thresh);
        }

        @Override
        public void render(PlanetParams params, Mat3D projection, Mat3D transform){
            if(mesh.isDisposed()) return;

            shader.bind();
            shader.setUniformMatrix4("u_proj", projection.val);
            shader.setUniformMatrix4("u_trans", transform.val);
            shader.apply();
            mesh.render(shader, Gl.triangles);
        }
    }
}
