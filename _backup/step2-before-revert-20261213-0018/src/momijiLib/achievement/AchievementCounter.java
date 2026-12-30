package momijiLib.achievement;

import arc.Core;
import arc.struct.FloatSeq;
import arc.struct.ObjectSet;
import arc.util.Time;

import static mindustry.Vars.*;

/**
 * 一个可复用的计数器.
 *
 * <p>由 JSON 里的 {@code counters} 定义, 或由某条成就的内联 {@code trigger} 自动生成.
 * 计量模式: count / distinct / max / sum / boolean; {@code window} 是只对 count 生效的时间窗（tick）.</p>
 *
 * <p>持久化: {@code lifetime} 与 {@code campaign} 写 {@link Core#settings}; {@code campaign} 按星球分键,
 * 与原生 {@code SectorInfo} 的存法一致. {@code window} 的环形缓冲只存在内存里.</p>
 */
public class AchievementCounter{

    public final String key;
    public final String on;
    public final AchievementCondition where;
    public final String mode;
    public final String field;
    public String scope;

    /** 时间窗（tick）; 0 表示不用. */
    public final long windowTicks;

    /** poll 的周期（tick）. */
    public int interval = 120;
    /** poll 计时器. */
    public float timer;

    /** goal:"all" 用: where.block 的选择器快照. */
    public @arc.util.Nullable arc.util.serialization.Jval blockSelector;
    /** on:"trigger" 用: 原版 Trigger 枚举名. */
    public @arc.util.Nullable String triggerName;

    /** 累计值; window 模式下它仍然累计, 但进度看 {@link #progress()}. */
    public long value;
    public final ObjectSet<String> distinct = new ObjectSet<>();
    private final FloatSeq times = new FloatSeq();
    private boolean loaded;
    /** campaign 作用域最近一次加载对应的星球. */
    private String loadedPlanet;
    private boolean dirty;
    private String dirtyPlanet;

    public AchievementCounter(String key, String on, AchievementCondition where, String mode, String field, String scope, long windowTicks){
        this.key = key;
        this.on = on;
        this.where = where;
        this.mode = mode;
        this.field = field;
        this.scope = scope;
        this.windowTicks = windowTicks;
    }

    public void load(){
        if("campaign".equals(scope)){
            // 战役进度按星球分键; 换星球时先把旧星球的脏数据落盘
            String planet = currentPlanetName();
            if(loaded && planet.equals(loadedPlanet)) return;
            flush();
            loaded = true;
            loadedPlanet = planet;
        }else{
            if(loaded) return;
            loaded = true;
        }

        if(!persistent()){
            value = 0;
            distinct.clear();
            return;
        }

        value = Core.settings.getLong(storageKey(), 0);

        ObjectSet<String> saved = Core.settings.getJson(setKey(), ObjectSet.class, String.class, ObjectSet::new);
        distinct.clear();
        if(saved != null) distinct.addAll(saved);
    }

    public void save(){
        if(!persistent()) return;

        dirty = true;
        dirtyPlanet = "campaign".equals(scope) ? currentPlanetName() : null;
    }

    /** 真正写盘; 由注册表每秒批量调用. */
    public void flush(){
        if(!dirty) return;
        if(!persistent()){
            dirty = false;
            dirtyPlanet = null;
            return;
        }

        String planet = "campaign".equals(scope) && dirtyPlanet != null ? dirtyPlanet : currentPlanetName();
        Core.settings.put(storageKey(planet), value);
        Core.settings.putJson(setKey(planet), String.class, distinct);

        dirty = false;
        dirtyPlanet = null;
    }

    /** 清空该计数器在持久化里的进度（重置战役用）. */
    public void clearStorage(){
        if(!persistent()) return;

        Core.settings.remove(storageKey());
        Core.settings.remove(setKey());

        value = 0;
        distinct.clear();
        times.clear();
        dirty = false;
        dirtyPlanet = null;
    }

    /** 彻底重置（含内存状态与所有星球的 campaign 键）. */
    public void reset(){
        value = 0;
        distinct.clear();
        times.clear();
        loaded = false;
        loadedPlanet = null;
        dirty = false;
        dirtyPlanet = null;

        if(!persistent()) return;

        if("lifetime".equals(scope)){
            Core.settings.remove(storageKey());
            Core.settings.remove(setKey());
        }else{
            for(var planet : mindustry.Vars.content.planets()){
                Core.settings.remove("mj-ach-c-" + planet.name + "-" + key);
                Core.settings.remove("mj-ach-c-" + planet.name + "-" + key + "-set");
            }
        }
    }

