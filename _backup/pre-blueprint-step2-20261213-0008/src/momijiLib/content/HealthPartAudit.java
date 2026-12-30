package momijiLib.content;

import arc.util.Log;
import mindustry.Vars;
import mindustry.entities.part.DrawPart;
import mindustry.entities.part.RegionPart;
import mindustry.type.UnitType;
import mindustry.type.Weapon;
import mindustry.world.Block;
import mindustry.world.draw.DrawBlock;
import mindustry.world.draw.DrawBlockParts;
import mindustry.world.draw.DrawMulti;
import mindustry.world.draw.DrawTurret;
import momijiLib.entities.part.HealthArcPart;
import momijiLib.entities.part.HealthHaloPart;
import momijiLib.entities.part.HealthRegionPart;
import momijiLib.entities.part.HealthShapePart;
import momijiLib.type.units.HealthUnitType;
import momijiLib.type.weapons.StatefulWeapon;
import momijiLib.world.draw.HealthDrawBlockParts;
import momijiLib.world.draw.HealthDrawTurret;

import java.lang.reflect.Field;

/**
 * 启动时检查 Health 系列部件是否挂在"能注入 {@code PartContext}"的载体上.<p>
 * 这些部件在没有上下文时会静默回落到"满血/初始值"的外观, 看起来像"能显示但不动",
 * 很难判断是配置问题还是部件坏了. 本审计会在 {@code ClientLoadEvent} 时扫描全部内容,
 * 把缺少注入器的单位本体、武器、炮塔/方块抽屉逐条打印到日志.<p>
 * 只检查静态配置, 运行期多实例等动态问题请用部件上的 {@code debug} 字段.
 *
 * @author Momiji142857 (with DeepSeek)
 * @since 2026-11-13
 */
public class HealthPartAudit{

    /** 最多打印多少条问题, 避免一次性刷屏 */
    private static final int maxIssues = 20;

    public static void run(){
        int issues = 0, healthUnits = 0, healthTurrets = 0, healthBlockParts = 0;

        for(UnitType type : Vars.content.units()){
            if(type instanceof HealthUnitType) healthUnits++;
            //单位本体部件: 需要 HealthUnitType 注入
            for(DrawPart part : type.parts){
                if(containsHealth(part) && !(type instanceof HealthUnitType)){
                    issues = report(issues, "单位 '@' 的本体部件 '@' 需要 \"template\": \"HealthUnitType\"", type.name, name(part));
                }
            }

            //武器部件: 需要 StatefulWeapon 注入
            for(Weapon weapon : type.weapons){
                if(!containsHealth(weapon.parts)) continue;

                if(!(weapon instanceof StatefulWeapon)){
                    issues = report(issues, "单位 '@' 的武器 '@' 里有 Health 部件, 但武器类型是 @, 需要 \"type\": \"StatefulWeapon\"",
                        type.name, weapon.name == null || weapon.name.isEmpty() ? "<unnamed>" : weapon.name, weapon.getClass().getSimpleName());
                }
            }
        }

        for(Block block : Vars.content.blocks()){
            DrawBlock drawer = drawerOf(block);
            if(drawer == null) continue;

            if(hasDrawer(drawer, HealthDrawTurret.class)) healthTurrets++;
            if(hasDrawer(drawer, HealthDrawBlockParts.class)) healthBlockParts++;

            issues = checkDrawer(block, drawer, issues);
        }

        Log.info("[health-audit] 注入统计: HealthUnitType 单位 @, HealthDrawTurret 方块 @, HealthDrawBlockParts 方块 @",
            healthUnits, healthTurrets, healthBlockParts);

        if(issues > 0){
            Log.warn("[health-audit] 共发现 @ 处 Health 部件缺少上下文注入; 这些部件会固定在初始值.", issues);
        }else{
            Log.info("[health-audit] 未发现 Health 部件的注入配置问题.");
        }
    }

