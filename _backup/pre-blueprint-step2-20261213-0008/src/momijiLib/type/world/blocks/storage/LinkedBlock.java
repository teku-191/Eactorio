package momijiLib.type.world.blocks.storage;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Lines;
import arc.graphics.g2d.TextureRegion;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.struct.EnumSet;
import arc.struct.IntSet;
import arc.struct.Queue;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Time;
import arc.util.io.Writes;
import mindustry.entities.Effect;
import mindustry.game.EventType;
import mindustry.gen.Building;
import mindustry.gen.Unit;
import mindustry.type.Item;
import mindustry.type.Liquid;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.TileBitmask;
import mindustry.world.blocks.liquid.LiquidRouter;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.world.blocks.storage.StorageBlock;
import mindustry.world.meta.BlockFlag;
import mindustry.world.meta.BlockGroup;
import mindustry.world.meta.Env;
import mindustry.world.modules.ItemModule;
import momijiLib.UnstableContent;
import momijiLib.io.LinkedGroupSave;

import static mindustry.Vars.content;
import static mindustry.Vars.headless;
import static mindustry.Vars.state;
import static mindustry.Vars.tilesize;
import static mindustry.Vars.world;

/**
 * 相邻同类建筑之间共享物品库存的基类, 可附加路由器式液体输出.<p>
 * 物品: 相邻同类建筑自动连接成共享组, 容量叠加, 拆除时按比例分配.<br>
 * 液体: 独立于组, 每个建筑单独存储, 由 {@link #outputLiquids} 控制输出行为.
 *
 * @author Momiji142857
 * @see StorageBlock
 * @see LiquidRouter
 * @since 2026-07-14
 */
public class LinkedBlock extends Block{
    /**
     * 点击方块时整组闪烁的特效。<p>
     * 由下面的静态监听器在本地客户端触发, 不发包、不同步, 所以别的玩家看不到。<p>
     * 用 Effect 而不是方块自己的 draw: 这类方块开了 drawCached, draw() 不会被调用。
     * data 是一个 float[], 存的是组内每一格的世界坐标 (x, y, x, y, ...);
     * e.rotation 借位存方块尺寸 (和原版 Fx.placeBlock 的做法一致)。
     */
    public static final Effect groupFlash = new Effect(180f, e -> {
        if(!(e.data instanceof float[] pts)) return;

        float t = e.fin();
        //前 15% 强闪一下, 之后变成呼吸式的轮廓慢慢淡出
        float flash = t < 0.15f ? 1f - t / 0.15f : 0f;
        float pulse = 0.65f + 0.35f * Mathf.absin(Time.time * 0.05f, 1f, 1f);

        Draw.color(e.color);
        Draw.alpha(Math.max(flash, (1f - t) * pulse));

        //线宽会随强闪变粗, 这里把半径减掉半个线宽, 保证外沿始终正好贴着方块边界, 不会向外长
        float stroke = 2f + flash * 3f;
        Lines.stroke(stroke);

        for(int i = 0; i < pts.length; i += 2){
            //e.rotation 里借位存方块尺寸, 和原版 Fx.placeBlock 的做法一致
            Lines.square(pts[i], pts[i + 1], tilesize / 2f * e.rotation - stroke / 2f);
        }

        Draw.reset();
    });

    static{
        //点击任意方块时, 如果是本类方块就让整组闪一下。
        //用 TapEvent 而不是 Building.tapped(): 后者对敌对阵营的建筑不会被调用(interactable 判定),
        //而 TapEvent 由 Call.tileTap 在客户端无条件触发。headless 下不注册实际效果。
        Events.on(EventType.TapEvent.class, event -> {
            if(headless || event.tile == null) return;

            if(event.tile.build instanceof LinkedBuild build){
                build.flashGroup();
            }
        });
    }

    /** 启用液体输出, 需同时设置 {@link #outputsLiquid} 为 true */
    public boolean outputLiquids = true;
    /** 仅向同类建筑输出液体 (outputLiquids 为 true 时生效) */
    public boolean linkLiquids = true;

    /** 单个共享组最多包含多少个方块; 0 表示不限制. JSON 里写 "linkLimit": 4 */
    public int linkLimit = 0;

    /** 是否允许整组接入同队核心: 库存并入核心池, 并为核心按组大小扩容. JSON 里写 "coreLink": true */
    public boolean coreLink = false;

    /**
     * 标记为不稳定内容: 设置里没打开开关时不会出现在建造菜单。<p>
     * 推荐直接在 JSON 里写原版字段 {@code "buildVisibility": "unstable"};
     * 这个布尔值只是等价的简写, 出于兼容保留。
     */
    public boolean unstable = false;

    /** 是否启用自动拼接贴图 (47 格 blob autotile, 由相邻同类方块决定画哪一张) */
    public boolean autotile = false;
    /** 阵营色图层是否也自动拼接, 需要 @-team-autotile 图集 */
    public boolean teamAutotile = false;
    /** 是否按共享组拼接: true 时只有同一组的相邻方块才会连成一片, 不同组之间会画出边 */
    public boolean autotileByGroup = false;
    /** 拼接分组: 相邻且同组的方块才会拼接; 为 null 时只和同种方块拼接 (Java 里用) */
    public @Nullable Block autotileGroup;
    /** 拼接分组名 (JSON 里用): 填另一个方块的名字即可让两者互相拼接 */
    public @Nullable String autotileGroupName;
    /** 47 张拼接贴图, 下标由 {@link TileBitmask#values} 从八方向位掩码映射得到 */
    protected TextureRegion[] autotileRegions;
    /** 47 张阵营色拼接贴图, 与 autotileRegions 用同一套下标 */
    protected @Nullable TextureRegion[] teamAutotileRegions;
    /** 调试用: 是否已经打印过首次绘制的日志 */
    protected static boolean loggedDraw = false;

    public LinkedBlock(String name){
        super(name);
        hasItems = true;
        hasLiquids = true;
        solid = true;
        update = true;
        sync = true;
        destructible = true;
        separateItemCapacity = true;
        group = BlockGroup.transportation;
        flags = EnumSet.of(BlockFlag.storage);
        allowResupply = true;
        envEnabled = Env.any;
    }

