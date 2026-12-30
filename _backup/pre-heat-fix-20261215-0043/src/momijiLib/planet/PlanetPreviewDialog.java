package momijiLib.planet;

import arc.Core;
import arc.Events;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.g2d.Draw;
import arc.graphics.g3d.Camera3D;
import arc.input.KeyCode;
import arc.math.Interp;
import arc.math.Mathf;
import arc.math.geom.Ray;
import arc.math.geom.Vec2;
import arc.math.geom.Vec3;
import arc.scene.Element;
import arc.scene.event.InputEvent;
import arc.scene.event.InputListener;
import arc.scene.ui.Label;
import arc.scene.ui.ScrollPane;
import arc.scene.ui.layout.Table;
import arc.struct.ObjectMap;
import arc.util.Log;
import arc.util.Strings;
import arc.util.Tmp;
import mindustry.game.EventType.Trigger;
import mindustry.Vars;
import mindustry.gen.Icon;
import mindustry.graphics.Pal;
import mindustry.graphics.g3d.GenericMesh;
import mindustry.graphics.g3d.PlanetParams;
import mindustry.graphics.g3d.PlanetRenderer;
import mindustry.maps.generators.BlankPlanetGenerator;
import mindustry.type.Planet;
import mindustry.ui.Styles;
import mindustry.ui.dialogs.BaseDialog;

import static mindustry.Vars.*;

/**
 * 星球实验室: 一个独立的、<b>自由俯视相机</b>的星系预览界面.
 *
 * <p>和 {@link mindustry.ui.dialogs.PlanetDialog} 的区别在于相机. 原版
 * {@link PlanetRenderer#render} 会把相机钉死在 {@code params.planet} 上:</p>
 *
 * <pre>
 * params.camPos.setLength((planet.radius + planet.camRadius) * camLength + ...);
 * cam.position.set(planet.position).add(params.camPos);
 * cam.lookAt(planet.position);
 * </pre>
 *
 * <p>所以想自由移动就只能绕过它的 {@code render()}, 自己复刻那段渲染循环. 好在它把需要的
 * 东西都暴露成 public 了: {@code cam} / {@code batch} / {@code projector} / {@code bloom} /
 * {@code skybox}, 以及 {@link PlanetRenderer#renderPlanet} 和
 * {@link PlanetRenderer#renderTransparent}. 复刻出来的循环除了相机部分, 其余和原版逐行一致
 * (包括 bloom 的 capture/render 与三个 universe 事件, 否则自定义天空盒和戴森层会失效).</p>
 *
 * <p>相机用球坐标描述: {@code target}(看向哪) + {@code distance}(多远) +
 * {@code yaw}/{@code pitch}(方向). 目前 {@link #topDownLocked} 默认 true, 强制
 * {@code pitch = 90}(正俯视); 关掉之后就能自由旋转 —— 这个约束只写在
 * {@link #applyCamera()} 里, 不是硬编码在别处.</p>
 *
 * @since 2026-11-20
 * @author Momiji142857 (with DeepSeek)
 */
public class PlanetPreviewDialog extends BaseDialog implements PlanetRenderer.PlanetInterfaceRenderer{

    public final PlanetRenderer planets = renderer.planets;
    /** 星球渲染器共用的 3D 相机; 所有着色器读的都是它, 所以必须复用而不是另建. */
    public final Camera3D cam = planets.cam;
    public final PlanetParams params = new PlanetParams();

    /** 当前预览的星球(只用来定位初始视角和显示信息). */
    public Planet planet;

    // ---------------- 相机状态 ----------------

    /** 相机看向的世界坐标. */
    public final Vec3 target = new Vec3();
    /** 基准距离, 由星球尺寸算出; 实际距离 = baseDistance / zoomFactor. */
    public float baseDistance = 10f;
    /** 缩放系数, 越大越近. */
    public float zoomFactor = 1f;
    /** 水平朝向(度). */
    public float yaw = 0f;
    /** 俯仰角(度), 90 = 正俯视. */
    public float pitch = 90f;
    /** 是否锁死俯视角. 关掉后可以用右键拖拽旋转. */
    public boolean topDownLocked = true;

    public boolean showClouds = true, showAtmosphere = true, showSkybox = true, showGrid = true;

    private Element mainView;
    private Label title;
    private Table sidePanel, bottomPanel;
    /** 左侧星球列表的滚动容器; 用来判断滚轮是不是落在它上面. */
    private ScrollPane listPane;

    //每帧由 computeBasis() 更新. 用它们而不是 cam.up 来算平移, 避免在 pitch 过 90° 时方向翻转.
    private final Vec3 camDirV = new Vec3(), camRight = new Vec3(), camUpV = new Vec3();

    // ---------------- 手势状态 ----------------

    /** 指针编号 -> 上一次的舞台坐标. 用来同时支持单指旋转和双指平移/缩放. */
    private final ObjectMap<Integer, Vec2> pointers = new ObjectMap<>();
    private float lastCentroidX, lastCentroidY, lastSpan;
    private boolean multiValid;