    private static int checkDrawer(Block block, DrawBlock drawer, int issues){
        if(drawer instanceof DrawMulti multi){
            for(DrawBlock inner : multi.drawers){
                issues = checkDrawer(block, inner, issues);
            }
            return issues;
        }

        if(drawer instanceof DrawTurret turret && !(drawer instanceof HealthDrawTurret)){
            if(containsHealth(turret.parts)){
                issues = report(issues, "炮台/方块 '@' 的 DrawTurret 里含 '@', 需要 \"drawer\": {\"type\": \"HealthDrawTurret\", ...}", block.name, firstName(turret.parts));
            }

            for(DrawPart[] ammo : turret.ammoParts.values()){
                if(containsHealth(ammo)){
                    issues = report(issues, "炮台 '@' 的 ammoParts 里含 '@', 需要 \"type\": \"HealthDrawTurret\" 的抽屉", block.name, firstName(ammo));
                }
            }
        }else if(drawer instanceof DrawBlockParts parts && !(drawer instanceof HealthDrawBlockParts)){
            if(containsHealth(parts.parts)){
                issues = report(issues, "方块 '@' 的 DrawBlockParts 里含 '@', 需要 \"drawer\": {\"type\": \"HealthDrawBlockParts\", ...}", block.name, firstName(parts.parts));
            }
        }

        return issues;
    }

    /** 抽屉链里是否存在指定类型 (用于统计 Health 注入器数量) */
    private static boolean hasDrawer(DrawBlock drawer, Class<?> type){
        if(type.isInstance(drawer)) return true;

        if(drawer instanceof DrawMulti multi){
            for(DrawBlock inner : multi.drawers){
                if(hasDrawer(inner, type)) return true;
            }
        }
        return false;
    }

    /** 记录一条问题, 超过上限后只计数不再打印 */
    private static int report(int issues, String format, Object... args){
        if(issues < maxIssues){
            Log.warn("[health-audit] " + format, args);
        }
        return issues + 1;
    }

    private static boolean containsHealth(Iterable<DrawPart> parts){        for(DrawPart part : parts){
            if(containsHealth(part)) return true;
        }
        return false;
    }

    private static boolean containsHealth(DrawPart[] parts){
        for(DrawPart part : parts){
            if(containsHealth(part)) return true;
        }
        return false;
    }

    /** 递归检查, 覆盖 RegionPart.children 这种嵌套结构 */
    private static boolean containsHealth(DrawPart part){
        if(isHealth(part)) return true;
        if(part instanceof RegionPart region){
            return containsHealth(region.children);
        }
        return false;
    }

    private static boolean isHealth(DrawPart part){
        return part instanceof HealthShapePart
            || part instanceof HealthHaloPart
            || part instanceof HealthRegionPart
            //HealthArcPart 默认与普通 ArcPart 一致, 只有显式开启生命值进度时才需要上下文
            || (part instanceof HealthArcPart arc && arc.useHealthProgress);
    }

    private static String firstName(Iterable<DrawPart> parts){
        for(DrawPart part : parts){
            if(containsHealth(part)) return name(part);
        }
        return "?";
    }

    private static String firstName(DrawPart[] parts){
        for(DrawPart part : parts){
            if(containsHealth(part)) return name(part);
        }
        return "?";
    }

    private static String name(DrawPart part){
        return part.getClass().getSimpleName();
    }

    /** 反射取方块上的 drawer 字段, 这样自定义方块/其它基类的抽屉也能覆盖到 */
    private static DrawBlock drawerOf(Block block){
        for(Class<?> c = block.getClass(); c != null && c != Object.class; c = c.getSuperclass()){
            try{
                Field field = c.getDeclaredField("drawer");
                if(!DrawBlock.class.isAssignableFrom(field.getType())) return null;

                field.setAccessible(true);
                Object value = field.get(block);
                return value instanceof DrawBlock d ? d : null;
            }catch(NoSuchFieldException ignored){
                //继续往父类找
            }catch(Exception ignored){
                return null;
            }
        }
        return null;
    }
}