    public void add(AchievementContext ctx){
        load();

        switch(mode){
            case "count" -> {
                value++;
                if(windowTicks > 0){
                    times.add(Time.time);
                    prune();
                }
            }
            case "boolean" -> value = 1;
            case "max" -> value = Math.max(value, (long)number(ctx));
            case "sum" -> value += (long)number(ctx);
            case "distinct" -> {
                String v = string(ctx);
                if(v != null) distinct.add(v);
            }
            default -> {
            }
        }

        save();
    }

    public long progress(){
        if(windowTicks > 0 && "count".equals(mode)){
            prune();
            return times.size;
        }
        return value;
    }

    public boolean reached(int goal){
        return progress() >= goal;
    }

    private void prune(){
        // Time.time 的单位是 tick, 和 windowTicks 同一量纲, 不要再除 60
        float cutoff = Time.time - windowTicks;
        while(times.size > 0 && times.first() < cutoff){
            times.removeIndex(0);
        }
    }

    private boolean persistent(){
        // 时间窗计数器本身是临时的, 不写盘
        return windowTicks <= 0 && ("lifetime".equals(scope) || "campaign".equals(scope));
    }

    /** 是否是"当前地图"作用域: 换图/重开时清零. */
    public boolean isMapScoped(){
        return "map".equals(scope) || "currentMap".equals(scope);
    }

    /** 只清内存进度, 不动持久化 (map/session 用). */
    public void resetMemory(){
        value = 0;
        distinct.clear();
        times.clear();
        loaded = false;
        loadedPlanet = null;
        dirty = false;
        dirtyPlanet = null;
    }

    private String storageKey(){
        return storageKey(currentPlanetName());
    }

    private String storageKey(String planet){
        return "mj-ach-" + scopePrefix(planet) + key;
    }

    private String setKey(){
        return setKey(currentPlanetName());
    }

    private String setKey(String planet){
        return storageKey(planet) + "-set";
    }

    private String scopePrefix(String planet){
        if("campaign".equals(scope)){
            return "c-" + planet + "-";
        }
        return "lt-";
    }

    private String currentPlanetName(){
        // 主菜单下 rules.planet 可能为 null, 不能直接解引用
        if(state.rules.sector != null) return state.rules.sector.planet.name;
        if(state.rules.planet != null) return state.rules.planet.name;
        return "serpulo";
    }

    /** 取数值字段; 目前只实现触发器会用到的几个. */
    private double number(AchievementContext ctx){
        if(field == null) return 0;

        return switch(field){
            case "amount" -> ctx.stack == null ? 0 : ctx.stack.amount;
            case "wave" -> state.wave;
            case "playerCount" -> mindustry.gen.Groups.player.size();
            case "buildingsBuilt" -> state.stats.buildingsBuilt;
            case "buildingsDestroyed" -> state.stats.buildingsDestroyed;
            case "productionTotal" -> productionTotal();
            case "itemsTotal" -> itemsTotal();
            case "unitCount" -> unitCount();
            case "sectorCount" -> sectorCount();
            case "coreItemsTotal" -> coreItemsTotal();
            default -> 0;
        };
    }

    private float productionTotal(){
        float total = 0;
        for(var planet : content.planets()){
            for(var sector : planet.sectors){
                if(sector.hasBase()){
                    for(var v : sector.info.production.values()){
                        if(v.mean > 0) total += v.mean * 60;
                    }
                }
            }
        }
        return total;
    }

    private int itemsTotal(){
        int total = 0;
        for(var planet : content.planets()){
            for(var sector : planet.sectors){
                if(sector.hasBase()) total += sector.items().total;
            }
        }
        return total;
    }

    private int unitCount(){
        var team = player != null ? player.team() : state.rules.defaultTeam;
        return mindustry.gen.Groups.unit.count(u -> u.team == team);
    }

    private int sectorCount(){
        var planet = state.rules.sector != null ? state.rules.sector.planet : state.rules.planet;
        return planet == null ? 0 : planet.sectors.count(mindustry.type.Sector::hasBase);
    }

    private int coreItemsTotal(){
        if(player == null) return 0;
        int total = 0;
        for(var core : player.team().cores()) total += core.items.total();
        return total;
    }

    /** 取字符串字段（distinct 用）. */
    private String string(AchievementContext ctx){
        if(field == null) return null;

        return switch(field){
            case "block.name" -> ctx.block() == null ? null : ctx.block().name;
            case "block.category" -> ctx.block() == null ? null : ctx.block().category.name();
            case "unit.type.name" -> ctx.unit == null ? null : ctx.unit.type.name;
            case "content.name" -> ctx.content == null ? null : ctx.content.name;
            case "item.name" -> ctx.stack == null ? null : ctx.stack.item.name;
            case "sector.id" -> ctx.sector() == null ? null : String.valueOf(ctx.sector().id);
            default -> null;
        };
    }
}
