package momijiLib.achievement;

import arc.Core;
import arc.struct.Seq;
import arc.util.Nullable;
import arc.util.serialization.Jval;

/** 一条成就的静态定义 + 解锁状态. */
public class AchievementDef{

    /** 内部唯一 id；其它模组的成就带 "<mod>:" 前缀. */
    public final String id;
    /** JSON 里写的原始 id；用于本地化 key 和来源展示. */
    public final String jsonId;
    /** 其它模组的显示名; 本模组为 null. */
    public final @Nullable String sourceName;
    /** 其它模组的内部名; 本模组为 null. */
    public final @Nullable String sourceModName;
    /** 计数器/内联触发器的命名空间前缀; 本模组为空. */
    public final String counterPrefix;
    /** JSON 里写的名字, 同时是本地化查找键. */
    public final String name;
    /** 可选: 覆盖本地化查找键. */
    public final @Nullable String nameKey;
    public final @Nullable String description;
    public final @Nullable String descriptionKey;
    /** 介绍下方的补充说明. */
    public final @Nullable String details;
    public final @Nullable String detailsKey;
    public final @Nullable String icon;
    /** 单条成就的解锁音效覆盖 (音效 id); null = 用普通/隐藏默认. */
    public final @Nullable String sound;
    public final boolean hidden;

    /** 目标值; {@link #allGoal} 为真时忽略. */
    public final int goal;
    /** goal 写成 "all": 要求选择器匹配到的全部候选都满足. */
    public final boolean allGoal;
    /** distinct 模式下要求包含的固定值. */
    public final @Nullable Seq<String> require;

    public final @Nullable AchievementCounter counter;
    /** 成就级复合条件 (all/any/not); 与 counter 二选一. */
    public final @Nullable Jval composite;
    /** 有序序列节点 (sequence 数组); 与 counter/composite 三选一. */
    public final @Nullable Jval sequence;
    public final int sequenceSteps;
    /** 相邻两步允许的最大间隔(tick); 0 = 不限时. */
    public final int sequenceWindow;

    /** 当前进行到第几步 (0 开始). */
    public int sequenceStage;
    public float sequenceStageTime;

    public boolean unlocked;

    /** goal:"all" 的候选集快照（会话级）. */
    public @Nullable Seq<String> candidates;

    public AchievementDef(String id, String jsonId, @Nullable String sourceName, @Nullable String sourceModName, String counterPrefix,
                          String name, @Nullable String nameKey, @Nullable String description,
                          @Nullable String descriptionKey, @Nullable String details, @Nullable String detailsKey,
                          @Nullable String icon, @Nullable String sound, boolean hidden,
                          int goal, boolean allGoal, @Nullable Seq<String> require,
                          @Nullable AchievementCounter counter, @Nullable Jval composite,
                          @Nullable Jval sequence, int sequenceSteps, int sequenceWindow){
        this.id = id;
        this.jsonId = jsonId;
        this.sourceName = sourceName;
        this.sourceModName = sourceModName;
        this.counterPrefix = counterPrefix;
        this.name = name;
        this.nameKey = nameKey;
        this.description = description;
        this.descriptionKey = descriptionKey;
        this.details = details;
        this.detailsKey = detailsKey;
        this.icon = icon;
        this.sound = sound;
        this.hidden = hidden;
        this.goal = goal;
        this.allGoal = allGoal;
        this.require = require;
        this.counter = counter;
        this.composite = composite;
        this.sequence = sequence;
        this.sequenceSteps = sequenceSteps;
        this.sequenceWindow = sequenceWindow;
    }

    public String displayName(){
        if(nameKey != null){
            String out = Core.bundle.getOrNull(nameKey);
            if(out != null) return out;
        }

        // 推荐: 每个成就按 id 提供本地化
        String out = Core.bundle.getOrNull("mj.achievement." + localizationId() + ".name");
        if(out != null) return out;

        out = Core.bundle.getOrNull(name);
        return out == null ? name : out;
    }

    public String displayDescription(){
        return localize(descriptionKey, description, ".description");
    }

    public String displayDetails(){
        return localize(detailsKey, details, ".details");
    }

    private String localizationId(){
        return sourceModName == null ? jsonId : sourceModName + "." + jsonId;
    }

    /**
     * 查询顺序: 显式 key -> "mj.achievement.<id><suffix>" -> "<name><suffix>" -> 旧版文本 key -> 原文.
     */
    private String localize(@Nullable String explicitKey, @Nullable String raw, String suffix){
        if(explicitKey != null){
            String out = Core.bundle.getOrNull(explicitKey);
            if(out != null) return out;
        }

        String idKey = "mj.achievement." + localizationId() + suffix;
        String out = Core.bundle.getOrNull(idKey);
        if(out != null) return out;

        if(raw == null) return "";

        String derived = name + suffix;
        out = Core.bundle.getOrNull(derived);
        if(out != null) return out;

        // 兼容旧行为: description / details 的文本本身也是 key
        if(!derived.equals(raw)){
            out = Core.bundle.getOrNull(raw);
            if(out != null) return out;
        }

        return raw;
    }
}
