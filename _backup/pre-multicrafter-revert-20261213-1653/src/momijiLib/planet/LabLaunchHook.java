package momijiLib.planet;

import arc.Core;
import arc.func.Cons;
import arc.util.Nullable;
import mindustry.type.Planet;
import mindustry.type.Sector;

/**
 * 发射台 / 行星际加速器的"选目标"回调暂存.
 *
 * <p>原版的这两个界面最终都会走到 {@code PlanetDialog.showSelect(源扇区, 回调)} 或
 * {@code showPlanetLaunch(源扇区, 候选星球, 回调)}. 我们用自己的对话框替换原版界面时,
 * 就把这个回调存起来, 等玩家在展开图上双击目标后直接调用它 —— 效果和原版点"确认"一致.</p>
 *
 * @since 2026-11-27
 * @author Momiji142857 (with DeepSeek)
 */
public final class LabLaunchHook{
    private static @Nullable Cons<Sector> pending;
    private static @Nullable Sector pendingFrom;
    /** 跨天体时的目标扇区(在目标星球的展开图上点选后记录). */
    private static @Nullable Sector pendingTarget;

    private LabLaunchHook(){
    }

    /** 是否有待处理的选择请求. */
    public static boolean isPending(){
        return pending != null;
    }

    /** 发起选择时的源扇区(发射台所在扇区). */
    public static @Nullable Sector from(){
        return pendingFrom;
    }

    /** 已经选好但还没提交的跨天体目标. */
    public static @Nullable Sector target(){
        return pendingTarget;
    }

    /** 是否是跨天体转移(源和目标不在同一颗星球). */
    public static boolean isCrossPlanet(){
        return pending != null && pendingFrom != null && pendingTarget != null
            && pendingFrom.planet != pendingTarget.planet;
    }

    /** 在其它星球上点选了目标时调用. */
    public static void setTarget(@Nullable Sector sector){
        pendingTarget = sector;
    }

    /** 是否是行星际加速器(允许多天体, 且任意区块都能作为目标). */
    private static boolean accelerator;

    public static boolean isAccelerator(){
        return pending != null && accelerator;
    }

    /** 记录回调并打开展开图; 加速器模式下还会先打开星球实验室, 方便退出展开图去换星球. */
    public static void start(@Nullable Sector from, Cons<Sector> listener, boolean acceleratorMode){
        pendingFrom = from;
        pending = listener;
        //新的选择请求从"没有目标"开始, 避免上一次的目标复活
        pendingTarget = null;
        accelerator = acceleratorMode;

        if(from == null || from.planet == null) return;

        Planet planet = from.planet;

        if(acceleratorMode && PlanetLab.preview != null){
            //先开实验室: 退出展开图后就能回到实验室选别的星球
            PlanetLab.preview.show(planet);

            //展开图放到下一帧再开. 同一帧连开两个对话框时, 后开的会把先开的顶掉(移动端尤其明显),
            //结果只剩展开图、实验室不见了.
            Core.app.post(() -> PlanetUnwrap.show(planet));
            return;
        }

        PlanetUnwrap.show(planet);
    }

    public static void cancel(){
        pending = null;
        pendingFrom = null;
        pendingTarget = null;
        accelerator = false;
    }

    /**
     * 把双击到的扇区交给回调.
     *
     * <p>发射台只能送到已占领区块; 行星际加速器正好相反——原版 {@code canSelect} 在 planetLaunch 模式下
     * 会排除"玩家已有核心"的区块(以及 addStartingItems 的教学关卡), 因为往自己的区块里发射会出问题.</p>
     *
     * @return 是否真的提交了
     */
    public static boolean apply(@Nullable Sector sector){
        if(pending == null || sector == null) return false;

        if(accelerator){
            if(sector.hasBase()) return false;
            if(sector.preset != null && sector.preset.addStartingItems) return false;
        }else if(!sector.hasBase()){
            return false;
        }

        Cons<Sector> listener = pending;
        pending = null;
        pendingFrom = null;
        pendingTarget = null;
        accelerator = false;

        listener.get(sector);
        return true;
    }
}
