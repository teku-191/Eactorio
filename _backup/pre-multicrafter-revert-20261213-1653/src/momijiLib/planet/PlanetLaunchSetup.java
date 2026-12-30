package momijiLib.planet;

import arc.files.Fi;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.mod.Mods;
import mindustry.type.Planet;

/**
 * 行星际加速器 ({@code Accelerator}) 的候选星球配置, 文件名 {@link #CONFIG_FILE}.
 *
 * <p>原版逻辑: {@code Accelerator.buildConfiguration()} 里是
 * {@code launchCandidates == null ? state.rules.sector.planet.launchCandidates : launchCandidates},
 * 也就是默认读"当前星球"的 {@link Planet#launchCandidates}. 原版这个列表基本是空的,
 * 所以加速器只能在同一星球内的扇区之间换. 这里按星球逐个配置可前往的目标.</p>
 *
 * <p>主配置是 {@code planets} 数组, 每项写一颗来源星球和它的目标列表:</p>
 *
 * <pre>
 * {
 *   "planets": [
 *     {"planet": "erekir",  "targets": ["serpulo", "tantros"]},
 *     {"planet": "serpulo", "targets": ["erekir", "serpulo"]}
 *   ]
 * }
 * </pre>
 *
 * <p>目标列表里可以用这些特殊写法:</p>
 * <ul>
 *     <li>{@code "*"} —— 所有可着陆星球 (含自己);</li>
 *     <li>{@code "self"} —— 就是这颗星球自己. 只有列表里出现它时, 才能发射到本星球的其他扇区,
 *     所以"能不能发射到自己"是每颗星球单独可配的;</li>
 *     <li>其它字符串 —— 星球名, 原版直接写 {@code serpulo} / {@code erekir} / {@code tantros} /
 *     {@code gier} / {@code notva} / {@code verilus}.</li>
 * </ul>
 *
 * <p>没有出现在 {@code planets} 里的星球会退回全局规则 ({@code allPlanets} / {@code candidates} /
 * {@code includeSelf}), 默认是"包括自己在内的所有可着陆星球". 所以不写配置也能用.</p>
 *
 * <p>注意: 只有 {@code sectors} 不为空的星球才会被选为目的地 (太阳没有扇区,
 * 原版 {@code PlanetDialog.showPlanetLaunch} 里会直接 {@code sectors.get(startSector)} 越界).</p>
 *
 * @since 2026-11-01
 * @author Momiji142857 (with DeepSeek)
 */
public class PlanetLaunchSetup{
    /** 配置文件名 (相对于模组根目录) */
    public static final String CONFIG_FILE = "planetLaunchSetup.json";

    /** 读取所有已启用模组的配置并应用; 可重复调用. */
    public static void apply(){
        //能被选为"目的地"的星球: 必须有扇区, 否则原版 UI 会拿 startSector 去索引空列表
        Seq<Planet> landable = new Seq<>();
        for(Planet planet : Vars.content.planets()){
            if(planet != null && planet.sectors.size > 0) landable.add(planet);
        }

        Settings settings = new Settings();

        //默认排除太阳: 它没有扇区, 放进去只会变成一个点了也没法着陆的空选项
        Planet sun = Vars.content.planet("sun");
        if(sun != null) settings.excluded.add(sun);

        int files = 0;
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            Fi file = mod.root.child(CONFIG_FILE);
            if(!file.exists()) continue;

            files++;
            try{
                load(mod, file, landable, settings);
            }catch(Throwable t){
                //单个模组的配置写错不能影响启动
                Log.err("[planet-launch] failed to read '@' of '@', skipped.", CONFIG_FILE, mod.meta.name);
                Log.err(t);
            }
        }

        int planets = 0, total = 0;
        for(Planet planet : Vars.content.planets()){
            if(planet == null) continue;

            Seq<Planet> candidates = new Seq<>();
            Seq<Planet> explicit = settings.perPlanet.get(planet);

            if(explicit != null){
                //单独配置过的星球: 列表说了算 (自己没写进去就不能发射到自己)
                for(Planet other : explicit){
                    if(valid(planet, other, settings, true) && !candidates.contains(other)) candidates.add(other);
                }
            }else if(settings.allPlanets){
                for(Planet other : landable){
                    if(valid(planet, other, settings, false) && !candidates.contains(other)) candidates.add(other);
                }
            }else{
                for(Planet other : settings.explicit){
                    if(valid(planet, other, settings, false) && !candidates.contains(other)) candidates.add(other);
                }
            }

            planet.launchCandidates.clear();
            planet.launchCandidates.addAll(candidates);

            planets++;
            total += candidates.size;
        }

