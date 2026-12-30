/* 作者: teku191, deepseek-flash */
package momijiLib.type.bullets;

import arc.graphics.g2d.Draw;
import arc.math.Mathf;
import arc.util.Time;
import mindustry.entities.bullet.PointLaserBulletType;
import mindustry.gen.Bullet;
import mindustry.graphics.Drawf;

/**
 * PointLaserBulletType 的可调宽度版本。
 *
 * <p>原版 PointLaserBulletType.draw() 把 {@code b.fslope()} 直接作为 Drawf.laser 的 scale，
 * 没有单独的宽度字段。这里复制同样的绘制逻辑，并乘以 {@link #beamWidth}。</p>
 *
 * <p>除了宽度，其他行为/字段与原版 PointLaserBulletType 完全一致。</p>
 */
public class LustreBeamBulletType extends PointLaserBulletType{

    /** 光束宽度倍率; 1 = 原版宽度. */
    public float beamWidth = 1f;

    @Override
    public void draw(Bullet b){
        //原版 PointLaserBulletType.draw() 的 super.draw(b) 内容
        drawTrail(b);
        drawParts(b);

        Draw.color(color);
        Drawf.laser(laser, laserEnd, b.x, b.y, b.aimX, b.aimY,
            beamWidth * b.fslope() * (1f - oscMag + Mathf.absin(Time.time, oscScl, oscMag)));
        Draw.reset();
    }
}
