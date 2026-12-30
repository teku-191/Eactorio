package momijiLib.input;

import arc.Core;
import arc.Events;
import arc.math.Angles;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.gen.Building;
import mindustry.input.Binding;
import mindustry.input.InputHandler;
import mindustry.input.MobileInput;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.ChainedBuilding;

/**
 * 修正原版"线路放置"把世界方块的朝向写进玩家规划的问题.<p>
 *
 * <h3>现象</h3>
 * 长按拖拽放线时, 把手指/鼠标移到一条已有<b>传送带/管道</b>(实现了 {@link ChainedBuilding} 的方块,
 * 即 普通传送带 / 钛传送带 / 装甲传送带 / 各种管道)上, 规划里<b>末端</b>那一格的朝向会变成那条
 * 传送带的朝向. 与"正在放什么方块"无关 —— 任何可旋转方块都会被带偏, 这正好说明污染源在
 * "读世界方块", 而不在"写入的那个方块"里; 也只有这些方块会触发, 因为只有它们实现了
 * {@link ChainedBuilding}.
 *
 * <h3>根因(两处, 都在 {@code mindustry.input.InputHandler} 里)</h3>
 * <ol>
 *   <li><b>世界状态泄漏进规划</b> —— {@code InputHandler.iterateLine()} 末尾:
 * <pre>
 * if(points.size &gt; 1 &amp;&amp; end instanceof ChainedBuilding){
 *     Point2 secondToLast = points.get(points.size - 2);
 *     if(!(world.build(secondToLast.x, secondToLast.y) instanceof ChainedBuilding)){
 *         endRotation = end.rotation;      // &lt;-- end = world.build(endX, endY)
 *     }
 * }
 * </pre>
 * 之后的循环里, 最后一个点没有 next, 于是 {@code result = endRotation}, 即把<b>世界方块的
 * rotation 直接拷进了 BuildPlan</b>.</li>
 *   <li><b>跨调用状态污染</b> —— {@code InputHandler.updateLine()} 里
 *       {@code iterateLine(x1, y1, x2, y2, l -&gt; { rotation = l.rotation; ... })}:
 *       每帧把所有点的朝向依次写回共享字段 {@code rotation}, 最终值就是末格的朝向. 末端被
 *       第 1 条污染后, {@code rotation} 也跟着变, 并在拖拽结束后继续影响后续单点放置.</li>
 * </ol>
 *
 * <h3>关键细节: 这两个格子不是同一个</h3>
 * {@code endX,endY} 是<b>手势真正指的格子</b>; 而 {@code points} 已经被
 * {@code Placement.normalizeLine()} 吸附成直线(末点的 y 被拉回起点的 y).
 * 所以手指不在那一行/列上时, 原版读到的是<b>旁边那条</b>传送带 —— 表现就是"末格明明是空地,
 * 朝向却在乱跳". 因此判断"是否被污染"必须查手势格, 判断"要不要丢弃末格"才查计划末格.
 *
 * <h3>为什么原版要这么写</h3>
 * 末端那格已经有一条同款传送带时, "复制它的朝向"会让这块规划变成 {@code validPlace()}
 * 不通过(同方块同朝向), 从而<b>不放置</b>它 —— 这样"把新线路接到已有传送带上"时不会把
 * 那条传送带原地转个方向. 这个效果是需要的, 所以本修正<b>保留</b>"末端不放置"的语义,
 * 只是换一种实现: 末端本来就是同一个方块时, 直接把那条计划从 {@code linePlans} 里去掉.
 *
 * <h3>实现方式</h3>
 * 不替换 {@code Vars.control.input}, 而是挂一个 {@link Trigger#draw} 监听器:
 * {@code Renderer.draw()} 先 {@code Events.fire(Trigger.draw)}(第 328 行) 再
 * {@code overlays::drawBottom}(第 401 行) 绘制 {@code linePlans}, 所以在这里改完当帧就画对了;
 * 松手时 {@code flushSelectPlans(linePlans)} 用的也是这份数据. 不接管输入处理器, 因此不会被
 * MindustryX / 摇杆类模组(例如 {@code JoystickMobileInput})替换掉而失效.
 *
 * @author teku191, deepseek-flash
 * @see InputHandler
 * @see MobileInput
 * @since 2026-12-07
 */
