package momijiLib.achievement;

import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.content.Liquids;
import mindustry.content.TechTree;
import mindustry.ctype.UnlockableContent;
import mindustry.game.Team;
import mindustry.gen.Building;
import mindustry.gen.Iconc;
import mindustry.gen.Unit;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.type.UnitType;
import mindustry.world.Block;
import mindustry.world.Tile;
import mindustry.world.meta.BuildVisibility;

import static mindustry.Vars.*;

/**
 * 条件树: 一个 JSON 对象就是一组 AND 条件, 支持 all/any/not 嵌套.
 *
 * <p>这是触发器 DSL 的叶子集合, 和事件源完全解耦: 同一个条件既能用在事件上, 也能用在轮询上.
 * 新增条件时只需要在 {@link #leaf(String, Jval)} 里加一个分支.</p>
 */
public interface AchievementCondition{

    boolean test(AchievementContext ctx);

    /** 常真条件, 用于没有 where 的情况. */
    AchievementCondition TRUE = ctx -> true;

    static AchievementCondition parse(Jval value){
        if(value == null || !value.isObject()) return TRUE;

        Seq<AchievementCondition> children = new Seq<>();
        for(var entry : value.asObject()){
            String key = entry.key;
            Jval val = entry.value;

            switch(key){
                case "all" -> {
                    if(val.isArray()){
                        for(Jval child : val.asArray()) children.add(parse(child));
                    }
                }
                case "any" -> {
                    Seq<AchievementCondition> any = new Seq<>();
                    if(val.isArray()){
                        for(Jval child : val.asArray()) any.add(parse(child));
                    }
                    children.add(ctx -> {
                        for(var c : any) if(c.test(ctx)) return true;
                        return false;
                    });
                }
                case "not" -> {
                    AchievementCondition inner = parse(val);
                    children.add(ctx -> !inner.test(ctx));
                }
                default -> children.add(leaf(key, val));
            }
        }

        return ctx -> {
            for(var c : children) if(!c.test(ctx)) return false;
            return true;
        };
    }

    // ------------------------------------------------------------------
    // 叶子条件
    // ------------------------------------------------------------------

