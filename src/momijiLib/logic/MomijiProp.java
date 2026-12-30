/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.util.Nullable;

/**
 * 让自定义方块/单位可以被模组逻辑语句读写自定义属性.
 *
 * <p>用法: 在自己的 {@code Building} (或 {@code Unit}) 子类上实现本接口,
 * 然后就能在世界处理器里用:</p>
 * <pre>
 * mjget result block "recipe"
 * mjset block "recipe" 2
 * </pre>
 *
 * <p>属性名是字符串 (建议用带引号的写法, 例如 {@code "recipe"}), 由实现方自行解释,
 * 不需要和原版 {@code LAccess} 对齐 —— 原版传感器请继续用 {@code sensor} 指令.</p>
 */
public interface MomijiProp{

    /**
     * 读取一个数值属性.
     *
     * @param name 属性名
     * @return 属性值; 若该属性不存在或是对象类型, 返回 {@link Double#NaN}
     */
    double mjGet(String name);

    /**
     * 读取一个对象属性 (方块/单位/内容/字符串等).
     *
     * <p>优先于 {@link #mjGet(String)} 被调用: 返回非 null 时, 结果会作为对象写入目标变量.</p>
     *
     * @return 对象值; 没有对应属性时返回 null
     */
    default @Nullable Object mjGetObject(String name){
        return null;
    }

    /**
     * 写入一个数值属性.
     *
     * <p>只有世界处理器, 或者处理器链接到了这个方块时才会被调用 (见 {@code MjSetI}),
     * 所以实现方不需要再判断权限.</p>
     *
     * @return 是否接受了这次写入 (false 表示属性不存在或不可写)
     */
    default boolean mjSet(String name, double value){
        return false;
    }
}