public final class LinePlacementFix{
    /** 修正的修订号, 会打印在安装日志里, 方便确认装的是哪一版. */
    public static final String REV = "rev5";

    /** 是否启用修正. 关掉即恢复原版行为. */
    public static boolean enabled = true;

    /** 是否打印诊断日志(排查完可关掉). */
    public static boolean diagnostic = true;

    private static int diagLeft = 400;
    private static String diagKey = "";
    private static int beat;

    private static boolean installed;

    private LinePlacementFix(){
    }

    /** 挂上 {@link Trigger#draw} 钩子. 可以在 {@code Mod.init()} 里调用. */
    public static void install(){
        if(installed) return;
        installed = true;

        if(Vars.headless){
            Log.info("[MomijiLib] 线路放置修正 @: 无头模式, 跳过.", REV);
            return;
        }

        Events.run(Trigger.draw, LinePlacementFix::beforeDraw);
        Log.info("[MomijiLib] 线路放置修正 @ 已挂载 (Trigger.draw 钩子); 当前输入处理器=@.",
            REV, Vars.control == null || Vars.control.input == null ? "null" : Vars.control.input.getClass().getName());
    }

    public static boolean isInstalled(){
        return installed;
    }

    private static void beforeDraw(){
        if(!enabled) return;

        try{
            heartbeat();
            fixPlans();
        }catch(Throwable t){
            enabled = false;
            Log.err("[MomijiLib] 线路放置修正 @ 抛出异常, 已自动关闭(其它功能不受影响).", REV, t);
        }
    }

    private static void fixPlans(){
        if(Vars.state == null || !Vars.state.isGame()) return;
        if(Vars.player == null || Vars.player.dead()) return;

        InputHandler input = Vars.control == null ? null : Vars.control.input;
        if(input == null || input.block == null) return;

        Seq<BuildPlan> plans = input.linePlans;
        if(plans.size < 2) return;

        BuildPlan first = plans.first(), last = plans.peek();
        if(first == null || last == null || last.breaking || last.block == null) return;

        //原版只在"按线方向算朝向"这条分支里才会用 endRotation
        if(!(!input.overrideLineRotation || isDiagonal(input))) return;
        if(!Vars.mobile && input.block.ignoreLineRotation) return;

        //手势真正指的格子(原版 endRotation 读的就是它)
        Tile rawEnd = rawEndTile(input);
        if(rawEnd == null) return;

        Building palm = Vars.world.build(rawEnd.x, rawEnd.y);
        if(!(palm instanceof ChainedBuilding)) return;

        BuildPlan prev = plans.get(plans.size - 2);
        if(Vars.world.build(prev.x, prev.y) instanceof ChainedBuilding) return;

        int natural = naturalRotation(input, first, prev, last, rawEnd.x, rawEnd.y);
        if(natural < 0 || natural > 3) return;

        //只有"计划末格本来就是这个方块"才需要丢弃末格(否则那是块空地, 该正常放下去)
        Building under = Vars.world.build(last.x, last.y);
        boolean pop = last.block == input.block && under != null && under.block == input.block;

        //修掉 updateLine 里 rotation = l.rotation 带出来的跨调用污染
        input.rotation = natural;

        if(pop){
            plans.pop();
        }else{
            last.rotation = natural;
        }

        diag(pop ? "已修正(丢弃末格)" : "已修正(只改朝向)", input, first, last, palm, under, rawEnd, natural, pop);
    }

