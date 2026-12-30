package momijiLib.planet;

import arc.Core;
import arc.graphics.Blending;
import arc.graphics.Color;
import arc.graphics.GL20;
import arc.graphics.Gl;
import arc.graphics.Mesh;
import arc.graphics.VertexAttribute;
import arc.graphics.gl.Shader;
import arc.math.Mathf;
import arc.math.geom.Mat3D;
import arc.math.geom.Vec3;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Time;
import arc.util.noise.Simplex;
import mindustry.graphics.Shaders;
import mindustry.graphics.g3d.GenericMesh;
import mindustry.graphics.g3d.PlanetGrid;
import mindustry.graphics.g3d.PlanetGrid.Ptile;
import mindustry.graphics.g3d.PlanetParams;
import mindustry.type.Planet;

import java.util.ArrayDeque;
import java.util.Arrays;

/**
 * 戴森云层: 在星球外包一层"固定排列的独立板片".
 *
 * <p>和原版 {@code HexSkyMesh} 的区别:</p>
 * <ul>
 *     <li>原版云是"整片连续的壳", 用噪声阈值决定哪里不画; 这里反过来, 先把格子按
 *     <b>最远点采样</b>选成一个稀疏集合, 只画被选中的格子, 于是每枚板片都是独立的;</li>
 *     <li>原版每片格子直接贴合球面(顶点共享网格角点); 这里把每枚板片的角点朝本格中心
 *     内缩 {@link #inset}, 再整体抬到 {@code radius * (1 + height)}, 所以看起来是"浮在
 *     球外的一层鳞片", 片与片之间留有真正的空隙;</li>
 *     <li>整层可以绕轴自转({@link #speed}), 语义和 {@code HexSkyMesh} 的 speed 一致;</li>
 *     <li>可选双面: 每枚板片额外生成一份反向绕序的几何(用 {@link #backColor}),
 *     配合关闭深度测试, 让被星球挡住的<b>远侧</b>也能看见, 并且正反两色不同.</li>
 * </ul>
 *
 * <p><b>为什么"间距"是图距离而不是坐标差:</b> 星球网格是二十面体细分(12 个五边形 +
 * 若干六边形), 球面上没有全局整数坐标系. 这里把间距定义成"两枚板片之间至少隔几个格子"
 * 的<b>网格步数</b>: 最远点采样保证任意两枚板片的图距离 &gt;= {@link #spacing}, 同时让
 * 最小间距尽可能大、疏密尽可能均匀(蓝噪声)。</p>
 *
 * <p><b>双面是怎么实现的:</b> 板片是平面多边形, 绕序决定它朝向哪边. 正面几何用正常绕序,
 * 背面几何把每个三角形的后两个顶点交换(绕序反向). 开着背面剔除时, 近侧板片只有正面几何
 * 朝相机, 远侧板片只有背面几何朝相机 —— 于是"近侧一色、远侧另一色"不需要任何逐帧判断,
 * 完全由 GPU 的剔除完成. 唯一要额外做的是关掉这一层的深度测试, 否则半径 r 的星球本体会
 * 把远侧整片挡掉.</p>
 *
 * <p>顶点布局和 {@code MeshBuilder} 完全一致(position3 + normal + color + a_emissive),
 * 所以可以直接用 {@code Shaders.planet}, 光照/自发光都沿用原版星球那条路径。</p>
 *
 * @since 2026-11-20
 * @author Momiji142857 (with DeepSeek)
 */
public class DysonCloudMesh implements GenericMesh{

    // ---------------- JSON 可配置字段 ----------------

