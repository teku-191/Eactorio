/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.files.Fi;
import arc.files.ZipFi;
import arc.graphics.Texture;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.g2d.TextureRegion;
import arc.struct.ObjectMap;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.mod.Mods.LoadedMod;
import momijiLib.LibLoad;

import java.lang.reflect.Field;
import java.util.Locale;

/**
 * 对话框用的立绘贴图.
 *
 * <p>处理方式与左下角的 {@link UnitPortrait} 一致: 从 {@code portraits/<名字>.png} 读取,
 * 线性过滤, 并裁掉四周的透明留白. 贴图按名字缓存.</p>
 *
 * <p>列表的取法和原版 {@code playSound} 一样走文件路径, 而不是列目录:
 * 模组加载时 {@code Mods.buildFiles()} 会把每个文件注册进 {@code Vars.tree},
 * 但<b>不会</b>注册目录, 所以 {@code tree.get("portraits")} 是取不到目录的.
 * 这里直接读出 {@code FileTree} 内部登记的文件表, 筛出 {@code portraits/} 下的 png.</p>
 */
public final class DialogPortrait{
    private static final ObjectMap<String, TextureRegion> cache = new ObjectMap<>();
    private static final ObjectSet<String> missing = new ObjectSet<>();
    /** 名字 -> 模组里的文件. */
    private static final ObjectMap<String, Fi> registered = new ObjectMap<>();

    private static @Nullable Seq<String> listed;
    private static boolean scanned;

    private DialogPortrait(){
    }

    /** 按名字取贴图; 名字为空 / {@code null} / 文件不存在时返回 null. */
    public static @Nullable TextureRegion region(@Nullable String name){
        if(name == null || name.isEmpty() || name.equals("null")) return null;

        TextureRegion cached = cache.get(name);
        if(cached != null) return cached;

        if(missing.contains(name)) return null;

        scan();

        Fi file = registered.get(name);

        if(file == null || !file.exists()){
            //和 playSound 一样的路径查找
            file = Vars.tree.get("portraits/" + name + ".png");
        }

        if(file == null || !file.exists()){
            Fi dir = portraitsDir();
            if(dir != null){
                Fi fallback = dir.child(name + ".png");
                if(fallback.exists()) file = fallback;
            }
        }

        if(file == null || !file.exists()){
            missing.add(name);
            Log.info("[portrait] 没找到 portraits/@.png", name);
            return null;
        }

        try{
            Texture texture = new Texture(file);
            texture.setFilter(TextureFilter.linear);

            TextureRegion region = UnitPortrait.trimmedRegion(texture, file);
            cache.put(name, region);
            Log.info("[portrait] 已加载对话框立绘: @ (@)", name, file.path());
            return region;
        }catch(Throwable t){
            Log.err("[portrait] 加载对话框立绘失败: @", name, t);
            missing.add(name);
            return null;
        }
    }

    /** {@code portraits/} 下所有 png 的名字 (不含扩展名), 供逻辑界面选择. */
    public static Seq<String> list(){
        if(listed != null) return listed;

        scan();

        Seq<String> names = new Seq<>();
        for(String name : registered.keys()){
            names.add(name);
        }

        //注册表拿不到时 (反射失败) 再尝试列目录
        if(names.isEmpty()){
            try{
                Fi dir = portraitsDir();

                if(dir != null){
                    for(Fi file : dir.list()){
                        String name = file.name();

                        if(name.toLowerCase(Locale.ROOT).endsWith(".png")){
                            names.add(name.substring(0, name.length() - 4));
                        }
                    }
                }
            }catch(Throwable t){
                Log.err("[portrait] 读取 portraits/ 列表失败", t);
            }
        }

        //仍然为空: 直接遍历模组根 / 模组压缩包
        if(names.isEmpty()){
            LoadedMod mod = Vars.mods.getMod(LibLoad.class);

            if(mod != null){
                try{
                    if(mod.root != null) mod.root.walk(file -> addPng(names, file));
                }catch(Throwable t){
                    Log.err("[portrait] 遍历模组根失败", t);
                }

                //mod.root 可能被解析成压缩包里的内层目录, 这里再直接打开压缩包本身
                if(names.isEmpty() && mod.file != null && !mod.file.isDirectory()){
                    try{
                        new ZipFi(mod.file).walk(file -> addPng(names, file));
                    }catch(Throwable t){
                        Log.err("[portrait] 遍历模组压缩包失败", t);
                    }
                }
            }
        }

        names.sort();
        listed = names;
        Log.info("[portrait] 立绘列表: @ 个 (注册表 @ 个)", names.size, registered.size);
        return names;
    }

    /** 把 portraits/ 下的 png 名字加进列表. */
    private static void addPng(Seq<String> names, Fi file){
        String path = file.path().replace('\\', '/').toLowerCase(Locale.ROOT);

        if(!path.endsWith(".png") || !path.contains("portraits/")) return;

        String name = file.name();
        name = name.substring(0, name.length() - 4);

        if(!names.contains(name)) names.add(name);
    }

    /** 逻辑界面里重新打开面板时刷新列表. */
    public static void invalidate(){
        listed = null;
        scanned = false;
        registered.clear();
    }

    /** 扫一遍模组文件注册表, 收集 portraits/ 下的 png. */
    private static void scan(){
        if(scanned) return;
        scanned = true;

        try{
            //Vars.tree 可能被子类替换, 沿继承链找 files 字段
            Field field = null;
            for(Class<?> type = Vars.tree.getClass(); type != null && field == null; type = type.getSuperclass()){
                try{
                    field = type.getDeclaredField("files");
                }catch(NoSuchFieldException ignored){
                }
            }

            if(field == null){
                Log.err("[portrait] 找不到 FileTree.files 字段, 改用目录列表");
                return;
            }

            field.setAccessible(true);

            Object value = field.get(Vars.tree);
            if(!(value instanceof ObjectMap<?, ?> map)) return;

            for(ObjectMap.Entry<?, ?> entry : map){
                if(!(entry.key instanceof String path) || !(entry.value instanceof Fi file)) continue;

                String normalized = path.replace('\\', '/');
                String lower = normalized.toLowerCase(Locale.ROOT);

                if(!lower.endsWith(".png")) continue;

                int index = lower.lastIndexOf("portraits/");
                if(index < 0) continue;

                String name = normalized.substring(index + "portraits/".length(), normalized.length() - 4);
                if(name.isEmpty() || name.contains("/")) continue;

                registered.put(name, file);
            }
        }catch(Throwable t){
            Log.err("[portrait] 读取模组文件表失败, 改用目录列表", t);
        }
    }

    /** 立绘目录 (反射失败时的兜底). */
    private static @Nullable Fi portraitsDir(){
        LoadedMod mod = Vars.mods.getMod(LibLoad.class);

        if(mod != null && mod.root != null){
            Fi dir = mod.root.child("portraits");
            if(dir.exists()) return dir;
        }

        Fi dir = Vars.tree.get("portraits");
        return dir != null && dir.exists() ? dir : null;
    }
}