    private static AchievementCondition leaf(String key, Jval val){
        switch(key){
            case "team" -> {
                return ctx -> teamMatches(ctx.team, val);
            }
            case "campaign" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> state.isCampaign() == expected;
            }
            case "planet" -> {
                return ctx -> planetMatches(ctx.planet(), val);
            }
            case "sector" -> {
                return ctx -> sectorMatches(ctx.sector(), val);
            }
            case "wave" -> {
                return ctx -> compare(state.wave, val);
            }
            case "attackMode" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> state.rules.attackMode == expected;
            }
            case "buildingsBuilt" -> {
                return ctx -> compare(state.stats.buildingsBuilt, val);
            }
            case "buildingsDestroyed" -> {
                return ctx -> compare(state.stats.buildingsDestroyed, val);
            }
            case "breaking" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> ctx.breaking == expected;
            }
            case "isServer" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> net.server() == expected;
            }
            case "modCount" -> {
                return ctx -> compare(mods.list().size, val);
            }
            case "otherModCount" -> {
                return ctx -> {
                    int count = 0;
                    var self = mods.getMod(momijiLib.LibLoad.class);
                    for(var loaded : mods.list()){
                        if(loaded != self) count++;
                    }
                    return compare(count, val);
                };
            }
            case "modLoaded" -> {
                Seq<String> names = new Seq<>();
                if(val.isArray()){
                    for(Jval v : val.asArray()) names.add(v.asString());
                }else{
                    names.add(val.asString());
                }
                return ctx -> {
                    for(var loaded : mods.list()){
                        for(String name : names){
                            if(loaded.name.equalsIgnoreCase(name)
                                || (loaded.meta != null && loaded.meta.name.equalsIgnoreCase(name))){
                                return true;
                            }
                        }
                    }
                    return false;
                };
            }
            case "playerCount" -> {
                return ctx -> compare(mindustry.gen.Groups.player.size(), val);
            }
            case "block" -> {
                return ctx -> matchesBlock(ctx.block(), val);
            }
            case "building" -> {
                return ctx -> {
                    var building = ctx.building();
                    if(building == null) return false;
                    if(val.has("block") && !matchesBlock(building.block, val.get("block"))) return false;
                    if(val.has("team") && !teamMatches(building.team, val.get("team"))) return false;
                    return true;
                };
            }
            case "unit" -> {
                return ctx -> unitMatches(ctx.unit, val);
            }
            case "content" -> {
                return ctx -> contentMatches(ctx.content, val);
            }
            case "bullet" -> {
                return ctx -> bulletMatches(ctx, val);
            }
            case "adjacent" -> {
                return ctx -> adjacentMatches(ctx, val);
            }
            case "loop" -> {
                return ctx -> loopMatches(ctx, val);
            }
            case "covered" -> {
                return ctx -> coveredMatches(ctx, val);
            }
            case "within" -> {
                return ctx -> withinMatches(ctx, val);
            }
            case "message" -> {
                return ctx -> messageMatches(ctx.message, val);
            }
            case "host" -> {
                return ctx -> hostMatches(ctx.host, val);
            }
            case "carrier" -> {
                return ctx -> unitMatches(ctx.carrier, val);
            }
            case "controlledBlock" -> {
                return ctx -> {
                    if(ctx.controlledBlock == null) return false;
                    if(val.isObject() && val.has("class") && !classMatches(ctx.controlledBlock.getClass(), val.get("class"))) return false;
                    if((val.isString() || (val.isObject() && !val.has("class"))) && !matchesBlock(ctx.controlledBlock.block, val)) return false;
                    return true;
                };
            }
            case "beingPlayed" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> ctx.sector() != null && ctx.sector().isBeingPlayed() == expected;
            }
            case "breakSound" -> {
                String sound = val.asString();
                return ctx -> {
                    var block = ctx.block();
                    if(block == null) return false;
                    if("rockBreak".equals(sound)) return block.breakSound == mindustry.gen.Sounds.rockBreak;
                    return false;
                };
            }
            case "isDefaultLoadout" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> ctx.loadout != null && schematics.isDefaultLoadout(ctx.loadout) == expected;
            }
            case "allTechUnlocked" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> (!TechTree.all.contains(t -> t.content.locked())) == expected;
            }
            case "coreItemsTotal" -> {
                return ctx -> compare(coreItemsTotal(), val);
            }
            case "bundle" -> {
                return ctx -> bundleMatches(val);
            }
            case "power" -> {
                return ctx -> powerMatches(val);
            }
            case "core" -> {
                return ctx -> coreMatches(val);
            }
            case "sectors" -> {
                return ctx -> sectorsMatch(val);
            }
            case "count" -> {
                return ctx -> countMatches(val);
            }
            case "contentUnlocked" -> {
                String name = val.isString() ? val.asString() : val.get("name").asString();
                return ctx -> {
                    UnlockableContent c = content.block(name);
                    if(c == null) c = content.unit(name);
                    if(c == null) c = content.item(name);
                    if(c == null) c = content.liquid(name);
                    return c != null && c.unlocked();
                };
            }
            case "presetCaptured" -> {
                String preset = val.isString() ? val.asString() : val.get("preset").asString();
                boolean expected = !(val.isObject() && val.has("captured")) || val.get("captured").asBool();
                return ctx -> {
                    Planet p = currentPlanet();
                    if(p == null) return false;
                    for(Sector s : p.sectors){
                        if(s.preset != null && s.preset.name.equals(preset) && s.isCaptured() == expected) return true;
                    }
                    return false;
                };
            }
            case "allPresent" -> {
                return ctx -> allPresent(val);
            }
            case "properties" -> {
                return ctx -> propertiesMatch(ctx, val);
            }
            case "ammo" -> {
                String item = val.isString() ? val.asString() : val.getString("item", "pyratite");
                Jval teamSpec = val.isObject() && val.has("team") ? val.get("team") : null;
                return ctx -> hasAmmo(item, teamSpec);
            }
            case "pvp" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> state.rules.pvp == expected;
            }
            case "consoleOpen" -> {
                boolean expected = val.isBoolean() ? val.asBool() : true;
                return ctx -> Vars.ui != null && Vars.ui.consolefrag != null
                    && (Vars.ui.consolefrag.shown() || Vars.ui.consolefrag.open()) == expected;
            }
            default -> {
                Log.warn("[achievements] 未知条件 '@', 该成就不会解锁.", key);
                return ctx -> false;
            }
        }
    }

    // ------------------------------------------------------------------
    // 基础比较
    // ------------------------------------------------------------------

    private static boolean compare(double actual, Jval cond){
        if(cond.isNumber()) return actual == cond.asDouble();

        if(cond.isArray()){
            for(Jval v : cond.asArray()) if(v.isNumber() && actual == v.asDouble()) return true;
            return false;
        }

        if(cond.isObject()){
            for(var entry : cond.asObject()){
                String op = entry.key;
                Jval v = entry.value;

                switch(op){
                    case "eq" -> { if(actual != v.asDouble()) return false; }
                    case "ne" -> { if(actual == v.asDouble()) return false; }
                    case "gt" -> { if(!(actual > v.asDouble())) return false; }
                    case "gte" -> { if(!(actual >= v.asDouble())) return false; }
                    case "lt" -> { if(!(actual < v.asDouble())) return false; }
                    case "lte" -> { if(!(actual <= v.asDouble())) return false; }
                    case "in" -> {
                        boolean found = false;
                        for(Jval e : v.asArray()) if(e.isNumber() && actual == e.asDouble()){ found = true; break; }
                        if(!found) return false;
                    }
                    case "filter" -> {}
                    default -> Log.warn("[achievements] 未知数值操作符 '@'.", op);
                }
            }
            return true;
        }

        return false;
    }

    private static boolean teamMatches(Team team, Jval spec){
        if(team == null) return false;

        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(teamMatches(team, v)) return true;
            return false;
        }

        if(!spec.isString()) return false;
        String name = spec.asString();

        return switch(name){
            case "any" -> true;
            case "self" -> player != null && team == player.team();
            case "enemy" -> player != null && team != player.team();
            case "default" -> team == state.rules.defaultTeam;
            case "wave" -> team == state.rules.waveTeam;
            default -> team.name.equals(name);
        };
    }

    private static boolean planetMatches(Planet planet, Jval spec){
        if(planet == null) return false;

        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(planetMatches(planet, v)) return true;
            return false;
        }
        if(!spec.isString()) return false;

        String name = spec.asString();
        if(name.equals("current") || name.equals("any")) return true;
        return planet.name.equals(name);
    }

    private static boolean sectorMatches(Sector sector, Jval spec){
        if(sector == null) return false;

        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(sectorMatches(sector, v)) return true;
            return false;
        }

        if(spec.isNumber()) return sector.id == spec.asInt();

        if(spec.isString()){
            String name = spec.asString();
            if(name.equals("current") || name.equals("any")) return true;
            if(name.equals(sector.name())) return true;
            return sector.preset != null && sector.preset.name.equals(name);
        }

        if(spec.isObject()){
            if(spec.has("id") && sector.id != spec.get("id").asInt()) return false;
            if(spec.has("preset")){
                String preset = spec.get("preset").asString();
                if("last".equals(preset)){
                    if(sector.preset == null || !sector.preset.isLastSector) return false;
                }else if(sector.preset == null || !sector.preset.name.equals(preset)){
                    return false;
                }
            }
            if(spec.has("captured") && sector.isCaptured() != spec.get("captured").asBool()) return false;
            if(spec.has("hasBase") && sector.hasBase() != spec.get("hasBase").asBool()) return false;
            if(spec.has("not")){
                Jval not = spec.get("not");
                if(not.isNumber() && sector.id == not.asInt()) return false;
            }
            return true;
        }

        return false;
    }

    // ------------------------------------------------------------------
    // 选择器
    // ------------------------------------------------------------------

    public static boolean matchesBlock(Block block, Jval spec){
        if(block == null) return false;
        if(spec == null) return true;

        if(spec.isString()) return block.name.equals(spec.asString());

        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(matchesBlock(block, v)) return true;
            return false;
        }

        if(!spec.isObject()) return false;

        for(var entry : spec.asObject()){
            String key = entry.key;
            Jval v = entry.value;

            switch(key){
                case "name" -> {
                    if(v.isArray()){
                        boolean any = false;
                        for(Jval e : v.asArray()) any |= block.name.equals(e.asString());
                        if(!any) return false;
                    }else if(!block.name.equals(v.asString())) return false;
                }
                case "class" -> {
                    if(!classMatches(block.getClass(), v)) return false;
                }
                case "category" -> {
                    if(!block.category.name().equalsIgnoreCase(v.asString())) return false;
                }
                case "planet" -> {
                    if(!blockOnPlanet(block, v)) return false;
                }
                case "synthetic" -> {
                    if(block.synthetic() != v.asBool()) return false;
                }
                case "vanilla" -> {
                    if(block.isVanilla() != v.asBool()) return false;
                }
                case "visibility" -> {
                    String vis = v.asString();
                    boolean ok = switch(vis){
                        case "shown" -> block.buildVisibility == BuildVisibility.shown;
                        case "hidden" -> block.buildVisibility == BuildVisibility.hidden;
                        case "editorOnly" -> block.buildVisibility == BuildVisibility.editorOnly;
                        default -> block.isHidden();
                    };
                    if(!ok) return false;
                }
                case "anyOf" -> {
                    boolean any = false;
                    for(Jval e : v.asArray()) any |= matchesBlock(block, e);
                    if(!any) return false;
                }
                case "not" -> {
                    if(matchesBlock(block, v)) return false;
                }
                default -> Log.warn("[achievements] 未知方块选择器字段 '@'.", key);
            }
        }
        return true;
    }

    private static boolean blockOnPlanet(Block block, Jval spec){
        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(blockOnPlanet(block, v)) return true;
            return false;
        }
        if(!spec.isString()) return false;

        String name = spec.asString();
        Planet target = switch(name){
            case "current", "any" -> currentPlanet();
            default -> content.planet(name);
        };

        return target != null && block.isOnPlanet(target);
    }

    private static Planet currentPlanet(){
        if(state.rules.sector != null) return state.rules.sector.planet;
        return state.rules.planet;
    }

    private static boolean classMatches(Class<?> type, Jval spec){
        if(spec == null) return false;
        if(spec.isString()){
            String name = spec.asString();
            for(Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()){
                if(c.getSimpleName().equals(name)) return true;
            }
            return false;
        }
        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(classMatches(type, v)) return true;
        }
        return false;
    }

    private static boolean unitMatches(Unit unit, Jval spec){
        if(unit == null) return false;

        if(spec.isString()) return unit.type.name.equals(spec.asString());

        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(unitMatches(unit, v)) return true;
            return false;
        }

        if(!spec.isObject()) return false;

        for(var entry : spec.asObject()){
            String key = entry.key;
            Jval v = entry.value;

            switch(key){
                case "name" -> {
                    if(v.isArray()){
                        boolean any = false;
                        for(Jval e : v.asArray()) any |= unit.type.name.equals(e.asString());
                        if(!any) return false;
                    }else if(!unit.type.name.equals(v.asString())) return false;
                }
                case "team" -> {
                    if(!teamMatches(unit.team, v)) return false;
                }
                case "class" -> {
                    if(!classMatches(unit.type.getClass(), v)) return false;
                }
                case "boss" -> {
                    if(unit.isBoss() != v.asBool()) return false;
                }
                case "t5" -> {
                    if(T5.contains(unit.type) != v.asBool()) return false;
                }
                case "hidden" -> {
                    if(unit.type.isHidden() != v.asBool()) return false;
                }
                case "player" -> {
                    if(unit.isPlayer() != v.asBool()) return false;
                }
                case "status" -> {
                    if(v.isArray()){
                        for(Jval e : v.asArray()) if(!hasStatus(unit, e.asString())) return false;
                    }else if(!hasStatus(unit, v.asString())) return false;
                }
                case "floorOn" -> {
                    var floor = unit.floorOn();
                    if(floor == null) return false;
                    if(v.has("liquid") && v.get("liquid").asBool() && !floor.isLiquid) return false;
                    if(v.has("floor") && !floor.name.equals(v.get("floor").asString())) return false;
                }
                case "anyOf" -> {
                    boolean any = false;
                    for(Jval e : v.asArray()) any |= unitMatches(unit, e);
                    if(!any) return false;
                }
                case "not" -> {
                    if(unitMatches(unit, v)) return false;
                }
                default -> Log.warn("[achievements] 未知单位选择器字段 '@'.", key);
            }
        }
        return true;
    }

    private static boolean contentMatches(UnlockableContent content, Jval spec){
        if(content == null) return false;
        if(spec.isString()) return content.name.equals(spec.asString());
        if(spec.isArray()){
            for(Jval v : spec.asArray()) if(contentMatches(content, v)) return true;
            return false;
        }
        if(!spec.isObject()) return false;

        if(spec.has("name") && !content.name.equals(spec.get("name").asString())) return false;
        if(spec.has("type") && !content.getContentType().name().equalsIgnoreCase(spec.get("type").asString())) return false;
        return true;
    }

    private static boolean bulletMatches(AchievementContext ctx, Jval spec){
        var bullet = ctx.bullet;
        if(bullet == null) return false;

        for(var entry : spec.asObject()){
            String key = entry.key;
            Jval v = entry.value;

            switch(key){
                case "team" -> {
                    if(!teamMatches(bullet.team, v)) return false;
                }
                case "type" -> {
                    if(!classMatches(bullet.type.getClass(), v)) return false;
                }
                case "owner" -> {
                    if(!bulletOwnerMatches(bullet, v)) return false;
                }
                default -> Log.warn("[achievements] 未知子弹选择器字段 '@'.", key);
            }
        }
        return true;
    }

    private static boolean bulletOwnerMatches(mindustry.gen.Bullet bullet, Jval spec){
        var owner = bullet.owner;
        if(owner == null) return false;

        for(var entry : spec.asObject()){
            String key = entry.key;
            Jval v = entry.value;

            switch(key){
                case "kind" -> {
                    String kind = v.asString();
                    boolean ok = switch(kind){
                        case "unit" -> owner instanceof Unit;
                        case "block" -> owner instanceof Building;
                        case "core" -> owner instanceof Building b && b.block instanceof mindustry.world.blocks.storage.CoreBlock;
                        case "wall" -> owner instanceof Building b && b.block instanceof mindustry.world.blocks.defense.Wall;
                        case "any" -> true;
                        default -> false;
                    };
                    if(!ok) return false;
                }
                case "block" -> {
                    if(!(owner instanceof Building b) || !matchesBlock(b.block, v)) return false;
                }
                case "unit" -> {
                    if(!(owner instanceof Unit u) || !unitMatches(u, v)) return false;
                }
                case "class" -> {
                    // 兼容外部 JSON: owner.class 表示"来源的类型类"——
                    // 建筑按方块类匹配(和 block 选择器的 class 同一套写法), 单位按单位类型类/实体类匹配.
                    if(owner instanceof Building b){
                        if(!classMatches(b.block.getClass(), v)) return false;
                    }else if(owner instanceof Unit u){
                        if(!classMatches(u.type.getClass(), v) && !classMatches(u.getClass(), v)) return false;
                    }else{
                        return false;
                    }
                }
                default -> Log.warn("[achievements] 未知子弹来源字段 '@'.", key);
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // 关系/几何
    // ------------------------------------------------------------------

    private static boolean adjacentMatches(AchievementContext ctx, Jval spec){
        Building building = ctx.building();
        if(building == null) return false;

        Jval blockSpec = spec.get("block");
        int radius = spec.has("radius") ? spec.get("radius").asInt() : 1;
        int minCount = spec.has("minCount") ? spec.get("minCount").asInt() : 1;
        boolean diagonal = spec.has("diagonal") && spec.get("diagonal").asBool();

        int count = 0;

        if(radius <= 1){
            for(Building other : building.proximity){
                if(other == null || other == building) continue;
                if(!diagonal && (other.x != building.x && other.y != building.y)) continue;
                if(matchesBlock(other.block, blockSpec)) count++;
            }
        }else{
            int cx = building.tile.x, cy = building.tile.y;
            for(int dx = -radius; dx <= radius; dx++){
                for(int dy = -radius; dy <= radius; dy++){
                    if(dx == 0 && dy == 0) continue;
                    if(!diagonal && Math.abs(dx) + Math.abs(dy) > 1) continue;
                    Tile tile = world.tile(cx + dx, cy + dy);
                    if(tile != null && tile.build != null && matchesBlock(tile.block(), blockSpec)) count++;
                }
            }
        }

        return count >= minCount;
    }

    private static boolean loopMatches(AchievementContext ctx, Jval spec){
        Building start = ctx.building();
        if(start == null) return false;

        Jval blockSpec = spec.get("block");
        int length = spec.has("length") ? spec.get("length").asInt() : 4;

        Tile current = start.tile;
        for(int i = 0; i < length; i++){
            if(current == null || current.build == null) return false;
            Tile next = current.nearby(current.build.rotation);
            if(next == null || next.build == null) return false;
            if(!matchesBlock(next.block(), blockSpec)) return false;
            current = next;
        }
        return current == start.tile;
    }

    private static boolean coveredMatches(AchievementContext ctx, Jval spec){
        Building building = ctx.building();
        if(building == null) return false;

        Seq<Tile> tiles = new Seq<>();
        building.tile.getLinkedTiles(tiles);

        boolean all = spec.has("mode") && "all".equals(spec.get("mode").asString());
        boolean any = !all;

        for(Tile tile : tiles){
            boolean ok = true;

            if(spec.has("liquid")){
                String name = spec.get("liquid").asString();
                var liquid = Vars.content.liquid(name);
                ok &= liquid != null && tile.floor().liquidDrop == liquid;
            }
            if(spec.has("floor") && ok){
                ok = tile.floor().name.equals(spec.get("floor").asString());
            }
            if(spec.has("ore") && ok){
                ok = tile.overlay() != null && tile.overlay().name.equals(spec.get("ore").asString());
            }

            if(all && !ok) return false;
            if(any && ok) return true;
        }

        return all;
    }

    private static boolean withinMatches(AchievementContext ctx, Jval spec){
        String target = spec.has("target") ? spec.get("target").asString() : "enemyCore";
        float radius;

        if(spec.has("radius") && spec.get("radius").isNumber()){
            radius = spec.get("radius").asFloat();
        }else{
            radius = state.rules.enemyCoreBuildRadius;
        }

        float x, y;
        if(ctx.unit != null){
            x = ctx.unit.x;
            y = ctx.unit.y;
        }else if(ctx.building != null){
            x = ctx.building.x;
            y = ctx.building.y;
        }else{
            return false;
        }

        var cores = "ownCore".equals(target)
            ? (player == null ? new Seq<Building>() : player.team().cores())
            : state.rules.waveTeam.cores();
        for(Building core : cores){
            if(core != null && arc.math.Mathf.dst(x, y, core.x, core.y) <= radius) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------
    // 文本类
    // ------------------------------------------------------------------

    private static boolean messageMatches(String message, Jval spec){
        if(message == null) return false;

        if(spec.has("contains") && !message.contains(spec.get("contains").asString())) return false;

        if(spec.has("containsIcon")){
            String icon = spec.get("containsIcon").asString();
            if(Iconc.codes.containsKey(icon) && message.indexOf((char)Iconc.codes.get(icon)) < 0) return false;
        }
        return true;
    }

    private static boolean hostMatches(String host, Jval spec){
        if(host == null) return false;

        if(spec.has("contains") && !host.contains(spec.get("contains").asString())) return false;

        if(spec.has("notStartsWith")){
            Jval v = spec.get("notStartsWith");
            Seq<String> prefixes = new Seq<>();
            if(v.isArray()) for(Jval e : v.asArray()) prefixes.add(e.asString());
            else prefixes.add(v.asString());
            for(String prefix : prefixes){
                if(host.startsWith(prefix)) return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------
    // 实时世界状态（poll / startup）
    // ------------------------------------------------------------------

    private static boolean powerMatches(Jval spec){
        if(player == null) return false;

        float scale = spec.has("scale") ? spec.get("scale").asFloat() : 60f;

        for(var up : mindustry.gen.Groups.powerGraph){
            var graph = up.graph();
            if(graph.all.size <= 1 || graph.all.first().team != player.team() || !graph.hasPowerBalanceSamples()) continue;

            boolean ok = true;
            if(spec.has("balance")) ok &= compare(graph.getPowerBalance() * scale, spec.get("balance"));
            if(spec.has("battery")) ok &= compare(graph.getBatteryStored(), spec.get("battery"));
            if(ok) return true;
        }

        return false;
    }

    private static boolean coreMatches(Jval spec){
        if(player == null) return false;

        var planet = currentPlanet();

        for(Building core : player.team().cores()){
            boolean ok = true;

            if(spec.has("items") && "allOnPlanet".equals(spec.get("items").asString())){
                ok = !content.items().contains(i -> i.isOnPlanet(planet) && core.items.get(i) < core.block.itemCapacity);
            }

            if(ok) return true;
        }
        return false;
    }

    private static boolean sectorsMatch(Jval spec){
        Planet planet = spec.has("planet") ? resolvePlanet(spec.get("planet").asString()) : currentPlanet();
        if(planet == null) return false;

        String mode = spec.getString("mode", "hasBase");
        int count = "captured".equals(mode)
            ? planet.sectors.count(Sector::isCaptured)
            : planet.sectors.count(Sector::hasBase);

        if(spec.getBool("all", false)) return count >= planet.sectors.size;
        if(spec.has("count")) return compare(count, spec.get("count"));
        return count > 0;
    }

    private static boolean countMatches(Jval spec){
        Jval filter = spec.has("filter") ? spec.get("filter") : spec;
        int count = 0;

        if(filter.has("unit")){
            Jval selector = filter.get("unit");
            count = mindustry.gen.Groups.unit.count(u -> unitMatches(u, selector));
        }else if(filter.has("block")){
            Jval selector = filter.get("block");
            count = mindustry.gen.Groups.build.count(b -> matchesBlock(b.block, selector));
        }

        if(spec.has("count")) return compare(count, spec.get("count"));
        return compare(count, spec);
    }

    private static boolean allPresent(Jval spec){
        Jval selector = spec.has("block") ? spec.get("block") : spec;
        Team team = player != null ? player.team() : state.rules.defaultTeam;
        boolean any = false;

        for(Block block : content.blocks()){
            if(matchesBlock(block, selector)){
                any = true;
                if(team.data().getCount(block) == 0) return false;
            }
        }

        return any;
    }

    private static double coreItemsTotal(){
        if(player == null) return 0;

        double total = 0;
        for(Building core : player.team().cores()){
            total += core.items.total();
        }
        return total;
    }

    private static boolean bundleMatches(Jval spec){
        String key = spec.getString("key", "");
        String text = arc.Core.bundle.get(key, "");

        if(spec.has("equals")) return text.equals(spec.get("equals").asString());

        if(spec.has("repeatIcon")){
            String icon = spec.get("repeatIcon").asString();
            int times = spec.getInt("times", 2);
            String value;
            try{
                var iconBlock = content.block(icon);
                if(iconBlock == null) return false;
                value = iconBlock.emoji().repeat(Math.max(0, times));
            }catch(Throwable t){
                return false;
            }
            return text.equals(value);
        }
        return false;
    }

    private static boolean propertiesMatch(AchievementContext ctx, Jval spec){
        Building building = ctx.building();
        if(building == null) return false;

        if(spec.has("attrSum")){
            float attr = building instanceof mindustry.world.blocks.production.AttributeCrafter.AttributeCrafterBuild a ? a.attrsum : 0f;
            if(!compare(attr, spec.get("attrSum"))) return false;
        }
        if(spec.has("boost")){
            float boost = building instanceof mindustry.world.blocks.production.SolidPump.SolidPumpBuild sp ? sp.boost : 0f;
            if(!compare(boost, spec.get("boost"))) return false;
        }
        return true;
    }

    private static boolean hasStatus(Unit unit, String name){
        for(var effect : content.statusEffects()){
            if(effect.name.equals(name)) return unit.hasEffect(effect);
        }
        return false;
    }

    private static boolean hasAmmo(String item, Jval teamSpec){
        for(Building building : mindustry.gen.Groups.build){
            if(!(building instanceof mindustry.world.blocks.defense.turrets.ItemTurret.ItemTurretBuild turret)) continue;
            if(teamSpec != null && !teamMatches(building.team, teamSpec)) continue;

            var ammo = turret.getAmmoContent();
            if(ammo != null && ammo.name.equals(item)) return true;
        }
        return false;
    }

    private static Planet resolvePlanet(String name){
        if(name == null) return currentPlanet();
        if(name.equals("current") || name.equals("any")) return currentPlanet();
        return content.planet(name);
    }

    /** 原版 T5 单位集合 (omura/reign/toxopid/eclipse/oct/corvus). */
    ObjectSet<UnitType> T5 = ObjectSet.with(
        mindustry.content.UnitTypes.omura,
        mindustry.content.UnitTypes.reign,
        mindustry.content.UnitTypes.toxopid,
        mindustry.content.UnitTypes.eclipse,
        mindustry.content.UnitTypes.oct,
        mindustry.content.UnitTypes.corvus
    );
}
