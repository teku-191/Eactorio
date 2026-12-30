package momijiLib.planet;

import arc.files.Fi;
import arc.func.Prov;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.graphics.g3d.GenericMesh;
import mindustry.graphics.g3d.MultiMesh;
import mindustry.mod.Mods;
import mindustry.type.Planet;

/**
 * 戴森云层的 JSON 配置加载.
 *
 * <p>配置文件放在<b>任意已启用模组的根目录</b>, 名字 {@link #CONFIG_FILE}. 该文件不存在时
 * 什么都不做, 所以不写配置就不会影响任何星球.</p>
 *
 * <pre>
 * {
 *   "layers": [
 *     {
 *       "planet": "serpulo",
 *       "divisions": 5,
 *       "spacing": 3,
 *       "seed": 0,
 *       "invert": false,
 *       "inset": 0.22,
 *       "height": 0.06,
 *       "color": "8fe8ff",
 *       "colorJitter": 0.12,
 *       "speed": 0.05,
 *       "emissive": 0,
 *       "showBack": true,
 *       "backColor": "3f6f86",
 *       "seeThrough": false,
 *       "backAlpha": 0.45,
 *       "noise": true,
 *       "noiseFill": false,
 *       "noiseThreshold": 0.55,
 *       "noiseOctaves": 3,
 *       "noisePersistence": 0.5,
 *       "noiseScale": 2.4,
 *       "noiseSeed": 0,
 *       "replaceVanilla": false,
 *       "hideInMap": true
 *     }
 *   ]
 * }
 * </pre>
 *
 * <p>字段含义见 {@link DysonCloudMesh}. 一颗星球可以挂多层(数组里写多条), 会按顺序叠加.</p>
 *
 * <p>调用时机: 必须在 {@code Mod.loadContent()} 里调用. 改动的是 {@link Planet#cloudMeshLoader},
 * 而这个 loader 会在 {@code content.load()} 阶段被 {@code Planet.load()} 执行; 而
 * {@code Mod.init()} 排在 {@code content.load()} <b>之后</b>, 那时原版云已经建好了, 改 loader 不再生效.</p>
 *
 * @since 2026-11-20
 * @author Momiji142857 (with DeepSeek)
 */
public final class DysonCloudSetup{
    /** 配置文件名(相对于模组根目录). */
    public static final String CONFIG_FILE = "dysonClouds.json";

    /** 每颗星球的原始 loader 与已挂载的戴森层. */
    private static final ObjectMap<Planet, LayerSet> sets = new ObjectMap<>();
    /** 一次启动只挂载一次(ContentInitEvent 在内容重载时可能再次触发). */
    private static boolean applied;

    private DysonCloudSetup(){
    }

    /**
     * 读取所有已启用模组的配置并挂载.
     *
     * <p>调用时机: {@code ContentInitEvent}. 只有到这时, JSON 定义的内容(包括
     * {@code ContentParser} 里 {@code new Planet(...)} 出来的星球)才全部建完,
     * 而 {@code content.load()} 还没跑. 早一步(loadContent) 看不到 JSON 星球,
     * 晚一步(Mod.init) 则星球云已经建好了.</p>
     */
    public static void apply(){
        if(applied){
            Log.info("[dyson] 已经挂载过, 忽略重复调用.");
            return;
        }
        applied = true;

        //服务端不渲染, 没必要花时间选点
        if(Vars.headless){
            Log.info("[dyson] headless 环境, 跳过戴森云层.");
            return;
        }

        int files = 0, layers = 0;

        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            Fi file = mod.root.child(CONFIG_FILE);
            if(!file.exists()) continue;

            files++;
            try{
                layers += load(mod, file);
            }catch(Throwable t){
                //单个模组的配置写错不能影响启动
                Log.err("[dyson] 读取 '@' 的 '@' 失败, 已跳过.", mod.meta.name, CONFIG_FILE);
                Log.err(t);
            }
        }

        //星球 JSON 本体里的 "dyson" 段: 目标就是这颗星球自己, 不用写 planet 名
        int inline = applyInline();

