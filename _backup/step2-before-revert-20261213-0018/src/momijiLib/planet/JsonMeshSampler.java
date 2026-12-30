package momijiLib.planet;

import arc.graphics.Color;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.struct.Seq;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.noise.Simplex;
import arc.util.serialization.Jval;
import mindustry.type.Planet;

/**
 * JSON 星球的自定义网格取色器: 支持<b>多层</b> NoiseMesh / SunMesh 叠加.
 *
 * <p>原版 {@code ContentParser.parseMesh} 把 JSON 的 {@code "mesh"} 建成
 * {@code NoiseMesh} / {@code SunMesh} / {@code HexSkyMesh} / {@code MultiMesh} / {@code MatMesh}.</p>
 *
 * <p><b>NoiseMesh</b> 有<b>两套独立</b>的噪声:</p>
 *
 * <pre>
 * 高度(决定半径/遮挡):  Simplex.noise3d(7 + seed, octaves, persistence, scale, 5+x, 5+y, 5+z) * mag
 * 颜色(决定画什么色):  Simplex.noise3d(8 + seed, coct, cper, cscl, 5+x, 5+y, 5+z) > cthresh ? color2 : color1
 * </pre>
 *
 * <p><b>SunMesh</b> 没有高度噪声(半径恒为 {@code planet.radius}), 颜色按噪声高度在 {@code colors[]}
 * 里取一档:</p>
 *
 * <pre>
 * colors[clamp((int)(pow(Simplex.noise3d(0, octaves, persistence, scl, x, y, z), pow) * mag * len))]
 * </pre>
 *
 * <p>多层的可见性由引擎的深度测试决定: 表面半径大的露出来, 半径相同时<b>后画的赢</b>.
 * NoiseMesh 的半径公式是 {@code radius * (1 + getHeight * 0.2)}, 0.2 是
 * {@code MeshBuilder.buildHex(..., 0.2f)} 的高度强度.</p>
 *
 * @since 2026-11-24
 * @author Momiji142857 (with DeepSeek)
 */
public final class JsonMeshSampler{
    /** {@code MeshBuilder.buildHex(mesher, divisions, radius, intensity)} 里的高度强度. */
    private static final float meshIntensity = 0.2f;

    /** 一层网格: 只要知道"这个方向上的半径"和"这个方向上的颜色"就够了. */
    public abstract static class Layer{
        public final float radius;
        public final float minRadius, maxRadius;

        Layer(float radius, float span){
            this.radius = radius;
            this.minRadius = radius * (1f - span);
            this.maxRadius = radius * (1f + span);
        }

        abstract float radiusAt(Vec3 position);

        abstract void colorAt(Vec3 position, Color out);
    }

    /** 两层颜色 + 高度噪声的 NoiseMesh. */
    public static class NoiseLayer extends Layer{
        public final int seed;
        public final int octaves;
        public final float persistence, scale, mag;
        public final int colorOctaves;
        public final float colorPersistence, colorScale, threshold;
        public final Color color1, color2;

        NoiseLayer(int seed, int octaves, float persistence, float scale, float mag,
                   int colorOctaves, float colorPersistence, float colorScale, float threshold,
                   float radius, Color color1, Color color2){
            super(radius, Math.abs(mag) * meshIntensity);

            this.seed = seed;
            this.octaves = octaves;
            this.persistence = persistence;
            this.scale = scale;
            this.mag = mag;
            this.colorOctaves = colorOctaves;
            this.colorPersistence = colorPersistence;
            this.colorScale = colorScale;
            this.threshold = threshold;
            this.color1 = color1;
            this.color2 = color2;
        }

        /** 高度噪声(种子 +7): 决定半径, 也就是谁遮挡谁. */
        float heightNoise(Vec3 position){
            return Simplex.noise3d(7 + seed, octaves, persistence, scale,
                5f + position.x, 5f + position.y, 5f + position.z);
        }

