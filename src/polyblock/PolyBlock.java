/* 作者: teku191, deepseek-flash */
package polyblock;

import arc.*;
import arc.graphics.*;
import arc.graphics.g2d.*;
import arc.math.*;
import arc.math.geom.*;
import arc.struct.*;
import arc.util.*;
import mindustry.content.*;
import mindustry.entities.*;
import mindustry.entities.units.*;
import mindustry.game.*;
import mindustry.gen.*;
import mindustry.graphics.*;
import mindustry.world.*;
import mindustry.world.blocks.*;
import mindustry.world.blocks.payloads.*;
import mindustry.world.meta.*;
import polyblock.shape.*;

import static mindustry.Vars.*;

/**
 * 异形方块的主方块。
 *
 * <p>它本身永远是 1x1（{@code size = 1}），形状的其余格子由 {@link PolyLink} 占据。
 * 所有物品/液体/伤害交互都汇聚到这一个 Building 上。</p>
 *
 * <p>JSON 用法：</p>
 * <pre>
 * {
 *   "type": "PolyBlock",
 *   "shape": "010121010",
 *   "requirements": [{"item": "copper", "amount": 10}]
 * }
 * </pre>
 */
public class PolyBlock extends Block{
    /** JSON 字段：形状字符串。0=空，1=附属格，2=主方块（恰好一个）。 */
    public String shape = "2";
    /** 解析结果，在 init() 中填充。 */
    public @Nullable ShapeConfig shapeConfig;
    /** 是否是自动生成的镜像变体。 */
    public boolean mirror = false;
    /** 形状非法时为 true，此时禁止放置。 */
    public boolean invalidShape = false;

    public PolyBlock(String name){
        super(name);

        size = 1;
        update = true;
        destructible = true;
        solid = true;

        rotate = true;
        // 贴图由我们自己按 rotation 画，避免引擎再转一次
        rotateDraw = false;
        quickRotate = false;
        allowDiagonal = false;

        drawArrow = false;
        drawTeamOverlay = false;
        drawCracks = false;
        // 阴影走原版的逐格阴影贴图：主方块与附属格各自贡献一格，
        // 合起来就是形状本身的影子（见 PolyLink 里的同名设置）。
        hasShadow = true;
        configurable = false;
        sync = true;

        // 异形方块暂不支持载荷：体积/落点/碰撞都没法正确表达，先整体禁用
        allowedInPayloads = false;
    }

    @Override
    public void init(){
        // 必须先解析形状，super.init() 里会用到 clipSize 之类的派生字段
        if(shapeConfig == null){
            ShapeConfig.Result result = ShapeConfig.tryParse(shape);

            if(!result.ok()){
                // 关键：不要抛异常。一个坏配置不应让整个内容表加载失败。
                Log.err("[poly] 方块 '@' 的形状配置非法，已隐藏该方块: @", name, result.errorText());
                invalidShape = true;
                buildVisibility = BuildVisibility.hidden;
                inEditor = false;
                shapeConfig = ShapeConfig.parse("2");
            }else{
                shapeConfig = result.config;
                for(String warning : result.warnings){
                    Log.warn("[poly] 方块 '@': @", name, warning);
                }
            }
        }

        if(shapeConfig.linkCount == 0){
            // 单格退化形态，没有旋转的必要
            rotate = false;
        }

        // 让引擎的裁剪范围覆盖整个形状，否则灯光/子弹判定会被 1x1 截断
        clipSize = Math.max(clipSize, (shapeConfig.extent * 2 + 1) * tilesize);
        lightClipSize = Math.max(lightClipSize, clipSize);

        super.init();
    }

    /** 是否加载到了整图形贴图（形如 {@code poly-l.png}，会自动带上模组前缀）。 */
    public boolean hasSprite;

    @Override
    public void load(){
        super.load();

        // region 是 Core.atlas.find(name)；找不到时返回的是 "error" 占位图，所以不能用 found() 判断
        hasSprite = Core.atlas.has(name);

        Log.info("[poly] 方块 '@' 贴图: @", name, hasSprite ? "found" : "missing（改用程序化绘制）");
    }

    private static final TextureRegion[] noIcons = {};

    /**
     * 返回空数组，阻止原版 {@code ConstructBuild.draw()} 把图块画在<b>核心格</b>上
     * （没有贴图时那就是一块 32x32 的 error 占位图，看起来像"贴图中心在主方块上"）。
     * 建造/拆除期间的可视化改由 {@link #drawConstructOverlay(Building)} 按包围盒绘制。
     *
     * <p>注意：UI 图标走的是 {@code icons()}，不经过这里，所以菜单图标不受影响。</p>
     */
    @Override
    public TextureRegion[] getGeneratedIcons(){
        return noIcons;
    }

