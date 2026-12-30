package momijiLib.type.world.blocks.distribution;

import arc.Core;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.TextureRegion;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.struct.Seq;
import arc.util.Eachable;
import arc.util.Log;
import arc.util.Strings;
import arc.util.io.Reads;
import arc.util.io.Writes;
import mindustry.gen.Building;
import mindustry.gen.Teamc;
import mindustry.Vars;
import mindustry.entities.units.BuildPlan;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.ui.Bar;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.distribution.Conveyor;
import mindustry.world.blocks.distribution.StackConveyor;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;
import mindustry.world.modules.ItemModule;

import static mindustry.Vars.*;

/**
 * 打包传送带(堆叠传送带)专用的<b>直行交叉器</b> —— 方案 A: 四向独立入口槽.<p>
 *
 * <h3>为什么需要它</h3>
 * 原版 {@code junction} 插在打包带线中间是<b>不通</b>的, 不只是降速:
 * <ul>
 *   <li>{@code StackConveyorBuild.acceptItem()} 要求 {@code state == stateLoad}, 而线中间的
 *       打包带永远是 {@code stateMove}, 所以普通交叉器塞不进下一段;</li>
 *   <li>同时那条打包带的 {@code front()} 不是 {@code StackConveyorBuild}, 会被判成
 *       {@code stateUnload}, 于是逐件 {@code dump()} 拆包.</li>
 * </ul>
 *
 * <h3>交接协议</h3>
 * 原版两条打包带之间是"整包交接", 绕过 {@code acceptItem}:
 * <pre>
 * if(front() instanceof StackConveyorBuild e &amp;&amp; e.team == team &amp;&amp; e.link == -1){
 *     e.items.add(items); e.lastItem = lastItem; e.link = tile.pos();
 *     link = -1; items.clear(); cooldown = recharge; e.cooldown = 1;
 * }
 * </pre>
 * 所以 {@code build} 必须继承 {@code StackConveyorBuild}(那句 instanceof 是写死的), 才能被上游
 * 当成"下一段打包带", 从而收到整包而不是单件.<p>
 *
 * <b>关键性质:</b> 上游只在 {@code link == -1} 时才投递, 而 {@code link} 在投递时同步写入,
 * 所以同一帧里第二个上游必然看到 {@code link != -1} 而放弃 —— <b>任何时刻最多只有一包</b>落在
 * {@code items} 里, 永远不会混包.
 *
 * <h3>四向独立入口槽</h3>
 * {@code items} 只当"落地垫"(最多占用 1 帧), 真正的库存在 4 个入口槽里:
 * <ol>
 *   <li><b>收</b>: 由 {@code link}(上游格)算出<b>来向</b> {@code in}, 把 {@code items} 整包搬进
 *       {@code slot[in]}, 然后立刻 {@code items.clear(); link = -1;};</li>
 *   <li><b>发</b>: 每个槽独立地往<b>对向</b> {@code (in + 2) % 4} 投递 —— 这就是"直行";</li>
 *   <li>槽满了才把 {@code link} 设成自己当"忙"标志挡住上游, 包留在 {@code items} 里等槽腾空.</li>
 * </ol>
 * 每个槽可放 {@link #slotPackages} 个整包(默认 2), 所以"某条线短暂回压"不会立刻拖住其它三路.
 *
 * <h3>输出类型决定发包方式(关键)</h3>
 * <ul>
 *   <li><b>对向是打包带</b>: 必须攒成整包再交接 —— 来自整包交接的立刻发; 来自单件的攒满
 *       {@code itemCapacity} 或空闲 {@code idleSend} 再发;</li>
 *   <li><b>对向是普通物流</b>: 本来就只能逐件收, <b>不攒包, 逐件倒出</b>.
 *       (旧版本对这种情况也套用了"攒包"规则, 于是会被卡住 —— 这就是"普通传送带输出有时不出货"的原因.)</li>
 * </ul>
 *
 * <h3>单件输入(普通传送带 / 工厂)</h3>
 * 单件没有"包"的概念, 按<b>来向分槽</b>累积: 两条不同方向的普通传送带送同一种物品时各走各的槽,
 * 不会都挤到同一个出口.
 *
 * <h3>JSON 字段</h3>
 * <table border="1">
 *   <tr><th>字段</th><th>类型</th><th>默认</th><th>说明</th></tr>
 *   <tr><td>{@code forwardDelay}</td><td>float</td><td>0</td><td>整包在交叉器里停留多少 tick 再转发; 0 = 立刻</td></tr>
 *   <tr><td>{@code idleSend}</td><td>float</td><td>30</td><td>单件累积成包时, 多久没有新货就把不满的包发出去</td></tr>
 *   <tr><td>{@code slotPackages}</td><td>int</td><td>2</td><td>每侧槽能放几个整包(每包 {@code itemCapacity} 件); 越大越能吸收临时回压</td></tr>
 *   <tr><td>{@code unpackToOthers}</td><td>boolean</td><td>true</td><td>对向不是打包带时, 是否逐件倒出</td></tr>
 *   <tr><td>{@code allowSingleInput}</td><td>boolean</td><td>true</td><td>是否接受普通传送带/工厂的单件输入</td></tr>
 *   <tr><td>{@code timeoutUnpack}</td><td>float</td><td>0</td><td>槽被堵超过这么多 tick 后强制就近倒出, 0 = 永不(防死锁)</td></tr>
 *   <tr><td>{@code bounceWhenFull}</td><td>boolean</td><td>true</td><td>槽满时装不下的整包是否退回上游; 让被堵的一路不拖累其它三路</td></tr>
 *   <tr><td>{@code unpackInterval}</td><td>float</td><td>1</td><td>逐件倒出的间隔 tick</td></tr>
 *   <tr><td>{@code fallbackRegion}</td><td>String</td><td>"junction"</td><td>自身贴图缺失时使用的图集区域名</td></tr>
 * </table>
 *
 * <p>继承自 {@link StackConveyor} 的 {@code speed} / {@code recharge} 在本方块里<b>不起作用</b>.</p>
 *
 * @author teku191, deepseek-flash
 * @see StackConveyor
 * @since 2026-12-08
 */
