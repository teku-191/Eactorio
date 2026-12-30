/* 作者: teku191, deepseek-flash */
package momijiLib.logic;

import arc.Core;
import arc.Events;
import arc.math.Mathf;
import arc.math.geom.Vec2;
import arc.util.Tmp;
import mindustry.game.EventType.ResetEvent;
import mindustry.game.EventType.Trigger;
import mindustry.gen.Unit;
import mindustry.input.Binding;

import static mindustry.Vars.*;

/**
 * 模组自己的视角控制 (比原版 cutscene 多两个开关).
 *
 * <p>原版 {@code cutscene} 会设置 {@code control.input.logicCutscene}, 而输入锁
 * {@code inputLocks} 里包含这个标志, 于是"交互"和"移动"被一起屏蔽.</p>
 *
 * <p>这里不碰 {@code logicCutscene}:</p>
 * <ul>
 *   <li>相机位置由本类自己插值, 并在 {@code Trigger.preDraw} (在 control.update 之后)
 *       写回 {@code camera.position}, 这样不会被 "相机跟随玩家" 覆盖;</li>
 *   <li>"不能交互"通过往 {@code inputLocks} 加谓词实现;</li>
 *   <li>"不能移动"在 {@code Trigger.update} (单位物理之前) 与 {@code preDraw} 各清一次
 *       {@code movePref};</li>
 *   <li>锁了输入但仍允许移动时, 自己读 WASD 驱动单位.</li>
 * </ul>
 */
public final class MomijiCamera{
    public static boolean active;
    /** 是否允许与世界交互. */
    public static boolean interact = true;
    /** 是否允许玩家移动被操控的单位. */
    public static boolean move = true;
    /** 相机目标的格坐标与插值速度. */
    public static float x, y, speed = 0.1f;

    private static final Vec2 camPos = new Vec2();
    private static boolean installed;

    private MomijiCamera(){
    }

    public static void install(){
        if(installed) return;
        installed = true;

        Events.run(Trigger.update, MomijiCamera::update);
        Events.run(Trigger.preDraw, MomijiCamera::preDraw);
        Events.on(ResetEvent.class, e -> stop());

        if(!headless){
            //退出时把锁也摘掉, 避免重载后残留
            control.input.inputLocks.add(() -> active && !interact);
        }
    }

    public static void start(float wx, float wy, boolean canInteract, boolean canMove, float lerpSpeed){
        if(!active && !headless){
            camPos.set(Core.camera.position);
        }

        x = wx;
        y = wy;
        interact = canInteract;
        move = canMove;
        speed = Mathf.clamp(lerpSpeed, 0.001f, 1f);
        active = true;
    }

    public static void stop(){
        active = false;
        interact = true;
        move = true;
    }

    private static void update(){
        if(!active || headless) return;

        camPos.lerp(Tmp.v1.set(x, y), speed);

        //逻辑模块在输入模块之前执行: 这里清掉的是上一帧输入留下的移动意图
        handleMovement();
    }

    private static void preDraw(){
        if(!active || headless) return;

        //在 control.update() 之后把相机定到目标位置, 覆盖"跟随玩家"
        Core.camera.position.set(camPos);

        //再清一次, 保证下一帧单位物理不会移动
        handleMovement();
    }

    private static void handleMovement(){
        Unit unit = player.unit();
        if(unit == null || unit.dead) return;

        if(!move){
            unit.movePref(Tmp.v1.setZero());
        }else if(!interact){
            //锁了输入 (原版 updateMovement 不会跑), 但允许移动: 自己读 WASD
            float xa = Core.input.axis(Binding.moveX);
            float ya = Core.input.axis(Binding.moveY);

            if(xa == 0f && ya == 0f){
                unit.movePref(Tmp.v1.setZero());
            }else{
                unit.movePref(Tmp.v1.set(xa, ya).nor().scl(unit.speed()));
            }
        }
    }
}