    @Override
    public void load(){
        super.load();

        if(!autotile) return;

        //tile-gen 工具的输出文件名固定是 <原图名>-tiled.png, 所以两个后缀都认
        autotileRegions = loadAutotileRegions(name + "-autotile");
        if(autotileRegions == null) autotileRegions = loadAutotileRegions(name + "-tiled");

        if(autotileRegions == null){
            if(Core.atlas.has(name + "-0")){
                //原生命名方案: name-0 ... name-46 共 47 张独立贴图
                autotileRegions = TileBitmask.load(name);
            }else{
                Log.err("[@] 开启了 autotile, 但既没有 @ 也没有 @-0..@-46, 已禁用自动拼接。图集里现有的 -autotile 贴图: @",
                name, name + "-autotile", name, name, autotileCandidates());
                autotile = false;
                return;
            }
        }

        if(teamAutotile){
            //团队图集同样兼容工具输出
            teamAutotileRegions = loadAutotileRegions(name + "-team-autotile");
            if(teamAutotileRegions == null) teamAutotileRegions = loadAutotileRegions(name + "-team-tiled");

            if(teamAutotileRegions == null){
                Log.err("[@] 开启了 teamAutotile, 但找不到 @, 阵营色层退回普通绘制", name, name + "-team-autotile");
                teamAutotile = false;
            }
        }

        //调试用的加载摘要, 一眼看出哪一块没取到
        Log.info("[@] autotile 已加载: 本体图集=@, 阵营图集=@, 按组拼接=@, 基础 team 贴图(@)=@",
        name,
        autotileRegions != null ? "有" : "无",
        teamAutotileRegions != null ? "有" : "无",
        autotileByGroup ? "是" : "否",
        name + "-team",
        teamRegion.found() ? "有" : "无");
    }

    /** 列出图集里以 -autotile 结尾的贴图名, 仅用于报错时提示命名不一致 */
    protected static String autotileCandidates(){
        var names = new Seq<String>();

        for(var region : Core.atlas.getRegions()){
            if(region.name.endsWith("-autotile") && names.size < 6 && !names.contains(region.name)){
                names.add(region.name);
            }
        }

        return names.isEmpty() ? "无" : names.toString(", ");
    }

    /**
     * 从一张拼接图集里切出 47 张贴图。
     * 支持 12x4 的 384x128 (原版 ImageTileGenerator 输出) 和 7x7 方图。
     *
     * @return 图集不存在或尺寸不合法时返回 null
     */
    protected @Nullable TextureRegion[] loadAutotileRegions(String sheetName){
        if(!Core.atlas.has(sheetName)) return null;

        TextureRegion sheet = Core.atlas.find(sheetName);
        int cols, rows;

        if(sheet.width == sheet.height * 3){
            //12 列 x 4 行, 前 47 格有效
            cols = 12;
            rows = 4;
        }else if(sheet.width == sheet.height && sheet.width % 7 == 0){
            //7 列 x 7 行
            cols = 7;
            rows = 7;
        }else{
            Log.err("[@] 的 @ 尺寸为 @x@, 无法识别 (需要 384x128 的 12x4, 或 7x7 方图)", name, sheetName, sheet.width, sheet.height);
            return null;
        }

        int cw = sheet.width / cols, ch = sheet.height / rows;
        //注意: Arc 的 split() 返回的是 [列][行], 和 libGDX 的 [行][列] 相反
        TextureRegion[][] grid = sheet.split(cw, ch);

        if(grid.length < cols || grid[0].length < rows){
            Log.err("[@] 的 @ 切分后为 @ 列 x @ 行, 不足 @x@", name, sheetName, grid.length, grid[0].length, cols, rows);
            return null;
        }

        var regions = new TextureRegion[47];
        for(int i = 0; i < 47; i++){
            regions[i] = grid[i % cols][i / cols];
        }

        //一格贴图应对应一格方块: 32px = 1x1
        if(cw != size * tilesize * 4){
            Log.warn("[@] 的 @ 每格 @px, 但方块是 @x@ 格 (应为 @px), 显示大小会不匹配",
            name, sheetName, cw, size, size, size * tilesize * 4);
        }

        return regions;
    }

    @Override
    public void init(){
        super.init();

        //标记为不稳定的方块换成"由设置项控制"的可见性
        if(unstable){
            buildVisibility = UnstableContent.visibility;
        }

        //JSON 里用字符串指定分组, 这里解析成方块引用
        if(autotileGroupName != null && !autotileGroupName.isEmpty()){
            autotileGroup = resolveGroup(autotileGroupName);
            if(autotileGroup == null){
                Log.err("[@] 的 autotileGroupName='@' 找不到对应方块 (填同模组的 JSON 文件名即可, 会自动补模组前缀), 将只和同种方块拼接",
                name, autotileGroupName);
            }
        }

        if(autotile){
            //走区块缓存渲染 (只重画变动的格子); drawDynamic 必须关掉, 否则会和 drawCached 各画一次
            drawCached = true;
            drawDynamic = false;
        }

        if(linkLimit > 0 || coreLink){
            Log.info("[@] linkLimit=@, coreLink=@, itemCapacity=@", name, linkLimit, coreLink, itemCapacity);
        }
    }

    /**
     * 按名字找方块。先按内部名找, 再按"模组名-名字"找,
     * 这样 JSON 里直接写同模组的文件名就行 (内部名实际是 {@code 模组名-文件名})。
     */
    protected @Nullable Block resolveGroup(String value){
        Block found = content.block(value);

        if(found == null && minfo.mod != null){
            found = content.block(minfo.mod.name + "-" + value);
        }

        return found;
    }

    /** 实际参与拼接的分组: 没单独指定时就是自己 */
    public Block autotileGroupOf(){
        return autotileGroup == null ? this : autotileGroup;
    }

    @Override
    public boolean outputsItems(){
        return false;
    }

    public class LinkedBuild extends Building{
        /** 共享组组长, 所有组员的 items 都指向组长的模块, 为null时自身为组长 */
        public @Nullable LinkedBuild groupLeader;
        /** 组成员总数, 仅组长的此字段有效 */
        public int groupSize = 1;
        /** 核心接入状态需要重查: 邻接变化/组合并拆分时置真, updateTile 只处理脏的组长 */
        protected boolean linkDirty = true;
        /** 兜底: 即使没置脏, 也每 60 tick 重查一次 */
        protected int linkCheckTimer;
        /** 是否正在被移除, 拆除过程中不能被重新并入任何组 */
        protected boolean removed;
        /** 八方向邻居位掩码, bit i 对应 {@link Geometry#d8} 的第 i 个方向 */
        protected int autotileBits;
        /** 接入的核心; null 表示未接入 */
        public @Nullable CoreBuild linkedCore;
        /** 调试用: 上一次计算出的核心容量, 只在变化时打日志 */
        protected int lastComputedCap = -1;
        /** 调试用: 是否已经打过首次 tick 的日志 */
        protected boolean loggedTick;
        /** 组员写存档时用的空物品池: 共享池只由组长写, 否则读档后每个组员各存一份, 重建 proximity 时会重复求和 */
        private final ItemModule emptyPool = new ItemModule();

        @Override
        public boolean acceptItem(Building source, Item item){
            return items.get(item) < getMaximumAccepted(item);
        }

        @Override
        public int getMaximumAccepted(Item item){
            //接入核心后, 容量完全由核心决定 (核心的容量里已经含了本组的贡献)
            if(linkedCore != null) return linkedCore.getMaximumAccepted(item);

            return (groupLeader == null ? groupSize : groupLeader.groupSize) * itemCapacity;
        }

        @Override
        public void handleItem(Building source, Item item){
            if(linkedCore != null){
                CoreBuild core = linkedCore;
                core.noEffect = true;
                core.handleItem(source, item);
                return;
            }

            super.handleItem(source, item);
        }

