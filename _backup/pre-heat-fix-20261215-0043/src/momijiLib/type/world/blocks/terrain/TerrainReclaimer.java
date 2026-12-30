package momijiLib.type.world.blocks.terrain;

import arc.Core;
import arc.audio.Sound;
import arc.func.Cons;
import arc.graphics.Color;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Rect;
import arc.scene.ui.layout.Table;
import arc.struct.EnumSet;
import arc.struct.ObjectMap;
import arc.util.Nullable;
import arc.util.Log;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import arc.util.io.Reads;
import arc.util.io.Writes;
import arc.util.serialization.JsonValue;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.content.Fx;
import mindustry.gen.Sounds;
import mindustry.core.NetServer;
import mindustry.entities.Effect;
import mindustry.gen.Building;
import mindustry.mod.ContentParser;
import mindustry.mod.Mods;
import mindustry.world.blocks.storage.CoreBlock.CoreBuild;
import mindustry.gen.Icon;
import mindustry.graphics.Drawf;
import mindustry.graphics.Layer;
import mindustry.graphics.Pal;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.ui.Bar;
import mindustry.ui.Styles;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.blocks.ConstructBlock;
import mindustry.world.blocks.environment.Floor;
import mindustry.world.blocks.environment.ShallowLiquid;
import mindustry.world.meta.BlockFlag;
import mindustry.world.meta.Stat;
import mindustry.world.meta.StatUnit;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.Arrays;

import static mindustry.Vars.*;

/**
 * 地形回收器: 在朝向前方的一块方形区域内拆除环境方块, 或者铺设某个地板, 结束后可以把自身回收换成建造资源.
 *
 * <p>两种模式 (由 {@code floor} 是否为空决定):</p>
 * <ul>
 *     <li><b>清墙模式</b> ({@code floor == null}): 只拆"环境方块";</li>
 *     <li><b>铺地板模式</b> ({@code floor != null}): 把区域铺成指定地板.
 *     建筑/自然墙挡住的位置跳过 (标记红色), 已经是目标地板的位置跳过 (标记绿色),
 *     其余位置如果压着石块类 (Prop) 会先移除, 再铺地板.</li>
 * </ul>
 *
 * <p>工作流程:</p>
 * <ol>
 *     <li>统计区域内需要处理的格子数, 按"每格消耗"算出需求, 显示在液体/物品条上;</li>
 *     <li>需求全部满足后进入倒计时 ({@code startDelay}), 结束即开始逐排处理;</li>
 *     <li>排的方向垂直于方块朝向, 从靠近方块的一排开始, 处理完一排等待 {@code rowDelay};</li>
 *     <li>区域内全部处理完后, 面板出现"回收"按钮, 点击返还建造资源并移除自身.</li>
 * </ol>
 *
 * <p>"环境方块"的判定: {@code !isAir() && !hasBuilding() && !breakable}.
 * 也就是说自然墙/树/悬崖算环境方块, 而本来就能被单位打掉的石块类 (Prop) 不算, 玩家建筑也不算.</p>
 *
 * @since 2026-11-07
 * @author Momiji142857 (with DeepSeek)
 */
public class TerrainReclaimer extends Block{

    //region JSON 配置

    /** 方框最小/最大边长 (格). 会被强制成奇数, 保证与格子对齐. */
    public int minAreaSize = 3, maxAreaSize = 21;
    /** 放置时的默认边长. */
    public int defaultAreaSize = 5;

    /**
     * 要铺设的地板. 不为空时方块进入"铺地板"模式, 为空时保持原来的"拆除环境方块"模式.
     *
     * <p>注意这里必须声明成 {@link Block} 而不是 {@code Floor}: 原版 ContentParser 是按字段的反射类型
     * 去内容表里查的, 而内容表只注册了基础类型 (Block/Item/Liquid/...), 声明成 {@code Floor} 会直接报
     * "No content type for class: Floor". 是否真的是地板在 {@link #init()} 里检查.</p>
     */
    public @Nullable Block floor;

    /** 每拆除一格环境方块需要消耗的物品. */
    public ItemCost[] itemCosts = {};
    /** 每拆除一格环境方块需要消耗的液体. */
    public LiquidCost[] liquidCosts = {};

