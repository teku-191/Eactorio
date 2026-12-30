package momijiLib.achievement;

import arc.Core;
import arc.files.Fi;
import arc.struct.ObjectSet;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.mod.Mods.LoadedMod;
import momijiLib.ui.AchievementMenu;
import rhino.BaseFunction;
import rhino.Context;
import rhino.Scriptable;
import rhino.Undefined;

import java.util.Locale;

/**
 * 作弊检测状态.
 *
 * <p>只检查当前已启用的模组名/显示名。发现作弊模组时记录其文件名;
 * 之后即使模组被禁用/取消加载，只要模组文件夹里仍有同名文件，就保留
 * 作弊者成就（但恢复正常成就判定）；文件删除后彻底恢复。</p>
 */
public final class AntiCheat{
    public static final String CHEATER_ID = "pitifulCheater";

    private static final String STORED_KEY = "mj-ach-cheater-files";
    /** 只用于清理旧版本遗留。 */
    private static final String LEGACY_ACTIVE_KEY = "mj-ach-cheater-active";
    private static final String LEGACY_EXEMPT_KEY = "mj-ach-cheater-exempt";

    private static final ObjectSet<String> storedFiles = new ObjectSet<>();

    private static boolean active;
    private static boolean locked;
    private static boolean consoleInstalled;
    /** 控制台解除只对当前进程有效, 重启自动失效. */
    private static boolean exempt;

    /**
     * 上次扫描时的"已启用模组列表"指纹.
     *
     * <p>{@link #detect()} 会在每次 WorldLoad / Reset 时被调用, 但模组集合在一次进程里
     * 不会变(装/卸模组都要重启). 所以只有指纹变化时才真正重扫, 避免重复遍历模组、
     * 读磁盘记录文件以及刷日志.</p>
     */
    private static @Nullable String lastScanSignature;

    private AntiCheat(){
    }

    public static boolean active(){
        return active;
    }

    public static boolean locked(){
        return locked;
    }

    public static boolean isCheater(String id){
        return CHEATER_ID.equals(id);
    }

    /** 已启用模组 + 其文件名的指纹; 用于判断"要不要重新扫". */
    private static String scanSignature(){
        if(Vars.mods == null) return "";

        StringBuilder sb = new StringBuilder();
        for(LoadedMod mod : Vars.mods.list()){
            if(mod == null || !mod.enabled()) continue;

            sb.append(mod.name).append('|');
            if(mod.file != null) sb.append(mod.file.name());
            sb.append('\n');
        }
        return sb.toString();
    }

    /** 重新扫描已启用模组, 并用记录的文件名检查模组目录. */
    public static void detect(){
        // 模组集合没变就跳过: 换图/重开会反复调用这里, 但结果只取决于已启用模组
        String signature = scanSignature();
        if(lastScanSignature != null && lastScanSignature.equals(signature)){
            return;
        }
        lastScanSignature = signature;

        // 清理旧版本遗留的持久状态
        Core.settings.remove(LEGACY_ACTIVE_KEY);
        Core.settings.remove(LEGACY_EXEMPT_KEY);

        loadStored();

        ObjectSet<String> current = new ObjectSet<>();
        if(Vars.mods != null){
            for(LoadedMod mod : Vars.mods.list()){
                if(!mod.enabled()) continue;

                String matched = cheatField(mod);
                if(matched != null){
                    current.add(fileName(mod));
                    current.add(mod.name);
                    Log.warn("[achievements] anti-cheat match: @=@ (mod=@, file=@)",
                        matched, cheatValue(mod, matched), mod.name, fileName(mod));
                }
            }
        }

        boolean loaded = !current.isEmpty();
        if(loaded){
            storedFiles.addAll(current);
            saveStored();
        }

        boolean filesPresent = hasStoredFile();

        if(exempt){
            active = false;
            locked = false;
            AchievementRegistry.removeCheaterIfPresent();
        }else if(loaded){
            active = true;
            locked = true;
            AchievementRegistry.forceCheaterIfPresent();
        }else if(filesPresent){
            // 模组禁用/卸载但文件还在: 保留作弊者成就, 普通成就恢复
            active = true;
            locked = false;
            AchievementRegistry.forceCheaterIfPresent();
        }else{
            active = false;
            locked = false;
            storedFiles.clear();
            saveStored();
            AchievementRegistry.removeCheaterIfPresent();
        }

        Log.info("[achievements] anti-cheat: loaded=@ files=@ active=@ locked=@ exempt=@ stored=@",
            loaded, filesPresent, active, locked, exempt, storedFiles.size);

        AchievementMenu.refreshLabels();
    }