        @Override
        public void itemTaken(Item item){
            if(linkedCore != null){
                linkedCore.itemTaken(item);
                return;
            }

            super.itemTaken(item);
        }

        @Override
        public boolean canDump(Building to, Item item){
            //不向同组成员输出物品, 共享同一个物品池, 输出无效
            return to.block != block || !(to instanceof LinkedBuild lb) || lb.team != team || lb.leader() != leader();
        }

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid){
            return outputLiquids && (liquids.current() == liquid || liquids.currentAmount() < 0.2f);
        }

        @Override
        public boolean canDumpLiquid(Building to, Liquid liquid){
            return outputLiquids && (!linkLiquids || to.block == block);
        }

        @Override
        public void onProximityUpdate(){
            super.onProximityUpdate();

            //读档/生成期间不做分组: 方块是一个个读进来的, 此时合并会打乱还没读到的物品。
            //读档结束后由 LinkedBlock.regroupAll() 按位置规范一次, 之后游戏内用增量合并。
            //regroupPending: 读档后的分组被延后了一帧(要等 SaveSlot.current 指向新存档),
            //这段时间里不能让 updateTile/proximity 提前把组并起来.
            if(!world.isGenerating() && !regroupPending && Time.time >= groupingPasteUntil){
                mergeNearby();
                updateCoreLink();
            }

            if(autotile) updateAutotileBits();
        }

        /* ---------------- 规范化分组 ---------------- */

        /** 收集同种、同队、连通的整个块 (不看当前分组边界) */
        Seq<LinkedBuild> collectComponent(LinkedBuild start, @Nullable IntSet visited){
            Seq<LinkedBuild> result = new Seq<>();
            Queue<LinkedBuild> queue = new Queue<>();
            IntSet seen = visited != null ? visited : new IntSet();

            queue.add(start);
            seen.add(start.tile.pos());
            result.add(start);

            while(queue.size > 0){
                LinkedBuild cur = queue.removeFirst();

                for(int i = 0; i < cur.proximity.size; i++){
                    Building other = cur.proximity.get(i);

                    if(!(other instanceof LinkedBuild lb) || lb.block != block || lb.team != team) continue;
                    //正在被拆除的不参与
                    if(lb.removed) continue;

                    if(seen.add(lb.tile.pos())){
                        result.add(lb);
                        queue.add(lb);
                    }
                }
            }

            return result;
        }

        /**
         * 规范分组: 连通块按 {@code tile.pos()} 排序后每 linkLimit 个切一组。<p>
         * 这样分组只由布局决定, 和放置顺序无关——读档、蓝图、复制粘贴都能得到同样的结果。<p>
         * 只有在分组真的变化时才重排物品 (总数守恒), 否则立刻返回。
         */
        void regroup(@Nullable IntSet visited){
            Seq<LinkedBuild> comp = collectComponent(this, visited);
            comp.sort(l -> l.tile.pos());

            int limit = LinkedBlock.this.linkLimit;
            int groupCount = limit <= 0 ? 1 : (comp.size + limit - 1) / limit;

            //先检查现有分组是否已经符合规范, 符合就什么都不做 (避免物品来回搬)
            boolean same = true;

            for(int g = 0; g < groupCount && same; g++){
                int start = limit <= 0 ? 0 : g * limit;
                int end = limit <= 0 ? comp.size : Math.min(comp.size, start + limit);
                LinkedBuild leader = comp.get(start);

                if(leader.groupLeader != null || leader.groupSize != end - start){
                    same = false;
                    break;
                }

                for(int i = start + 1; i < end; i++){
                    if(comp.get(i).groupLeader != leader){
                        same = false;
                        break;
                    }
                }
            }

            if(same) return;

            //接入核心时物品就是核心池, 只能沿用, 不能重新分配
            CoreBuild core = null;
            for(int i = 0; i < comp.size; i++){
                if(comp.get(i).linkedCore != null){
                    core = comp.get(i).linkedCore;
                    break;
                }
            }

            Seq<ItemModule> pools = new Seq<>();

            if(core == null){
                //把连通块里所有不同的池子求和, 再按容量比例分回去
                ItemModule total = new ItemModule();
                Seq<ItemModule> seenPools = new Seq<>();

                for(int i = 0; i < comp.size; i++){
                    ItemModule pool = comp.get(i).items;
                    boolean found = false;
                    for(int j = 0; j < seenPools.size; j++){
                        if(seenPools.get(j) == pool){
                            found = true;
                            break;
                        }
                    }
                    if(!found){
                        seenPools.add(pool);
                        total.add(pool);
                    }
                }

                int totalCap = comp.size * itemCapacity;

                for(int g = 0; g < groupCount; g++){
                    pools.add(new ItemModule());
                }

                int lost = 0;

                for(Item item : content.items()){
                    int amount = total.get(item);
                    if(amount <= 0) continue;

                    int assigned = 0;

                    for(int g = 0; g < groupCount; g++){
                        int start = limit <= 0 ? 0 : g * limit;
                        int end = limit <= 0 ? comp.size : Math.min(comp.size, start + limit);
                        int cap = (end - start) * itemCapacity;
                        int share = (int)((long)amount * cap / totalCap);

                        share = Math.min(share, cap);
                        if(share > 0){
                            pools.get(g).set(item, share);
                            assigned += share;
                        }
                    }

                    //余数补给前面还有空间的组, 保证物品总数不变
                    int remainder = amount - assigned;
                    for(int g = 0; g < groupCount && remainder > 0; g++){
                        int start = limit <= 0 ? 0 : g * limit;
                        int end = limit <= 0 ? comp.size : Math.min(comp.size, start + limit);
                        int cap = (end - start) * itemCapacity;
                        int have = pools.get(g).get(item);
                        int add = Math.min(remainder, Math.max(0, cap - have));
                        if(add > 0){
                            pools.get(g).set(item, have + add);
                            remainder -= add;
                        }
                    }

                    //所有组都塞满后仍有剩余: 说明总物品超过了总容量(通常是 itemCapacity 被调小后读旧档),
                    //这部分只能丢弃, 但必须留痕, 否则玩家只会看到"物品莫名少了".
                    lost += remainder;
                }

                if(lost > 0){
                    Log.warn("[@] 分组重排时丢弃 @ 个物品: 总数超过连通区总容量 (@ 格 x @).",
                        block.name, lost, comp.size, itemCapacity);
                }
            }

            //应用分组
            for(int g = 0; g < groupCount; g++){
                int start = limit <= 0 ? 0 : g * limit;
                int end = limit <= 0 ? comp.size : Math.min(comp.size, start + limit);
                LinkedBuild leader = comp.get(start);
                ItemModule pool = core != null ? core.items : pools.get(g);

                leader.items = pool;
                leader.groupLeader = null;
                leader.groupSize = end - start;
                if(core != null) leader.linkedCore = core;

                for(int i = start + 1; i < end; i++){
                    LinkedBuild m = comp.get(i);
                    m.items = pool;
                    m.groupLeader = leader;
                    m.groupSize = 1;
                    m.linkedCore = core;
                }

                leader.clampResources();
            }

            //分组变了, 按组拼接的贴图要重算
            if(autotile && autotileByGroup){
                for(int i = 0; i < comp.size; i++){
                    comp.get(i).updateAutotileBits();
                }
            }
        }