public class StackConveyorJunction extends StackConveyor{

    /** 把原版的三态常量暴露出来, 供 {@link PackedConveyorPatch} 使用(它继承的是内层的 Build 类, 看不到外层常量). */
    public static final int STATE_MOVE = stateMove, STATE_LOAD = stateLoad, STATE_UNLOAD = stateUnload;

    // ---------------------------------------------------------------- JSON 字段

    /** 整包在交叉器里停留多少 tick 再转发; 0 = 立刻转发. */
    public float forwardDelay = 0f;

    /** 单件累积成包时, 多久没有新货就把不满的包发出去. */
    public float idleSend = 30f;

    /** 每个入口槽能放几个整包(每包 {@code itemCapacity} 件). */
    public int slotPackages = 2;

    /** 对向不是打包带时, 是否逐件倒出. */
    public boolean unpackToOthers = true;

    /** 是否接受普通传送带 / 工厂的单件输入. */
    public boolean allowSingleInput = true;

    /** 槽被堵超过这么多 tick 后强制就近倒出; 0 = 永不. */
    public float timeoutUnpack = 0f;

    /**
     * 某一侧的槽满了、整包装不下时, 是否把这一包<b>整包退回上游</b>.<p>
     * 上游只看本方块那个全局 {@code link} 标志, 它无法区分"哪一路满", 所以被永久堵死的一路
     * 迟早会把这个标志占住, 让其它三路也收不到货. 回弹把 {@code link} 立刻让出来,
     * 代价是被堵的那一路会自己循环(包在它和交叉器之间来回跑), 但<b>不丢包</b>, 也不影响其它方向.
     */
    public boolean bounceWhenFull = true;

    /** 逐件倒出的间隔(tick). */
    public float unpackInterval = 1f;

    /** 自身贴图缺失时使用的图集区域名. */
    public String fallbackRegion = "junction";

    /**
     * <b>兼容层</b>: 这个交叉器负责替换哪几条<b>原版</b>打包带(内容名, 逗号分隔, 模组前缀可省略).<p>
     *
     * <p>原版 {@code plastanium-conveyor} / {@code surge-conveyor} 没有
     * {@code junctionReplacement} 字段, Block 类也换不了, 所以只能反过来在交叉器这边声明.
     * 例如:</p>
     * <pre>"replaces": "plastanium-conveyor"</pre>
     *
     * <p>作用范围<b>仅限</b>"拖的方块自己没有 {@code junctionReplacement} 的打包带"
     * (也就是原版那两条和别的模组的 {@code StackConveyor}); 由 {@link PackedConveyor} 铺出来的线
     * 一律走原版流程, 不受这里影响. 留空 = 不参与兼容层(没有全局回退).</p>
     */
    public String replaces = "";

    /** {@link #replaces} 解析后的缓存. */
    private transient Block[] replaceCache;
    private transient boolean replaceResolved;