    /** 网格细分级别, 决定板片的基础尺寸. 4 = 812 格, 5 = 2432 格, 6 = 7292 格. */
    public int divisions = 5;
    /** 最小间距, 单位是"格子步数". 2 表示两枚板片之间至少隔 1 个空格. 建议 2~6. */
    public int spacing = 3;
    /** 起始相位, 让不同星球/不同层的排列不一样; 同 seed 必定得到同一套位置. */
    public int seed = 0;
    /**
     * 是否反转初始格点语义(默认 false).
     *
     * <p>反转 = 取补集: 原来是片的地方变空地, 原来是空地的地方变片. 顺序很关键——
     * 它发生在 {@link #select()} 之后、噪声之前, 所以噪声是叠在"反转后的基底"上的,
     * 不会被反转覆盖掉.</p>
     *
     * <p>注意补集会接近"整壳": 稀疏格点只占很小一部分, 取补之后板片数量会暴涨
     * (divisions=6 / spacing=3 时从 655 变成 6637), 顶点量也随之增加.</p>
     */
    public boolean invert = false;
    /** 每枚板片朝本格中心内缩的比例. 0 = 板片相贴, 0.5 = 缩到一半, 越大越"碎". */
    public float inset = 0.22f;
    /** 相对半径的抬高量. 0.06 表示浮在 1.06 倍半径处. */
    public float height = 0.06f;
    /** 整层自转速度, 语义同 {@code HexSkyMesh#speed}. 0 = 不转. */
    public float speed = 0.05f;
    /** 每枚板片的亮度抖动幅度(0~1), 用来避免整层像一块塑料. */
    public float colorJitter = 0.12f;
    /** 自发光强度(0~1). >0 时板片在暗面也会发亮. */
    public float emissive = 0f;
    /** 板片正面(朝向相机那一侧)的颜色. */
    public Color color = Color.valueOf("8fe8ff");

    /** 是否也绘制背面(被星球挡住的那一侧). false = 只有近侧可见. */
    public boolean showBack = true;
    /** 背面颜色. 建议比 {@link #color} 暗/冷一些, 才有"隔着球看过去"的层次. */
    public Color backColor = Color.valueOf("3f6f86");
    /**
     * 背面是否用"透视"方式画(关深度 + 半透明).
     *
     * <p>{@code false}(默认, 物理遮挡): 保持深度测试, 远侧板片只会在<b>星球轮廓之外</b>
     * 露出来, 于是壳层比星球大时远侧自然变成一圈环——这是几何上正确的遮挡, 观感也最自然.</p>
     *
     * <p>{@code true}(透视/xray): 关掉深度, 远侧整片可见并覆盖在星球圆面上,
     * 靠 {@link #backAlpha} 做成半透明. 这是风格化效果, 不是物理遮挡.</p>
     */
    public boolean seeThrough = false;
    /**
     * 透视模式下背面的不透明度(0~1). 只在 {@link #seeThrough} 为 true 时生效.
     */
    public float backAlpha = 0.45f;

    /** 是否替换掉原版云层. false = 原版云 + 戴森层叠加. */
    public boolean replaceVanilla = false;
    /** 在星球扇区地图(正在浏览这颗星球的扇区)时是否隐藏, 避免挡住扇区. */
    public boolean hideInMap = false;

    // ---------------- 噪声: 模拟"没建设完" ----------------

    /** 是否启用噪声(默认关闭). */
    public boolean noise = false;
    /**
     * 噪声区域的处理方向, 只接受布尔值:
     * {@code false} = 挖空, {@code true} = 填满.
     *
     * <p>区域定义和方向无关, 永远是 {@code 噪声 > noiseThreshold}. 所以同一组噪声参数下,
     * 填满和挖空影响的<b>形状完全一致</b>, 只是对区域内的格子做相反的事.</p>
     */
    public boolean noiseFill = false;
    /** 噪声阈值: 高于它的格子才算"落在区域内", 低于它的格子保持原样. */
    public float noiseThreshold = 0.55f;
    /** 噪声叠加层数, 同原版云的 octaves. 越大细节越多. */
    public int noiseOctaves = 3;
    /** 噪声持续度, 同原版云的 persistence. 越小越平缓. */
    public float noisePersistence = 0.5f;
    /** 噪声缩放, 同原版云的 scl. 越大特征越碎; 1~3 之间是"几大片". */
    public float noiseScale = 2.4f;
    /** 噪声种子偏移, 用来在不改排列(seed)的前提下换一种区域形状. */
    public int noiseSeed = 0;
    /**
     * 程序化控制方向的入口.
     *
     * @param fill {@code true} = 把区域填满, {@code false} = 把区域挖空
     */
    public void setNoiseFill(boolean fill){
        this.noiseFill = fill;
    }