    // ---------------- 选择环 + 镜头平滑移动 ----------------

    /** 星球上的选择环特效. */
    public final PlanetReticle reticle = new PlanetReticle();
    /** 桌面端鼠标悬停的星球. */
    private Planet hoverPlanet;

    private boolean cameraMoving;
    private float cameraMoveTime;
    /** 平滑移动耗时(秒), 落在需求的 1~2 秒区间. */
    public float cameraMoveDuration = 1.4f;
    private final Vec3 moveFrom = new Vec3(), moveTo = new Vec3();
    private float moveFromDistance, moveToDistance;

    /** 等镜头停稳后要自动展开的星球(点击时装入, 完成后清空). */
    private Planet pendingUnwrap;
    /** 展开图窗口正开着; 用来避免重复弹出. */
    private boolean unwrapShowing;

    /** 判断"这是点击而不是拖拽"的阈值(像素). */
    private static final float clickThreshold = 6f;
    private float dragAmount;

    public PlanetPreviewDialog(){
        super("", Styles.fullDialog);

        params.renderer = this;
        params.drawUi = true;
        shouldPause = true;

        addCloseListener();

        //拖拽手势(平移/旋转/双指平移+缩放)统一由 mainView 上的指针跟踪处理, 见 rebuild().

        //滚轮缩放: 事件按"滚动焦点"分发(Scene.scrolled 里 scrollFocus 优先于指针命中),
        //而 Dialog.updateScrollFocus() 会把焦点设成第一个可滚动子元素(那个列表), 于是滚轮永远先给它.
        //所以这里改成每帧按指针位置维护焦点(见 act/maintainScrollFocus), 让"悬停在列表上"才滚列表.
        addCaptureListener(new InputListener(){
            @Override
            public boolean scrolled(InputEvent event, float x, float y, float amountX, float amountY){
                if(overList()) return false;

                zoom(amountY);
                return true;
            }
        });

        //拖拽手势(平移/旋转/双指平移+缩放)统一由 mainView 上的指针跟踪处理, 见 rebuild().

        shown(() -> {
            //打开时自动切到玩家当前所在的星球
            refreshCurrentPlanet();
            rebuild();
        });
        onResize(this::rebuild);
    }

    /** 如果玩家正在某颗星球上, 打开实验室时把视角对过去. */
    private void refreshCurrentPlanet(){
        if(Vars.state == null || !Vars.state.isGame() || Vars.state.getSector() == null) return;

        Planet current = Vars.state.getSector().planet;

        if(current == null || current.removed || current == planet) return;

        select(current);
    }

    /** 打开并预览指定星球. */
    public void show(Planet planet){
        select(planet);
        show();
    }

    public void select(Planet planet){
        if(planet == null || planet.removed) return;

        this.planet = planet;
        //侧边栏选择也视为"锁定目标", 这样展开图按钮会出现
        reticle.focus(planet);
        resetCamera();

        if(title != null){
            title.setText(titleText());
        }
    }

    /** 当前锁定的目标天体(选择环显示中的那颗); 没有则为 null. */
    public Planet lockedTarget(){
        for(int i = 0; i < reticle.entries.size; i++){
            var entry = reticle.entries.get(i);
            if(entry.target > 0f) return entry.planet;
        }
        return null;
    }

    /** 把视角复位到"俯视这颗星球". */
    public void resetCamera(){
        if(planet == null) return;

        zoomFactor = 1f;
        yaw = 0f;
        pitch = 90f;

        //不用 planet.position: 它要等 Universe 每帧更新, 这里直接用轨道参数算出来
        planet.getWorldPosition(target);

        baseDistance = Math.max(1f, (planet.radius + planet.camRadius) * 6f);
    }

    public float distance(){
        return Mathf.clamp(baseDistance / zoomFactor, 0.2f, 20000f);
    }

    /** 滚轮缩放. amount 是滚轮的原始增量(向上为正), 这里取负号: 向上滚 = 放大. */
    private void zoom(float amount){
        zoomFactor = Mathf.clamp(zoomFactor * Mathf.pow(1.12f, -amount), 0.02f, 40f);
    }

    /** 屏幕像素 -> 世界单位, 随距离变化. */
    private float unitsPerPixel(){
        //Mathf 里没有单参数的 tan, 用 JDK 的
        return 2f * distance() * (float)Math.tan(cam.fov * 0.5f * Mathf.degRad) / Math.max(1f, Core.graphics.getHeight());
    }

    @Override
    public void act(float delta){
        super.act(delta);
        updateHover();
        reticle.update(delta);
        updateCameraMove(delta);
        moveByKeys(delta);
        maintainScrollFocus();
    }

    // ---------------- 拾取 / 悬停 ----------------

    /**
     * 鼠标当前指向的星球(射线求交球体), 没有则 null.
     *
     * <p>只挑"画得出来"的: 实验室里天体大多是 {@code visible = false},
     * 唯一例外是当前正在预览的那颗(渲染时被临时点亮).</p>
     */
    public Planet pick(){
        return pick(Core.input.mouseX(), Core.input.mouseY());
    }