    /** {@code replaces} 是否为空. */
    public boolean hasReplaces(){
        return replaces != null && !replaces.trim().isEmpty();
    }

    /** 这个交叉器是否声明要替换指定的打包带. */
    public boolean replaces(Block conveyor){
        if(!replaceResolved){
            replaceResolved = true;

            if(replaces != null && !replaces.trim().isEmpty()){
                Seq<Block> list = new Seq<>();
                for(String part : replaces.split(",")){
                    Block found = findBlock(part.trim());
                    if(found != null && !list.contains(found)) list.add(found);
                }
                replaceCache = list.toArray(Block.class);
            }
        }

        if(replaceCache == null || replaceCache.length == 0) return false;

        for(Block b : replaceCache){
            if(b == conveyor) return true;
        }
        return false;
    }

    /** 按内容名找方块: 先按原名, 再按"某模组前缀 + 名字"匹配. */
    public static Block findBlock(String name){
        if(name == null || name.isEmpty()) return null;

        Block direct = content.block(name);
        if(direct != null) return direct;

        for(Block b : content.blocks()){
            if(b != null && b.name.endsWith("-" + name)) return b;
        }
        return null;
    }

    /**
     * 发包时下游是否播放"从交叉器滑入"的动画.<p>
     * 默认 {@code false}: 和原版合金路由器(StackRouter)一致 —— 包直接出现在下游那格打包带上.
     * 设为 {@code true} 则恢复"从交叉器滑过去"的观感.
     */
    public boolean outputSlide = false;

    /** 打开后每隔 60 tick 打印一次四向槽位与邻居状态, 用于排查"卡货/不出货". */
    public boolean debug = false;

    /** 诊断计时器. */
    public final int timerDebug = timers++;

    public StackConveyorJunction(String name){
        super(name);

        //交叉器是四向对称的, 不旋转
        rotate = false;
        conveyorPlacement = false;

        //不允许卸货器从内部把半包抽走(会破坏"包"的语义)
        unloadable = false;

        //自己画, 不走 v160 的静态缓存层
        drawCached = false;
        drawDynamic = true;

        //关键: mod 方块没有 block_colors.png 里的条目, squareSprite 会停在默认 true,
        //邻居传送带就会因为 Autotiler.buildBlending 里那句 "!near.block.squareSprite" 不成立,
        //不画朝向我们的延伸段 —— 看起来就像"没连上". 这里必须显式关掉.
        squareSprite = false;

        //一个包最多这么多件
        itemCapacity = 10;
    }

    @Override
    public void setStats(){
        super.setStats();

        //父类那条 items/s 是按 speed 算的, 在本方块里 speed 不起作用, 先删掉
        stats.remove(Stat.itemsMoved);

        float delay = Math.max(forwardDelay, 0f);
        if(delay > 0f){
            stats.add(Stat.itemsMoved, itemCapacity * 60f / delay, StatUnit.itemsSecond);
        }
    }

    @Override
    public void init(){
        super.init();

        //电力传导: 字段名和语义都沿用原版 Block, 默认关闭.
        //  conductivePower = 像电缆一样传导电力(JSON 里可直接写)
        //  hasPower        = 这块地方有 PowerModule, 否则根本进不了电网
        //原版这两个是分开给的 —— 只写 conductivePower 时 power 模块不会被创建
        //(BuildingComp.create() 只在 hasPower 时 new PowerModule()), 于是什么都不发生.
        //这里把"想导电"视为"需要有电", 自动补上 hasPower.
        if(conductivePower){
            hasPower = true;
        }

        //同理: 想耗电(outputsPower/consumePower 配了)也必须有模块
        if(outputsPower){
            hasPower = true;
        }
    }

    @Override
    public void setBars(){
        super.setBars();

        //库存分散在 4 个入口槽里, 默认那条 items 条读的是 items.total(), 改成读槽总和
        removeBar("items");

        if(itemCapacity > 0){
            addBar("items", (StackConveyorJunctionBuild e) -> new Bar(
                () -> Core.bundle.format("bar.items", e.slotTotal()),
                () -> Pal.items,
                () -> Mathf.clamp(e.slotTotal() / (float)Math.max(e.slotCapacity() * 4, 1))
            ));
        }
    }

    @Override
    public void load(){
        super.load();

        //贴图缺失时回退到原版交叉器, 方便先跑通逻辑再补美术
        if(!Core.atlas.has(name)){
            String fallback = fallbackRegion == null || fallbackRegion.isEmpty() ? "junction" : fallbackRegion;
            TextureRegion fallbackTex = Core.atlas.find(fallback);

            region = fallbackTex;
            fullIcon = fallbackTex;
            uiIcon = fallbackTex;
        }
    }