    // ---------------- 运行时状态 ----------------

    public final Planet planet;
    private final Shader shader = Shaders.planet;
    private final Mat3D mat = new Mat3D();

    private Mesh mesh;
    /** 背面几何; showBack 为 false 时为 null. */
    private Mesh backMesh;
    private int plates;
    private boolean[] selection;
    /** 噪声挖掉/填上的格子数, 只用于日志. */
    private int removedByNoise, addedByNoise;
    /** 只在第一次真正渲染时打一条日志, 用来区分"没建网格"和"建了但没画出来". */
    private boolean loggedFirstRender;

    //构建期间复用的临时对象, 避免每个板片都 new
    private final Vec3[] pts = new Vec3[6];
    private final Vec3 center = new Vec3();
    private final Color tmpColor = new Color();

    public DysonCloudMesh(Planet planet){
        this.planet = planet;
        for(int i = 0; i < pts.length; i++) pts[i] = new Vec3();
    }

    /** 实际生成的板片数量; 0 表示这次配置什么都没选出来. */
    public int plates(){
        return plates;
    }

    public float relRot(){
        return Time.globalTime * speed / 40f;
    }

    /**
     * 只做选点, 不碰 GL. 用于在 {@code loadContent()} 阶段先算出板片数量并打日志,
     * 真正的网格构建仍然留在 {@code Planet.load()} 的 GL 线程里做.
     *
     * @return 板片数量
     */
    public int prepare(){
        PlanetGrid grid = PlanetGrid.create(Mathf.clamp(divisions, 1, 8));

        //顺序: 选点 -> 反转 -> 噪声. 反转必须在噪声之前, 否则噪声结果会被整体翻掉.
        selection = select(grid, Math.max(2, spacing), seed);

        if(invert){
            for(int i = 0; i < selection.length; i++){
                selection[i] = !selection[i];
            }
        }

        if(noise){
            applyNoise(grid);
        }

        int count = 0;
        for(boolean b : selection){
            if(b) count++;
        }
        plates = count;
        return count;
    }

    /**
     * 程序化控制是否反转初始格点.
     *
     * @param invert {@code true} = 取补集(片变空、空变片), {@code false} = 正常
     */
    public void setInvert(boolean invert){
        this.invert = invert;
    }

    /**
     * 噪声区域处理: 只碰 {@code 噪声 > noiseThreshold} 的格子, 其余保持稀疏格点不变.
     *
     * <p>区域只由噪声和阈值决定, 与方向无关; {@link #noiseFill} 只是决定对区域内的格子
     * "填"还是"挖". 所以同参数下两种模式的影响范围完全一致.</p>
     */
    private void applyNoise(PlanetGrid grid){
        float at = Mathf.clamp(noiseThreshold, 0f, 1f);
        int touched = 0;
        removedByNoise = 0;
        addedByNoise = 0;

        for(Ptile t : grid.tiles){
            //低于阈值: 完全不动
            if(noiseAt(t.v) <= at) continue;

            touched++;

            if(noiseFill){
                if(!selection[t.id]) addedByNoise++;
                selection[t.id] = true;
            }else{
                if(selection[t.id]) removedByNoise++;
                selection[t.id] = false;
            }
        }

        Log.info("[dyson] 噪声(@): 区域内 @ 格, 实际填上 @ / 挖掉 @ (阈值>@, octaves=@, persistence=@, scale=@).",
            noiseFill ? "填满" : "挖空", touched,
            noiseFill ? addedByNoise : 0, noiseFill ? 0 : removedByNoise,
            at, noiseOctaves, noisePersistence, noiseScale);
    }

    /** 噪声取值, 和原版云层用的是同一个 Simplex. */
    private float noiseAt(Vec3 v){
        return Simplex.noise3d(seed + noiseSeed + 7919, noiseOctaves, noisePersistence, noiseScale, v.x, v.y, v.z);
    }

    /** 是否已经算过选点. */
    public boolean prepared(){
        return selection != null;
    }