    /** 建造/拆除期间，按整个形状画覆盖层（以包围盒为准，而不是核心格）。 */
    public void drawConstructOverlay(Building build){
        ShapeConfig c = shapeConfig;
        if(c == null || !(build instanceof ConstructBlock.ConstructBuild cb)) return;

        int r = build.rotation & 3;
        float progress = Mathf.clamp(cb.progress);

        Draw.z(Layer.blockBuilding);

        // 有整图贴图时直接按包围盒中心画，并随进度变亮
        if(hasSprite){
            Draw.color(Color.white, 0.25f + 0.75f * progress);
            Draw.rect(region,
                build.x + c.centerX(r) * tilesize,
                build.y + c.centerY(r) * tilesize,
                r * 90);
            Draw.reset();
            return;
        }

        // 填充
        Draw.color(Pal.accent, 0.12f + 0.4f * progress);
        overlayCell(build.x, build.y, 0, 0);
        for(int i = 0; i < c.links(r); i++){
            overlayCell(build.x, build.y, c.linkX(r, i), c.linkY(r, i));
        }

        // 描边
        Draw.color(Pal.accent, 0.5f + 0.5f * progress);
        Lines.stroke(1f);
        overlayCellOutline(build.x, build.y, 0, 0);
        for(int i = 0; i < c.links(r); i++){
            overlayCellOutline(build.x, build.y, c.linkX(r, i), c.linkY(r, i));
        }

        Draw.reset();
    }

    private static void overlayCell(float cx, float cy, int dx, int dy){
        float half = tilesize / 2f - 1f;
        Fill.square(cx + dx * tilesize, cy + dy * tilesize, half);
    }

    private static void overlayCellOutline(float cx, float cy, int dx, int dy){
        float half = tilesize / 2f - 1f;
        Lines.square(cx + dx * tilesize, cy + dy * tilesize, half);
    }

    /**
     * 拖动放置时的间隔。
     *
     * <p>引擎按 {@code block.size} 判断线条上的方块是否重叠，而我们的 size 恒为 1，
     * 于是每格都会放一个，导致相邻两个异形方块的附属格互相叠加。
     * 这里按形状包围盒把点序列抽稀：水平拖动用宽度、垂直拖动用高度。</p>
     */
    @Override
    public void changePlacementPath(Seq<Point2> points, int rotation){
        ShapeConfig c = shapeConfig;
        if(c == null || points.size <= 1) return;

        boolean horizontal = points.first().y == points.peek().y;
        int step = c.lineStep(horizontal);

        if(step <= 1) return;

        int write = 1;
        Point2 last = points.get(0);

        for(int read = 1; read < points.size; read++){
            Point2 p = points.get(read);
            if(Math.max(Math.abs(p.x - last.x), Math.abs(p.y - last.y)) >= step){
                points.set(write++, p);
                last = p;
            }
        }

        while(points.size > write){
            points.pop();
        }
    }
    /**
     * 放置预览：引擎默认只按 size=1 画一格，这里把整个形状画出来，
     * 否则玩家看到的绿框和实际占地完全不符。
     */
    @Override
    public void drawPlanRegion(BuildPlan plan, Eachable<BuildPlan> list){
        ShapeConfig c = shapeConfig;

        if(c == null || c.linkCount == 0){
            super.drawPlanRegion(plan, list);
            return;
        }

        int r = plan.rotation & 3;

        // 有整图贴图时按包围盒中心画预览
        if(hasSprite){
            Draw.rect(region,
                plan.drawx() + c.centerX(r) * tilesize,
                plan.drawy() + c.centerY(r) * tilesize,
                r * 90);
            return;
        }

        drawPlanCell(plan.drawx(), plan.drawy(), 0, 0, true);
        for(int i = 0; i < c.links(r); i++){
            drawPlanCell(plan.drawx(), plan.drawy(), c.linkX(r, i), c.linkY(r, i), false);
        }
    }

    private static void drawPlanCell(float centerX, float centerY, int dx, int dy, boolean core){
        float wx = centerX + dx * tilesize;
        float wy = centerY + dy * tilesize;
        float half = tilesize / 2f - 1f;

        Draw.color(core ? Pal.accent : Color.white);
        Fill.square(wx, wy, half);
        Lines.stroke(1f);
        Lines.square(wx, wy, half);
    }

