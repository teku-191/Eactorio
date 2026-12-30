package momijiLib.planet;

import arc.files.Fi;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.mod.Mods;

/**
 * 遍历所有模组的 {@code content/planets/*.json}, 供"把配置写进星球 JSON 本体"的功能复用.
 *
 * <p>几个要点, 都是踩过的坑:</p>
 * <ul>
 *     <li>路径必须<b>分两次 child()</b>: {@code mod.root.child("content").child("planets")}.
 *     ZipFi(jar 模组, 手机上就是这种)不认 {@code "content/planets"} 这种一次性复合路径;</li>
 *     <li>星球的内容名固定是 <b>{@code <模组内部名>-<文件名去扩展名>}</b>
 *     ({@code ContentParser} 里是 {@code new Planet(mod + "-" + name, ...)});</li>
 *     <li>原版解析器 {@code ignoreUnknownFields = true}, 所以自定义段不会让内容解析报错,
 *     只会打一条 {@code Unknown field 'xxx'} 的警告.</li>
 * </ul>
 *
 * @since 2026-11-23
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetJsonScan{
    public static final String FOLDER = "planets";

    /** 单个星球 JSON 的回调. */
    public interface Visitor{
        /**
         * @param mod        所属模组
         * @param file       JSON 文件
         * @param planetName 该文件对应的内容名
         * @param value      解析后的 JSON 对象
         */
        void visit(Mods.LoadedMod mod, Fi file, String planetName, Jval value);
    }

    private PlanetJsonScan(){
    }

    /** 遍历所有可读的星球 JSON; 单个文件出错只打日志, 不影响其它文件. */
    public static void forEach(Visitor visitor){
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            Fi contentRoot = mod.root.child("content");
            if(!contentRoot.exists()) continue;

            Fi dir = contentRoot.child(FOLDER);
            if(!dir.exists()) continue;

            for(Fi file : dir.findAll(f -> f.extEquals("json"))){
                Jval value;

                try{
                    value = read(file);
                }catch(Throwable t){
                    Log.err("[planet-json] 读取 '@' 失败, 已跳过.", file.name());
                    Log.err(t);
                    continue;
                }

                if(value == null || !value.isObject()) continue;

                try{
                    visitor.visit(mod, file, planetName(mod, file), value);
                }catch(Throwable t){
                    Log.err("[planet-json] 处理 '@' 失败, 已跳过.", file.name());
                    Log.err(t);
                }
            }
        }
    }

    /** 星球 JSON 对应的内容名. */
    public static String planetName(Mods.LoadedMod mod, Fi file){
        return mod.name + "-" + file.nameWithoutExtension();
    }

    /** 读 JSON, 顺手去掉记事本可能写进来的 BOM. */
    public static @Nullable Jval read(Fi file){
        String text = file.readString("UTF-8");
        if(text.startsWith("\uFEFF")) text = text.substring(1);
        return Jval.read(text);
    }
}