    /** 手势真正指向的格子. 移动端用 {@code MobileInput.lastLineX/Y}(updateLine 的实参), 其余用鼠标格. */
    private static Tile rawEndTile(InputHandler input){
        if(input instanceof MobileInput mobile){
            return Vars.world.tile(mobile.lastLineX, mobile.lastLineY);
        }

        int x = (int)(Core.input.mouseWorldX() / Vars.tilesize);
        int y = (int)(Core.input.mouseWorldY() / Vars.tilesize);
        return Vars.world.tile(x, y);
    }

    private static boolean isDiagonal(InputHandler input){
        boolean diagonal = Core.input.keyDown(Binding.diagonalPlacement);

        if(Core.settings.getBool("swapdiagonal") && Vars.mobile){
            diagonal = !diagonal;
        }
        if(input.block != null && input.block.swapDiagonalPlacement){
            diagonal = !diagonal;
        }

        return diagonal;
    }

    /**
     * 还原原版在没有 endRotation 时会算出来的朝向, 逻辑照着 {@code InputHandler.iterateLine()} 抄:
     * 传送带类取"倒数第二个点 -&gt; 末点"的方向; 其它方块取"起点 -&gt; 手势终点"的角度.
     */
    private static int naturalRotation(InputHandler input, BuildPlan first, BuildPlan prev, BuildPlan last, int endX, int endY){
        Block block = input.block;

        if(block.conveyorPlacement){
            int dir = Tile.relativeTo(prev.x, prev.y, last.x, last.y);
            if(dir != -1) return dir;
        }

        if(first.x == endX && first.y == endY) return input.rotation;

        return ((int)((Angles.angle(first.x, first.y, endX, endY) + 45f) / 90f)) % 4;
    }

    /** 拖拽过程中每 40 帧打一行状态, 便于确认修正在这一帧看到了什么. */
    private static void heartbeat(){
        if(!diagnostic || diagLeft <= 0) return;
        if(Vars.state == null || !Vars.state.isGame() || Vars.control == null) return;

        InputHandler input = Vars.control.input;
        if(input == null || input.linePlans.isEmpty()) return;

        if(++beat % 40 != 0) return;
        diagLeft--;

        BuildPlan last = input.linePlans.peek();
        Tile rawEnd = rawEndTile(input);
        Building palm = rawEnd == null ? null : Vars.world.build(rawEnd.x, rawEnd.y);

        Log.info("[MomijiLib] 线路心跳: input=@ 放=@ 共@格 | 计划末格=@,@ rot=@ | 手势格=@,@ 下方=@ rot=@",
            input.getClass().getSimpleName(), input.block == null ? "-" : input.block.name, input.linePlans.size,
            last == null ? -1 : last.x, last == null ? -1 : last.y, last == null ? -1 : last.rotation,
            rawEnd == null ? -1 : rawEnd.x, rawEnd == null ? -1 : rawEnd.y,
            palm == null ? "-" : palm.block.name, palm == null ? -1 : palm.rotation);
    }

    /** 打一行诊断日志(同一组数值只打一次, 总量有上限). */
    private static void diag(String reason, InputHandler input, BuildPlan first, BuildPlan last, Building palm, Building under, Tile rawEnd, int natural, boolean dropped){
        if(!diagnostic || diagLeft <= 0) return;

        String key = reason + '|' + last.x + ',' + last.y + '|' + last.rotation + '|' + (palm == null ? "-" : palm.block.name + palm.rotation);
        if(key.equals(diagKey)) return;
        diagKey = key;
        diagLeft--;

        Log.info("[MomijiLib] 线路诊断[@]: 放=@ 计划=@ rot=@ 应为=@ | 计划末格=@,@ 其下方=@ | 手势格=@,@ 其下方=@ rot=@ | 起点=@,@ 共@格 dropped=@",
            reason,
            input.block.name, last.block.name, last.rotation, natural,
            last.x, last.y, under == null ? "-" : under.block.name,
            rawEnd.x, rawEnd.y, palm == null ? "-" : palm.block.name, palm == null ? -1 : palm.rotation,
            first.x, first.y, input.linePlans.size, dropped);
    }
}
