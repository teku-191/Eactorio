package momijiLib.planet;

import arc.Events;
import arc.files.Fi;
import arc.graphics.Cubemap;
import arc.graphics.Color;
import arc.graphics.Gl;
import arc.math.geom.Vec3;
import arc.util.Log;
import arc.util.Nullable;
import arc.util.Tmp;
import arc.util.serialization.Jval;
import mindustry.Vars;
import mindustry.game.EventType.Trigger;
import mindustry.mod.Mods;
import arc.util.Log;

/**
 * 自定义天空盒的加载与接管.
 *
 * <p>要做两件事:</p>
 * <ol>
 *     <li><b>关掉原版那天</b>: 原版在 {@code PlanetRenderer.render} 里画
 *     {@link mindustry.graphics.CubemapMesh}, 而它读的是 {@code PlanetParams.drawSkybox}.
 *     这个字段是公开的, 而且 {@code Trigger.universeDrawBegin} 恰好在判断之前触发,
 *     所以在那里把它置 false 就能让原版整段跳过;</li>
 *     <li><b>画自己的</b>: 在 {@code Trigger.universeDraw}(原版天空盒之后、星球之前)画.
 *     那里相机已经还原成"看着星球"的位置, 所以我们要临时把 {@code renderer.planets.cam}
 *     移到原点、关掉深度写入, 画完再还原——和原版的做法一致.</li>
 * </ol>
 *
 * <p>配置文件放在任意已启用模组的根目录, 名字 {@link #CONFIG_FILE}:</p>
 *
 * <pre>
 * {
 *   "enable": true,
 *   "scale": 50,
 *   "rotationSpeed": 0.5,
 *   "tint": "ffffff",
 *   "faces": ["sky/px.png", "sky/nx.png", "sky/py.png", "sky/ny.png", "sky/pz.png", "sky/nz.png"]
 * }
 * </pre>
 *
 * <p>{@code faces} 可省略, 省略时用原版的 {@code cubemaps/stars/}, 也就是"同样的星空,
 * 但尺寸/自转/色调可控". 写了就是 6 张自己的图, 顺序是 +X -X +Y -Y +Z -Z.</p>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public final class SkyboxSetup{
    /** 配置文件名(相对于模组根目录). */
    public static final String CONFIG_FILE = "skybox.json";

    private static @Nullable CustomSkybox skybox;
    private static boolean installed;

    private SkyboxSetup(){
    }

    /** 在 {@code ClientLoadEvent} 里调用: 那时 GL 上下文与 {@code ui}/{@code renderer} 都就绪. */
    public static void install(){
        if(installed) return;
        installed = true;

        //服务端不渲染
        if(Vars.headless) return;

        try{
            if(!load()) return;
        }catch(Throwable t){
            Log.err("[skybox] 初始化失败, 保留原版天空盒.", t);
            skybox = null;
            return;
        }

        //关掉原版: 只关星球界面那份. 不动 rules.planetBackground, 因为那个字段还参与
        //"要不要额外画平面背景贴图"的判断(Renderer.drawBackground), 改了会有副作用.
        Events.run(Trigger.universeDrawBegin, () -> {
            if(skybox != null && Vars.ui != null && Vars.ui.planet != null && Vars.ui.planet.state != null){
                Vars.ui.planet.state.drawSkybox = false;
            }
        });

        Events.run(Trigger.universeDraw, SkyboxSetup::draw);
    }

    /** @return 是否成功启用了自定义天空盒. */
    public static boolean enabled(){
        return skybox != null;
    }

    private static boolean load(){
        for(Mods.LoadedMod mod : Vars.mods.list()){
            if(mod == null || mod.meta == null || !mod.enabled() || mod.root == null) continue;

            Fi file = mod.root.child(CONFIG_FILE);
            if(!file.exists()) continue;

            String text = file.readString("UTF-8");
            //记事本可能写入 BOM
            if(text.startsWith("\uFEFF")) text = text.substring(1);

            Jval value = Jval.read(text);
            if(value == null || !value.isObject()){
                Log.err("[skybox] '@' 必须是一个 JSON 对象, 已跳过.", CONFIG_FILE);
                continue;
            }

            if(!value.getBool("enable", true)){
                Log.info("[skybox] '@' 里 enable=false, 保留原版天空盒.", CONFIG_FILE);
                return false;
            }

            String source;
            Cubemap cubemap;

            Jval faces = value.get("faces");
            if(faces != null && faces.isArray() && faces.asArray().size == 6){
                Fi[] files = new Fi[6];
                for(int i = 0; i < 6; i++){
                    files[i] = child(mod, faces.asArray().get(i).asString());
                }

                if(!files[0].exists() || !files[5].exists()){
                    Log.err("[skybox] 6 张面贴图找不到(检查 faces 路径), 退回原版星空.");
                    cubemap = new Cubemap("cubemaps/stars/");
                    source = "cubemaps/stars/ (faces 缺失)";
                }else{
                    cubemap = new Cubemap(files[0], files[1], files[2], files[3], files[4], files[5]);
                    source = mod.meta.name + " 的 6 张自定义面贴图";
                }
            }else{
                cubemap = new Cubemap("cubemaps/stars/");
                source = "cubemaps/stars/ (原版星空)";
            }

            CustomSkybox box = new CustomSkybox(cubemap);
            box.scale = Math.max(1f, value.getFloat("scale", 50f));
            box.rotationSpeed = value.getFloat("rotationSpeed", 0f);

            //天空盒是以相机为原点画的立方体. 注意裁剪看的是"视空间 z", 不是径向距离:
            //立方体顶点是 ±scale, 绕 Y 轴转到 45° 时某个角的 z 会达到 scale * √2 ≈ 1.414 * scale,
            //所以上限是 far / 1.414, 再留点余量取 far * 0.6. 超过的话边角会被远平面斜着切掉.
            float far = Vars.renderer != null && Vars.renderer.planets != null ? Vars.renderer.planets.cam.far : 150f;
            float maxScale = far * 0.6f;
            float minScale = 2f;

            if(box.scale > maxScale){
                Log.warn("[skybox] scale @ 超过远平面 @ 的安全上限, 已钳到 @, 否则立方体边角会被裁掉.",
                    box.scale, far, maxScale);
                box.scale = maxScale;
            }

            if(box.scale < minScale){
                box.scale = minScale;
            }

            String tint = value.getString("tint", null);
            if(tint != null && !tint.trim().isEmpty()){
                try{
                    box.tint = Color.valueOf(tint.trim());
                }catch(Throwable t){
                    Log.err("[skybox] 色调 '@' 解析失败, 用白色.", tint);
                }
            }

            skybox = box;

            Log.info("[skybox] 已启用自定义天空盒: 纹理=@, scale=@, 自转=@ 度/秒, 原版天空盒已关闭.",
                source, box.scale, box.rotationSpeed);

            return true;
        }

        Log.info("[skybox] 没有找到 @, 使用原版天空盒.", CONFIG_FILE);
        return false;
    }

    /**
     * 按路径逐层 child(). ZipFi(jar 模组)不认 "a/b.png" 这种一次性复合路径,
     * 必须拆开一层层拼.
     */
    private static Fi child(Mods.LoadedMod mod, String path){
        Fi result = mod.root;
        for(String part : path.split("/")){
            if(!part.isEmpty()){
                result = result.child(part);
            }
        }
        return result;
    }

    private static void draw(){
        if(skybox == null || Vars.renderer == null || Vars.renderer.planets == null) return;

        var cam = Vars.renderer.planets.cam;

        //和原版一样: 把相机移到原点再画, 天空盒就是"无限远"的
        Vec3 last = Tmp.v31.set(cam.position);
        cam.position.setZero();
        cam.update();

        Gl.depthMask(false);
        skybox.render(cam.combined);
        Gl.depthMask(true);

        cam.position.set(last);
        cam.update();
    }
}
