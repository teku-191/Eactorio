/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

/**
 * 单位立绘的状态配置, 对应 {@code content/portraits/<单位名>.json}。<p>
 * 所有字段都可以不写, 不写就用这里的默认值; 把 {@code lowHealthPercent}、
 * {@code idleSeconds} 设成 0, 或把某个后缀设为空串, 就可以关掉对应的状态。<p>
 * 贴图命名 ({@code sprites/portraits/}):<p>
 * 默认图: {@code <单位名>.png}<br>
 * 状态图: {@code <单位名>-<状态后缀>.png}<br>
 * 变体图: {@code <单位名>-<变体名>[-<状态后缀>].png}
 */
public class PortraitConfig{
    /** 生命值低于该百分比时换成"受伤"贴图; 0 = 关闭 */
    public float lowHealthPercent = 35f;
    /** 静止多少秒后换成"待机"贴图; 0 = 关闭 */
    public float idleSeconds = 5f;
    /** 开火后贴图保持"攻击"状态的秒数 (避免一帧一闪) */
    public float attackHoldSeconds = 0.25f;
    /** 判定"静止"的位移阈值 (格) */
    public float idleMoveThreshold = 0.25f;

    /** 各状态贴图的后缀; 空串表示关闭该状态 */
    public String lowHealthSuffix = "hurt";
    public String idleSuffix = "idle";
    public String attackSuffix = "attack";
    public String miningSuffix = "mining";
    public String buildingSuffix = "building";
    /** 默认状态下被点击时用的贴图后缀 */
    public String clickSuffix = "click";
    /** 待机状态下被点击时用的贴图后缀 */
    public String clickIdleSuffix = "click-idle";
    /** 被点击后保持该贴图的秒数; 0 = 关闭 */
    public float clickDuration = 1f;

    /**
     * 额外变体名列表, 双击立绘循环切换。<p>
     * 例如填 {@code ["chibi"]} 时, 变体图是 {@code <单位名>-chibi.png} /
     * {@code <单位名>-chibi-hurt.png} 等; 默认图 (第 0 个变体) 始终是 {@code <单位名>.png}。
     */
    public String[] variants = {};

    //================ 立绘上方的文字 ================

    /** 掉血后保持"受伤"状态(只影响文字)的秒数 */
    public float damagedHoldSeconds = 3f;

    /** 各状态的候选句子; 数组为空表示该状态不显示文字 */
    public String[] switchTexts = {};
    public String[] attackTexts = {};
    public String[] lowHealthTexts = {};
    public String[] damagedTexts = {};
    public String[] miningTexts = {};
    public String[] buildingTexts = {};
    public String[] idleTexts = {};
    public String[] clickTexts = {};
    public String[] clickIdleTexts = {};
    public String[] pickupTexts = {};

    /** 各状态文字的抖动幅度 (像素); 0 = 不抖 */
    public float switchShake = 0f;
    public float attackShake = 0f;
    public float lowHealthShake = 3f;
    public float damagedShake = 3f;
    public float miningShake = 0f;
    public float buildingShake = 0f;
    public float idleShake = 0f;
    public float clickShake = 0f;
    public float clickIdleShake = 0f;
    public float pickupShake = 0f;
}
