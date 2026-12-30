package momijiLib.planet;

import arc.Core;
import arc.files.Fi;
import arc.graphics.Pixmap;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.mod.Mods;
import mindustry.type.Planet;

/**
 * 展开图 / 登陆地图预览的磁盘缓存.
 *
 * <p>生成一次展开图要跑几十万次噪声(几百毫秒), 而这些图对同一颗星球、同一组参数是<b>确定的</b>,
 * 所以把结果按 PNG 存到数据目录, 下次直接读图 + 上传纹理, 基本没有卡顿.</p>
 *
 * <p>缓存键里必须包含所有影响结果的输入: 星球名、尺寸、取色来源(生成器种子 / JSON 文件时间戳),
 * 以及 {@link #version} —— 只要改了算法就把它 +1, 旧图自动失效(文件名不同).</p>
 *
 * @since 2026-11-25
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetCache{
    /**
     * 算法版本. 改动取色/尺寸/着色逻辑时 +1, 让旧缓存自动失效.
     * 1: 初始版本(生成器 + JSON mesh 多层 + SunMesh)
     */
    //v2: 清掉旧版缓存里可能已经烘进去的光照/明暗, 从现在起缓存只存反照率
    public static int version = 2;

    private static final String FOLDER = "momiji-cache";

    private static @Nullable Fi dir;

    private PlanetCache(){
    }

    public static Fi dir(){
        if(dir == null){
            dir = Vars.dataDirectory.child(FOLDER);
            dir.mkdirs();
        }
        return dir;
    }

    /** 读缓存; 不存在或读失败返回 null. */
    public static @Nullable Pixmap load(String id){
        try{
            Fi file = dir().child(id + ".png");

            if(!file.exists() || file.length() == 0) return null;

            return new Pixmap(file);
        }catch(Throwable t){
            Log.warn("[cache] 读取 '@' 失败, 将重新生成.", id);
            return null;
        }
    }

    /**
     * 外部替换图的根目录: 直接用数据目录(模组则是模组根目录), 不再套中间目录.
     *
     * <pre>
     * &lt;根目录&gt;/unwrap/&lt;星球名&gt;.png        ← 展开图
     * &lt;根目录&gt;/unwrap/map/&lt;星球名&gt;.png    ← 登陆地图预览
     * </pre>
     *
     * <p>图片建议是等距投影的 2:1 比例(展开图), 否则会被拉伸.</p>
     */
    public static Fi overrideRoot(){
        return Vars.dataDirectory;
    }

    /**
     * 某一类替换图的目录.
     *
     * @param kind {@code "unwrap"}(展开图) 或 {@code "map"}(登陆地图)
     */
    public static Fi overrideDir(String kind){
        Fi root = overrideRoot();

        Fi dir = "map".equals(kind) ? root.child("unwrap").child("map") : root.child("unwrap");
        dir.mkdirs();
        return dir;
    }

    /** 预先建好目录, 方便用户直接往里放图. */
    public static void ensureDirs(){
        overrideDir("unwrap");
        overrideDir("map");

        Log.info("[unwrap] 外部图片目录: @", overrideDir("unwrap").absolutePath());
        Log.info("[unwrap] 外部地图目录: @", overrideDir("map").absolutePath());
    }

    /** 找外部替换图对应的文件(没有则 null). */
    private static @Nullable Fi overrideFile(String kind, String planetName){
        return overrideFile(kind, planetName, null);
    }

    /**
     * 找外部替换图.
     *
     * <p>查找范围包括用户数据目录和各模组的根目录; 名字会依次尝试
     * <b>完整内容名</b>({@code mod-planet}) 与<b>短名</b>({@code planet}), 以及它们的清洗版.</p>
     */
    private static @Nullable Fi overrideFile(String kind, String planetName, @Nullable Planet planet){
        for(Fi root : overrideRoots()){
            for(String name : candidateNames(planetName, planet)){
                Fi dir = "map".equals(kind) ? root.child("unwrap").child("map") : root.child("unwrap");

                Fi file = dir.child(name + ".png");

                if(!file.exists()){
                    Fi safeFile = dir.child(safe(name) + ".png");
                    if(safeFile.exists()) file = safeFile;
                }

                if(file.exists() && file.length() > 0) return file;
            }
        }

        return null;
    }

    /** 用户数据目录优先(可以覆盖模组自带图), 然后是各模组根目录. */
    private static Seq<Fi> overrideRoots(){
        Seq<Fi> roots = new Seq<>();
        roots.add(overrideRoot());

        try{
            for(Mods.LoadedMod mod : Vars.mods.list()){
                if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;
                roots.add(mod.root);
            }
        }catch(Throwable ignored){
        }

        return roots;
    }

    /** 候选文件名: 完整内容名 + 去掉模组前缀的短名. */
    private static Seq<String> candidateNames(String planetName, @Nullable Planet planet){
        Seq<String> names = new Seq<>();
        names.add(planetName);

        //JSON 星球的处理: 名字是 "<模组内部名>-<文件名>", 允许直接写短名
        try{
            if(planet != null && planet.minfo != null && planet.minfo.mod != null){
                String modName = planet.minfo.mod.name;

                if(modName != null && planetName.startsWith(modName + "-")){
                    names.add(planetName.substring(modName.length() + 1));
                }
            }
        }catch(Throwable ignored){
        }

        return names;
    }

    /**
     * 外部替换图的时间戳: 没有文件返回 -1.
     *
     * <p>调用方把它一起缓存起来, 就能检测到"运行中往目录里放/删了图", 不需要重启游戏.</p>
     */
    public static long overrideStamp(String kind, Planet planet){
        try{
            Fi file = overrideFile(kind, planet == null ? null : planet.name, planet);
            return file == null ? -1L : file.lastModified();
        }catch(Throwable t){
            return -1L;
        }
    }

    /** 找外部替换图; 没有则返回 null. */
    public static @Nullable Pixmap loadOverride(String kind, Planet planet){
        try{
            Fi file = overrideFile(kind, planet == null ? null : planet.name, planet);
            if(file == null) return null;

            Log.info("[cache] 使用外部替换图 '@'.", file.absolutePath());
            return new Pixmap(file);
        }catch(Throwable t){
            Log.warn("[cache] 读取外部替换图失败: @", t.getMessage());
            return null;
        }
    }

    /** 写缓存; 失败只记一条警告, 不影响主流程. */
    public static void save(String id, Pixmap pixmap){
        if(pixmap == null || pixmap.isDisposed()) return;

        try{
            dir().child(id + ".png").writePng(pixmap);
        }catch(Throwable t){
            Log.warn("[cache] 写入 '@' 失败.", id);
        }
    }

    /** 清空所有缓存文件. */
    public static void clear(){
        try{
            Fi file = dir();

            for(Fi child : file.list()){
                child.delete();
            }

            Log.info("[cache] 已清空展开图缓存.");
        }catch(Throwable t){
            Log.warn("[cache] 清空失败: @", t.getMessage());
        }
    }

    /**
     * 把名字变成安全的文件名.
     *
     * <p>只保留 ASCII 可见字符, 其余(比如中文)直接丢掉——但这样一来
     * {@code mod-赛普克尔} 和 {@code mod-星海戈壁} 会被清洗成同一个字符串, 缓存互相覆盖.
     * 所以后面一定要拼上<b>原名的哈希</b>来保证唯一.</p>
     */
    public static String safe(String raw){
        if(raw == null) return "null";

        StringBuilder sb = new StringBuilder(raw.length());

        for(int i = 0; i < raw.length(); i++){
            char c = raw.charAt(i);

            if((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '-' || c == '_'){
                sb.append(c);
            }
        }

        String prefix = sb.toString();

        if(prefix.length() > 48){
            prefix = prefix.substring(0, 48);
        }

        //哈希兜底: 中文名会被全部剔除, 必须靠它区分
        return (prefix.isEmpty() ? "p" : prefix) + "-" + Integer.toHexString(raw.hashCode());
    }

    /** 诊断用: 缓存目录路径. */
    public static String path(){
        return dir().absolutePath();
    }

    static{
        //Core 还没初始化时不要碰 Vars.dataDirectory
        if(Core.settings != null){
            //延迟初始化, 这里什么都不做, 只留个钩子便于将来加清理策略
        }
    }
}