    @Override
    public boolean canPlaceOn(Tile tile, Team team, int rotation){
        if(invalidShape || shapeConfig == null || PolyBlockLib.link == null) return false;

        // 移动端是"先预览、再一次性确认"：预览队列里的计划还没进世界，
        // 引擎的逐格校验看不见它们，所以要自己查一遍，否则两个形状可以先叠着排进队列。
        if(overlapsQueued(tile, rotation)) return false;

        // 引擎的 checkNoUnitOverlap 只按 block.size（1x1）查，管不到附属格，
        // 所以压在附属格上的单位不会阻止放置、放下后还会被挤死。这里按整个包围盒补一遍。
        if(unitsOverlap(tile, rotation)) return false;

        ShapeConfig c = shapeConfig;
        int r = rotation & 3;

        for(int i = 0; i < c.links(r); i++){
            int x = tile.x + c.linkX(r, i);
            int y = tile.y + c.linkY(r, i);

            // 复用引擎的逐格校验：深水、实体地板、暗区、迷雾、可替换性、块数上限全都对齐
            if(!Build.validPlaceIgnoreUnits(PolyBlockLib.link, team, x, y, 0, false, false)){
                return false;
            }
        }

        return true;
    }

    /** 形状的包围盒里是否站着单位（含主方块与附属格）。 */
    private boolean unitsOverlap(Tile tile, int rotation){
        ShapeConfig c = shapeConfig;
        int r = rotation & 3;

        int mnx = 0, mxx = 0, mny = 0, mxy = 0;
        for(int i = 0; i < c.links(r); i++){
            mnx = Math.min(mnx, c.linkX(r, i));
            mxx = Math.max(mxx, c.linkX(r, i));
            mny = Math.min(mny, c.linkY(r, i));
            mxy = Math.max(mxy, c.linkY(r, i));
        }

        // anyEntities 的 x,y 是矩形左下角
        float x = (tile.x + mnx) * tilesize;
        float y = (tile.y + mny) * tilesize;
        float w = (mxx - mnx + 1) * tilesize;
        float h = (mxy - mny + 1) * tilesize;

        return Units.anyEntities(x, y, w, h);
    }

    /** 与移动端预览队列（selectPlans）里已排队的计划做形状级重叠检测。 */
    private boolean overlapsQueued(Tile tile, int rotation){
        if(!mobile || control == null) return false;

        Seq<BuildPlan> queued = control.input.selectPlans;
        if(queued == null || queued.size == 0) return false;

        ShapeConfig c = shapeConfig;
        int r = rotation & 3;

        for(int i = 0; i < queued.size; i++){
            BuildPlan p = queued.get(i);
            if(p == null || p.breaking || p.block == null) continue;
            // 跳过自己（确认时队列里还留着正在校验的这一条）
            if(p.x == tile.x && p.y == tile.y) continue;

            if(p.block instanceof PolyBlock other && other.shapeConfig != null){
                ShapeConfig oc = other.shapeConfig;
                int or = p.rotation & 3;

                if(hitsShape(c, r, tile, p.x, p.y)) return true;
                for(int k = 0; k < oc.links(or); k++){
                    if(hitsShape(c, r, tile, p.x + oc.linkX(or, k), p.y + oc.linkY(or, k))) return true;
                }
            }else{
                int s = p.block.size, o = -(s - 1) / 2;
                for(int dx = 0; dx < s; dx++){
                    for(int dy = 0; dy < s; dy++){
                        if(hitsShape(c, r, tile, p.x + o + dx, p.y + o + dy)) return true;
                    }
                }
            }
        }

        return false;
    }

    /** 世界格 (wx,wy) 是否落在"以 tile 为主方块、朝向 r"的形状里。 */
    private static boolean hitsShape(ShapeConfig c, int r, Tile tile, int wx, int wy){
        int dx = wx - tile.x, dy = wy - tile.y;
        if(dx == 0 && dy == 0) return true;
        for(int i = 0; i < c.links(r); i++){
            if(c.linkX(r, i) == dx && c.linkY(r, i) == dy) return true;
        }
        return false;
    }

    @Override
    public void placeBegan(Tile tile, Block previous){
        if(tile == null || tile.build == null || shapeConfig == null) return;
        if(PolyBlockLib.placeholder == null) return;

        // 无限资源（沙盒/编辑器）下跳过占位，和参考库保持一致
        if(state.rules.infiniteResources && !state.isEditor()) return;

        int r = tile.build.rotation & 3;
        ShapeConfig c = shapeConfig;

        for(int i = 0; i < c.links(r); i++){
            int x = tile.x + c.linkX(r, i);
            int y = tile.y + c.linkY(r, i);

            Tile other = world.tile(x, y);
            if(other == null || other.build != null) continue;

            other.setBlock(PolyBlockLib.placeholder, tile.team(), 0);

            if(other.build instanceof PolyPlaceholder.PlaceholderBuild pb){
                pb.bind(tile, this);
            }
        }
    }

