/* 作者: teku191, deepseek-flash */
package polyblock;

import arc.*;
import arc.func.*;
import arc.graphics.g2d.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.type.*;
import mindustry.world.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.meta.*;

import static mindustry.Vars.*;

/**
 * 异形方块的附属方块（1x1）。
 *
 * <p>它只负责占格并把所有交互转发给主方块，自身不持有任何状态。
 * 因为 {@code update = false}，它不会进入每帧更新组，几乎没有性能开销。</p>
 *
 * <p>永远不要把它当作独立方块使用。</p>
 */
public class PolyLink extends Block{

    public PolyLink(String name){
        super(name);

        update = false;
        destructible = true;
        solid = true;

        breakable = false;
        rebuildable = false;
        replaceable = false;
        alwaysReplace = false;
        inEditor = false;
        buildVisibility = BuildVisibility.hidden;

        // 附属块本身不值得走拆除动画：被"拆"时立刻消失，
        // 真正的拆除由 LinkBuild#onRemoved 转给主方块完成（带动画与返还）。
        instantDeconstruct = true;

        // 阴影由原版的逐格阴影贴图生成（BlockRenderer 里按 tile 填 1x1），
        // 附属格必须也开启，否则形状的影子会缺一块——也就是"附属块没有阴影"。
        hasShadow = true;
        drawCracks = false;
        drawArrow = false;
        drawTeamOverlay = false;
        configurable = false;
        unloadable = false;
        allowResupply = false;
        saveConfig = false;
        copyConfig = false;
        group = BlockGroup.none;
        sync = false;
        timers = 0;

        ambientSound = Sounds.none;
        placeSound = Sounds.none;
        breakSound = Sounds.none;
        destroySound = Sounds.none;
    }

    @Override
    public boolean isHidden(){
        return true;
    }

    @Override
    public boolean canBreak(Tile tile){
        // 只有绑定了主方块的附属块才允许被"拆"：
        // 拆除请求会落在附属格上（桌面右键、移动端框选都是），由 LinkBuild#onRemoved 转给主方块。
        // 这样就不依赖输入层，两个平台的行为一致。
        return tile != null && tile.build instanceof LinkBuild lb && lb.core != null && lb.core.isValid();
    }

    @Override
    public void loadIcon(){
        fullIcon = uiIcon = Core.atlas.find("error");
    }

    @Override
    public void load(){
        super.load();
        region = Core.atlas.find("error");
    }

    public class LinkBuild extends Building{
        /** 所属主方块。读档后由主方块的 ensureLinks() 重新绑定。 */
        public @Nullable PolyBlock.PolyBuild core;

        public void bind(PolyBlock.PolyBuild core){
            this.core = core;
        }

        //region 渲染

        @Override
        public void draw(){
            // 形状由主方块统一绘制
        }

        @Override
        public void drawSelect(){
            if(core != null) core.drawSelect();
        }

        @Override
        public TextureRegion getDisplayIcon(){
            return core == null ? block.uiIcon : core.getDisplayIcon();
        }

        @Override
        public String getDisplayName(){
            return core == null ? block.localizedName : core.getDisplayName();
        }

        //endregion

        //region 物品

        @Override
        public boolean acceptItem(Building source, Item item){
            return core != null && core.acceptItem(source, item);
        }

        @Override
        public void handleItem(Building source, Item item){
            if(core != null) core.handleItem(source, item);
        }

        @Override
        public int acceptStack(Item item, int amount, Teamc source){
            return core == null ? 0 : core.acceptStack(item, amount, source);
        }

        @Override
        public void handleStack(Item item, int amount, Teamc source){
            if(core != null) core.handleStack(item, amount, source);
        }

        @Override
        public int removeStack(Item item, int amount){
            return core == null ? 0 : core.removeStack(item, amount);
        }

        //endregion

        //region 液体

        @Override
        public boolean acceptLiquid(Building source, Liquid liquid){
            return core != null && core.acceptLiquid(source, liquid);
        }

        @Override
        public void handleLiquid(Building source, Liquid liquid, float amount){
            if(core != null) core.handleLiquid(source, liquid, amount);
        }

        //endregion

        //region 伤害

        @Override
        public void damage(float amount){
            if(core != null && core.isValid()) core.damage(amount);
        }

        @Override
        public float handleDamage(float amount){
            return core == null ? 0f : core.handleDamage(amount);
        }

        //endregion

        //region 载荷 / 配置

        @Override
        public boolean acceptPayload(Building source, Payload payload){
            return core != null && core.acceptPayload(source, payload);
        }

        @Override
        public void handlePayload(Building source, Payload payload){
            if(core != null) core.handlePayload(source, payload);
        }

        @Override
        public void handleUnitPayload(Unit unit, Cons<Payload> grabber){
            if(core != null) core.handleUnitPayload(unit, grabber);
        }

        @Override
        public void handleString(Object value){
            if(core != null) core.handleString(value);
        }

        //endregion

        //region 交互

        @Override
        public void tapped(){
            if(core == null){ return; }
            // 点附属格时把选中/配置转发给主方块，表现得像一个整体
            if(!core.block.consumesTap) core.tapped();
        }

        @Override
        public boolean canPickup(){
            return false;
        }

        @Override
        public void onRemoved(){
            // 附属块被拆掉时，让整个形状跟着拆。
            // 引擎会以 instantDeconstruct 立刻移除本格，这里只负责通知主方块，
            // 真正的拆除（动画、返还）由主方块走正常流程完成。
            if(state == null || state.isEditor() || net.client()) return;
            if(core == null || core.removing || core.deconstructQueued) return;
            if(!core.isValid()) return;

            core.deconstructQueued = true;
            core.awaitingDeconstruct = true;
            core.awaitingSince = Time.time;
        }

        //endregion
    }
}
