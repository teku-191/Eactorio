package momijiLib.content;

import arc.Core;
import arc.Events;
import arc.graphics.Camera;
import arc.math.geom.Point2;
import arc.struct.IntSet;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Groups;
import mindustry.gen.Player;
import mindustry.gen.Unit;
import mindustry.input.Binding;
import mindustry.input.MobileInput;
import mindustry.input.PlaceMode;
import mindustry.world.Block;
import mindustry.world.Build;
import mindustry.world.Tile;

import java.util.Iterator;

import static mindustry.Vars.*;

/**
 * 让"未解锁科技的废墟"也能像原版一样被修复.
 *
 * <p>原版有两条修复路径, 都会检查方块是否已解锁:</p>
 * <ul>
 *     <li>单点: {@code InputHandler.canRepairDerelict()} 里的 {@code tile.build.block.unlockedNowHost()};</li>
 *     <li>区域: 同上, 所以框选时连四角角标都不会给未解锁的废墟画.</li>
 * </ul>
 *
 * <p>但后续流程并不检查解锁: {@code tryRepairDerelict()} 只是给玩家的单位
 * {@code addBuild(new BuildPlan(...))}, 之后由 {@code BuilderComp} 在执行时再判断一次
 * {@code allowBuildCurrent} —— 那里同样是 {@code block.unlockedNowHost()}.</p>
 *
 * <p>所以这里的做法是: 在"鼠标悬停 / 框选 / 有待执行的修复计划"这三种情况下, 把对应方块的
 * {@code alwaysUnlocked} 临时置 true, 让原版的两处检查通过, 从而复用原版完整的行为:
 * 单击/点按修复、区域框选与四角角标、待修复时上方的方块虚影、建造暂停时不执行
 * ({@code BuilderComp.updateBuilding}), 暂停解除后继续、按单位建造范围/移动执行,
 * 以及"只有具备建造能力的单位才会真正执行". 方块从这些状态里消失(且没有待执行计划)时立即还原.</p>
 *
 * <p>用 {@code alwaysUnlocked} 而不是 {@code unlocked} 是为了还原安全: 即使玩家在这期间真的研究出了
 * 这个方块, 把 {@code alwaysUnlocked} 改回 false 也不会把已经解锁的内容重新锁上.</p>
 *
 * @since 2026-12-02
 * @author teku191, deepseek-flash
 */
public final class DerelictRepair{

    /** 被我们临时置为 alwaysUnlocked 的方块. */
    private static final ObjectSet<Block> unlockedByUs = new ObjectSet<>();
    /** 本帧需要的方块. */
    private static final ObjectSet<Block> needed = new ObjectSet<>();
    /** 上一帧需要的方块 (延迟一帧还原, 避开"松开框选"那一帧的调用顺序问题). */
    private static final ObjectSet<Block> neededPrev = new ObjectSet<>();

    /** 临时压掉 placeablePlayer 之前的原值, 还原时用. */
    private static final ObjectMap<Block, Boolean> placeableBefore = new ObjectMap<>();

    /** 框选起点(格); hasStart 为 false 时无效. */
    private static int selectStartX = -1, selectStartY = -1;
    private static boolean hasStart = false;
    private static boolean wasSelecting = false;

    /** 上一帧框选命中的废墟数 / 视野兜底命中的废墟数, 用于松开时打一条日志. */
    private static int lastAreaHits = 0, lastVisibleHits = 0;
    /** 松开框选时自己补加的修复计划数. */
    private static int lastPlansAdded = 0;

    private DerelictRepair(){
    }

    /** 注册每帧检查. 必须在 {@code Mod.init()} 里调用一次. 无头服务器也要注册 (服务器侧同步). */
    public static void install(){
        Events.run(EventType.Trigger.update, DerelictRepair::update);

        Log.info("[MomijiLib] 已启用未解锁废墟的修复兼容 (复用原版修复流程).");
    }

