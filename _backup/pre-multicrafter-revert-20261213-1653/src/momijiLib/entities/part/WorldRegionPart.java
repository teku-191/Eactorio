package momijiLib.entities.part;

import arc.graphics.g2d.*;
import arc.math.Mathf;
import arc.util.*;
import mindustry.entities.part.RegionPart;
import mindustry.graphics.*;

/**
 * 朝向不随母体 (单位/炮台/子弹) 旋转的 {@link RegionPart}.<p>
 * 与 {@link RegionPart} 唯一的区别是绘制角度: 原版是
 * {@code mr * sign + params.rotation - 90}, 这里去掉 {@code params.rotation}, 变成
 * {@code mr * sign - 90}, 也就是"把母体朝向当作恒为 0 度".<p>
 * 位置偏移仍然按母体的局部坐标系计算 ({@link #x} / {@link #y} / {@link #moveX} / {@link #moveY}),
 * 所以部件还是长在身体上的同一个位置, 只是不再跟着身体转动; 想让位置也固定在世界坐标上,
 * 把偏移量设为 0 再把位置换算进 {@link #x} / {@link #y} 即可.<p>
 * 子部件 ({@link #children}) 会继承本部件的固定朝向, 而不是母体朝向.
 *
 * @author Momiji142857 (with DeepSeek)
 * @see RegionPart
 * @since 2026-12-05
 */
public class WorldRegionPart extends RegionPart{

    public WorldRegionPart(){
        super();
    }

    public WorldRegionPart(String suffix){
        super(suffix);
    }

    @Override
    public void draw(PartParams params){
        float z = Draw.z();
        if(layer > 0) Draw.z(layer);
        if(under && turretShading) Draw.z(z - 0.0001f);
        Draw.z(Draw.z() + layerOffset);

        float prevZ = Draw.z();
        float prog = progress.getClamp(params, clampProgress), sclProg = growProgress.getClamp(params, clampProgress);
        float mx = moveX * prog, my = moveY * prog, mr = moveRot * prog + rotation,
            gx = growX * sclProg, gy = growY * sclProg;

        if(moves.size > 0){
            for(int i = 0; i < moves.size; i++){
                var move = moves.get(i);
                float p = move.progress.getClamp(params, clampProgress);
                mx += move.x * p;
                my += move.y * p;
                mr += move.rot * p;
                gx += move.gx * p;
                gy += move.gy * p;
            }
        }

        int len = mirror && params.sideOverride == -1 ? 2 : 1;
        float preXscl = Draw.xscl, preYscl = Draw.yscl;
        Draw.xscl *= xScl + gx;
        Draw.yscl *= yScl + gy;
        float prevMixCol = Draw.getMixColorPacked(), prevCol = Draw.getColorPacked();

        for(int s = 0; s < len; s++){
            //use specific side if necessary
            int i = params.sideOverride == -1 ? s : params.sideOverride;

            //can be null
            var region = drawRegion && regions.length > 0 ? regions[Math.min(i, regions.length - 1)] : null;
            float sign = (i == 0 ? 1 : -1) * params.sideMultiplier;
            //位置仍然使用母体坐标系, 只有角度去掉母体朝向
            Tmp.v1.set((x + mx) * sign, y + my).rotateRadExact((params.rotation - 90) * Mathf.degRad);

            Draw.xscl *= sign;

            //唯一与 RegionPart 不同的地方: 不再叠加 params.rotation
            float rot = mr * sign - 90f;

            if(originX != 0f || originY != 0f){
                //correct for offset caused by origin shift; 用固定角度修正, 否则会随母体转动
                Tmp.v1.sub(Tmp.v2.set(-originX * Draw.xscl, -originY * Draw.yscl).rotate(rot).add(originX * Draw.xscl, originY * Draw.yscl));
            }

            float
                rx = params.x + Tmp.v1.x,
                ry = params.y + Tmp.v1.y;

            if(outline && drawRegion){
                Draw.z(prevZ + outlineLayerOffset);
                rect(outlines[Math.min(i, regions.length - 1)], rx, ry, rot);
                Draw.z(prevZ);
            }

            if(drawRegion && region.found()){
                if(color != null && colorTo != null){
                    Draw.color(color, colorTo, prog);
                }else if(color != null){
                    Draw.color(color);
                }

                if(mixColor != null && mixColorTo != null){
                    Draw.mixcol(mixColor, mixColorTo, prog);
                }else if(mixColor != null){
                    Draw.mixcol(mixColor, mixColor.a);
                }

                Draw.blend(blending);
                rect(region, rx, ry, rot);
                Draw.blend();
                if(color != null) Draw.color();
            }

            if(heat.found()){
                float hprog = heatProgress.getClamp(params, clampProgress);
                heatColor.write(Tmp.c1).a(hprog * heatColor.a);
                Drawf.additive(heat, Tmp.c1, 1f, rx, ry, rot, turretShading ? turretHeatLayer : Draw.z() + heatLayerOffset, originX, originY);
                if(heatLight) Drawf.light(rx, ry, light.found() ? light : heat, rot, Tmp.c1, heatLightOpacity * hprog);
            }

            Draw.xscl *= sign;
        }

        Draw.color(prevCol);
        Draw.mixcol(prevMixCol);

        Draw.z(z);

        //draw child, if applicable - only at the end
        if(children.size > 0){
            for(int s = 0; s < len; s++){
                int i = (params.sideOverride == -1 ? s : params.sideOverride);
                float sign = (i == 1 ? -1 : 1) * params.sideMultiplier;
                Tmp.v1.set((x + mx) * sign, y + my).rotateRadExact((params.rotation - 90) * Mathf.degRad);

                //子部件继承本部件的固定朝向, 而不是母体朝向
                childParam.set(params.warmup, params.reload, params.smoothReload, params.heat, params.recoil, params.charge, params.x + Tmp.v1.x, params.y + Tmp.v1.y, mr * sign);
                childParam.sideMultiplier = params.sideMultiplier;
                childParam.life = params.life;
                childParam.sideOverride = i;
                for(var child : children){
                    child.draw(childParam);
                }
            }
        }

        Draw.scl(preXscl, preYscl);
    }

    /** 与 RegionPart 相同的绘制辅助 (原版是包级私有, 子类无法调用) */
    private void rect(TextureRegion region, float x, float y, float rotation){
        float w = region.width * region.scl() * Draw.xscl, h = region.height * region.scl() * Draw.yscl;
        Draw.rect(region, x, y, w, h, w / 2f + originX * Draw.xscl, h / 2f + originY * Draw.yscl, rotation);
    }
}