        @Override
        float radiusAt(Vec3 position){
            return radius * (1f + heightNoise(position) * mag * meshIntensity);
        }

        @Override
        void colorAt(Vec3 position, Color out){
            float noise = Simplex.noise3d(8 + seed, colorOctaves, colorPersistence, colorScale,
                5f + position.x, 5f + position.y, 5f + position.z);

            out.set(noise > threshold ? color2 : color1);
            out.a = 1f;
        }
    }

    /** 固定半径、按噪声在色表里取档的 SunMesh. */
    public static class SunLayer extends Layer{
        public final double octaves, persistence, scl, pow, mag;
        public final float colorScale;
        public final Color[] colors;

        SunLayer(double octaves, double persistence, double scl, double pow, double mag,
                 float colorScale, Color[] colors, float radius){
            //没有高度噪声: 半径恒定, 所以 min = max
            super(radius, 0f);

            this.octaves = octaves;
            this.persistence = persistence;
            this.scl = scl;
            this.pow = pow;
            this.mag = mag;
            this.colorScale = colorScale;
            this.colors = colors;
        }

        @Override
        float radiusAt(Vec3 position){
            return radius;
        }

        @Override
        void colorAt(Vec3 position, Color out){
            double height = Math.pow(Simplex.noise3d(0, octaves, persistence, scl,
                position.x, position.y, position.z), pow) * mag;

            int index = Mathf.clamp((int)(height * colors.length), 0, colors.length - 1);
            out.set(colors[index]).mul(colorScale);
            out.a = 1f;
        }
    }

    private final Layer[] layers;
    /** 来源 JSON 的最后修改时间, 用于磁盘缓存失效. */
    public long stamp;
    /** 所有层里"最小半径"的最大值: 比它还小的层不可能露出来. */
    private final float maxMinRadius;

    private JsonMeshSampler(Layer[] layers){
        this.layers = layers;

        float m = -Float.MAX_VALUE;
        for(Layer layer : layers){
            m = Math.max(m, layer.minRadius);
        }
        this.maxMinRadius = m;
    }

    public boolean isEmpty(){
        return layers.length == 0;
    }

    /** 取色: 选半径最大的那层, 平局取靠后的(和引擎的绘制顺序一致). */
    public void color(Vec3 position, Color out){
        Layer best = null;
        float bestRadius = -Float.MAX_VALUE;

        for(Layer layer : layers){
            //剪枝: 最大半径都够不到别人的最小半径, 这层永远赢不了
            if(layer.maxRadius < maxMinRadius) continue;

            float radius = layer.radiusAt(position);

            //用 >= 让靠后的层在平局时胜出
            if(radius >= bestRadius){
                bestRadius = radius;
                best = layer;
            }
        }

        if(best == null){
            out.set(Color.white);
            return;
        }

        best.colorAt(position, out);
    }

    /** 从模组 JSON 里找这颗星球的 mesh 配置; 找不到可用层时返回 null. */
    public static @Nullable JsonMeshSampler find(Planet planet){
        if(planet == null || planet.name == null) return null;

        JsonMeshSampler[] result = {null};

        PlanetJsonScan.forEach((mod, file, planetName, value) -> {
            if(!planetName.equals(planet.name)) return;

            Jval mesh = value.get("mesh");
            if(mesh == null) return;

            result[0] = parse(mesh, planet.radius);

            //记下来源文件的时间戳, 用于磁盘缓存失效
            if(result[0] != null){
                try{
                    result[0].stamp = file.lastModified();
                }catch(Throwable ignored){
                }
            }
        });

        return result[0];
    }