    /**
     * 屏幕坐标 {@code (sx, sy)} 指向的星球, 没有则 null.
     *
     * <p>坐标约定和 {@code Core.input.mouseX/Y} 一致(**Y 向上**, 原点在左下角),
     * 也就是 {@link Camera3D#getPickRay} 和 {@link Camera3D#project} 用的那一套.
     * 桌面和移动端都直接用鼠标坐标, 不做舞台坐标转换——libGDX 的
     * {@code stageToScreenCoordinates} 给出的是 Y 向下, 混进来就会镜像.</p>
     *
     * <p>两级判定:</p>
     * <ol>
     *     <li>射线与球求交, 半径用原版的 {@code outlineRad × radius}(1.17 倍), 和原版
     *     {@code PlanetDialog#getHoverPlanet} 一致;</li>
     *     <li>打不中就退化成"屏幕距离"判定: 投影中心的像素距离在
     *     {@code max(1.5 × 像素半径, 22px)} 以内也算选中. 这一步是为了又小又远的天体——
     *     纯射线法要求像素级精确, 手指基本点不中.</li>
     * </ol>
     */
    public Planet pick(float sx, float sy){
        Ray ray = cam.getPickRay(sx, sy);

        float ox = ray.origin.x, oy = ray.origin.y, oz = ray.origin.z;
        float dx = ray.direction.x, dy = ray.direction.y, dz = ray.direction.z;

        Planet best = null;
        float bestDist = Float.MAX_VALUE;

        for(Planet p : content.planets()){
            if(p == null || p.removed) continue;
            //和渲染保持一致: 隐藏的天体不参与拾取(正在预览的那颗除外, 渲染时被临时点亮)
            if(!p.visible() && p != planet) continue;

            p.getWorldPosition(Tmp.v31);

            //原版的拾取半径是 outlineRad 倍的星球半径
            float r = PlanetRenderer.outlineRad * Math.max(p.radius, 0.01f);
            float mx = ox - Tmp.v31.x, my = oy - Tmp.v31.y, mz = oz - Tmp.v31.z;

            float b = mx * dx + my * dy + mz * dz;
            float c = mx * mx + my * my + mz * mz - r * r;
            float disc = b * b - c;

            if(disc < 0f) continue;

            float t = -b - (float)Math.sqrt(disc);

            if(t > 0f && t < bestDist){
                bestDist = t;
                best = p;
            }
        }

        if(best != null) return best;

        return pickNearby(sx, sy);
    }

    /** 屏幕空间兜底: 找投影像素范围内最近的天体. */
    private Planet pickNearby(float sx, float sy){
        int h = Core.graphics.getHeight();

        //输入和 cam.project 都是 Y 向上, 不需要翻转
        float tanHalfFov = (float)Math.tan(cam.fov * 0.5f * Mathf.degRad);

        Planet best = null;
        float bestDistance = Float.MAX_VALUE;

        for(Planet p : content.planets()){
            if(p == null || p.removed) continue;
            if(!p.visible() && p != planet) continue;

            p.getWorldPosition(Tmp.v31);

            float depth = Tmp.v32.set(Tmp.v31).sub(cam.position).dot(cam.direction);
            if(depth <= 0.01f) continue;

            Vec3 center = cam.project(Tmp.v32.set(Tmp.v31));

            float worldRadius = PlanetRenderer.outlineRad * Math.max(p.radius, 0.01f);
            float pixelRadius = worldRadius * (h * 0.5f) / (depth * tanHalfFov);

            float distance = Mathf.dst(center.x, center.y, sx, sy);

            //至少给 22px 的可点范围
            if(distance > Math.max(pixelRadius * 1.5f, 22f)) continue;

            if(distance < bestDistance){
                bestDistance = distance;
                best = p;
            }
        }

        return best;
    }

    /** 桌面端: 鼠标悬停即淡入, 移开即淡出. 移动端不跑这个(靠点击). */
    private void updateHover(){
        if(Core.app.isMobile() || planet == null) return;

        //指针压在星球列表上时不做拾取, 免得隔着面板点亮后面的天体
        if(overList()) return;

        Planet p = pick();

        if(p != hoverPlanet){
            hoverPlanet = p;

            if(p != null){
                reticle.focus(p);
            }else{
                reticle.clear();
            }
        }
    }

    /**
     * 把某个元素的局部坐标换算成 {@link Camera3D#getPickRay} 要的屏幕坐标(Y 向上).
     *
     * <p>{@code stageToScreenCoordinates} 给出的是 Y 向下(libGDX 的 {@code Camera.project} 会翻一次),
     * 所以这里再翻回来.</p>
     */
    private Vec2 toScreen(float x, float y){
        Tmp.v1.set(x, y);
        mainView.localToStageCoordinates(Tmp.v1);
        Core.scene.stageToScreenCoordinates(Tmp.v1);

        Tmp.v1.y = Core.graphics.getHeight() - Tmp.v1.y;
        return Tmp.v1;
    }

