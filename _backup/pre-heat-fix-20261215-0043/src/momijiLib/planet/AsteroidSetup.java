package momijiLib.planet;

import arc.files.Fi;
import arc.graphics.Color;
import arc.math.Mathf;
import arc.math.Rand;
import arc.math.geom.Mat3D;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Tmp;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.gen.Icon;
import mindustry.graphics.g3d.GenericMesh;
import mindustry.graphics.g3d.MatMesh;
import mindustry.graphics.g3d.MultiMesh;
import mindustry.graphics.g3d.NoiseMesh;
import mindustry.graphics.g3d.PlanetGrid.Ptile;
import mindustry.maps.planet.AsteroidGenerator;
import mindustry.mod.Mods;
import mindustry.type.Planet;
import mindustry.world.Block;
import mindustry.world.meta.Env;

/**
 * 让 JSON 定义的星球也能变成"小行星带天体"(类似原版 gier / notva).
 *
 * <p>原版这些天体是 {@code Planets.makeAsteroid(...)} 手写出来的, 没有对应的 JSON 解析路径.
 * 但 JSON 行星其实已经具备了结构基础: {@code ContentParser} 在建完星球后<b>无条件</b>
 * 附加一个 {@code Ptile.empty} 扇区, 正好就是小行星需要的"单扇区、无网格"形态
 * ({@code sectorSize} 省略或为 0 时不会建网格).</p>
 *
 * <p>所以这里不改引擎, 而是在内容全部建完之后({@code ContentInitEvent}, 早于
 * {@code content.load()})做两件事:</p>
 * <ol>
 *     <li>扫一遍各模组的 {@code content/planets/*.json}, 找出带 {@code "asteroid"} 段的星球;</li>
 *     <li>照抄 {@code Planets.makeAsteroid} 的做法, 把 grid/camRadius/clipRadius/env/icon
 *     和 meshLoader(核心 {@link NoiseMesh} + 若干随机悬浮碎块) 设上去.</li>
 * </ol>
 *
 * <p>{@code ContentParser} 里 {@code ignoreUnknownFields = true}, 所以多出来的
 * {@code "asteroid"} 键不会让原版解析报错.</p>
 *
 * <p>用法(写在星球 JSON 里, 和 {@code radius} / {@code parent} 同级):</p>
 *
 * <pre>
 * {
 *   "parent": "sun",
 *   "radius": 0.12,
 *   "generator": "AsteroidGenerator",
 *   "asteroid": {
 *     "base": "stoneWall",
 *     "tint": "iceWall",
 *     "seed": 1337,
 *     "tintThreshold": 0.5,
 *     "pieces": 12,
 *     "scale": 2
 *   }
 * }
 * </pre>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public final class AsteroidSetup{
    /** JSON 内容里星球所在的目录名(相对于模组的 {@code content/}). */
    public static final String FOLDER = "planets";
    /** 星球 JSON 里用来开启小行星外观的键名. */
    public static final String KEY = "asteroid";

    /** 被配置成小行星/环带的星球, 供别处判断(例如展开图不自动触发). */
    private static final ObjectSet<Planet> asteroids = new ObjectSet<>();

    /** 这颗星球是不是被本模组配置成了小行星/环带外观. */
    public static boolean isAsteroid(Planet planet){
        return asteroids.contains(planet);
    }

    private AsteroidSetup(){
    }

    /**
     * 扫描所有模组的星球 JSON 并应用小行星配置.
     *
     * <p>调用时机: {@code ContentInitEvent}. 必须晚于 JSON 内容创建(否则星球还不存在),
     * 又必须早于 {@code content.load()}(否则 {@code meshLoader} 已经被取走了).</p>
     */
    public static void apply(){
        int mods = 0, files = 0, found = 0, applied = 0;

        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            //关键: 必须分两次 child(). ZipFi(jar 模组, 手机上就是这种)不认
            //"content/planets" 这种一次性的复合路径, 会当成一个不存在的单层名字.
            //原版 ContentParser 自己也是 mod.root.child("content").child("planets") 这样拼的.
            Fi contentRoot = mod.root.child("content");
            if(!contentRoot.exists()) continue;

            Fi dir = contentRoot.child("planets");
            if(!dir.exists()) continue;

            mods++;

            Seq<Fi> jsonFiles = dir.findAll(f -> f.extEquals("json"));
            files += jsonFiles.size;

            for(Fi file : jsonFiles){
                try{
                    Jval value = readJson(file);
                    if(value == null || !value.isObject()) continue;

                    Jval config = value.get(KEY);
                    if(config == null || !config.isObject()) continue;

                    found++;
                    if(applyFile(mod, file, value, config)) applied++;
                }catch(Throwable t){
                    Log.err("[asteroid] 处理 '@' 失败, 已跳过.", file.name());
                    Log.err(t);
                }
            }
        }

        //这条必须无条件打: 它同时说明"扫描有没有跑到"和"看到几个 asteroid 段"
        Log.info("[asteroid] 扫描完成: @ 个模组有 content/planets, @ 个 json, @ 个声明了 '@', 成功应用 @ 个.",
            mods, files, found, KEY, applied);
    }

    private static @Nullable Jval readJson(Fi file){
        String text = file.readString("UTF-8");
        //记事本可能写入 BOM
        if(text.startsWith("\uFEFF")) text = text.substring(1);
        return Jval.read(text);
    }

    private static boolean applyFile(Mods.LoadedMod mod, Fi file, Jval value, Jval config){
        //同时写了 "mesh" 的话会被这里覆盖, 提醒一下
        if(value.has("mesh")){
            Log.warn("[asteroid] '@' 同时写了 'mesh' 和 '@', 小行星外观会覆盖 'mesh'.", file.name(), KEY);
        }

        //JSON 星球的内容名固定是 "<模组内部名>-<文件名去扩展名>"
        String name = mod.name + "-" + file.nameWithoutExtension();
        Planet planet = Vars.content.planet(name);

        Log.info("[asteroid] '@' 声明了小行星外观, 目标星球 '@'.", file.name(), name);

        if(planet == null){
            Log.err("[asteroid] 找不到对应的星球 '@', 已跳过.", name);
            return false;
        }

        //小行星是"单扇区、无网格"的天体; 写了 sectorSize 的就不是小行星了
        if(planet.grid != null || planet.sectors.size != 1 || planet.sectors.first().tile != Ptile.empty){
            Log.warn("[asteroid] 星球 '@' 不是单扇区结构(请删掉 sectorSize), 忽略小行星外观配置.", name);
            return false;
        }

        Block baseBlock = null;
        Color baseColor = parseColor(config.getString("base", null));
        if(baseColor == null){
            baseBlock = findBlock(mod, config.getString("base", "stone-wall"), planet);
            if(baseBlock == null){
                Log.err("[asteroid] 星球 '@' 的 base '@' 既不是颜色也不是存在的方块, 已跳过.",
                    name, config.getString("base", "stone-wall"));
                return false;
            }
            baseColor = baseBlock.mapColor;
        }

        //tint: 颜色直接用; 方块则按原版规则把 alpha 取反作为染色比例
        String tintRaw = config.getString("tint", "ice-wall");
        Color tintColor = parseColor(tintRaw);
        Color iconColor;

        if(tintColor != null){
            iconColor = tintColor;
        }else{
            Block tintBlock = findBlock(mod, tintRaw, planet);
            if(tintBlock == null){
                //找不到就退回 base, 至少不会崩
                tintColor = baseColor;
                iconColor = baseColor;
            }else{
                iconColor = tintBlock.mapColor;
                tintColor = tintBlock.mapColor.cpy().a(1f - tintBlock.mapColor.a);
            }
        }

        int seed = config.getInt("seed", planet.id + 1);
        float tintThreshold = config.getFloat("tintThreshold", 0.5f);
        int pieces = Math.max(0, config.getInt("pieces", 12));
        float scale = Math.max(0.1f, config.getFloat("scale", 2f));

        //星球级参数, 数值照抄 Planets.makeAsteroid
        planet.hasAtmosphere = false;
        planet.updateLighting = false;
        planet.drawOrbit = false;
        planet.accessible = false;
        planet.clipRadius = config.getFloat("clipRadius", 2f);
        planet.defaultEnv = Env.space;
        planet.icon = config.getString("icon", "commandRally");
        planet.camRadius = 0.68f * scale;
        planet.minZoom = config.getFloat("minZoom", 0.6f);

        //JSON 没指定生成器时补一个原版小行星生成器(否则它连"能不能着陆"都判断不了)
        if(planet.generator == null){
            planet.generator = new AsteroidGenerator();
        }

        final Color fbase = baseColor, ftint = tintColor, ficon = iconColor;

        //环带模式: 把整颗天体摊成"绕恒星一圈"的小行星带, 不再是一团碎块
        boolean belt = config.getBool("belt", false);

        if(belt && planet.parent == null){
            Log.err("[asteroid] 星球 '@' 没有 parent(不在任何轨道上), 无法生成环带, 退回普通小行星.", name);
            belt = false;
        }

        if(belt){
            int count = Mathf.clamp(config.getInt("beltCount", 32), 1, 512);

            //石头尺寸区间, 单位是 planet.radius 的倍数.
            //beltRockSize 是旧字段: 写了就当作"固定尺寸", 也就是 min = max.
            float legacy = config.getFloat("beltRockSize", -1f);
            float rockMin = config.getFloat("beltRockSizeMin", legacy > 0f ? legacy * 0.45f : 2f);
            float rockMax = config.getFloat("beltRockSizeMax", legacy > 0f ? legacy : 8f);

            rockMin = Math.max(0.01f, Math.min(rockMin, rockMax));
            rockMax = Math.max(rockMin, Math.max(rockMin, rockMax));

            float thickness = Mathf.clamp(config.getFloat("beltThickness", 0.06f), 0f, 1f);
            float jitter = Mathf.clamp(config.getFloat("beltJitter", 0.03f), 0f, 1f);
            float viewScale = Math.max(0.05f, config.getFloat("beltViewScale", 0.35f));

            //相机要拉到能看出一段弧线的距离; 裁剪球也要跟着放大, 否则环带一大半会被视锥剔掉
            planet.camRadius = planet.orbitRadius * viewScale;
            planet.clipRadius = planet.orbitRadius * 1.4f;

            //远平面默认写死 150(PlanetRenderer 构造时设置), 环带远端会被裁掉.
            //这里按"最坏情况下的相机距离 + 裁剪半径"放宽: 变焦最多 2.4 倍,
            //camPos 长度 = (radius + camRadius) * 4 + (zoom - 1) * 2 * (radius + camRadius),
            //所以 zoom 拉满时系数约 6.8.
            float needed = 7f * (planet.radius + planet.camRadius) + planet.clipRadius;
            if(config.has("farPlane")){
                needed = Math.max(needed, config.getFloat("farPlane", needed));
            }
            widenFarPlane(needed);

            final BeltMesh beltMesh = BeltMesh.build(planet, fbase, ftint, ficon, seed,
                count, rockMin, rockMax, thickness, jitter, tintThreshold);
            planet.meshLoader = () -> beltMesh;

            Log.info("[asteroid] 星球 '@' 已配置为环带 (石头=@, 尺寸=@~@x, 轨道半径=@, 厚度=@, 抖动=@, base=@, tint=@).",
                name, count, rockMin, rockMax, planet.orbitRadius, thickness, jitter,
                config.getString("base", "stone-wall"), tintRaw);
        }else{
            planet.meshLoader = () -> buildMesh(planet, fbase, ftint, ficon, seed, tintThreshold, pieces, scale);

            Log.info("[asteroid] 星球 '@' 已配置为小行星 (base=@, tint=@, seed=@, pieces=@, scale=@).",
                name, config.getString("base", "stone-wall"), tintRaw, seed, pieces, scale);
        }

        asteroids.add(planet);

        return true;
    }

    /**
     * 照抄 {@code Planets.makeAsteroid} 的网格: 一颗噪声球当主体, 再加若干随机方向、
     * 随机距离的小碎块, 全部用 {@link MultiMesh} 合起来.
     *
     * <p>颜色在调用前就解析好了: 用方块时已经做了原版的 alpha 取反, 用色码时则原样使用.</p>
     */
    private static GenericMesh buildMesh(Planet planet, Color baseColor, Color tintColor, Color iconColor,
                                         int seed, float tintThreshold, int pieces, float scale){
        planet.iconColor = iconColor;

        Seq<GenericMesh> meshes = new Seq<>();
        Rand rand = new Rand(planet.id + 2);

        meshes.add(new NoiseMesh(
            planet, seed, 2, planet.radius, 2, 0.55f, 0.45f, 14f,
            baseColor, tintColor, 3, 0.6f, 0.38f, tintThreshold
        ));

        for(int j = 0; j < pieces; j++){
            meshes.add(new MatMesh(
                new NoiseMesh(planet, seed + j + 1, 1, 0.022f + rand.random(0.039f) * scale,
                    2, 0.6f, 0.38f, 20f, baseColor, tintColor, 3, 0.6f, 0.38f, tintThreshold),
                new Mat3D().setToTranslation(
                    Tmp.v31.setToRandomDirection(rand).setLength(rand.random(0.44f, 1.4f) * scale)
                )
            ));
        }

        return new MultiMesh(meshes.toArray(GenericMesh.class));
    }

    /**
     * 放大星球渲染相机的远平面.
     *
     * <p>{@code PlanetRenderer} 构造时把 {@code cam.far} 写死成 150, 环带这种横跨整个轨道
     * 的网格会被远平面裁掉. {@code cam} 是 {@code public final Camera3D}, {@code far} 是
     * public 字段, 所以直接改就行.</p>
     *
     * <p>放远平面会牺牲一点深度精度, 但这里 {@code cam.near} 很小, 而我们的偏移量都在
     * 0.005 半径这个量级, 实测精度仍然绰绰有余.</p>
     */
    private static void widenFarPlane(float needed){
        if(Vars.headless || Vars.renderer == null || Vars.renderer.planets == null) return;

        float want = needed * 1.15f;
        var cam = Vars.renderer.planets.cam;

        if(cam.far < want){
            float old = cam.far;
            cam.far = want;
            Log.info("[asteroid] 远平面 @ -> @, 避免环带远端被裁.", old, want);
        }
    }

    private static @Nullable Block findBlock(Mods.LoadedMod mod, @Nullable String name, Planet planet){
        if(name == null || name.trim().isEmpty()) return null;

        Block block = Vars.content.block(name.trim());
        if(block == null){
            block = Vars.content.block(mod.name + "-" + name.trim());
        }

        //仍然找不到就把 camelCase 转成 kebab-case 再试一次:
        //内容名统一是 stone-wall / ice-wall 这种写法, 手写 stoneWall 是最常见的错误.
        if(block == null){
            String kebab = toKebab(name.trim());
            if(!kebab.equals(name.trim())){
                block = Vars.content.block(kebab);
                if(block == null){
                    block = Vars.content.block(mod.name + "-" + kebab);
                }
            }
        }

        return block;
    }

    /** {@code stoneWall} -> {@code stone-wall}. */
    private static String toKebab(String name){
        StringBuilder result = new StringBuilder(name.length() + 4);

        for(int i = 0; i < name.length(); i++){
            char c = name.charAt(i);

            if(Character.isUpperCase(c)){
                if(i > 0 && name.charAt(i - 1) != '-'){
                    result.append('-');
                }
                result.append(Character.toLowerCase(c));
            }else{
                result.append(c);
            }
        }

        return result.toString();
    }

    /**
     * 把字符串解析成颜色; 不是颜色就返回 null (交给方块名处理).
     *
     * <p>只认 {@code #} 开头的或者刚好 6/8 位十六进制的写法, 这样不会和方块名冲突.
     * 8 位时最后两位是 alpha; 3 位简写 arc 不支持.</p>
     */
    private static @Nullable Color parseColor(@Nullable String raw){
        if(raw == null) return null;

        String s = raw.trim();
        if(s.isEmpty()) return null;

        boolean looksLikeColor = s.startsWith("#") || s.matches("(?i)[0-9a-f]{6}([0-9a-f]{2})?");
        if(!looksLikeColor) return null;

        try{
            return Color.valueOf(s);
        }catch(Throwable ignored){
            return null;
        }
    }
}
