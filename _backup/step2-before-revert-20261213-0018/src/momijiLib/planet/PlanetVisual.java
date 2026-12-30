package momijiLib.planet;

import arc.graphics.Color;
import arc.math.Mathf;
import arc.math.geom.Vec3;
import arc.util.noise.Simplex;
import mindustry.graphics.Shaders;
import mindustry.graphics.g3d.*;
import mindustry.type.Planet;

/**
 * 程序化星球外观构建器.
 *
 * <p>完全不依赖贴图: 高度和颜色都由 {@link Simplex} 3D 噪声在网格生成时算出来,
 * 所以可以随便加星球而不用准备美术资源. 想换成贴图/自定义模型时, 只要替换
 * {@link Planet#meshLoader} 即可, 其余参数(云层/大气/光照/相机)照旧生效.</p>
 *
 * <p>用法:</p>
 * <pre>
 * Planet p = PlanetVisual.create("verdant", Planets.sun, 1f, PlanetVisual.Style.terran, 1337, 5);
 * </pre>
 *
 * <p>注意几个和原版一致但容易踩的点:</p>
 * <ul>
 *     <li>mesh 只在 {@code Planet.load()} 里生成, 服务端 {@code headless} 时 {@code mesh} 为 null;</li>
 *     <li>{@code divisions} 直接决定网格密度: 每级 ×3. 5 级 = 2432 个面, 6 级 = 7292,
 *     到 7 级面数超过 65535 就只能退化成非索引网格(顶点数暴涨), 所以 5~6 级是性价比最高的区间;</li>
 *     <li>颜色的 alpha 通道不是透明度, 而是"反光强度": {@code planet.vert} 里
 *     {@code albedo = 1 - a_color.a}, 所以水面/熔岩把 alpha 设成 0 才会有太阳高光.</li>
 * </ul>
 *
 * @since 2026-11-20
 * @author Momiji142857 (with DeepSeek)
 */
public final class PlanetVisual{

    /** 预设风格. */
    public enum Style{
        /** 类地: 深海 / 浅海 / 植被 / 高山 / 极冠. */
        terran,
        /** 火山: 玄武岩地表 + 低洼处熔岩自发光. */
        volcanic,
        /** 冰封: 冰海 + 雪原 + 蓝色裂隙. */
        glacial,
        /** 气态: 完美球面, 靠条带云表现层次. */
        gas
    }

    private PlanetVisual(){
    }

    /**
     * 新建一颗纯外观星球(没有扇区, 不能着陆).
     *
     * <p>默认 {@code visible = false}, 也就是不参与常规星球界面的渲染; 需要在
     * {@link PlanetPreviewDialog} 里才会被临时点亮. 想要它出现在战役星图里, 把
     * {@code visible} 改回 true 即可.</p>
     */
    public static Planet create(String name, Planet parent, float radius, Style style, int seed, int divisions){
        Planet planet = new Planet(name, parent, radius);
        style(planet, style, seed, divisions);
        return planet;
    }