        /* ---------------- 增量合并 (游戏内使用) ---------------- */

        /** 把相邻的同类组尽量并进来; 受 linkLimit 限制, 装不下就各自独立 */
        void mergeNearby(){
            LinkedBuild selfLeader = leader();
            IntSet groupSet = new IntSet();
            Seq<LinkedBuild> groups = new Seq<>();

            for(int i = 0; i < proximity.size; i++){
                Building other = proximity.get(i);
                if(!(other.block == block && other instanceof LinkedBuild lb && lb.team == team)) continue;
                //正在拆除的建筑不参与合并
                if(lb.removed) continue;

                LinkedBuild otherLeader = lb.leader();
                if(otherLeader != selfLeader && groupSet.add(otherLeader.tile.pos())){
                    groups.add(otherLeader);
                }
            }

            if(groups.size > 0){
                groups.add(selfLeader);
                mergeGroups(groups, selfLeader);
            }
        }

        /**
         * 按 {@link #linkLimit} 从候选组里筛出真正要合并的那些组。<p>
         * 自己所在的组一定保留(否则当前建筑会被孤立), 其余组按组长格位排序,
         * 装得下就并进来, 装不下就跳过, 让它保持独立。
         */
        Seq<LinkedBuild> limitGroups(Seq<LinkedBuild> leaders, LinkedBuild selfGroup){
            int limit = LinkedBlock.this.linkLimit;

            if(limit <= 0) return leaders;

            Seq<LinkedBuild> chosen = new Seq<>();
            chosen.add(selfGroup);

            int total = selfGroup.groupSize;

            Seq<LinkedBuild> others = new Seq<>();
            for(int i = 0; i < leaders.size; i++){
                if(leaders.get(i) != selfGroup) others.add(leaders.get(i));
            }
            others.sort(l -> l.tile.pos());

            for(int i = 0; i < others.size; i++){
                LinkedBuild g = others.get(i);

                if(total + g.groupSize <= limit){
                    chosen.add(g);
                    total += g.groupSize;
                }
            }

            return chosen;
        }

        /** 合并多个组, 选 tile.pos() 最小的组长作为新组长; 受 {@link #linkLimit} 限制 */
        void mergeGroups(Seq<LinkedBuild> leaders, LinkedBuild selfGroup){
            if(leaders.size <= 1) return;

            Seq<LinkedBuild> chosen = limitGroups(leaders, selfGroup);
            if(chosen.size <= 1) return;

            LinkedBuild newLeader = chosen.get(0);
            for(int i = 1; i < chosen.size; i++){
                if(chosen.get(i).tile.pos() < newLeader.tile.pos()){
                    newLeader = chosen.get(i);
                }
            }

            //有组已经接入核心时, 合并后的池子直接沿用核心池, 不能再拿核心的物品去求和
            CoreBuild linked = null;
            for(int i = 0; i < chosen.size; i++){
                if(chosen.get(i).linkedCore != null){
                    linked = chosen.get(i).linkedCore;
                    break;
                }
            }

            ItemModule mergedItems = linked != null ? linked.items : new ItemModule();
            int totalSize = 0;

            for(int i = 0; i < chosen.size; i++){
                LinkedBuild leader = chosen.get(i);
                if(leader.items != mergedItems) mergedItems.add(leader.items);
                totalSize += leader.groupSize;
            }

            newLeader.items = mergedItems;
            newLeader.groupLeader = null;
            newLeader.groupSize = totalSize;
            if(linked != null) newLeader.linkedCore = linked;

            for(int i = 0; i < chosen.size; i++){
                LinkedBuild leader = chosen.get(i);
                if(leader == newLeader) continue;

                Seq<LinkedBuild> members = collectGroup(leader, leader, new IntSet());
                for(int j = 0; j < members.size; j++){
                    LinkedBuild m = members.get(j);
                    m.items = mergedItems;
                    m.groupLeader = newLeader;
                    m.groupSize = 1;
                    if(linked != null) m.linkedCore = linked;
                }
            }

            newLeader.clampResources();
            refreshGroupAutotile(newLeader);
            refreshAutotileAround(newLeader);
            newLeader.linkDirty = true;
        }

        /** 将一个建筑加入本组 (同样受 {@link #linkLimit} 限制) */
        public void addToGroup(LinkedBuild other){
            LinkedBuild actualLeader = leader();
            if(other.leader() == actualLeader) return;

            if(linkLimit > 0 && actualLeader.groupSize + other.leader().groupSize > linkLimit) return;

            if(other.groupLeader != null){
                other.removeFromGroup();
            }

            if(actualLeader.items != other.items){
                actualLeader.items.add(other.items);
            }

            other.items = actualLeader.items;
            other.groupLeader = actualLeader;

            actualLeader.groupSize++;
            other.groupSize = 1;
            actualLeader.linkDirty = true;
        }

        /** 从组中移除, 处理组分裂 */
        public void removeFromGroup(){
            boolean isLeader = groupLeader == null;
            LinkedBuild oldLeader = isLeader ? this : groupLeader;
            ItemModule oldItems = items;

            Seq<LinkedBuild> neighbors = new Seq<>();
            for(int i = 0; i < proximity.size; i++){
                Building other = proximity.get(i);
                if(other.block == block && other instanceof LinkedBuild lb && lb.team == team && !lb.removed && lb.leader() == oldLeader){
                    neighbors.add(lb);
                }
            }

            if(!isLeader){
                groupLeader = null;
                items = new ItemModule();
                linkedCore = null;
                groupSize = 1;
                oldLeader.groupSize--;
            }else{
                items = new ItemModule();
                groupLeader = null;
                linkedCore = null;
                groupSize = 1;
            }

            splitCheck(oldLeader, oldItems, neighbors);

            //分组变了: 旧组长和新组长都要在下一 tick 重查核心接入
            oldLeader.linkDirty = true;
            markLinkDirty();
        }

