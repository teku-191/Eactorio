package momijiLib.planet;

import arc.files.Fi;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.struct.IntMap;
import arc.struct.ObjectMap;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Tmp;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.graphics.g3d.PlanetRenderer;
import mindustry.graphics.g3d.PlanetRenderer.PlanetInterfaceRenderer;
import mindustry.mod.Mods;
import mindustry.type.Planet;
import mindustry.type.Sector;

import static mindustry.Vars.*;

/**
 * 按星球给扇区边框上色.
 *
 * <p>原版 {@code PlanetDialog.renderSectors} 里颜色是按状态硬编码的: 有基地 → 蓝/红渐变,
 * 有敌方基地 → 红色, 未解锁 → 灰. 这里不改原版代码, 而是在它画完之后<b>用配置的颜色
 * 再画一遍边框</b>把默认色盖掉:</p>
 *
 * <ol>
 *     <li>把 {@code ui.planet.state.renderer} 换成一个委托包装器 {@link SectorColorRenderer};
 *     原版 {@code PlanetDialog} 自己实现的那个接口被包在里面, 三个回调照常转发;</li>
 *     <li>{@code renderSectors} 里先调原版, 再对配置过的扇区补画
 *     {@code planets.drawSelection(sec, color, ...)}, 几何和原版完全一致, 所以只是换色;</li>
 *     <li>其余两个回调原样转发, 保证发射弧线/扇区图标不受影响.</li>
 * </ol>
 *
 * <p>配置文件放在任意已启用模组的根目录, 名字 {@link #CONFIG_FILE}:</p>
 *
 * <pre>
 * {
 *   "planets": {
 *     "serpulo": {
 *       "#ff4d4d": [10, 11, 12],
 *       "#4dff4d": [20]
 *     },
 *     "erekir": {
 *       "#ffcc00": [5, 6]
 *     }
 *   }
 * }
 * </pre>
 *
 * <p>结构就是"星球 → 颜色 → 扇区编号列表": 颜色直接写十六进制色码(和子弹颜色那种写法一样),
 * 编号直接写数字. 不存在的编号会被跳过并在日志里提示.</p>
 *
 * @since 2026-11-21
 * @author Momiji142857 (with DeepSeek)
 */
public final class SectorColorSetup{
    /** 配置文件名(相对于模组根目录). */
    public static final String CONFIG_FILE = "sectorColors.json";

    //半径都是相对星球半径的比例, 加在 PlanetRenderer.outlineRad(1.17) 上.
    //原版默认边框用的是 -0.001 / stroke 0.026.
    //
    //Mindustry 没有改过 glDepthFunc, 用的是 GL 默认的 LESS —— 同深度时后画的片段会被丢弃,
    //所以想"盖住"就必须让几何更靠近相机(半径更大), 想"被盖住"就必须更远(半径更小).
    /** 盖在原版之上: 半径 +0.004r, 比原版外 0.005r, 足够盖住默认红边. */
    private static final float OVER_LENGTH = 0.004f, OVER_STROKE = 0.030f;
    /** 让原版盖住自己: 半径 -0.008r, 比原版更远, 只在默认边框内侧留一条细边. */
    private static final float UNDER_LENGTH = -0.008f, UNDER_STROKE = 0.032f;

    /** 星球 → (扇区编号 → 颜色). */
    private static final ObjectMap<Planet, IntMap<Color>> colors = new ObjectMap<>();

    private SectorColorSetup(){
    }

    /** 已经挂过就不再挂, 避免 ClientLoadEvent 重复触发时套多层包装器. */
    private static boolean installed;
    /** 配置只解析一次. */
    private static boolean collected;

    /**
     * 只读配置, 不碰 UI. 需要在 {@code ContentInitEvent}(所有内容建完之后)调用,
     * 这样根目录配置和星球 JSON 内嵌的 {@code sectorColors} 段都能解析到.
     */
    public static void collect(){
        if(collected) return;
        collected = true;

        colors.clear();

        int files = 0;
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            Fi file = mod.root.child(CONFIG_FILE);
            if(!file.exists()) continue;

            files++;
            try{
                load(mod, file);
            }catch(Throwable t){
                //单个模组的配置写错不能影响启动
                Log.err("[sector-color] 读取 '@' 的 '@' 失败, 已跳过.", mod.meta.name, CONFIG_FILE);
                Log.err(t);
            }
        }

        //星球 JSON 本体里的 "sectorColors" 段: 目标就是这颗星球自己
        int inline = applyInline();

