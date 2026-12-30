/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Core;
import arc.graphics.Color;
import arc.graphics.g2d.TextureRegion;
import arc.math.Interp;
import arc.scene.actions.Actions;
import arc.scene.event.ClickListener;
import arc.scene.event.InputEvent;
import arc.scene.event.Touchable;
import arc.scene.style.TextureRegionDrawable;
import arc.scene.ui.Label;
import arc.scene.ui.layout.Cell;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Time;
import mindustry.gen.Tex;
import mindustry.graphics.Pal;
import mindustry.ui.Styles;
import momijiLib.ui.DialogPortrait;

import static mindustry.Vars.headless;
import static mindustry.Vars.ui;

/**
 * 底部对话框覆盖层.
 *
 * <p>面板占屏幕底部三分之一, 只有这块区域接收点击; 其余区域仍然可以和世界交互.</p>
 *
 * <p>第一次出现时淡入 + 从下方滑入 (先快后慢); 最后一个对话框消失时反向淡出滑下.
 * 如果新对话框紧接着旧对话框出现 (同一 tick 衔接), 则不做动画, 直接替换.</p>
 */
public final class MomijiDialog{
    /** 淡入 / 淡出时长 (秒). */
    private static final float IN_TIME = 0.35f, OUT_TIME = 0.25f;
    /** 滑动距离相对面板高度的比例. */
    private static final float SLIDE = 0.6f;
    /** 立绘与背景之间的间距. */
    private static final float PORTRAIT_MARGIN = 16f;

    private static @Nullable WidgetGroup current;
    private static @Nullable WidgetGroup layerView;
    private static @Nullable Object owner;
    private static @Nullable Runnable closeHandler;
    /** 当前对话框的滑动距离. */
    private static float slide;
    /** 已经请求关闭, 但还没确定"后面有没有直接衔接的对话框". */
    private static boolean pendingHide;
    private static boolean fadingOut;

    private MomijiDialog(){
    }

    public static void show(@Nullable Object owner, String text, float typeSpeed,
                            @Nullable String leftPortrait, @Nullable String rightPortrait,
                            @Nullable String title, Runnable onClose){
        if(headless) return;

        //只要还有对话框在显示 (哪怕正在淡出), 都算"直接衔接", 不做动画
        boolean chain = current != null;
        pendingHide = false;

        Core.app.post(() -> {
            Runnable previous = closeHandler;

            try{
                build(owner, text, typeSpeed, leftPortrait, rightPortrait, title, onClose, chain);
            }catch(Throwable t){
                Log.err("[dialog] 创建对话框失败", t);
            }

            //上一个对话框被顶掉: 让它的语句继续执行
            if(previous != null) previous.run();
        });
    }

    private static void build(@Nullable Object owner, String text, float typeSpeed,
                              @Nullable String leftPortrait, @Nullable String rightPortrait,
                              @Nullable String title, Runnable onClose, boolean chain){
        removeNow();

        MomijiDialog.owner = owner;
        closeHandler = onClose;

        float w = Core.graphics.getWidth();
        float screenH = Core.graphics.getHeight();
        float h = screenH / 3f;

        //先算出立绘占用的宽度, 文字要避开它们
        TextureRegion leftRegion = DialogPortrait.region(leftPortrait);
        TextureRegion rightRegion = DialogPortrait.region(rightPortrait);

        float leftW = portraitWidth(leftRegion, w, h);
        float rightW = portraitWidth(rightRegion, w, h);

        float padLeft = Math.max(12f, leftRegion == null ? 0f : leftW + PORTRAIT_MARGIN * 2f + 6f);
        float padRight = Math.max(12f, rightRegion == null ? 0f : rightW + PORTRAIT_MARGIN * 2f + 6f);

        Log.info("[dialog] 屏幕 @x@, 面板高 @, 立绘宽 @/@, 文字留白 @/@", w, screenH, h, leftW, rightW, padLeft, padRight);

        WidgetGroup root = new WidgetGroup();
        root.setFillParent(true);
        root.touchable = Touchable.childrenOnly;

        //立绘和对话框放在同一层, 一起淡入淡出/滑动
        WidgetGroup layer = new WidgetGroup();
        layer.setSize(w, screenH);
        layer.setPosition(0f, 0f);
        //整层不接收点击, 否则会挡住整个屏幕 (只有对话框面板自己可点)
        layer.touchable = Touchable.childrenOnly;

        Table panel = new Table();
        panel.setSize(w, h);
        panel.setPosition(0f, 0f);
        panel.background(Styles.black8);
        panel.touchable = Touchable.enabled;
        panel.top().left();

        //标题: 黄色文字 + 黄色横线, 和原版对话框标题的样式一致
        String header = displayTitle(title);

        if(!header.isEmpty()){
            panel.add(header).color(Pal.accent).expandX().center().padTop(10f);
            panel.row();
            panel.image(Tex.whiteui, Pal.accent).growX().height(3f)
            .padLeft(padLeft).padRight(padRight).padTop(4f).padBottom(4f);
            panel.row();
        }

        //正文: 直接放在面板里, 左右用 Cell 的 padding 让开立绘
        //用 growX 而不是 width: width 在这里没被应用, 长文本会跑出面板
        Cell<Label> cell = panel.add(text).growX().wrap().left().top().expandY()
        .padLeft(padLeft).padRight(padRight).padTop(12f);
        panel.row();

        //底部的"点击继续" (居中)
        panel.add(Core.bundle.get("mjdialog.click", "click to continue"))
        .color(Color.lightGray).expandX().center().padTop(6f).padBottom(12f);

        Label label = cell.get();

        //两帧后打一次实际尺寸, 方便排查"文字不显示"
        Core.app.post(() -> Core.app.post(() -> Log.info(
            "[dialog] 面板 @x@, 文本 @ 字, 标签 @x@",
            panel.getWidth(), panel.getHeight(),
            label.getText().length(), label.getWidth(), label.getHeight())));

        //逐字出现: typeSpeed = 每秒显示多少字, <= 0 表示直接全部显示
        if(typeSpeed > 0f && text.length() > 1){
            float[] shown = {1f};
            label.setText(text.substring(0, 1));

            label.update(() -> {
                if(shown[0] >= text.length()) return;

                shown[0] += Time.delta / 60f * typeSpeed;
                label.setText(text.substring(0, Math.min(text.length(), (int)shown[0])));
            });
        }

        panel.addListener(new ClickListener(){
            @Override
            public void clicked(InputEvent event, float x, float y){
                Runnable handler = closeHandler;
                closeHandler = null;

                //不在这里立刻淡出: 延迟一拍, 如果紧接着还有对话框就会取消淡出
                hide(null);
                if(handler != null) handler.run();
            }
        });

        layer.addChild(panel);

        //左右立绘: 中心对齐对话框上边缘, 背景紧贴屏幕两侧
        addPortrait(layer, leftRegion, true, w, h);
        addPortrait(layer, rightRegion, false, w, h);

        root.addChild(layer);
        ui.hudGroup.addChild(root);

        current = root;
        layerView = layer;
        slide = h * SLIDE;
        fadingOut = false;

        if(chain){
            layer.color.a = 1f;
        }else{
            //由快到慢地滑入 + 淡入
            layer.color.a = 0f;
            layer.moveBy(0f, -slide);
            layer.addAction(Actions.parallel(
                Actions.fadeIn(IN_TIME, Interp.pow3Out),
                Actions.moveBy(0f, slide, IN_TIME, Interp.pow3Out)
            ));
        }
    }