    /** 给已有星球套一套外观(会覆盖 meshLoader / cloudMeshLoader 与大气/相机参数). */
    public static void style(Planet planet, Style style, int seed, int divisions){
        Surface surface = new Surface(style, seed);
        float intensity = style == Style.gas ? 0f : 0.22f;

        planet.meshLoader = () -> new SurfaceMesh(planet, surface, divisions, intensity, surface.isEmissive());

        //纯外观星球没有扇区, 也就没有战役意义: 不进列表, 不能点选, 不画轨道圈
        planet.drawOrbit = false;
        planet.accessible = false;
        planet.alwaysUnlocked = false;
        planet.visible = false;
        planet.updateLighting = false;
        planet.icon = "planet";

        //相机: 0.1 的 camRadius 让球体贴边时不会顶到屏幕边缘
        planet.camRadius = 0.1f;
        planet.minZoom = 0.6f;
        planet.maxZoom = 2.4f;

        //大气默认参数; 具体风格下面再覆盖
        planet.hasAtmosphere = true;
        planet.atmosphereRadIn = 0.02f;
        planet.atmosphereRadOut = 0.3f;

        switch(style){
            case terran -> {
                planet.atmosphereColor.set(0.34f, 0.60f, 0.95f);
                planet.landCloudColor.set(1f, 1f, 1f, 0.5f);
                planet.iconColor.set(0.55f, 0.85f, 0.55f);
                planet.cloudMeshLoader = () -> new MultiMesh(
                    //两层云: 速度快一点的那层更薄, 慢的那层更厚
                    new HexSkyMesh(planet, seed + 1, 0.13f, 0.13f, cloudDivisions(divisions),
                        new Color(1f, 1f, 1f, 0.7f), 2, 0.45f, 0.95f, 0.42f),
                    new HexSkyMesh(planet, seed + 2, 0.05f, 0.17f, cloudDivisions(divisions),
                        new Color(0.88f, 0.94f, 1f, 0.55f), 2, 0.5f, 1.25f, 0.47f)
                );
            }
            case volcanic -> {
                planet.atmosphereColor.set(0.95f, 0.35f, 0.12f);
                planet.landCloudColor.set(0.55f, 0.22f, 0.15f, 0.45f);
                planet.iconColor.set(0.95f, 0.45f, 0.22f);
                planet.bloom = true;
                planet.atmosphereRadOut = 0.26f;
                planet.cloudMeshLoader = () -> new HexSkyMesh(planet, seed + 3, 0.22f, 0.11f, cloudDivisions(divisions),
                    new Color(0.35f, 0.16f, 0.12f, 0.55f), 2, 0.55f, 1.4f, 0.5f);
            }
            case glacial -> {
                planet.atmosphereColor.set(0.55f, 0.78f, 0.95f);
                planet.landCloudColor.set(0.9f, 0.95f, 1f, 0.5f);
                planet.iconColor.set(0.72f, 0.88f, 1f);
                planet.atmosphereRadOut = 0.24f;
                planet.cloudMeshLoader = () -> new HexSkyMesh(planet, seed + 4, 0.07f, 0.12f, cloudDivisions(divisions),
                    new Color(1f, 1f, 1f, 0.6f), 2, 0.5f, 1.1f, 0.45f);
            }
            case gas -> {
                planet.atmosphereColor.set(0.86f, 0.68f, 0.45f);
                planet.landCloudColor.set(0.9f, 0.8f, 0.6f, 0.4f);
                planet.iconColor.set(0.9f, 0.74f, 0.5f);
                planet.atmosphereRadOut = 0.45f;
                //气态星球靠多层云叠出"深度", 所以云层偏移比别的风格大
                planet.cloudMeshLoader = () -> new MultiMesh(
                    new HexSkyMesh(planet, seed + 5, 0.09f, 0.14f, cloudDivisions(divisions),
                        new Color(1f, 0.92f, 0.78f, 0.45f), 3, 0.6f, 1.6f, 0.34f),
                    new HexSkyMesh(planet, seed + 6, 0.05f, 0.2f, cloudDivisions(divisions),
                        new Color(0.95f, 0.8f, 0.6f, 0.35f), 3, 0.6f, 2.1f, 0.28f)
                );
            }
        }
    }

    /** 云层网格比地表低一级: 云本来就模糊, 没必要用满密度. */
    private static int cloudDivisions(int surfaceDivisions){
        return Math.max(3, surfaceDivisions - 1);
    }

    /**
     * 星球表面: 同时提供高度和颜色.
     *
     * <p>{@link HexMesher#getHeight} 的返回值会被 {@link MeshBuilder} 按
     * {@code (1 + h * intensity) * radius} 缩放, 所以 1 就是"半径的一倍".</p>
     */
    public static class Surface implements HexMesher{
        public final Style style;
        public final int seed;

        public Surface(Style style, int seed){
            this.style = style;
            this.seed = seed;
        }

        @Override
        public boolean isEmissive(){
            return style == Style.volcanic;
        }

        @Override
        public float getHeight(Vec3 position){
            if(style == Style.gas) return 0f;

            //注意: arc 的 Simplex.noise3d 返回的是 [0, 1], 不是 [-1, 1].
            //不先减 0.5 再乘 2 的话, 所有 "低于海平面/低于熔岩线" 的分支永远不会命中.
            float base = Simplex.noise3d(seed, 5, 0.5, 1.35, position.x, position.y, position.z) * 2f - 1f;

            return switch(style){
                //火山把噪声翻过来: 噪声低的地方变成盆地, 熔岩灌在里面
                case volcanic -> -base * 0.7f;
                //冰封起伏小, 免得冰原看起来像山脉
                case glacial -> base * 0.6f;
                default -> base;
            };
        }

        @Override
        public void getColor(Vec3 position, Color out){
            switch(style){
                case terran -> terranColor(position, out);
                case volcanic -> volcanicColor(position, out);
                case glacial -> glacialColor(position, out);
                case gas -> gasColor(position, out);
            }
        }

        @Override
        public void getEmissiveColor(Vec3 position, Color out){
            if(style != Style.volcanic){
                out.set(0f, 0f, 0f, 0f);
                return;
            }

            //越接近盆地中心越亮; alpha 是自发光强度, 0 表示完全不发光
            float h = getHeight(position);
            float glow = Mathf.clamp((-0.30f - h) * 3f);
            out.set(1f, 0.42f, 0.08f, glow * 0.85f);
        }

