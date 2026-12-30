package momijiLib.planet;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g3d.Camera3D;
import arc.math.Mat;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.struct.Seq;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.graphics.Pal;
import mindustry.type.Planet;

/**
 * 星球上的"选择环"特效, 可以有多个同时存在(淡出中的旧目标 + 淡入中的新目标).
 *
 * <p>外观直接复用原版 {@link Drawf#target} —— 电脑端按住 Ctrl 把鼠标移到可控目标上时那圈
 * 旋转的四边形 + 四个三角形. 它是屏幕空间画的, 所以必然"始终面向摄像机", 自由视角下也不用特殊处理.</p>
 *
 * <p>尺寸: 基准环是星球半径的 {@link #baseScale}(1.5) 倍. 淡入时从 {@link #startScale}(5) 倍
 * 收缩到基准、透明度 0 → 1; 淡出反向, 所以两个方向天然对称——用同一个 {@code progress} 插值即可.</p>
 *
 * @since 2026-11-23
 * @author Momiji142857 (with DeepSeek)
 */
public class PlanetReticle{
    /** 一个正在显示(或正在淡出)的选择环. */
    public static class Entry{
        public Planet planet;
        public float progress, target;
    }

    /** 所有活跃的选择环. 切换目标时旧的会留在里面继续淡出. */
    public final Seq<Entry> entries = new Seq<>();

    /** 淡入淡出速度(每秒), 约 0.3 秒完成. */
    public float fadeSpeed = 3.2f;
    /** 淡入起点半径, 单位是星球半径的倍数. */
    public float startScale = 5f;
    /** 基准环半径, 单位同上. */
    public float baseScale = 1.5f;
    /** 三角形顶点所在的半径比例: 顶点在内、底边在外, 所以四个三角形都指向中心.
     *  取值略大于 1/1.5(星球轮廓所在比例), 让箭头刚好贴在星球外缘, 不会盖住星球本身. */
    public float apexRatio = 0.72f;
    /** 三角形底边相对其角度的半张角(度). */
    public float spread = 17f;
    /** 旋转速度(度/秒). */
    public float spinSpeed = 90f;
    /** 屏幕上的最小半径: 很远的天体按真实比例只有几个像素, 给个下限保证能看清. */
    public float minPixelRadius = 14f;
    /** 准星颜色. */
    public Color color = Pal.accent.cpy();

    /** 让某个星球成为唯一目标(其余淡出); 传 null 等于 {@link #clear()}. */
    public void focus(Planet planet){
        for(int i = 0; i < entries.size; i++){
            if(entries.get(i).planet != planet){
                entries.get(i).target = 0f;
            }
        }

        if(planet == null) return;

        Entry entry = find(planet);

        if(entry == null){
            entry = new Entry();
            entry.planet = planet;
            entry.progress = 0f;
            entries.add(entry);
        }

        entry.target = 1f;
    }

    /** 全部淡出. */
    public void clear(){
        for(int i = 0; i < entries.size; i++){
            entries.get(i).target = 0f;
        }
    }

    public boolean active(){
        return entries.size > 0;
    }

    private Entry find(Planet planet){
        for(int i = 0; i < entries.size; i++){
            Entry e = entries.get(i);
            if(e.planet == planet) return e;
        }
        return null;
    }

    public void update(float delta){
        for(int i = entries.size - 1; i >= 0; i--){
            Entry e = entries.get(i);

            e.progress = Mathf.approachDelta(e.progress, e.target, fadeSpeed * delta);

            //淡完了就移除
            if(e.target <= 0f && e.progress <= 0.001f){
                entries.remove(i);
            }
        }
    }

    /**
     * 画到屏幕空间.
     *
     * @param cam         当前相机
     * @param cameraRight 相机的屏幕右向量(世界坐标), 用来把世界半径换算成像素半径
     */
    public void draw(Camera3D cam, Vec3 cameraRight){
        for(int i = 0; i < entries.size; i++){
            Entry e = entries.get(i);
            if(e.progress > 0.001f){
                drawEntry(e, cam, cameraRight);
            }
        }
    }

    private void drawEntry(Entry entry, Camera3D cam, Vec3 cameraRight){
        Vec3 pos = entry.planet.getWorldPosition(Tmp.v31);

        //在相机背后就不画
        if(Tmp.v32.set(pos).sub(cam.position).dot(cam.direction) <= 0.01f) return;

        Vec3 center = cam.project(Tmp.v32.set(pos));

        //像素半径: 把"中心 + 屏幕右向量 * 世界半径"再投影一次, 两点距离就是屏幕半径
        float scale = Mathf.lerp(startScale, baseScale, entry.progress);
        float worldRadius = Math.max(entry.planet.radius, 0.01f) * scale;

        Vec3 edge = cam.project(Tmp.v33.set(pos).add(Tmp.v34.set(cameraRight).scl(worldRadius)));

        float pixelRadius = Math.max(minPixelRadius, Mathf.dst(center.x, center.y, edge.x, edge.y));

        int w = Core.graphics.getWidth(), h = Core.graphics.getHeight();

        //Fill/Draw 都走 Core.batch, 切换投影矩阵就能在屏幕空间画
        Mat old = Draw.proj();

        Draw.proj(0f, 0f, w, h);

        float rot = Time.time * (spinSpeed / 60f);

        Draw.color(color, entry.progress);
        for(int i = 0; i < 4; i++){
            arrow(center.x, center.y, pixelRadius, rot + i * 90f);
        }

        Draw.color();
        Draw.flush();

        Draw.proj(old);
    }

    /**
     * 画一个"尖端朝向中心"的三角形.
     *
     * <p>顶点在半径 {@code radius * apexRatio} 处, 底边在 {@code radius} 处,
     * 所以四个三角形围成一个朝内的箭头环.</p>
     */
    private void arrow(float cx, float cy, float radius, float angleDeg){
        float a = angleDeg * Mathf.degRad;
        float apex = radius * apexRatio;

        float ax = cx + Mathf.cos(a) * apex;
        float ay = cy + Mathf.sin(a) * apex;

        float b1 = (angleDeg - spread) * Mathf.degRad;
        float b2 = (angleDeg + spread) * Mathf.degRad;

        Fill.tri(ax, ay,
            cx + Mathf.cos(b1) * radius, cy + Mathf.sin(b1) * radius,
            cx + Mathf.cos(b2) * radius, cy + Mathf.sin(b2) * radius);
    }
}
