/* 作者: teku191, deepseek-flash */
package momijiLib;

import arc.Events;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.world.Block;
import mindustry.world.meta.BuildVisibility;

/**
 * 只在建筑选择器里受限的可见性类型, JSON 里写:
 * <pre>
 * "buildVisibility": "menuSandboxOnly"
 * </pre>
 * 行为: 非沙盒 / 非编辑器状态下不出现在右下角的建筑选择器里, 其它界面 (图鉴 / 蓝图 / 科技树) 正常显示,
 * 也不影响实际放置逻辑。<p>
 * 实现方式: {@link BuildVisibility#visible()} 永远返回 true (所以 {@code isHidden()} 为 false, 各处照常显示),
 * 真正的隐藏靠原版的 {@code Block.placeablePlayer} —— 这个字段只被
 * {@code PlacementFragment.unlocked()} 读取, 正好只作用于建筑选择器。
 */
public class MenuVisibility{
    /** JSON 里 buildVisibility 可用的取值 */
    public static final String jsonName = "menuSandboxOnly";

    /** 永远"可见"; 是否出现在选择器由 placeablePlayer 控制 */
    public static final BuildVisibility visibility = new BuildVisibility(() -> true);

    protected static final Seq<Block> blocks = new Seq<>();
    protected static boolean collected;
    /** 上一帧选择器是否应当显示这些方块 */
    protected static boolean lastShown = true;

    /** 注册每帧检查; 在模组 init() 里调用 */
    public static void init(){
        Events.run(Trigger.update, MenuVisibility::update);
    }

    protected static void collect(){
        collected = true;
        blocks.clear();

        for(Block block : Vars.content.blocks()){
            if(block.buildVisibility == visibility){
                blocks.add(block);
            }
        }

        if(blocks.size > 0){
            Log.info("[menu-visibility] @ 个方块使用 @", blocks.size, jsonName);
        }
    }

    public static void update(){
        if(Vars.state == null) return;

        if(!collected) collect();

        //非沙盒 / 非编辑器时才隐藏
        boolean shown = !Vars.state.isGame() || Vars.state.rules.editor || Vars.state.rules.infiniteResources;

        if(shown == lastShown) return;
        lastShown = shown;

        for(Block block : blocks){
            block.placeablePlayer = shown;
        }

        Log.info("[menu-visibility] 建筑选择器显示=@ (@ 个方块)", shown, blocks.size);
    }
}
