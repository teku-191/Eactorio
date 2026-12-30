/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import mindustry.core.World;
import mindustry.logic.LAccess;
import mindustry.logic.Senseable;

/**
 * 一条"特效生成记录".
 *
 * <p>特效不是实体 (原版 {@code Effect.at} 只是往渲染队列里丢一次调用), 所以批量生成特效时
 * 只能把每次生成的坐标/朝向记录下来, 供逻辑用 {@code read} + {@code sensor} 读取.</p>
 */
public class EffectSpawn implements Senseable{
    /** 世界坐标. */
    public float x, y;
    /** 生成时的朝向/尺寸参数 (与原版 effect 指令的第三个参数一致). */
    public float rotation;
    /** 在本次批量生成里的序号. */
    public int index;
    /** 特效自身寿命 (秒). */
    public float lifetime;
    /** 生成时刻 (游戏时间, 秒). */
    public float birth;

    public EffectSpawn(float x, float y, float rotation, int index, float lifetime){
        this.x = x;
        this.y = y;
        this.rotation = rotation;
        this.index = index;
        this.lifetime = lifetime;
        this.birth = arc.util.Time.time;
    }

    /** 距离寿命结束还剩多少秒. */
    public float remaining(){
        return lifetime - (arc.util.Time.time - birth);
    }

    @Override
    public double sense(LAccess sensor){
        return switch(sensor){
            //和其它对象保持一致: x/y 返回格坐标
            case x -> World.conv(x);
            case y -> World.conv(y);
            case rotation -> rotation;
            case id -> index;
            default -> 0;
        };
    }
}