        private void terranColor(Vec3 position, Color out){
            float h = getHeight(position);
            float lat = Math.abs(position.y);

            //极冠边界用噪声扰动一下, 否则在等距投影上是一条笔直的分界线
            float polar = Simplex.noise3d(seed + 91, 3, 0.5, 6f, position.x, position.y, position.z);
            float iceLine = 0.855f + (polar - 0.5f) * 0.07f;

            if(lat > iceLine){
                out.set(0.88f, 0.93f, 0.98f, 1f);            //极冠
            }else if(h < -0.05f){
                out.set(0.03f, 0.14f, 0.36f, 0f);            //深海: a=0 → 强高光
            }else if(h < 0.06f){
                out.set(0.09f, 0.33f, 0.53f, 0.2f);          //浅海
            }else if(h > 0.52f){
                out.set(0.44f, 0.42f, 0.40f, 1f);            //高山裸岩
            }else{
                //纬度越高越干燥, 再叠一点噪声让植被带不那么规整
                float n = Simplex.noise3d(seed + 71, 3, 0.5, 3.1, position.x, position.y, position.z);
                float dry = Mathf.clamp((lat - 0.2f) / 0.45f) * 0.55f + Mathf.clamp(n) * 0.3f;
                out.set(
                    Mathf.lerp(0.12f, 0.52f, dry),
                    Mathf.lerp(0.46f, 0.44f, dry),
                    Mathf.lerp(0.15f, 0.22f, dry),
                    1f
                );
            }
        }

        private void volcanicColor(Vec3 position, Color out){
            float h = getHeight(position);

            if(h < -0.30f){
                out.set(1f, 0.34f, 0.06f, 0f);               //熔岩: 光滑
            }else if(h < -0.14f){
                out.set(0.42f, 0.12f, 0.05f, 0.55f);         //冷却边缘
            }else{
                float v = Mathf.clamp(0.09f + h * 0.22f, 0.07f, 0.32f);
                out.set(v, v * 0.93f, v * 0.9f, 1f);         //玄武岩
            }
        }

        private void glacialColor(Vec3 position, Color out){
            float h = getHeight(position);

            if(h < -0.02f){
                out.set(0.14f, 0.34f, 0.47f, 0.1f);          //冰海: 压暗一点, 和雪原拉开对比
                return;
            }

            float crack = Simplex.noise3d(seed + 17, 3, 0.5, 4.2, position.x, position.y, position.z);
            if(crack > 0.68f){
                out.set(0.42f, 0.62f, 0.78f, 1f);            //蓝冰裂隙
            }else{
                float v = Mathf.clamp(0.84f + h * 0.16f + (crack - 0.5f) * 0.06f, 0.80f, 1f);
                out.set(v * 0.94f, v * 0.97f, v, 1f);
            }
        }

        private void gasColor(Vec3 position, Color out){
            //沿纬度方向的条带 + 两层不同频率的湍流, 避免出现规整的横纹
            float turb = (Simplex.noise3d(seed, 4, 0.55, 2.2, position.x, position.y * 3f, position.z) * 2f - 1f) * 0.9f;
            float t = Mathf.sin(position.y * 9f + turb * 2.4f) * 0.5f + 0.5f;
            float t2 = Mathf.sin(position.y * 23f + turb * 1.4f) * 0.5f + 0.5f;

            out.set(
                Mathf.lerp(0.88f, 0.52f, t) - t2 * 0.05f,
                Mathf.lerp(0.74f, 0.40f, t) - t2 * 0.04f,
                Mathf.lerp(0.56f, 0.28f, t) - t2 * 0.03f,
                1f
            );
        }
    }

    /**
     * 用自定义 {@link HexMesher} 的六边形星球网格.
     *
     * <p>不能直接用 {@link HexMesh}: 它的 {@code preRender} 会把
     * {@code Shaders.planet.emissive} 写成 {@code planet.generator.isEmissive()},
     * 而纯外观星球没有 generator, 熔岩就永远不发光. 这里自己接管这一行.</p>
     */
    public static class SurfaceMesh extends PlanetMesh{

        public final boolean emissive;

        public SurfaceMesh(Planet planet, HexMesher mesher, int divisions, float intensity, boolean emissive){
            super(planet, MeshBuilder.buildHex(mesher, divisions, planet.radius, intensity), Shaders.planet);
            this.emissive = emissive;
        }

        @Override
        public void preRender(PlanetParams params){
            Shaders.planet.planet = planet;
            Shaders.planet.emissive = emissive;
            Shaders.planet.lightDir.set(planet.solarSystem.position).sub(planet.position).rotate(Vec3.Y, planet.getRotation()).nor();
            Shaders.planet.ambientColor.set(planet.solarSystem.lightColor);
        }
    }
}