    /** 资源满足后到开始拆除的等待时间 (帧). */
    public float startDelay = 60f * 2f;
    /** 两排之间的停顿 (帧). */
    public float rowDelay = 60f * 0.5f;

    /** 回收时返还建造资源的比例, 1f = 100%. */
    public float refundPercent = 1f;

    /** 每拆一格播放的特效, 默认一格的拆除特效. */
    public @Nullable Effect clearEffect = Fx.breakBlock;
    /** 每拆一格播放的音效. */
    public @Nullable Sound clearSound = Sounds.blockBreak1;
    public float clearSoundVolume = 0.5f, clearSoundPitchMin = 0.8f, clearSoundPitchMax = 1.2f;

    /** 铺设地板时每格播放的特效, 默认原版建造特效. */
    public @Nullable Effect placeEffect = Fx.placeBlock;
    /** 铺设地板时每格播放的音效, 默认原版建造音效. */
    public @Nullable Sound placeSound = Sounds.blockPlace1;
    public float placeSoundVolume = 0.4f, placeSoundPitchMin = 0.8f, placeSoundPitchMax = 1.2f;

    /** 回收时在方块中央播放的特效, 大小跟随方块尺寸. */
    public @Nullable Effect finishEffect = Fx.breakBlock;

    /** 虚线框与标记的颜色. */
    public Color outlineColor = Pal.accent;
    /** 铺地板模式下, 被建筑/自然墙挡住的位置的标记颜色. */
    public Color blockedColor = Pal.remove;
    /** 铺地板模式下, 已经是目标地板的位置的标记颜色. */
    public Color doneColor = Pal.heal;
    /** 铺地板模式下, 有可开采矿物的位置的颜色 (铺上去会把矿物毁掉). */
    public Color oreColor = Pal.lightOrange;
    /** 铺设时把液体地板 (浅滩/矿渣等) 列为不可铺设. */
    public boolean skipLiquidFloors = true;
    /** 虚线框透明度. */
    public float outlineAlpha = 0.55f;

    /** 标记方块的闪烁速度: Mathf.PI / 20 正好是 20 秒一个循环 (absin 的周期是 π / speed). */
    public float markerBlinkSpeed = Mathf.PI / 20f;
    /** 标记方块相对格子大小的缩放, 1 = 正好一格. */
    public float markerSize = 1f;

    //endregion

    public TerrainReclaimer(String name){
        super(name);

        update = true;
        solid = true;
        rotate = true;
        rotateDraw = false;
        configurable = true;
        //回收指令是 Boolean, 不能让上一次的配置跟着蓝图/放置带进来
        saveConfig = false;
        sync = true;
        hasItems = true;
        hasLiquids = true;
        destructible = true;
        flags = EnumSet.of(BlockFlag.synced);
    }

    //region JSON 结构

    /** 每格物品消耗. amount 支持小数, 总量会向上取整. */
    public static class ItemCost{
        public Item item;
        public float amount = 1f;
    }

    /** 每格液体消耗. */
    public static class LiquidCost{
        public Liquid liquid;
        public float amount = 1f;
    }

    //endregion

    //region 简写解析

    /** 是否已经尝试注册过简写解析器. */
    private static boolean shorthandInstalled = false;

    /**
     * 给 {@link ItemCost} 注册"物品/数量"简写解析, 让 JSON 里这两种写法都可用:
     *
     * <ul>
     *     <li>对象写法: {@code {"item": "copper", "amount": 0.5}}</li>
     *     <li>简写写法: {@code "copper/0.5"} (数量可以带小数, 省略则为 1)</li>
     * </ul>
     *
     * <p>原版只在 {@code ContentParser.internalRead()} 里给 {@link ItemStack} / {@link LiquidStack} 这类
     * 内置类型硬编码了 "名字/数量" 的字符串简写, 自定义类没有; 而 {@code ContentParser} 又没有公开的
     * 注册接口 ({@code classParsers} 是包私有字段, {@code FieldParser} 是私有内部接口), 所以这里用
     * 反射把解析器塞进它的表里. 失败只会打一条警告, 对象写法仍然可用.</p>
     *
     * <p>必须在 JSON 内容解析之前调用 —— 也就是 {@code loadContent()} 里.</p>
     */
    public static void installShorthandParser(){
        if(shorthandInstalled) return;
        shorthandInstalled = true;

        try{
            Field parserField = Mods.class.getDeclaredField("parser");
            parserField.setAccessible(true);
            Object contentParser = parserField.get(Vars.mods);

            Field mapField = ContentParser.class.getDeclaredField("classParsers");
            mapField.setAccessible(true);
            @SuppressWarnings("rawtypes")
            ObjectMap map = (ObjectMap)mapField.get(contentParser);

            Class<?> fieldParser = Class.forName("mindustry.mod.ContentParser$FieldParser");
            Object proxy = Proxy.newProxyInstance(ContentParser.class.getClassLoader(), new Class<?>[]{fieldParser},
                (p, method, args) -> {
                    if(method.getName().equals("parse") && args != null && args.length == 2 && args[1] instanceof JsonValue data){
                        return parseItemCost(data);
                    }
                    return null;
                });

            map.put(ItemCost.class, proxy);
            Log.info("[MomijiLib] 已注册 ItemCost 的 \"物品/数量\" 简写解析.");
        }catch(Throwable error){
            Log.warn("[MomijiLib] ItemCost 简写解析注册失败, 只能使用对象写法: @", error.toString());
        }
    }

