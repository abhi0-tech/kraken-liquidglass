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
    private static WeakReference<View> shortsViewport=new WeakReference<>(null);
    private WeakReference<View> adjustedViewport=new WeakReference<>(null);
    private int baseMargin,appliedMargin;
    static void registerViewport(View v){if(v!=null)shortsViewport=new WeakReference<>(v);}
    private WeakReference<View> paddedShorts=new WeakReference<>(null);
    private int basePadding,appliedPadding;
    private final java.util.WeakHashMap<ViewGroup,boolean[]> footerClips=new java.util.WeakHashMap<>();
    private long lastShortsUpdate;
    private WeakReference<View> shiftedProgress=new WeakReference<>(null);
    private float progressBase,progressApplied;
    private static final String[] FOOTER_GROUPS={"reel_player_delegated_overlay","reel_player_footer_container","reel_bottom_action_bar_container","reel_right_footer_offline"};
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
            &&v.getGlobalVisibleRect(r)&&r.height()>(bar==null?0:root.getHeight()/3)&&!contains(v,bar);
    }
    void apply(View root,View bar,RectF glass,float density,float liftedTop){
        if(root==null)return;
        if(isShorts(root,bar))applyShorts(glass.top-5*density,density);else restoreShorts();
        applyMini(root,glass.top-8*density,density);
    }
    private void applyShorts(float ceiling,float density){
        View fragment=shortsRoot.get();if(fragment==null)return;
        long now=android.os.SystemClock.uptimeMillis();
        if((paddedShorts.get()==fragment||adjustedViewport.get()!=null)&&now-lastShortsUpdate<100)return;
        lastShortsUpdate=now;
        // Use the very same measured view that YouTube's native Shorts inset
        // controller (mef) uses. A bottom margin remeasures video AND overlay,
        // instead of padding the fragment and clipping its absolute Litho footer.
        View viewport=shortsViewport.get();
        if(viewport!=null&&contains(fragment,viewport)&&viewport.isShown()
                &&viewport.getLayoutParams() instanceof ViewGroup.MarginLayoutParams){
            if(adjustedViewport.get()!=viewport){
                restoreShorts();
                adjustedViewport=new WeakReference<>(viewport);
                baseMargin=appliedMargin=((ViewGroup.MarginLayoutParams)viewport.getLayoutParams()).bottomMargin;
            }
            ViewGroup.MarginLayoutParams lp=(ViewGroup.MarginLayoutParams)viewport.getLayoutParams();
            if(lp.bottomMargin!=appliedMargin)baseMargin=lp.bottomMargin;
            viewport.getLocationInWindow(xy);
            float naturalBottom=xy[1]+viewport.getHeight()+lp.bottomMargin-baseMargin;
            // Reserve a stable gap above the glass; native footer/seekbar remain
            // inside the remeasured player rather than being independently lifted.
            int extra=Math.max(0,(int)Math.ceil(naturalBottom-ceiling+8*density));
            int desired=baseMargin+Math.min(extra,Math.round(fragment.getHeight()*0.22f));
            if(Math.abs(desired-lp.bottomMargin)>2){
                lp.bottomMargin=desired;viewport.setLayoutParams(lp);appliedMargin=desired;
                Log.i("KrakenGlass","Native Shorts viewport margin="+desired+" baseline="+baseMargin+" view="+viewport.getClass().getName());
            }else appliedMargin=lp.bottomMargin;
            return;
        }
        restoreViewport();
        if(paddedShorts.get()!=fragment){
            restoreShorts();paddedShorts=new WeakReference<>(fragment);
            basePadding=appliedPadding=fragment.getPaddingBottom();
        }
        int current=fragment.getPaddingBottom();
        if(current!=appliedPadding)basePadding=current;
        // Same unit as Morphe's native Shorts inset: the fragment's measured
        // viewport. Reflow the native player, progress and content together.
        fragment.getLocationInWindow(xy);
        float bottom=xy[1]+fragment.getHeight();
        int desired=Math.max(basePadding,Math.round(bottom-ceiling+16*density));
        // Keep an extra small safe zone for the bottom audio control/title even
        // when native room was already reserved. Never stack with previous padding.
        desired=Math.max(desired,basePadding+Math.round(12*density));
        desired=Math.min(desired,Math.max(basePadding,Math.round(fragment.getHeight()*0.22f)));
        if(Math.abs(desired-current)>2){
            fragment.setPadding(fragment.getPaddingLeft(),fragment.getPaddingTop(),fragment.getPaddingRight(),desired);
            appliedPadding=desired;
            Log.i("KrakenGlass","Shorts viewport bottom="+bottom+" glass="+ceiling+" native="+basePadding+" inset="+desired);
        }else appliedPadding=current;
        // Litho footer groups may extend past their own measured rectangle, while
        // the fragment still clips at the new safe viewport. Do not change the
        // clip on the video, entire screen or any non-Shorts container.
        java.util.HashSet<ViewGroup> active=new java.util.HashSet<>();
        for(String name:FOOTER_GROUPS){
            int id=fragment.getResources().getIdentifier(name,"id",fragment.getContext().getPackageName());
            View v=id==0?null:findLargest(fragment,id);
            if(!(v instanceof ViewGroup))continue;
            ViewGroup group=(ViewGroup)v;active.add(group);
            if(!footerClips.containsKey(group)){
                footerClips.put(group,new boolean[]{group.getClipChildren(),group.getClipToPadding()});
                group.setClipChildren(false);group.setClipToPadding(false);
                Log.i("KrakenGlass","Shorts footer clip "+name+" "+group.getWidth()+"x"+group.getHeight());
            }
        }
        for(ViewGroup group:new java.util.ArrayList<>(footerClips.keySet()))
            if(!active.contains(group))restoreFooter(group);
        // Some native variants position the progress presenter absolutely rather
        // than against the remeasured viewport. Correct only the small presenter,
        // and only after the root has settled.
        if(fragment.isLayoutRequested())return;
        int progressId=fragment.getResources().getIdentifier("reel_progress_bar","id",fragment.getContext().getPackageName());
        View progress=progressId==0?null:findLargest(fragment,progressId);
        if(progress==null||progress.getHeight()<=0||progress.getHeight()>fragment.getHeight()*0.25f){restoreProgress();return;}
        if(shiftedProgress.get()!=progress){
            restoreProgress();shiftedProgress=new WeakReference<>(progress);
            progressBase=progressApplied=progress.getTranslationY();
        }
        float translation=progress.getTranslationY();
        if(Math.abs(translation-progressApplied)>0.75f)progressBase=translation;
        progress.getLocationInWindow(xy);
        float bottomAtRest=xy[1]+progress.getHeight()-translation+progressBase;
        float next=progressBase-Math.min(80*density,Math.max(0,bottomAtRest-ceiling+2*density));
        if(Math.abs(next-translation)>0.75f)progress.setTranslationY(next);
        progressApplied=next;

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
    private void restoreFooter(ViewGroup group){
        boolean[] state=footerClips.remove(group);
        if(group!=null&&state!=null){group.setClipChildren(state[0]);group.setClipToPadding(state[1]);}
    }
    private void restoreProgress(){
        View progress=shiftedProgress.get();
        if(progress!=null&&Math.abs(progress.getTranslationY()-progressApplied)<0.75f)progress.setTranslationY(progressBase);
        shiftedProgress=new WeakReference<>(null);
    }
    private void restoreViewport(){
        View v=adjustedViewport.get();
        if(v!=null&&v.getLayoutParams() instanceof ViewGroup.MarginLayoutParams){
            ViewGroup.MarginLayoutParams lp=(ViewGroup.MarginLayoutParams)v.getLayoutParams();
            if(lp.bottomMargin==appliedMargin&&lp.bottomMargin!=baseMargin){lp.bottomMargin=baseMargin;v.setLayoutParams(lp);}
        }
        adjustedViewport=new WeakReference<>(null);
    }
    private void restoreShorts(){
        restoreViewport();
        restoreProgress();
        View fragment=paddedShorts.get();
        if(fragment!=null&&fragment.getPaddingBottom()==appliedPadding&&basePadding!=appliedPadding)
            fragment.setPadding(fragment.getPaddingLeft(),fragment.getPaddingTop(),fragment.getPaddingRight(),basePadding);
        paddedShorts=new WeakReference<>(null);
        for(ViewGroup group:new java.util.ArrayList<>(footerClips.keySet()))restoreFooter(group);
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
            // bottomUiHeight is the total room below the player, measured
            // from the root bottom to the capsule ceiling. The minimal
            // bar container carries its own bottom padding/progress area
            // below the visible bar, so reserving the full room left a
            // ~115 px (~44 dp) visible gap over the capsule. Trim 40 dp
            // so the visible bar floats only ~4 dp above the capsule,
            // with no floor at baseMini: Morphe reads the capsule room
            // we publish through the bottom-UI hook as its native room,
            // so flooring at baseMini cancelled the trim entirely.
            root.getLocationInWindow(xy);
            int roomFromBottom=Math.max(0,(int)Math.ceil(xy[1]+root.getHeight()-ceiling));
            int target=Math.max(0,roomFromBottom-Math.round(40*density));
            if(current!=target){
                Log.i("KrakenGlass","Miniplayer clearance bottomUiHeight "+current+" -> "+target+" base="+baseMini+" extra="+extra);
                miniSetHeight.invoke(null,target);
            }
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
