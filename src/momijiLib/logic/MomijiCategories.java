/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.graphics.Color;
import mindustry.logic.LCategory;

/** 模组逻辑语句的分类, 会在"添加指令"面板里显示为独立分栏. */
public final class MomijiCategories{
    /** 通用: 普通处理器和世界处理器都能看到的模组语句. */
    public static final LCategory general = new LCategory("momiji-general", Color.valueOf("d7d1ff"));
    /** 世界: 只在世界处理器里可用的模组语句. */
    public static final LCategory world = new LCategory("momiji-world", Color.valueOf("9cb664"));

    private MomijiCategories(){
    }
}