    public class PolyBuild extends Building{
        /** 当前绑定的附属方块。 */
        public final Seq<Building> links = new Seq<>();
        /** 形状被破坏（附属格缺失且无法补建）。 */
        public boolean invalid;
        /** 某个附属块被拆掉了，下一帧由主方块走正常拆除流程。 */
        public boolean deconstructQueued;
        /** 已经排了拆除计划，等建造单位过来；期间不补建附属块。 */
        public boolean awaitingDeconstruct;
        /** 排计划的时间，用于超时恢复。 */
        public float awaitingSince;
        /** 正在清理自己的附属块（避免它们反过来触发拆除）。 */
        public boolean removing;

        public ShapeConfig shape(){
            return ((PolyBlock)block).shapeConfig;
        }

        @Override
        public void created(){
            // 地图编辑器里建筑不进更新组，updateTile 不会跑，
            // 所以在这里补一次（延后一帧，避开 Tile.setBlock 的重入）。
            if(state != null && state.isEditor()){
                Core.app.post(this::ensureLinksIfValid);
            }
        }

        private void ensureLinksIfValid(){
            if(isValid()) ensureLinks();
        }

        @Override
        public void placed(){
            // 建成就立刻把附属块铺好。
            // 否则"主方块已放下、附属块要等下一帧"的窗口里，另一个计划会把这块地占掉
            // —— 移动端"一次性确认多个计划"正好会踩中这个窗口。
            ensureLinks();
        }

        @Override
        public void updateTile(){
            // 被当作载荷搬运时 tile 是 emptyTile，绝不能跑结构维护
            if(isPayload()) return;

            // 有附属块被拆掉了：让建造单位去拆主方块
            if(deconstructQueued){
                deconstructQueued = false;
                awaitingDeconstruct = true;
                awaitingSince = Time.time;

                if(isValid()){
                    if(player != null && player.isBuilder()){
                        // 关键：不能直接 Call.beginBreak —— 那只是把方块换成 ConstructBuild，
                        // 真正推进拆除进度的是"带着拆除计划的建造单位"。
                        // 绕过去会出现"建造中、进度 100%"的卡死状态。
                        player.unit().addBuild(new BuildPlan(tile.x, tile.y));
                    }else{
                        // 兜底（联机专用服务器没有本地玩家）：直接开始拆除，但会缺少施工推进
                        Log.warn("[poly] 没有可用的建造单位，直接拆除 (@, @)", tile.x, tile.y);
                        Call.beginBreak(null, team, tile.x, tile.y);
                    }
                }
                return;
            }

            // 等待建造单位来拆的这段时间里不要再补建附属块，否则形状会先"自愈"再被拆。
            if(awaitingDeconstruct){
                if(Time.time - awaitingSince < 5f){
                    return;
                }
                awaitingDeconstruct = false;
            }

            ensureLinks();

            if(invalid){
                Log.warn("[poly] '@' 在 (@, @) 的形状不完整，移除主方块", block.name, tile.x, tile.y);
                tile.remove();
                return;
            }

            // M2：这里暂时没有生产逻辑，先只保证结构正确
        }

        /** 增量补齐/重建附属方块。每 tick 只做类型判断，开销可忽略。 */
        public void ensureLinks(){
            ShapeConfig c = shape();
            if(c == null) return;

            int r = rotation & 3;
            boolean ok = true;

            links.clear();

            for(int i = 0; i < c.links(r); i++){
                int x = tile.x + c.linkX(r, i);
                int y = tile.y + c.linkY(r, i);

                Tile other = world.tile(x, y);
                if(other == null){
                    ok = false;
                    break;
                }

                Building build = other.build;
                PolyLink.LinkBuild lb;

                // 只接管"自己的"或"还没绑定的孤儿"附属块。
                // 接管别人的附属块等于把邻居的形状偷走一格，会导致两个方块互相抢格子。
                if(build instanceof PolyLink.LinkBuild existing && (existing.core == this || existing.core == null)){
                    lb = existing;
                }else{
                    // 空格（含石头/树这类无建筑的可替换物）或施工占位块可以替换；
                    // 别的建筑占着就说明形状被破坏了。
                    boolean replaceable = build == null || build instanceof PolyPlaceholder.PlaceholderBuild;

                    if(!replaceable){
                        ok = false;
                        break;
                    }

                    other.setBlock(PolyBlockLib.link, team, 0);
                    lb = (PolyLink.LinkBuild)other.build;
                }

                lb.bind(this);
                links.add(lb);
            }

            invalid = !ok;
        }