    /**
     * 按当前字段构建网格. 必须在 GL 线程调用(即 {@code Planet.load()} 里通过
     * {@code cloudMeshLoader} 调用), 不能放到服务端.
     */
    public void build(){
        //幂等: loader 万一被调用多次, 不能重复创建 GL 资源
        if(mesh != null && !mesh.isDisposed()) return;

        if(selection == null && prepare() == 0){
            Log.warn("[dyson] 星球 '@' 在 divisions=@ / spacing=@ 下没有选中任何格子, 该层跳过.",
                planet.name, divisions, spacing);
            return;
        }

        PlanetGrid grid = PlanetGrid.create(Mathf.clamp(divisions, 1, 8));
        boolean[] selected = selection;

        int count = plates, verts = 0;
        for(int i = 0; i < grid.tiles.length; i++){
            if(!selected[i]) continue;
            //n 边形拆成 n-2 个三角形
            verts += (grid.tiles[i].corners.length - 2) * 3;
        }

        if(count == 0){
            Log.warn("[dyson] 星球 '@' 在 divisions=@ / spacing=@ 下没有选中任何格子, 该层跳过.",
                planet.name, divisions, spacing);
            return;
        }

        //顶点属性必须和 MeshBuilder 保持一致, 否则 planet.vert 里的 a_normal 对不上.
        //GL3.3 / 移动端会把法线压成 4 字节 packed 形式, 这里照抄同样的判断.
        boolean pack = Core.gl30 != null && (Core.app.isMobile() || Core.graphics.getGLVersion().atLeast(3, 3));
        int stride = pack ? 6 : 8;

        mesh = createMesh(fill(new float[verts * stride], grid, selected, pack, stride, false), verts, pack);

        if(showBack){
            backMesh = createMesh(fill(new float[verts * stride], grid, selected, pack, stride, true), verts, pack);
        }

        plates = count;
        Log.info("[dyson] 星球 '@': @ 枚板片 (divisions=@, spacing=@, inset=@, height=@, 反转=@, 双面=@, 背面alpha=@, 噪声=@/@ 挖@填@).",
            planet.name, plates, divisions, spacing, inset, height, invert, showBack, backAlpha,
            noise, noiseFill ? "填满" : "挖空", removedByNoise, addedByNoise);
    }

    @Override
    public void render(PlanetParams params, Mat3D projection, Mat3D transform){
        if(mesh == null || mesh.isDisposed()) return;

        //可选保护: 正在这颗星球的扇区地图上时不画, 免得挡住扇区.
        //注意要同时判断 drawUi: 星球背景(rules.planetBackground)也是 uiAlpha=1, 但 drawUi=false,
        //那种情况必须照常显示, 否则戴森层在当地图背景里会凭空消失.
        if(hideInMap && params.drawUi && params.planet == planet && Mathf.zero(1f - params.uiAlpha, 0.01f)) return;

        if(!loggedFirstRender){
            loggedFirstRender = true;
            Log.info("[dyson] 首次渲染 '@': @ 枚板片, 半径=@ (planet.radius=@, height=@, 双面=@).",
                planet.name, plates, planet.radius * (1f + height), planet.radius, height, showBack);
        }

        float rot = planet.getRotation() + relRot();

        //透视模式: 背面先画. 必须关深度(否则永远被星球挡住), 并且走 Shaders.clouds,
        //因为 planet.vert 把输出 alpha 硬编码成 1.0, 拿不到半透明.
        if(backMesh != null && !backMesh.isDisposed() && seeThrough){
            Shaders.clouds.planet = planet;
            Shaders.clouds.lightDir.set(planet.solarSystem.position).sub(planet.position).rotate(Vec3.Y, rot).nor();
            Shaders.clouds.ambientColor.set(planet.solarSystem.lightColor);
            Shaders.clouds.alpha = backAlpha;

            Shaders.clouds.bind();
            Shaders.clouds.setUniformMatrix4("u_proj", projection.val);
            Shaders.clouds.setUniformMatrix4("u_trans", mat.setToTranslation(planet.position).rotate(Vec3.Y, rot).val);
            Shaders.clouds.apply();

            Blending.normal.apply();
            Gl.disable(Gl.depthTest);
            backMesh.render(Shaders.clouds, Gl.triangles);
            Gl.enable(Gl.depthTest);
        }

        Shaders.planet.planet = planet;
        Shaders.planet.emissive = emissive > 0f;
        Shaders.planet.lightDir.set(planet.solarSystem.position).sub(planet.position).rotate(Vec3.Y, rot).nor();
        Shaders.planet.ambientColor.set(planet.solarSystem.lightColor);

        shader.bind();
        shader.setUniformMatrix4("u_proj", projection.val);
        shader.setUniformMatrix4("u_trans", mat.setToTranslation(planet.position).rotate(Vec3.Y, rot).val);
        shader.apply();

        //物理遮挡模式: 背面几何照常参与深度测试, 于是只有超出星球轮廓的那部分才会露出来.
        //壳层半径比星球大得越多, 远侧露出的环就越宽.
        if(backMesh != null && !backMesh.isDisposed() && !seeThrough){
            backMesh.render(shader, Gl.triangles);
        }

        mesh.render(shader, Gl.triangles);
    }

