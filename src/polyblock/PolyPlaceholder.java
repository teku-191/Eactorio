/* 作者: teku191, deepseek-flash */
package polyblock;

import arc.*;
import arc.util.*;
import mindustry.gen.*;
import mindustry.world.*;
import mindustry.world.blocks.ConstructBlock.*;
import mindustry.world.meta.*;

/**
 * 施工/拆除期占位方块（1x1）。
 *
 * <p>主方块只有 1x1，引擎在施工时只占住那一格，形状其余格子必须由本方块临时占住，
 * 否则别人可以往形状里塞东西。施工完成或被取消后它会自行移除。</p>
 */
public class PolyPlaceholder extends Block{

    public PolyPlaceholder(String name){
        super(name);

        update = true;
        destructible = true;
        solid = true;

        breakable = false;
        rebuildable = false;
        replaceable = false;
        alwaysReplace = false;
        inEditor = false;
        buildVisibility = BuildVisibility.hidden;

        hasShadow = false;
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
        return false;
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

    public class PlaceholderBuild extends Building{
        /** 主方块所在的格子（施工时是 ConstructBuild，拆除时先是被拆的方块）。 */
        public @Nullable Tile targetTile;
        /** 正在施工/拆除的方块类型。 */
        public @Nullable Block targetBlock;
        /** 施工中的 ConstructBuild，伤害会转给它。 */
        public @Nullable ConstructBuild construct;
        /**
         * 宽限 tick 数。
         * 拆除时本占位块是在主方块的 preChanged 里创建的，那一刻 ConstructBuild 还没放上去，
         * 所以不能立刻自毁，否则形状会闪一帧空洞。
         */
        public int grace = 3;

        public void bind(Tile target, Block targetBlock){
            this.targetTile = target;
            this.targetBlock = targetBlock;
            this.grace = 3;

            if(target.build instanceof ConstructBuild cb && cb.current == targetBlock){
                this.construct = cb;
                this.grace = 0;
            }
        }

        @Override
        public void updateTile(){
            if(targetTile == null || targetBlock == null){
                if(grace-- <= 0) tile.remove();
                return;
            }

            // 施工或拆除期间，主方块格上都会是 current == targetBlock 的 ConstructBuild
            if(targetTile.build instanceof ConstructBuild cb && cb.current == targetBlock){
                construct = cb;
                grace = 0;
                return;
            }

            if(grace-- <= 0) tile.remove();
        }

        @Override
        public void draw(){
        }

        @Override
        public void damage(float amount){
            if(construct != null && construct.isValid()) construct.damage(amount);
        }

        @Override
        public boolean canPickup(){
            return false;
        }
    }
}