    private static void update(){
        if(!state.isGame()){
            restoreAll();
            wasSelecting = false;
            hasStart = false;
            return;
        }

        needed.clear();

        //服务器侧(单机/房主/独立服务器): 客户端会把修复计划同步到服务器端单位的 plans 里
        //(NetServer.clientSnapshot), 所以服务器可以自己推断要解锁哪些方块.
        //非房主玩家的本地解锁只作用于自己的客户端, 服务器端仍认为方块是锁着的,
        //服务器端 BuilderComp 的 allowBuildCurrent 会把他们的修复计划丢掉 —— 这里补上.
        if(!net.client() && !state.rules.editor && state.rules.derelictRepair){
            collectServerPlans();
        }

        boolean released = false;

        //客户端侧: 无头服务器没有输入, 跳过
        if(!headless){
            Player player = Vars.player;
            Unit unit = player == null ? null : player.unit();

            //只有具备建造能力的单位才参与(和原版"修复需要建造单位"一致)
            boolean canBuild = player != null && !player.dead() && unit != null && unit.canBuild()
                && player.team() != Team.derelict && !state.rules.editor && state.rules.derelictRepair;

            //框选状态:
            // - 桌面端: 按住 B (isRebuildSelecting() / keyDown);
            // - 移动端: 原版是"蓝图模式里拖一个重建框", MobileInput.mode == rebuildSelect 才表示正在拖框.
            //   注意移动端的 isRebuildSelecting() 返回的是 rebuildMode 那个"重建模式"开关,
            //   开关开着一整段时间它都是 true —— 不能拿它当"正在框选": 否则起点会记在按开关那一刻,
            //   而且永远等不到"松开框选"的那一帧.
            MobileInput mobileInput = mobile && control.input instanceof MobileInput mi ? mi : null;

            boolean selecting;
            if(mobileInput != null){
                selecting = mobileInput.mode == PlaceMode.rebuildSelect;
            }else{
                selecting = control.input.isRebuildSelecting() || Core.input.keyDown(Binding.rebuildSelect);
            }
            released = !selecting && wasSelecting;

            if(selecting && !wasSelecting){
                selectStartX = mouseTileX();
                selectStartY = mouseTileY();
                hasStart = true;
                lastAreaHits = lastVisibleHits = lastPlansAdded = 0;
            }
            wasSelecting = selecting;

            //移动端的框: 用原版 MobileInput 里维护的 lineStart/lastLine (和原版画出来的框/rebuildArea 用的完全一致).
            //松开后(mode 变回 none)这两个字段仍是最后一次拖框的起终点, 所以"松开"那一帧还能用来补计划.
            if(mobileInput != null && (selecting || released)){
                selectStartX = mobileInput.lineStartX;
                selectStartY = mobileInput.lineStartY;
            }

            if(canBuild){
                //1. 鼠标/手指下的废墟: 让原版 canRepairDerelict() 通过, 单击就能修.
                //加 !Core.scene.hasMouse(): 鼠标一移到 UI 上就停止临时解锁, 这样打开蓝图列表/图鉴时
                //看到的就是正常的锁定状态(蓝图列表的过滤用的是 unlockedNow(), 不含 placeablePlayer).
                Tile hover = Core.scene.hasMouse() ? null : tileAtMouse();
                if(hover != null && repairable(hover.build, player)){
                    needed.add(hover.build.block);
                }

                //2. 正在框选: 框内所有可修废墟, 让原版画四角角标
                if(selecting){
                    lastAreaHits = hasStart ? collectArea(selectStartX, selectStartY,
                        mobileInput != null ? mobileInput.lastLineX : mouseTileX(),
                        mobileInput != null ? mobileInput.lastLineY : mouseTileY(), player) : 0;

                    //兜底: 框内有废墟但一个都没命中时(比如起点在 UI 上/地图外, 或框选状态没跟踪上),
                    //退化成"解锁当前视野里的所有可修废墟" —— 修复范围仍由原版的框决定, 这里只是让判定通过
                    if(lastAreaHits == 0){
                        lastVisibleHits = collectVisible(player);
                    }
                }else if(released && hasStart){
                    //3. 松开框选: 自己把框内的修复计划补一遍.
                    //原版 tryRepairDerelict() 用的是 Build.validPlace, 里面带 checkNoUnitOverlap:
                    //废墟旁边站着单位时会被直接跳过(日志里"框内命中"比实际废墟少就是这个原因).
                    //这里只做废墟/规则检查就入队, 单位重叠/黑暗等到交给 BuilderComp 自己再校验:
                    //它用 validPlaceIgnoreUnits, 且遇到单位重叠时会把计划转到队尾等下一轮, 不会丢.
                    lastPlansAdded = addAreaPlans(selectStartX, selectStartY,
                        mobileInput != null ? mobileInput.lastLineX : mouseTileX(),
                        mobileInput != null ? mobileInput.lastLineY : mouseTileY(), player, unit);
                }

                //4. 还有待执行的修复计划(未解锁的): 保持解锁, 否则 BuilderComp 会丢弃它们.
                //注意这里不能写成 !plan.block.unlockedNowHost() —— 方块被我们临时解锁后 unlockedNowHost() 就是 true,
                //会导致它从 needed 里消失、被还原成锁定, 下一帧又被加回来, 在锁定/解锁之间来回抖;
                //而 BuilderComp 在锁定那一帧会直接 plans.removeFirst() 把计划丢掉.
                //所以判断条件是"这个方块是我们临时解锁的, 或者它本来就锁着".
                for(BuildPlan plan : unit.plans){
                    if(plan.block != null && (unlockedByUs.contains(plan.block) || !plan.block.unlockedNowHost())){
                        needed.add(plan.block);
                    }
                }

                //5. 移动端没有悬停: 点按那一帧补一条修复计划(原版此时还看不到解锁状态)
                if(mobile && Core.input.justTouched() && !Core.scene.hasMouse()){
                    Tile tapped = tileAtMouse();
                    if(tapped != null && repairable(tapped.build, player)){
                        Block block = tapped.build.block;
                        if(!block.unlockedNowHost()){
                            needed.add(block);
                            unit.addBuild(new BuildPlan(tapped.build.tileX(), tapped.build.tileY(), tapped.build.rotation, block, tapped.build.config()));
                        }
                    }
                }
            }
        }

        applyUnlocks();

        if(released){
            Log.info("[MomijiLib] 框选修复: 框内命中 @ 个废墟, 视野兜底命中 @ 个, 补加修复计划 @ 个, 需解锁 @ 个方块.",
                lastAreaHits, lastVisibleHits, lastPlansAdded, needed.size);
            selectStartX = selectStartY = -1;
            hasStart = false;
        }
    }