        if(files == 0 && inline == 0){
            Log.info("[dyson] 没有找到 @, 也没有星球 JSON 内嵌配置, 戴森云层不启用.", CONFIG_FILE);
        }else{
            Log.info("[dyson] 根目录配置 @ 个 (挂载 @ 层), 星球 JSON 内嵌 @ 层.", files, layers, inline);
        }
    }

    /** 读取各星球 JSON 里的 {@code "dyson"} 段. @return 成功挂载的层数. */
    private static int applyInline(){
        int[] count = {0};

        PlanetJsonScan.forEach((mod, file, planetName, value) -> {
            Jval config = value.get("dyson");
            if(config == null || !config.isObject()) return;

            Planet planet = Vars.content.planet(planetName);
            if(planet == null){
                Log.err("[dyson] '@' 的 dyson 段找不到星球 '@', 已跳过.", file.name(), planetName);
                return;
            }

            if(createAndApply(mod, planet, config, file.name())){
                count[0]++;
            }
        });

        return count[0];
    }

    private static int load(Mods.LoadedMod mod, Fi file){
        String text = file.readString("UTF-8");
        //记事本可能写入 BOM
        if(text.startsWith("\uFEFF")) text = text.substring(1);

        Jval value = Jval.read(text);
        if(value == null || !value.isObject()){
            Log.err("[dyson] '@' @ 必须是一个 JSON 对象, 已跳过.", mod.meta.name, CONFIG_FILE);
            return 0;
        }

        Jval layers = value.get("layers");
        if(layers == null || !layers.isArray()){
            Log.err("[dyson] '@' @ 缺少 'layers' 数组, 已跳过.", mod.meta.name, CONFIG_FILE);
            return 0;
        }

        int ok = 0;
        for(Jval entry : layers.asArray()){
            if(entry == null || !entry.isObject()) continue;

            try{
                if(readLayer(mod, entry)) ok++;
            }catch(Throwable t){
                Log.err("[dyson] '@' 有一层配置写错, 已跳过该层.", mod.meta.name);
                Log.err(t);
            }
        }

        return ok;
    }

    private static boolean readLayer(Mods.LoadedMod mod, Jval entry){
        String raw = entry.getString("planet", null);
        if(raw == null || raw.trim().isEmpty()){
            Log.err("[dyson] '@' 有一层缺少 'planet', 已跳过.", mod.meta.name);
            return false;
        }

        Planet planet = PlanetLookup.find(mod, raw.trim());
        if(planet == null){
            Log.err("[dyson] '@' 找不到星球 '@' (试过 '@' 与 '@'), 已跳过.",
                mod.meta.name, raw.trim(), raw.trim(), mod.name + "-" + raw.trim());
            Log.err("[dyson] 提示: JSON 星球在内容表里叫 '<模组内部名>-<文件名>'; 只写文件名也可以, 会按后缀匹配.");
            PlanetLookup.logAvailable();
            return false;
        }

        return createAndApply(mod, planet, entry, CONFIG_FILE);
    }

    /**
     * 按配置建一层并挂到星球上. 根目录配置和星球 JSON 内嵌配置共用这一段.
     *
     * @param source 日志里用来标明来源(文件名)
     */
    private static boolean createAndApply(Mods.LoadedMod mod, Planet planet, Jval entry, String source){
        DysonCloudMesh layer = new DysonCloudMesh(planet);

        layer.divisions = Mathf.clamp(entry.getInt("divisions", layer.divisions), 1, 8);
        layer.spacing = Mathf.clamp(entry.getInt("spacing", layer.spacing), 2, 12);
        layer.seed = entry.getInt("seed", layer.seed);
        //反转初始格点: 必须早于噪声, prepare() 里已经按这个顺序执行
        layer.invert = entry.getBool("invert", layer.invert);
        layer.inset = Mathf.clamp(entry.getFloat("inset", layer.inset), 0f, 0.95f);
        layer.height = Mathf.clamp(entry.getFloat("height", layer.height), 0f, 0.5f);
        layer.speed = entry.getFloat("speed", layer.speed);
        layer.colorJitter = Mathf.clamp(entry.getFloat("colorJitter", layer.colorJitter), 0f, 1f);
        layer.emissive = Mathf.clamp(entry.getFloat("emissive", layer.emissive), 0f, 1f);
        layer.replaceVanilla = entry.getBool("replaceVanilla", layer.replaceVanilla);
        layer.hideInMap = entry.getBool("hideInMap", layer.hideInMap);
        layer.showBack = entry.getBool("showBack", layer.showBack);
        layer.seeThrough = entry.getBool("seeThrough", layer.seeThrough);
        layer.backAlpha = Mathf.clamp(entry.getFloat("backAlpha", layer.backAlpha), 0f, 1f);

        String col = entry.getString("color", null);
        if(col != null && !col.trim().isEmpty()){
            try{
                layer.color = Color.valueOf(col.trim());
            }catch(Throwable t){
                Log.err("[dyson] '@' 的颜色 '@' 解析失败, 用默认色.", planet.name, col);
            }
        }

        String back = entry.getString("backColor", null);
        if(back != null && !back.trim().isEmpty()){
            try{
                layer.backColor = Color.valueOf(back.trim());
            }catch(Throwable t){
                Log.err("[dyson] '@' 的背面颜色 '@' 解析失败, 用默认色.", planet.name, back);
            }
        }

        //噪声: 模拟"没建设完"的缺口/实心.
        //区域永远是"噪声 > noiseThreshold", noiseFill 只决定这块区域被填满还是挖空,
        //所以两种模式的形状完全一致.
        layer.noise = entry.getBool("noise", layer.noise);
        layer.noiseFill = entry.getBool("noiseFill", layer.noiseFill);
        layer.noiseThreshold = Mathf.clamp(entry.getFloat("noiseThreshold", layer.noiseThreshold), 0f, 1f);
        layer.noiseOctaves = Mathf.clamp(entry.getInt("noiseOctaves", layer.noiseOctaves), 1, 8);
        layer.noisePersistence = Mathf.clamp(entry.getFloat("noisePersistence", layer.noisePersistence), 0.01f, 1f);
        layer.noiseScale = Mathf.clamp(entry.getFloat("noiseScale", layer.noiseScale), 0.1f, 20f);
        layer.noiseSeed = entry.getInt("noiseSeed", layer.noiseSeed);

        //先只做选点(纯数学), 提前知道板片数量; 真正的 GL 网格留到 Planet.load()
        int count = layer.prepare();
        if(count == 0){
            Log.warn("[dyson] 星球 '@' 在 divisions=@ / spacing=@ 下选不出格子, 该层跳过.",
                planet.name, layer.divisions, layer.spacing);
            return false;
        }

        apply(planet, layer, layer.replaceVanilla);

        Log.info("[dyson] 星球 '@': @ 枚板片 (divisions=@, spacing=@, replaceVanilla=@, 来源=@).",
            planet.name, count, layer.divisions, layer.spacing, layer.replaceVanilla, source);
        return true;
    }

    /**
     * 把一层挂到星球上.
     *
     * <p>同一颗星球可能有多层, 所以这里维护一个"每颗星球一个集合"的记录, 每次都从
     * 原始 loader 重新组合, 而不是层层包裹. 直接层层包裹会有两个问题:
     * 后面一层的 {@code replaceVanilla} 会把前面已加进来的层整体丢掉;
     * 而且 {@code old.get()} 被调用多次会重复创建原版云的 GL 资源.</p>
     *
     * <p>{@code original.get()} 必须留在 lambda 里: 原版 cloudMeshLoader 会创建 GL 资源,
     * 要等到 {@code Planet.load()} 的时机才能执行.</p>
     */
    private static void apply(Planet planet, DysonCloudMesh layer, boolean replaceVanilla){
        LayerSet existing = sets.get(planet);
        //lambda 里要用, 所以必须一次赋值到底(不能先赋 null 再改)
        final LayerSet set;
        if(existing == null){
            set = new LayerSet(planet.cloudMeshLoader);
            sets.put(planet, set);
        }else{
            set = existing;
        }

        set.layers.add(layer);
        //任意一层要求替换原版云, 就整颗星球都不叠加原版云
        set.replaceVanilla |= replaceVanilla;

        planet.cloudMeshLoader = () -> {
            GenericMesh base = set.replaceVanilla ? null : set.original.get();

            //真正构建网格. 只有走到这里才有 GL 上下文, 所以 build() 必须留在 loader 里,
            //不能在 apply() 阶段调. 这一步漏掉的话 mesh 一直是 null, render() 会直接 return,
            //表现就是"不崩、不报错、什么都看不见".
            for(int i = 0; i < set.layers.size; i++){
                set.layers.get(i).build();
            }

            if(set.layers.isEmpty()) return base;

            int offset = base == null ? 0 : 1;
            GenericMesh[] all = new GenericMesh[set.layers.size + offset];
            if(base != null) all[0] = base;

            for(int i = 0; i < set.layers.size; i++){
                all[i + offset] = set.layers.get(i);
            }

            return all.length == 1 ? all[0] : new MultiMesh(all);
        };
    }

    /** 一颗星球的原始 loader + 挂在上面的所有戴森层. */
    private static class LayerSet{
        final Prov<GenericMesh> original;
        final Seq<DysonCloudMesh> layers = new Seq<>();
        boolean replaceVanilla;

        LayerSet(Prov<GenericMesh> original){
            this.original = original;
        }
    }

}