    /** 点击(按下抬起之间几乎没移动)时: 选中星球并把镜头平滑移过去; 点空地则淡出选择环. */
    private void clickPlanet(float x, float y){
        Planet p;

        if(Core.app.isMobile()){
            //移动端用抬起点, 不依赖 Core.input 里的鼠标坐标(安卓触摸下可能没有有效值)
            Vec2 screen = toScreen(x, y);
            p = pick(screen.x, screen.y);
        }else{
            p = pick();
        }

        if(p == null){
            reticle.clear();
            return;
        }

        reticle.focus(p);

        //行星际加速器流程 + 小行星: 把它记成目标, 并弹出它的登陆地图(那里有"发射"按钮)
        if(LabLaunchHook.isAccelerator() && AsteroidSetup.isAsteroid(p) && !p.sectors.isEmpty()){
            LabLaunchHook.setTarget(p.sectors.first());

            //地图生成是同步的重活, 放在下一帧做, 否则点击回调会被卡住(移动端会 ANR)
            final Planet target = p;
            Core.app.post(() -> PlanetLandingPreview.show(target));
            return;
        }

        //镜头已经贴着这颗星球(视距 <= 2 倍半径)时没必要再移动, 直接打开展开图
        if(distance() <= Math.max(p.radius * 5f, 0.1f) && unwrapEligible(p)){
            pendingUnwrap = null;
            showUnwrap(p);
            return;
        }

        moveTo(p);

        //镜头停稳后再展开(见 updateCameraMove); 点空地会清掉它
        pendingUnwrap = p;
    }

    // ---------------- 镜头平滑移动 ----------------

    /**
     * 平滑移动镜头到某颗星球.
     *
     * <p>俯视锁定: 只把星球移到画面中心, 视距不变;
     * 自由视角: 退到"星球半径的 5 倍"处, 方便看整体和选择环.</p>
     */
    public void moveTo(Planet p){
        if(p == null) return;

        cameraMoving = true;
        cameraMoveTime = 0f;

        moveFrom.set(target);
        p.getWorldPosition(moveTo);

        moveFromDistance = distance();
        //俯视: 3 倍半径(和自由视角一样用焦距逻辑, 只是更近); 自由视角: 5 倍半径
        moveToDistance = topDownLocked ? Math.max(p.radius * 3f, 0.5f) : Math.max(p.radius * 5f, 0.5f);
    }

    private void updateCameraMove(float delta){
        if(!cameraMoving) return;

        cameraMoveTime += delta;

        float t = Mathf.clamp(cameraMoveTime / cameraMoveDuration);
        float k = Interp.smooth.apply(t);

        target.set(moveFrom).lerp(moveTo, k);

        float d = Mathf.lerp(moveFromDistance, moveToDistance, k);
        //distance() = baseDistance / zoomFactor, 所以反过来设置 zoomFactor
        zoomFactor = Mathf.clamp(baseDistance / Math.max(0.01f, d), 0.02f, 40f);

        if(t >= 1f){
            cameraMoving = false;

            //镜头停稳这一刻才触发展开图, 是"一次性"动作, 不会每帧重复触发
            Planet pending = pendingUnwrap;
            pendingUnwrap = null;

            if(pending != null){
                showUnwrap(pending);
            }
        }
    }

    /**
     * 自动展开: 只对"有地表可取色"的行星生效.
     *
     * <p>排除项: 恒星(没有 parent)、小行星/环带({@link AsteroidSetup#isAsteroid})、
     * 以及没有 generator 的星球. 另外用 {@link #unwrapShowing} 防止窗口叠窗口.</p>
     */
    private void showUnwrap(Planet planet){
        if(unwrapShowing) return;

        if(!unwrapEligible(planet)){
            //小行星类: 改看"登陆地图预览"(真的跑一遍生成器), 其它天体直接跳过
            if(landingEligible(planet)){
                unwrapShowing = true;
                Log.info("[landing] 镜头已停稳在 '@', 打开登陆地图预览.", planet.name);
                PlanetLandingPreview.show(planet, () -> unwrapShowing = false);
                return;
            }

            //恒星 / 普通天体没有 generator: 明确跳过, 免得以为是没触发
            Log.info("[unwrap] '@' 不自动展开(恒星、小行星或无 generator).", planet == null ? "null" : planet.name);
            return;
        }

        unwrapShowing = true;

        Log.info("[unwrap] 镜头已停稳在 '@', 打开展开图.", planet.name);

        PlanetUnwrap.show(planet, () -> unwrapShowing = false);
    }

    /** 小行星类: 原版小行星生成器, 或本模组配置的小行星/环带. */
    private boolean landingEligible(Planet planet){
        if(planet == null || planet.removed || planet.generator == null) return false;
        return AsteroidSetup.isAsteroid(planet) || planet.generator instanceof BlankPlanetGenerator;
    }