    private static ItemCost parseItemCost(JsonValue data){
        ItemCost cost = new ItemCost();
        String name;
        float amount = 1f;

        if(data.isString()){
            String value = data.asString();
            int slash = value.indexOf('/');
            name = (slash < 0 ? value : value.substring(0, slash)).trim();
            if(slash >= 0){
                try{
                    amount = Float.parseFloat(value.substring(slash + 1).trim());
                }catch(NumberFormatException e){
                    throw new IllegalArgumentException("ItemCost 的数量不是数字: " + value);
                }
            }
        }else if(data.isObject()){
            name = data.getString("item", null);
            amount = data.getFloat("amount", 1f);
        }else{
            throw new IllegalArgumentException("ItemCost 写法错误, 应为 {\"item\": ..., \"amount\": ...} 或 \"物品/数量\": " + data);
        }

        if(name == null) throw new IllegalArgumentException("ItemCost 缺少 item 字段.");
        cost.item = content.item(name);
        cost.amount = amount;

        if(cost.item == null) throw new IllegalArgumentException("ItemCost 里找不到物品: " + name);
        return cost;
    }

    //endregion

    //region 初始化

    @Override
    public void init(){
        //floor 声明成 Block 只是为了能被 JSON 解析, 这里检查它到底是不是地板
        if(floor != null && !(floor instanceof Floor)){
            Log.warn("[MomijiLib] TerrainReclaimer '@' 的 floor '@' 不是地板方块, 已忽略并回退到清墙模式.", name, floor.name);
            floor = null;
        }

        //方框必须与格子对齐: 边长强制为奇数
        if(minAreaSize % 2 == 0) minAreaSize++;
        if(maxAreaSize % 2 == 0) maxAreaSize--;
        maxAreaSize = Math.max(minAreaSize, maxAreaSize);
        defaultAreaSize = Mathf.clamp(defaultAreaSize, minAreaSize, maxAreaSize);
        if(defaultAreaSize % 2 == 0) defaultAreaSize = Math.min(defaultAreaSize + 1, maxAreaSize);

        //容量取最大范围时的总需求, 单格需求上限由 getMaximumAccepted / acceptLiquid 单独限制
        float maxTiles = (float)maxAreaSize * maxAreaSize;
        int totalItems = 1;
        for(ItemCost cost : itemCosts){
            if(cost == null || cost.item == null) continue;
            totalItems += Mathf.ceil(maxTiles * cost.amount);
        }
        itemCapacity = Math.max(itemCapacity, totalItems);

        float totalLiquids = 1f;
        for(LiquidCost cost : liquidCosts){
            if(cost == null || cost.liquid == null) continue;
            totalLiquids += maxTiles * cost.amount;
        }
        liquidCapacity = Math.max(liquidCapacity, totalLiquids);

        config(Integer.class, (TerrainReclaimerBuild build, Integer size) -> build.setAreaSize(size));
        config(Boolean.class, (TerrainReclaimerBuild build, Boolean recycle) -> {
            if(Boolean.TRUE.equals(recycle)) build.recycle();
        });

        super.init();
    }

    //endregion

    //region 区域几何