    @Override
    public boolean blends(Tile tile, int rotation, int otherx, int othery, int otherrot, Block otherblock){
        //四向对称, 不做 autotile
        return false;
    }

    /**
     * 规划(幽灵)状态的绘制.<p>
     *
     * <p>必须覆写: 父类 {@code StackConveyor.drawPlanRegion} 画的是
     * {@code regions[0]} + {@code edgeRegion}(它是按"传送带三帧图集"设计的),
     * 而这个方块只提供一张 {@code region} —— 不覆写的话规划状态下画的就是 error 贴图,
     * 而摆下去之后走的是 {@code draw()} 里的 {@code region}, 看起来一切正常.</p>
     */
    @Override
    public void drawPlanRegion(BuildPlan plan, Eachable<BuildPlan> list){
        Draw.rect(region, plan.drawx(), plan.drawy());
    }

    // ---------------------------------------------------------------- 设置项

    /** 图形设置里"在交叉器上显示物品贴图"的键名. */
    public static final String settingShowItems = "junction-show-items";

    /** 是否在交叉器上画物品图标; 玩家在 设置 → 图形 里切换, 默认关闭. */
    public static boolean showItems = false;

    /** 注册图形设置项(需要 ui 就绪, 在 ClientLoadEvent 里调用). */
    public static void initSettings(){
        if(Vars.ui == null || Vars.ui.settings == null || Vars.ui.settings.graphics == null) return;

        Vars.ui.settings.graphics.checkPref(settingShowItems, false, v -> showItems = v);
        showItems = Core.settings.getBool(settingShowItems, false);
    }

    public class StackConveyorJunctionBuild extends StackConveyorBuild{

        /** 每个入口方向的槽: 物品类型 / 件数 / 停留时长 / 空闲时长 / 拆包节流 / 是否来自整包交接. */
        public final Item[] slotItem = new Item[4];
        public final int[] slotCount = new int[4];
        public final float[] slotAge = new float[4];
        public final float[] slotIdle = new float[4];
        public final float[] unpackCool = new float[4];

        /** true = 这个槽里至少有一包是整包交接来的(已经是一包, 不需要再等攒满). */
        public final boolean[] slotBatch = new boolean[4];

        /** {@code items} 里那包的真实来向; {@code link} 被当成"忙"标志时靠它记住来向. */
        public int pendingDir = -1;

        /** {@code items} 里那包的来源格(用于回弹, 不写盘). */
        public transient int pendingSrc = -1;

        /** 诊断计数: 每个方向"整包发送/拆件发送"的成功与失败次数, 每次打印后清零. */
        public final int[] diagOk = new int[4];
        public final int[] diagFail = new int[4];

        /** 一个入口槽的总容量. */
        public int slotCapacity(){
            return Math.max(1, itemCapacity) * Math.max(1, slotPackages);
        }

        public int slotTotal(){
            int t = items.total();
            for(int i = 0; i < 4; i++) t += slotCount[i];
            return t;
        }

        @Override
        public void onProximityUpdate(){
            //不要套用 StackConveyorBuild 的 load / move / unload 三态推导
            recache();
        }

        @Override
        public void onProximityAdded(){
            //邻居原本可能因为前方是普通交叉器而处于 stateUnload, 让它重算一次,
            //否则它们会一直逐件 dump 过来, 看起来就是"只有放在原版交叉器上才堵".
            for(int i = 0; i < 4; i++){
                Building nb = nearby(i);
                if(nb != null && nb != this && nb instanceof StackConveyorBuild){
                    nb.onProximityUpdate();
                }
            }
        }

        @Override
        public boolean canUnload(){
            return unloadable;
        }

        @Override
        public void updateTile(){
            receive();
            flow();

            if(debug && timer(timerDebug, 60f)) logState();

            if(slotTotal() > 0) noSleep();
        }