        /** 检查组分裂, 按各子组容量比例分配资源 */
        void splitCheck(LinkedBuild oldLeader, ItemModule oldItems, Seq<LinkedBuild> neighbors){
            if(neighbors.size == 0) return;

            Seq<Seq<LinkedBuild>> subGroups = new Seq<>();
            IntSet visited = new IntSet();

            for(int i = 0; i < neighbors.size; i++){
                LinkedBuild nb = neighbors.get(i);
                if(visited.contains(nb.tile.pos())) continue;
                subGroups.add(collectGroup(nb, oldLeader, visited));
            }

            if(subGroups.size == 1){
                setupNewLeader(subGroups.get(0), oldItems);
                return;
            }

            //接入核心时物品都在核心池里, 继续共用同一个池子即可
            if(oldLeader.linkedCore != null){
                for(int i = 0; i < subGroups.size; i++){
                    setupNewLeader(subGroups.get(i), oldItems);
                }
                return;
            }

            int totalSize = 0;
            for(int i = 0; i < subGroups.size; i++){
                totalSize += subGroups.get(i).size;
            }

            Seq<ItemModule> subItemsList = new Seq<>();
            for(int i = 0; i < subGroups.size; i++){
                int size = subGroups.get(i).size;
                float ratio = totalSize > 0 ? (float) size / totalSize : 0f;

                ItemModule subItems = new ItemModule();
                for(Item item : content.items()){
                    subItems.set(item, (int) (oldItems.get(item) * ratio));
                }
                subItemsList.add(subItems);
            }

            //补足整数分配的余数, 确保物品总数不变
            for(Item item : content.items()){
                int original = oldItems.get(item);
                int assigned = 0;
                for(int i = 0; i < subItemsList.size; i++){
                    assigned += subItemsList.get(i).get(item);
                }
                int remainder = original - assigned;
                for(int i = 0; i < remainder && i < subItemsList.size; i++){
                    subItemsList.get(i).add(item, 1);
                }
            }

            for(int i = 0; i < subGroups.size; i++){
                setupNewLeader(subGroups.get(i), subItemsList.get(i));
            }
        }

        /** 为一组建筑选新组长并同步 items */
        void setupNewLeader(Seq<LinkedBuild> members, ItemModule newItems){
            LinkedBuild newLeader = members.get(0);
            for(int i = 1; i < members.size; i++){
                if(members.get(i).tile.pos() < newLeader.tile.pos()){
                    newLeader = members.get(i);
                }
            }

            newLeader.items = newItems;
            newLeader.groupLeader = null;
            newLeader.groupSize = members.size;

            for(int i = 0; i < members.size; i++){
                LinkedBuild m = members.get(i);
                if(m == newLeader) continue;

                m.items = newItems;
                m.groupLeader = newLeader;
                m.groupSize = 1;
            }

            newLeader.clampResources();
            refreshGroupAutotile(newLeader);
            refreshAutotileAround(newLeader);
            newLeader.linkDirty = true;
        }

        /* ---------------- 自动拼接贴图 ---------------- */

        /** 重算八方向位掩码, 有变化时让区块缓存失效 */
        protected void updateAutotileBits(){
            int prev = autotileBits;
            autotileBits = 0;

            Block group = autotileGroupOf();
            LinkedBuild myLeader = leader();

            for(int i = 0; i < 8; i++){
                int dx = Geometry.d8[i].x, dy = Geometry.d8[i].y;
                Tile other = tile.nearby(dx * size, dy * size);

                if(other == null || !(other.build instanceof LinkedBuild lb) || lb.team != team) continue;

                //注意: 必须通过 lb.block 去取它自己那一侧的链接组,
                //直接写 lb.autotileGroup 会被内部类解析成"本建筑外层 LinkedBlock 实例"的字段
                if(((LinkedBlock)lb.block).autotileGroupOf() != group) continue;

                //按组拼接时, 不同库存组的相邻方块之间要留边
                if(autotileByGroup && lb.leader() != myLeader) continue;

                autotileBits |= (1 << i);
            }

            if(prev != autotileBits) recache();
        }

        /** 分组变化后, 整组的视觉连接关系都可能变, 需要把组内所有方块的掩码重算一遍 */
        void refreshGroupAutotile(LinkedBuild leader){
            if(!autotile || !autotileByGroup) return;

            Seq<LinkedBuild> members = collectGroup(leader, leader, new IntSet());
            for(int i = 0; i < members.size; i++){
                members.get(i).updateAutotileBits();
            }
        }

        /**
         * 分组变化后刷新"整组 + 邻接方块"的拼接位.
         *
         * <p>组边界一变, 贴着这个组的<b>别的组</b>方块的连接关系也会变
         * (autotileByGroup 下它们从"同组"变成"异组"), 只刷新组内是不够的.</p>
         */
        void refreshAutotileAround(LinkedBuild leader){
            if(!autotile || !autotileByGroup) return;

            Seq<LinkedBuild> members = collectGroup(leader, leader, new IntSet());
            for(int i = 0; i < members.size; i++){
                members.get(i).updateOtherBits();
            }
        }

        /** 读档/恢复分组后强制刷新一次自己的拼接位(内部会判断 autotile). */
        public void refreshAutotileVisual(){
            if(autotile) updateAutotileBits();
        }

        /* ---------------- 接入核心 ---------------- */

        /** 相邻的、同队的核心 */
        @Nullable CoreBuild adjacentCore(){
            for(int i = 0; i < proximity.size; i++){
                Building other = proximity.get(i);
                if(other instanceof CoreBuild core && core.team == team && core.isValid()) return core;
            }
            return null;
        }

        /** 邻接或分组变化后, 重新决定整组是否接入核心 */
        void updateCoreLink(){
            if(!coreLink) return;

            CoreBuild core = adjacentCore();

            if(core == null){
                //这里绝对不能断开!
                //放置方块时 Mindustry 会连带刷新周围建筑的 proximity, 于是组里"不贴核心"的成员
                //也会跑到这里。如果在这里 unlink, 整组刚接上就会被邻居拆掉, 表现就是
                //"垂直方向放不上去、隔一会儿又突然连上"。
                //真正的断开判断交给 maintainCoreLink(), 它由组长按整组是否还邻接核心来决定。
                return;
            }

            LinkedBuild myLeader = leader();
            Seq<LinkedBuild> members = collectGroup(myLeader, myLeader, new IntSet());

            boolean changed = false;

            for(int i = 0; i < members.size; i++){
                LinkedBuild m = members.get(i);

                if(m.items != core.items){
                    //第一次接入: 把本组原有的物品并入核心池 (只加一次)
                    if(m == myLeader) core.items.add(m.items);
                    m.items = core.items;
                    changed = true;
                }

                if(m.linkedCore != core){
                    m.linkedCore = core;
                    changed = true;
                }
            }

            if(changed){
                Log.info("[@] 接入核心 pos=@, 组大小=@, 本次是否组长=@", block.name, core.tile.pos(), members.size, myLeader == this);
            }

            if(myLeader == this) syncCoreCapacity(core);
        }

        /** 断开接入: 整组换成一个新的空池 (物品本来就在核心池里, 归核心) */
        void unlinkCore(){
            LinkedBuild myLeader = leader();
            if(myLeader.linkedCore == null) return;

            ItemModule fresh = new ItemModule();
            Seq<LinkedBuild> members = collectGroup(myLeader, myLeader, new IntSet());

            for(int i = 0; i < members.size; i++){
                LinkedBuild m = members.get(i);
                m.items = fresh;
                m.linkedCore = null;
            }

            if(myLeader == this){
                Log.debug("[@] 断开核心接入 (@ 格)", block.name, members.size);
            }
        }

