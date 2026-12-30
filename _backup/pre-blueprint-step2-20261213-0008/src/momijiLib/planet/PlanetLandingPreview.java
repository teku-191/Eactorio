package momijiLib.planet;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.Pixmap;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.g2d.TextureRegion;
import arc.scene.style.TextureRegionDrawable;
import arc.struct.ObjectMap;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Scaling;
import arc.util.Time;
import mindustry.Vars;
import mindustry.content.Blocks;
import mindustry.game.Rules;
import mindustry.gen.Icon;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.ui.dialogs.BaseDialog;
import mindustry.world.WorldParams;
import mindustry.world.Tile;
import mindustry.world.Tiles;

/**
 * 小行星的"登陆地图预览": 直接调用原版的星球生成器, 画出登陆后会看到的方块地图.
 *
 * <p>和展开图不同, 这里不采样颜色函数, 而是真的跑一遍生成: 自己分配一个 {@link Tiles},
 * 再调 {@code planet.generator.generate(tiles, sector, params)}. 这条路径和登陆时完全一致,
 * 所以矿脉、岩石分布都是真实的.</p>
 *
 * <p>两个必须小心的地方:</p>
 * <ul>
 *     <li>生成器内部大量依赖字段({@code tiles/width/height/sector/rand}), 会写在生成器实例上;
 *     这些都是"每次登陆重新初始化"的临时状态, 所以用完不需要恢复;</li>
 *     <li>{@code AsteroidGenerator.generate()} 里要读 {@code state.rules.sector.planet.id},
 *     而实验室里这个字段通常是 null, 所以要在调用前后临时设置/还原.</li>
 * </ul>
 *
 * @since 2026-11-24
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetLandingPreview{
    /** 预览分辨率上限; 生成器按归一化坐标取样, 所以可以用小于真实扇区的尺寸. */
    public static int maxSize = 192;

    /** 是否全采样(不做降采样). 拿来对比性能影响, 临时开关. */
    public static boolean fullSampling = true;

    /** 是否把矿脉(overlay)画出来. 关掉能省一点点采样开销, 但地图会显得更平. */
    public static boolean showOres = false;

    /** 扇区尺寸上限: 防止模组小行星按"半径 × 3200"分配出上千万格把游戏卡死. */
    public static int maxSectorSize = 640;
    /** 移动端单独的上限: 生成是同步重活, 手机上再降一档. */
    public static int mobileSectorSize = 320;
    /** 生成精度缩放: 0.5 表示分辨率砍半(瓦片数 1/4). */
    public static float sizeScale = 0.5f;
    /** 写内存缓存; 指定了具体扇区时不写(避免和"整颗星球"的缓存串味). */
    private static void putCache(Planet planet, Texture texture){
        if(sectorOverride != null) return;

        cache.put(planet, texture);
        trimCache(planet);
    }

    /** 生成某个<b>具体扇区</b>的地图纹理(发射界面的中栏用). */
    public static @Nullable Texture texture(Sector sector){
        if(sector == null || sector.planet == null) return null;

        sectorOverride = sector;

        try{
            return texture(sector.planet);
        }finally{
            sectorOverride = null;
        }
    }

    /** 外部临时指定的扇区(见上面的重载). */
    private static @Nullable Sector sectorOverride;

    /** 地图总格数上限(再大就不生成, 直接跳过). */
    public static int maxTiles = 1_000_000;

    /** 同时缓存的地图数量上限: 每张 320~640² 纹理, 不设限在低端设备上会 OOM. */
    public static int maxCachedPlanets = 3;

    private static final ObjectMap<Planet, Texture> cache = new ObjectMap<>();
    private static final ObjectMap<Planet, Integer> seeds = new ObjectMap<>();
    /** 记录上次使用的地图替换图时间戳, 用于检测运行中放/删图. */
    private static final ObjectMap<Planet, Long> overrideStamps = new ObjectMap<>();

    private PlanetLandingPreview(){
    }

    /** 是否是"小行星类"天体: 原版小行星生成器, 或本模组配置出来的小行星/环带. */
    public static boolean eligible(Planet planet){
        if(planet == null || planet.removed || planet.generator == null) return false;
        return AsteroidSetup.isAsteroid(planet) || planet.sectorSeed >= 0 || planet.sectors.size == 1;
    }

    /** 生成(或取缓存的)预览纹理. 必须在 GL 线程调用. */
    public static @Nullable Texture texture(Planet planet){
        int seed = planet.generator == null ? 0 : planet.sectorSeed;
        Texture existing = cache.get(planet);

        //外部替换图的时间戳也参与判断: 运行中放/删图能立刻生效
        long overrideStamp = PlanetCache.overrideStamp("map", planet);
        Long cachedOverrideStamp = overrideStamps.get(planet);

        if(existing != null && !existing.isDisposed()){
            Integer oldSeed = seeds.get(planet);
            if(oldSeed != null && oldSeed == seed
                && cachedOverrideStamp != null && cachedOverrideStamp == overrideStamp) return existing;

            existing.dispose();
            cache.remove(planet);
        }

        if(planet.generator == null || planet.sectors.isEmpty()){
            Log.err("[landing] 星球 '@' 没有生成器或扇区, 无法预览.", planet.name);
            return null;
        }

        //可以由外部指定扇区(发射界面要预览任意目标扇区), 默认取第一个
        Sector sector = sectorOverride != null ? sectorOverride : planet.sectors.first();

        //必须用生成器认可的真实扇区尺寸: 小行星是 500×500(AsteroidGenerator.getSectorSize),
        //而且它内部生成陨石用的是"格"为单位的绝对尺寸(半径 30~50), 缩小尺寸会把整张图变成一小块.
        int rawSize = Math.max(32, planet.generator.getSectorSize(sector));

        //安全上限: 模组小行星如果用默认 BlankPlanetGenerator.getSectorSize(半径 × 3200),
        //会瞬间分配上千万格并卡死(移动端直接 ANR). 这里硬性截断.
        //精度缩放: 0.5 = 生成尺寸砍半(瓦片数降到 1/4, 生成和采样都快很多)
        int sectorSize = (int)(Math.min(rawSize, Core.app.isMobile() ? mobileSectorSize : maxSectorSize) * sizeScale);
        sectorSize = Math.max(32, sectorSize);

        if(rawSize > maxSectorSize){
            Log.warn("[landing] 星球 '@' 的扇区尺寸 @ 过大, 截断到 @.", planet.name, rawSize, sectorSize);
        }

        //兜底: 太大的地图不生成, 直接放弃, 免得卡死
        if((long)sectorSize * sectorSize > maxTiles){
            Log.err("[landing] 星球 '@' 的地图过大(@x@), 跳过预览.", planet.name, sectorSize, sectorSize);
            return null;
        }

        //磁盘缓存: 生成一次要跑完整的地图生成(几十到几百毫秒), 缓存之后只是读一张 PNG.
        //键里带上扇区 id: 同一颗星球的不同扇区是不同的地图.
        String cacheId = "landing-" + PlanetCache.safe(planet.name) + "-s" + sector.id + "-" + sectorSize
            + "-" + planet.generator.getClass().getSimpleName()
            + "-" + seed + "-v" + PlanetCache.version;

        Pixmap override = PlanetCache.loadOverride("map", planet);

        if(override != null){
            Texture texture = new Texture(override);
            texture.setFilter(TextureFilter.linear);
            override.dispose();

            putCache(planet, texture);
            seeds.put(planet, seed);
            overrideStamps.put(planet, overrideStamp);

            return texture;
        }

        Pixmap cached = PlanetCache.load(cacheId);

        if(cached != null){
            Texture texture = new Texture(cached);
            texture.setFilter(TextureFilter.linear);
            cached.dispose();

            putCache(planet, texture);
            seeds.put(planet, seed);
            overrideStamps.put(planet, overrideStamp);

            Log.info("[landing] 星球 '@': 命中磁盘缓存 (@).", planet.name, cacheId);
            return texture;
        }

        Tiles tiles = new Tiles(sectorSize, sectorSize);
        WorldParams params = new WorldParams();
        params.seedOffset = Math.max(0, planet.sectorSeed);
        //不写 sector.info(那是真实登陆才做的事)
        params.saveInfo = false;

        long start = Time.millis();

        //关键: 生成器会直接改 state.rules(AsteroidGenerator 会设 waves = true, hideSpawns = false,
        //替换 spawns / planetBackground / dragMultiplier 等). 只备份几个字段永远会漏,
        //一旦 waves 被改成 true, 玩家正在玩的扇区就会突然开始刷波次.
        //所以这里把 rules 整个换成临时对象, 生成完再换回来.
        Rules originalRules = Vars.state == null ? null : Vars.state.rules;

        //同样地, 生成器的最后一步会调用 Schematics.placeLaunchLoadout 往<b>真实世界</b>摆核心,
        //还会写环境墙 —— 游戏内打开预览时这些会直接改到玩家当前的地图上(核心/墙体凭空出现).
        //
        //隔离方式: 换成一个"只有预览瓦片"的临时 World, 而不是把 Vars.world 置空
        //(置空会让一开始就要读世界的生成器直接失败), 也不是改真实世界的 tiles
        //(真实世界尺寸和预览尺寸不同, 生成器按真实尺寸取值时会越界).
        mindustry.core.World originalWorld = Vars.world;
        mindustry.core.World tempWorld = null;

        if(originalWorld != null){
            try{
                tempWorld = new mindustry.core.World();
                //复制真实世界的内部状态, 只把瓦片换成预览用的: 这样生成器读到的字段都齐全,
                //但所有写入都落在预览瓦片上.
                tempWorld.tiles = tiles;
                tempWorld.tileChanges = originalWorld.tileChanges;
                tempWorld.floorChanges = originalWorld.floorChanges;

                Log.info("[landing] 使用临时世界生成预览(瓦片 @x@).", tiles.width, tiles.height);
            }catch(Throwable t){
                tempWorld = null;
                Log.warn("[landing] 临时世界创建失败, 生成期间将不提供世界: @", t.getMessage());
            }
        }

        //记录真实世界瓦片的身份, 用来验证生成结束后有没有被掉包
        mindustry.world.Tiles realTilesBefore = originalWorld == null ? null : originalWorld.tiles;

        try{
            if(Vars.state != null){
                Rules temp = new Rules();
                //生成器里要读 state.rules.sector.planet
                temp.sector = sector;
                Vars.state.rules = temp;
            }

            //把临时世界塞给 Vars.world: 生成器的写入都落在预览瓦片上, 不碰玩家真实地图.
            if(originalWorld != null){
                Vars.world = tempWorld;
            }

            planet.generator.generate(tiles, sector, params);
        }catch(Throwable t){
            //临时世界尺寸和生成器假设的不一定一致, 收尾阶段可能 NPE; 地形通常已经生成完了.
            Log.warn("[landing] 星球 '@' 的生成在收尾阶段失败(通常是没有世界可写), 仍使用已生成的地形.",
                planet.name);
        }finally{
            Vars.world = originalWorld;

            if(originalWorld != null && originalWorld.tiles == null && realTilesBefore != null){
                originalWorld.tiles = realTilesBefore;
            }

            if(Vars.state != null && originalRules != null){
                Vars.state.rules = originalRules;
            }

            //验证: 生成结束后真实世界的瓦片必须还是原来那一份, 否则说明生成器把它换掉/写进去了
            if(originalWorld != null && originalWorld.tiles != realTilesBefore){
                Log.err("[landing] 真实世界的瓦片被生成器替换了! 已还原.");
                originalWorld.tiles = realTilesBefore;
            }

            //防御: 生成期间可能有代码按"预览瓦片"重算过墙体阴影贴图, 这里按真实瓦片再刷一次
            if(originalWorld != null && Vars.state != null && Vars.state.isGame() && Vars.renderer != null){
                try{
                    Vars.renderer.updateAllDarkness();
                }catch(Throwable ignored){
                }
            }
        }

        //如果一块非空地板块都没有, 说明是真的没生成出来(而不是收尾失败), 这时才放弃
        boolean anyFloor = false;

        outer:
        for(int y = 0; y < sectorSize; y++){
            for(int x = 0; x < sectorSize; x++){
                Tile t = tiles.getn(x, y);
                if(t != null && t.floor() != null && t.floor() != Blocks.empty){
                    anyFloor = true;
                    break outer;
                }
            }
        }

        if(!anyFloor){
            Log.err("[landing] 星球 '@' 没有生成出任何地形, 跳过预览.", planet.name);
            return null;
        }

        //按整张地图的比例降采样成纹理(不裁剪, 保证"整张图"都在)
        long genMs = Time.millis() - start;

        int out = fullSampling ? sectorSize : Math.min(maxSize, sectorSize);
        float step = sectorSize / (float)out;

        long sampleStart = Time.millis();

        Pixmap pixmap = new Pixmap(out, out);
        Color color = new Color();

        for(int y = 0; y < out; y++){
            for(int x = 0; x < out; x++){
                int sx = Math.min(sectorSize - 1, (int)((x + 0.5f) * step));
                int sy = Math.min(sectorSize - 1, (int)((y + 0.5f) * step));

                Tile tile = tiles.getn(sx, sy);

                //生成中途失败时可能留下 null 瓦片, 直接当黑色处理, 别让预览崩掉
                if(tile == null || tile.floor() == null){
                    pixmap.set(x, y, Color.black);
                    continue;
                }

                //底层地板
                color.set(tile.floor().mapColor);

                //矿脉/装饰盖在地板上(可选: 关掉省一次采样, 但地图更平)
                if(showOres && tile.overlay() != Blocks.air){
                    color.set(tile.overlay().mapColor);
                }

                //实心方块(含环境墙): 直接用它自己的地图颜色, 和地板的区分度更明显
                if(tile.block() != Blocks.air){
                    color.set(tile.block().mapColor);
                }

                color.a = 1f;
                pixmap.set(x, y, color);
            }
        }

        PlanetCache.save(cacheId, pixmap);

        Texture texture = new Texture(pixmap);
        texture.setFilter(TextureFilter.linear);
        pixmap.dispose();

        putCache(planet, texture);
        seeds.put(planet, seed);
        overrideStamps.put(planet, overrideStamp);

        Log.info("[landing] 星球 '@': @x@ 的地图已生成, 预览 @x@, 用时: 生成 @ ms + 采样 @ ms = @ ms.",
            planet.name, sectorSize, sectorSize, out, out,
            genMs, Time.millis() - sampleStart, Time.millis() - start);

        return texture;
    }

    /** 弹窗显示. */
    public static void show(Planet planet){
        show(planet, null);
    }

    /** 弹窗显示, 关闭时回调. */
    public static void show(Planet planet, @Nullable Runnable onClose){
        //防重入: 同一时间只允许一个预览窗, 免得被重复点击叠出一堆对话框(移动端会卡死)
        if(visible){
            Log.info("[landing] 预览窗已经打开了, 忽略这次请求.");
            return;
        }

        Log.info("[landing] 打开预览 ...");
        Texture texture = texture(planet);

        if(texture == null){
            if(onClose != null) onClose.run();
            return;
        }

        BaseDialog dialog = new BaseDialog("@mj.planet.landing.title");

        //和展开图共用同一套尺寸算法; 移动端再小 25%, 免得挡住整个 UI
        float size = PlanetUnwrap.maxImageSize(true);

        if(Core.app.isMobile()) size *= 0.75f;

        dialog.cont.image(new TextureRegionDrawable(new TextureRegion(texture)))
            .scaling(Scaling.fit).size(size, size).pad(8f).row();

        dialog.cont.add("[lightgray]" + planet.localizedName + "   " + texture.width + "x" + texture.height).padBottom(4f).row();

        dialog.buttons.defaults().size(150f, 46f).pad(2f);

        //行星际加速器流程里, 小行星可以作为发射目标: 多给一个"发射"按钮
        Sector target = planet.sectors.isEmpty() ? null : planet.sectors.first();

        if(target != null && LabLaunchHook.isAccelerator()){
            dialog.buttons.button("@mj.planet.landing.launch", Icon.upload, () -> {
                if(LabLaunchHook.apply(target)){
                    dialog.hide();

                    if(PlanetLab.preview != null && PlanetLab.preview.isShown()){
                        PlanetLab.preview.hide();
                    }
                }
            });
        }

        dialog.buttons.button("@back", Icon.left, dialog::hide);
        dialog.addCloseListener();

        if(onClose != null){
            dialog.hidden(onClose);
        }

        dialog.hidden(() -> {
            visible = false;
            Log.info("[landing] 预览窗已关闭.");
        });

        dialog.show();

        visible = true;
        Log.info("[landing] 预览窗已显示.");
    }

    /** 预览窗是否开着(实验室据此暂停压在下面的 3D 绘制). */
    public static boolean isVisible(){
        return visible;
    }

    private static boolean visible;

    /** 超出上限时, 把最早缓存的那几颗(当前这颗除外)释放掉. */
    private static void trimCache(@Nullable Planet keep){
        while(cache.size > maxCachedPlanets){
            Planet victim = null;

            for(Planet p : cache.keys()){
                if(p != keep){
                    victim = p;
                    break;
                }
            }

            if(victim == null) break;

            Log.info("[landing] 缓存超出上限, 释放 '@' 的地图纹理.", victim.name);

            Texture texture = cache.remove(victim);
            if(texture != null) texture.dispose();
            seeds.remove(victim);
            overrideStamps.remove(victim);
        }
    }

    public static void disposeAll(){
        for(Texture texture : cache.values()) texture.dispose();
        cache.clear();
        seeds.clear();
    }
}
