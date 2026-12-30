/* 作者: teku191, deepseek-flash */
package momijiLib.planet;

import arc.files.Fi;
import arc.struct.ObjectSet;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.serialization.Json;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.content.Planets;
import mindustry.ctype.UnlockableContent;
import mindustry.mod.Mods;
import mindustry.type.Item;
import mindustry.type.ItemStack;
import mindustry.type.Liquid;
import mindustry.type.Planet;
import mindustry.type.UnitType;
import mindustry.world.Block;

/**
 * 星球内容配置（planetContentSetup.json）.<p>
 * 来自自适应核心数据库（ADC）, 用来按 V7 的思路调整 V8 星球的内容:
 * 把物品 / 液体 / 单位加到指定星球, 再按"配方物品是否都在该星球"重算方块的可用星球,
 * 并同步核心数据库页签.<p>
 * 配置放在任意已启用模组的根目录, 名字是 {@link #CONFIG_FILE}; 旧名 {@link #LEGACY_FILE} 仍可读取,
 * 但会在日志里提示改名.<p>
 * 所有解析 / 处理都有异常隔离: 单个模组的配置写错只会打日志跳过, 不会影响游戏启动.
 * 该部分来自 guiY 某人的自适应核心数据库 0.2 版本，由 teku191、deepseek-flash 进行对 160.7 版本的兼容适配
 */
public class PlanetContentSetup{
    /** 配置文件名（相对于模组根目录） */
    public static final String CONFIG_FILE = "planetContentSetup.json";
    /** 旧版配置文件名, 仅用于兼容 */
    public static final String LEGACY_FILE = "adc.json";

    private static final Json json = new Json();

    /** 本次启动中 shownPlanets 真正发生变化的物品; 只有它们会影响方块的可用星球 */
    private static final ObjectSet<Item> changedItems = new ObjectSet<>();

    /** 读取所有模组的配置并应用; 可重复调用. */
    public static void apply(){
        changedItems.clear();

        int processed = 0;
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled()) continue;

            Fi file = mod.root == null ? null : mod.root.child(CONFIG_FILE);
            boolean legacy = false;

            if(file == null || !file.exists()){
                //兼容旧文件名; 读到旧名时提示作者改名
                Fi old = mod.root == null ? null : mod.root.child(LEGACY_FILE);
                if(old != null && old.exists()){
                    file = old;
                    legacy = true;
                }
            }

            if(file == null || !file.exists()){
                Log.debug("[planet-content] '@' has no @", mod.name, CONFIG_FILE);
                continue;
            }

            if(legacy){
                Log.warn("[planet-content] '@' still uses '@'; please rename it to '@'.", mod.meta.name, LEGACY_FILE, CONFIG_FILE);
            }