        /**
         * 复刻原版核心的容量公式, 再把本组(以及贴着同一核心的其他组)的容量加回去。<p>
         * 原版只会统计贴身的 StorageBuild, 我们的方块不是那类, 所以要自己补。
         */
        void syncCoreCapacity(CoreBuild core){
            int cap = core.block.itemCapacity;

            for(int i = 0; i < core.proximity.size; i++){
                Building b = core.proximity.get(i);
                if(core.owns(b)) cap += b.block.itemCapacity;
            }

            for(CoreBuild other : state.teams.cores(core.team)){
                if(other == core) continue;
                cap += other.block.itemCapacity;
                for(int i = 0; i < other.proximity.size; i++){
                    Building b = other.proximity.get(i);
                    if(core.owns(other, b)) cap += b.block.itemCapacity;
                }
            }

            //贴着这个核心的每个组, 各贡献 组员数 * 单格容量
            IntSet counted = new IntSet();
            int groupContribution = 0;

            for(int i = 0; i < core.proximity.size; i++){
                Building b = core.proximity.get(i);
                if(b instanceof LinkedBuild lb && lb.linkedCore == core && counted.add(lb.leader().tile.pos())){
                    groupContribution += lb.leader().groupSize * lb.block.itemCapacity;
                }
            }

            cap += groupContribution;

            int before = core.storageCapacity;
            if(before != cap) core.storageCapacity = cap;

            //只在算出来的目标值变化时打印, 避免每帧刷屏
            if(cap != lastComputedCap){
                lastComputedCap = cap;
                Log.debug("[@] 核心容量 -> @ (写入前 @; 核心基础 @; 本组 @ 格 x @ = @; 贴核心的组共贡献 @)",
                block.name, cap, before, core.block.itemCapacity, groupSize, itemCapacity, groupSize * itemCapacity, groupContribution);
            }
        }

        /** 每帧维护: 核心没了、或整组不再贴着核心, 就断开 */
        void maintainCoreLink(){
            if(!loggedTick){
                loggedTick = true;
                Log.debug("[@] 首次 updateTile: coreLink=@, 是组长=@, linkedCore=@, 相邻核心=@",
                block.name, coreLink, groupLeader == null,
                linkedCore != null ? "有" : "无",
                adjacentCore() != null ? "有" : "无");
            }

            if(!coreLink || groupLeader != null || linkedCore == null) return;

            if(!linkedCore.isValid() || linkedCore.team != team){
                //注意: 这里只做断开, 不从核心搬物品。
                //原因: 原版 CoreBuild.onRemoved 已经把库存分给贴身的容器, 但不会清空物品池;
                //我们再去读同一个池子就等于又拿了一份, 多核心相邻时会刷资源。
                Log.info("[@] 核心失效, 断开接入 (物品留在核心, 不搬移)", block.name);
                unlinkCore();
                return;
            }

            Seq<LinkedBuild> members = collectGroup(this, this, new IntSet());
            boolean adjacent = false;

            for(int i = 0; i < members.size; i++){
                if(members.get(i).adjacentCore() == linkedCore){
                    adjacent = true;
                    break;
                }
            }

            if(!adjacent){
                Log.info("[@] 整组不再邻接核心, 断开接入", block.name);
                unlinkCore();
                return;
            }

            syncCoreCapacity(linkedCore);
        }

        /** 自己被放置或被拆除时, 通知周围同组建筑重算位掩码 */
        protected void updateOtherBits(){
            Block group = autotileGroupOf();

            for(int i = 0; i < 8; i++){
                int dx = Geometry.d8[i].x, dy = Geometry.d8[i].y;
                Tile other = tile.nearby(dx * size, dy * size);

                if(other == null || !(other.build instanceof LinkedBuild lb)) continue;
                if(((LinkedBlock)lb.block).autotileGroupOf() == group){
                    lb.updateAutotileBits();
                }
            }
        }

        @Override
        public void onProximityAdded(){
            super.onProximityAdded();
            markLinkDirty();
            if(autotile && !world.isGenerating()) updateOtherBits();
        }

        @Override
        public void onProximityRemoved(){
            super.onProximityRemoved();
            markLinkDirty();
            if(autotile) updateOtherBits();
        }

        @Override
        public void drawCached(){
            if(autotileRegions == null){
                super.drawCached();
                return;
            }

            int index = TileBitmask.values[autotileBits];

            if(!loggedDraw){
                loggedDraw = true;
                Log.info("[@] drawCached 首次绘制: bits=@, index=@, 阵营拼接=@, team.id=@, 基础 team 贴图=@",
                block.name, autotileBits, index, teamAutotileRegions != null, team.id, teamRegion.found());
            }

            Draw.rect(autotileRegions[index], x, y);

            //阵营色层: 用同一套位掩码, 只是换成 -team-autotile 那一组贴图。
            //不依赖 name-team 基础贴图, 也不管阵营调色板, 一律用 team.color 染色。
            if(teamAutotileRegions == null){
                drawTeamTop();
                return;
            }

            Draw.color(team.color);
            Draw.rect(teamAutotileRegions[index], x, y);
            Draw.color();
        }

        /**
         * 点击方块时让整组闪一下, 方便看清哪些方块连在一起。<p>
         * 由 {@link #groupFlash} 的静态监听器在本地客户端调用, 只影响点击者自己的画面。
         * 颜色用方块自己所属阵营的颜色, 所以点别的阵营也是闪那个阵营的颜色。
         */
        public void flashGroup(){
            Seq<LinkedBuild> members = getGroupMembers();

            float[] points = new float[members.size * 2];
            for(int i = 0; i < members.size; i++){
                points[i * 2] = members.get(i).x;
                points[i * 2 + 1] = members.get(i).y;
            }

            groupFlash.at(x, y, size, team.color, points);
        }


        /** 从 start 出发 BFS 收集同组成员 */
        Seq<LinkedBuild> collectGroup(LinkedBuild start, LinkedBuild targetLeader, IntSet visited){
            Seq<LinkedBuild> result = new Seq<>();
            Queue<LinkedBuild> queue = new Queue<>();

            queue.add(start);
            visited.add(start.tile.pos());
            result.add(start);

            while(queue.size > 0){
                LinkedBuild current = queue.removeFirst();
                for(int i = 0; i < current.proximity.size; i++){
                    Building other = current.proximity.get(i);
                    if(!(other.block == block && other instanceof LinkedBuild lb && lb.team == team)) continue;
                    //组长被拆除时 onRemoved 早于 removeFromProximity, 自身仍残留在邻居的 proximity 中,
                    //不排除的话会被当成组员重新收编, 导致组容量虚高 / groupLeader 指向已删除建筑
                    if(lb.removed) continue;

                    if(lb.leader() != targetLeader || !visited.add(lb.tile.pos())) continue;

                    result.add(lb);
                    queue.add(lb);
                }
            }
            return result;
        }


