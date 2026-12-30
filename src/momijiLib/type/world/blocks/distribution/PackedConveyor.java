package momijiLib.type.world.blocks.distribution;

import arc.Core;
import arc.func.Boolf;
import arc.graphics.g2d.TextureRegion;
import arc.math.Mathf;
import arc.math.geom.Geometry;
import arc.math.geom.Point2;
import arc.struct.Seq;
import arc.util.Nullable;
import mindustry.entities.units.BuildPlan;
import mindustry.input.Placement;
import mindustry.world.Block;
import mindustry.world.blocks.distribution.DirectionBridge;
import mindustry.world.blocks.distribution.ItemBridge;
import mindustry.world.blocks.distribution.StackConveyor;

/**
 * 可以被 JSON 定义的<b>打包传送带</b>方块.<p>
 *
 * <p>它继承原版 {@link StackConveyor}(所以速度/容量/贴图/三态/自动拼接全都沿用原版),
 * 只把建筑类换成 {@link HandshakeConveyorBuild} —— 也就是说, 由它铺出来的线在经过
 * {@link StackConveyorJunction} 时走"按方向握手", 不经过那个全局 {@code link} 标志.</p>
 *
 * <p>JSON 里用 {@code "type": "PackedConveyor"}; 可配置的字段与原版打包带一致
 * ({@code speed} / {@code recharge} / {@code itemCapacity} / {@code outputRouter} / ...),
 * 只有一个换算关系要记住:</p>
 * <pre>
 * 每送出一包所需 tick ≈ recharge / speed
 * 吞吐(件/秒)        ≈ itemCapacity × 60 ÷ (recharge / speed)
 * </pre>
 * <p>原版塑钢打包带: {@code speed = 4/60}, {@code recharge = 2}, {@code itemCapacity = 10}
 * → 30 tick 一包 → 约 20 件/秒.</p>
 *
 * <h3>拖动放置的两个替换字段</h3>
 * 原版 {@code StackConveyor} 没有 {@code junctionReplacement} / {@code bridgeReplacement}
 * (只有普通传送带和管道有), 所以打包带线拖过另一条打包带时不会自动放交叉器, 只能手动补.
 * 这里把这两个字段补上:
 * <ul>
 *   <li>{@code junctionReplacement} —— 拖过垂直线时换成这个方块(通常是打包带交叉器);</li>
 *   <li>{@code bridgeReplacement} —— 需要跨越时换成这个方块(支持 {@link ItemBridge} /
 *       {@link DirectionBridge}; 其它类型暂时跳过).</li>
 * </ul>
 *
 * @author teku191, deepseek-flash
 * @see StackConveyor
 * @see StackConveyorJunction
 * @since 2026-12-09
 */
public class PackedConveyor extends StackConveyor{

    /**
     * 拖动放置时, 遇到垂直交叉要换成的方块(通常是打包带交叉器).
     *
     * <p>必须允许为 null: ContentParser 会对"非 {@code @Nullable} 且没赋值"的字段直接报错,
     * 而外部/旧版 JSON 可能根本没写这两个字段.</p>
     */
    public @Nullable Block junctionReplacement;

    /** 拖动放置时, 遇到需要跨越的段落要换成的桥; 允许为 null, 此时不自动放桥. */
    public @Nullable Block bridgeReplacement;

    public PackedConveyor(String name){
        super(name);

        //mod 方块拿不到 block_colors.png 里的 squareSprite 判定, 默认是 true,
        //会让相邻传送带不画延伸段; 打包带必须是 false.
        squareSprite = false;
    }

    @Override
    public void load(){
        super.load();

        //逐张检查贴图, 缺哪张就用原版塑钢打包带的对应图顶上.
        //注意不能只判断"有没有底图": 传送带本体用的是 regions[-0/-1/-2] + edgeRegion + stackRegion,
        //只做了底图时这些仍是 error 贴图, 规划状态下会画出 error.
        if(!Core.atlas.has(name)){
            TextureRegion base = Core.atlas.find("plastanium-conveyor");

            region = base;
            fullIcon = base;
            uiIcon = base;
        }

        if(!Core.atlas.has(name + "-0")){
            regions = new TextureRegion[]{
                Core.atlas.find("plastanium-conveyor-0"),
                Core.atlas.find("plastanium-conveyor-1"),
                Core.atlas.find("plastanium-conveyor-2")
            };
        }

        if(!Core.atlas.has(name + "-edge")){
            edgeRegion = Core.atlas.find("plastanium-conveyor-edge");
        }

        if(!Core.atlas.has(name + "-stack")){
            stackRegion = Core.atlas.find("plastanium-conveyor-stack");
        }
    }

    @Override
    public Block getReplacement(BuildPlan req, Seq<BuildPlan> plans){
        Block junction = junctionFor(req, plans, junctionReplacement);
        return junction == null ? this : junction;
    }

    @Override
    public void handlePlacementLine(Seq<BuildPlan> plans){
        if(bridgeReplacement == null) return;

        boolean hasJunction = junctionReplacement != null;
        //"别把这些方块算作可跨越" —— 和第二段打包带/交叉器重合时应该放桥
        Boolf<Block> avoid = b -> b instanceof StackConveyor || b instanceof StackConveyorJunction;

        if(bridgeReplacement instanceof DirectionBridge bridge){
            Placement.calculateBridges(plans, bridge, hasJunction, avoid);
        }else if(bridgeReplacement instanceof ItemBridge bridge){
            Placement.calculateBridges(plans, bridge, hasJunction, avoid);
        }
    }

    /**
     * 交叉器替换判定, 逻辑照抄 {@code Conveyor.getReplacement}, 抽成静态方法是为了让
     * {@link PackedJunctionPlacement} 能对<b>原版打包带</b>复用同一套规则.
     *
     * @return 需要换成的方块, 不需要替换时返回 {@code null}
     */
    public static Block junctionFor(BuildPlan req, Seq<BuildPlan> plans, Block junctionReplacement){
        if(junctionReplacement == null) return null;

        //相邻计划里必须有"同一轴的来向和去向", 也就是这一格处在十字交叉点上
        Boolf<Point2> cont = p -> plans.contains(o -> o.x == req.x + p.x && o.y == req.y + p.y
            && (o.block instanceof StackConveyor || o.block instanceof StackConveyorJunction));

        return cont.get(Geometry.d4(req.rotation)) &&
            cont.get(Geometry.d4(req.rotation - 2)) &&
            req.tile() != null &&
            req.tile().block() instanceof StackConveyor &&
            Mathf.mod(req.tile().build.rotation - req.rotation, 2) == 1 ? junctionReplacement : null;
    }

    public class PackedConveyorBuild extends HandshakeConveyorBuild{
        public PackedConveyorBuild(){
            super(PackedConveyor.this);
        }
    }
}