    //region 区域

    /** @return 框内命中的废墟数量. */
    private static int collectArea(int x1, int y1, int x2, int y2, Player player){
        int minX = Math.max(0, Math.min(x1, x2)), maxX = Math.min(world.width() - 1, Math.max(x1, x2));
        int minY = Math.max(0, Math.min(y1, y2)), maxY = Math.min(world.height() - 1, Math.max(y1, y2));

        if(minX > maxX || minY > maxY) return 0;

        IntSet visited = new IntSet();
        int hits = 0;

        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                Tile tile = world.tileBuilding(x, y);
                if(tile == null || tile.build == null) continue;

                Building build = tile.build;
                //多格方块只处理一次
                if(!visited.add(Point2.pack(build.tileX(), build.tileY()))) continue;

                if(repairable(build, player)){
                    needed.add(build.block);
                    hits++;
                }
            }
        }

        return hits;
    }

    /** 兜底: 视野内的所有可修废墟. @return 命中数量. */
    private static int collectVisible(Player player){
        Camera cam = Core.camera;
        float halfW = cam.width / 2f + tilesize * 2f;
        float halfH = cam.height / 2f + tilesize * 2f;

        int hits = 0;

        for(Building build : Groups.build){
            if(build == null || build.team != Team.derelict) continue;
            if(Math.abs(build.x - cam.position.x) > halfW || Math.abs(build.y - cam.position.y) > halfH) continue;

            if(repairable(build, player)){
                needed.add(build.block);
                hits++;
            }
        }

        return hits;
    }

    /**
     * 松开框选时自己把框内的修复计划补一遍.
     *
     * <p>原版 {@code tryRepairDerelict()} 走 {@code canRepairDerelict()}, 里面是完整的
     * {@code Build.validPlace} (含 {@code checkNoUnitOverlap}) —— 废墟旁边站着单位时会被直接跳过,
     * 这就是"框内有废墟却漏修"的来源. 这里只做废墟/规则检查就入队, 单位重叠/黑暗/核心范围等
     * 交给 {@code BuilderComp.update()} 再校验: 它用的是 {@code validPlaceIgnoreUnits},
     * 并且遇到单位重叠时会把计划转到队尾等下一轮, 不会丢.</p>
     *
     * @return 补加的计划数
     */
    private static int addAreaPlans(int x1, int y1, int x2, int y2, Player player, Unit unit){
        if(player.team() == Team.derelict || state.rules.editor || !state.rules.derelictRepair) return 0;

        int minX = Math.max(0, Math.min(x1, x2)), maxX = Math.min(world.width() - 1, Math.max(x1, x2));
        int minY = Math.max(0, Math.min(y1, y2)), maxY = Math.min(world.height() - 1, Math.max(y1, y2));

        if(minX > maxX || minY > maxY) return 0;

        IntSet visited = new IntSet();
        int added = 0;

        for(int x = minX; x <= maxX; x++){
            for(int y = minY; y <= maxY; y++){
                Tile tile = world.tileBuilding(x, y);
                if(tile == null || tile.build == null) continue;

                Building build = tile.build;
                if(build.team != Team.derelict) continue;
                if(!visited.add(Point2.pack(build.tileX(), build.tileY()))) continue;

                Block block = build.block;
                if(block == null || !block.allowDerelictRepair) continue;

                needed.add(block);
                unit.addBuild(new BuildPlan(build.tileX(), build.tileY(), build.rotation, block, build.config()));
                added++;
            }
        }

        return added;
    }

    /**
     * 服务器侧: 扫描所有单位计划里的"废墟修复"目标并保持对应方块解锁.
     *
     * <p>客户端通过 {@code clientSnapshot} 把修复计划同步到服务器端单位
     * ({@code NetServer.clientSnapshot} 里的 {@code player.unit().plans().addLast(req)}),
     * 所以服务器不需要额外协议就能知道每个玩家想修哪些废墟.</p>
     *
     * <p>时机: 收包挂在 {@code Trigger.update} 上且注册得比模组早, 而本方法也跑在
     * {@code Trigger.update} 里、早于 {@code Logic.updateEntities()} 的
     * {@code Groups.unit.update()} → 解锁一定发生在服务器端 {@code BuilderComp} 消费计划之前.</p>
     */
    private static void collectServerPlans(){
        for(Unit unit : Groups.unit){
            if(unit == null || unit.plans == null) continue;

            for(BuildPlan plan : unit.plans){
                if(plan == null || plan.block == null || plan.breaking) continue;

                Tile tile = world.tile(plan.x, plan.y);
                if(tile == null || tile.build == null) continue;
                if(tile.build.team != Team.derelict) continue;
                if(tile.block() != plan.block) continue;
                if(!plan.block.allowDerelictRepair) continue;

                needed.add(plan.block);
            }
        }
    }

    //endregion

    //region 判定

    /** 和原版 {@code canRepairDerelict()} 的条件一致, 但不看科技解锁. */
    private static boolean repairable(@Nullable Building build, Player player){
        if(build == null || player == null) return false;
        if(build.team != Team.derelict) return false;
        if(player.team() == Team.derelict) return false;

        Block block = build.block;
        if(block == null || !block.allowDerelictRepair) return false;

        return Build.validPlace(block, player.team(), build.tileX(), build.tileY(), build.rotation);
    }

    //endregion

    //region 临时解锁

    private static void applyUnlocks(){
        for(Block block : needed){
            if(!block.alwaysUnlocked && !block.unlockedNowHost()){
                block.alwaysUnlocked = true;

                //临时解锁期间别让它出现在建造栏里.
                //placeablePlayer 在原版里只被 PlacementFragment.unlocked() 读取(只影响建筑选择器),
                //Build.validPlace / BuilderComp 都不看它, 所以不会影响修复计划本身.
                placeableBefore.put(block, block.placeablePlayer);
                block.placeablePlayer = false;

                unlockedByUs.add(block);
            }
        }

        //不在本帧/上一帧的需要的方块, 还原
        for(Iterator<Block> it = unlockedByUs.iterator(); it.hasNext();){
            Block block = it.next();
            if(!needed.contains(block) && !neededPrev.contains(block)){
                restore(block);
                it.remove();
            }
        }

        neededPrev.clear();
        neededPrev.addAll(needed);
    }

    private static void restoreAll(){
        for(Block block : unlockedByUs){
            restore(block);
        }
        unlockedByUs.clear();
        placeableBefore.clear();
        needed.clear();
        neededPrev.clear();
    }

    /** 还原单个方块: 解锁状态 + 建造栏可见性. */
    private static void restore(Block block){
        block.alwaysUnlocked = false;
        Boolean before = placeableBefore.remove(block);
        block.placeablePlayer = before == null || before;
    }

    //endregion

    //region 工具

    private static @Nullable Tile tileAtMouse(){
        return world.tileWorld(Core.input.mouseWorldX(), Core.input.mouseWorldY());
    }

    private static int mouseTileX(){
        return World.toTile(Core.input.mouseWorldX());
    }

    private static int mouseTileY(){
        return World.toTile(Core.input.mouseWorldY());
    }

    //endregion
}
