/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Core;
import arc.math.Mathf;
import arc.util.Nullable;
import mindustry.logic.LVar;

/**
 * 批量生成共用的"朝向"计算.
 *
 * <p>预设值: {@code in} 朝中心 / {@code out} 背离中心 / {@code random} 随机 / {@code auto} 朝目标;
 * 其它写法 (数字或处理器变量) 当作自定义角度, 运行时读取.</p>
 */
public final class MomijiDirection{
    public static final int IN = 0, OUT = 1, RANDOM = 2, AUTO = 3, NONE = 4, CUSTOM = 5;

    /** 预设名; none 只有派生语句会用 (保持来源朝向). */
    public static final String[] names = {"in", "out", "random", "auto", "none"};

    private MomijiDirection(){
    }

    public static boolean isPreset(String value){
        if(value == null) return false;
        for(String name : names){
            if(name.equals(value)) return true;
        }
        return false;
    }

    /** @return 预设下标; 不是预设时返回 {@link #CUSTOM}. */
    public static int indexOf(String value){
        if(value != null){
            for(int i = 0; i < names.length; i++){
                if(names[i].equals(value)) return i;
            }
        }
        return CUSTOM;
    }

    public static String label(String value){
        if(isPreset(value)){
            return Core.bundle.get("momiji.logic.dir." + value, value);
        }
        return Core.bundle.get("momiji.logic.dir.custom", "custom") + " " + value;
    }

    /** 把输入框里的原始文本整理成可写入 token 的形式. */
    public static String sanitize(String raw){
        String value = raw == null ? "" : LStatementSanitize(raw.trim());
        return value.isEmpty() || value.equals("null") ? "0" : value;
    }

    /**
     * 计算某个生成点的朝向 (度).
     *
     * @param ownRotation {@code none} 模式使用: 保持来源自身的朝向
     */
    public static float rotation(int direction, @Nullable LVar angleVar, float px, float py, float cx, float cy,
                                 boolean hasAim, float aimX, float aimY, float ownRotation){
        return switch(direction){
            case IN -> Mathf.atan2(cx - px, cy - py) * Mathf.radDeg;
            case OUT -> Mathf.atan2(px - cx, py - cy) * Mathf.radDeg;
            case RANDOM -> Mathf.random(360f);
            case AUTO -> hasAim
                ? Mathf.atan2(aimX - px, aimY - py) * Mathf.radDeg
                //没设置目标点时退化为向外
                : Mathf.atan2(px - cx, py - cy) * Mathf.radDeg;
            case NONE -> ownRotation;
            case CUSTOM -> angleVar == null ? 0f : angleVar.numf();
            default -> ownRotation;
        };
    }

    /** 批量生成用: 没有来源朝向, {@code none} 退化为 0. */
    public static float rotation(int direction, @Nullable LVar angleVar, float px, float py, float cx, float cy,
                                 boolean hasAim, float aimX, float aimY){
        return rotation(direction, angleVar, px, py, cx, cy, hasAim, aimX, aimY, 0f);
    }

    //复用 LStatement 的清洗规则, 避免在自定义语句里写出破坏 token 的字符
    private static String LStatementSanitize(String value){
        return mindustry.logic.LStatement.sanitize(value);
    }
}