        @Override
        public void onRemoved(){
            // 先立旗：接下来清理附属块时会触发它们各自的 onRemoved，
            // 那些回调不能反过来再请求拆除主方块。
            removing = true;
            deconstructQueued = false;
            awaitingDeconstruct = false;

            boolean editor = state != null && state.isEditor();

            for(int i = 0; i < links.size; i++){
                Building b = links.get(i);
                // 注意：不能用 isValid()——附属块还没完成绑定时它也可能是 false
                if(b == null || b.tile == null || b.tile.build != b) continue;

                if(!editor && PolyBlockLib.placeholder != null){
                    // 拆除/替换期间用占位块顶住附属格，避免形状中途出现空洞
                    Tile t = b.tile;
                    t.setBlock(PolyBlockLib.placeholder, team, 0);
                    if(t.build instanceof PolyPlaceholder.PlaceholderBuild pb){
                        pb.bind(tile, block);
                    }
                }else{
                    b.tile.remove();
                }
            }

            links.clear();
        }

        // 载荷暂不支持：既不能被搬起，也不能接收/进入载荷建筑
        @Override
        public boolean canPickup(){
            return false;
        }

        @Override
        public boolean acceptPayload(Building source, Payload payload){
            return false;
        }

        // 防止主方块把自己的产物"倒"回自己的附属块，造成物品往返
        @Override
        public boolean canDump(Building to, mindustry.type.Item item){
            if(to instanceof PolyLink.LinkBuild lb && lb.core == this) return false;
            return super.canDump(to, item);
        }

        @Override
        public boolean canDumpLiquid(Building to, mindustry.type.Liquid liquid){
            if(to instanceof PolyLink.LinkBuild lb && lb.core == this) return false;
            return super.canDumpLiquid(to, liquid);
        }

        @Override
        public void draw(){
            ShapeConfig c = shape();
            if(c == null) return;

            int r = rotation & 3;

            // 有整图贴图：以包围盒中心为锚点绘制。
            // 正常放置时锚点 = 主方块 + centerOffset；被载荷搬运时载荷位置就是包围盒中心。
            if(poly().hasSprite){
                float ox = isPayload() ? 0f : c.centerX(r) * tilesize;
                float oy = isPayload() ? 0f : c.centerY(r) * tilesize;

                Draw.rect(region, x + ox, y + oy, r * 90);
                return;
            }

            // 没有贴图时的兜底：每个格子画一个队伍色方块 + 描边，主方块用高亮色。
            // 被当作载荷搬运时，把形状的包围盒中心对准载荷位置，
            // 否则引擎会以主方块那格作为"中心"，整体看起来是偏的。
            float ox = 0f, oy = 0f;
            if(isPayload()){
                ox = -c.centerX(r) * tilesize;
                oy = -c.centerY(r) * tilesize;
            }

            drawCell(0, 0, true, ox, oy);
            for(int i = 0; i < c.links(r); i++){
                drawCell(c.linkX(r, i), c.linkY(r, i), false, ox, oy);
            }

            Draw.reset();
        }

        private PolyBlock poly(){
            return (PolyBlock)block;
        }

        private void drawCell(int dx, int dy, boolean core, float ox, float oy){
            float wx = x + dx * tilesize + ox;
            float wy = y + dy * tilesize + oy;
            float half = tilesize / 2f - 1f;

            Draw.color(team.color, core ? 0.9f : 0.55f);
            Fill.square(wx, wy, half);
            Draw.color(core ? Pal.accent : team.color);
            Lines.stroke(1f);
            Lines.square(wx, wy, half);
        }

        @Override
        public void drawSelect(){
            ShapeConfig c = shape();
            if(c == null) return;

            int r = rotation & 3;
            float minX = 0, maxX = 0, minY = 0, maxY = 0;
            for(int i = 0; i < c.links(r); i++){
                minX = Math.min(minX, c.linkX(r, i));
                maxX = Math.max(maxX, c.linkX(r, i));
                minY = Math.min(minY, c.linkY(r, i));
                maxY = Math.max(maxY, c.linkY(r, i));
            }

            float w = (maxX - minX + 1) * tilesize;
            float h = (maxY - minY + 1) * tilesize;
            float cx = x + (minX + maxX) / 2f * tilesize;
            float cy = y + (minY + maxY) / 2f * tilesize;

            Draw.color(Pal.accent);
            Lines.stroke(1f);
            Lines.rect(cx - w / 2f, cy - h / 2f, w, h);
            Draw.reset();
        }
    }
}
