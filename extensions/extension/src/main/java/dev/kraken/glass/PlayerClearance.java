package dev.kraken.glass;

import android.graphics.RectF;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewGroup;
import android.util.Log;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Native player layout coordination. Never translate an individual video or controls view. */
final class PlayerClearance {
    private static WeakReference<View> shortsRoot=new WeakReference<>(null);
    private static WeakReference<Object> shortsController=new WeakReference<>(null);
    private static Method shortsLayout;
    private static int shortsRoom;
    private static boolean shortsPending;
    private static Field miniHeight,miniEnabled,miniNav;
    private static Method miniSetHeight;
    private static boolean searchedMini;
    private final int[] xy=new int[2];
    private int baseMini=-1,appliedMini=-1;
    static void registerShorts(View view){
        if(view!=null&&shortsRoot.get()!=view){shortsRoot=new WeakReference<>(view);shortsController=new WeakReference<>(null);shortsRoom=0;}
    }
    static void registerShortsController(Object controller){
        if(controller!=null)shortsController=new WeakReference<>(controller);
    }
    static int shortsBottomRoom(int nativeRoom){
        return KrakenSettings.enabled()?Math.max(nativeRoom,shortsRoom):nativeRoom;
    }
    void apply(View root,View bar,RectF glass,float density,float liftedTop){
        if(root==null)return;
        // Reserve resting room, not a different layout for every frame of a spring animation.
        applyShorts(root,bar,glass.top-3*density);
        applyMini(root,glass.top-8*density,density);
    }
    private void applyShorts(View root,View bar,float ceiling){
        View v=shortsRoot.get();
        if(v==null||v.getRootView()!=root||!v.isShown()||!v.isAttachedToWindow()||contains(v,bar)){
            setShortsRoom(0);return;
        }
        ViewParent parent=v.getParent();
        if(!(parent instanceof ViewGroup)||v.getHeight()<root.getHeight()/3){setShortsRoom(0);return;}
        ViewGroup host=(ViewGroup)parent;
        host.getLocationInWindow(xy);
        int target=Math.max(0,(int)Math.ceil(xy[1]+host.getHeight()-host.getPaddingBottom()-ceiling));
        // Native Lmef updates the fragment's bottom margin; its children are measured together.
        if(target>root.getHeight()/3){setShortsRoom(0);return;}
        setShortsRoom(target);
    }
    private static void setShortsRoom(int room){
        if(shortsRoom==room)return;
        shortsRoom=room;
        View v=shortsRoot.get();
        if(v==null||shortsPending)return;
        shortsPending=true;
        v.post(()->{
            shortsPending=false;
            Object c=shortsController.get();
            if(c==null)return;
            try{
                if(shortsLayout==null||shortsLayout.getDeclaringClass()!=c.getClass()){
                    shortsLayout=c.getClass().getDeclaredMethod("b");shortsLayout.setAccessible(true);
                }
                shortsLayout.invoke(c);
            }catch(ReflectiveOperationException|RuntimeException e){Log.w("KrakenGlass","Native Shorts layout unavailable",e);}
        });
    }
    private static void findMiniApi(){
        if(searchedMini)return;
        searchedMini=true;
        try{
            Class<?> cls=Class.forName("app.morphe.extension.youtube.patches.MinimalMiniplayerPatch");
            miniHeight=cls.getDeclaredField("bottomUiHeight");miniHeight.setAccessible(true);
            miniEnabled=cls.getDeclaredField("ENABLED");miniEnabled.setAccessible(true);
            miniNav=cls.getDeclaredField("navigationBarRef");miniNav.setAccessible(true);
            miniSetHeight=cls.getDeclaredMethod("setBottomUiHeight",int.class);
        }catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){miniSetHeight=null;}
    }
    private void applyMini(View root,float ceiling,float density){
        findMiniApi();
        if(miniSetHeight==null)return;
        try{
            if(!miniEnabled.getBoolean(null))return;
            Object ref=miniNav.get(null);
            View nav=ref instanceof WeakReference&&((WeakReference<?>)ref).get() instanceof View?(View)((WeakReference<?>)ref).get():null;
            if(nav==null||nav.getRootView()!=root){
                int id=root.getResources().getIdentifier("bottom_bar_container","id",root.getContext().getPackageName());
                nav=id==0?null:root.findViewById(id);
            }
            if(nav==null||!nav.isShown()||nav.getWidth()<nav.getHeight()){restoreMini();return;}
            nav.getLocationInWindow(xy);
            int restingTop=xy[1]-Math.round(nav.getTranslationY());
            int extra=Math.max(0,(int)Math.ceil(restingTop-ceiling));
            if(extra>root.getHeight()/3){restoreMini();return;}
            int current=miniHeight.getInt(null);
            if(baseMini<0||current!=appliedMini)baseMini=current;
            // Morphe's barBoundsFor uses max(BAR_MARGIN,bottomUiHeight) below its whole
            // player. Its public setter reapplies coordinated video AND control rectangles.
            int target=Math.max(baseMini,extra);
            if(current!=target)miniSetHeight.invoke(null,target);
            appliedMini=miniHeight.getInt(null);
        }catch(ReflectiveOperationException|RuntimeException e){Log.w("KrakenGlass","Native mini-player clearance unavailable",e);miniSetHeight=null;}
    }
    private static boolean contains(View ancestor,View child){
        for(View v=child;v!=null;){if(v==ancestor)return true;ViewParent p=v.getParent();v=p instanceof View?(View)p:null;}
        return false;
    }
    private void restoreMini(){
        if(miniSetHeight!=null&&baseMini>=0){
            try{if(miniHeight.getInt(null)==appliedMini&&baseMini!=appliedMini)miniSetHeight.invoke(null,baseMini);}
            catch(ReflectiveOperationException|RuntimeException ignored){}
        }
        baseMini=appliedMini=-1;
    }
    void restore(){setShortsRoom(0);restoreMini();}
}