    /** 计算出方框的世界坐标矩形. {@code area} 是边长 (格). */
    public Rect getRect(Rect rect, float x, float y, int rotation, int area){
        rect.setCentered(x, y, area * tilesize);
        float len = tilesize * (area + size) / 2f;
        rect.x += Geometry.d4x(rotation) * len;
        rect.y += Geometry.d4y(rotation) * len;
        return rect;
    }

    /** @return 该方块是不是"环境方块"(自然墙/树/悬崖). 这种方块会被本机器拆除(清墙模式)或挡住铺设(铺地板模式). */
    public boolean removable(@Nullable Block block){
        return block != null && !block.isAir() && !block.hasBuilding() && !block.breakable;
    }

    /** @return 该方块是不是"石块类"(可以被单位直接打掉的 Prop), 铺地板时会被移除. */
    public boolean prop(@Nullable Block block){
        return block != null && !block.isAir() && !block.hasBuilding() && block.breakable;
    }

    /** @return 是否处于"铺地板"模式. */
    public boolean paving(){
        return floor != null;
    }

    /** @return 这个地板是不是液体地板 (浅滩/矿渣/水/焦油之类). */
    public boolean liquidFloor(@Nullable Floor floor){
        return floor != null && (floor.isLiquid || floor instanceof ShallowLiquid);
    }

    /** @return 这个格子上的矿物会不会被铺地板毁掉 (矿石 overlay, 或者本身就是可开采地板如沙/石墨). */
    public boolean mineral(Tile tile){
        return tile.overlay().itemDrop != null || tile.floor().itemDrop != null;
    }

    //endregion

    //region 统计与界面

    @Override
    public void setStats(){
        super.setStats();

        stats.add(Stat.input, table -> {
            table.left();
            table.add("[lightgray]" + Core.bundle.get("momiji.reclaimer.cost") + "[]").left();
            table.row();

            for(ItemCost cost : itemCosts){
                if(cost == null || cost.item == null) continue;
                table.image(cost.item.uiIcon).size(20f).padRight(4f);
                table.add(Strings.autoFixed(cost.amount, 2) + " " + cost.item.localizedName).padRight(12f).left();
                table.row();
            }
            for(LiquidCost cost : liquidCosts){
                if(cost == null || cost.liquid == null) continue;
                table.image(cost.liquid.uiIcon).size(20f).padRight(4f);
                table.add(Strings.autoFixed(cost.amount, 2) + " " + cost.liquid.localizedName).padRight(12f).left();
                table.row();
            }

            if(paving()){
                table.add("[lightgray]" + Core.bundle.get("momiji.reclaimer.floor") + "[]").left();
                table.row();
                table.image(floor.uiIcon).size(20f).padRight(4f);
                table.add(floor.localizedName).left();
            }
        });

        stats.add(Stat.range, minAreaSize + " - " + maxAreaSize, StatUnit.blocks);
        stats.add(Stat.output, table -> table.add(Core.bundle.format("momiji.reclaimer.refund", Mathf.round(refundPercent * 100f))));
    }

    @Override
    public void setBars(){
        super.setBars();

        for(ItemCost cost : itemCosts){
            if(cost == null || cost.item == null) continue;
            Item item = cost.item;
            addBar("reclaimer-item-" + item.name, entity -> {
                TerrainReclaimerBuild build = (TerrainReclaimerBuild)entity;
                return new Bar(
                    () -> Core.bundle.format("momiji.reclaimer.item", item.localizedName, build.items.get(item), build.itemRequirement(item)),
                    () -> item.color,
                    () -> {
                        int req = build.itemRequirement(item);
                        return req <= 0 ? 0f : Mathf.clamp(build.items.get(item) / (float)req);
                    });
            });
        }

        for(LiquidCost cost : liquidCosts){
            if(cost == null || cost.liquid == null) continue;
            Liquid liquid = cost.liquid;
            addBar("reclaimer-liquid-" + liquid.name, entity -> {
                TerrainReclaimerBuild build = (TerrainReclaimerBuild)entity;
                return new Bar(
                    () -> Core.bundle.format("momiji.reclaimer.liquid", liquid.localizedName, Strings.autoFixed(build.liquids.get(liquid), 1), Strings.autoFixed(build.liquidRequirement(liquid), 1)),
                    liquid::barColor,
                    () -> {
                        float req = build.liquidRequirement(liquid);
                        return req <= 0f ? 0f : Mathf.clamp(build.liquids.get(liquid) / req);
                    });
            });
        }

        addBar("reclaimer-progress", entity -> {
            TerrainReclaimerBuild build = (TerrainReclaimerBuild)entity;
            return new Bar(
                () -> Core.bundle.format("momiji.reclaimer.clearing", build.rowIndex, build.areaSize),
                () -> Pal.accent,
                build::progressFraction);
        });
    }

