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
    private final java.util.WeakHashMap<View,float[]> movedControls=new java.util.WeakHashMap<>();
    private WeakReference<View> adjustedOverlay=new WeakReference<>(null);
    private int overlayBase,overlayApplied;
    private static final String[] SHORT_CONTROLS={"reel_progress_bar"};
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
        if(isShorts(root,bar))applyShorts(glass.top-5*density,density);else restoreShorts();
        applyMini(root,glass.top-8*density,density);
    }
    private void applyShorts(float ceiling,float density){
        View fragment=shortsRoot.get();if(fragment==null)return;
        // The original 21.35.448 layout has a full MATCH_PARENT FrameLayout
        // reel_player_overlay_container containing delegated controls, footer and
        // progress; the video itself is outside this overlay. Re-measure that
        // container instead of translating isolated nested controls into a clip.
        int overlayId=fragment.getResources().getIdentifier("reel_player_overlay_container","id",fragment.getContext().getPackageName());
        View overlay=overlayId==0?null:findLargest(fragment,overlayId);
        if(overlay!=null&&overlay.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams
            &&overlay.getLayoutParams().height==ViewGroup.LayoutParams.MATCH_PARENT
            &&overlay.getHeight()>fragment.getHeight()/3){
            android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)overlay.getLayoutParams();
            if(adjustedOverlay.get()!=overlay){
                restoreOverlay();adjustedOverlay=new WeakReference<>(overlay);
                overlayBase=overlayApplied=lp.bottomMargin;
                Log.i("KrakenGlass","Shorts controls overlay "+overlay.getWidth()+"x"+overlay.getHeight());
            }
            if(lp.bottomMargin!=overlayApplied){overlayBase=overlayApplied=lp.bottomMargin;}
            if(overlay.isLayoutRequested())return;
            overlay.getLocationInWindow(xy);
            int baselineBottom=xy[1]+overlay.getHeight()+overlayApplied-overlayBase;
            float safe=ceiling;
            for(ViewParent p=overlay.getParent();p instanceof ViewGroup;p=p.getParent()){
                ViewGroup parent=(ViewGroup)p;
                if(parent.getClipChildren()||parent.getClipToPadding()){
                    parent.getLocationInWindow(xy);
                    safe=Math.min(safe,xy[1]+parent.getHeight()-(parent.getClipToPadding()?parent.getPaddingBottom():0));
                }
                if(parent==fragment)break;
            }
            // Reserve a small footer inset even if native video room already fits the bar.
            // The title/audio elements extend past the nominal delegated footer boundary.
            int correction=Math.max(Math.round(14*density),Math.round(baselineBottom-safe+8*density));
            correction=Math.min(Math.round(76*density),correction);
            int next=overlayBase+correction;
            if(Math.abs(lp.bottomMargin-next)>2){
                lp.bottomMargin=next;overlayApplied=next;
                overlay.setLayoutParams(lp);
                return; // wait for native layout before evaluating the progress presenter
            }
        }else restoreOverlay();
        java.util.ArrayList<View> targets=new java.util.ArrayList<>();
        for(String name:SHORT_CONTROLS){
            int id=fragment.getResources().getIdentifier(name,"id",fragment.getContext().getPackageName());
            View v=id==0?null:findLargest(overlay!=null?overlay:fragment,id);
            if(v==null||!v.isShown()||v.getHeight()==0||v.getHeight()>fragment.getHeight()*0.6f)continue;
            boolean nested=false;for(View parent:targets)if(contains(parent,v)){nested=true;break;}
            if(!nested)targets.add(v);
        }
        for(View old:new java.util.ArrayList<>(movedControls.keySet()))if(!targets.contains(old))restoreControl(old);
        for(View v:targets){
            float current=v.getTranslationY();float[] state=movedControls.get(v);
            if(state==null){state=new float[]{current,current};movedControls.put(v,state);}
            if(Math.abs(current-state[1])>0.75f)state[0]=current;
            v.getLocationInWindow(xy);float baseBottom=xy[1]+v.getHeight()-current+state[0];
            float safe=ceiling;
            // A parent can crop the footer even when the video surface extends farther.
            for(ViewParent p=v.getParent();p instanceof ViewGroup;p=p.getParent()){
                ViewGroup parent=(ViewGroup)p;if(parent.getClipChildren()||parent.getClipToPadding()){
                    parent.getLocationInWindow(xy);safe=Math.min(safe,xy[1]+parent.getHeight()-(parent.getClipToPadding()?parent.getPaddingBottom():0)-2*density);
                }
                if(parent==fragment)break;
            }
            float correction=Math.min(100*density,Math.max(0,baseBottom-safe));
            float next=state[0]-correction;
            if(Math.abs(current-next)>0.75f)v.setTranslationY(next);
            state[1]=next;
        }
    }
    private static View findLargest(View root,int id){
        if(root==null||!root.isShown()||root.getAlpha()==0)return null;
        View best=root.getId()==id&&root.getWidth()>0&&root.getHeight()>0?root:null;
        if(root instanceof ViewGroup){ViewGroup g=(ViewGroup)root;
            for(int i=0;i<g.getChildCount();i++){
                View candidate=findLargest(g.getChildAt(i),id);
                if(candidate!=null&&(best==null||area(candidate)>area(best)))best=candidate;
            }
        }
        return best;
    }
    private static long area(View v){
        android.graphics.Rect r=new android.graphics.Rect();
        return v.getGlobalVisibleRect(r)?(long)r.width()*r.height():0;
    }
    private void restoreOverlay(){
        View v=adjustedOverlay.get();
        if(v!=null&&v.getLayoutParams() instanceof android.widget.FrameLayout.LayoutParams){
            android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)v.getLayoutParams();
            if(lp.bottomMargin==overlayApplied&&overlayBase!=overlayApplied){lp.bottomMargin=overlayBase;v.setLayoutParams(lp);}
        }
        adjustedOverlay=new WeakReference<>(null);
    }
    private void restoreControl(View v){
        float[] state=movedControls.remove(v);
        if(v!=null&&state!=null&&Math.abs(v.getTranslationY()-state[1])<0.75f)v.setTranslationY(state[0]);
    }
    private void restoreShorts(){restoreOverlay();for(View v:new java.util.ArrayList<>(movedControls.keySet()))restoreControl(v);}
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
    void restore(){restoreShorts();restoreClip();restoreMini();}
}
