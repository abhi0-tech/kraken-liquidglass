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
    private static Field miniHeight,miniEnabled,miniNav,miniContainer;
    private static Method miniSetHeight;
    private static boolean searchedMini;
    private final int[] xy=new int[2];
    private int baseMini=-1,appliedMini=-1;
    private WeakReference<View> clippedMini=new WeakReference<>(null);
    private android.view.ViewOutlineProvider originalOutline;
    private boolean originalClip;
    static void registerShorts(View view){if(view!=null)shortsRoot=new WeakReference<>(view);}
    static void registerShortsController(Object controller){}
    static int shortsBottomRoom(int nativeRoom){return nativeRoom;}
    static boolean isShorts(View root,View bar){
        View v=shortsRoot.get();android.graphics.Rect r=new android.graphics.Rect();
        return v!=null&&v.getRootView()==root&&v.isShown()&&v.isAttachedToWindow()
            &&v.getGlobalVisibleRect(r)&&r.height()>root.getHeight()/3&&!contains(v,bar);
    }
    void apply(View root,View bar,RectF glass,float density,float liftedTop){
        if(root==null)return;
        applyMini(root,glass.top-8*density,density);
    }
    private void roundMini(View root,float density) throws ReflectiveOperationException{
        if(miniContainer==null)return;
        Object ref=miniContainer.get(null);
        View v=ref instanceof WeakReference&&((WeakReference<?>)ref).get() instanceof View?(View)((WeakReference<?>)ref).get():null;
        if(v==null||!v.isShown()||v.getRootView()!=root||v.getWidth()<root.getWidth()/2){restoreClip();return;}
        if(clippedMini.get()==v)return;
        restoreClip();clippedMini=new WeakReference<>(v);originalOutline=v.getOutlineProvider();originalClip=v.getClipToOutline();
        v.setOutlineProvider(new android.view.ViewOutlineProvider(){
            @Override public void getOutline(View view,android.graphics.Outline outline){
                if(view.getWidth()>0&&view.getHeight()>0)outline.setRoundRect(0,0,view.getWidth(),view.getHeight(),12*density);
            }
        });v.setClipToOutline(true);v.invalidateOutline();
    }
    private void restoreClip(){
        View v=clippedMini.get();if(v!=null){v.setOutlineProvider(originalOutline);v.setClipToOutline(originalClip);v.invalidateOutline();}
        clippedMini=new WeakReference<>(null);originalOutline=null;
    }
    private static void findMiniApi(){
        if(searchedMini)return;
        searchedMini=true;
        try{
            Class<?> cls=Class.forName("app.morphe.extension.youtube.patches.MinimalMiniplayerPatch");
            miniHeight=cls.getDeclaredField("bottomUiHeight");miniHeight.setAccessible(true);
            miniEnabled=cls.getDeclaredField("ENABLED");miniEnabled.setAccessible(true);
            miniNav=cls.getDeclaredField("navigationBarRef");miniNav.setAccessible(true);
            try{miniContainer=cls.getDeclaredField("barContainerRef");miniContainer.setAccessible(true);}catch(ReflectiveOperationException ignored){}
            miniSetHeight=cls.getDeclaredMethod("setBottomUiHeight",int.class);
        }catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){miniSetHeight=null;}
    }
    private void applyMini(View root,float ceiling,float density){
        findMiniApi();
        if(miniSetHeight==null)return;
        try{
            if(!miniEnabled.getBoolean(null)){restoreClip();return;}
            roundMini(root,density);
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
    void restore(){restoreClip();restoreMini();}
}