        /** 诊断: 打印四向槽位、出口方块名. */
        protected void logState(){
            StringBuilder sb = new StringBuilder();
            sb.append("[MomijiLib] 交叉器(").append(tile.x).append(',').append(tile.y).append(") items=").append(items.total()).append(" pending=").append(pendingDir);

            for(int i = 0; i < 4; i++){
                Building out = nearby((i + 2) % 4);
                sb.append(" | ").append(dirName(i)).append(':');
                if(slotCount[i] > 0 && slotItem[i] != null){
                    sb.append(slotItem[i].name).append('x').append(slotCount[i]).append(slotBatch[i] ? "(包)" : "(散)");
                }else{
                    sb.append('-');
                }
                sb.append("->").append(dirName((i + 2) % 4)).append('=');
                if(out == null){
                    sb.append("空");
                }else{
                    sb.append(out.block.name).append(" rot=").append(out.rotation);
                    if(out.team != team) sb.append(" 敌方队");

                    //把出口方的内部状态也打出来, 便于区分"背压"和"拒收"
                    if(out instanceof StackConveyorBuild sc){
                        Item hi = sc.items.first();
                        sb.append(" link=").append(sc.link == -1 ? "-" : "忙")
                          .append(" 存量=").append(sc.items.total())
                          .append(" 物=").append(hi == null ? "-" : hi.name);
                    }else if(out instanceof Conveyor.ConveyorBuild cb){
                        sb.append(" len=").append(cb.len).append(" min=").append(Strings.autoFixed(cb.minitem, 2));
                    }
                }
                sb.append(" 成").append(diagOk[i]).append("/败").append(diagFail[i]);

                diagOk[i] = 0;
                diagFail[i] = 0;
            }

            Log.info(sb.toString());
        }

        protected String dirName(int i){
            return switch(i){
                case 0 -> "东";
                case 1 -> "北";
                case 2 -> "西";
                default -> "南";
            };
        }

        // ---------------------------------------------------------- 收

        /** 把 {@code items} 里的整包搬进对应入口槽, 并尽快把 {@code link} 复位成"可接收". */
        protected void receive(){
            if(items.total() == 0){
                link = -1;
                pendingDir = -1;
                pendingSrc = -1;
                return;
            }

            //解析来向: link 是上游格; 若 link 已被当成"忙"标志(指向自己), 用 pendingDir
            if(link != -1 && link != tile.pos()){
                pendingSrc = link;
                int in = relativeTo(Point2.x(pendingSrc), Point2.y(pendingSrc));
                pendingDir = (in >= 0 && in <= 3) ? in : -1;

                //先占住, 挡住其它上游再来一包
                link = tile.pos();
            }

            if(pendingDir < 0){
                //来向不明(单位/玩家/payload 直接塞进来的): 就近倒出去
                dump();
                return;
            }

            Item item = items.first();
            int count = items.total();
            if(item == null || count <= 0) return;

            int i = pendingDir;
            int cap = slotCapacity();

            if(fits(i, item, count)){
                if(slotCount[i] == 0){
                    slotItem[i] = item;
                    slotAge[i] = 0f;
                }
                slotBatch[i] = true;
                slotCount[i] = Math.min(slotCount[i] + count, cap);
                slotIdle[i] = 0f;
                //包离开了来向那格打包带
                effectAt(i, false);

                items.clear();
                lastItem = null;
                link = -1;
                pendingDir = -1;
                pendingSrc = -1;
                return;
            }

            //这一路的槽装不下: 开了回弹就整包退回上游, 把 link 让出来,
            //让其它三路继续工作(被堵的那路自己循环). 上游可能正忙, 所以每 tick 都重试.
            if(bounceWhenFull && pendingSrc != -1 && bounce(pendingSrc, item, count)){
                items.clear();
                lastItem = null;
                link = -1;
                pendingDir = -1;
                pendingSrc = -1;
                return;
            }

            //槽满且回弹不了: 继续占着, 等这个槽腾空
            link = tile.pos();
        }

        /** 这个槽装得下这一包吗. */
        protected boolean fits(int i, Item item, int count){
            if(slotCount[i] == 0) return count <= slotCapacity();
            return slotItem[i] == item && slotCount[i] + count <= slotCapacity();
        }

        /**
         * 新协议入口: 由<b>打过补丁的打包带</b>在"正要整包交接"时调用.<p>
         *
         * <p>与 {@code items + link} 那套推送协议的区别: 收不下就返回 {@code false},
         * 上游<b>这一 tick 什么都不用做</b>, 下一 tick 免费重试 —— 不需要回弹,
         * 也不会占用那个全局的 {@code link} 标志.</p>
         *
         * @param source 投递方(打包带的建筑)
         * @param from   投递方的物品模块, 成功后由本方法清空
         * @param last   投递方的包内物品类型, 可为 null
         * @return 是否收下
         */
        public boolean tryAcceptFrom(Building source, ItemModule from, Item last){
            if(from == null || from.total() <= 0) return false;

            Item item = (last != null && from.has(last)) ? last : from.first();
            if(item == null) return false;

            if(!tryAcceptFrom(source, item, from.total())) return false;

            from.clear();
            return true;
        }