    @Override
    public void dispose(){
        if(mesh != null){
            mesh.dispose();
            mesh = null;
        }
        if(backMesh != null){
            backMesh.dispose();
            backMesh = null;
        }
    }

    // ---------------- 内部实现 ----------------

    /** 把选定板片写进顶点数组. {@code back = true} 时用背面颜色 + 反向绕序. */
    private float[] fill(float[] data, PlanetGrid grid, boolean[] selected, boolean pack, int stride, boolean back){
        Color base = back ? backColor : color;
        float scale = planet.radius * (1f + height);
        int idx = 0;

        for(Ptile t : grid.tiles){
            if(!selected[t.id]) continue;

            center.set(t.v);

            //每片一个确定性的亮度抖动
            float jitter = 1f + hash(t.id, seed) * (2f * colorJitter) - colorJitter;
            tmpColor.set(
                Mathf.clamp(base.r * jitter),
                Mathf.clamp(base.g * jitter),
                Mathf.clamp(base.b * jitter),
                1f
            );
            float colBits = tmpColor.toFloatBits();

            //a_emissive 的 alpha 是自发光强度, rgb 是自发光颜色
            tmpColor.set(base.r, base.g, base.b, emissive);
            float emiBits = tmpColor.toFloatBits();

            int n = t.corners.length;
            for(int i = 0; i < n; i++){
                inset(t.corners[i].v, center, inset, scale, pts[i]);
            }

            //正面: 绕序 (0, i, i+1), 和 MeshBuilder 完全一致;
            //背面: 交换后两个顶点, 绕序反向, 于是只有从内侧看才不会被剔除.
            for(int i = 1; i < n - 1; i++){
                idx = write(data, idx, stride, pack, pts[0], center, colBits, emiBits);
                if(back){
                    idx = write(data, idx, stride, pack, pts[i + 1], center, colBits, emiBits);
                    idx = write(data, idx, stride, pack, pts[i], center, colBits, emiBits);
                }else{
                    idx = write(data, idx, stride, pack, pts[i], center, colBits, emiBits);
                    idx = write(data, idx, stride, pack, pts[i + 1], center, colBits, emiBits);
                }
            }
        }

        return data;
    }

    private static Mesh createMesh(float[] data, int verts, boolean pack){
        Seq<VertexAttribute> attrs = Seq.with(VertexAttribute.position3);
        attrs.add(pack ? VertexAttribute.packedNormal : VertexAttribute.normal);
        attrs.add(VertexAttribute.color);
        attrs.add(new VertexAttribute(4, GL20.GL_UNSIGNED_BYTE, true, "a_emissive"));

        Mesh mesh = new Mesh(true, verts, 0, attrs.toArray(VertexAttribute.class));
        mesh.getVerticesBuffer().limit(mesh.getVerticesBuffer().capacity());
        mesh.getVerticesBuffer().position(0);
        mesh.getVerticesBuffer().put(data);
        mesh.getVerticesBuffer().limit(mesh.getVerticesBuffer().position());

        return mesh;
    }

