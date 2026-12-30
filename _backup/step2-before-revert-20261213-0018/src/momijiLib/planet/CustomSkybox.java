package momijiLib.planet;

import arc.graphics.Color;
import arc.graphics.Gl;
import arc.graphics.Mesh;
import arc.graphics.Texture.TextureFilter;
import arc.graphics.VertexAttribute;
import arc.graphics.Cubemap;
import arc.graphics.gl.Shader;
import arc.math.Mathf;
import arc.math.geom.Mat3D;
import arc.util.Disposable;
import arc.util.Time;

/**
 * 自定义天空盒.
 *
 * <p>原版 `PlanetRenderer` 里那个天空盒是 `CubemapMesh`: 单位立方体 + 引擎里写死
 * `SCALE = 50` 的 {@code shaders/cubemap.vert}, 模组既不能改尺寸也不能改着色器.
 * 这里自己写一份, 尺寸、自转、色调全部可控.</p>
 *
 * <p>渲染方式和原版一致: 相机临时移到原点、不写深度, 所以天空盒是"无限远"的,
 * 不会有视差. 想改的是尺寸/旋转/贴图而不是视差的话, 这里就够了.</p>
 *
 * @since 2026-11-22
 * @author Momiji142857 (with DeepSeek)
 */
public class CustomSkybox implements Disposable{
    /** 36 个顶点, 6 个面各两个三角形; 与原版 CubemapMesh 完全相同的立方体. */
    private static final float[] VERTICES = {
        -1.0f,  1.0f, -1.0f,   -1.0f, -1.0f, -1.0f,    1.0f, -1.0f, -1.0f,
         1.0f, -1.0f, -1.0f,    1.0f,  1.0f, -1.0f,   -1.0f,  1.0f, -1.0f,

        -1.0f, -1.0f,  1.0f,   -1.0f, -1.0f, -1.0f,   -1.0f,  1.0f, -1.0f,
        -1.0f,  1.0f, -1.0f,   -1.0f,  1.0f,  1.0f,   -1.0f, -1.0f,  1.0f,

         1.0f, -1.0f, -1.0f,    1.0f, -1.0f,  1.0f,    1.0f,  1.0f,  1.0f,
         1.0f,  1.0f,  1.0f,    1.0f,  1.0f, -1.0f,    1.0f, -1.0f, -1.0f,

        -1.0f, -1.0f,  1.0f,   -1.0f,  1.0f,  1.0f,    1.0f,  1.0f,  1.0f,
         1.0f,  1.0f,  1.0f,    1.0f, -1.0f,  1.0f,   -1.0f, -1.0f,  1.0f,

        -1.0f,  1.0f, -1.0f,    1.0f,  1.0f, -1.0f,    1.0f,  1.0f,  1.0f,
         1.0f,  1.0f,  1.0f,   -1.0f,  1.0f,  1.0f,   -1.0f,  1.0f, -1.0f,

        -1.0f, -1.0f, -1.0f,   -1.0f, -1.0f,  1.0f,    1.0f, -1.0f, -1.0f,
         1.0f, -1.0f, -1.0f,   -1.0f, -1.0f,  1.0f,    1.0f, -1.0f,  1.0f
    };

    //和原版 cubemap.vert 的差别: SCALE 变成 uniform, 并且多一个绕 Y 轴的自转角
    private static final String VERT =
        "attribute vec3 a_position;\n" +
        "varying vec3 v_texCoords;\n" +
        "uniform mat4 u_proj;\n" +
        "uniform float u_scale;\n" +
        "uniform float u_rot;\n" +
        "void main(){\n" +
        "    float c = cos(u_rot);\n" +
        "    float s = sin(u_rot);\n" +
        "    vec3 p = vec3(a_position.x * c - a_position.z * s, a_position.y, a_position.x * s + a_position.z * c);\n" +
        "    v_texCoords = p;\n" +
        "    gl_Position = u_proj * vec4(p * u_scale, 1.0);\n" +
        "}";

    private static final String FRAG =
        "varying vec3 v_texCoords;\n" +
        "uniform samplerCube u_cubemap;\n" +
        "uniform vec3 u_tint;\n" +
        "void main(){\n" +
        "    gl_FragColor = textureCube(u_cubemap, v_texCoords) * vec4(u_tint, 1.0);\n" +
        "}";

    private final Mesh mesh;
    private final Shader shader;
    private final Cubemap cubemap;

    /** 立方体半径(单位立方体顶点会乘上它). 原版写死 50. */
    public float scale = 50f;
    /** 自转速度, 单位是"度/秒"; 0 = 不动. */
    public float rotationSpeed = 0f;
    /** 色调, 乘在贴图上. */
    public Color tint = Color.white.cpy();

    public CustomSkybox(Cubemap cubemap){
        this.cubemap = cubemap;
        this.cubemap.setFilter(TextureFilter.linear);

        mesh = new Mesh(true, VERTICES.length / 3, 0, VertexAttribute.position3);
        mesh.getVerticesBuffer().limit(VERTICES.length);
        mesh.getVerticesBuffer().put(VERTICES, 0, VERTICES.length);

        shader = new Shader(VERT, FRAG);
    }

    public void render(Mat3D projection){
        float rotation = rotationSpeed == 0f ? 0f : Time.globalTime / 60f * rotationSpeed * Mathf.degRad;

        cubemap.bind();
        shader.bind();
        shader.setUniformi("u_cubemap", 0);
        shader.setUniformMatrix4("u_proj", projection.val);
        shader.setUniformf("u_scale", scale);
        shader.setUniformf("u_rot", rotation);
        shader.setUniformf("u_tint", tint.r, tint.g, tint.b);
        mesh.render(shader, Gl.triangles);
    }

    @Override
    public void dispose(){
        mesh.dispose();
        cubemap.dispose();
    }
}