    public static void hide(@Nullable Object owner){
        if(headless) return;
        if(owner != null && owner != MomijiDialog.owner) return;

        //延迟一拍: 如果同一 tick 后面紧跟着新的对话框, show() 会取消这次淡出
        pendingHide = true;

        Core.app.post(() -> {
            if(!pendingHide) return;

            pendingHide = false;
            fadeOutNow();
        });
    }

    /** 是否正有对话框显示. */
    public static boolean visible(){
        return current != null;
    }

    /** 反向动画: 向下滑出 + 淡出. */
    private static void fadeOutNow(){
        if(current == null || fadingOut) return;

        WidgetGroup root = current;
        WidgetGroup layer = layerView;

        if(layer == null){
            removeNow();
            return;
        }

        fadingOut = true;

        layer.clearActions();
        layer.addAction(Actions.sequence(
            Actions.parallel(
                Actions.fadeOut(OUT_TIME, Interp.pow3In),
                Actions.moveBy(0f, -slide, OUT_TIME, Interp.pow3In)
            ),
            //动画结束后再真正移除 (期间可能被新对话框顶掉)
            Actions.run(() -> {
                if(current == root) removeNow();
            })
        ));
    }

    /** 标题显示文本: 下划线还原成空格, null 视为没有标题. */
    private static String displayTitle(@Nullable String title){
        if(title == null || title.isEmpty() || title.equals("null")) return "";
        return title.replace('_', ' ');
    }

    /** 立绘宽度: 高度固定为对话框高度, 按贴图比例算宽度并限制最大占比. */
    private static float portraitWidth(@Nullable TextureRegion region, float w, float dialogH){
        if(region == null) return 0f;

        float imgH = Math.max(1f, dialogH - PORTRAIT_MARGIN * 2f);
        float aspect = region.width / (float)Math.max(1, region.height);
        return Math.max(1f, Math.min(imgH * aspect, w * 0.3f));
    }

    /** 在对话框左侧/右侧加一个立绘 (背景紧贴屏幕边缘, 中心对齐对话框上边缘). */
    private static void addPortrait(WidgetGroup layer, @Nullable TextureRegion region, boolean left, float w, float dialogH){
        if(region == null) return;

        //背景高度 = 对话框高度; 立绘缩放到背景内, 四周留出 margin
        float holderH = dialogH;
        float holderW = portraitWidth(region, w, dialogH) + PORTRAIT_MARGIN * 2f;

        float imgW = Math.max(1f, holderW - PORTRAIT_MARGIN * 2f);
        float imgH = Math.max(1f, holderH - PORTRAIT_MARGIN * 2f);

        float holderX = left ? 0f : w - holderW;
        float holderY = dialogH - holderH / 2f;

        //按钮背景
        Table holder = new Table();
        holder.background(Tex.button);
        holder.setSize(holderW, holderH);
        holder.setPosition(holderX, holderY);
        holder.touchable = Touchable.disabled;
        layer.addChild(holder);

        //立绘: 独立绝对定位, 不参与布局, 尺寸就是内缩后的大小
        Table art = new Table();
        art.background(new TextureRegionDrawable(region));
        art.setSize(imgW, imgH);
        art.setPosition(holderX + PORTRAIT_MARGIN, holderY + PORTRAIT_MARGIN);
        art.touchable = Touchable.disabled;
        layer.addChild(art);
    }

    private static void removeNow(){
        if(current != null){
            current.remove();
        }

        current = null;
        layerView = null;
        closeHandler = null;
        owner = null;
        fadingOut = false;
        pendingHide = false;
    }
}