    private boolean unwrapEligible(Planet planet){
        if(planet == null || planet.removed) return false;
        //恒星: 没有父天体
        if(planet.parent == null) return false;
        //JSON 星球: 外观由 JSON 的 "mesh" 决定, 有没有扇区网格都能展开
        if(JsonMeshSampler.find(planet) != null) return true;
        //本模组配置出来的小行星/环带
        if(AsteroidSetup.isAsteroid(planet)) return false;
        if(planet.generator == null) return false;
        //没有扇区网格的天体(单扇区空壳、小行星)展不出有意义的地表
        if(!planet.hasGrid()) return false;
        //原版的小行星生成器(gier/notva 等)只有 BlankPlanetGenerator 那一套, 没有可采样的地表颜色
        if(planet.generator instanceof BlankPlanetGenerator) return false;
        return true;
    }

    /**
     * 按指针位置维护滚动焦点.
     *
     * <p>{@code Scene.scrolled} 的分发目标是 {@code scrollFocus}(非空时), 而不是指针下的元素.
     * {@code Dialog.updateScrollFocus()} 会在显示/缩放时把焦点设成第一个可滚动子元素——也就是左侧列表,
     * 于是不管指针在哪, 滚轮都先到列表. 这里每帧抢回来: 悬停在列表上才给它, 其它位置交给全屏背景元素
     * (它是对话框的子元素, 事件照样会经过对话框的捕获监听).</p>
     */
    private void maintainScrollFocus(){
        if(Core.scene == null || listPane == null || mainView == null) return;

        //展开图对话框开着的时候不抢滚动焦点, 否则它的滚轮缩放永远收不到事件
        if(PlanetUnwrap.visible) return;

        Element want = overList() ? listPane : mainView;

        if(Core.scene.getScrollFocus() != want){
            Core.scene.setScrollFocus(want);
        }
    }

    /**
     * WASD 平移相机, 速度按当前视距缩放(和游戏内镜头一样, 缩得越远移动越快).
     *
     * <p>这是"移动相机"而不是"拖拽内容", 所以方向和拖拽相反: 按 D 视野往右走.</p>
     */
    private void moveByKeys(float delta){
        if(Core.input == null) return;

        float mx = 0f, my = 0f;
        if(Core.input.keyDown(KeyCode.a)) mx -= 1f;
        if(Core.input.keyDown(KeyCode.d)) mx += 1f;
        if(Core.input.keyDown(KeyCode.s)) my -= 1f;
        if(Core.input.keyDown(KeyCode.w)) my += 1f;

        if(mx == 0f && my == 0f) return;

        float speed = Math.max(1f, distance()) * 1.1f * delta;

        computeBasis();

        cameraMoving = false;
        pendingUnwrap = null;
        target.add(camRight, mx * speed).add(camUpV, my * speed);
    }

    /** 沿屏幕平面平移相机目标点. */
    private void pan(float dx, float dy){
        //手动平移就取消正在进行的自动移动, 否则两者会互相拉扯
        cameraMoving = false;
        pendingUnwrap = null;

        float units = unitsPerPixel();

        computeBasis();

        //scene2d 的输入坐标是 Y 轴朝上, 所以"向下拖"拿到的是 dy < 0.
        //目标是"内容跟着手指走": 向右拖内容右移 => 相机目标左移; 向上拖内容上移 => 目标上移.
        target.add(camRight, -dx * units).add(camUpV, -dy * units);
    }

    /** 指针当前是否落在左侧星球列表上. */
    private boolean overList(){
        if(listPane == null || Core.scene == null) return false;

        //Core.input.mouseX/Y 是屏幕坐标, scene.hit 要舞台坐标(会考虑视口缩放和 Y 轴翻转)
        Tmp.v1.set(Core.input.mouseX(), Core.input.mouseY());
        Core.scene.screenToStageCoordinates(Tmp.v1);

        Element hit = Core.scene.hit(Tmp.v1.x, Tmp.v1.y, true);

        for(Element e = hit; e != null; e = e.parent){
            if(e == listPane) return true;
        }

        return false;
    }

    /**
     * 由 yaw/pitch 直接算出相机的正交基.
     *
     * <p>不能用"pitch 是否等于 90"来切 {@code cam.up}: 跨过 90° 的瞬间 up 会跳变, 视图会镜像.
     * 这里用通用的构造, 在 <b>-90° ~ +90°</b> 整个范围(含越过黄道面、转到南极)都连续:</p>
     *
     * <pre>
     * forward = -camDir                     // 相机看向目标
     * right   = normalize(forward × worldUp)
     * up      = normalize(right × forward)
     * </pre>
     *
     * <p>在正上方/正下方时 {@code forward ∥ worldUp}, 叉乘退化为零, 此时改用只依赖 yaw 的水平右向量
     * —— 这也正是"镜头到正下方会出现 bug"的地方.</p>
     */
    private void computeBasis(){
        float p = pitch * Mathf.degRad;
        float y = yaw * Mathf.degRad;

        //从目标指向相机的方向
        camDirV.set(Mathf.cos(p) * Mathf.sin(y), Mathf.sin(p), Mathf.cos(p) * Mathf.cos(y)).nor();

        Vec3 forward = Tmp.v31.set(camDirV).scl(-1f);

        camRight.set(forward).crs(Vec3.Y);

        if(camRight.len2() < 1e-8f){
            //正上/正下方: 世界 Y 与视线平行, 用 yaw 定义水平右向量
            camRight.set(Mathf.cos(y), 0f, -Mathf.sin(y));
        }

        camRight.nor();
        camUpV.set(camRight).crs(forward).nor();
    }

