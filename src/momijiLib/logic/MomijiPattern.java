/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.math.Mathf;

/**
 * 批量生成 (子弹/特效) 共用的分布计算.
 *
 * <p>坐标都是世界坐标; {@code radius} 的含义随分布模式变化:</p>
 * <ul>
 *   <li>{@code circle}/{@code randring}/{@code ring}: 半径;</li>
 *   <li>{@code square}: 边长;</li>
 *   <li>{@code line}/{@code randline}: 线段长度.</li>
 * </ul>
 */
public final class MomijiPattern{
    public static final int
    CIRCLE = 0,
    SQUARE = 1,
    RAND_RING = 2,
    RING = 3,
    LINE = 4,
    RAND_LINE = 5;

    public static final String[] names = {"circle", "square", "randring", "ring", "line", "randline"};

    private MomijiPattern(){
    }

    public static int indexOf(String name, int def){
        if(name != null){
            for(int i = 0; i < names.length; i++){
                if(names[i].equals(name)) return i;
            }
        }
        return def;
    }

    /**
     * 计算第 {@code i} 个生成点, 结果写入 {@code out[0]}, {@code out[1]}.
     *
     * @param radius 半径 / 矩形宽 / 线段长度 (世界坐标)
     * @param height 矩形高; 小于等于 0 时按正方形处理 (等于宽)
     * @param arc    环形有效弧角 (度), 只对 randring/ring 生效
     * @param offset 弧心方向 (度); 线段模式里表示线段的角度; 矩形模式里表示旋转角
     */
    public static void position(int shape, int i, int count, float cx, float cy, float radius, float height, float arc, float offset, float[] out){
        float px, py;

        switch(shape){
            case SQUARE -> {
                //矩形区域随机: radius 是宽, height 是高, offset 是旋转角
                float h = height > 0f ? height : radius;
                float dx = Mathf.range(radius / 2f);
                float dy = Mathf.range(h / 2f);
                float cos = Mathf.cosDeg(offset), sin = Mathf.sinDeg(offset);

                px = cx + dx * cos - dy * sin;
                py = cy + dx * sin + dy * cos;
            }
            case RAND_RING -> {
                float a = offset + Mathf.range(arc / 2f);
                px = cx + Mathf.cosDeg(a) * radius;
                py = cy + Mathf.sinDeg(a) * radius;
            }
            case RING -> {
                float a = ringAngle(i, count, offset, arc);
                px = cx + Mathf.cosDeg(a) * radius;
                py = cy + Mathf.sinDeg(a) * radius;
            }
            case LINE -> {
                //首尾正好落在端点
                float t = count <= 1 ? 0f : i / (float)(count - 1) - 0.5f;
                px = cx + Mathf.cosDeg(offset) * radius * t;
                py = cy + Mathf.sinDeg(offset) * radius * t;
            }
            case RAND_LINE -> {
                float t = Mathf.random(-0.5f, 0.5f);
                px = cx + Mathf.cosDeg(offset) * radius * t;
                py = cy + Mathf.sinDeg(offset) * radius * t;
            }
            default -> {
                //圆内均匀分布: sqrt 保证面积均匀, 而不是往圆心堆积
                //arc 是有效扇区角度 (360 = 整圆), offset 是扇区中心方向
                float a = offset + Mathf.range(arc / 2f);
                float d = Mathf.sqrt(Mathf.random()) * radius;
                px = cx + Mathf.cosDeg(a) * d;
                py = cy + Mathf.sinDeg(a) * d;
            }
        }

        out[0] = px;
        out[1] = py;
    }

    /** 环形均分的第 i 个角度: 整圆按数量等分; 非整圆时首尾落在弧的两端. */
    public static float ringAngle(int i, int count, float offset, float arc){
        if(arc >= 359.999f){
            return offset + 360f * i / count;
        }else if(count == 1){
            return offset + arc / 2f;
        }else{
            return offset + arc * i / (count - 1f);
        }
    }
}