    /**
     * 最远点采样: 每轮挑"离已选板片最远"的格子, 直到最近距离小于 spacing.
     *
     * <p>结果是极大 {@code spacing}-分离集: 任意两枚板片的图距离 &gt;= spacing,
     * 且分布接近蓝噪声(比按 id 顺序贪心均匀得多), 代价是 O(选中数 × 全图 BFS).</p>
     */
    private static boolean[] select(PlanetGrid grid, int spacing, int seed){
        int n = grid.tiles.length;
        int[] nearest = new int[n];
        Arrays.fill(nearest, Integer.MAX_VALUE);

        boolean[] selected = new boolean[n];
        int[] dist = new int[n];
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        //用 seed 转出一个起始方向, 让不同 seed 得到不同相位
        Vec3 dir = new Vec3(0f, 0f, 1f)
            .rotate(Vec3.Y, (seed * 37f) % 360f)
            .rotate(Vec3.X, (seed * 61f) % 180f - 90f)
            .nor();

        int cur = 0;
        float bestDot = -2f;
        for(Ptile t : grid.tiles){
            float d = t.v.dot(dir);
            if(d > bestDot){
                bestDot = d;
                cur = t.id;
            }
        }

        while(true){
            selected[cur] = true;

            //整图 BFS: 更新每个格子到"最近的已选板片"的图距离
            Arrays.fill(dist, -1);
            queue.clear();
            queue.add(cur);
            dist[cur] = 0;

            while(!queue.isEmpty()){
                int c = queue.poll();
                for(Ptile nb : grid.tiles[c].tiles){
                    if(nb == null || dist[nb.id] >= 0) continue;
                    dist[nb.id] = dist[c] + 1;
                    nearest[nb.id] = Math.min(nearest[nb.id], dist[nb.id]);
                    queue.add(nb.id);
                }
            }
            nearest[cur] = 0;

            int next = -1, best = -1;
            for(int i = 0; i < n; i++){
                if(selected[i]) continue;
                if(nearest[i] > best){
                    best = nearest[i];
                    next = i;
                }
            }

            if(next < 0 || best < spacing) break;
            cur = next;
        }

        return selected;
    }

    /** 把角点朝本格中心内缩, 再抬到 {@code radius * (1 + height)}. */
    private static void inset(Vec3 corner, Vec3 center, float inset, float scale, Vec3 out){
        out.set(
            center.x + (corner.x - center.x) * (1f - inset),
            center.y + (corner.y - center.y) * (1f - inset),
            center.z + (corner.z - center.z) * (1f - inset)
        );
        out.nor().scl(scale);
    }

    private static int write(float[] data, int idx, int stride, boolean pack, Vec3 pos, Vec3 nor, float colBits, float emiBits){
        data[idx] = pos.x;
        data[idx + 1] = pos.y;
        data[idx + 2] = pos.z;

        if(pack){
            data[idx + 3] = packNormal(nor.x, nor.y, nor.z);
            data[idx + 4] = colBits;
            data[idx + 5] = emiBits;
            return idx + 6;
        }else{
            data[idx + 3] = nor.x;
            data[idx + 4] = nor.y;
            data[idx + 5] = nor.z;
            data[idx + 6] = colBits;
            data[idx + 7] = emiBits;
            return idx + 8;
        }
    }

    /**
     * 和 {@code MeshBuilder#packNormals} 完全相同的打包方式.
     * 这是个私有静态方法, 没法复用, 只能照抄一份; 改引擎版本时要同步检查.
     */
    private static float packNormal(float x, float y, float z){
        int xs = x < -1f / 512f ? 1 : 0;
        int ys = y < -1f / 512f ? 1 : 0;
        int zs = z < -1f / 512f ? 1 : 0;

        int vi =
            zs << 29 | ((int)(z * 511 + (zs << 9)) & 511) << 20 |
            ys << 19 | ((int)(y * 511 + (ys << 9)) & 511) << 10 |
            xs << 9 | ((int)(x * 511 + (xs << 9)) & 511);
        return Float.intBitsToFloat(vi);
    }

    /** 确定性哈希, 返回 [0, 1). */
    private static float hash(int id, int seed){
        int h = id * 0x9E3779B1 + seed * 0x85EBCA77;
        h ^= h >>> 16;
        h *= 0x7FEB352D;
        h ^= h >>> 15;
        return (h & 0x7fffffff) / (float)0x7fffffff;
    }
}