        if(files == 0 && inline == 0){
            Log.info("[sector-color] 没有找到 @, 也没有星球 JSON 内嵌配置, 使用原版配色.", CONFIG_FILE);
        }else{
            Log.info("[sector-color] 根目录配置 @ 个, 星球 JSON 内嵌 @ 份, 共 @ 颗星球有自定义颜色.",
                files, inline, colors.size);
        }
    }

    /** 读取各星球 JSON 里的 {@code "sectorColors"} 段. @return 处理了几份. */
    private static int applyInline(){
        int[] count = {0};

        PlanetJsonScan.forEach((mod, file, planetName, value) -> {
            Jval config = value.get("sectorColors");
            if(config == null || !config.isObject()) return;

            Planet planet = Vars.content.planet(planetName);
            if(planet == null){
                Log.err("[sector-color] '@' 的 sectorColors 段找不到星球 '@', 已跳过.", file.name(), planetName);
                return;
            }

            readColorMap(mod, planet, config);
            count[0]++;
        });

        return count[0];
    }

    /**
     * 把包装器挂到星球界面上. 需要 {@code ui.planet} 已经存在, 所以在
     * {@code ClientLoadEvent} 里调用. 没有配色时什么都不做.
     */
    public static void install(){
        if(installed) return;
        installed = true;

        //正常情况下 collect() 已经在 ContentInitEvent 里跑过; 没有就补一次, 保证单独调用也成立
        collect();

        if(colors.isEmpty()) return;

        if(Vars.ui == null || Vars.ui.planet == null){
            Log.err("[sector-color] 星球界面还没就绪, 本次跳过.");
            return;
        }

        PlanetInterfaceRenderer current = Vars.ui.planet.state.renderer;
        if(current instanceof SectorColorRenderer) return;

        Vars.ui.planet.state.renderer = new SectorColorRenderer(current);
        Log.info("[sector-color] 已接管扇区边框配色: @ 颗星球.", colors.size);
    }

    /** 查询某个扇区是否配置了自定义颜色; 没有则返回 null. */
    public static @Nullable Color colorFor(Planet planet, int sectorId){
        IntMap<Color> map = colors.get(planet);
        return map == null ? null : map.get(sectorId);
    }

    private static void load(Mods.LoadedMod mod, Fi file){
        String text = file.readString("UTF-8");
        //记事本可能写入 BOM
        if(text.startsWith("\uFEFF")) text = text.substring(1);

        Jval value = Jval.read(text);
        if(value == null || !value.isObject()){
            Log.err("[sector-color] '@' @ 必须是一个 JSON 对象, 已跳过.", mod.meta.name, CONFIG_FILE);
            return;
        }

        Jval planets = value.get("planets");
        if(planets == null || !planets.isObject()){
            Log.err("[sector-color] '@' @ 缺少 'planets' 对象, 已跳过.", mod.meta.name, CONFIG_FILE);
            return;
        }

        for(var entry : planets.asObject()){
            String planetName = entry.key;
            Jval colorMap = entry.value;

            if(planetName == null || planetName.trim().isEmpty()) continue;
            if(colorMap == null || !colorMap.isObject()){
                Log.err("[sector-color] '@' 的星球 '@' 必须是 { \"#色码\": [编号...] } 结构, 已跳过.",
                    mod.meta.name, planetName);
                continue;
            }

            Planet planet = PlanetLookup.find(mod, planetName.trim());
            if(planet == null){
                Log.err("[sector-color] '@' 找不到星球 '@' (试过 '@' 与 '@'), 已跳过.",
                    mod.meta.name, planetName.trim(), planetName.trim(), mod.name + "-" + planetName.trim());
                Log.err("[sector-color] 提示: JSON 星球在内容表里叫 '<模组内部名>-<文件名>'; 只写文件名也可以, 会按后缀匹配.");
                PlanetLookup.logAvailable();
                continue;
            }

            readColorMap(mod, planet, colorMap);
        }
    }

    /**
     * 读取一颗星球的 {@code { "#色码": [编号...] }} 映射.
     * 根目录配置(带 planet 名)和星球 JSON 内嵌配置共用这一段.
     */
    private static void readColorMap(Mods.LoadedMod mod, Planet planet, Jval colorMap){
        IntMap<Color> map = colors.get(planet);
        if(map == null){
            map = new IntMap<>();
            colors.put(planet, map);
        }

        int ok = 0;
        for(var colorEntry : colorMap.asObject()){
            String hex = colorEntry.key;
            Jval ids = colorEntry.value;

            Color color;
            try{
                color = Color.valueOf(hex.trim());
            }catch(Throwable t){
                Log.err("[sector-color] '@' 的颜色 '@' 不是有效的十六进制色码, 已跳过.",
                    planet.name, hex);
                continue;
            }

            if(ids == null || !ids.isArray()){
                Log.err("[sector-color] '@' 的颜色 '@' 后面必须是一个编号数组, 已跳过.",
                    planet.name, hex);
                continue;
            }

            for(Jval idValue : ids.asArray()){
                int id = toInt(idValue);

                if(id < 0){
                    Log.err("[sector-color] '@' 里有一个不是数字的编号 '@', 已跳过.",
                        planet.name, String.valueOf(idValue));
                    continue;
                }

                if(id >= planet.sectors.size){
                    Log.err("[sector-color] 星球 '@' 不存在扇区编号 @ (有效范围 0~@), 已跳过.",
                        planet.name, id, planet.sectors.size - 1);
                    continue;
                }

                if(map.containsKey(id)){
                    Log.warn("[sector-color] 星球 '@' 的扇区 @ 配了多次颜色, 保留先出现的那个.",
                        planet.name, id);
                    continue;
                }

                map.put(id, color);
                ok++;
            }
        }

        Log.info("[sector-color] 星球 '@': @ 个扇区已上色.", planet.name, ok);
    }

    /** 接受数字, 也接受写成字符串的数字; 都失败返回 -1. */
    private static int toInt(Jval value){
        if(value == null) return -1;

        if(value.isNumber()){
            return value.asInt();
        }

        if(value.isString()){
            try{
                return Integer.parseInt(value.asString().trim());
            }catch(Throwable ignored){
                return -1;
            }
        }

        return -1;
    }

    /**
     * 委托包装器: 原版三个回调照常转发, 只在 {@code renderSectors} 末尾补画自定义颜色的边框.
     */
    private static class SectorColorRenderer implements PlanetInterfaceRenderer{
        private final @Nullable PlanetInterfaceRenderer base;
        private final PlanetRenderer planets = renderer.planets;

        SectorColorRenderer(@Nullable PlanetInterfaceRenderer base){
            this.base = base;
        }

        @Override
        public void renderSectors(Planet planet){
            IntMap<Color> map = colors.get(planet);

            if(map == null || map.isEmpty()){
                if(base != null) base.renderSectors(planet);
                return;
            }

            //和原版一样: UI 淡出时不画
            float alpha = Vars.ui.planet.state.uiAlpha;
            boolean visible = alpha > 0.02f;

            //第一趟(在原版之前): 玩家已占领的扇区.
            //半径比原版更小 -> 深度更远, 原版的占领色(蓝/蓝红渐变)会盖在它上面.
            //这样配置色只会在默认边框内侧露出一条细边, 不会把"已占领"这个信息盖掉.
            if(visible){
                for(Sector sec : planet.sectors){
                    if(!sec.hasBase()) continue;
                    Color color = map.get(sec.id);
                    if(color == null) continue;

                    drawBorder(sec, color, alpha, UNDER_STROKE, UNDER_LENGTH);
                }
            }

            if(base != null) base.renderSectors(planet);

            //第二趟(在原版之后): 其余扇区(包括敌方基地).
            //半径比原版更大 -> 深度更近, 明确盖住原版的红色.
            if(visible){
                for(Sector sec : planet.sectors){
                    if(sec.hasBase()) continue;
                    Color color = map.get(sec.id);
                    if(color == null) continue;

                    drawBorder(sec, color, alpha, OVER_STROKE, OVER_LENGTH);

                    //批处理有顶点上限, 和原版 drawBorders 一样留一点余量再 flush
                    if(planets.batch.getNumVertices() >= planets.batch.getMaxVertices() - 6 * 6){
                        planets.batch.flush(Gl.triangles);
                    }
                }
            }

            //原版在它自己的 renderSectors 末尾已经 flush 过一次, 这里补上我们这批顶点
            planets.batch.flush(Gl.triangles);
        }

        /** 单条边框; preset 扇区和原版走同一分支, 保证额外楔形也被覆盖. */
        private void drawBorder(Sector sec, Color color, float alpha, float stroke, float length){
            Color dest = Tmp.c1.set(color).a(alpha);

            if(!sec.isCaptured() && sec.preset != null && sec.preset.showHidden){
                planets.drawSpecialSelection(sec, dest, stroke, length);
            }else{
                planets.drawSelection(sec, dest, stroke, length);
            }
        }

        @Override
        public void renderProjections(Planet planet){
            if(base != null) base.renderProjections(planet);
        }

        @Override
        public void renderOverProjections(Planet planet){
            if(base != null) base.renderOverProjections(planet);
        }
    }
}