        /** 将物品裁剪到容量上限内 */
        void clampResources(){
            if(world.isGenerating()) return;
            //接入核心时 items 就是核心池, 按本组容量去裁剪会把核心的库存砍掉
            if(linkedCore != null) return;

            int cap = groupSize * itemCapacity;
            for(Item item : content.items()){
                if(items.get(item) > cap){
                    items.set(item, cap);
                }
            }
        }

        /* ---------------- 蓝图分组(config) ---------------- */

        /**
         * 蓝图里每块携带一个 {@code Point2(组长相对坐标)}; 粘贴时组长可能还没放下来,
         * 所以先登记, 延迟解析.
         *
         * <p>用 Point2 而不是自定义类/整数是关键: 原版 {@code Schematics.rotated} 会通过
         * {@code BuildPlan.pointConfig} 对 Point2 类型的 config 自动做旋转, 蓝图转 90° 后
         * 偏移仍然正确; Integer 或自定义类不会被处理.</p>
         */
        private static final Seq<PendingGroup> pendingGroups = new Seq<>();
        private static boolean resolveScheduled;
        /**
         * 本批蓝图涉及的所有格位.
         *
         * <p>用来判断"一个组是不是整组都来自这张蓝图": 只有整组都是蓝图方块时,
         * 才允许为了还原分组而拆分/重组; 否则会把世界中原有的组和物品一起吞掉.</p>
         */
        private static final IntSet batchPositions = new IntSet();
        /** 批次过期时间(最后一次 config 之后多久不再视作蓝图块). */
        private static float batchUntil;
        /** 粘贴近几帧内冻结自动合并, 避免同帧连续放置的蓝图块被提前并组. */
        private static float groupingPasteUntil;
        /** 组长迟迟不出现(被拆/建造未完工)时放弃规格, 退回普通相邻合并. */
        private static final float groupSpecTimeout = 90f;

        private static class PendingGroup{
            final LinkedBuild build;
            final int dx, dy;
            final float time;
            boolean resolved;

            PendingGroup(LinkedBuild build, int dx, int dy){
                this.build = build;
                this.dx = dx;
                this.dy = dy;
                this.time = Time.time;
            }
        }

        private static boolean batchContains(LinkedBuild b){
            return b != null && batchPositions.contains(b.tile.pos());
        }

        /** 这个组是否整组都由本批蓝图的方块组成(只有这种组才允许被拆分重排). */
        private static boolean wholeGroupIsBatch(LinkedBuild leader){
            Seq<LinkedBuild> members = leader.collectGroup(leader, leader, new IntSet());
            for(int i = 0; i < members.size; i++){
                if(!batchContains(members.get(i))) return false;
            }
            return true;
        }

        /** 把整组拆回单格(不搬物品); 仅用于"整组都是蓝图方块"的情况. */
        private static void detachGroup(LinkedBuild leader){
            Seq<LinkedBuild> members = leader.collectGroup(leader, leader, new IntSet());
            for(int i = 0; i < members.size; i++){
                LinkedBuild m = members.get(i);
                m.groupLeader = null;
                m.groupSize = 1;
            }
        }

        /** 蓝图捕获: 组长相对自己的坐标; 单格组返回 null(不进蓝图, 粘贴时走普通合并). */
        @Override
        public @Nullable Object config(){
            LinkedBuild l = leader();
            if(l == this && groupSize <= 1) return null;
            if(!l.isValid()) return null;
            return new Point2(l.tile.x - tile.x, l.tile.y - tile.y);
        }

        /** 蓝图粘贴: 收到分组规格后延迟解析(组长可能后放置, 建造蓝图则要等完工). */
        @Override
        public void configured(@Nullable Unit unit, @Nullable Object value){
            if(value instanceof Point2 p){
                //上一批已经过期就先清空, 避免把两次粘贴混成一批
                if(Time.time > batchUntil) batchPositions.clear();

                pendingGroups.add(new PendingGroup(this, p.x, p.y));
                batchPositions.add(tile.pos());

                batchUntil = Time.time + groupSpecTimeout;
                groupingPasteUntil = Time.time + 2f;

                scheduleResolvePending();
            }
        }

        private static void scheduleResolvePending(){
            if(resolveScheduled) return;
            resolveScheduled = true;
            Core.app.post(LinkedBuild::resolvePendingGroups);
        }

        private static void resolvePendingGroups(){
            resolveScheduled = false;

            if(pendingGroups.isEmpty()){
                cleanupBatch();
                return;
            }

            boolean needRetry = false;
            Seq<LinkedBuild> touched = new Seq<>();

            for(int i = 0; i < pendingGroups.size; i++){
                PendingGroup pg = pendingGroups.get(i);
                if(pg.resolved) continue;

                LinkedBuild m = pg.build;

                if(m == null || !m.isValid() || m.linkRemoved() || Time.time - pg.time > groupSpecTimeout){
                    pg.resolved = true;
                    continue;
                }

                //(0,0) 是组长标记: 组长本身不需要动作, 等成员来认领
                if(pg.dx == 0 && pg.dy == 0){
                    pg.resolved = true;
                    continue;
                }

                int lx = m.tile.x + pg.dx, ly = m.tile.y + pg.dy;
                if(lx < 0 || ly < 0 || lx >= world.width() || ly >= world.height()){
                    pg.resolved = true;
                    continue;
                }

                Building b = world.build(lx, ly);
                if(!(b instanceof LinkedBuild leader) || !leader.isValid() || leader.linkRemoved()
                    || leader.team != m.team || leader.block != m.block){
                    //组长还没出现(建造蓝图里可能还没完工), 下一帧再试
                    needRetry = true;
                    continue;
                }

                if(leader.groupLeader != null){
                    pg.resolved = true;
                    continue;
                }

                //目标自己也是成员(不是组长): 配置损坏, 放弃这条规格
                Object leaderConfig = leader.config();
                if(leaderConfig instanceof Point2 lp && (lp.x != 0 || lp.y != 0)){
                    pg.resolved = true;
                    continue;
                }

                //组长已经和其它"非本批"的方块并在一起 → 冲突, 不吞别人的组
                if(leader.groupSize > 1 && !wholeGroupIsBatch(leader)){
                    pg.resolved = true;
                    continue;
                }

                //自己已经被并进别的组
                LinkedBuild myLeader = m.leader();
                if(myLeader != leader){
                    if(myLeader != m){
                        //整组都是本批方块才允许拆开重排
                        if(!wholeGroupIsBatch(myLeader)){
                            pg.resolved = true;
                            continue;
                        }
                        detachGroup(myLeader);
                    }else if(m.groupSize > 1){
                        if(!wholeGroupIsBatch(m)){
                            pg.resolved = true;
                            continue;
                        }
                        detachGroup(m);
                    }
                }

                //linkLimit: 装不下就放弃这条规格, 让它保持独立
                LinkedBlock lb = (LinkedBlock)m.block;
                if(lb.linkLimit > 0 && leader.collectGroup(leader, leader, new IntSet()).size >= lb.linkLimit){
                    pg.resolved = true;
                    continue;
                }

                if(m.groupLeader != leader){
                    m.groupLeader = leader;
                    m.groupSize = 1;
                    m.items = leader.items;
                    if(!touched.contains(leader)) touched.add(leader);
                }

                pg.resolved = true;
            }

            //统一移除已处理条目
            for(int i = pendingGroups.size - 1; i >= 0; i--){
                if(pendingGroups.get(i).resolved) pendingGroups.remove(i);
            }

            for(int i = 0; i < touched.size; i++){
                LinkedBuild leader = touched.get(i);
                if(leader == null || !leader.isValid()) continue;

                Seq<LinkedBuild> members = leader.collectGroup(leader, leader, new IntSet());
                leader.groupLeader = null;
                leader.groupSize = members.size;
                leader.clampResources();
                leader.refreshAutotileAround(leader);
                leader.markLinkDirty();
            }

            if(needRetry || !pendingGroups.isEmpty()){
                scheduleResolvePending();
            }else{
                cleanupBatch();
            }
        }

