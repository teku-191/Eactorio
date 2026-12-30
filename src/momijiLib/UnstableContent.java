/* 作者: teku191, deepseek-flash */
package momijiLib;

import arc.Core;
import arc.struct.ObjectMap;
import arc.util.Log;
import arc.util.serialization.JsonValue;
import mindustry.Vars;
import mindustry.mod.ContentParser;
import mindustry.mod.Mods;
import mindustry.world.meta.BuildVisibility;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;

/**
 * "不稳定的开发内容"支持。<p>
 * 目标是让 JSON 里直接写原版字段就用上开关：
 * <pre>
 * "buildVisibility": "unstable"
 * </pre>
 * 原版 {@code ContentParser} 解析 BuildVisibility 时按名字反射找静态字段, 静态字段没法从外部添加,
 * 所以这里把 {@code classParsers} 里负责 BuildVisibility 的那个解析器换成自己的实现,
 * 只额外认 {@code unstable} 一个取值, 其余取值仍按原版方式解析。<p>
 * 解析器接口是私有的, 只能通过动态代理实现; 替换失败会退回 {@code "unstable": true} 的写法。
 */
public class UnstableContent{
    /** 设置项名字 (开发者选项里的开关) */
    public static final String setting = "unstable-content";
    /** JSON 里 buildVisibility 可用的自定义取值 */
    public static final String jsonName = "unstable";

    /** 由设置项驱动的可见性: 开关关闭时 isHidden() 为 true, 建造菜单/蓝图/载荷选择都会隐藏 */
    public static final BuildVisibility visibility = new BuildVisibility(UnstableContent::enabled);

    /**
     * 是否生效。<p>
     * 多人游戏锁定逻辑暂时停用: 恢复时把下面两行换回被注释的那一行即可。
     */
    public static boolean enabled(){
        //return !Vars.net.client() && Core.settings.getBool(setting, false);
        return Core.settings.getBool(setting, false);
    }

    private static boolean installed;

    /** 把内容解析器里的 BuildVisibility 分支换成能识别自定义取值的版本; 可重复调用 */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void install(){
        if(installed) return;

        try{
            Field parserField = Mods.class.getDeclaredField("parser");
            parserField.setAccessible(true);
            ContentParser parser = (ContentParser)parserField.get(Vars.mods);

            Field mapField = ContentParser.class.getDeclaredField("classParsers");
            mapField.setAccessible(true);
            ObjectMap<Class<?>, Object> map = (ObjectMap<Class<?>, Object>)mapField.get(parser);

            Object original = map.get(BuildVisibility.class);
            if(original == null) throw new IllegalStateException("找不到 BuildVisibility 的解析器");

            Class<?> parserType = null;
            for(Class<?> type : original.getClass().getInterfaces()){
                if(type.getSimpleName().equals("FieldParser")){
                    parserType = type;
                    break;
                }
            }
            if(parserType == null) throw new IllegalStateException("找不到 FieldParser 接口");

            Object replacement = Proxy.newProxyInstance(parserType.getClassLoader(), new Class<?>[]{parserType}, (proxy, method, args) -> {
                if(method.getName().equals("parse") && args != null && args.length == 2){
                    JsonValue data = (JsonValue)args[1];
                    String name = data == null ? "" : data.asString();

                    if(jsonName.equals(name)){
                        return visibility;
                    }

                    if(MenuVisibility.jsonName.equals(name)){
                        return MenuVisibility.visibility;
                    }

                    //其余取值保持原版行为: 按名字找 BuildVisibility 的静态字段
                    try{
                        return BuildVisibility.class.getField(name).get(null);
                    }catch(NoSuchFieldException e){
                        throw new IllegalArgumentException("No such BuildVisibility: '" + name + "'");
                    }
                }

                return switch(method.getName()){
                    case "toString" -> "UnstableBuildVisibilityParser";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                };
            });

            map.put(BuildVisibility.class, replacement);
            installed = true;
            Log.info("已注册 buildVisibility 自定义取值: '@', '@'", jsonName, MenuVisibility.jsonName);
        }catch(Throwable t){
            Log.err("注册 buildVisibility 自定义取值失败, 可改用 \"unstable\": true 的写法", t);
        }
    }
}