        /**
         * 握手协议的"类型 + 数量"版本, 供<b>两个交叉器之间</b>或者补丁打包带直接调用.<p>
         *
         * <p>交叉器串联时走这条路, 不再用 {@code items + link} 推送 —— 否则下游一忙,
         * 上游就只能回弹, 三四个串联时会变成肉眼可见的"回流".</p>
         *
         * @param source 投递方
         * @param item   要交过来的物品类型
         * @param count  件数
         * @return 是否收下
         */
        public boolean tryAcceptFrom(Building source, Item item, int count){
            int dir = sideOf(source);
            if(dir == -1 || item == null || count <= 0) return false;

            if(!fits(dir, item, count)){
                //诊断: 新协议被拒(上游会免费重试)
                diagFail[dir]++;
                return false;
            }

            if(slotCount[dir] == 0){
                slotItem[dir] = item;
                slotAge[dir] = 0f;
            }
            slotBatch[dir] = true;
            slotCount[dir] = Math.min(slotCount[dir] + count, slotCapacity());
            slotIdle[dir] = 0f;
            diagOk[dir]++;
            //包离开了上游那格打包带
            effectAt(dir, false);

            noSleep();
            return true;
        }

        /** 把整包退回上游, 让 {@code link} 立刻复位. */
        protected boolean bounce(int src, Item item, int count){
            Building s = world.build(Point2.x(src), Point2.y(src));
            if(!(s instanceof StackConveyorBuild sc)) return false;
            if(sc.team != team || sc.link != -1) return false;
            if(sc.items.total() > 0 && !sc.items.has(item)) return false;

            int space = sc.getMaximumAccepted(item) - sc.items.get(item);
            if(space < count) return false;

            sc.items.add(item, count);
            sc.lastItem = item;
            sc.link = tile.pos();
            sc.cooldown = 1f;
            sc.noSleep();
            return true;
        }

        // ---------------------------------------------------------- 发

        protected void flow(){
            for(int i = 0; i < 4; i++){
                if(slotCount[i] <= 0) continue;

                Item item = slotItem[i];
                if(item == null){
                    clearSlot(i);
                    continue;
                }

                float dt = delta();
                slotAge[i] += dt;
                slotIdle[i] += dt;

                Building target = nearby((i + 2) % 4);

                if(target instanceof StackConveyorBuild){
                    //目标是打包带: 必须攒成整包再交接
                    if(sendReady(i)){
                        if(sendSlot(i, target)){
                            diagOk[i]++;
                            continue;
                        }
                        diagFail[i]++;
                    }
                }else{
                    //目标是普通物流: 只能逐件收, 不攒包
                    unpackCool[i] += dt;
                    if(unpackCool[i] >= Math.max(unpackInterval, 1f)){
                        unpackCool[i] = 0f;
                        if(unpackToOthers){
                            if(unpackSlot(i, target)){
                                diagOk[i]++;
                                continue;
                            }
                            diagFail[i]++;
                        }
                    }
                }

                //被彻底堵死: 强制就近倒一件, 避免死锁
                if(timeoutUnpack > 0f && slotAge[i] >= timeoutUnpack && forceDump(i)){
                    slotCount[i]--;
                    if(slotCount[i] <= 0) clearSlot(i);
                }
            }
        }

        /** 这个槽是否已经"攒够一包", 可以整包交接了. */
        protected boolean sendReady(int i){
            return slotBatch[i]
                ? slotAge[i] >= Math.max(forwardDelay, 0f)
                : (slotCount[i] >= itemCapacity || slotIdle[i] >= Math.max(idleSend, 0f));
        }

