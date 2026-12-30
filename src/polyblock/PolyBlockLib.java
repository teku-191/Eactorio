/* 作者: teku191, deepseek-flash */
package polyblock;

import arc.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.entities.units.*;
import mindustry.game.EventType.*;
import mindustry.gen.*;
import mindustry.mod.*;
import mindustry.world.*;
import mindustry.world.blocks.*;

import static mindustry.Vars.*;

/**
 * PolyBlockLib：异形方块前置库。
 *
 * <p>把非方形方块拆成「1 个 1x1 主方块 + N 个 1x1 附属方块」，
 * 形状由 {@link polyblock.shape.ShapeConfig} 从字符串解析。</p>
 *
 * <p>本类不是 Mod 入口，由宿主模组在 {@code loadContent()} 里调用 {@link #load()}、
 * 在 {@code init()} 里调用 {@link #init()}。</p>
 */
public final class PolyBlockLib{
    /** 所有异形方块共用的附属方块（1x1）。 */
    public static PolyLink link;
    /** 施工/拆除期占位方块（1x1）。 */
    public static PolyPlaceholder placeholder;

    private PolyBlockLib(){
    }

    /**
     * 注册内容。必须早于任何 {@code content/blocks/*.json} 被解析，
     * 所以要在宿主模组的 {@code loadContent()} 里第一个调用。
     */
    public static void load(){
        ClassMap.classes.put("PolyBlock", PolyBlock.class);

        link = new PolyLink("poly-link");
        placeholder = new PolyPlaceholder("poly-placeholder");

        Log.info("[poly] 已注册 PolyBlock 类型与共用方块 link=@ placeholder=@", link.id, placeholder.id);
    }

    /** 注册拆除计划重定向与建造覆盖层绘制。由宿主模组在 {@code init()} 里调用。 */
    public static void init(){
        if(headless) return;
        Events.run(Trigger.update, PolyBlockLib::redirectBreakPlans);
        // 必须在地块绘制之后画，否则会被地板/方块盖住；postDraw 在 blocks.drawBlocks() 之后
        Events.run(Trigger.postDraw, PolyBlockLib::drawConstructs);
    }

    /**
     * 建造/拆除期间按包围盒画覆盖层。
     *
     * <p>原版 {@code ConstructBuild.draw()} 把 {@code current.getGeneratedIcons()} 画在
     * <b>核心格</b>上，而我们没有贴图，于是那里会显示一块 32x32 的 error 占位图，
     * 看起来就像"贴图中心在主方块上"。{@link PolyBlock#getGeneratedIcons()} 已经返回空把它关掉，
     * 这里换成按形状绘制的覆盖层。</p>
     */
    private static void drawConstructs(){
        if(Core.camera == null) return;

        for(Building b : Groups.build){
            if(!(b instanceof ConstructBlock.ConstructBuild cb) || !(cb.current instanceof PolyBlock pb)) continue;

            float size = (pb.shapeConfig == null ? 1 : pb.shapeConfig.extent * 2 + 1) * tilesize;
            if(!Core.camera.bounds(Tmp.r1).overlaps(cb.x - size / 2f, cb.y - size / 2f, size, size)) continue;

            pb.drawConstructOverlay(cb);
        }
    }

    /**
     * 把"锁定附属格"的拆除计划原地改写成"锁定主方块"。
     *
     * <p>引擎给附属格生成拆除计划的路径有两处：桌面端的 {@code breakBlock()}（直接塞进单位计划队列）、
     * 移动端的 {@code selectPlans} 预览队列。两处拿到的都是附属格坐标。</p>
     *
     * <p>{@code Trigger.update} 在 {@code Groups.unit.update()} <b>之前</b>触发
     * （见 {@code Logic.update()}），所以在这里改写之后，建造单位从一开始就只会朝主方块走，
     * 不会出现"先去拆附属块、再拆主方块"。</p>
     */
    private static void redirectBreakPlans(){
        if(state == null || state.isMenu() || state.isEditor() || player == null) return;

        Unit unit = player.unit();
        if(unit != null) redirect(unit.plans);

        // 移动端是先预览再确认，计划暂存在 selectPlans 里（public 字段）
        if(mobile && control != null) redirect(control.input.selectPlans);
    }

    /** @return 是否是一条拆除计划（顺带完成坐标改写）。 */
    private static boolean rewrite(BuildPlan plan){
        if(plan == null || !plan.breaking) return false;

        Tile tile = world.tile(plan.x, plan.y);
        if(tile != null && tile.build instanceof PolyLink.LinkBuild lb && lb.core != null && lb.core.isValid()){
            plan.x = lb.core.tileX();
            plan.y = lb.core.tileY();
            plan.block = lb.core.block;
        }

        return true;
    }

    private static void redirect(Queue<BuildPlan> plans){
        if(plans == null) return;

        // 一个主方块只保留一份计划（选区覆盖多个附属格时会重复）
        IntSet seen = new IntSet();

        for(int i = 0; i < plans.size; i++){
            BuildPlan plan = plans.get(i);
            if(!rewrite(plan)) continue;

            if(!seen.add(Point2.pack(plan.x, plan.y))){
                plans.removeIndex(i);
                i--;
            }
        }
    }

    private static void redirect(Seq<BuildPlan> plans){
        if(plans == null) return;

        IntSet seen = new IntSet();

        for(int i = 0; i < plans.size; i++){
            BuildPlan plan = plans.get(i);
            if(!rewrite(plan)) continue;

            if(!seen.add(Point2.pack(plan.x, plan.y))){
                plans.remove(i);
                i--;
            }
        }
    }
}
