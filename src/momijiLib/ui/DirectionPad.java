/* 作者: teku191, deepseek-flash */
package momijiLib.ui;

import arc.Core;
import arc.Events;
import arc.input.KeyCode;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.event.Touchable;
import arc.scene.style.Drawable;
import arc.scene.ui.Image;
import arc.scene.ui.ImageButton;
import arc.scene.ui.layout.Table;
import arc.scene.ui.layout.WidgetGroup;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import mindustry.Vars;
import mindustry.core.World;
import mindustry.entities.units.BuildPlan;
import mindustry.game.EventType.Trigger;
import mindustry.gen.Icon;
import mindustry.input.InputHandler;
import mindustry.input.MobileInput;
import mindustry.ui.Styles;
import mindustry.ui.fragments.PlacementFragment;
import mindustry.world.Block;

import java.lang.reflect.Field;

/**
 * 游戏内 2x2 建筑朝向按钮.
 *
 * <p>紧贴原版右侧建造选择栏的左边缘, 并贴屏幕底部; 单个按钮 50px,
 * 与右侧选择栏底部的分类按钮同尺寸. 点击只修改放置旋转, 与原版移动端
 * 旋转按钮一致.</p>
 */
public final class DirectionPad{
    private static final float BUTTON_SIZE = 100f;
    private static final float PAD_WIDTH = BUTTON_SIZE * 3f;
    /** 图标也按同样比例放大, 否则透明按钮只会显示原来 32px 的箭头. */
    private static final float ICON_SCALE = 2f;

    public static final String EDIT_SETTING = "mj-direction-edit";
    public static final String SHOW_SETTING = "mj-direction-show";
    public static final String SCALE_SETTING = "mj-direction-scale";
    public static final String LONG_PRESS_SETTING = "mj-direction-long-rotate-all";
    private static final String OFFSET_X_KEY = "mj-direction-offset-x";
    private static final String OFFSET_Y_KEY = "mj-direction-offset-y";
    private static final long LONG_PRESS_MS = 1000L;

    private static boolean installed;
    private static Field barField;
    private static boolean warnReflection;
    private static boolean loggedBar;
    private static boolean editMode;
    private static float offsetX;
    private static float offsetY;
    private static WidgetGroup pad;
    private static boolean dragging;
    private static float dragStartStageX, dragStartStageY;
    private static float dragStartX, dragStartY;
    private static boolean brushMode;
    private static int lastBrushX = Integer.MIN_VALUE;
    private static int lastBrushY = Integer.MIN_VALUE;
    private static int brushDirection = -1;

    private DirectionPad(){
    }