    @Override
    public void drawPlace(int x, int y, int rotation, boolean valid){
        super.drawPlace(x, y, rotation, valid);

        Drawf.dashRect(valid ? Pal.accent : Pal.remove, getRect(Tmp.r1, x * tilesize + offset, y * tilesize + offset, rotation, defaultAreaSize));
    }

    //endregion

    public class TerrainReclaimerBuild extends Building{
        public static final int STATE_IDLE = 0, STATE_WAIT = 1, STATE_CLEARING = 2, STATE_DONE = 3;

        /** 当前状态. */
        public int state = STATE_IDLE;
        /** 用户设置的方框边长 (格). */
        public int areaSize;
        /** 正在拆的排号. */
        public int rowIndex;
        /** 当前排/等待的计时. */
        public float rowTimer, delayTimer;
        /** 本次任务的可拆除格数. */
        public int requiredCount;
        /** 待铺设格子里含可开采矿物的格数 (用于面板提示). */
        public int mineralCount;

        public int[] itemReq = new int[content.items().size];
        public float[] liquidReq = new float[content.liquids().size];

        protected int lastTileChanges = Integer.MIN_VALUE;

        //region 区域

        public int half(){
            return areaSize / 2;
        }

        /** 遍历方框内的所有格子. */
        public void eachAreaTile(Cons<Tile> cons){
            Rect rect = getRect(Tmp.r1, x, y, rotation, areaSize);
            int x1 = Mathf.floor(rect.x / tilesize), x2 = Mathf.floor((rect.x + rect.width - 1f) / tilesize);
            int y1 = Mathf.floor(rect.y / tilesize), y2 = Mathf.floor((rect.y + rect.height - 1f) / tilesize);

            for(int tx = x1; tx <= x2; tx++){
                for(int ty = y1; ty <= y2; ty++){
                    Tile tile = world.tile(tx, ty);
                    //注意: Tile.worldx()/worldy() 返回的就是格子中心 (格子范围是 [x*tilesize - tilesize/2, ...))
                    if(tile != null && rect.contains(tile.worldx(), tile.worldy())){
                        cons.get(tile);
                    }
                }
            }
        }

        /** @return 这个格子属于第几排; 0 = 最靠近方块的一排. */
        public int rowOf(Tile tile){
            float dirX = Geometry.d4x(rotation), dirY = Geometry.d4y(rotation);
            float dst = (tile.worldx() - x) * dirX + (tile.worldy() - y) * dirY;
            return Mathf.clamp(Mathf.floor((dst - size * tilesize / 2f) / tilesize), 0, areaSize - 1);
        }

        public static final int TILE_PENDING = 0, TILE_BLOCKED = 1, TILE_DONE = 2;

        /** 铺地板模式下每个格子的分类: 待铺(0) / 被挡住(1) / 已经是目标地板(2). */
        public int classify(Tile tile){
            Block b = tile.block();

            //建筑, 或者自然墙/树/悬崖: 这里不能铺, 标红
            if(b.hasBuilding() || removable(b)) return TILE_BLOCKED;

            //已经是目标地板: 标绿
            if(tile.floor() == floor) return TILE_DONE;

            //液体地板 (浅滩/矿渣等): 按配置跳过, 也算被挡住
            if(skipLiquidFloors && liquidFloor(tile.floor())) return TILE_BLOCKED;

            return TILE_PENDING;
        }

        //endregion

        //region 需求

        public int itemRequirement(Item item){
            return item == null ? 0 : itemReq[item.id];
        }

        public float liquidRequirement(Liquid liquid){
            return liquid == null ? 0f : liquidReq[liquid.id];
        }

        /** 按当前格数重算需求. */
        public void rebuildRequirements(){
            Arrays.fill(itemReq, 0);
            Arrays.fill(liquidReq, 0f);

            for(ItemCost cost : itemCosts){
                if(cost == null || cost.item == null) continue;
                itemReq[cost.item.id] = Mathf.ceil(requiredCount * cost.amount);
            }

            for(LiquidCost cost : liquidCosts){
                if(cost == null || cost.liquid == null) continue;
                liquidReq[cost.liquid.id] = requiredCount * cost.amount;
            }
        }

