package momijiLib.achievement;

import arc.Core;
import arc.audio.AudioBus;
import arc.audio.Sound;
import arc.files.Fi;
import arc.struct.ObjectSet;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import mindustry.Vars;
import mindustry.mod.Mods.LoadedMod;

/** 成就解锁音效: 直接扫描原版/模组 sounds 目录, 不依赖 Sounds 注册表. */
public class AchievementSound{
    public static final String KEY = "mj-ach-sound";
    public static final String HIDDEN_KEY = "mj-ach-hidden-sound";
    public static final String NONE = "none";

    private static @Nullable Sound sound;
    private static String loadedId = "";
    private static boolean warned;

    public static class Entry{
        public final String id;
        public final String label;
        public final Fi file;
        public final boolean vanilla;

        public Entry(String id, String label, Fi file, boolean vanilla){
            this.id = id;
            this.label = label;
            this.file = file;
            this.vanilla = vanilla;
        }
    }

    public static String selected(){
        return selected(KEY);
    }

    public static String selected(String key){
        String id = Core.settings.getString(key, NONE);
        return id == null || id.isEmpty() ? NONE : id;
    }

    public static boolean hasSetting(String key){
        return Core.settings.has(key);
    }

    /** 实际生效值: 显式设置优先, 否则用 achievements.json 里的全局默认. */
    public static String effective(String key, boolean hidden){
        if(Core.settings.has(key)) return selected(key);

        // 暂停菜单等独立设置没有"跟随成就默认"的语义
        if(!KEY.equals(key) && !HIDDEN_KEY.equals(key)) return selected(key);

        String def = hidden ? AchievementRegistry.defaultHiddenSound() : AchievementRegistry.defaultSound();
        return def == null || def.isEmpty() ? NONE : def;
    }

    public static void clearSetting(String key){
        Core.settings.remove(key);
        dispose();
    }

    public static void set(String id){
        set(KEY, id);
    }

    public static void set(String key, String id){
        Core.settings.put(key, id == null ? NONE : id);
        dispose();
    }

    /** 成就解锁时按 JSON 覆盖 / 隐藏默认 / 普通默认 选择音效. */
    public static void playFor(AchievementDef def){
        String id;
        if(def.sound != null && !def.sound.isEmpty()){
            id = def.sound;
        }else{
            id = effective(def.hidden ? HIDDEN_KEY : KEY, def.hidden);
        }
        playId(id);
    }

    /** 试听普通成就音效. */
    public static void play(){
        playId(effective(KEY, false));
    }

    public static void playSetting(String key){
        playId(effective(key, HIDDEN_KEY.equals(key)));
    }

    public static void playId(String id){
        playId(id, null);
    }

    /** 用指定 bus 播放; 传 musicBus 可绕开游戏暂停对 soundBus 的暂停. */
    public static void playId(String id, @Nullable AudioBus bus){
        if(NONE.equals(id) || Core.audio == null) return;

        if(!id.equals(loadedId)){
            dispose();

            Entry entry = find(id);
            if(entry == null){
                if(!warned){
                    warned = true;
                    Log.warn("[achievements] 找不到音效 '@', 已跳过.", id);
                }
                return;
            }

            try{
                sound = Core.audio.newSound(entry.file);
                loadedId = id;
                warned = false;
            }catch(Throwable t){
                Log.warn("[achievements] 加载音效 '@' 失败.", id, t);
                return;
            }
        }

        if(sound != null){
            if(bus != null){
                sound.play(1f, 1f, 0f, false, false, bus);
            }else{
                sound.play();
            }
        }
    }

    public static void dispose(){
        if(sound != null){
            sound.dispose();
            sound = null;
        }
        loadedId = "";
    }

    /** 停止当前缓存音效的所有实例; 暂停音效关闭菜单时用. */
    public static void stop(){
        if(sound != null){
            sound.stop();
        }
    }

    public static @Nullable Entry find(String id){
        if(id == null || NONE.equals(id)) return null;

        Seq<Entry> entries = scan();
        for(Entry entry : entries){
            if(entry.id.equals(id)) return entry;
        }

        // 允许 JSON 里直接写文件名/显示名, 例如 "uiNotify.ogg" 或 "uiNotify"
        for(Entry entry : entries){
            String name = entry.file.name();
            int dot = name.lastIndexOf('.');
            String base = dot > 0 ? name.substring(0, dot) : name;

            if(name.equalsIgnoreCase(id) || base.equalsIgnoreCase(id)) return entry;
        }

        return null;
    }

    /**
     * 模组约定的暂停音效: sounds/pause.ogg 或 .mp3.
     * 优先模组文件, 不拿原版文件覆盖; 多个模组时按加载顺序取第一个.
     */
    public static @Nullable Entry findPauseSound(){
        Seq<Entry> entries = scan();
        String[] names = {"pause", "pauseMenu", "uiPause"};

        for(String name : names){
            for(Entry entry : entries){
                if(entry.vanilla) continue;

                String file = entry.file.name();
                int dot = file.lastIndexOf('.');
                String base = dot > 0 ? file.substring(0, dot) : file;
                if(base.equalsIgnoreCase(name)) return entry;
            }
        }

        return null;
    }

    /** 扫描原版 + 所有模组的 sounds/ 目录. */
    public static Seq<Entry> scan(){
        Seq<Entry> out = new Seq<>();
        ObjectSet<String> seen = new ObjectSet<>();

        collect(Vars.tree.get("sounds"), "", "v:", null, out, seen);

        if(Vars.mods != null){
            for(LoadedMod mod : Vars.mods.list()){
                if(!mod.enabled()) continue;

                String owner = mod.meta == null ? mod.name : mod.meta.name;
                String idPrefix = "m:" + mod.name + ":";

                collect(mod.root.child("sounds"), "", idPrefix, owner, out, seen);
                // 少数模组会把资源放在 assets/sounds 下
                collect(mod.root.child("assets").child("sounds"), "", idPrefix + "assets:", owner, out, seen);
            }
        }

        out.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
        return out;
    }

    private static void collect(Fi dir, String prefix, String idPrefix, @Nullable String owner, Seq<Entry> out, ObjectSet<String> seen){
        if(dir == null) return;

        try{
            if(!dir.exists() || !dir.isDirectory()) return;

            for(Fi file : dir.list()){
                if(file.isDirectory()){
                    collect(file, prefix + file.name() + "/", idPrefix, owner, out, seen);
                    continue;
                }

                String name = file.name();
                String lower = name.toLowerCase();
                if(!lower.endsWith(".ogg") && !lower.endsWith(".mp3")) continue;

                String id = idPrefix + prefix + name;
                if(!seen.add(id)) continue;

                int dot = name.lastIndexOf('.');
                String base = dot > 0 ? name.substring(0, dot) : name;
                String label = (owner == null ? "" : owner + " / ") + base;

                out.add(new Entry(id, label, file, owner == null));
            }
        }catch(Throwable t){
            Log.warn("[achievements] 扫描音效目录失败: @", dir, t);
        }
    }
}