        /** 整包交给对向的打包带, 协议与 vanilla 完全一致. 一次最多交一包. */
        protected boolean sendSlot(int i, Building target){
            Item item = slotItem[i];
            if(item == null || slotCount[i] <= 0) return false;

            //对向也是交叉器: 走握手, 不碰它的 items/link.
            //否则下游一忙上游就只能回弹, 三四个交叉器串联时会变成肉眼可见的"回流".
            if(target instanceof StackConveyorJunctionBuild other){
                int amount = Math.min(slotCount[i], Math.max(1, itemCapacity));
                if(amount <= 0 || !other.tryAcceptFrom(this, item, amount)) return false;

                slotCount[i] -= amount;
                if(slotCount[i] <= 0){
                    clearSlot(i);
                }else{
                    slotBatch[i] = false;
                }
                noSleep();
                return true;
            }

            if(!(target instanceof StackConveyorBuild s)) return false;
            if(s.team != team || s.link != -1) return false;
            //对方已经存着别的物品时不要混进去
            if(s.items.total() > 0 && !s.items.has(item)) return false;

            int space = s.getMaximumAccepted(item) - s.items.get(item);
            if(space <= 0) return false;

            int amount = Math.min(slotCount[i], space);
            if(amount <= 0) return false;

            s.items.add(item, amount);
            s.lastItem = item;
            //和原版合金路由器(StackRouter)一致: 把接收方的 link 指向它自己,
            //这样它的 draw() 里 "来源格" 就是自己, 包直接出现在它身上, 不会从交叉器滑进去。
            //(原版 poofIn() 用的就是这一招; link != -1 同时仍表示"手里有包")
            //想恢复"从交叉器滑入"的观感, 把 outputSlide 设成 true 即可。
            s.link = outputSlide ? tile.pos() : s.tile.pos();
            s.cooldown = 1f;
            s.noSleep();

            slotCount[i] -= amount;
            //包出现在出口那格打包带上
            effectAt((i + 2) % 4, true);
            if(slotCount[i] <= 0){
                clearSlot(i);
            }else{
                //剩下的不足一包了, 按"单件累积"规则重新攒
                slotBatch[i] = false;
            }

            noSleep();
            return true;
        }

        /** 对向不是打包带时, 按单件倒出一个. */
        protected boolean unpackSlot(int i, Building target){
            Item item = slotItem[i];
            if(item == null || slotCount[i] <= 0) return false;
            if(target == null || target.team != team) return false;
            if(!canDump(target, item)) return false;
            if(!target.acceptItem(this, item)) return false;

            target.handleItem(this, item);
            slotCount[i]--;
            if(slotCount[i] <= 0){
                //包被彻底拆散: 在出口那格播"消失"
                effectAt((i + 2) % 4, false);
                clearSlot(i);
            }
            return true;
        }

        /** 往任意邻居倒一件(不会回吐给来源侧), 仅用于解死锁. */
        protected boolean forceDump(int i){
            Item item = slotItem[i];
            if(item == null || proximity.size == 0) return false;

            for(int k = 0; k < proximity.size; k++){
                Building other = proximity.get((k + cdump) % proximity.size);
                if(other == null || other.team != team) continue;
                //不回吐给来源侧, 否则会和上游形成循环
                if(relativeTo(other.tile.x, other.tile.y) == i) continue;
                if(!canDump(other, item)) continue;
                if(!other.acceptItem(this, item)) continue;

                other.handleItem(this, item);
                incrementDump(proximity.size);
                return true;
            }
            return false;
        }

        protected void clearSlot(int i){
            slotItem[i] = null;
            slotCount[i] = 0;
            slotAge[i] = 0f;
            slotIdle[i] = 0f;
            unpackCool[i] = 0f;
            slotBatch[i] = false;
        }

        /**
         * 在指定方向的<b>邻居</b>方块上播特效 —— 交叉器自己身上不播.<p>
         *
         * <p>语义和原版一致: 包离开某个打包带时播 {@code unloadEffect}, 出现在某个打包带上时播
         * {@code loadEffect}; 只是这个"某个"是相邻的那格打包带, 而不是交叉器本身.</p>
         *
         * @param dir  ／方向(0=东 1=北 2=西 3=南), 指向要播特效的那格
         * @param load true = 包出现; false = 包消失
         */
        protected void effectAt(int dir, boolean load){
            if(headless) return;

            Building other = nearby(dir);

            //只在"下面那格是打包带"时播; 交叉器自己/普通方块一律不播
            if(!(other instanceof StackConveyorBuild) || other instanceof StackConveyorJunctionBuild) return;

            var effect = load ? loadEffect : unloadEffect;
            if(effect != null) effect.at(other);
        }

        // ---------------------------------------------------------- 单件输入

        /** 来向 = "我这个方块指向来源的方向", 出口就是它的对向. */
        protected int sideOf(Building source){
            if(source == null || source.tile == null) return -1;
            int side = relativeTo(source.tile.x, source.tile.y);
            return side >= 0 && side <= 3 ? side : -1;
        }

        @Override
        public boolean acceptItem(Building source, Item item){
            if(!allowSingleInput) return false;

            int side = sideOf(source);
            if(side == -1) return false;
            if(slotCount[side] > 0 && slotItem[side] != item) return false;

            return slotCount[side] < slotCapacity();
        }