        /** 统计方框内需要处理的格数并重算需求. */
        public void recalc(){
            int[] count = {0};
            int[] ores = {0};
            eachAreaTile(tile -> {
                if(paving()){
                    if(classify(tile) == TILE_PENDING){
                        count[0]++;
                        if(mineral(tile)) ores[0]++;
                    }
                }else if(removable(tile.block())){
                    count[0]++;
                }
            });

            requiredCount = count[0];
            mineralCount = ores[0];
            rebuildRequirements();
        }

        public boolean filled(){
            for(ItemCost cost : itemCosts){
                if(cost == null || cost.item == null) continue;
                if(items.get(cost.item) < itemReq[cost.item.id]) return false;
            }

            for(LiquidCost cost : liquidCosts){
                if(cost == null || cost.liquid == null) continue;
                if(liquids.get(cost.liquid) < liquidReq[cost.liquid.id] - 0.001f) return false;
            }

            return true;
        }

        public void consumeRequirements(){
            for(ItemCost cost : itemCosts){
                if(cost == null || cost.item == null) continue;
                items.remove(cost.item, itemReq[cost.item.id]);
            }

            for(LiquidCost cost : liquidCosts){
                if(cost == null || cost.liquid == null) continue;
                liquids.remove(cost.liquid, liquidReq[cost.liquid.id]);
            }
        }

        //endregion

        //region 流程

        @Override
        public void created(){
            if(areaSize <= 0) areaSize = defaultAreaSize;
        }

        public void setAreaSize(int size){
            int clamped = Mathf.clamp(size, minAreaSize, maxAreaSize);
            if(clamped % 2 == 0){
                clamped += clamped >= maxAreaSize ? -1 : 1;
            }
            if(clamped == areaSize) return;

            areaSize = clamped;
            //尺寸变了就重置流程, 已存的资源保留 (需求会按新格数重算)
            resetProgress();
        }

        public void resetProgress(){
            state = STATE_IDLE;
            rowIndex = 0;
            rowTimer = 0f;
            delayTimer = 0f;
            lastTileChanges = Integer.MIN_VALUE;
            syncNow();
        }

        public void beginClearing(){
            if(net.client()) return;

            consumeRequirements();
            state = STATE_CLEARING;
            rowIndex = 0;
            rowTimer = 0f;
            syncNow();

            //倒计时结束立刻处理第一排
            processRow(0);
            rowIndex = 1;
            if(rowIndex >= areaSize){
                state = STATE_DONE;
                syncNow();
            }
        }

        /** 处理一排 (拆除或铺设). */
        public void processRow(int row){
            eachAreaTile(tile -> {
                if(rowOf(tile) != row) return;

                if(paving()){
                    //建筑/自然墙/已经是目标地板的位置跳过
                    if(classify(tile) != TILE_PENDING) return;

                    if(!net.client()){
                        //先移除挡路的石块, 再铺地板
                        if(prop(tile.block())) tile.setNet(Blocks.air);
                        tile.setFloorNet(floor);
                    }

                    if(!headless){
                        if(placeEffect != null && placeEffect != Fx.none){
                            placeEffect.at(tile.worldx(), tile.worldy(), 1f);
                        }
                        if(placeSound != null && placeSound != Sounds.none){
                            placeSound.at(tile.worldx(), tile.worldy(), Mathf.random(placeSoundPitchMin, placeSoundPitchMax), placeSoundVolume);
                        }
                    }
                    return;
                }

                if(!removable(tile.block())) return;

                if(!net.client()){
                    //setNet 会让客户端同步移除这个方块
                    tile.setNet(Blocks.air);
                }

                if(!headless){
                    if(clearEffect != null && clearEffect != Fx.none){
                        clearEffect.at(tile.worldx(), tile.worldy(), 1f);
                    }
                    if(clearSound != null && clearSound != Sounds.none){
                        clearSound.at(tile.worldx(), tile.worldy(), Mathf.random(clearSoundPitchMin, clearSoundPitchMax), clearSoundVolume);
                    }
                }
            });
        }

