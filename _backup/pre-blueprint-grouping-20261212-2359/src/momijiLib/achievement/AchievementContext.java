package momijiLib.achievement;

import arc.util.Nullable;
import mindustry.ctype.UnlockableContent;
import mindustry.game.Team;
import mindustry.gen.*;
import mindustry.type.ItemStack;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.world.Block;
import mindustry.world.Tile;

/**
 * 一次触发器求值时的上下文.
 *
 * <p>不同事件往里面填不同的字段, 条件求值时只读. 所有字段都可能为 null,
 * 条件实现必须自己判空 (例如 "unit" 条件在 block_build 事件里天然不成立).</p>
 */
public class AchievementContext{

    public @Nullable Unit unit;
    public @Nullable Unit carrier;
    public @Nullable Building building;
    public @Nullable Building controlledBlock;
    public @Nullable Tile tile;
    public @Nullable Block block;
    public @Nullable Bullet bullet;
    public @Nullable Sector sector;
    public @Nullable Planet planet;
    public @Nullable Team team;
    public @Nullable UnlockableContent content;
    public @Nullable ItemStack stack;
    public @Nullable mindustry.game.Schematic loadout;
    public @Nullable Player player;
    public @Nullable String message;
    public @Nullable String host;
    public @Nullable String triggerName;

    public boolean breaking;
    public boolean server;

    /** 取"当前涉及的方块": 优先 block, 其次 building.block. */
    public @Nullable Block block(){
        if(block != null) return block;
        if(building != null) return building.block;
        if(tile != null) return tile.block();
        return null;
    }

    public @Nullable Building building(){
        if(building != null) return building;
        if(tile != null) return tile.build;
        return null;
    }

    /** 当前上下文对应的星球; 事件没带就退回战场状态. */
    public @Nullable Planet planet(){
        if(planet != null) return planet;
        if(sector != null) return sector.planet;
        if(mindustry.Vars.state.rules.sector != null) return mindustry.Vars.state.rules.sector.planet;
        return mindustry.Vars.state.rules.planet;
    }

    public @Nullable Sector sector(){
        if(sector != null) return sector;
        return mindustry.Vars.state.rules.sector;
    }
}