    /** 按当前 target/distance/yaw/pitch 摆好相机. 俯视锁定只在这里生效. */
    private void applyCamera(){
        //pitch 允许越过黄道面一直到南极; 夹在 ±90° 避免相机与 up 完全共线
        pitch = topDownLocked ? 90f : Mathf.clamp(pitch, -90f, 90f);

        computeBasis();

        cam.position.set(target).add(camDirV, distance());
        cam.up.set(camUpV);

        cam.lookAt(target);
        cam.update();
    }

    private String titleText(){
        if(planet == null) return "";

        return "[accent]" + planet.localizedName + "[]  [lightgray]" + planet.name
            + "   r=" + Strings.fixed(planet.radius, 2)
            + "   视距=" + Strings.fixed(distance(), 1)
            + (topDownLocked ? "" : "   俯仰=" + Strings.fixed(pitch, 0));
    }

    /** 重建整个界面(尺寸变化和显示时都会调用). */
    public void rebuild(){
        if(planet == null || planet.removed){
            planet = firstPlanet();
            resetCamera();
        }
        if(planet == null) return;

        clearChildren();
        margin(0f);

        mainView = new Element(){
            @Override
            public void draw(){
                renderScene();
            }
        };

        mainView.addListener(new InputListener(){
            @Override
            public boolean touchDown(InputEvent event, float x, float y, int pointer, KeyCode button){
                pointers.put(pointer, new Vec2(x, y));
                resetMulti();

                if(pointer == 0){
                    dragAmount = 0f;
                }

                return true;
            }

            @Override
            public void touchDragged(InputEvent event, float x, float y, int pointer){
                Vec2 last = pointers.get(pointer);
                if(last == null){
                    last = new Vec2(x, y);
                    pointers.put(pointer, last);
                }

                float dx = x - last.x, dy = y - last.y;
                last.set(x, y);

                if(pointer == 0){
                    dragAmount += Math.abs(dx) + Math.abs(dy);
                }

                if(pointers.size <= 1){
                    //超过阈值才算拖拽, 否则这次输入会被当成点击
                    if(dragAmount > clickThreshold){
                        single(dx, dy);
                    }
                }else{
                    multi();
                }
            }

            @Override
            public void touchUp(InputEvent event, float x, float y, int pointer, KeyCode button){
                boolean tap = pointer == 0 && dragAmount <= clickThreshold && button != KeyCode.mouseRight;

                pointers.remove(pointer);
                resetMulti();

                if(tap){
                    clickPlanet(x, y);
                }
            }
        });

        stack(mainView, buildTop(), buildSide(), buildBottom()).grow();
    }

    // ---------------- 手势处理 ----------------

    /**
     * 单指.
     *
     * <p>只有**解锁俯视**之后才是旋转: 移动端直接单指旋转, 桌面端按住右键旋转.
     * 锁定俯视时保持原来的手感——单指拖拽平移(移动端也一样).</p>
     */
    private void single(float dx, float dy){
        boolean rotating = !topDownLocked && (Core.app.isMobile() || Core.input.keyDown(KeyCode.mouseRight));

        if(rotating){
            rotate(dx, dy);
        }else{
            pan(dx, dy);
        }
    }

    /**
     * 双指: 质心移动 -> 平移; 两指间距变化 -> 缩放.
     *
     * <p>质心平移同样只在解锁俯视后启用; 锁定俯视时双指只做捏合缩放(和原来一致),
     * 否则单指已经在平移了, 双指再平移会显得"多出来一层".</p>
     */
    private void multi(){
        float cx = 0f, cy = 0f, span = 0f;
        int n = pointers.size;

        for(Vec2 p : pointers.values()){
            cx += p.x;
            cy += p.y;
        }
        cx /= n;
        cy /= n;

        for(Vec2 p : pointers.values()){
            span += Mathf.dst(p.x, p.y, cx, cy);
        }
        span /= n;

        if(multiValid){
            if(!topDownLocked){
                pan(cx - lastCentroidX, cy - lastCentroidY);
            }

            //两指张开(span 变大) => 放大
            if(lastSpan > 1f && span > 1f){
                zoomFactor = Mathf.clamp(zoomFactor * (span / lastSpan), 0.02f, 40f);
            }
        }

        lastCentroidX = cx;
        lastCentroidY = cy;
        lastSpan = span;
        multiValid = true;
    }