        /** 全部处理完后的回收. */
        public void recycle(){
            if(state != STATE_DONE || net.client()) return;

            CoreBuild core = team.core();
            if(core != null && refundPercent > 0f){
                int[] refund = new int[content.items().size];
                for(ItemStack stack : requirements){
                    if(stack == null || stack.item == null) continue;
                    refund[stack.item.id] += Mathf.ceil(stack.amount * refundPercent);
                }

                for(Item item : content.items()){
                    if(refund[item.id] > 0){
                        core.items.add(item, refund[item.id]);
                    }
                }
            }

            if(!headless && finishEffect != null && finishEffect != Fx.none){
                finishEffect.at(x, y, size);
            }

            //走原版拆解流程: 播特效/音效, 同步移除, 触发事件
            ConstructBlock.deconstructFinish(tile, block, null);
        }

        @Override
        public void updateTile(){
            if(areaSize <= 0) areaSize = defaultAreaSize;

            if(state == STATE_DONE) return;

            if(state == STATE_CLEARING){
                rowTimer += delta();
                float delay = Math.max(rowDelay, 0.0001f);

                //客户端也按同样的节奏"处理"一遍: 它不会真的改地形 (processRow 内有 net.client() 判断),
                //只是同步播放特效和音效, 真正的地形改动由服务端 setNet / setFloorNet 下发
                while(rowIndex < areaSize && rowTimer >= delay){
                    rowTimer -= delay;
                    processRow(rowIndex);
                    rowIndex++;
                }

                if(rowIndex >= areaSize){
                    state = STATE_DONE;
                    syncNow();
                }
                return;
            }

            //空闲/等待: 统计并检查资源
            if(lastTileChanges != world.tileChanges || lastTileChanges == Integer.MIN_VALUE){
                lastTileChanges = world.tileChanges;
                recalc();
            }

            //区域内没有可拆除的方块: 直接可以回收
            if(requiredCount <= 0){
                state = STATE_DONE;
                syncNow();
                return;
            }

            if(filled()){
                if(state == STATE_IDLE){
                    state = STATE_WAIT;
                    delayTimer = 0f;
                    syncNow();
                }

                if(!net.client()){
                    delayTimer += delta();
                    if(delayTimer >= startDelay){
                        beginClearing();
                    }
                }
            }else if(state == STATE_WAIT){
                state = STATE_IDLE;
                delayTimer = 0f;
                syncNow();
            }
        }

        public float progressFraction(){
            if(state == STATE_DONE) return 1f;
            if(state == STATE_CLEARING) return areaSize <= 0 ? 1f : rowIndex / (float)areaSize;
            if(state == STATE_WAIT) return startDelay <= 0f ? 1f : Mathf.clamp(delayTimer / startDelay);
            return 0f;
        }

        /** 让服务端立刻把状态推给客户端. */
        protected void syncNow(){
            if(net.server() && net.active() && !net.client()){
                NetServer.syncBuilding(this);
            }
        }

        //endregion

        //region 输入

        @Override
        public int getMaximumAccepted(Item item){
            return item == null ? 0 : itemReq[item.id];
        }

        @Override
        public boolean acceptItem(Building source, Item item){
            if(state != STATE_IDLE || item == null) return false;
            return itemReq[item.id] > 0 && items.get(item) < itemReq[item.id];
        }

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid){
            if(state != STATE_IDLE || liquid == null) return false;
            return liquidReq[liquid.id] > 0f && liquids.get(liquid) < liquidReq[liquid.id] - 0.001f;
        }

        //endregion

        //region 界面

        @Override
        public void buildConfiguration(Table table){
            table.clearChildren();
            table.background(Styles.black6);
            table.top().left();
            table.margin(4f);

            table.table(t -> {
                t.left();
                t.button(Icon.left, Styles.emptyi, () -> configure(areaSize - 2)).size(36f)
                    .disabled(b -> areaSize <= minAreaSize);
                t.add(Core.bundle.format("momiji.reclaimer.size", areaSize)).padLeft(8f).padRight(8f);
                t.button(Icon.right, Styles.emptyi, () -> configure(areaSize + 2)).size(36f)
                    .disabled(b -> areaSize >= maxAreaSize);
            }).left();
            table.row();

            table.label(() -> statusText()).color(Color.lightGray).left().padTop(4f).padBottom(4f);
            table.row();

            //有矿物会被铺掉时给个提示
            if(paving() && mineralCount > 0 && state != STATE_DONE){
                table.add(Core.bundle.format("momiji.reclaimer.orewarning", mineralCount)).color(oreColor)
                    .left().width(210f).wrap().padTop(2f).padBottom(4f);
                table.row();
            }

            if(state == STATE_DONE){
                table.button(Core.bundle.get("momiji.reclaimer.recycle"), Icon.ok, () -> configure(true))
                    .size(180f, 42f).padTop(2f);
            }
        }

