package momijiLib.planet;

import arc.Core;
import arc.func.Cons;
import arc.graphics.Texture;
import arc.struct.Seq;
import arc.util.Log;
import mindustry.Vars;
import mindustry.type.Planet;
import mindustry.type.Sector;
import mindustry.ui.dialogs.PlanetDialog;

import java.lang.reflect.Field;

/**
 * 替换原版星球界面的子类: 只在"选目标"入口处改道, 其它行为完全继承.
 *
 * <p>原版的发射台用 {@code ui.planet.showSelect(...)}(见 {@code LaunchPad}),
 * 行星际加速器走 {@code showPlanetLaunch(...)}. 这两个方法都是 public 且类不是 final,
 * 所以最干净的拦截方式就是把 {@code Vars.ui.planet} 换成这个子类 —— 调用方一行都不用改.</p>
 *
 * <p>具体替换是否生效由设置里的开关决定; 关着的时候原样调用 {@code super}, 行为与不装模组完全一致.</p>
 *
 * @since 2026-11-27
 * @author Momiji142857 (with DeepSeek)
 */
public class LabPlanetDialog extends PlanetDialog{

    public LabPlanetDialog(){
        // PlanetDialog 构造时会用 Core.assets.load(...).loaded 填 planetTextures。
        // 这个类是在原版 PlanetDialog 已经加载过同两张图之后才 new 的, 资源已缓存,
        // loaded 回调不会再触发, 导致字段保持 null, 打开战役选择时 new TextureRegion(null) 崩溃。
        repairPlanetTextures();
    }

    private void repairPlanetTextures(){
        String[] names = {"sprites/planets/serpulo.png", "sprites/planets/erekir.png"};

        try{
            Field field = PlanetDialog.class.getDeclaredField("planetTextures");
            field.setAccessible(true);

            Texture[] textures = (Texture[])field.get(this);
            if(textures == null){
                textures = new Texture[names.length];
                field.set(this, textures);
            }

            for(int i = 0; i < names.length; i++){
                if(textures[i] != null) continue;

                if(!Core.assets.isLoaded(names[i], Texture.class)){
                    Core.assets.load(names[i], Texture.class);
                    Core.assets.finishLoadingAsset(names[i]);
                }
                textures[i] = Core.assets.get(names[i], Texture.class);
            }
        }catch(Throwable t){
            Log.warn("[MomijiLib] 修复星球选择贴图失败, 战役选择可能无法打开.", t);
        }
    }

    @Override
    public void showSelect(Sector sector, Cons<Sector> listener){
        if(LabSettings.enabled(LabSettings.replaceLaunchPad) && sector != null){
            //发射台: 只在本星球范围内选, 直接开当前星球的展开图
            LabLaunchHook.start(sector, listener, false);
            return;
        }

        super.showSelect(sector, listener);
    }

    @Override
    public void showPlanetLaunch(Sector sector, Seq<Planet> launchCandidates, Cons<Sector> listener){
        if(LabSettings.enabled(LabSettings.replaceAccelerator) && sector != null){
            //行星际加速器: 先开实验室(可退出展开图去换星球), 再开当前星球的展开图
            LabLaunchHook.start(sector, listener, true);
            return;
        }

        super.showPlanetLaunch(sector, launchCandidates, listener);
    }
}