    private static @Nullable JsonMeshSampler parse(Jval spec, float planetRadius){
        Seq<Jval> leaves = new Seq<>();
        collect(spec, leaves, 0);

        Seq<Layer> layers = new Seq<>();

        for(Jval leaf : leaves){
            String type = leaf.getString("type", "NoiseMesh");
            Layer layer = null;

            if(type.equalsIgnoreCase("NoiseMesh")){
                layer = parseNoise(leaf);
            }else if(type.equalsIgnoreCase("SunMesh")){
                layer = parseSun(leaf, planetRadius);
            }

            //其它类型(HexSkyMesh 之类)直接跳过, 不中断整条解析
            if(layer != null) layers.add(layer);
        }

        if(layers.isEmpty()){
            if(leaves.size > 0){
                Log.info("[unwrap] 该星球的 mesh 里没有可用的 NoiseMesh/SunMesh(共 @ 个候选), 不使用 JSON 取色.", leaves.size);
            }
            return null;
        }

        Log.info("[unwrap] JSON mesh: @ 个候选网格, 其中 @ 层参与叠加.", leaves.size, layers.size);

        return new JsonMeshSampler(layers.toArray(Layer.class));
    }

    /** 把数组 / MultiMesh / MatMesh 层层剥开, 收集真正的网格描述. */
    private static void collect(@Nullable Jval spec, Seq<Jval> out, int depth){
        if(spec == null || depth > 8 || out.size > 64) return;

        if(spec.isArray()){
            for(Jval child : spec.asArray()){
                collect(child, out, depth + 1);
            }
            return;
        }

        if(!spec.isObject()) return;

        String type = spec.getString("type", "NoiseMesh");

        if(type.equalsIgnoreCase("MultiMesh")){
            collect(spec.get("meshes"), out, depth + 1);
            return;
        }

        if(type.equalsIgnoreCase("MatMesh")){
            collect(spec.get("mesh"), out, depth + 1);
            return;
        }

        out.add(spec);
    }

    private static @Nullable Layer parseNoise(Jval data){
        int seed = data.getInt("seed", 0);

        //高度噪声(和 parseMesh 完全一致的键名)
        int octaves = Math.max(1, data.getInt("octaves", 1));
        float persistence = data.getFloat("persistence", 0.5f);
        float scale = data.getFloat("scale", 1f);
        float mag = data.getFloat("mag", 0.5f);

        //颜色噪声: 引擎读的是 colorOct/colorPersistence/colorScale/colorThreshold
        int colorOctaves = Math.max(1, data.getInt("colorOct", 1));
        float colorPersistence = data.getFloat("colorPersistence", 0.5f);
        float colorScale = data.getFloat("colorScale", 1f);
        float threshold = data.getFloat("colorThreshold", 0.5f);

        float radius = Math.max(0.01f, data.getFloat("radius", 1f));

        Color col1 = parseColor(data.getString("color1", data.getString("color", "ffffff")));
        Color col2 = parseColor(data.getString("color2", data.getString("color", "ffffff")));

        if(col1 == null || col2 == null) return null;

        return new NoiseLayer(seed, octaves, persistence, scale, mag,
            colorOctaves, colorPersistence, colorScale, threshold, radius, col1, col2);
    }

    private static @Nullable Layer parseSun(Jval data, float planetRadius){
        Jval colorsVal = data.get("colors");
        if(colorsVal == null || !colorsVal.isArray() || colorsVal.asArray().isEmpty()) return null;

        Seq<Color> colors = new Seq<>();
        for(Jval c : colorsVal.asArray()){
            Color parsed = parseColor(c.asString());
            if(parsed == null) return null;
            colors.add(parsed);
        }

        //和原版一致: SunMesh 的半径是 planet.radius, 忽略 JSON 里的 radius
        return new SunLayer(
            data.getFloat("octaves", 1f), data.getFloat("persistence", 0.5f),
            data.getFloat("scl", 1f), data.getFloat("pow", 1f), data.getFloat("mag", 0.5f),
            data.getFloat("colorScale", 1f), colors.toArray(Color.class), planetRadius);
    }

    private static @Nullable Color parseColor(String raw){
        try{
            return Color.valueOf(raw);
        }catch(Throwable t){
            Log.err("[unwrap] JSON mesh 的颜色 '@' 解析失败, 跳过这一层.", raw);
            return null;
        }
    }
}