        @Override
        public void handleItem(Building source, Item item){
            int side = sideOf(source);

            if(side == -1){
                //来向不明: 落到 items 里, 由 receive() 的兜底逻辑就近倒出
                items.add(item, 1);
                lastItem = item;
                noSleep();
                return;
            }

            if(slotCount[side] == 0){
                slotItem[side] = item;
                slotBatch[side] = false;
                slotAge[side] = 0f;
            }
            if(slotItem[side] == item){
                slotCount[side] = Math.min(slotCount[side] + 1, slotCapacity());
            }
            slotIdle[side] = 0f;
            noSleep();
        }

        @Override
        public int acceptStack(Item item, int amount, Teamc source){
            if(!allowSingleInput) return 0;

            int side = source instanceof Building b ? sideOf(b) : -1;
            if(side == -1) return 0;
            if(slotCount[side] > 0 && slotItem[side] != item) return 0;

            return Math.min(amount, slotCapacity() - slotCount[side]);
        }

        @Override
        public void handleStack(Item item, int amount, Teamc source){
            int side = source instanceof Building b ? sideOf(b) : -1;

            if(side == -1){
                items.add(item, amount);
                lastItem = item;
                noSleep();
                return;
            }

            if(slotCount[side] == 0){
                slotItem[side] = item;
                slotBatch[side] = false;
                slotAge[side] = 0f;
            }
            if(slotItem[side] == item){
                slotCount[side] = Math.min(slotCount[side] + amount, slotCapacity());
            }
            slotIdle[side] = 0f;
            noSleep();
        }

        @Override
        public int removeStack(Item item, int amount){
            int removed = 0;

            for(int i = 0; i < 4 && removed < amount; i++){
                if(slotItem[i] != item || slotCount[i] <= 0) continue;

                int take = Math.min(slotCount[i], amount - removed);
                slotCount[i] -= take;
                removed += take;

                if(slotCount[i] <= 0) clearSlot(i);
            }

            if(removed < amount){
                removed += super.removeStack(item, amount - removed);
            }

            if(slotTotal() == 0){
                link = -1;
                pendingDir = -1;
                lastItem = null;
            }
            return removed;
        }

        @Override
        public void dropped(){
            //父类会把 link 指到"身后那格", 我们不用这个概念
            if(items.total() == 0){
                link = -1;
                pendingDir = -1;
            }
        }

        // ---------------------------------------------------------- 存档

        @Override
        public byte version(){
            return 1;
        }

        @Override
        public void write(Writes write){
            super.write(write);

            for(int i = 0; i < 4; i++){
                write.s(slotItem[i] == null ? -1 : slotItem[i].id);
                write.i(slotCount[i]);
                write.bool(slotBatch[i]);
                write.f(slotAge[i]);
            }
            write.b(pendingDir);
        }

        @Override
        public void read(Reads read, byte revision){
            super.read(read, revision);

            if(revision >= 1){
                for(int i = 0; i < 4; i++){
                    int id = read.s();
                    slotItem[i] = id < 0 ? null : content.item(id);
                    slotCount[i] = read.i();
                    slotBatch[i] = read.bool();
                    slotAge[i] = read.f();
                    slotIdle[i] = 0f;
                    unpackCool[i] = 0f;
                }
                pendingDir = read.b();
            }
        }

        // ---------------------------------------------------------- 绘制

        @Override
        public void draw(){
            Draw.rect(region, x, y);

            //默认不画物品贴图(避免遮挡线路), 玩家可在 设置 → 图形 里打开
            if(!showItems || slotTotal() <= 0) return;

            float z = Draw.z();
            Draw.z(Layer.block + 0.05f);

            for(int i = 0; i < 4; i++){
                if(slotCount[i] <= 0 || slotItem[i] == null) continue;

                //朝来向偏一点, 让四个方向的包分得开
                float ox = Geometry.d4x(i) * tilesize * 0.22f;
                float oy = Geometry.d4y(i) * tilesize * 0.22f;
                float size = itemSize * (0.6f + 0.4f * Mathf.clamp(slotCount[i] / (float)Math.max(itemCapacity, 1)));

                Draw.rect(slotItem[i].fullIcon, x + ox, y + oy, size, size);
            }

            //还没搬进槽的滞留包也画出来, 否则"卡在 items 里"完全看不见
            if(items.total() > 0){
                Item pending = items.first();
                if(pending != null){
                    Draw.rect(pending.fullIcon, x, y, itemSize, itemSize);
                }
            }

            Draw.z(z);
        }
    }
}