    /** 控制台解除指令调用; 只对当前进程有效. */
    public static void unlock(){
        exempt = true;
        active = false;
        locked = false;

        AchievementRegistry.removeCheaterIfPresent();
        AchievementMenu.refreshLabels();
    }

    /** 在脚本控制台里注册一个不展示的函数. */
    public static void installConsole(){
        if(consoleInstalled || Vars.mods == null || Vars.mods.getScripts() == null) return;

        try{
            Scriptable scope = Vars.mods.getScripts().scope;
            if(scope == null) return;

            // 直接把 Java 函数放进脚本全局作用域, 不依赖 Packages/Java 沙箱
            BaseFunction unlock = new BaseFunction(){
                @Override
                public Object call(Context cx, Scriptable callScope, Scriptable thisObj, Object[] args){
                    AntiCheat.unlock();
                    return Undefined.instance;
                }
            };

            // 函数名不写进任何文档
            scope.put("mjAbsolve", scope, unlock);
            consoleInstalled = true;
        }catch(Throwable t){
            Log.warn("[achievements] 控制台解除入口注册失败.");
        }
    }

    private static void loadStored(){
        storedFiles.clear();

        ObjectSet<String> saved = Core.settings.getJson(STORED_KEY, ObjectSet.class, String.class, ObjectSet::new);
        if(saved != null) storedFiles.addAll(saved);
    }

    private static void saveStored(){
        Core.settings.putJson(STORED_KEY, String.class, storedFiles);
    }

    /** 记录的文件名是否仍存在于已加载/禁用模组或模组目录中. */
    private static boolean hasStoredFile(){
        if(storedFiles.isEmpty()) return false;

        if(Vars.mods != null){
            for(LoadedMod mod : Vars.mods.list()){
                if(storedFiles.contains(fileName(mod)) || storedFiles.contains(mod.name)){
                    return true;
                }
            }
        }

        Fi dir = Vars.modDirectory;
        if(dir == null) return false;

        try{
            return scan(dir);
        }catch(Throwable t){
            Log.warn("[achievements] 扫描模组目录失败.");
            return false;
        }
    }

    private static boolean scan(Fi fi){
        if(fi == null) return false;
        if(storedFiles.contains(fi.name())) return true;

        if(fi.isDirectory()){
            for(Fi child : fi.list()){
                if(scan(child)) return true;
            }
        }
        return false;
    }

    private static String fileName(LoadedMod mod){
        if(mod.file != null && mod.file.name() != null) return mod.file.name();
        return mod.name;
    }

    private static String cheatField(LoadedMod mod){
        if(isCheatName(mod.name)) return "name";
        if(mod.meta == null) return null;

        if(isCheatName(mod.meta.name)) return "meta.name";
        if(isCheatName(mod.meta.internalName)) return "internalName";
        if(isCheatName(mod.meta.displayName)) return "displayName";
        return null;
    }

    private static String cheatValue(LoadedMod mod, String field){
        return switch(field){
            case "name" -> mod.name;
            case "meta.name" -> mod.meta == null ? null : mod.meta.name;
            case "internalName" -> mod.meta == null ? null : mod.meta.internalName;
            case "displayName" -> mod.meta == null ? null : mod.meta.displayName;
            default -> null;
        };
    }

    private static boolean isCheatName(String value){
        if(value == null) return false;
        String name = value.toLowerCase(Locale.ROOT);
        return name.contains("cheat") || name.contains("作弊");
    }
}