        Log.info("[planet-launch] @ 颗星球的候选列表已更新, 共 @ 条 (@ 个配置文件).", planets, total, files);
    }

    private static void load(Mods.LoadedMod mod, Fi file, Seq<Planet> landable, Settings settings){
        String text = file.readString("UTF-8");
        //记事本可能写入 BOM
        if(text.startsWith("\uFEFF")) text = text.substring(1);

        Jval value = Jval.read(text);
        if(value == null || !value.isObject()){
            Log.err("[planet-launch] '@' @ must be a JSON object, skipped.", mod.meta.name, CONFIG_FILE);
            return;
        }

        //全局默认: 没被 planets 提到的星球用这套
        if(value.has("allPlanets")) settings.allPlanets = value.getBool("allPlanets", true);
        if(value.has("includeSelf")) settings.includeSelf = value.getBool("includeSelf", true);

        if(value.has("candidates")){
            settings.explicit.clear();
            collect(mod, value.get("candidates"), landable, settings.explicit, null, settings);
        }

        if(value.has("exclude")){
            Seq<Planet> list = new Seq<>();
            collect(mod, value.get("exclude"), landable, list, null, settings);
            settings.excluded.addAll(list);
        }

        //主配置: 每颗星球单独的目标列表
        if(value.has("planets")){
            Jval perPlanet = value.get("planets");
            if(!perPlanet.isArray()){
                Log.err("[planet-launch] '@' 'planets' must be an array, skipped.", mod.meta.name);
            }else{
                for(Jval entry : perPlanet.asArray()){
                    readPlanetEntry(mod, entry, landable, settings);
                }
            }
        }
    }

    /** 读取 {@code planets} 里的一项: {@code {"planet": "...", "targets": [...]}}. */
    private static void readPlanetEntry(Mods.LoadedMod mod, Jval entry, Seq<Planet> landable, Settings settings){
        if(entry == null || !entry.isObject()){
            Log.err("[planet-launch] '@' 'planets' entry is not an object, skipped.", mod.meta.name);
            return;
        }

        String name = entry.getString("planet", null);
        if(name == null || name.trim().isEmpty()){
            Log.err("[planet-launch] '@' 'planets' entry has no 'planet', skipped.", mod.meta.name);
            return;
        }

        Planet planet = find(mod, name);
        if(planet == null){
            Log.err("[planet-launch] '@' cannot find planet '@', skipped.", mod.meta.name, name);
            return;
        }

        Jval targets = entry.get("targets");
        if(targets == null || !targets.isArray()){
            Log.err("[planet-launch] '@' planet '@' has no 'targets' array, skipped.", mod.meta.name, name);
            return;
        }

        Seq<Planet> list = new Seq<>();
        collect(mod, targets, landable, list, planet, settings);
        settings.perPlanet.put(planet, list);
    }

    /**
     * 解析目标数组.
     *
     * @param self 当前条目对应的来源星球; 为 null 时表示这是全局列表, 遇到 {@code self} 就退化成
     *             {@code includeSelf = true}.
     */
    private static void collect(Mods.LoadedMod mod, @Nullable Jval value, Seq<Planet> landable, Seq<Planet> out,
                                @Nullable Planet self, Settings settings){
        if(value == null || !value.isArray()) return;

        for(Jval child : value.asArray()){
            String raw = child == null ? null : child.asString();
            if(raw == null) continue;

            String name = raw.trim();
            if(name.isEmpty()) continue;

            if("*".equals(name)){
                out.addAll(landable);
                continue;
            }

            if("self".equalsIgnoreCase(name)){
                if(self != null){
                    out.add(self);
                }else{
                    //全局列表里写 self = 允许发射到自己
                    settings.includeSelf = true;
                }
                continue;
            }

            Planet planet = find(mod, name);
            if(planet == null){
                Log.err("[planet-launch] '@' cannot find planet '@' (tried '@' and '@'), skipped.",
                    mod.meta.name, name, name, mod.name + "-" + name);
                continue;
            }
            out.add(planet);
        }
    }

    /** @return 某颗星球能不能作为 {@code self} 的候选目的地. */
    private static boolean valid(Planet self, Planet other, Settings settings, boolean explicit){
        return other != null
            //目的地必须有扇区, 否则原版 PlanetDialog 会拿 startSector 去索引空列表
            && other.sectors.size > 0
            && !settings.excluded.contains(other)
            //单独配置的列表说了算; 全局规则下才看 includeSelf
            && (explicit || settings.includeSelf || other != self);
    }

    private static @Nullable Planet find(Mods.LoadedMod mod, @Nullable String rawName){
        if(rawName == null) return null;
        String name = rawName.trim();
        if(name.isEmpty()) return null;

        Planet planet = Vars.content.planet(name);
        return planet != null ? planet : Vars.content.planet(mod.name + "-" + name);
    }

    /** 一次 apply 内累积的配置; 多个配置文件按模组加载顺序合并. */
    private static class Settings{
        /** 没被单独配置的星球: 是否允许去所有可着陆星球 (含模组星球). */
        boolean allPlanets = true;
        /** 没被单独配置的星球: 候选里是否包含自己. */
        boolean includeSelf = true;
        /** 全局排除名单. */
        final ObjectSet<Planet> excluded = new ObjectSet<>();
        /** allPlanets = false 时的全局候选. */
        final Seq<Planet> explicit = new Seq<>();
        /** 单独配置的星球 -> 目标列表. */
        final ObjectMap<Planet, Seq<Planet>> perPlanet = new ObjectMap<>();
    }
}