    private void resetMulti(){
        multiValid = false;
    }

    /** 旋转: 水平方向就是"抓着场景转", 垂直方向在解锁后可以一直转到南极. */
    private void rotate(float dx, float dy){
        yaw -= dx * 0.4f;

        if(!topDownLocked){
            //移动端单指上下拖拽的手感和鼠标相反(手指是"抓着场景转"), 这里单独翻转
            float dp = Core.app.isMobile() ? -dy : dy;
            pitch = Mathf.clamp(pitch + dp * 0.4f, -90f, 90f);
        }
    }

    private Planet firstPlanet(){
        for(Planet p : content.planets()){
            if(p != null && !p.removed) return p;
        }
        return null;
    }

    /** 顶部标题 + 操作提示. */
    private Table buildTop(){
        Table t = new Table();
        t.top();

        title = new Label(titleText(), Styles.outlineLabel);
        t.add(title).padTop(6f).row();
        t.add("@mj.planet.preview.hint").style(Styles.outlineLabel).color(Color.lightGray).padTop(2f);

        return t;
    }

    /** 左侧星球列表. */
    private Table buildSide(){
        Table wrap = new Table();
        wrap.top().left();

        sidePanel = new Table();
        sidePanel.background(Styles.black6);
        sidePanel.margin(6f);
        sidePanel.add("@mj.planet.preview.select").left().padBottom(4f).row();

        listPane = sidePanel.pane(list -> {
            list.top().left().defaults().pad(2f).left();

            for(Planet p : content.planets()){
                if(p == null || p.removed) continue;

                list.button(p.localizedName, Styles.flatTogglet, () -> select(p))
                    .growX().height(38f)
                    .checked(b -> planet == p)
                    .row();
            }
        }).width(230f).height(380f).padTop(6f).get();

        wrap.add(sidePanel).width(230f).top().left().padTop(62f).padLeft(8f);

        return wrap;
    }

    /** 底部开关 + 视角控制. */
    private Table buildBottom(){
        Table wrap = new Table();
        wrap.bottom();

        bottomPanel = new Table();
        bottomPanel.background(Styles.black6);
        bottomPanel.margin(8f);
        bottomPanel.defaults().pad(4f);

        bottomPanel.table(t -> {
            t.defaults().left().padRight(12f);
            t.check("@mj.planet.preview.clouds", showClouds, v -> showClouds = v);
            t.check("@mj.planet.preview.atmosphere", showAtmosphere, v -> showAtmosphere = v);
            t.check("@mj.planet.preview.skybox", showSkybox, v -> showSkybox = v);
            t.check("@mj.planet.preview.grid", showGrid, v -> showGrid = v);
            t.check("@mj.planet.preview.topdown", topDownLocked, v -> topDownLocked = v);
        }).row();

        bottomPanel.table(t -> {
            t.button("@mj.planet.preview.reset", Icon.refresh, () -> {
                resetCamera();
                if(title != null) title.setText(titleText());
            }).size(180f, 44f);

            //只有在"锁定了目标天体"之后才显示(点击星球, 或在侧边栏选择)
            t.button("@mj.planet.unwrap", Icon.map, () -> {
                Planet target = lockedTarget();

                if(target == null || unwrapShowing) return;

                unwrapShowing = true;

                if(unwrapEligible(target)){
                    PlanetUnwrap.show(target, () -> unwrapShowing = false);
                }else if(landingEligible(target)){
                    PlanetLandingPreview.show(target, () -> unwrapShowing = false);
                }else{
                    unwrapShowing = false;
                }
            }).size(160f, 44f).visible(() -> lockedTarget() != null);

            //科技树入口(原版行星界面也有这个按钮, 界面替换后会用到)
            t.button("@techtree", Icon.tree, () -> {
                if(Vars.ui != null && Vars.ui.research != null) Vars.ui.research.show();
            }).size(160f, 44f);

            t.button("@back", Icon.left, this::hide).size(180f, 44f);
        }).row();

        wrap.add(bottomPanel).bottom().padBottom(8f);

        return wrap;
    }

    /**
     * 复刻 {@link PlanetRenderer#render} 的渲染循环, 只把相机部分换成自由的俯视相机.
     *
     * <p>除相机外的顺序必须和原版一致: bloom.capture -> 天空盒 -> universeDraw ->
     * 星球 -> 云/大气/扇区 -> bloom.render. 三个 universe 事件也不能漏,
     * 自定义天空盒和戴森层都挂在上面.</p>
     */
    private void renderScene(){
        if(planet == null) return;

        Planet solar = planet.solarSystem;
        if(solar == null) return;

        params.planet = planet;
        //注意别设成 1: HexSkyMesh.render 里"正在聚焦的星球"在 uiAlpha≈1 时会直接跳过云层
        //(原版是靠这个在拉近星球时淡出云), 设 1 会导致预览的那颗星球永远没有云.
        //取个中间值: 云层按 1-uiAlpha 显示(这里 80%), 同时 renderOrbit 的 uiAlpha>0.02 判断仍然成立.
        params.uiAlpha = 0.2f;
        params.drawUi = showGrid;
        params.drawSkybox = showSkybox;
        params.alwaysDrawAtmosphere = showAtmosphere;
        params.viewW = -1;
        params.viewH = -1;

        boolean oldVisible = planet.visible;
        boolean oldAtmosphere = planet.hasAtmosphere;
        GenericMesh oldClouds = planet.cloudMesh;

        try{
            //实验室里要能看到"游戏里藏起来"的星球
            planet.visible = true;
            if(!showAtmosphere) planet.hasAtmosphere = false;
            if(!showClouds) planet.cloudMesh = null;

            drawFree(solar);
        }finally{
            planet.visible = oldVisible;
            planet.hasAtmosphere = oldAtmosphere;
            planet.cloudMesh = oldClouds;
        }
    }

