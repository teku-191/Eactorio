import arc.util.io.Reads;
import arc.util.io.Writes;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;

/**
 * 验证 MultiCrafter 存档版本头的字节级逻辑（与 read() 里的检测完全一致）。
 * 用法: java -cp "<dependencies.jar>;." SaveFormatProbe
 */
public class SaveFormatProbe{
    static final int SAVE_VERSION = 1;
    static final int SAVE_MAGIC = 0x4D;

    static int failures = 0;

    public static void main(String[] args) throws Exception{
        // 1) 新格式: magic + version + int
        byte[] newBytes = write(w -> {
            w.b(SAVE_MAGIC);
            w.b(SAVE_VERSION);
            w.i(7);
            w.f(1.25f);
            w.f(2.5f);
        });
        check("新格式 recipe", 7, readRecipe(newBytes));
        check("新格式 后续 float", 1.25f, readFloatAfter(newBytes));

        // 2) 旧格式: 直接 int(-1)
        byte[] oldMinus1 = write(w -> {
            w.i(-1);
            w.f(0.5f);
        });
        check("旧格式 recipe=-1", -1, readRecipe(oldMinus1));
        check("旧格式 后续 float", 0.5f, readFloatAfter(oldMinus1));

        // 3) 旧格式: 索引 12 / 0
        check("旧格式 recipe=12", 12, readRecipe(write(w -> { w.i(12); w.f(0f); })));
        check("旧格式 recipe=0", 0, readRecipe(write(w -> { w.i(0); w.f(0f); })));

        // 4) 新格式: recipe=-1
        check("新格式 recipe=-1", -1, readRecipe(write(w -> {
            w.b(SAVE_MAGIC); w.b(SAVE_VERSION); w.i(-1); w.f(0f);
        })));

        // 5) 新格式: 未来版本号(2), 字段布局不变应仍能读对
        check("新格式 v2 recipe", 9, readRecipe(write(w -> {
            w.b(SAVE_MAGIC); w.b(2); w.i(9); w.f(0f);
        })));

        // 6) 极端: 旧格式索引 0x4D（首字节仍是 0x00）
        check("旧格式 recipe=77", 77, readRecipe(write(w -> { w.i(77); w.f(0f); })));

        System.out.println(failures == 0 ? "ALL PASS" : (failures + " FAILED"));
        if(failures > 0) System.exit(1);
    }

    interface Writer{ void write(Writes w) throws Exception; }

    static byte[] write(Writer body) throws Exception{
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        Writes w = new Writes(new DataOutputStream(baos));
        body.write(w);
        return baos.toByteArray();
    }

    /** 与 MultiCrafter.read() 里的版本头检测同一套逻辑。 */
    static int readRecipe(byte[] data) throws Exception{
        Reads r = new Reads(new DataInputStream(new ByteArrayInputStream(data)));
        int first = r.ub();
        if(first == SAVE_MAGIC){
            int version = r.ub();
            if(version > SAVE_VERSION) System.out.println("  (预期内的版本警告: " + version + ")");
            return r.i();
        }else{
            return (first << 24) | (r.ub() << 16) | (r.ub() << 8) | r.ub();
        }
    }

    /** 读取检测之后紧跟着的 float, 用来确认流位置没有错位。 */
    static float readFloatAfter(byte[] data) throws Exception{
        Reads r = new Reads(new DataInputStream(new ByteArrayInputStream(data)));
        int first = r.ub();
        if(first == SAVE_MAGIC){
            r.ub();
            r.i();
        }else{
            r.ub(); r.ub(); r.ub();
        }
        return r.f();
    }

    static void check(String name, float expect, float actual){
        boolean ok = Float.compare(expect, actual) == 0;
        if(!ok) failures++;
        System.out.println((ok ? "PASS  " : "FAIL  ") + name + "  expect=" + expect + " actual=" + actual);
    }
}
