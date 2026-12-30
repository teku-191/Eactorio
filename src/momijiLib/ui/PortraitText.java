/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.scene.ui.Label;
import arc.util.Align;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.game.EventType.ClientLoadEvent;
import mindustry.ui.Styles;

/**
 * 立绘上方的状态文字。<p>
 * 只有状态**发生变化**时才会重新抽取句子; 新文字直接顶掉旧文字, 不会重叠。<p>
 * {@code switch} / {@code pickup} 属于"一次性"文字: 开始后即使当前状态已经变回没有文字的状态,
 * 也会把它播完 (否则它们只存在一帧就消失)。
 */
public class PortraitText{
    public static final String settingEnabled = "portrait-text-enabled";
    public static final String settingUnit = "portrait-text-unit";

    /** 每字秒数的默认值 (百分比), 100 = 1 秒/字 */
    public static int defaultUnit = 100;
    public static int minUnit = 10, maxUnit = 200;

    protected static Label label;
    /** 当前文字对应的状态 key (结束时不重置, 避免同一状态反复重播) */
    protected static String lastKey;
    protected static String currentText;
    protected static float timer, total, shakeAmount;
    /** 当前显示的是一次性文字 (切换单位 / 拾取载荷) */
    protected static boolean oneShot;

    public static void init(){
        Events.on(ClientLoadEvent.class, e -> {
            if(label != null || Vars.ui == null || Vars.ui.hudGroup == null) return;

            label = new Label("", Styles.outlineLabel);
            label.setAlignment(Align.center);
            label.setWrap(true);
            label.visible = false;
            Vars.ui.hudGroup.addChild(label);

            Log.info("[portrait] 文字标签已创建");
        });
    }

    /** 彻底清空 (关闭开关时用) */
    public static void clearAll(){
        if(label != null) label.visible = false;
        currentText = null;
        lastKey = null;
        oneShot = false;
    }

    protected static boolean isOneShot(String key){
        return "switch".equals(key) || "pickup".equals(key);
    }

    protected static void start(String key, String[] pool, float shake){
        float unit = Core.settings.getInt(settingUnit, defaultUnit) / 100f;
        String text = pool[Mathf.random(pool.length - 1)];

        lastKey = key;
        currentText = text;
        total = Math.max(0.05f, text.length() * unit);
        timer = total;
        shakeAmount = shake;
        oneShot = isOneShot(key);

        label.setText(text);
        label.visible = true;

        Log.info("[portrait] 文字: @ (@s, @字)", key, Math.round(total * 10f) / 10f, text.length());
    }

    /** 播完/被顶掉: 隐藏但保留 lastKey */
    protected static void finish(){
        if(label != null) label.visible = false;
        currentText = null;
    }

    /**
     * 每帧更新一次。
     *
     * @param key   当前状态 key, null 表示默认状态
     * @param pool  该状态的候选句子
     * @param shake 抖动幅度 (像素)
     * @param delta 本帧耗时 (秒)
     * @param force true 时即使状态没变也强制重播 (切换单位/拾取这类一次性文字)
     */
    public static void update(String key, String[] pool, float shake, float delta,
                              float centerX, float topY, float width, boolean force){
        if(label == null) return;

        if(!Core.settings.getBool(settingEnabled, true)){
            clearAll();
            return;
        }

        boolean hasPool = pool != null && pool.length > 0;
        boolean oneShotPlaying = oneShot && currentText != null && timer > 0f;

        if(hasPool){
            if(force || lastKey == null || !lastKey.equals(key)){
                start(key, pool, shake);
            }
        }else if(!oneShotPlaying){
            //当前状态没有文字, 也没有一次性文字在播 -> 收起来
            if(currentText != null) finish();
            lastKey = key;
        }

        if(currentText == null) return;

        timer -= delta;

        if(timer <= 0f){
            finish();
            return;
        }

        //淡入淡出
        float elapsed = total - timer;
        float alpha = Math.min(1f, elapsed / 0.15f) * Math.min(1f, timer / 0.25f);
        label.color.a = Mathf.clamp(alpha);

        //抖动
        float ox = 0f, oy = 0f;
        if(shakeAmount > 0f){
            ox = Mathf.sin(Time.time * 1.7f) * shakeAmount;
            oy = Mathf.cos(Time.time * 2.3f) * shakeAmount;
        }

        float w = Math.max(width * 1.6f, 220f);
        label.setBounds(centerX + ox - w / 2f, topY + 8f + oy, w, 64f);
    }
}
