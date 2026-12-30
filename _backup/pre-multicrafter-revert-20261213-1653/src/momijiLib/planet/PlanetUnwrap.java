package momijiLib.planet;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.Mesh;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.Texture.TextureWrap;
import arc.graphics.VertexAttribute;
import arc.graphics.g2d.Draw;
import arc.graphics.g2d.Fill;
import arc.graphics.g2d.Lines;
import arc.graphics.gl.Shader;
import arc.math.Mat;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.struct.ObjectMap;
import arc.struct.Seq;
import arc.util.Align;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Strings;
import arc.util.Time;
import arc.util.Tmp;
import mindustry.Vars;
import mindustry.content.TechTree.TechNode;
import mindustry.game.SectorInfo;
import mindustry.game.Team;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.graphics.g3d.PlanetGrid.Corner;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.type.SectorPreset;
import mindustry.ui.Fonts;
import mindustry.ui.dialogs.PlanetDialog;
import mindustry.ui.dialogs.BaseDialog;

/**
 * 把星球地表按等距投影(equirectangular)展开成一张图, 在游戏内显示, 并叠上昼夜光照.
 *
 * <p>取色原理和引擎渲染完全一致: {@code HexMesh} 的顶点颜色来自
 * {@code MeshBuilder.buildHex(planet.generator, ...)} 里的 {@code mesher.getColor(tile.v, out)},
 * 而 {@code PlanetGenerator} 实现了 {@link mindustry.graphics.g3d.HexMesher}, 所以
 * {@code planet.generator.getColor(方向, 颜色)} 就是对任意方向取色——<b>纯数学, 不需要 GL</b>.</p>
 *
 * <p><b>颜色里的 alpha 不是不透明度</b>: {@code getColor} 返回 {@code mapColor} 但把 alpha 换成了
 * {@code 1 - albedo}, 而 {@code planet.vert} 里 {@code albedo = 1.0 - a_color.a} 只用来算镜面高光,
 * 输出 alpha 恒为 1. 所以写图前必须把 alpha 压成 1, 否则水体(albedo 0.9)会整片透明.</p>
 *
 * <p><b>昼夜</b>: 单独的着色器在绘制时算, 不去烧进贴图。因为行星都在 XZ 平面公转, 太阳方向的 y 分量为 0,
 * 绕 Y 轴自转不会改变它, 所以分界线在等距图上就是一条竖直线, 自转时整体横向平移。</p>
 *
 * @since 2026-11-24
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetUnwrap{
    /** 输出尺寸; 2:1 才符合等距投影. 越大越慢: 每个像素要跑 3~4 次 simplex 噪声,
     *  768x384 在桌面端是百毫秒级, 手机上也能接受. */
    public static int width = 768, height = 384;

    /** 夜面最低亮度; 0 = 全黑, 1 = 不压暗. 纯黑会把地图看丢, 所以给个底. */
    public static float nightBrightness = 0.12f;

    /** 昼夜分界锐度. 1 = 和引擎一样是 {@code (dot+1)/2} 的余弦渐变; 越大越接近清晰的晨昏线. */
    public static float sharpness = 2.5f;

    /** 泛光模糊半径(像素). 越大光晕越散. */
    public static int glowRadius = 10;

    /** 泛光强度. */
    public static float glowStrength = 0.9f;

    /** 泛光按昼夜衰减的程度: 1 = 白天完全看不到(默认), 0 = 不衰减. */
    public static float glowNightFade = 1f;

    /**
     * 是否让"被进攻"的扇区闪烁.
     *
     * <p>原版是不闪的, 而且 {@code Sector.isAttacked()} 在"有核心但还没清完"时会一直为真,
     * 闪起来没完没了 —— 所以默认关闭. 代码保留, 以后做战役地图时可能用得上.</p>
     */
    public static boolean flashAttacked = false;

    /** "被进攻"用的橙色: 和黄(fx已占领)区分开. */
    private static final Color attackedColor = Pal.accent.cpy().lerp(Pal.remove, 0.45f);

    /** 是否用我们自己的发射界面替换原版的发射流程(阶段一先只做骨架). */
    /**
     * 是否用我们自己的发射界面(LaunchDialog).
     *
     * <p>暂时关掉: 自定义界面读地图文件时, 原版读取器会真的创建 Building 并注册进全局组,
     * 导致建筑泄漏到真实世界. 先用回原版的发射流程(它自带资源校验), 等泄漏问题解决再打开.</p>
     */
    public static boolean useCustomLaunchDialog = false;

    /** 数字区块是否要求与发射源相邻(战役专属区块不受限, 原版也是如此). */
    public static boolean adjacencyRequired = true;

    /** 跨天体转移曲线: 赤道上的横向偏移基准(图像宽度的比例). 想让曲线更宽就调大. */
    public static float equatorBaseOffset = 0.06f;
    /** 跨天体转移曲线: 目标离赤道越远, 横向偏移额外放大的倍数(1 = 两极处翻倍). */
    public static float equatorPoleBoost = 3f;

    /** 战役地图区块的脉动色(灰 -> 白), 每帧更新. */
    private static final Color presetColor = new Color();

    /** 原版战役地图那种灰到白的脉动. */
    private static Color presetPulse(){
        return presetColor.set(Color.gray).lerp(Color.white, Mathf.absin(Time.time, 6f, 1f));
    }

    /**
     * 是否要求战役区块"必须有明确的地图文件引用"({@code SectorPreset.fileName} 非空).
     *
     * <p>默认<b>关闭</b>: 实测原版塞普罗/埃雷克尔的 preset 这个字段也拿不到值, 开了会导致一个战役区块都不显示.
     * 代码保留, 以后要区分"带地图文件的实体战役区块"和"纯生成的预设扇区"时再打开.</p>
     */
    public static boolean requireCampaignMapFile = false;

    /** 展开图对话框是否正开着(星球实验室据此让出滚动焦点). */
    public static boolean visible;
    /** 当前打开的对话框(双击进入区块前要先把它关掉). */
    private static @Nullable BaseDialog openDialog;

    /** 进入区块(已占领/被进攻): 走原版的 playSelected. */
    public static void enterSector(Sector sector){
        if(sector == null) return;

        PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;
        if(dialog == null) return;

        //未占领的数字区块: 强制从"紧邻目标的己方区块"发射.
        //原版 playSelected 会自己找发射源(可能不相邻), 这里先把 launchSector 定下来,
        //原版的 findLauncher 会优先用它.
        if(!ownsSector(sector) && !isCampaignSector(sector) && Vars.state != null && Vars.state.isGame()){
            Sector from = adjacentLauncher(sector);

            if(from == null){
                if(Vars.ui != null) Vars.ui.showInfoFade("@mj.launch.notadjacent");
                return;
            }

            dialog.launchSector = from;
        }

        dialog.selected = sector;

        try{
            if(playSelectedMethod == null && !playSelectedChecked){
                playSelectedChecked = true;

                var method = PlanetDialog.class.getDeclaredMethod("playSelected");
                method.setAccessible(true);
                playSelectedMethod = method;
            }

            if(playSelectedMethod != null){
                playSelectedMethod.invoke(dialog);
            }
        }catch(Throwable t){
            Log.warn("[unwrap] 反射调用 playSelected 失败: @", t.getMessage());
        }
    }

    /**
     * 找"紧邻目标且已有基地"的发射源.
     *
     * <p>当前所在区块优先(它就是最自然的出发点), 否则在同星球的相邻区块里找一个己方的.</p>
     */
    public static @Nullable Sector adjacentLauncher(Sector to){
        if(to == null) return null;

        Sector current = Vars.state != null && Vars.state.isGame() ? Vars.state.getSector() : null;

        if(current != null && current.planet == to.planet && ownsSector(current) && current.near().contains(to)){
            return current;
        }

        for(Sector near : to.near()){
            if(near != null && ownsSector(near) && near.planet == to.planet){
                return near;
            }
        }

        return null;
    }

    /**
     * 从当前所在区块出发是否能到达目标区块.
     *
     * <p>规则:</p>
     * <ul>
     *     <li>不在游戏内(战役界面) → 不管;</li>
     *     <li>目标已有基地 → 是"进入", 不管;</li>
     *     <li>目标是战役专属区块 → 可以从任意发射源去(原版规则);</li>
     *     <li>其余(数字区块) → 必须与当前区块<b>紧邻</b>.</li>
     * </ul>
     */
    public static boolean canLaunchHere(Sector to){
        if(to == null) return true;
        if(Vars.state == null || !Vars.state.isGame()) return true;
        if(ownsSector(to)) return true;
        if(isCampaignSector(to)) return true;

        Sector current = Vars.state.getSector();

        if(current == null || current.planet != to.planet) return true;

        return current.near().contains(to);
    }

    /**
     * 是否是真正的战役区块: 有 preset 并且 {@code requireUnlock}.
     *
     * <p>{@code requireUnlock=false} 的 preset 只是"带地图文件的普通区块"(比如测试场),
     * 不该享受战役区块的特权(可从任意发射源前往、不需要相邻).</p>
     */
    public static boolean isCampaignSector(Sector sector){
        return sector != null && sector.preset != null && sector.preset.requireUnlock;
    }

    /**
     * 玩家是否<b>真的</b>占领了这个扇区.
     *
     * <p>原版 {@code Sector.hasBase()} 只看 {@code save != null}, 而清战役进度/手动删档之后,
     * 内存里的 {@code sector.save} 可能还指向一个已经不存在的文件, 于是展开图会把它们
     * 继续按"己方"上色、发射判定也把它们当发射源.</p>
     *
     * <p>这里额外确认存档文件确实存在; 读不到文件时保守地沿用原版结果, 避免误伤正常存档.</p>
     */
    /**
     * 归属判定的缓存.
     *
     * <p>原版 {@code Sector.hasBase()} 不够可靠(清战役进度/删档后内存里的 save 可能指向不存在的文件),
     * 所以这里要多做一次文件存在性判断. 但那个判断是文件系统调用, 而展开图每帧都要对每个扇区
     * 判一次归属 —— 200 个扇区就是每帧几百次 stat, 手机上很卡.</p>
     *
     * <p>归属只在"打开地图"这一刻有意义(打开期间游戏暂停, 不会变化), 所以按次缓存:
     * 每次 {@link #show} 清空一次. 代价是运行中手动删存档文件不会立刻反映, 重新打开地图即可.</p>
     */
    private static final ObjectMap<Sector, Boolean> ownsCache = new ObjectMap<>();

    public static boolean ownsSector(Sector sector){
        if(sector == null) return false;

        Boolean cached = ownsCache.get(sector);
        if(cached != null) return cached;

        boolean result = computeOwns(sector);
        ownsCache.put(sector, result);
        return result;
    }

    private static boolean computeOwns(Sector sector){
        if(!sector.hasBase()) return false;

        try{
            return sector.save != null && sector.save.file != null && sector.save.file.exists();
        }catch(Throwable t){
            return true;
        }
    }



    private static @Nullable java.lang.reflect.Method playSelectedMethod;
    private static boolean playSelectedChecked;

    /** 把所有星球界面相关的对话框都关掉(发射完成、进入区块前用). */
    public static void hideAll(){
        if(openDialog != null){
            openDialog.hide();
            openDialog = null;
        }

        if(PlanetLab.preview != null && PlanetLab.preview.isShown()){
            PlanetLab.preview.hide();
        }

        visible = false;
    }

    /** {@code SectorPreset.fileName} 是私有字段, 反射拿一次并缓存. */
    private static @Nullable java.lang.reflect.Field presetFileField;
    private static boolean presetFileChecked;

    /** 反射读 {@code SectorPreset.fileName}, 判断这个 preset 有没有明确的地图文件引用. */
    /** 这个 preset 是否有明确的地图文件引用(反射读 private 的 fileName). */
    public static boolean hasMapFile(SectorPreset preset){
        if(preset == null) return false;

        if(!presetFileChecked){
            presetFileChecked = true;

            try{
                var field = SectorPreset.class.getDeclaredField("fileName");
                field.setAccessible(true);
                presetFileField = field;
            }catch(Throwable t){
                Log.warn("[unwrap] 反射读取 SectorPreset.fileName 失败.");
            }
        }

        if(presetFileField == null) return true;

        try{
            Object value = presetFileField.get(preset);
            return value instanceof String s && !s.isEmpty();
        }catch(Throwable t){
            return false;
        }
    }

    /** 读出 preset 的地图文件名(不含扩展名), 没有则 null. */
    public static @Nullable String mapFileName(SectorPreset preset){
        if(preset == null) return null;

        if(!presetFileChecked){
            presetFileChecked = true;

            try{
                var field = SectorPreset.class.getDeclaredField("fileName");
                field.setAccessible(true);
                presetFileField = field;
            }catch(Throwable t){
                Log.warn("[unwrap] 反射读取 SectorPreset.fileName 失败.");
            }
        }

        if(presetFileField == null) return null;

        try{
            Object value = presetFileField.get(preset);
            return value instanceof String s && !s.isEmpty() ? s : null;
        }catch(Throwable t){
            return null;
        }
    }

    /**
     * 强制开启开发者界面(由 {@code LibLoad.devMode} 设置).
     *
     * <p>除此之外还会读游戏的开发者相关设置: 原版没有单独的"开发者模式"开关,
     * 设置里的 Developer Options 页面是一组独立项, 其中"启用控制台"({@code console})
     * 是最接近"开发者模式"的那个.</p>
     */
    public static boolean forceDevMode;

    /** 是否显示开发者按钮(颜色/反光/灯光/校准). */
    public static boolean isDevMode(){
        if(forceDevMode) return true;

        return Core.settings != null && LabSettings.enabled(LabSettings.devMode);
    }

    private static final ObjectMap<Planet, Texture> colorCache = new ObjectMap<>();
    private static final ObjectMap<Planet, Texture> specularCache = new ObjectMap<>();
    private static final ObjectMap<Planet, Texture> emissiveCache = new ObjectMap<>();
    private static final ObjectMap<Planet, Texture> glowCache = new ObjectMap<>();
    /** 记录生成时用的种子, 种子变了就重新生成(否则会和屏幕上看到的图案对不上). */
    private static final ObjectMap<Planet, Integer> seeds = new ObjectMap<>();
    /** 记录上次使用的"外部替换图时间戳", 用于检测运行中放/删图. */
    private static final ObjectMap<Planet, Long> overrideStamps = new ObjectMap<>();
    /** 最近一次用到某颗星球展开图的时间戳, 供 {@link #trimCache} 做 LRU 淘汰. */
    private static final ObjectMap<Planet, Long> lastUsed = new ObjectMap<>();

    private PlanetUnwrap(){
    }

    /** 地表颜色图(alpha 已压成 1). 必须在 GL 线程调用. */
    public static @Nullable Texture texture(Planet planet){
        ensure(planet);
        return colorCache.get(planet);
    }

    /** 反光强度图(灰度, 值 = 1 - albedo). */
    public static @Nullable Texture specularTexture(Planet planet){
        ensure(planet);
        return specularCache.get(planet);
    }

    /** 发光通道图(rgb = 发光色, a = 遮罩); 星球没有 emissive 时为 null. */
    public static @Nullable Texture emissiveTexture(Planet planet){
        ensure(planet);
        return emissiveCache.get(planet);
    }

    /** 泛光图(发光色预乘遮罩后再模糊); 没有 emissive 时为 null. */
    public static @Nullable Texture glowTexture(Planet planet){
        ensure(planet);
        return glowCache.get(planet);
    }

    private static void ensure(Planet planet){
        //每次取用都刷新时间戳, 淘汰时按"最久没用"挑
        lastUsed.put(planet, System.currentTimeMillis());

        //JSON 星球的自定义网格优先: 它的外观完全由 JSON 里的 "mesh" 决定, 和 generator 无关.
        JsonMeshSampler jsonSampler = JsonMeshSampler.find(planet);
        boolean useJson = jsonSampler != null;

        Texture existing = colorCache.get(planet);
        Integer cachedSeed = seeds.get(planet);
        int seed = planet.generator == null ? 0 : planet.generator.seed;
        //把"用的是哪条取色路径"也计入缓存键, 避免换源后拿到旧图
        int cacheKey = seed * 31 + (useJson ? 1 : 0);

        //外部替换图的时间戳也参与缓存判断: 运行中往目录里放/删图也能立刻生效
        long overrideStamp = PlanetCache.overrideStamp("unwrap", planet);
        Long cachedOverrideStamp = overrideStamps.get(planet);

        if(existing != null && !existing.isDisposed() && cachedSeed != null && cachedSeed == cacheKey
            && cachedOverrideStamp != null && cachedOverrideStamp == overrideStamp){
            return;
        }

        if(!useJson && planet.generator == null){
            Log.err("[unwrap] 星球 '@' 既没有 generator 也没有 JSON mesh, 无法取色.", planet.name);
            return;
        }

        int w = width, h = height;

        //磁盘缓存键: 星球名 + 尺寸 + 取色来源(生成器种子 / JSON 时间戳) + 算法版本
        String cacheId = PlanetCache.safe(planet.name) + "-" + w + "x" + h + "-v" + PlanetCache.version
            + "-" + (useJson ? "json" + (jsonSampler.stamp / 1000L) : "gen" + seed);

        //外部替换图优先: momiji-images/unwrap/<星球名>.png
        Pixmap override = PlanetCache.loadOverride("unwrap", planet);

        if(override != null){
            dispose(planet);

            colorCache.put(planet, toTexture(override));
            trimCache(planet);
            seeds.put(planet, cacheKey);
            overrideStamps.put(planet, overrideStamp);

            Log.info("[unwrap] 星球 '@': 使用外部替换图.", planet.name);
            return;
        }

        //命中就直接用磁盘上的图, 完全跳过噪声采样
        Pixmap cachedColor = PlanetCache.load(cacheId + "-color");

        if(cachedColor != null){
            dispose(planet);

            colorCache.put(planet, toTexture(cachedColor));
            trimCache(planet);

            Pixmap cachedSpecular = PlanetCache.load(cacheId + "-spec");
            if(cachedSpecular != null) specularCache.put(planet, toTexture(cachedSpecular));

            Pixmap cachedEmissive = PlanetCache.load(cacheId + "-emis");
            if(cachedEmissive != null) emissiveCache.put(planet, toTexture(cachedEmissive));

            Pixmap cachedGlow = PlanetCache.load(cacheId + "-glow");
            if(cachedGlow != null) glowCache.put(planet, toTexture(cachedGlow));

            seeds.put(planet, cacheKey);
            overrideStamps.put(planet, overrideStamp);

            Log.info("[unwrap] 星球 '@': 命中磁盘缓存 (@).", planet.name, cacheId);
            return;
        }

        dispose(planet);

        Pixmap colorPixmap = new Pixmap(w, h);
        Pixmap specularPixmap = new Pixmap(w, h);
        //只有声明了 isEmissive 的星球才有发光通道(原版里是塞普罗)
        boolean hasEmissive = !useJson && planet.generator != null && planet.generator.isEmissive();
        Pixmap emissivePixmap = hasEmissive ? new Pixmap(w, h) : null;

        //泛光用: 先把发光色按遮罩预乘到浮点缓冲, 之后整体做一次盒式模糊.
        //这样比在片元里多采样十几次便宜得多, 而且运行期零开销.
        float[] glowR = hasEmissive ? new float[w * h] : null;
        float[] glowG = hasEmissive ? new float[w * h] : null;
        float[] glowB = hasEmissive ? new float[w * h] : null;

        Color color = new Color();
        Color emissive = new Color();
        Vec3 dir = new Vec3();

        long start = System.currentTimeMillis();

        for(int y = 0; y < h; y++){
            double lat = (0.5 - (y + 0.5) / h) * Math.PI;
            double cl = Math.cos(lat), sl = Math.sin(lat);

            for(int x = 0; x < w; x++){
                double lon = ((x + 0.5) / w * 2.0 - 1.0) * Math.PI;
                dir.set((float)(cl * Math.cos(lon)), (float)sl, (float)(cl * Math.sin(lon)));

                if(useJson){
                    jsonSampler.color(dir, color);
                }else{
                    planet.generator.getColor(dir, color);
                }

                //alpha 存的是反光强度, 不是不透明度(见类注释)
                float specular = 1f - color.a;

                color.a = 1f;
                colorPixmap.set(x, y, color);

                //灰色表示反光强度: 越亮越"光"
                specularPixmap.set(x, y, Tmp.c1.set(specular, specular, specular, 1f));

                if(emissivePixmap != null){
                    emissive.set(0f, 0f, 0f, 0f);
                    planet.generator.getEmissiveColor(dir, emissive);
                    emissivePixmap.set(x, y, emissive);

                    int i = y * w + x;
                    float a = emissive.a;
                    glowR[i] = emissive.r * a;
                    glowG[i] = emissive.g * a;
                    glowB[i] = emissive.b * a;
                }
            }
        }

        //先落盘再交给纹理(纹理会接管并释放 Pixmap)
        PlanetCache.save(cacheId + "-color", colorPixmap);
        PlanetCache.save(cacheId + "-spec", specularPixmap);

        Texture colorTexture = toTexture(colorPixmap);
        Texture specularTexture = toTexture(specularPixmap);

        colorCache.put(planet, colorTexture);
        trimCache(planet);
        specularCache.put(planet, specularTexture);

        if(emissivePixmap != null){
            PlanetCache.save(cacheId + "-emis", emissivePixmap);

            Texture emissiveTexture = toTexture(emissivePixmap);
            emissiveCache.put(planet, emissiveTexture);

            //泛光图: 对预乘后的发光色做两次盒式模糊(横向 + 纵向各一次, 跑两轮更平滑)
            Pixmap glowPixmap = new Pixmap(w, h);

            blur(glowR, glowG, glowB, w, h, glowRadius);
            blur(glowR, glowG, glowB, w, h, glowRadius / 2);

            for(int y = 0; y < h; y++){
                for(int x = 0; x < w; x++){
                    int i = y * w + x;
                    glowPixmap.set(x, y, Tmp.c1.set(
                        Mathf.clamp(glowR[i], 0f, 1f),
                        Mathf.clamp(glowG[i], 0f, 1f),
                        Mathf.clamp(glowB[i], 0f, 1f), 1f));
                }
            }

            PlanetCache.save(cacheId + "-glow", glowPixmap);

            Texture glowTexture = toTexture(glowPixmap);
            glowCache.put(planet, glowTexture);
        }

        seeds.put(planet, cacheKey);
        overrideStamps.put(planet, overrideStamp);

        Log.info("[unwrap] 星球 '@': @x@ 展开图生成完毕, 用时 @ ms (来源=@, seed=@, emissive=@).",
            planet.name, w, h, System.currentTimeMillis() - start, useJson ? "JSON mesh" : "generator", seed, hasEmissive);
    }

    /** Pixmap -> 线性过滤纹理, 并释放 Pixmap. */
    private static Texture toTexture(Pixmap pixmap){
        Texture texture = new Texture(pixmap);
        texture.setFilter(TextureFilter.linear);
        //横向循环: 等距投影的 ±180° 是同一条经线, 所以横着拖多远都能无缝接上
        texture.setWrap(TextureWrap.repeat, TextureWrap.clampToEdge);
        pixmap.dispose();
        return texture;
    }

    /** 对三张浮点图做一次可分离盒式模糊(原地). */
    private static void blur(float[] r, float[] g, float[] b, int w, int h, int radius){
        if(radius <= 0) return;

        float[] tmpR = new float[r.length], tmpG = new float[g.length], tmpB = new float[b.length];

        //横向: 原图 -> tmp
        for(int y = 0; y < h; y++){
            int base = y * w;
            float sr = 0, sg = 0, sb = 0;
            int win = radius * 2 + 1;

            for(int d = -radius; d <= radius; d++){
                int i = base + Mathf.clamp(d, 0, w - 1);
                sr += r[i]; sg += g[i]; sb += b[i];
            }

            for(int x = 0; x < w; x++){
                tmpR[base + x] = sr / win;
                tmpG[base + x] = sg / win;
                tmpB[base + x] = sb / win;

                int add = base + Mathf.clamp(x + radius + 1, 0, w - 1);
                int sub = base + Mathf.clamp(x - radius, 0, w - 1);
                sr += r[add] - r[sub];
                sg += g[add] - g[sub];
                sb += b[add] - b[sub];
            }
        }

        //纵向: tmp -> 原图
        for(int x = 0; x < w; x++){
            float sr = 0, sg = 0, sb = 0;
            int win = radius * 2 + 1;

            for(int d = -radius; d <= radius; d++){
                int i = Mathf.clamp(d, 0, h - 1) * w + x;
                sr += tmpR[i]; sg += tmpG[i]; sb += tmpB[i];
            }

            for(int y = 0; y < h; y++){
                int i = y * w + x;
                r[i] = sr / win;
                g[i] = sg / win;
                b[i] = sb / win;

                int add = Mathf.clamp(y + radius + 1, 0, h - 1) * w + x;
                int sub = Mathf.clamp(y - radius, 0, h - 1) * w + x;
                sr += tmpR[add] - tmpR[sub];
                sg += tmpG[add] - tmpG[sub];
                sb += tmpB[add] - tmpB[sub];
            }
        }
    }

    /** 打开一个显示展开图的对话框. */
    public static void show(Planet planet){
        show(planet, null);
    }

    /**
     * 打开一个显示展开图的对话框.
     *
     * @param onClose 关闭时回调; 生成失败(没有 generator)也会立刻回调一次, 方便调用方复位状态.
     */
    public static void show(Planet planet, @Nullable Runnable onClose){
        //归属判定按"每次打开"缓存一次: 打开期间游戏暂停, 归属不会变
        ownsCache.clear();

        Texture colorTexture = texture(planet);
        Texture specularTexture = specularTexture(planet);
        Texture emissiveTexture = emissiveTexture(planet);
        Texture glowTexture = glowTexture(planet);

        if(colorTexture == null){
            if(onClose != null) onClose.run();
            return;
        }

        BaseDialog dialog = new BaseDialog("@mj.planet.unwrap.title");
        openDialog = dialog;

        //尺寸用"舞台单位". 桌面端尽量铺满; 移动端屏幕小, 按屏幕尺寸再收一档,
        //否则对话框会把整个 UI 盖住(标题栏和按钮挤到屏幕外).
        float h = maxImageSize(false);
        float w = h * 2f;

        Viewer viewer = new Viewer(planet, colorTexture, specularTexture, emissiveTexture, glowTexture);
        viewer.lit = true;
        viewer.current = colorTexture;

        dialog.cont.add(viewer).size(w, h).pad(6f).row();

        //滚轮兜底: 某些情况下滚轮事件不会派发到子元素(比如被对话框抢走),
        //这里在对话框上再挂一份, 只有元素没处理时才轮到它.
        dialog.addListener(new InputListener(){
            @Override
            public boolean scrolled(InputEvent event, float x, float y, float scrollX, float scrollY){
                return viewer.zoomByScroll(x, y, scrollX, scrollY);
            }
        });

        //底部按钮栏按"开发者模式"分流: 普通模式只留 昼夜 / 扇区 / 退出.
        boolean[] dev = {isDevMode()};
        //用数组包一层, 因为 lambda 内部要引用它自己来重建按钮栏
        Runnable[] buildButtons = new Runnable[1];

        buildButtons[0] = () -> {
            dialog.buttons.clearChildren();
            dialog.buttons.defaults().size(118f, 46f).pad(2f);

            dialog.buttons.button("@mj.planet.unwrap.lighting", () -> viewer.lit = !viewer.lit);
            dialog.buttons.button("@mj.planet.unwrap.sectors", () -> viewer.showSectors = !viewer.showSectors);
            dialog.buttons.button("@mj.planet.unwrap.sectorIds", () -> viewer.showSectorIds = !viewer.showSectorIds);

            if(dev[0]){
                dialog.buttons.button("@mj.planet.unwrap.color", () -> {
                    viewer.current = colorTexture;
                    viewer.lit = true;
                });

                dialog.buttons.button("@mj.planet.unwrap.specular", () -> {
                    viewer.current = specularTexture == null ? colorTexture : specularTexture;
                    viewer.lit = false;
                });

                dialog.buttons.button("@mj.planet.unwrap.emissive", () -> viewer.emissiveOn = !viewer.emissiveOn);

                //校准: 只在对齐出问题时用
                dialog.buttons.label(() -> "[lightgray]u=" + Strings.fixed(viewer.sectorOffsetU, 3)
                    + " v=" + Strings.fixed(viewer.sectorOffsetV, 3)).size(150f, 46f);

                dialog.buttons.button("◀", () -> viewer.sectorOffsetU -= 0.005f).size(46f, 46f);
                dialog.buttons.button("▶", () -> viewer.sectorOffsetU += 0.005f).size(46f, 46f);
                dialog.buttons.button("▲", () -> viewer.sectorOffsetV += 0.005f).size(46f, 46f);
                dialog.buttons.button("▼", () -> viewer.sectorOffsetV -= 0.005f).size(46f, 46f);
                dialog.buttons.button("⇔", () -> viewer.flipSectorU = !viewer.flipSectorU).size(46f, 46f);
                dialog.buttons.button("⇕", () -> viewer.flipSectorV = !viewer.flipSectorV).size(46f, 46f);
                dialog.buttons.button("0", () -> {
                    viewer.sectorOffsetU = 0f;
                    viewer.sectorOffsetV = 0f;
                    viewer.flipSectorU = false;
                    viewer.flipSectorV = false;
                }).size(46f, 46f);
            }

            dialog.buttons.button("@back", Icon.left, dialog::hide).size(150f, 46f);
        };

        buildButtons[0].run();
        dialog.addCloseListener();

        //诊断: 舞台尺寸和屏幕尺寸是否一致, 决定了覆盖层能不能用像素坐标
        Log.info("[unwrap] 舞台 @x@, 屏幕 @x@, 图片矩形 @x@.",
            (int)Core.scene.getWidth(), (int)Core.scene.getHeight(),
            Core.graphics.getWidth(), Core.graphics.getHeight(), (int)w, (int)h);

        //布局后再打一次: 对话框总高有没有超过屏幕
        dialog.shown(() -> Log.info("[unwrap] 对话框 @x@, cont @x@, 屏幕高 @.",
            (int)dialog.getWidth(), (int)dialog.getHeight(),
            (int)dialog.cont.getWidth(), (int)dialog.cont.getHeight(),
            Core.graphics.getHeight()));

        if(onClose != null){
            dialog.hidden(onClose);
        }

        //关闭时: 保存视角/开关, 还原滚动焦点(否则星球实验室会一直抢不到滚轮)
        dialog.hidden(() -> {
            visible = false;
            if(openDialog == dialog) openDialog = null;

            //发射台流程只开这一层界面(没有实验室), 所以关掉它就等于放弃这次选择;
            //加速器流程还能回到实验室继续选, 那种情况要在实验室关闭时才清理.
            if(LabLaunchHook.isPending() && !LabLaunchHook.isAccelerator()){
                LabLaunchHook.cancel();
            }

            viewer.saveState();

            if(Core.scene != null && Core.scene.getScrollFocus() == viewer){
                Core.scene.setScrollFocus(null);
            }
        });

        dialog.show();

        visible = true;

        //滚轮事件按"滚动焦点"分发: 不把焦点抢过来, 星球实验室每帧都会把它设回自己的元素
        if(Core.scene != null){
            Core.scene.setScrollFocus(viewer);
        }
    }

    /**
     * 展开图 / 区块地图共用的显示尺寸.
     *
     * <p>两个对话框的绘制方式完全不同(展开图是自定义 Element + 着色器, 地图是普通 Image),
     * 但"在屏幕上占多大"必须是同一套算法, 否则会出现"展开图刚好、地图冲出屏幕"这种偏差.</p>
     *
     * @param square true = 正方形(区块地图); false = 2:1(展开图, 返回的是<b>高度</b>)
     */
    public static float maxImageSize(boolean square){
        float uiW = Core.scene.getWidth(), uiH = Core.scene.getHeight();
        //移动端屏幕小: 多留一些给标题/说明/按钮, 并且再乘一个收敛系数
        float reserve = Core.app.isMobile() ? 230f : 180f;
        float factor = Core.app.isMobile() ? 0.55f : 0.94f;

        float availW = Math.max(120f, uiW - 60f);
        float availH = Math.max(120f, uiH - reserve);

        return square
            ? Math.min(availH, availW) * factor
            : Math.min(availH, availW * 0.5f) * factor;
    }

    /**
     * 用着色器把展开图画出来, 并在片元里叠昼夜.
     *
     * <p>顶点着色器只把 [0,1] 的四边形映射到元素在屏幕上的矩形, 片元里把 UV 还原成球面方向,
     * 再按 {@code planet.vert} 的思路算 {@code dot(normal, lightDir)}——太阳方向由
     * {@code (太阳位置 - 星球位置).rotate(Y, 自转)} 得到, 和引擎完全一致.</p>
     */
    public static class Viewer extends Element{
        private static final String VERT =
            "attribute vec3 a_position;\n" +
            "varying vec2 v_uv;\n" +
            "uniform vec4 u_rect;\n" +
            "uniform vec4 u_image;\n" +
            "uniform vec2 u_screen;\n" +
            "void main(){\n" +
            //u_rect 是元素矩形, 四边形永远铺满它; 真正的平移/缩放体现在 u_image 上.
            //UV 由"屏幕像素 -> 图像矩形"反算, 所以可以超出 [0,1](横向循环就靠这个).
            "    vec2 pix = u_rect.xy + a_position.xy * u_rect.zw;\n" +
            //翻转 V: GL 的 v=0 对应 Pixmap 第 0 行(北极), 而四边形底部是 a_position.y=0
            "    v_uv = vec2((pix.x - u_image.x) / u_image.z, 1.0 - (pix.y - u_image.y) / u_image.w);\n" +
            "    gl_Position = vec4((pix / u_screen) * 2.0 - 1.0, 0.0, 1.0);\n" +
            "}";

        private static final String FRAG =
            "varying vec2 v_uv;\n" +
            "uniform sampler2D u_tex;\n" +
            "uniform sampler2D u_emis;\n" +
            "uniform sampler2D u_glow;\n" +
            "uniform vec3 u_light;\n" +
            "uniform vec3 u_ambient;\n" +
            "uniform float u_night;\n" +
            "uniform float u_sharp;\n" +
            "uniform float u_emissive;\n" +
            "uniform float u_bloom;\n" +
            "uniform float u_fade;\n" +
            "void main(){\n" +
            //采样用取模的 UV(横向无限循环), 光照用原始 UV(经度连续, 接缝处不会突变)
            "    vec2 suv = vec2(fract(v_uv.x), clamp(v_uv.y, 0.0, 1.0));\n" +
            "    vec3 col = texture2D(u_tex, suv).rgb;\n" +
            "    vec4 em = texture2D(u_emis, suv);\n" +
            "    vec3 glow = texture2D(u_glow, suv).rgb;\n" +
            //UV -> 球面方向, 和采样时用的是同一个映射
            "    float lat = (0.5 - v_uv.y) * 3.14159265;\n" +
            "    float lon = (v_uv.x * 2.0 - 1.0) * 3.14159265;\n" +
            "    vec3 n = vec3(cos(lat) * cos(lon), sin(lat), cos(lat) * sin(lon));\n" +
            "    float d = dot(n, u_light);\n" +
            //u_sharp = 1 时就是引擎的 (d+1)/2
            "    float soft = clamp(d * u_sharp + 0.5, 0.0, 1.0);\n" +
            "    float shade = mix(u_night, 1.0, soft);\n" +
            "    vec3 norc = u_ambient * shade;\n" +
            //照抄 planet.vert: 越暗的地方发光越明显, 并且发光处趋近"满亮"
            "    float e = em.a * u_emissive * min(pow(max(0.0, (1.0 - norc.r) * 1.2), 3.0), 1.1);\n" +
            "    vec3 base = mix(col, em.rgb, e) * mix(norc, vec3(1.0), e);\n" +
            //泛光按昼夜衰减: 白天几乎看不见, 夜面最亮. u_fade = 0 时退化成"不衰减"
            "    float nightFade = mix(1.0, 1.0 - shade, u_fade);\n" +
            "    base += glow * u_bloom * nightFade;\n" +
            "    gl_FragColor = vec4(base, 1.0);\n" +
            "}";

        private static Mesh mesh;
        private static Shader shader;

        private final Planet planet;
        private final Texture specular;
        private final Texture emissive;
        private final Texture glow;
        private final Vec3 light = new Vec3(0f, 0f, 1f);
        private final Color ambient = new Color(Color.white);

        /** 当前画的贴图. */
        public Texture current;
        /** 是否叠昼夜; 看反光图时可以关掉. */
        public boolean lit = true;
        /** 是否叠发光通道(星球没有 emissive 时无效). */
        public boolean emissiveOn = true;
        /** 是否画扇区覆盖层. */
        public boolean showSectors = true;
        /** 是否在每个扇区中间显示编号(默认关闭). */
        public boolean showSectorIds = false;

        /** 编号全局缩放(相对自动适配值). */
        public float sectorIdScale = 1f;

        /** 鼠标当前悬停的扇区(每帧在 draw 里重算). */
        public @Nullable Sector hoveredSector;
        /** 点击选中的扇区; 点击空白处取消. */
        public @Nullable Sector selectedSector;

        /** 悬停/选中时的高亮: 黄色, 填充 50%, 边框带脉动. */
        public Color highlightColor = Pal.accent;

        /** 扇区覆盖层相对地表图的校准偏移(UV 单位). 0.25 = 90°; 现在经度公式已修正, 默认 0. */
        public float sectorOffsetU, sectorOffsetV;
        /** 扇区覆盖层是否镜像(仅在需要再次校准排查时使用). */
        public boolean flipSectorU, flipSectorV;

        public Viewer(Planet planet, Texture color, Texture specular, @Nullable Texture emissive, @Nullable Texture glow){
            this.planet = planet;
            this.current = color;
            this.specular = specular;
            this.emissive = emissive;
            this.glow = glow;
            updateLight();

            //上次关掉时的视角/开关(按星球分别记)
            this.zoom = Mathf.clamp(Core.settings.getFloat(key("zoom"), 1f), minZoom, maxZoom);
            //平移量按"图像尺寸的比例"保存, 这样换分辨率/转屏也能还原到同一位置
            this.pendingPanX = Core.settings.getFloat(key("panxf"), 0f);
            this.pendingPanY = Core.settings.getFloat(key("panyf"), 0f);
            this.lit = Core.settings.getBool("mj-unwrap-lit", true);
            this.emissiveOn = Core.settings.getBool("mj-unwrap-emissive", true);
            this.showSectors = Core.settings.getBool("mj-unwrap-sectors", true);
            this.showSectorIds = Core.settings.getBool("mj-unwrap-ids", false);
            this.sectorIdScale = Core.settings.getFloat("mj-unwrap-idscale", 1f);

            int selectedId = Core.settings.getInt(key("selected"), -1);

            if(selectedId >= 0 && selectedId < planet.sectors.size){
                this.selectedSector = planet.sectors.get(selectedId);
            }
        }

        /** 这颗星球的视角状态键名. */
        private String key(String name){
            return "mj-unwrap-" + name + "-" + PlanetCache.safe(planet == null ? "null" : planet.name);
        }

        /** 关闭对话框时保存: 视角按星球记, 开关全局记. */
        public void saveState(){
            if(Core.settings == null || planet == null) return;

            Core.settings.put(key("zoom"), zoom);
            Core.settings.put(key("panxf"), panX / Math.max(1f, imageWidth));
            Core.settings.put(key("panyf"), panY / Math.max(1f, imageHeight));
            Core.settings.put(key("selected"), selectedSector == null ? -1 : selectedSector.id);

            Core.settings.put("mj-unwrap-lit", lit);
            Core.settings.put("mj-unwrap-emissive", emissiveOn);
            Core.settings.put("mj-unwrap-sectors", showSectors);
            Core.settings.put("mj-unwrap-ids", showSectorIds);
            Core.settings.put("mj-unwrap-idscale", sectorIdScale);
        }

        private static void ensureGl(){
            if(mesh != null) return;

            mesh = new Mesh(true, 4, 6, VertexAttribute.position3);
            mesh.setVertices(new float[]{
                0f, 0f, 0f,
                1f, 0f, 0f,
                1f, 1f, 0f,
                0f, 1f, 0f
            });
            mesh.setIndices(new short[]{0, 1, 2, 0, 2, 3});

            shader = new Shader(VERT, FRAG);
        }

        /** 和 {@code HexMesh.preRender} 一样: 太阳方向 = (太阳位置 - 星球位置) 绕 Y 轴自转. */
        private void updateLight(){
            Tmp.v31.set(planet.solarSystem.position).sub(planet.position).rotate(Vec3.Y, planet.getRotation()).nor();
            light.set(Tmp.v31);

            ambient.set(planet.solarSystem.lightColor);
        }

        @Override
        public void act(float delta){
            super.act(delta);
            //宇宙时间在暂停时不动, 所以这里每帧算一次既"进入时更新", 又能在不暂停时实时转
            updateLight();

            //延迟打开区块信息界面: 双击窗口内的第二次点击会把这次打开取消掉,
            //这样单击看信息、双击进发射/进入两件事就不会互相吞输入.
            if(pendingInfoSector != null && System.currentTimeMillis() - pendingInfoMillis >= infoDelayMillis){
                Sector target = pendingInfoSector;
                pendingInfoSector = null;
                SectorInfoDialog.show(target);
            }
        }

        /** 单击后要延迟打开的区块信息. */
        private @Nullable Sector pendingInfoSector;
        private long pendingInfoMillis;
        /** 延迟时长: 要比双击判定窗口(400ms)长, 才不会吞掉双击. */
        public static long infoDelayMillis = 450L;

        /** 拖动/缩放用的指针状态(元素局部坐标). */
        private final ObjectMap<Integer, arc.math.geom.Vec2> dragPointers = new ObjectMap<>();
        private float pressX, pressY;
        private boolean dragging;
        /** 这次手势里出现过双指捏合: 抬手时不能当成点击, 否则缩放会误选/误发射扇区. */
        private boolean gestureUsed;
        private float pinchDistance = -1f;

        {
            addListener(new InputListener(){
                @Override
                public boolean scrolled(InputEvent event, float x, float y, float scrollX, float scrollY){
                    //滚轮: 以光标位置为锚点缩放
                    Tmp.v1.set(x, y);
                    localToStageCoordinates(Tmp.v1);
                    return zoomByScroll(Tmp.v1.x, Tmp.v1.y, scrollX, scrollY);
                }

                @Override
                public boolean touchDown(InputEvent event, float x, float y, int pointer, arc.input.KeyCode button){
                    //新手势(第一根手指按下)时清掉上一轮的"用过双指"标记
                    if(dragPointers.isEmpty()) gestureUsed = false;

                    dragPointers.put(pointer, new arc.math.geom.Vec2(x, y));

                    if(dragPointers.size == 1){
                        pressX = x;
                        pressY = y;
                        dragging = false;
                    }

                    return true;
                }

                @Override
                public void touchDragged(InputEvent event, float x, float y, int pointer){
                    arc.math.geom.Vec2 prev = dragPointers.get(pointer);
                    if(prev == null) return;

                    if(dragPointers.size >= 2){
                        //双指缩放: 记下"这次是手势", 抬手时不再当成点击
                        gestureUsed = true;
                        updatePinchZoom();
                    }else{
                        //单指/鼠标拖动: 超过 6px 才算拖动, 否则当成点击
                        if(!dragging){
                            float tx = x - pressX, ty = y - pressY;
                            if(tx * tx + ty * ty < 36f) return;
                            dragging = true;
                        }

                        panX += x - prev.x;
                        panY += y - prev.y;
                    }

                    prev.set(x, y);
                }

                @Override
                public void touchUp(InputEvent event, float x, float y, int pointer, arc.input.KeyCode button){
                    //拖动或双指缩放过的这次手势, 抬手不算点击
                    boolean wasDragging = dragging || gestureUsed;

                    dragPointers.remove(pointer);

                    if(dragPointers.size < 2){
                        pinchDistance = -1f;
                    }

                    if(dragPointers.isEmpty()){
                        dragging = false;
                        gestureUsed = false;

                        //没拖动过 => 视为点击, 选中当前悬停的扇区(空白处则取消选中)
                        if(!wasDragging && hoveredSector != null){
                            selectedSector = hoveredSector;
                            handleClick(hoveredSector);
                        }
                    }
                }
            });
        }

        /** 滚轮缩放(舞台坐标锚点). scrollY 为 0 时退回 scrollX, 兼容不同平台的滚轮轴. */
        public boolean zoomByScroll(float stageX, float stageY, float scrollX, float scrollY){
            float amount = Math.abs(scrollY) > 0.001f ? scrollY : scrollX;

            if(Math.abs(amount) < 0.001f) return false;

            zoomAt(stageX, stageY, 1f - amount * 0.08f);
            return true;
        }

        /** 双击进入区块用的状态(同一个扇区在 20 帧内点两次算双击). */
        private @Nullable Sector lastClickedSector;
        private long lastClickMillis = -99999L;

        // ---------------- 战役/游戏内的发射预览 ----------------

        /** 发射预览的目的地. */
        private @Nullable Sector previewTarget;
        /** 发射预览的起点(最近的可发射区块, 或游戏内时的当前扇区). */
        private @Nullable Sector previewFrom;
        /** true = 从当前扇区出发, 用发射台那种抛物线; false = 最近区块, 用尾迹线. */
        private boolean previewPadStyle;
        private long previewStart;

        private void clearLaunchPreview(){
            previewTarget = null;
            previewFrom = null;
            previewPadStyle = false;
        }

        /**
         * 准备"单击可发射区块"的预览.
         *
         * <p>规则:</p>
         * <ul>
         *     <li>游戏内 + 目标是战役区块 → 起点取玩家当前扇区, 画发射台式的抛物线;</li>
         *     <li>其它情况 → 起点取最近的可发射区块, 画黄色的尾迹线.</li>
         * </ul>
         */
        private void prepareLaunchPreview(Sector to){
            if(to == null || to.tile == null) return;

            Sector current = Vars.state != null && Vars.state.isGame() ? Vars.state.getSector() : null;
            boolean campaign = isCampaignSector(to);

            Sector from;
            boolean padStyle;

            //原版有两种情况会"从当前所在扇区直接发射":
            //  1) 目标是战役区块(有专属地图);
            //  2) 目标就贴着当前扇区(邻居).
            //这两种都用发射台式的抛物线, 起点就是当前扇区.
            boolean adjacent = current != null && current.planet == planet && current != to
                && to.near().contains(current);

            if(current != null && (campaign || adjacent) && current.planet == planet && current != to){
                from = current;
                padStyle = true;
            }else{
                from = findLauncher(to);
                padStyle = false;
            }

            if(from == null || from == to){
                clearLaunchPreview();
                return;
            }

            //只有紧贴发射源的区块才是合法目标(和原版"只能打到相邻区块"一致).
            //例外: 战役专属区块(preset, 有独立地图的关卡)按原版规则可以从任意发射源去,
            //      它们本来就不和玩家的区块相邻.
            if(adjacencyRequired && to.preset == null && !from.near().contains(to)){
                clearLaunchPreview();
                return;
            }

            if(previewTarget != to || previewFrom != from){
                previewStart = System.currentTimeMillis();
            }

            previewTarget = to;
            previewFrom = from;
            previewPadStyle = padStyle;
        }

        /**
         * 找最近的可发射起点.
         *
         * <p>优先走原版的 {@code PlanetDialog.findLauncher}(和双击真正会用的起点一致),
         * 反射失败时退化成"距离最近且有基地的扇区".</p>
         */
        private @Nullable Sector findLauncher(Sector to){
            PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;

            if(dialog != null){
                try{
                    if(findLauncherMethod == null && !findLauncherChecked){
                        findLauncherChecked = true;
                        var method = PlanetDialog.class.getDeclaredMethod("findLauncher", Sector.class);
                        method.setAccessible(true);
                        findLauncherMethod = method;
                    }

                    if(findLauncherMethod != null){
                        Object result = findLauncherMethod.invoke(dialog, to);
                        if(result instanceof Sector s) return s;
                    }
                }catch(Throwable t){
                    Log.warn("[unwrap] 反射调用 findLauncher 失败, 退化为最近扇区.");
                }
            }

            Sector best = null;
            float bestDist = Float.MAX_VALUE;

            for(Sector s : planet.sectors){
                if(s == null || s == to || !ownsSector(s) || s.tile == null) continue;

                float d = Tmp.v31.set(s.tile.v).dst(to.tile.v);
                if(d < bestDist){
                    bestDist = d;
                    best = s;
                }
            }

            return best;
        }

        private static @Nullable java.lang.reflect.Method findLauncherMethod;
        private static boolean findLauncherChecked;

        /** 双击可发射但未占领的区块: 拉起原版的发射流程(起点由原版自己算, 和预览一致). */
        private void startLaunchTo(Sector sector){
            PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;
            if(dialog == null) return;

            dialog.selected = sector;
            updateSelected(dialog);

            if(openDialog != null) openDialog.hide();
            if(PlanetLab.preview != null && PlanetLab.preview.isShown()) PlanetLab.preview.hide();

            playSelected(dialog);
        }

        private void handleClick(Sector sector){
            //单击可作为目标的区块时记为唯一目标, 动画重新起头.
            //判定统一走 canSelect: 发射台要求已占领, 加速器则相反(有玩家核心的区块不能去),
            //这样弧线和双击真正能提交的目标永远一致.
            //受攻击不等于可选: 判定完全交给 canSelect(发射台要求已占领, 加速器排除有核心的区块)
            boolean validTarget = canSelect(sector);

            if(validTarget){
                if(launchTarget != sector){
                    launchTarget = sector;
                    launchArcStart = System.currentTimeMillis();
                }

                //有正在进行的发射请求时, 目标写进那个唯一字段(本地/跨天体都是同一个),
                //写入即覆盖, 所以永远只有一个目标.
                if(LabLaunchHook.isPending()){
                    LabLaunchHook.setTarget(sector);
                }
            }

            //普通浏览时点"可发射但未占领"的区块: 记下发射预览(起点 + 目的地)
            if(!LabLaunchHook.isPending() && validTarget && !ownsSector(sector)){
                prepareLaunchPreview(sector);
            }else if(!LabLaunchHook.isPending()){
                clearLaunchPreview();
            }

            //普通浏览: 单击弹出区块信息界面(战役选择和游戏内行星地图共用同一套行为).
            //发射台/加速器流程下单击仍然是"选目标", 不能弹窗.
            //这里只记下"待打开", 由 act() 延迟 infoDelayMillis 再真正打开:
            //双击的第二次点击会在下面的双击分支里把它取消, 于是双击仍然可用.
            if(!LabLaunchHook.isPending()){
                pendingInfoSector = sector;
                pendingInfoMillis = System.currentTimeMillis();
            }

            //注意用 System.currentTimeMillis() 而不是 Time.time: 星球界面里游戏是暂停的, Time.time(帧数)根本不推进
            long now = System.currentTimeMillis();
            long delta = now - lastClickMillis;
            boolean doubleClick = sector == lastClickedSector && delta >= 0 && delta <= 400L;

            Log.info("[unwrap] 点击扇区 @ (双击=@, 间隔 @ ms).", sector.id, doubleClick, delta);

            lastClickedSector = sector;
            lastClickMillis = now;

            if(!doubleClick) return;

            //双击: 取消刚才那次单击排下的信息界面, 走双击本来的行为
            pendingInfoSector = null;

            lastClickedSector = null;
            tryEnterSector(sector);
        }

        /**
         * 双击已占领 / 被进攻的区块直接进入.
         *
         * <p>三种情况不处理(留给以后): 发射台目标配置、行星际加速器目标选择——原版在这两个界面下
         * 双击有别的含义; 以及"目标就是当前所在区块", 那在游戏内打开行星地图时会触发重载.</p>
         */
        public void tryEnterSector(Sector sector){
            if(sector == null || sector.planet == null || sector.planet.generator == null) return;

            //发射台/加速器界面替换时: 双击已占领区块 = 原版那个"确认目标"
            if(LabLaunchHook.isPending()){
                Log.info("[unwrap] 双击扇区 @ -> 提交发射目标: @", sector.id,
                    LabLaunchHook.apply(sector) ? "成功" : "失败(需要已占领区块)");

                if(!LabLaunchHook.isPending()){
                    if(openDialog != null) openDialog.hide();
                    if(PlanetLab.preview != null && PlanetLab.preview.isShown()) PlanetLab.preview.hide();
                }

                return;
            }

            PlanetDialog planetDialog = Vars.ui == null ? null : Vars.ui.planet;
            if(planetDialog == null) return;

            Log.info("[unwrap] 双击扇区 @ (mode=@, hasBase=@, attacked=@).",
                sector.id, planetDialog.mode, sector.hasBase(), sector.isAttacked());

            //发射目标配置: 发射台用的是 select 模式(见 LaunchPad), 原版星球界面的"发射"用 planetLaunch.
            //两者双击都当成"选中这个目标"(相当于在原版界面里点它一下).
            if(planetDialog.mode == PlanetDialog.Mode.select
                || planetDialog.mode == PlanetDialog.Mode.planetLaunch){
                configureLaunchTarget(planetDialog, sector);
                return;
            }

            //普通浏览时双击"可发射但未占领"的区块: 拉起发射界面(起点和预览线一致)
            if(previewTarget == sector && previewFrom != null){
                Log.info("[unwrap] 双击可发射区块 @ -> 从 @ 打开发射界面.", sector.id, previewFrom.id);

                if(useCustomLaunchDialog){
                    //这里不关展开图/实验室: 发射界面的"返回"应该回到展开图那一层,
                    //发射界面只是叠在上面, 关掉后自然露出下面的展开图.
                    LaunchDialog.show(previewFrom, sector);
                }else{
                    startLaunchTo(sector);
                }

                return;
            }

            //只对已占领 / 被进攻的区块生效
            if(!(ownsSector(sector) || sector.isAttacked())) return;

            //目标就是当前所在区块: 不做事, 免得在游戏内打开行星地图时被当成重载
            if(Vars.state.isGame() && Vars.state.getSector() == sector) return;

            //未解锁的战役区块不许进(和原版 playSelected 的判定一致)
            if(sector.preset != null && sector.preset.requireUnlock && sector.preset.locked()
                && sector.preset.techNode != null && !sector.hasBase()) return;

            //先把我们自己的界面都关掉: 展开图, 以及它下面那层星球实验室
            if(openDialog != null) openDialog.hide();

            if(PlanetLab.preview != null && PlanetLab.preview.isShown()){
                PlanetLab.preview.hide();
            }

            planetDialog.selected = sector;
            playSelected(planetDialog);
        }

        /**
         * 发射台目标配置: 把目标区块设成原版 {@code selected}, 并刷新它自己的面板.
         *
         * <p>在原版星球界面里, 发射台模式点一下区块就是这个效果; 我们这里把"双击"映射成它.</p>
         */
        private void configureLaunchTarget(PlanetDialog dialog, Sector sector){
            boolean apply;

            if(dialog.mode == PlanetDialog.Mode.select){
                //发射台(LaunchPad)用的是 select 模式, 原版判定是"目标必须已占领"
                apply = ownsSector(sector);
            }else{
                //原版星球界面的"发射"(planetLaunch): 允许跨区, 用 allowAcceleratorLanding
                boolean accelerator = sector.planet.generator != null && sector.planet.generator.allowAcceleratorLanding(sector);
                apply = accelerator || canSelect(sector);
            }

            Log.info("[unwrap] 设置发射目标 @ (mode=@) -> @", sector.id, dialog.mode, apply ? "接受" : "拒绝");

            if(!apply) return;

            dialog.selected = sector;
            updateSelected(dialog);

            //抛物线只跟"已占领 / 被进攻"的区块走
            if(ownsSector(sector) || sector.isAttacked()){
                if(launchTarget != sector){
                    launchTarget = sector;
                    launchArcStart = System.currentTimeMillis();
                }
            }

            if(dialog.mode == PlanetDialog.Mode.select){
                //发射台: 原版的"确认"就是 playSelected() —— 它会调用 listener.get(sector) 把目标真正写回去,
                //然后关闭原版对话框. 只设 selected 是不够的, 那只是界面高亮.
                if(openDialog != null) openDialog.hide();
                if(PlanetLab.preview != null && PlanetLab.preview.isShown()) PlanetLab.preview.hide();

                playSelected(dialog);
            }
        }

        /** 反射调用 {@code PlanetDialog.updateSelected()} (包私有). */
        private static @Nullable java.lang.reflect.Method updateSelectedMethod;
        private static boolean updateSelectedChecked;

        private static void updateSelected(PlanetDialog dialog){
            if(!updateSelectedChecked){
                updateSelectedChecked = true;

                try{
                    var method = PlanetDialog.class.getDeclaredMethod("updateSelected");
                    method.setAccessible(true);
                    updateSelectedMethod = method;
                }catch(Throwable t){
                    Log.warn("[unwrap] 反射获取 PlanetDialog.updateSelected 失败, 发射目标面板可能不刷新.");
                }
            }

            if(updateSelectedMethod == null) return;

            try{
                updateSelectedMethod.invoke(dialog);
            }catch(Throwable t){
                Log.err("[unwrap] 调用 updateSelected 失败: @", t.getMessage());
            }
        }

        /** 当前发射目标(用于抛物线动画); null 表示没有. */
        private @Nullable Sector launchTarget;
        private long launchArcStart = System.currentTimeMillis();

        /** 反射调用 {@code PlanetDialog.playSelected()} (包私有): 保存当前存档 + 走原版发射流程. */
        private static @Nullable java.lang.reflect.Method playMethod;
        private static boolean playMethodChecked;

        private static void playSelected(PlanetDialog dialog){
            if(!playMethodChecked){
                playMethodChecked = true;

                try{
                    var method = PlanetDialog.class.getDeclaredMethod("playSelected");
                    method.setAccessible(true);
                    playMethod = method;
                }catch(Throwable t){
                    Log.warn("[unwrap] 反射获取 PlanetDialog.playSelected 失败, 双击进入区块不可用.");
                }
            }

            if(playMethod == null) return;

            try{
                playMethod.invoke(dialog);
            }catch(Throwable t){
                Log.err("[unwrap] 调用 playSelected 失败: @", t.getMessage());
            }
        }

        /** 双指捏合: 用两指距离的变化量缩放, 锚点是两指中点. */
        private void updatePinchZoom(){
            if(dragPointers.size < 2) return;

            var it = dragPointers.values().iterator();
            arc.math.geom.Vec2 a = it.next(), b = it.next();

            float dist = a.dst(b);
            if(pinchDistance > 0f && dist > 1f){
                Tmp.v1.set((a.x + b.x) * 0.5f, (a.y + b.y) * 0.5f);
                localToStageCoordinates(Tmp.v1);
                zoomAt(Tmp.v1.x, Tmp.v1.y, dist / pinchDistance);
            }

            pinchDistance = dist;
        }

        @Override
        public void draw(){
            ensureGl();

            //统一到舞台坐标: 着色器四边形和扇区覆盖层都用这同一套原点+尺寸,
            //否则"父子局部坐标"和"屏幕像素"混用会让两层错位.
            Tmp.v1.set(0f, 0f);
            localToStageCoordinates(Tmp.v1);
            float stageX = Tmp.v1.x, stageY = Tmp.v1.y;
            float stageW = Core.scene.getWidth(), stageH = Core.scene.getHeight();

            //平移/缩放: 图像矩形可以超出元素矩形, 纵向夹在上下边缘之间, 横向不限
            frameStageX = stageX;
            frameStageY = stageY;
            updateImage(stageX, stageY);

            Draw.flush();
            Gl.disable(Gl.depthTest);
            Gl.enable(Gl.blend);

            shader.bind();
            shader.setUniformf("u_rect", stageX, stageY, width, height);
            shader.setUniformf("u_image", imageX, imageY, imageWidth, imageHeight);
            shader.setUniformf("u_screen", stageW, stageH);
            shader.setUniformf("u_light", light.x, light.y, light.z);
            shader.setUniformf("u_ambient", ambient.r, ambient.g, ambient.b);
            shader.setUniformf("u_night", lit ? nightBrightness : 1f);
            shader.setUniformf("u_sharp", sharpness);
            shader.setUniformi("u_tex", 0);
            shader.setUniformi("u_emis", 1);
            shader.setUniformi("u_glow", 2);
            //反光图是纯遮罩, 不叠发光
            boolean emissiveVisible = emissive != null && emissiveOn && lit;
            shader.setUniformf("u_emissive", emissiveVisible ? 1f : 0f);
            shader.setUniformf("u_bloom", emissiveVisible && glow != null ? glowStrength : 0f);
            shader.setUniformf("u_fade", glowNightFade);

            current.bind(0);
            //没有发光图的星球绑一张占位图(u_emissive = 0 时结果与它无关)
            (emissive == null ? current : emissive).bind(1);
            (glow == null ? current : glow).bind(2);

            mesh.render(shader, Gl.triangles);

            //把活动纹理单元切回 0, 否则后面 scene2d 的绘制可能还停在单元 1 上
            Gl.activeTexture(Gl.texture0);

            Draw.flush();

            //关键: 恢复批处理的默认着色器.
            //手动 shader.bind() 改的是全局 GL 程序, 而 SpriteBatch 只在 begin/setShader 时绑定着色器,
            //flush 不会重新绑定. 不恢复的话, 之后画的每一个控件(标题/按钮/返回)都会用这个星球着色器,
            //结果是它们全部消失, 扇区网格也会因为用错着色器而位置错乱.
            Draw.shader();

            if(showSectors){
                drawSectors(stageX, stageY, stageW, stageH);
            }
        }

        /** 当前图像矩形(舞台坐标). 平移/缩放后可能比元素矩形大, 横向可以完全跑到外面. */
        public float imageX, imageY, imageWidth, imageHeight;
        /** 上一次绘制时的元素矩形(供缩放锚点反解用). */
        private float frameStageX, frameStageY;

        /** 缩放倍数(1 = 刚好铺满元素矩形). */
        public float zoom = 1f;
        /** 平移量(舞台单位). 纵向会被夹在上下边缘之间. */
        public float panX, panY;
        /** 从设置里读出来的"图像尺寸比例"形式平移量, 第一帧换算成实际像素. */
        private float pendingPanX, pendingPanY;
        private boolean panRestored;

        public static final float minZoom = 1f, maxZoom = 8f;

        private void updateImage(float stageX, float stageY){
            zoom = Mathf.clamp(zoom, minZoom, maxZoom);

            imageWidth = width * zoom;
            imageHeight = height * zoom;

            //第一次拿到真实尺寸后, 把保存的比例换算成平移量
            if(!panRestored){
                panRestored = true;
                panX = pendingPanX * imageWidth;
                panY = pendingPanY * imageHeight;
            }

            //纵向: 图像必须始终盖住元素矩形, 所以最多只能移动到"边缘对齐"
            float maxPanY = Math.max(0f, (imageHeight - height) * 0.5f);
            panY = Mathf.clamp(panY, -maxPanY, maxPanY);

            //横向不限(纹理是循环的)
            imageX = stageX + (width - imageWidth) * 0.5f + panX;
            imageY = stageY + (height - imageHeight) * 0.5f + panY;
        }

        /** 屏幕(舞台)坐标 -> 图像 UV. u 不取模(调用方自行 fract), v 夹在 0..1. */
        private float toU(float x){
            return (x - imageX) / Math.max(1f, imageWidth);
        }

        private float toV(float y){
            return 1f - (y - imageY) / Math.max(1f, imageHeight);
        }

        /** 以某个舞台坐标为锚点缩放. */
        public void zoomAt(float anchorX, float anchorY, float factor){
            float oldU = toU(anchorX), oldV = toV(anchorY);
            float oldZoom = zoom;

            zoom = Mathf.clamp(zoom * factor, minZoom, maxZoom);
            if(zoom == oldZoom) return;

            //保持锚点下的 UV 不变: 反解出新的 pan(用上一次绘制记下的元素矩形)
            float newW = width * zoom, newH = height * zoom;

            panX = anchorX - (frameStageX + (width - newW) * 0.5f) - oldU * newW;
            panY = anchorY - (frameStageY + (height - newH) * 0.5f) - (1f - oldV) * newH;
        }

        /** 每帧重算的扇区多边形: 对象和临时数组都复用, 避免给每个扇区每帧 new 一堆对象. */
        private final Seq<Poly> polys = new Seq<>();
        private final Seq<Poly> polyPool = new Seq<>();
        private final Seq<SectorLabel> labels = new Seq<>();
        private final Seq<SectorLabel> labelPool = new Seq<>();
        private final float[] px = new float[8], py = new float[8];

        /**
         * 把每个扇区的六边形画到展开图上.
         *
         * <p>扇区的几何在球面上({@code Ptile.corners} 是角点的方向), 所以这里逐个角点投影:
         * 方向 -> 经纬度 -> UV. 极区的拉伸会自动正确.</p>
         *
         * <p><b>关键</b>: 覆盖层不能假设"舞台坐标 = 屏幕像素". 这里把 UV 直接换算成 NDC
         * (和上面顶点着色器里 {@code pix / u_screen * 2 - 1} 完全同一个公式), 再用
         * {@code Draw.proj(-1, -1, 2, 2)} 把 [-1,1] 铺满屏幕来绘制——于是两层必然对齐,
         * 与 UI 缩放、对话框位置都无关.</p>
         *
         * <p>经度要围绕瓦片中心展开: 跨越 ±180° 接缝的瓦片, 角点经度会从 +179 跳到 -179,
         * 不处理的话会被画成一条横贯整张图的色带. 处理完如果仍然越界, 就左右各复制一份.</p>
         */
        private void drawSectors(float stageX, float stageY, float stageW, float stageH){
            if(planet.sectors.size == 0) return;

            Draw.flush();

            //裁到图片矩形: 接缝处理会左右各画一份副本, 不裁剪的话会画到图外面去.
            //舞台单位换算成帧缓冲像素(两者在本作里通常相同, 但保留换算以防缩放).
            float k = Core.graphics.getWidth() / Math.max(1f, stageW);
            Gl.enable(Gl.scissorTest);
            Gl.scissor((int)(stageX * k), (int)(stageY * k), (int)(width * k), (int)(height * k));

            polys.clear();
            labels.clear();
            int poolIndex = 0, labelIndex = 0;

            //战役区块的脉动色一帧只算一次, 保证同一帧里所有战役区块颜色一致
            Color presetFrame = presetPulse();

            for(Sector sector : planet.sectors){
                if(sector == null || sector.tile == null || sector.tile.corners == null) continue;

                Corner[] corners = sector.tile.corners;
                int n = Math.min(corners.length, px.length);

                if(n < 3) continue;

                //经度用 atan2(x, z): 它等于 90° - atan2(z, x), 正好是实测出来的
                //"水平镜像 + u 偏移 0.25" 的等效写法. 直接写成公式比留一个镜像补丁清楚.
                float centerLon = Mathf.atan2(sector.tile.v.x, sector.tile.v.z);
                float minU = Float.MAX_VALUE, maxU = -Float.MAX_VALUE;

                for(int i = 0; i < n; i++){
                    Vec3 c = corners[i].v;

                    float lon = Mathf.atan2(c.x, c.z);
                    while(lon - centerLon > Mathf.pi) lon -= Mathf.pi * 2f;
                    while(lon - centerLon < -Mathf.pi) lon += Mathf.pi * 2f;

                    float lat = (float)Math.asin(Mathf.clamp(c.y, -1f, 1f));
                    float u = (lon / Mathf.pi + 1f) * 0.5f;
                    float v = 0.5f - lat / Mathf.pi;

                    //先镜像(如果需要)再平移
                    if(flipSectorU) u = 1f - u;
                    if(flipSectorV) v = 1f - v;

                    //校准偏移后再贴到 UV
                    u += sectorOffsetU;
                    v += sectorOffsetV;

                    //舞台坐标: 用"图像矩形"(含平移/缩放), 所以所有图层会一起动
                    px[i] = imageX + u * imageWidth;
                    py[i] = imageY + (1f - v) * imageHeight;

                    minU = Math.min(minU, u);
                    maxU = Math.max(maxU, u);
                }

                Color color;
                float alpha;
                //绘制梯度: 数字越大画得越晚(盖在越上面). 战役区块要高于敌方基地.
                //0 = 不可选扇区的黑色填充(最底层), 1..4 = 中立/敌方/战役/占领.
                int pass;
                //不可选(原版 canSelect 为假)的扇区: 不画边框, 只铺一层 25% 黑色.
                //加速器模式下任何区块都能当目标, 所以这种"不可选"的压暗也一并关掉.
                boolean locked = !LabLaunchHook.isAccelerator() && !canSelect(sector);

                SectorPreset preset = sector.preset;
                //战役区块: 有预设引用且没有 requireUnlock:false
                //(文件名收紧默认关闭: requireCampaignMapFile = true 才额外要求 SectorPreset.fileName 非空)
                boolean campaign = preset != null && preset.requireUnlock
                    && (!requireCampaignMapFile || hasMapFile(preset));

                if(locked){
                    color = Color.black;
                    alpha = 0f;
                    pass = 0;
                }else if(ownsSector(sector) || sector.isAttacked()){
                    //优先级 1: 已占领 / 被进攻
                    color = sector.isAttacked() ? (flashAttacked ? Pal.remove : attackedColor) : Pal.accent;
                    alpha = 1f;
                    pass = 4;
                }else if(campaign){
                    //优先级 2: 战役区块. 科技树没解锁的用灰色静态, 解锁了的灰->白脉动
                    color = preset.locked() ? Color.gray : presetFrame;
                    alpha = 1f;
                    pass = 3;
                }else if(sector.hasEnemyBase()){
                    //优先级 3: 敌方基地
                    color = Pal.remove;
                    alpha = 1f;
                    pass = 2;
                }else{
                    //中立网格: 平时压到 30% 透明度, 只有开编号时才用完整透明度(方便对着编号看边界)
                    color = Color.lightGray;
                    alpha = 0.12f * (showSectorIds ? 1f : 0.3f);
                    pass = 1;
                }

                //编号/图标都用"质心 + 内切半径", 在复用 Poly 时算好
                Poly poly;
                if(poolIndex < polyPool.size){
                    poly = polyPool.get(poolIndex);
                }else{
                    poly = new Poly();
                    polyPool.add(poly);
                }
                poolIndex++;
                poly.set(sector, px, py, n, imageWidth, color, alpha, pass, locked);
                polys.add(poly);

                if(showSectorIds){
                    SectorLabel label;
                    if(labelIndex < labelPool.size){
                        label = labelPool.get(labelIndex);
                    }else{
                        label = new SectorLabel();
                        labelPool.add(label);
                    }
                    labelIndex++;
                    label.set(poly);
                    labels.add(label);
                }
            }

            //按梯度绘制: 不可选(黑底) -> 中立 -> 敌方基地 -> 战役 -> 占领/被进攻, 后画的盖在上面
            for(int pass = 0; pass < 5; pass++){
                for(Poly poly : polys){
                    if(poly.pass != pass) continue;

                    //横向循环: 需要几份取决于平移了多远, 不能固定 -1..1
                    int from = poly.firstShift(stageX), to = poly.lastShift(stageX + width);

                    for(int shift = from; shift <= to; shift++){
                        if(poly.locked){
                            //不可选: 没有边框, 只铺一层 25% 黑色
                            drawLockedFill(poly, shift * imageWidth);
                        }else{
                            drawPoly(poly.px, poly.py, poly.n, shift * imageWidth, poly.color, poly.alpha);
                        }
                    }
                }
            }

            //被临近区块保护的扇区: 内部画一个缩小的多边形, 只保留朝向保护者的那几条边
            drawShieldMarks(polys);

            //交互: 鼠标位置换算成舞台坐标后做点在多边形内的判定(我们的多边形本来就是舞台坐标)
            updateHover(stageX, stageY, polys);

            //高亮: 悬停的在下面, 选中的在上面
            for(Poly poly : polys){
                if(poly.sector == hoveredSector) drawHighlight(poly, 1f);
            }

            for(Poly poly : polys){
                if(poly.sector == selectedSector) drawHighlight(poly, 1f);
            }

            //发射源区块也用同样的高亮色填上, 让"从哪发射"一目了然
            Sector source = launchSourceSector();

            if(source != null){
                for(Poly poly : polys){
                    if(poly.sector == source){
                        drawHighlight(poly, 1f);
                        break;
                    }
                }
            }

            //区块图标(画在编号下面: 文字最后画, 免得被图标盖住)
            for(Poly poly : polys){
                drawIcon(poly);
            }

            //图层从下到上: 敌方尾迹 -> 发射台抛物线 -> 物流弧 -> 编号/图标文字.
            //尾迹压在下面, 否则会把发射台和物流线盖住.

            //敌方基地袭向玩家区块的红色尾迹(最底层)
            drawEnemyTrails();

            //发射台目标抛物线
            drawLaunchArcs();

            //选中扇区的发射台物流(输入/输出, 最上层)
            drawLogisticsArcs();

            //编号在最后画: 文字要用自己的着色器, 混在 Lines/Fill 中间会打乱绘制状态.
            //高亮的那一个一定放到最后画, 否则会被后面扇区的编号压住.
            SectorLabel hoveredLabel = null, selectedLabel = null;

            for(SectorLabel label : labels){
                if(label.sector == selectedSector){
                    selectedLabel = label;
                }else if(label.sector == hoveredSector){
                    hoveredLabel = label;
                }else{
                    label.draw(false);
                }
            }

            if(hoveredLabel != null) hoveredLabel.draw(true);
            if(selectedLabel != null) selectedLabel.draw(true);

            //悬停/选中的名字标签(像原版那样用黄括号包起来).
            //开了"区块编号"就不画, 否则两种文字会叠在一起.
            if(!showSectorIds){
                Sector focus = selectedSector != null ? selectedSector : hoveredSector;

                if(focus != null){
                    for(Poly poly : polys){
                        if(poly.sector == focus){
                            drawFocusTitle(poly);
                            break;
                        }
                    }
                }
            }

            Draw.flush();
            Gl.disable(Gl.scissorTest);
        }

        /**
         * 悬停/选中扇区的名字: 有战役名就显示战役名, 否则显示编号, 外面套黄括号.
         *
         * <p>和编号一样放在扇区上方、按内切半径自适应字号.</p>
         */
        private void drawFocusTitle(Poly poly){
            Sector sector = poly.sector;

            //直接用原版的取名的规则(Sector.name()):
            //玩家自定义名(info.name) > 战役名(未自定义且 preset 可见/要求解锁) > 单扇区星球名 > 编号
            String text = "[" + sector.name() + "]";

            float scale = Mathf.clamp(poly.innerRadius / 20f, 0.4f, 1.1f) * sectorIdScale;

            //横向循环: 画在离视口中心最近的那一份上
            float center = frameStageX + width * 0.5f;
            int shift = Math.round((center - poly.cx) / poly.imageWidth);
            float x = poly.cx + shift * poly.imageWidth;

            Fonts.outline.getData().setScale(scale);
            Fonts.outline.setColor(Tmp.c1.set(highlightColor).a(1f));
            Fonts.outline.draw(text, x, poly.cy + poly.innerRadius + 7f * scale, Align.center);
            Fonts.outline.getData().setScale(1f);
            Fonts.outline.setColor(Color.white);
        }

        /** 一个扇区的多边形(舞台坐标). */
        private class Poly{
            Sector sector;
            float[] px = new float[8], py = new float[8];
            int n;
            /** 一份图像宽度(横向循环的步长). */
            float imageWidth;
            /** 绘制用的颜色/透明度, 以及绘制梯度(越大越晚画, 盖得越上面). */
            Color color;
            float alpha;
            int pass;
            /** 不可选(原版 canSelect 为假): 只画 25% 黑底, 没有边框, 也不响应悬停. */
            boolean locked;
            /** 包围盒(未平移的那一份), 用来剔除跑到元素外面的副本. */
            float minX, maxX;
            /** 质心与内切半径(编号和图标都用它做自适应). */
            float cx, cy, innerRadius;

            /** 池化用: 每帧通过 {@link #set} 复用同一个对象, 避免每帧给每个扇区 new 一份. */
            Poly(){}

            Poly set(Sector sector, float[] srcX, float[] srcY, int n, float imageWidth, Color color, float alpha, int pass, boolean locked){
                this.sector = sector;
                this.n = n;
                this.imageWidth = imageWidth;
                this.color = color;
                this.alpha = alpha;
                this.pass = pass;
                this.locked = locked;

                if(px.length < n){
                    px = new float[n];
                    py = new float[n];
                }
                System.arraycopy(srcX, 0, px, 0, n);
                System.arraycopy(srcY, 0, py, 0, n);

                float lo = Float.MAX_VALUE, hi = -Float.MAX_VALUE;
                float mx = 0f, my = 0f;
                for(int i = 0; i < n; i++){
                    lo = Math.min(lo, px[i]);
                    hi = Math.max(hi, px[i]);
                    mx += px[i];
                    my += py[i];
                }
                this.minX = lo;
                this.maxX = hi;
                this.cx = mx / n;
                this.cy = my / n;

                //内切半径: 质心到各条边的最短距离
                float r = Float.MAX_VALUE;
                for(int i = 0; i < n; i++){
                    int j = (i + 1) % n;
                    r = Math.min(r, distance(cx, cy, px[i], py[i], px[j], py[j]));
                }
                this.innerRadius = r;

                return this;
            }

            /** 平移 shift 份之后, 这份副本和 [left, right] 有交集吗. */
            boolean visibleShift(int shift, float left, float right){
                float off = shift * imageWidth;
                return maxX + off >= left && minX + off <= right;
            }

            /** 覆盖 [left, right] 需要的第一份偏移. */
            int firstShift(float left){
                return (int)Math.floor((left - maxX) / imageWidth);
            }

            /** 覆盖 [left, right] 需要的最后一份偏移(带上限, 防止极端平移量下循环太多次). */
            int lastShift(float right){
                int first = (int)Math.floor((right - maxX - imageWidth) / imageWidth);
                int last = (int)Math.ceil((right - minX) / imageWidth);
                return Math.min(last, first + 9);
            }

            /** 点到多边形的判定; 横向循环, 按覆盖范围试. */
            boolean contains(float x, float y){
                for(int shift = firstShift(x); shift <= lastShift(x); shift++){
                    if(containsShifted(x - shift * imageWidth, y)) return true;
                }

                return false;
            }

            /** 射线法(奇偶规则). */
            private boolean containsShifted(float x, float y){
                boolean inside = false;

                for(int i = 0, j = n - 1; i < n; j = i++){
                    if((py[i] > y) != (py[j] > y)
                        && x < (px[j] - px[i]) * (y - py[i]) / (py[j] - py[i]) + px[i]){
                        inside = !inside;
                    }
                }

                return inside;
            }
        }

        /**
         * 原版的"这个扇区能不能点"判定({@code PlanetDialog.canSelect} 的行星视图分支).
         *
         * <p>三种情况可选: 已经拥有基地(或开局扇区)、要求解锁的战役区块在科技树里已解锁、
         * 其它情况看 {@code PlanetGenerator.allowLanding}——也就是"与已占领扇区相邻".
         * 被护盾保护的扇区直接排除.</p>
         */
        private boolean canSelect(Sector sector){
            Planet planet = this.planet;

            if(sector == null || planet == null || planet.generator == null) return false;
            if(sector.isShielded()) return false;

            //三种模式判定各不相同(和原版 PlanetDialog.canSelect 对齐):
            //  发射台(select)        : 只能选玩家已有核心的区块
            //  加速器(planetLaunch)  : 反过来, 不能选已有核心的区块, 并且允许跨区
            //  普通浏览(look)        : 已拥有 / 开局扇区 / 已解锁战役 / 相邻可降落
            boolean accelerator = LabLaunchHook.isAccelerator();
            boolean launchPad = LabLaunchHook.isPending() && !accelerator;

            if(launchPad){
                return ownsSector(sector);
            }

            if(accelerator && (ownsSector(sector)
                || (sector.preset != null && sector.preset.addStartingItems))) return false;

            if(!accelerator && (ownsSector(sector) || sector.id == planet.startSector)) return true;

            if(sector.preset != null && sector.preset.requireUnlock){
                TechNode node = sector.preset.techNode;

                return sector.preset.unlocked() || node == null || node.parent == null
                    || (node.parent.content.unlocked()
                        && (!(node.parent.content instanceof SectorPreset preset) || preset.sector.hasBase()));
            }

            return accelerator
                ? planet.generator.allowAcceleratorLanding(sector)
                : planet.generator.allowLanding(sector);
        }


    /** 每帧重算鼠标悬停在哪个扇区上. */
        private void updateHover(float stageX, float stageY, Seq<Poly> polys){
            hoveredSector = null;

            if(!showSectors) return;

            //Core.input 的鼠标坐标就是舞台坐标(Y 向上), 和多边形用的是同一套, 不需要翻转
            float mx = Core.input.mouseX(), my = Core.input.mouseY();

            if(mx < stageX || mx > stageX + width || my < stageY || my > stageY + height) return;

            for(Poly poly : polys){
                //不可选的扇区不响应悬停(原版点不进去)
                if(poly.locked) continue;

                if(poly.contains(mx, my)){
                    hoveredSector = poly.sector;
                    return;
                }
            }
        }

        /** 当前抛物线对应的发射源区块(没有则不画高亮). */
        private @Nullable Sector launchSourceSector(){
            //界面替换时原版对话框根本没有进入 select 模式, 所以以"暂存的选目标请求"为准
            if(LabLaunchHook.isPending()){
                //没有目标就没有弧线, 也就没有源高亮
                return LabLaunchHook.target() == null ? null : LabLaunchHook.from();
            }

            if(launchTarget == null) return null;

            PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;

            if(dialog == null) return null;
            if(dialog.mode != PlanetDialog.Mode.planetLaunch && dialog.mode != PlanetDialog.Mode.select) return null;

            return dialog.launchSector;
        }

        /**
         * 被临近区块保护的扇区(例如塞普罗 27 号).
         *
         * <p>原版是在保护者的边界上画一个梯形; 平面图上改成: 在<b>被保护扇区内部</b>画一个等比缩小
         * (线宽不缩)的多边形, 且只保留朝向保护者的那几条边——贴过去的那侧看得见, 背面看不见.</p>
         */
        private void drawShieldMarks(Seq<Poly> polys){
            for(Poly poly : polys){
                Sector sector = poly.sector;

                if(sector.shieldTarget == null || sector.shieldTarget.tile == null) continue;

                //保护者的中心(舞台坐标)
                float px = imageX + dirU(sector.shieldTarget.tile.v) * imageWidth;
                float py = imageY + (1f - dirV(sector.shieldTarget.tile.v)) * imageHeight;

                //横向循环: 取离自己最近的那一份
                px += Math.round((poly.cx - px) / imageWidth) * imageWidth;

                float tx = px - poly.cx, ty = py - poly.cy;
                float tl = (float)Math.sqrt(tx * tx + ty * ty);

                if(tl < 0.001f) continue;

                tx /= tl;
                ty /= tl;

                //等比缩小的内多边形
                float scale = 0.62f;
                int from = poly.firstShift(frameStageX), to = poly.lastShift(frameStageX + width);

                for(int shift = from; shift <= to; shift++){
                    float off = shift * imageWidth;

                    Lines.stroke(2f);
                    Draw.color(Team.crux.color, 0.85f);

                    for(int i = 0; i < poly.n; i++){
                        int j = (i + 1) % poly.n;

                        float ax = poly.cx + (poly.px[i] - poly.cx) * scale + off;
                        float ay = poly.cy + (poly.py[i] - poly.cy) * scale;
                        float bx = poly.cx + (poly.px[j] - poly.cx) * scale + off;
                        float by = poly.cy + (poly.py[j] - poly.cy) * scale;

                        //这条边的中点相对质心的方向, 朝向保护者才画
                        float mx = (ax + bx) * 0.5f - (poly.cx + off), my = (ay + by) * 0.5f - poly.cy;
                        float ml = (float)Math.sqrt(mx * mx + my * my);

                        if(ml < 0.001f) continue;
                        if((mx / ml) * tx + (my / ml) * ty <= 0f) continue;

                        Lines.line(ax, ay, bx, by);
                    }
                }
            }

            Draw.color();
        }

        /**
         * 悬停/选中的高亮: 黄色, 填充 50%, 边框带脉动.
         *
         * <p>脉动就是之前保留的那套 {@code absin} 写法, 只是从"整个网格"改成只作用在这一个扇区上,
         * 所以看起来是"这一块在呼吸", 而不会让整张地图闪.</p>
         */
        private void drawHighlight(Poly poly, float strength){
            //0.35 ~ 0.85 之间呼吸
            float pulse = 0.35f + Mathf.absin(Time.time, 5f, 0.5f);

            //横向循环: 需要几份取决于平移了多远
            for(int shift = poly.firstShift(frameStageX); shift <= poly.lastShift(frameStageX + width); shift++){
                float off = shift * poly.imageWidth;

                //内部填充 50%(比普通扇区的填充亮得多)
                Draw.color(highlightColor, 0.5f * strength);

                for(int i = 1; i < poly.n - 1; i++){
                    Fill.tri(poly.px[0] + off, poly.py[0],
                        poly.px[i] + off, poly.py[i],
                        poly.px[i + 1] + off, poly.py[i + 1]);
                }

                //边框脉动
                for(int layer = 0; layer < 2; layer++){
                    Lines.stroke(3.5f - layer * 1.5f);
                    Draw.color(highlightColor, Math.min(1f, pulse * strength * (0.55f + layer * 0.45f)));

                    for(int i = 0; i < poly.n; i++){
                        int j = (i + 1) % poly.n;
                        Lines.line(poly.px[i] + off, poly.py[i], poly.px[j] + off, poly.py[j]);
                    }
                }
            }

            Draw.color();
        }

        /**
         * 按原版的优先级挑图标: 被进攻 > 玩家自定义 > 未解锁锁头 > 战役图标.
         *
         * <p>规则直接对应 {@code PlanetDialog.renderProjections} 里那串三目运算:
         * 有更高优先级的图标就把它顶下去, 被顶掉的不显示.</p>
         */
        private @Nullable arc.graphics.g2d.TextureRegion iconFor(Sector sector){
            //1. 被进攻: 三角警告
            if(sector.isAttacked()) return Fonts.getLargeIcon("warning");

            //2. 玩家自定义: 内容图标 或 内置图标名
            SectorInfo info = sector.info;

            if(info != null){
                if(info.contentIcon != null) return info.contentIcon.uiIcon;
                if(info.icon != null) return Fonts.getLargeIcon(info.icon);
            }

            //3/4. 战役区块: 未解锁显示锁头, 已解锁显示预设图标
            SectorPreset preset = sector.preset;

            if(preset != null && preset.requireUnlock){
                TechNode node = preset.techNode;
                boolean reachable = node == null || node.parent == null || !node.parent.content.locked();

                if(preset.locked() && reachable) return Fonts.getLargeIcon("lock");

                if(preset.unlocked() && preset.uiIcon != null && preset.uiIcon.found()) return preset.uiIcon;
            }

            return null;
        }

        /** 在质心画一个图标, 尺寸跟着内切半径走. */
        private void drawIcon(Poly poly){
            arc.graphics.g2d.TextureRegion icon = iconFor(poly.sector);

            if(icon == null || poly.innerRadius < 3f) return;

            float size = poly.innerRadius * 1.5f;
            boolean attacked = poly.sector.isAttacked();
            Color tint = attacked ? Team.sharded.color : Color.white;

            int from = poly.firstShift(frameStageX), to = poly.lastShift(frameStageX + width);

            for(int shift = from; shift <= to; shift++){
                float x = poly.cx + shift * poly.imageWidth;

                if(x < frameStageX - size || x > frameStageX + width + size) continue;

                Draw.color(tint, 0.95f);
                Draw.rect(icon, x, poly.cy, size, size * icon.height / icon.width);
            }

            Draw.color();
        }

        /** 抛物线日志去重用的状态(1 = 没画, 2 = 在画). */
        private int launchArcLogged;
        private int loggedFrom = -1, loggedTo = -1;

        /** 当前要画的目标(多抛物线兼容: 以后往这里加更多目标即可). */
        private final Seq<Sector> launchTargets = new Seq<>();

        /** 方向 -> 图像 UV(和扇区多边形用的是同一套公式). */
        private float dirU(Vec3 c){
            float u = (Mathf.atan2(c.x, c.z) / Mathf.pi + 1f) * 0.5f;
            if(flipSectorU) u = 1f - u;
            return u + sectorOffsetU;
        }

        private float dirV(Vec3 c){
            float lat = (float)Math.asin(Mathf.clamp(c.y, -1f, 1f));
            float v = 0.5f - lat / Mathf.pi;
            if(flipSectorV) v = 1f - v;
            return v + sectorOffsetV;
        }

        /**
         * 发射台目标抛物线: 从发射源区块中心到目标区块中心画一条"伪 3D"弧线, 上面跑一个箭头.
         *
         * <p>南北方向(两点经度相同)直接画直线——弧线在这种情况会被两侧的地形挡住, 反而看不清.</p>
         */
        private void drawLaunchArcs(){
            launchTargets.clear();

            //普通浏览时的发射预览: 单击"可发射但未占领"的区块
            if(!LabLaunchHook.isPending()){
                if(previewTarget != null && previewFrom != null){
                    if(previewPadStyle){
                        //从当前扇区出发: 用发射台的抛物线
                        drawLaunchArc(previewFrom, previewTarget);
                    }else{
                        //从最近区块出发: 黄色尾迹线
                        drawPreviewTrail(previewFrom, previewTarget, previewStart);
                    }
                }

                return;
            }

            //跨天体转移: 发射星球画"入轨", 目标星球画"离轨"(实验室里的转移轨道单独画)
            if(LabLaunchHook.isCrossPlanet()){
                Sector source = LabLaunchHook.from();
                Sector target = LabLaunchHook.target();

                if(source != null && source.planet == planet){
                    drawEquatorLeg(source, true);
                }else if(target != null && target.planet == planet){
                    drawEquatorLeg(target, false);
                }

                return;
            }

            //起点: 发射源区块(起始区块); 终点: 最新被点击的已占领/被进攻区块
            Sector from;
            Sector to;

            if(LabLaunchHook.isPending()){
                //界面替换模式: 目标只认那个唯一字段(写入即覆盖), 不再看本地副本
                from = LabLaunchHook.from();
                to = LabLaunchHook.target();
            }else{
                PlanetDialog dialog = Vars.ui == null ? null : Vars.ui.planet;

                if(dialog == null || (dialog.mode != PlanetDialog.Mode.planetLaunch
                    && dialog.mode != PlanetDialog.Mode.select)) return;

                from = dialog.launchSector;
                to = launchTarget != null ? launchTarget : dialog.selected;
            }

            if(from == null || to == null || from == to){
                if(launchArcLogged != 1){
                    launchArcLogged = 1;
                    Log.info("[unwrap] 不画抛物线: launchSector=@, target=@.",
                        from == null ? "null" : from.id + "", to == null ? "null" : to.id + "");
                }
                return;
            }
            if(from.planet != planet || to.planet != planet) return;

            if(launchArcLogged != 2 || loggedFrom != from.id || loggedTo != to.id){
                launchArcLogged = 2;
                loggedFrom = from.id;
                loggedTo = to.id;
                Log.info("[unwrap] 画抛物线: @ -> @.", from.id, to.id);
            }

            launchTargets.add(to);

            for(Sector target : launchTargets){
                drawLaunchArc(from, target);
            }
        }

        /**
         * 选中扇区的发射台物流: 别人向它输出 / 它向别人输出.
         *
         * <p>数据直接读原版的 {@code SectorInfo.destination} 与 {@code anyExports()},
         * 判定和 {@code PlanetDialog.renderSectors} 完全一致:</p>
         * <ul>
         *     <li>输入: {@code sec.info.destination == 选中} 且 {@code sec.info.anyExports()} → 灰到黄的弧</li>
         *     <li>输出: {@code 选中.info.destination == sec} 且 {@code 选中.info.anyExports()} → 绿到黄的弧</li>
         * </ul>
         */
        private void drawLogisticsArcs(){
            Sector sel = selectedSector != null ? selectedSector : hoveredSector;

            if(sel == null || !sel.hasBase() || sel.info == null) return;

            int count = 0;

            for(Sector sec : planet.sectors){
                if(sec == null || sec == sel || sec.info == null) continue;
                if(count >= 40) break;

                //输入
                if(sec.info.destination == sel && sec.info.anyExports()){
                    drawGradientArc(sec, sel, Color.gray, Pal.accent);
                    count++;
                }

                //输出
                if(sel.info.destination == sec && sel.info.anyExports()){
                    drawGradientArc(sel, sec, Pal.place, Pal.accent);
                    count++;
                }
            }
        }

        /** 两个扇区中心之间画一条带渐变的伪 3D 弧(用于物流). */
        private void drawGradientArc(Sector from, Sector to, Color fromColor, Color toColor){
            if(from.tile == null || to.tile == null) return;

            float ax = imageX + dirU(from.tile.v) * imageWidth;
            float ay = imageY + (1f - dirV(from.tile.v)) * imageHeight;
            float bx = imageX + dirU(to.tile.v) * imageWidth;
            float by = imageY + (1f - dirV(to.tile.v)) * imageHeight;

            bx += Math.round((ax - bx) / imageWidth) * imageWidth;

            float dx = bx - ax, dy = by - ay;
            float len = (float)Math.sqrt(dx * dx + dy * dy);

            if(len < 2f) return;

            boolean straight = Math.abs(dx) < 2f;

            float mx = (ax + bx) * 0.5f, my = (ay + by) * 0.5f;
            float nx = -dy / len, ny = dx / len;

            if(ny < 0f){
                nx = -nx;
                ny = -ny;
            }

            float bow = len * 0.22f;
            float cx = mx + nx * bow, cy = my + ny * bow;

            float minX = Math.min(ax, Math.min(bx, cx));
            float maxX = Math.max(ax, Math.max(bx, cx));

            int s0 = (int)Math.floor((frameStageX - maxX) / imageWidth);
            int s1 = (int)Math.ceil((frameStageX + width - minX) / imageWidth);

            if(s1 - s0 > 4) s1 = s0 + 4;

            Lines.stroke(1.8f);

            for(int shift = s0; shift <= s1; shift++){
                float off = shift * imageWidth;
                float px = ax + off, py = ay;

                for(int i = 1; i <= 24; i++){
                    float t = i / 24f;
                    float x, y;

                    if(straight){
                        x = Mathf.lerp(ax, bx, t) + off;
                        y = Mathf.lerp(ay, by, t);
                    }else{
                        float it = 1f - t;
                        x = it * it * ax + 2f * it * t * cx + t * t * bx + off;
                        y = it * it * ay + 2f * it * t * cy + t * t * by;
                    }

                    Draw.color(fromColor, toColor, t);
                    Lines.line(px, py, x, y);

                    px = x;
                    py = y;
                }

                //方向箭头: 沿弧线移动(和发射抛物线一致).
                //用真实时钟: 星球界面是暂停的, Time.time(帧数)不推进, 箭头会卡住不动.
                //相位按两端扇区 id 错开, 多条物流弧不会同步走.
                //注意先在 long 上取模: 毫秒数太大, 直接 float 除法会丢掉小数部分(相位永远不变)
                float phase = ((System.currentTimeMillis() % 2600L) / 2600f
                    + ((from.id * 37 + to.id * 61) % 1000) / 1000f) % 1f;
                float arrowAlpha = Mathf.clamp(Math.min(phase / 0.05f, (1f - phase) / 0.05f), 0f, 1f);

                if(arrowAlpha > 0.01f){
                    float at = phase;
                    float hx, hy, htx, hty;

                    if(straight){
                        hx = Mathf.lerp(ax, bx, at) + off;
                        hy = Mathf.lerp(ay, by, at);
                        htx = dx;
                        hty = dy;
                    }else{
                        float it = 1f - at;
                        hx = it * it * ax + 2f * it * at * cx + at * at * bx + off;
                        hy = it * it * ay + 2f * it * at * cy + at * at * by;
                        htx = 2f * it * (cx - ax) + 2f * at * (bx - cx);
                        hty = 2f * it * (cy - ay) + 2f * at * (by - cy);
                    }

                    drawArrowHead(hx, hy, htx, hty, 1.8f * 3f,
                        Tmp.c1.set(fromColor).lerp(toColor, at), arrowAlpha);
                }
            }

            Draw.color();
        }

        /** 画一个三角箭头(头部朝 tx,ty 方向). */
        private void drawArrowHead(float x, float y, float tx, float ty, float size, Color color, float alpha){
            float tl = (float)Math.sqrt(tx * tx + ty * ty);
            if(tl < 0.001f) return;

            tx /= tl;
            ty /= tl;

            float ox = -ty, oy = tx;

            Draw.color(color, alpha);

            Fill.tri(
                x + tx * size, y + ty * size,
                x - tx * size * 0.45f + ox * size * 0.6f, y - ty * size * 0.45f + oy * size * 0.6f,
                x - tx * size * 0.45f - ox * size * 0.6f, y - ty * size * 0.45f - oy * size * 0.6f);
        }

        /**
         * 敌方基地 → 邻近玩家区块的"袭击尾迹".
         *
         * <p>原版 {@code PlanetDialog.renderOverProjections} 的判定是: 玩家有基地的扇区, 遍历它的邻居,
         * 邻居是敌方基地(且不是需要解锁的战役预设)就画一条 {@code Team.crux.color} → 透明的弧.
         * 这里在平面图上直接连直线, 头部的箭头比发射台那个大一倍.</p>
         */
        private void drawEnemyTrails(){
            int count = 0;

            for(Sector sec : planet.sectors){
                if(sec == null || !(sec.hasBase() || sec.isAttacked())) continue;

                for(Sector enemy : sec.near()){
                    if(enemy == null || !enemy.hasEnemyBase()) continue;
                    if(enemy.preset != null && enemy.preset.requireUnlock) continue;

                    drawEnemyTrail(enemy, sec);

                    if(++count >= 40) return;
                }
            }
        }

        /** 一条从敌方基地指向玩家区块的直线尾迹(头亮尾淡) + 大号箭头. */
        private void drawEnemyTrail(Sector from, Sector to){
            if(from.tile == null || to.tile == null) return;

            float ax = imageX + dirU(from.tile.v) * imageWidth;
            float ay = imageY + (1f - dirV(from.tile.v)) * imageHeight;
            float bx = imageX + dirU(to.tile.v) * imageWidth;
            float by = imageY + (1f - dirV(to.tile.v)) * imageHeight;

            bx += Math.round((ax - bx) / imageWidth) * imageWidth;

            float dx = bx - ax, dy = by - ay;
            float len = (float)Math.sqrt(dx * dx + dy * dy);

            if(len < 2f) return;

            //原版是所有尾迹同时出发、同时抵达, 所以用同一个相位(不按 id 错开).
            //完整周期要包含"尾巴也走完": 头 0→1 走一段, 尾巴再 0.5→1 走一段, 总共 1.5 个长度.
            //注意在 long 上取模, 否则 float 精度不够相位会恒定不动.
            float progress = (System.currentTimeMillis() % 3300L) / 3300f * 1.5f;

            float head = Math.min(progress, 1f);          //头部位置(到 1 就停在目标)
            float tailLen = 0.5f;                          //尾迹跨度
            float t0 = Math.max(0f, progress - tailLen);   //尾巴位置

            int s0 = (int)Math.floor((frameStageX - Math.max(ax, bx)) / imageWidth);
            int s1 = (int)Math.ceil((frameStageX + width - Math.min(ax, bx)) / imageWidth);

            if(s1 - s0 > 4) s1 = s0 + 4;

            Draw.color();

            for(int shift = s0; shift <= s1; shift++){
                float off = shift * imageWidth;

                Lines.stroke(2f);

                //分段画, 越靠尾越透明
                int steps = 18;
                float px = ax + off + dx * t0, py = ay + dy * t0;

                for(int i = 1; i <= steps; i++){
                    float t = t0 + (head - t0) * i / steps;
                    float x = ax + off + dx * t, y = ay + dy * t;
                    float a = (head - t0) <= 0.0001f ? 0f : 1f - (head - t) / (head - t0);

                    Draw.color(Team.crux.color, Mathf.clamp(a, 0f, 1f) * 0.9f);
                    Lines.line(px, py, x, y);

                    px = x;
                    py = y;
                }

                //头部箭头: 和发射台弧线的箭头一样大;
                //透明度 0→10% 淡入, 90%→100% 淡出
                float arrowAlpha = Mathf.clamp(Math.min(head / 0.10f, (1f - head) / 0.10f), 0f, 1f);
                float hx = ax + off + dx * head, hy = ay + dy * head;

                if(arrowAlpha > 0.01f){
                    drawArrowHead(hx, hy, dx, dy, 2.4f * 3f, Team.crux.color, arrowAlpha);
                }
            }

            Draw.color();
        }

        /**
         * 跨天体转移在展开图上的那一段: 发射星球画"入轨", 目标星球画"离轨".
         *
         * <p>做法: 从扇区中心拉一条二次贝塞尔到赤道上同一经度的点, 控制点放在赤道点的<b>顺行一侧</b>,
         * 这样曲线末端切线水平, 视觉上是"平缓并入赤道"; 然后赤道线沿顺行方向继续延伸一段.</p>
         */
        private void drawEquatorLeg(Sector sector, boolean departure){
            if(sector.tile == null) return;

            float sx = imageX + dirU(sector.tile.v) * imageWidth;
            float sy = imageY + (1f - dirV(sector.tile.v)) * imageHeight;
            float ey = imageY + 0.5f * imageHeight;

            //横向偏移量随"离赤道的距离"放大: 赤道附近用基准值, 越靠近两极越大,
            //这样高纬度目标不会出现一条几乎垂直的生硬折线.
            //调整条曲线的宽度改 equatorBaseOffset; 调两极的加成幅度改 equatorPoleBoost.
            float equatorDist = Mathf.clamp(Math.abs(sy - ey) / Math.max(1f, imageHeight * 0.5f), 0f, 1f);
            float prograde = imageWidth * equatorBaseOffset * (1f + equatorDist * equatorPoleBoost);
            if(prograde < 1f) prograde = 1f;

            //并入/离开赤道的连接点: 经度上顺行偏移一段
            float ex = sx + prograde;

            //箭头相位: 同发射抛物线一样用系统时钟, 1.5 秒一圈
            float phase = ((System.currentTimeMillis() - launchArcStart) / 1500f) % 1f;
            if(phase < 0f) phase += 1f;

            float alpha = Mathf.clamp(Math.min(phase / 0.05f, (1f - phase) / 0.05f), 0f, 1f);

            //赤道线横穿整张图(按图像宽度循环铺)
            int s0 = (int)Math.floor((frameStageX - imageX - imageWidth) / imageWidth);
            int s1 = (int)Math.ceil((frameStageX + width - imageX) / imageWidth);

            if(s1 - s0 > 6) s1 = s0 + 6;

            Lines.stroke(1.6f);
            Draw.color(Pal.accent, 0.55f);

            for(int shift = s0; shift <= s1; shift++){
                float off = shift * imageWidth;
                Lines.line(imageX + off, ey, imageX + off + imageWidth, ey);
            }

            //并入/离开的那段曲线: 横向匀速, 纵向用 (1-t)^2 收束, 末端切线水平(平缓并入赤道)
            Lines.stroke(2.4f);
            Draw.color(Pal.accent, 0.9f);

            for(int shift = s0; shift <= s1; shift++){
                float off = shift * imageWidth;

                int steps = 24;
                float px = sx + off, py = sy;

                for(int i = 1; i <= steps; i++){
                    float t = i / (float)steps;

                    float x = sx + prograde * t + off;
                    float y = ey + (sy - ey) * (1f - t) * (1f - t);

                    Lines.line(px, py, x, y);

                    px = x;
                    py = y;
                }
            }

            if(alpha > 0.01f){
                //箭头: 入轨从扇区飞向赤道(缓入), 离轨从赤道飞向扇区(缓出, 即同一条曲线反向)
                float t = departure ? phase : 1f - phase;

                float x = sx + prograde * t;
                float y = ey + (sy - ey) * (1f - t) * (1f - t);

                //切线: x = sx + prograde*t, y = ey + (sy-ey)(1-t)^2
                //dy/dt = -2(sy-ey)(1-t) —— 负号不能丢, 写反了箭头会指向背离赤道的方向
                float tx = prograde;
                float ty = -2f * (sy - ey) * (1f - t);

                if(!departure){
                    tx = -tx;
                    ty = -ty;
                }

                for(int shift = s0; shift <= s1; shift++){
                    float off = shift * imageWidth;

                    if(x + off < frameStageX - 40f || x + off > frameStageX + width + 40f) continue;

                    drawArrowHead(x + off, y, tx, ty, 2.4f * 3f, Pal.accent, alpha);
                }
            }

            //赤道上的提示文字: 上下固定, 左右跟随视口中心; 字号是原来的 150%
            String label = departure ? "[入轨]" : "[离轨]";
            Fonts.outline.getData().setScale(0.9f);
            Fonts.outline.setColor(Tmp.c1.set(Pal.accent).a(0.95f));
            Fonts.outline.draw(label, frameStageX + width * 0.5f, ey + 16f, Align.center);
            Fonts.outline.getData().setScale(1f);
            Fonts.outline.setColor(Color.white);

            Draw.color();
        }

        /**
         * 发射预览的尾迹线: 和"敌方基地袭向玩家区块"那种直线尾迹同款, 只是颜色换成黄色.
         *
         * <p>头部沿直线前进, 尾巴长度固定为半程, 所以头到中点时尾巴正好从中点消失.</p>
         */
        private void drawPreviewTrail(Sector from, Sector to, long startMillis){
            if(from.tile == null || to.tile == null) return;

            float ax = imageX + dirU(from.tile.v) * imageWidth;
            float ay = imageY + (1f - dirV(from.tile.v)) * imageHeight;
            float bx = imageX + dirU(to.tile.v) * imageWidth;
            float by = imageY + (1f - dirV(to.tile.v)) * imageHeight;

            bx += Math.round((ax - bx) / imageWidth) * imageWidth;

            float dx = bx - ax, dy = by - ay;
            float len = (float)Math.sqrt(dx * dx + dy * dy);

            if(len < 2f) return;

            //和敌方尾迹一样: 头 0→1, 尾巴 0.5→1, 总周期 1.5 个长度
            float progress = ((System.currentTimeMillis() - startMillis) % 3300L) / 3300f * 1.5f;

            float head = Math.min(progress, 1f);
            float t0 = Math.max(0f, progress - 0.5f);

            int s0 = (int)Math.floor((frameStageX - Math.max(ax, bx)) / imageWidth);
            int s1 = (int)Math.ceil((frameStageX + width - Math.min(ax, bx)) / imageWidth);

            if(s1 - s0 > 4) s1 = s0 + 4;

            for(int shift = s0; shift <= s1; shift++){
                float off = shift * imageWidth;

                Lines.stroke(2f);

                int steps = 18;
                float px = ax + off + dx * t0, py = ay + dy * t0;

                for(int i = 1; i <= steps; i++){
                    float t = t0 + (head - t0) * i / steps;
                    float x = ax + off + dx * t, y = ay + dy * t;
                    float a = (head - t0) <= 0.0001f ? 0f : 1f - (head - t) / (head - t0);

                    Draw.color(Pal.accent, Mathf.clamp(a, 0f, 1f) * 0.9f);
                    Lines.line(px, py, x, y);

                    px = x;
                    py = y;
                }

                float arrowAlpha = Mathf.clamp(Math.min(head / 0.10f, (1f - head) / 0.10f), 0f, 1f);

                if(arrowAlpha > 0.01f){
                    drawArrowHead(ax + off + dx * head, ay + dy * head, dx, dy, 2.4f * 3f, Pal.accent, arrowAlpha);
                }
            }

            Draw.color();
        }

        private void drawLaunchArc(Sector from, Sector to){
            if(from.tile == null || to.tile == null) return;

            float ax = imageX + dirU(from.tile.v) * imageWidth;
            float ay = imageY + (1f - dirV(from.tile.v)) * imageHeight;
            float bx = imageX + dirU(to.tile.v) * imageWidth;
            float by = imageY + (1f - dirV(to.tile.v)) * imageHeight;

            //横向循环: 先选最近的一份, 别让线绕地球一圈
            bx += Math.round((ax - bx) / imageWidth) * imageWidth;

            float dx = bx - ax, dy = by - ay;
            float len = (float)Math.sqrt(dx * dx + dy * dy);

            if(len < 2f) return;

            //南北方向(经度相同)走直线
            boolean straight = Math.abs(dx) < 2f;

            //控制点: 连线中点的法线方向抬起来, 看起来像抛到空中再落下
            float mx = (ax + bx) * 0.5f, my = (ay + by) * 0.5f;
            float nx = -dy / len, ny = dx / len;

            if(ny < 0f){
                nx = -nx;
                ny = -ny;
            }

            //加速器的抛物线比发射台高 50%
            float bow = len * (LabLaunchHook.isAccelerator() ? 0.375f : 0.25f);
            float cx = mx + nx * bow, cy = my + ny * bow;

            //横向循环: 曲线在三个控制点的凸包内, 用它算需要画几份
            float minX = Math.min(ax, Math.min(bx, cx));
            float maxX = Math.max(ax, Math.max(bx, cx));

            int s0 = (int)Math.floor((frameStageX - maxX) / imageWidth);
            int s1 = (int)Math.ceil((frameStageX + width - minX) / imageWidth);

            if(s1 - s0 > 4) s1 = s0 + 4;

            for(int shift = s0; shift <= s1; shift++){
                drawArcCopy(ax + shift * imageWidth, ay, bx + shift * imageWidth, by, cx + shift * imageWidth, cy,
                    straight, dx, dy);
            }
        }

        /** 画一条弧线(单份) + 上面的箭头. */
        private void drawArcCopy(float ax, float ay, float bx, float by, float cx, float cy,
                                 boolean straight, float dx, float dy){
            //弧线本体
            Draw.color(Pal.accent, 0.9f);
            Lines.stroke(2.4f);

            float px = ax, py = ay;

            for(int i = 1; i <= 40; i++){
                float t = i / 40f;
                float x, y;

                if(straight){
                    x = Mathf.lerp(ax, bx, t);
                    y = Mathf.lerp(ay, by, t);
                }else{
                    //二次贝塞尔
                    float it = 1f - t;
                    x = it * it * ax + 2f * it * t * cx + t * t * bx;
                    y = it * it * ay + 2f * it * t * cy + t * t * by;
                }

                Lines.line(px, py, x, y);
                px = x;
                py = y;
            }

            //箭头: 沿弧线跑, 头尾各 5% 做淡入淡出
            //用真实时钟: 星球界面是暂停的, Time.time(帧数)不推进, 箭头会卡在进度 0 不可见
            //加速器的箭头速度是发射台的 150%(周期更短)
            float cycle = LabLaunchHook.isAccelerator() ? 1000f : 1500f;
            float phase = ((System.currentTimeMillis() - launchArcStart) / cycle) % 1f;
            if(phase < 0f) phase += 1f;

            float alpha = Mathf.clamp(Math.min(phase / 0.05f, (1f - phase) / 0.05f), 0f, 1f);

            if(alpha > 0.01f){
                float t = phase;
                float x, y, tx, ty;

                if(straight){
                    x = Mathf.lerp(ax, bx, t);
                    y = Mathf.lerp(ay, by, t);
                    tx = dx;
                    ty = dy;
                }else{
                    float it = 1f - t;
                    x = it * it * ax + 2f * it * t * cx + t * t * bx;
                    y = it * it * ay + 2f * it * t * cy + t * t * by;
                    //贝塞尔导数方向
                    tx = 2f * it * (cx - ax) + 2f * t * (bx - cx);
                    ty = 2f * it * (cy - ay) + 2f * t * (by - cy);
                }

                //箭头大小约为线宽的 3 倍
                drawArrowHead(x, y, tx, ty, 2.4f * 3f, Pal.accent, alpha);
            }

            Draw.color();
        }

        /**
         * 一个待绘制的扇区编号.
         *
         * <p>字号按多边形的<b>内切半径</b>自动收缩: 取质心到各边的最短距离, 让文字大致占
         * 内切圆的 3/4, 这样两位三位的编号也不会冲出多边形.</p>
         */
        private class SectorLabel{
            Sector sector;
            float cx, cy, innerRadius;
            float imageWidth;

            /** 池化用: 每帧通过 {@link #set} 复用. */
            SectorLabel(){}

            SectorLabel set(Poly poly){
                this.sector = poly.sector;
                this.cx = poly.cx;
                this.cy = poly.cy;
                this.innerRadius = poly.innerRadius;
                this.imageWidth = poly.imageWidth;
                return this;
            }

            void draw(boolean highlighted){
                //太小放不下字就不画, 免得糊成一团
                if(innerRadius < 2f) return;

                String text = Integer.toString(sector.id);

                //字号: 高度不超过 1.2 倍内切半径, 宽度不超过 2.4 倍内切半径除以位数.
                //极地扇区又扁又宽, 会靠这个宽度公式把字压小, 但仍然留在多边形内.
                float size = Math.min(innerRadius * 1.2f, innerRadius * 2.4f / text.length());
                float scale = Mathf.clamp(size / 18f, 0.22f, 1.15f) * sectorIdScale;

                //悬停/选中的编号变黄并放大一点, 移动端小屏上更醒目
                if(highlighted) scale *= 1.15f;

                Fonts.outline.getData().setScale(scale);
                Fonts.outline.setColor(highlighted
                    ? Tmp.c1.set(highlightColor).a(1f)
                    : Tmp.c1.set(Color.white).a(0.92f));

                //横向循环: 按当前平移量补画需要的份数, 保证拖多远都能看到编号
                int from = (int)Math.floor((frameStageX - cx) / imageWidth);
                int to = (int)Math.ceil((frameStageX + width - cx) / imageWidth);

                if(to - from > 4) to = from + 4;

                for(int shift = from; shift <= to; shift++){
                    float x = cx + shift * imageWidth;

                    if(x < frameStageX - innerRadius || x > frameStageX + width + innerRadius) continue;

                    Fonts.outline.draw(text, x, cy, Align.center);
                }

                Fonts.outline.getData().setScale(1f);
                Fonts.outline.setColor(Color.white);
            }
        }

        /** 点到线段的距离. */
        private static float distance(float x, float y, float x1, float y1, float x2, float y2){
            float dx = x2 - x1, dy = y2 - y1;
            float len2 = dx * dx + dy * dy;

            if(len2 < 0.0001f) return (float)Math.sqrt((x - x1) * (x - x1) + (y - y1) * (y - y1));

            float t = Mathf.clamp(((x - x1) * dx + (y - y1) * dy) / len2, 0f, 1f);
            float px = x1 + dx * t, py = y1 + dy * t;

            return (float)Math.sqrt((x - px) * (x - px) + (y - py) * (y - py));
        }

        /** 不可选扇区的填充: 25% 黑色, 没有边框. */
        private void drawLockedFill(Poly poly, float offset){
            Draw.color(Color.black, 0.25f);

            for(int i = 1; i < poly.n - 1; i++){
                Fill.tri(poly.px[0] + offset, poly.py[0],
                    poly.px[i] + offset, poly.py[i],
                    poly.px[i + 1] + offset, poly.py[i + 1]);
            }

            Draw.color();
        }

        /**
         * 画一个扇区的边框.
         *
         * <p>原版的边界是立在球面上的墙({@code Planet.drawBorders}: 半径 r -> 1.17r), 但从正上方看
         * 它就是一条<b>单线</b> —— 没有泛光. 之前用"三层由粗到细"模拟光晕, 结果整体粗了不止一倍,
         * 所以现在改成单层描边, 只保留"加粗"这一项.</p>
         */
        private void drawPoly(float[] px, float[] py, int n, float offset, Color color, float alpha){
            //只画边框, 不填充: 内部填充是交互高亮专用的
            Lines.stroke(2.4f);
            Draw.color(color, Math.min(1f, alpha));

            for(int i = 0; i < n; i++){
                int j = (i + 1) % n;
                Lines.line(px[i] + offset, py[i], px[j] + offset, py[j]);
            }

            Draw.color();
        }
    }

    private static void dispose(Planet planet){
        Texture color = colorCache.remove(planet);
        if(color != null) color.dispose();

        Texture specular = specularCache.remove(planet);
        if(specular != null) specular.dispose();

        Texture emissive = emissiveCache.remove(planet);
        if(emissive != null) emissive.dispose();

        Texture glow = glowCache.remove(planet);
        if(glow != null) glow.dispose();

        seeds.remove(planet);
        lastUsed.remove(planet);
    }

    /** 同时缓存的星球数量上限: 每颗星球 4 张 768×384 纹理, 低端设备很容易 OOM. */
    public static int maxCachedPlanets = 3;

    /** 超出上限时, 把最久没用过的那几颗(当前这颗除外)释放掉. */
    private static void trimCache(@Nullable Planet keep){
        while(colorCache.size > maxCachedPlanets){
            Planet victim = null;
            long oldest = Long.MAX_VALUE;

            for(Planet p : colorCache.keys()){
                if(p == keep) continue;

                long used = lastUsed.get(p, 0L);
                if(used < oldest){
                    oldest = used;
                    victim = p;
                }
            }

            if(victim == null) break;

            Log.info("[unwrap] 缓存超出上限, 释放 '@' 的展开图纹理.", victim.name);
            dispose(victim);
        }
    }

    /** 清掉所有缓存的纹理. */
    public static void disposeAll(){
        for(Texture texture : colorCache.values()) texture.dispose();
        for(Texture texture : specularCache.values()) texture.dispose();
        for(Texture texture : emissiveCache.values()) texture.dispose();
        for(Texture texture : glowCache.values()) texture.dispose();

        colorCache.clear();
        specularCache.clear();
        emissiveCache.clear();
        glowCache.clear();
        seeds.clear();
        lastUsed.clear();
    }
}