        /** 批次结束后清掉格位集合; 用延迟任务兜底, 避免 pending 清空后再没有调用点. */
        private static void cleanupBatch(){
            if(!pendingGroups.isEmpty()) return;

            if(Time.time > batchUntil){
                batchPositions.clear();
            }else{
                Time.runTask(Math.max(1f, batchUntil - Time.time + 1f), () -> {
                    if(pendingGroups.isEmpty()) batchPositions.clear();
                });
            }
        }

        /** 获取组长, 自身为组长时返回 this */
        LinkedBuild leader(){
            return groupLeader == null ? this : groupLeader;
        }

        /** 让组长在下一次 updateTile 重查核心接入(邻接/分组变化时调用). */
        public void markLinkDirty(){
            leader().linkDirty = true;
        }

        /** 获取组内所有成员 */
        public Seq<LinkedBuild> getGroupMembers(){
            LinkedBuild l = leader();
            return collectGroup(l, l, new IntSet());
        }

        @Override
        public void onRemoved(){
            //必须先标记: onRemoved 早于 removeFromProximity 执行, 否则邻居会把这块重新收编
            removed = true;

            if(groupLeader != null || groupSize > 1){
                removeFromGroup();
            }

            super.onRemoved();
        }

        /**
         * 读档结束后统一重排一次: 读档期间方块是一个个读进来的,
         * 中途重排会打乱还没读到的物品, 所以放到最后做。
         */
        /** 读档后的分组是否还在等下一次 updateTile 执行(这期间冻结增量合并). */
        public static boolean regroupPending;

        /**
         * 读档后安排一次分组.
         *
         * <p>不能直接在 {@code WorldLoadEvent} 里做: 原版 {@code SaveSlot.load()} 是
         * {@code SaveIO.load(...)} <b>执行完</b>才 {@code current = this} 的
         * ({@code Saves.java:318-322}), 而 WorldLoadEvent 在 SaveIO.load 内部触发.
         * 也就是说在事件里查 {@code saves.getCurrent()} 拿到的是上一个存档(或 null),
         * sidecar 会永远找不到. 延后一帧执行即可.</p>
         */
        public static void scheduleRegroupAll(){
            regroupPending = true;

            Core.app.post(LinkedBlock.LinkedBuild::regroupAll);

            //兜底: post 因故没跑, 2 秒后强制执行, 避免分组永久停摆
            Time.runTask(120f, () -> {
                if(regroupPending) regroupAll();
            });
        }

        public static void regroupAll(){
            try{
                IntSet done = new IntSet();

                //先按 sidecar 恢复"放置时的真实分组"; 没有 sidecar 或校验失败的连通区,
                //再走下面的规范化重排(旧存档/蓝图/被拆过组的存档都会落到这条路).
                LinkedGroupSave.restoreInto(done);

                mindustry.gen.Groups.build.each(build -> {
                    if(build instanceof LinkedBlock.LinkedBuild lb && lb.isValid() && !done.contains(lb.tile.pos())){
                        lb.regroup(done);
                    }
                });

                //分组定下来之后再重新接一次核心
                mindustry.gen.Groups.build.each(build -> {
                    if(build instanceof LinkedBlock.LinkedBuild lb && lb.isValid() && lb.groupLeader == null){
                        lb.updateCoreLink();
                    }
                });

                //最后统一重算拼接位: 读档期间方块是逐个进世界的, 那时还没有组,
                //按组拼接会把所有邻居当成"别的组", 掩码全 0 —— 表现就是"每格独立贴图".
                //分组/恢复完成后再算一次, 才能得到正确的连接图.
                mindustry.gen.Groups.build.each(build -> {
                    if(build instanceof LinkedBlock.LinkedBuild lb && lb.isValid()){
                        lb.refreshAutotileVisual();
                    }
                });
            }finally{
                regroupPending = false;
            }
        }

        @Override
        public void updateTile(){
            //读档后的分组还没执行: 这一帧不做任何分组/核心维护, 避免把 sidecar 要恢复的组提前并掉
            if(regroupPending) return;

            if(groupLeader != null && groupLeader.items != items){
                items = groupLeader.items;
            }

            //核心接入只需在"可能变化"时重查: 邻接/分组变化会置脏, 另外每 60 tick 兜底一次.
            //以前是每 tick 遍历全组 + 全队核心, 大基地里开销明显.
            if(groupLeader == null && (linkDirty || ++linkCheckTimer >= 60)){
                linkDirty = false;
                linkCheckTimer = 0;
                maintainCoreLink();
            }

            if(outputLiquids){
                dumpLiquid(liquids.current());
            }
        }

        /**
         * 存档: 共享物品池只由组长写, 组员写空.
         * 原因: 读档结束后 regroupAll() 会把各组的 items 相加再按容量重分; 如果每个组员
         * 都存了一份完整的组总量, 读档后就会被重复求和 (N 个组员 => N 倍).
         * 而且读档期间 world.isGenerating() 为 true, clampResources() 不会兜底.
         * 所以只让组长写, 组员写空池.<p>
         * 接入核心时更要注意: 此时 items 就是核心的物品池, 由核心自己写, 我们一个字都不能写。
         */
        @Override
        public void writeAll(Writes write){
            ItemModule real = items;
            boolean member = groupLeader != null && groupLeader != this;
            if(member || linkedCore != null) items = emptyPool;
            try{
                super.writeAll(write);
            }finally{
                items = real;
            }
        }

        /** 网络同步必须写完整物品: 客户端 readSync() 会把读到的数据直接写进当前模块(可能就是共享池) */
        @Override
        public void writeSync(Writes write){
            writeBase(write);
            write(write);
        }

        @Override
        public boolean canPickup(){
            return linkedCore == null && groupLeader == null;
        }

        /** 是否正在被拆除/搬走; 供分组 sidecar 的校验使用. */
        public boolean linkRemoved(){
            return removed;
        }

        @Override
        public void pickedUp(){
            //被拾起(载荷)时等同于拆除
            removed = true;

            if(groupLeader != null || groupSize > 1){
                removeFromGroup();
            }
        }
    }
}