    private void drawFree(Planet solar){
        int w = Core.graphics.getWidth(), h = Core.graphics.getHeight();

        Draw.flush();
        Gl.clear(Gl.depthBufferBit);
        Gl.enable(Gl.depthTest);
        Gl.depthMask(true);

        Gl.enable(Gl.cullFace);
        Gl.cullFace(Gl.back);

        planets.bloom.blending = !params.drawSkybox;

        cam.resize(w, h);
        applyCamera();

        planets.projector.proj(cam.combined);
        planets.batch.proj(cam.combined);

        Events.fire(Trigger.universeDrawBegin);

        planets.bloom.resize(w, h);
        planets.bloom.capture();

        if(params.drawSkybox){
            //天空盒永远画在原点(无限远), 所以临时把相机移过去
            Vec3 lastPos = Tmp.v34.set(cam.position);
            cam.position.setZero();
            cam.update();

            Gl.depthMask(false);
            planets.skybox.render(cam.combined);
            Gl.depthMask(true);

            cam.position.set(lastPos);
            cam.update();
        }

        Events.fire(Trigger.universeDraw);

        planets.renderPlanet(solar, params);
        planets.renderTransparent(solar, params);

        //原版轨道线是 Gl.lineLoop 的 1px, 太细; 这里用三条平行线叠出约 3px 的宽度
        drawOrbits();

        //跨天体转移: 两条圆轨道 + 转移曲线 + 箭头.
        //登陆地图开着的时候就别画了: 它压在实验室上面, 白白多跑一百多次 draw call.
        if(TransferRenderer.active() && !PlanetLandingPreview.isVisible()){
            //锁死俯视, 方便看整条转移轨道
            pitch = 90f;

            float phase = ((System.currentTimeMillis() % (long)TransferRenderer.cycleMillis)
                / TransferRenderer.cycleMillis);

            //相机到场景的方向: 让箭头三角面朝向相机
            Tmp.v31.set(cam.position).sub(Vec3.Zero).nor();

            TransferRenderer.render(planets, Tmp.v31, TransferRenderer.sourcePlanet(),
                TransferRenderer.targetPlanet(), phase);
        }

        planets.bloom.render();

        Events.fire(Trigger.universeDrawEnd);

        Gl.enable(Gl.blend);
        Gl.disable(Gl.cullFace);
        Gl.disable(Gl.depthTest);

        //选择环画在屏幕空间(和原版 Ctrl 悬停同一个绘制函数), 所以天然面向摄像机
        reticle.draw(cam, camRight);

        cam.update();
    }

    /**
     * 画加粗的轨道线.
     *
     * <p>原版 {@code renderOrbit} 用 {@code Gl.lineLoop} 画的是 1 像素宽的线, 而 GL 核心配置下
     * {@code lineWidth} 基本不生效, 所以这里用"三条半径略有偏移的同心圆叠在一起"来近似 3 倍粗细.</p>
     */
    private void drawOrbits(){
        //把"1.5 像素"换算成世界单位
        float w = 1.5f * unitsPerPixel();

        for(Planet p : content.planets()){
            if(p == null || p.removed || p.parent == null || !p.visible() || !p.drawOrbit) continue;

            Vec3 center = p.parent.position;
            float radius = p.orbitRadius;
            int points = Math.max(64, Math.min(360, (int)(radius * 10)));

            for(int i = -1; i <= 1; i++){
                float r = radius + i * w;

                for(int k = 0; k <= points; k++){
                    float a = k * (Mathf.pi * 2f) / points;
                    Tmp.v31.set(center).add(Mathf.cos(a) * r, 0f, Mathf.sin(a) * r);
                    planets.batch.vertex(Tmp.v31, Pal.gray.write(Tmp.c1).a(0.8f));
                }

                planets.batch.flush(Gl.lineLoop);
            }
        }
    }

    @Override
    public void renderSectors(Planet planet){
        //扇区网格轮廓由原版 Planet.renderSectors 里的 gridMesh 负责, 这里不需要额外高亮
    }

    @Override
    public void renderProjections(Planet planet){
        //预览界面不画扇区图标
    }
}
