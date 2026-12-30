package polyblock.shape;

/**
 * ShapeConfig 的自检程序（不依赖 JUnit，也不依赖 Mindustry）。
 * 运行：java polyblock.shape.ShapeConfigTest
 */
public class ShapeConfigTest{
    private static int passed, failed;

    public static void main(String[] args){
        // 避免 Windows 控制台代码页把中文输出成乱码
        try{
            System.setOut(new java.io.PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, "UTF-8"));
        }catch(Exception ignored){
        }

        System.out.println("=== ShapeConfig M1 自检 ===");
        System.out.println();

        testPlus();
        testL();
        testT();
        testU();
        testHole();
        testRectanglePadded();
        testLineStep();
        testSingle();
        testEmptyInput();
        testRoundTrip();
        testRotationCycle();
        testMirror();
        testErrors();
        testSanitize();

        System.out.println();
        System.out.println("----------------------------------------");
        System.out.println("通过 " + passed + " 项，失败 " + failed + " 项");
        demo();
        if(failed > 0) System.exit(1);
    }

    //region 用例

    private static void testPlus(){
        ShapeConfig c = ShapeConfig.parse("010121010");
        check("+ 型 n=3", c.n == 3);
        check("+ 型主方块(1,1)", c.coreX == 1 && c.coreY == 1);
        check("+ 型附属 4 格", c.linkCount == 4);
        check("+ 型四向对称", sameLinks(c, 0, 1) && sameLinks(c, 0, 2) && sameLinks(c, 0, 3));
        check("+ 型不需要镜像方块", !c.chiral);
        check("+ 型回显", c.ascii().equals("010\n121\n010"));
        check("+ 型主方块格", c.at(1, 1) == ShapeConfig.CORE);
        check("+ 型上格", c.at(1, 2) == ShapeConfig.LINK);
        check("+ 型左下为空格", c.at(0, 0) == ShapeConfig.EMPTY);
    }

    private static void testL(){
        ShapeConfig c = ShapeConfig.parse("1120");
        check("L 型 n=2", c.n == 2);
        check("L 型主方块(0,0)", c.coreX == 0 && c.coreY == 0);
        check("L 型附属 2 格", c.linkCount == 2);
        check("L 型是手性的", c.chiral);
        check("L 型镜像后 x 取反", hasLink(c.mirrored(), 0, 0, 1) && hasLink(c.mirrored(), 0, -1, 1));
        check("L 型旋转 1 次", hasLink(c, 1, -1, 0) && hasLink(c, 1, -1, 1));

        ShapeConfig c3 = ShapeConfig.parse("110100200");
        check("3x3 L 型手性", c3.chiral);
        check("3x3 L 型附属 3 格", c3.linkCount == 3);
        check("3x3 L 型外接半径 2", c3.extent == 2);
    }

    private static void testT(){
        ShapeConfig c = ShapeConfig.parse("111020000");
        check("T 型 n=3", c.n == 3);
        check("T 型主方块(1,1)", c.coreX == 1 && c.coreY == 1);
        check("T 型非手性", !c.chiral);
        check("T 型附属 3 格", c.linkCount == 3);
    }

    private static void testU(){
        ShapeConfig c = ShapeConfig.parse("101101121");
        check("U 型 n=3", c.n == 3);
        check("U 型主方块(1,0)", c.coreX == 1 && c.coreY == 0);
        check("U 型非手性", !c.chiral);
        check("U 型附属 6 格", c.linkCount == 6);
    }

    private static void testHole(){
        ShapeConfig.Result r = ShapeConfig.tryParse("1111111011121011101111111");
        check("环形可解析", r.ok());
        check("环形产生空腔警告", r.ok() && !r.warnings.isEmpty());
    }

    private static void testRectanglePadded(){
        // 3x2 长方形，用一行 000 补齐成 3x3
        ShapeConfig c = ShapeConfig.parse("111121000");
        check("长方形 n=3", c.n == 3);
        check("长方形主方块(1,1)", c.coreX == 1 && c.coreY == 1);
        check("长方形附属 5 格", c.linkCount == 5);
        check("长方形包围盒 3x2", c.minX == 0 && c.maxX == 2 && c.minY == 1 && c.maxY == 2);
        check("补齐空行不影响视觉中心 x", Math.abs(c.centerX(0)) < 1e-4);
        check("补齐空行不影响视觉中心 y", Math.abs(c.centerY(0) - 0.5f) < 1e-4);
        check("长方形 ascii 裁掉空行", c.ascii(0).equals("111\n121"));
        check("长方形原始回显保留补齐行", c.ascii().equals("111\n121\n000"));
        check("长方形非手性", !c.chiral);

        // 左侧补零：竖条贴在网格最右边
        ShapeConfig left = ShapeConfig.parse("001001002");
        check("左侧补零仍可解析", left.linkCount == 2);
        check("左侧补零包围盒", left.minX == 2 && left.maxX == 2 && left.minY == 0 && left.maxY == 2);
    }

    private static void testLineStep(){
        // 拖动放置时两个核心的最小间距：水平用包围盒宽，垂直用旋转 90° 后的高
        ShapeConfig plus = ShapeConfig.parse("010121010");
        check("+ 型水平间距 3", plus.lineStep(true) == 3);
        check("+ 型垂直间距 3", plus.lineStep(false) == 3);

        ShapeConfig l = ShapeConfig.parse("1120");
        check("L 型水平间距 2", l.lineStep(true) == 2);
        check("L 型垂直间距 2", l.lineStep(false) == 2);

        ShapeConfig rect = ShapeConfig.parse("111121000");
        check("3x2 长方形水平间距 3", rect.lineStep(true) == 3);
        check("3x2 长方形垂直间距 3", rect.lineStep(false) == 3);

        ShapeConfig single = ShapeConfig.parse("2");
        check("单格间距 1", single.lineStep(true) == 1 && single.lineStep(false) == 1);
    }

    private static void testEmptyInput(){
        check("空串被拒绝", !ShapeConfig.tryParse("").ok());
        check("纯空白被拒绝", !ShapeConfig.tryParse("   \n\t  ").ok());
        check("空串错误信息可读", ShapeConfig.tryParse("").errorText().contains("空"));
        check("多行且带空行仍可解析", ShapeConfig.tryParse("111\n\n121\n\n000").ok());
        check("非完全平方长度的多行被拒绝", !ShapeConfig.tryParse("111\n121").ok());
    }

    private static void testSingle(){
        ShapeConfig.Result r = ShapeConfig.tryParse("2");
        check("单格可解析", r.ok());
        check("单格 n=1", r.ok() && r.config.n == 1);
        check("单格无附属", r.ok() && r.config.linkCount == 0);
        check("单格非手性", r.ok() && !r.config.chiral);
        check("单格有提示", r.ok() && !r.warnings.isEmpty());
        check("单格 ascii", r.ok() && r.config.ascii().equals("2"));
    }

    private static void testRoundTrip(){
        String[] samples = {"010121010", "1120", "110100200", "111020000", "101101121", "2"};
        for(String s : samples){
            ShapeConfig a = ShapeConfig.parse(s);
            ShapeConfig b = ShapeConfig.parse(a.ascii());
            check("ascii 往返 " + s, a.sameShape(b));

            ShapeConfig m2 = a.mirrored().mirrored();
            check("镜像两次还原 " + s, a.sameShape(m2));
        }
    }

    private static void testRotationCycle(){
        String[] samples = {"010121010", "1120", "110100200", "111020000", "101101121"};
        for(String s : samples){
            ShapeConfig c = ShapeConfig.parse(s);
            boolean same = true;
            for(int i = 0; i < c.links(0); i++){
                same &= c.linkX(0, i) == c.linkX(4, i) && c.linkY(0, i) == c.linkY(4, i);
            }
            check("旋转 4 次回到原位 " + s, same);
        }
    }

    private static void testMirror(){
        ShapeConfig plus = ShapeConfig.parse("010121010");
        check("+ 型镜像与自身同形", plus.mirrored().sameShape(plus));

        ShapeConfig l = ShapeConfig.parse("1120");
        check("L 型镜像与原形不同", !l.mirrored().sameShape(l));
        check("L 型镜像仍是非手性判定", l.mirrored().chiral);

        // 视觉中心偏移：偶数边长时是 .5
        ShapeConfig c2 = ShapeConfig.parse("1120");
        check("n=2 视觉中心偏移 .5", Math.abs(c2.centerX(0) - 0.5f) < 1e-4);
    }

    private static void testErrors(){
        expectError("长度非平方数", "01012101");
        expectError("两个主方块", "010121012");
        expectError("没有主方块", "010111010");
        expectError("非法字符", "010121013");
        expectError("不连通", "120000001");
        expectError("超过上限", core49());
        expectError("空串", "");

        // 长度合法但不足 1x1 的情形
        ShapeConfig.Result r = ShapeConfig.tryParse("01012101");
        check("错误返回 ok=false", !r.ok());
        check("错误信息非空", r.errorText().length() > 0);
    }

    private static void testSanitize(){
        ShapeConfig a = ShapeConfig.parse("010121010");
        ShapeConfig b = ShapeConfig.parse(" 010 121 010 ");
        ShapeConfig c = ShapeConfig.parse("010,121,010");
        ShapeConfig d = ShapeConfig.parse("010\n121\n010");
        ShapeConfig e = ShapeConfig.parse(".#.\n#2#\n.#.");
        check("空白不影响", a.sameShape(b));
        check("逗号不影响", a.sameShape(c));
        check("换行不影响", a.sameShape(d));
        check("点号/井号写法等价", a.sameShape(e));
    }

    //endregion

    //region 工具

    private static String core49(){
        StringBuilder sb = new StringBuilder("2");
        for(int i = 0; i < 48; i++) sb.append('1');
        return sb.toString();
    }

    private static void expectError(String name, String input){
        ShapeConfig.Result r = ShapeConfig.tryParse(input);
        check("应拒绝: " + name + (r.ok() ? "" : " (" + r.errorText() + ")"), !r.ok());
    }

    private static boolean hasLink(ShapeConfig c, int rotation, int dx, int dy){
        for(int i = 0; i < c.links(rotation); i++){
            if(c.linkX(rotation, i) == dx && c.linkY(rotation, i) == dy) return true;
        }
        return false;
    }

    private static boolean sameLinks(ShapeConfig c, int r1, int r2){
        if(c.links(r1) != c.links(r2)) return false;
        for(int i = 0; i < c.links(r1); i++){
            if(!hasLink(c, r2, c.linkX(r1, i), c.linkY(r1, i))) return false;
        }
        return true;
    }

    private static void check(String name, boolean cond){
        if(cond){
            passed++;
            System.out.println("  [PASS] " + name);
        }else{
            failed++;
            System.out.println("  [FAIL] " + name);
        }
    }

    //endregion

    //region 演示

    private static void demo(){
        String[][] samples = {
            {"+ 型", "010121010"},
            {"L 型 (2x2)", "1120"},
            {"L 型 (3x3)", "110100200"},
            {"T 型", "111020000"},
            {"U 型", "101101121"},
            {"长方形(补一行 0)", "111121000"},
            {"环形(空腔)", "1111111011121011101111111"},
        };

        System.out.println();
        System.out.println("=== 演示：解析 / 旋转 / 镜像 ===");
        for(String[] s : samples){
            ShapeConfig.Result res = ShapeConfig.tryParse(s[1]);
            if(!res.ok()){
                System.out.println();
                System.out.println("[" + s[0] + "] 解析失败: " + res.errorText());
                continue;
            }
            ShapeConfig c = res.config;
            System.out.println();
            System.out.println("[" + s[0] + "] " + c.describe());
            System.out.println("原始:");
            System.out.println(indent(c.ascii()));
            for(int r = 0; r < 4; r++){
                System.out.println("rotation " + r + ":");
                System.out.println(indent(c.ascii(r)));
            }
            if(c.chiral){
                System.out.println("镜像（需要独立 -mirror 方块）:");
                System.out.println(indent(c.mirrored().ascii()));
            }
            for(String w : c.warnings){
                System.out.println("  警告: " + w);
            }
        }
    }

    private static String indent(String s){
        StringBuilder sb = new StringBuilder();
        String[] lines = s.split("\n", -1);
        for(int i = 0; i < lines.length; i++){
            sb.append("    ").append(lines[i]);
            if(i < lines.length - 1) sb.append('\n');
        }
        return sb.toString();
    }

    //endregion
}