        public String statusText(){
            return switch(state){
                case STATE_WAIT -> Core.bundle.format("momiji.reclaimer.waiting", Mathf.ceil(Math.max(startDelay - delayTimer, 0f) / 60f));
                case STATE_CLEARING -> Core.bundle.format(paving() ? "momiji.reclaimer.paving" : "momiji.reclaimer.clearing", Math.min(rowIndex + 1, areaSize), areaSize);
                case STATE_DONE -> Core.bundle.get("momiji.reclaimer.done");
                default -> Core.bundle.format(paving() ? "momiji.reclaimer.remaining.pave" : "momiji.reclaimer.remaining", requiredCount);
            };
        }

        //endregion

        //region 绘制

        @Override
        public void draw(){
            super.draw();

            //虚线框始终显示
            //Layer.darkness(80) 会在方块上盖一层暗光, 所以画在它上面; 同时低于飞行单位 (flyingUnitLow = 90)
            Draw.draw(Layer.flyingUnitLow - 2f, () -> {
                Drawf.dashRect(Tmp.c1.set(outlineColor).a(outlineAlpha), getRect(Tmp.r1, x, y, rotation, areaSize));
            });

            //区域内每个格子叠一个闪烁方块 (正好一格大小, 不旋转)
            // 清墙模式: 只标可拆的环境方块
            // 铺地板模式: 待铺 = outlineColor, 被建筑/自然墙挡住 = blockedColor, 已是目标地板 = doneColor
            if(state != STATE_DONE && requiredCount > 0){
                float alpha = 0.2f + 0.8f * Mathf.absin(Time.time * markerBlinkSpeed, 1f, 1f);
                float radius = tilesize / 2f * markerSize;

                Draw.draw(Layer.flyingUnitLow - 1f, () -> {
                    eachAreaTile(tile -> {
                        if(paving()){
                            int cls = classify(tile);
                            Color color;
                            if(cls == TILE_BLOCKED){
                                color = blockedColor;
                            }else if(cls == TILE_DONE){
                                color = doneColor;
                            }else if(mineral(tile)){
                                //铺上去会把矿物毁掉, 用橙色提示
                                color = oreColor;
                            }else{
                                color = outlineColor;
                            }
                            //用 4 参 color(): Draw.color(Color) 会把透明度重置成颜色自身的 alpha, 闪烁就没了
                            Draw.color(color.r, color.g, color.b, alpha);
                            Fill.square(tile.worldx(), tile.worldy(), radius, 0f);
                        }else if(removable(tile.block())){
                            Draw.color(outlineColor.r, outlineColor.g, outlineColor.b, alpha);
                            Fill.square(tile.worldx(), tile.worldy(), radius, 0f);
                        }
                    });

                    Draw.reset();
                });
            }
        }

        //endregion

        //region 序列化

        @Override
        public Object config(){
            return areaSize;
        }

        @Override
        public byte version(){
            return 1;
        }

        @Override
        public void write(Writes write){
            super.write(write);

            write.s((short)areaSize);
            write.b((byte)state);
            write.i(rowIndex);
            write.f(rowTimer);
            write.f(delayTimer);
            write.i(requiredCount);
        }

        @Override
        public void read(Reads read, byte revision){
            super.read(read, revision);

            if(revision >= 1){
                areaSize = read.s();
                int st = read.b();

                rowIndex = read.i();
                rowTimer = read.f();
                delayTimer = read.f();
                requiredCount = read.i();

                state = Mathf.clamp(st, 0, STATE_DONE);
                if(areaSize <= 0) areaSize = defaultAreaSize;

                //需求是确定性的, 按读回来的格数重算即可
                rebuildRequirements();
                lastTileChanges = Integer.MIN_VALUE;
            }
        }

        //endregion
    }
}