            processed++;
            try{
                load(mod, file);
            }catch(Throwable t){
                //单个模组的配置出错不能影响启动流程
                Log.err("[planet-content] failed to read '@' of '@', skipped.", file.name(), mod.meta.name);
                Log.err(t);
            }
        }

        if(changedItems.isEmpty()){
            Log.debug("[planet-content] no item placement changes (@ config files processed), block rules untouched.", processed);
            return;
        }

        try{
            applyBlockRules();
        }catch(Throwable t){
            Log.err("[planet-content] failed to apply block placement rules.");
            Log.err(t);
        }
    }

    /** 读取并处理一个模组的配置. */
    private static void load(Mods.LoadedMod mod, Fi file){
        Jval value;
        try{
            String text = file.readString("UTF-8");
            //记事本等编辑器可能写入 UTF-8 BOM, 去掉以免键名被污染
            if(text.startsWith("\uFEFF")) text = text.substring(1);
            value = Jval.read(text);
        }catch(Throwable t){
            Log.err("[planet-content] '@' @ is not valid HJSON/JSON, skipped.", mod.meta.name, file.name());
            return;
        }

        if(value == null || !value.isObject()){
            Log.err("[planet-content] '@' @ must be a JSON object, skipped.", mod.meta.name, file.name());
            return;
        }

        Config config;
        try{
            config = json.fromJson(Config.class, value.toString(Jval.Jformat.plain));
        }catch(Throwable t){
            Log.err("[planet-content] '@' @ has invalid structure, skipped.", mod.meta.name, file.name());
            return;
        }

        if(config == null || config.root == null){
            Log.err("[planet-content] '@' @ has no 'root' array, skipped.", mod.meta.name, file.name());
            return;
        }

        int valid = 0;
        for(Root root : config.root){
            if(root == null) continue;

            try{
                if(processRoot(mod, root, config.lockToPlanet)) valid++;
            }catch(Throwable t){
                Log.err("[planet-content] '@' root entry failed, skipped.", mod.meta.name);
                Log.err(t);
            }
        }

        if(valid == 0){
            Log.err("[planet-content] '@' @ has no usable root entry.", mod.meta.name, file.name());
        }
    }

    /** 处理一条 root 配置. */
    private static boolean processRoot(Mods.LoadedMod mod, Root root, boolean lockToPlanet){
        if(root.planet == null || root.planet.trim().isEmpty()){
            Log.err("[planet-content] '@' root entry has no planet, skipped.", mod.meta.name);
            return false;
        }

        String planetName = root.planet.trim();
        Planet planet = findPlanet(mod, planetName);
        if(planet == null){
            Log.err("[planet-content] '@' cannot find planet '@' (tried '@' and '@'), skipped.",
                mod.meta.name, planetName, planetName, mod.name + "-" + planetName);
            return false;
        }

        int items = 0, liquids = 0, units = 0;

        if(root.items != null){
            for(String name : root.items){
                if(addItem(mod, planet, name, lockToPlanet)) items++;
            }
        }

        if(root.liquids != null){
            for(String name : root.liquids){
                if(addLiquid(mod, planet, name, lockToPlanet)) liquids++;
            }
        }

        if(root.units != null){
            for(String name : root.units){
                if(addUnit(mod, planet, name, lockToPlanet)) units++;
            }
        }

        if(items + liquids + units == 0) return false;

        Log.info("[planet-content] '@' -> '@': @ items, @ liquids, @ units",
            mod.meta.name, planetName, items, liquids, units);
        return true;
    }

    private static boolean addItem(Mods.LoadedMod mod, Planet planet, String rawName, boolean lockToPlanet){
        String name = cleanName(rawName);
        if(name == null) return false;

        Item item = findItem(mod, name);
        if(item == null){
            Log.err("[planet-content] '@' cannot find item '@' (tried '@' and '@').",
                mod.meta.name, name, name, mod.name + "-" + name);
            return false;
        }

        if(addToPlanet(item, planet, lockToPlanet)) changedItems.add(item);
        return true;
    }

    private static boolean addLiquid(Mods.LoadedMod mod, Planet planet, String rawName, boolean lockToPlanet){
        String name = cleanName(rawName);
        if(name == null) return false;

        Liquid liquid = findLiquid(mod, name);
        if(liquid == null){
            Log.err("[planet-content] '@' cannot find liquid '@' (tried '@' and '@').",
                mod.meta.name, name, name, mod.name + "-" + name);
            return false;
        }

        addToPlanet(liquid, planet, lockToPlanet);
        return true;
    }

    private static boolean addUnit(Mods.LoadedMod mod, Planet planet, String rawName, boolean lockToPlanet){
        String name = cleanName(rawName);
        if(name == null) return false;

        UnitType unit = findUnit(mod, name);
        if(unit == null){
            Log.err("[planet-content] '@' cannot find unit '@' (tried '@' and '@').",
                mod.meta.name, name, name, mod.name + "-" + name);
            return false;
        }

        addToPlanet(unit, planet, lockToPlanet);
        return true;
    }

    /**
     * 把内容加入指定星球.
     *
     * @param lockToPlanet 对 shownPlanets 为空（V8 语义: 所有星球）的内容,
     *                     是否按旧版行为收窄到该星球.
     * @return {@code shownPlanets} 是否真的发生了变化（只有变化才需要重算方块）.
     */
    private static boolean addToPlanet(UnlockableContent content, Planet planet, boolean lockToPlanet){
        if(content == null || planet == null || content.shownPlanets.contains(planet)) return false;

        //V8 中空集合表示"所有星球". 直接 add 会把内容收窄成只在这个星球出现;
        //默认保持"所有星球"不变, 只补数据库页签. lockToPlanet=true 时恢复旧行为.
        if(content.shownPlanets.isEmpty() && !lockToPlanet){
            content.databaseTabs.add(planet);
            return false;
        }

        content.shownPlanets.add(planet);
        //postInit 会把 shownPlanets 同步进 databaseTabs（V8 的数据库页签）
        content.postInit();
        return true;
    }

    /** 按"配方物品是否都在该星球"重算方块的可用星球. */
    private static void applyBlockRules(){
        int updated = 0, kept = 0;

        for(Block block : Vars.content.blocks()){
            if(block == null) continue;

            //只重算"配方里用到了被改动物品"的方块; 没有需求的方块总是补全.
            //这样不会误伤其它模组显式写在别的星球上的方块.
            if(block.requirements.length > 0 && !usesChangedItem(block)) continue;

            try{
                if(recomputeBlock(block)) updated++;
                else kept++;
            }catch(Throwable t){
                Log.err("[planet-content] failed to update block '@', skipped.", block.name);
                Log.err(t);
            }
        }

        Log.info("[planet-content] block placement rules updated: @ (kept unchanged: @)", updated, kept);
    }

    private static boolean recomputeBlock(Block block){
        ObjectSet<Planet> planets = new ObjectSet<>();

        for(Planet planet : Vars.content.planets()){
            if(planet == null || planet == Planets.sun) continue;

            if(block.requirements.length == 0){
                planets.add(planet);
            }else if(planet.isLandable() && requirementsMet(block, planet)){
                planets.add(planet);
            }
        }

        //算出来是空的话不能直接清空: V8 里空集合等于"所有星球",
        //反而会让方块在所有星球出现. 这种情况保持原状.
        if(planets.isEmpty()) return false;

        block.shownPlanets.clear();
        block.shownPlanets.addAll(planets);
        block.postInit();
        prunePlanetTabs(block);
        return true;
    }

    private static boolean requirementsMet(Block block, Planet planet){
        for(ItemStack stack : block.requirements){
            if(stack == null || stack.item == null || !stack.item.isOnPlanet(planet)) return false;
        }
        return true;
    }

    private static boolean usesChangedItem(Block block){
        for(ItemStack stack : block.requirements){
            if(stack != null && stack.item != null && changedItems.contains(stack.item)) return true;
        }
        return false;
    }

    /** 让数据库页签与 shownPlanets 保持一致（只处理星球页签, 保留自定义页签）. */
    private static void prunePlanetTabs(Block block){
        if(block.shownPlanets.isEmpty()) return;

        ObjectSet<UnlockableContent> keep = new ObjectSet<>();
        for(UnlockableContent tab : block.databaseTabs){
            if(tab instanceof Planet planet && !block.shownPlanets.contains(planet)) continue;
            keep.add(tab);
        }
        block.databaseTabs = keep;
    }

    private static @Nullable String cleanName(String raw){
        if(raw == null) return null;
        String name = raw.trim();
        return name.isEmpty() ? null : name;
    }

    private static @Nullable Planet findPlanet(Mods.LoadedMod mod, String name){
        Planet planet = Vars.content.planet(name);
        return planet != null ? planet : Vars.content.planet(mod.name + "-" + name);
    }

    private static @Nullable Item findItem(Mods.LoadedMod mod, String name){
        Item item = Vars.content.item(name);
        return item != null ? item : Vars.content.item(mod.name + "-" + name);
    }

    private static @Nullable Liquid findLiquid(Mods.LoadedMod mod, String name){
        Liquid liquid = Vars.content.liquid(name);
        return liquid != null ? liquid : Vars.content.liquid(mod.name + "-" + name);
    }

    private static @Nullable UnitType findUnit(Mods.LoadedMod mod, String name){
        UnitType unit = Vars.content.unit(name);
        return unit != null ? unit : Vars.content.unit(mod.name + "-" + name);
    }

    private static class Config{
        public Root[] root;
        /** 是否把"本来不限制星球"的内容收窄到 root 指定的星球（旧版行为） */
        public boolean lockToPlanet;
    }

    private static class Root{
        public String planet;
        public String[] items;
        public String[] liquids;
        public String[] units;
    }
}