    public static void install(){
        // 只有移动端需要这套朝向按钮; 桌面端有键盘快捷键.
        if(!Vars.mobile) return;
        if(installed || Vars.ui == null || Vars.ui.hudGroup == null) return;
        installed = true;

        WidgetGroup pad = new WidgetGroup();
        DirectionPad.pad = pad;
        pad.touchable = Touchable.childrenOnly;
        pad.setSize(PAD_WIDTH, BUTTON_SIZE * 2f);
        pad.setOrigin(0f, 0f);
        pad.setTransform(true);

        editMode = Core.settings.getBool(EDIT_SETTING, false);
        offsetX = Core.settings.getFloat(OFFSET_X_KEY, 0f);
        offsetY = Core.settings.getFloat(OFFSET_Y_KEY, 0f);

        Image bg = new Image(Styles.black6);
        bg.touchable = Touchable.disabled;
        bg.setSize(PAD_WIDTH, BUTTON_SIZE * 2f);
        pad.addChild(bg);

        addBrushButton(pad, 0f, BUTTON_SIZE / 2f);

        // 顺序: 上、下、左、右 (从左到右, 从上到下)
        addButton(pad, Icon.up, BUTTON_SIZE, BUTTON_SIZE, 1);
        addButton(pad, Icon.down, BUTTON_SIZE * 2f, BUTTON_SIZE, 3);
        addButton(pad, Icon.left, BUTTON_SIZE, 0f, 2);
        addButton(pad, Icon.right, BUTTON_SIZE * 2f, 0f, 0);

        pad.visible(() -> Vars.mobile
            && Vars.state != null && Vars.state.isGame()
            && Vars.ui != null && Vars.ui.hudfrag != null && Vars.ui.hudfrag.shown()
            && Core.settings.getBool(SHOW_SETTING, true));

        // 直接放到场景根节点, 每帧用绝对坐标定位; 不经过 Cell/padding/父布局.
        pad.update(() -> {
            if(Core.scene == null) return;

            float scale = currentScale();
            pad.setScale(scale);
            pad.setOrigin(0f, 0f);

            float defaultX = defaultX();
            float width = pad.getWidth() * scale;
            float height = pad.getHeight() * scale;
            float x = Mathf.clamp(defaultX + offsetX, 0f, Math.max(0f, Core.scene.getWidth() - width));
            float y = Mathf.clamp(offsetY, 0f, Math.max(0f, Core.scene.getHeight() - height));
            pad.setPosition(x, y);
        });

        pad.addCaptureListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(!editMode) return false;

                dragging = true;
                dragStartStageX = event.stageX;
                dragStartStageY = event.stageY;
                dragStartX = pad.x;
                dragStartY = pad.y;
                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer){
                if(!dragging || Core.scene == null) return;

                float newX = Mathf.clamp(dragStartX + event.stageX - dragStartStageX,
                    0f, Math.max(0f, Core.scene.getWidth() - pad.getWidth() * pad.scaleX));
                float newY = Mathf.clamp(dragStartY + event.stageY - dragStartStageY,
                    0f, Math.max(0f, Core.scene.getHeight() - pad.getHeight() * pad.scaleY));

                pad.setPosition(newX, newY);
                offsetX = newX - defaultX();
                offsetY = newY;
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                if(!dragging) return;

                dragging = false;
                Core.settings.put(OFFSET_X_KEY, offsetX);
                Core.settings.put(OFFSET_Y_KEY, offsetY);
                Core.settings.forceSave();
            }
        });

        Core.scene.root.addChild(pad);

        Events.run(Trigger.update, DirectionPad::updateBrush);
        Events.run(Trigger.draw, DirectionPad::hideLinePreview);
    }

    private static void addBrushButton(WidgetGroup parent, float x, float y){
        ImageButton button = new ImageButton(Icon.pencil, Styles.clearTogglei);
        button.resizeImage(Icon.pencil.imageSize() * ICON_SCALE);
        button.setSize(BUTTON_SIZE, BUTTON_SIZE);
        button.setPosition(x, y);
        button.clicked(() -> {
            brushMode = !brushMode;
            if(!brushMode && Vars.control != null && Vars.control.input != null){
                Vars.control.input.linePlans.clear();
            }
        });
        button.update(() -> button.setChecked(brushMode));
        parent.addChild(button);
    }

    private static void updateBrush(){
        if(!(Vars.control.input instanceof MobileInput mobile) || !mobile.lineMode
            || mobile.block == null || !mobile.isPlacing() || !brushMode
            || !Core.input.isTouched()){
            resetBrushTracking();
            return;
        }

        int x = World.toTile(Core.input.mouseWorldX());
        int y = World.toTile(Core.input.mouseWorldY());

        if(lastBrushX == Integer.MIN_VALUE){
            brushDirection = -1;
            addBrushPlan(mobile, x, y, mobile.rotation);
        }else if(lastBrushX != x || lastBrushY != y){
            addGridPath(mobile, lastBrushX, lastBrushY, x, y);
        }

        lastBrushX = x;
        lastBrushY = y;
    }

    /** 生成四邻接阶梯路径, 每个计划朝向路径下一格. */
    private static void addGridPath(MobileInput mobile, int lastX, int lastY, int x, int y){
        Seq<int[]> path = new Seq<>();
        int cx = lastX, cy = lastY;
        int dx = Math.abs(x - cx), dy = Math.abs(y - cy);
        int sx = Integer.signum(x - cx), sy = Integer.signum(y - cy);
        int err = dx - dy;

        while(cx != x || cy != y){
            if(cx == x){
                cy += sy;
            }else if(cy == y){
                cx += sx;
            }else{
                // 一次只走一个轴, 用 Bresenham 误差让长斜线分布得更均匀.
                int e2 = 2 * err;
                if(e2 > -dy){
                    err -= dy;
                    cx += sx;
                }else{
                    err += dx;
                    cy += sy;
                }
            }
            path.add(new int[]{cx, cy});
        }
        if(path.isEmpty()) return;

        int prevX = lastX, prevY = lastY;
        int lastDirection = mobile.rotation;
        for(int i = 0; i < path.size; i++){
            int[] point = path.get(i);
            int direction = (i + 1 < path.size)
                ? directionTo(point[0], point[1], path.get(i + 1)[0], path.get(i + 1)[1])
                : directionTo(prevX, prevY, point[0], point[1]);

            if(i == 0){
                updatePlanAt(mobile, lastX, lastY, directionTo(lastX, lastY, point[0], point[1]));
            }

            addBrushPlan(mobile, point[0], point[1], direction);
            lastDirection = direction;
            prevX = point[0];
            prevY = point[1];
        }

        brushDirection = lastDirection;
        mobile.rotation = brushDirection;
    }

    private static int directionTo(int x0, int y0, int x1, int y1){
        if(x1 > x0) return 0;
        if(x1 < x0) return 2;
        return y1 > y0 ? 1 : 3;
    }

    private static void updatePlanAt(MobileInput mobile, int x, int y, int direction){
        for(int i = mobile.selectPlans.size - 1; i >= 0; i--){
            BuildPlan plan = mobile.selectPlans.get(i);
            if(plan != null && plan.x == x && plan.y == y
                && !plan.breaking && plan.block != null && plan.block.rotate){
                plan.rotation = plan.block.planRotation(direction);
                return;
            }
        }
    }

    private static void resetBrushTracking(){
        lastBrushX = lastBrushY = Integer.MIN_VALUE;
        brushDirection = -1;
    }

    private static void hideLinePreview(){
        if(brushMode && Vars.control.input instanceof MobileInput mobile && mobile.lineMode){
            mobile.linePlans.clear();
        }
    }

    private static void addBrushPlan(MobileInput mobile, int x, int y, int rotation){
        Seq<BuildPlan> overlaps = new Seq<>();

        for(BuildPlan plan : mobile.selectPlans){
            if(plan == null || plan.block == null || plan.breaking) continue;

            if(plan.x == x && plan.y == y
                || footprintsOverlap(mobile.block, x, y, plan.block, plan.x, plan.y)){
                overlaps.add(plan);
            }
        }

        boolean valid = mobile.validPlace(x, y, mobile.block, rotation);

        if(!valid){
            // 无效位置也放进 selectPlans, 让原版 drawPlan 用红色预览显示; 确认时原版会自动跳过.
            if(overlaps.isEmpty()){
                mobile.selectPlans.add(new BuildPlan(x, y, rotation, mobile.block, mobile.block.nextConfig()));
                mobile.updateSelectQuadtree();
            }
            return;
        }

        if(!overlaps.isEmpty()){
            // 只看占地尺寸: 尺寸不同不覆盖. 1x1 可直接覆盖 1x1;
            // 多格建筑还要求锚点完全一致, 避免部分重叠时把旧建筑顶掉.
            for(BuildPlan plan : overlaps){
                if(plan.block.size != mobile.block.size) return;
                if(mobile.block.size > 1 && (plan.x != x || plan.y != y)) return;
            }

            for(BuildPlan plan : overlaps){
                mobile.selectPlans.remove(plan, true);
            }
        }

        mobile.selectPlans.add(new BuildPlan(x, y, rotation, mobile.block, mobile.block.nextConfig()));
        mobile.updateSelectQuadtree();
    }

    /** 多格建筑按原版锚点规则计算占地区域; 占地区域重叠时跳过当前路径格. */
    private static boolean footprintsOverlap(Block a, int ax, int ay, Block b, int bx, int by){
        int ax0 = ax - (a.size - 1) / 2, ay0 = ay - (a.size - 1) / 2;
        int bx0 = bx - (b.size - 1) / 2, by0 = by - (b.size - 1) / 2;

        return ax0 < bx0 + b.size && ax0 + a.size > bx0
            && ay0 < by0 + b.size && ay0 + a.size > by0;
    }

    public static void setEditMode(boolean enabled){
        editMode = enabled;
    }

    private static float currentScale(){
        return Mathf.clamp(Core.settings.getInt(SCALE_SETTING, 100) / 100f, 0.5f, 2f);
    }

    private static float defaultX(){
        if(Core.scene == null || pad == null) return 0f;
        return Core.scene.getWidth() - rightBarWidth() - pad.getWidth() * pad.scaleX;
    }

    private static void addButton(WidgetGroup parent, Drawable icon, float x, float y, int rotation){
        // 与 Table.button(...) 的做法保持一致: 让图标按 drawable 的 imageSize 渲染.
        // 直接 new ImageButton 不调用 resizeImage, 图标会明显偏小.
        ImageButton button = new ImageButton(icon, Styles.clearNonei);
        button.resizeImage(icon.imageSize() * ICON_SCALE);
        button.setSize(BUTTON_SIZE, BUTTON_SIZE);
        button.setPosition(x, y);

        boolean[] pressed = {false};
        boolean[] longFired = {false};
        long[] pressedAt = {0L};

        button.addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float px, float py, int pointer, KeyCode key){
                pressed[0] = true;
                longFired[0] = false;
                pressedAt[0] = Time.millis();
                return true;
            }

            @Override
            public void touchUp(InputEvent event, float px, float py, int pointer, KeyCode key){
                if(!pressed[0]) return;
                pressed[0] = false;
                if(!longFired[0]){
                    setRotationMode(rotation, false);
                }
            }
        });

        button.update(() -> {
            if(!pressed[0] || longFired[0]) return;
            if(!Core.settings.getBool(LONG_PRESS_SETTING, false)) return;

            if(Time.millis() - pressedAt[0] >= LONG_PRESS_MS){
                longFired[0] = true;
                setRotationMode(rotation, true);
            }
        });

        parent.addChild(button);
    }

    private static void setRotationMode(int rotation, boolean all){
        if(!all){
            setRotation(rotation);
            return;
        }

        if(Vars.control == null || Vars.control.input == null) return;

        InputHandler input = Vars.control.input;
        input.rotation = rotation;

        if(input.selectPlans.size > 1){
            // 长按: 多计划/蓝图/复制内容中的所有可旋转方块统一成箭头朝向, 位置不变.
            for(BuildPlan plan : input.selectPlans){
                if(plan != null && !plan.breaking && plan.block != null && plan.block.rotate){
                    plan.rotation = plan.block.planRotation(rotation);
                }
            }
            input.updateSelectQuadtree();
        }else{
            setRotation(rotation);
        }
    }

    private static void setRotation(int rotation){
        if(Vars.control == null || Vars.control.input == null) return;

        InputHandler input = Vars.control.input;
        input.rotation = rotation;

        // 只转最后一个可旋转计划; 蓝图/复制内容不再整组旋转.
        rotateLastPlan(input.selectPlans, rotation);
        rotateLastPlan(input.linePlans, rotation);

        // 让选择/碰撞预览立即刷新.
        input.updateSelectQuadtree();
    }

    private static void rotateLastPlan(Seq<BuildPlan> plans, int rotation){
        if(plans == null) return;

        for(int i = plans.size - 1; i >= 0; i--){
            BuildPlan plan = plans.get(i);
            if(plan != null && !plan.breaking && plan.block != null && plan.block.rotate){
                plan.rotation = plan.block.planRotation(rotation);
                return;
            }
        }
    }

    private static float rightBarWidth(){
        if(Vars.ui == null || Vars.ui.hudfrag == null || Vars.ui.hudfrag.blockfrag == null){
            return 0f;
        }

        try{
            if(barField == null){
                barField = PlacementFragment.class.getDeclaredField("blockCatTable");
                barField.setAccessible(true);
            }

            Object bar = barField.get(Vars.ui.hudfrag.blockfrag);
            if(bar instanceof Table table){
                float sceneWidth = Core.scene == null ? 0f : Core.scene.getWidth();
                if(sceneWidth <= 0f) return 0f;

                // blockCatTable 的第一个子表是建筑选择面板; 按钮贴在它的左边缘,
                // 不覆盖面板. 最后一个子表是右侧分类栏.
                Table content = table;
                if(table.getChildren().size > 0
                    && table.getChildren().first() instanceof Table first){
                    content = first;
                }

                if(content.getScene() != null){
                    Vec2 left = content.localToStageCoordinates(new Vec2(0f, 0f));
                    float pad = sceneWidth - left.x;
                    if(pad >= 0f && pad < sceneWidth - 1f){
                        if(!loggedBar){
                            loggedBar = true;
                            Log.info("[MomijiLib] 朝向按钮: contentLeft=@ contentWidth=@ frameWidth=@ pad=@",
                                left.x, content.getWidth(), table.getWidth(), pad);
                        }
                        return pad;
                    }
                }

                // 布局尚未完成时退回内容宽度, 保证按钮至少可见.
                float contentWidth = table.getPrefWidth();
                if(contentWidth <= 0f) contentWidth = table.getWidth();
                return Math.min(Math.max(0f, contentWidth), sceneWidth);
            }
            return 0f;
        }catch(Throwable t){
            if(!warnReflection){
                warnReflection = true;
                Log.warn("[MomijiLib] 无法读取右侧建造栏宽度, 朝向按钮将贴在屏幕右侧.", t);
            }
            return 0f;
        }
    }
}
