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
    private static final String[] FOOTER_GROUPS={"reel_player_footer_container","reel_bottom_action_bar_container"};
    // Footer/progress views lifted by translation only, with their native
    // translation remembered so leaving Shorts restores them exactly.
    private final java.util.WeakHashMap<View,float[]> lifted=new java.util.WeakHashMap<>();
    private WeakReference<View> cachedFragment=new WeakReference<>(null);
    private java.util.List<View> cachedFooters=new java.util.ArrayList<>();
    private WeakReference<View> cachedProgress=new WeakReference<>(null);
    private long lastFooterFind;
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
        if(isShorts(root,bar))applyShorts(glass.top-5*density,density,bar);else restoreShorts();
        applyMini(root,glass.top-8*density,density);
    }
    private void applyShorts(float ceiling,float density,View bar){
        View fragment=shortsRoot.get();if(fragment==null)return;
        long now=android.os.SystemClock.uptimeMillis();
        // Never resize the Shorts viewport. Changing its bottom margin (or
        // fragment padding) remeasures the player and recreates the video
        // surface, which is the black flash / jump seen while Shorts is
        // opening and closing. Shorts stays full-bleed behind the capsule;
        // only the footer (title/channel/actions) and the progress bar are
        // lifted above the capsule by translation, which neither
        // remeasures nor touches the surface.
        if(cachedFragment.get()!=fragment||now-lastFooterFind>1000){
            cachedFragment=new WeakReference<>(fragment);lastFooterFind=now;
            cachedFooters=new java.util.ArrayList<>();
            for(String name:FOOTER_GROUPS){
                int id=fragment.getResources().getIdentifier(name,"id",fragment.getContext().getPackageName());
                View v=id==0?null:findLargest(fragment,id);
                if(v!=null&&v.getHeight()>0&&v.getHeight()<=fragment.getHeight()*0.35f)cachedFooters.add(v);
            }
            // Lift only the outermost footer if one contains another.
            java.util.List<View> outermost=new java.util.ArrayList<>();
            for(View v:cachedFooters){
                boolean nested=false;
                for(View other:cachedFooters)if(other!=v&&contains(other,v)){nested=true;break;}
                if(!nested)outermost.add(v);
            }
            cachedFooters=outermost;
            // The seekbar id varies and it may live outside the Shorts
            // fragment (activity-level overlay), so search the whole root
            // for a thin full-width progress/seek view at the bottom.
            View progress=findSeekbar(fragment.getRootView(),0,new int[]{2000});
            if(progress==null)progress=findSeekbarFallback(fragment.getRootView(),bar,0,new int[]{2000});
            if(cachedFooters.isEmpty()){
                java.util.List<View> found=new java.util.ArrayList<>();
                collectFooters(fragment.getRootView(),bar,progress,0,new int[]{2000},found);
                // Outermost only.
                for(View v:found){
                    boolean nested=false;
                    for(View other:found)if(other!=v&&contains(other,v)){nested=true;break;}
                    if(!nested)cachedFooters.add(v);
                }
            }
            cachedProgress=new WeakReference<>(progress);
            if(progress!=null){
                String line="Shorts seekbar "+progress.getClass().getSimpleName()
                    +" id="+idName(progress)+" "+progress.getWidth()+"x"+progress.getHeight();
                if(!line.equals(lastSeekbarLog)){lastSeekbarLog=line;Log.i("KrakenGlass",line);}
            }else logSeekbarCandidates(fragment.getRootView());
            StringBuilder footerLog=new StringBuilder("Shorts footers:");
            for(View footer:cachedFooters)footerLog.append(" [").append(footer.getClass().getSimpleName())
                .append(" id=").append(idName(footer)).append(" ")
                .append(footer.getWidth()).append("x").append(footer.getHeight()).append("]");
            if(!footerLog.toString().equals(lastFooterLog)){
                lastFooterLog=footerLog.toString();Log.i("KrakenGlass",lastFooterLog);
            }
            if(cachedFooters.isEmpty())logFooterCandidates(fragment.getRootView(),bar);
        }
        java.util.HashSet<View> active=new java.util.HashSet<>();
        // The footer (channel/title/audio) is Litho-drawn inside the
        // full-screen Shorts view, not separate views, so it cannot be
        // lifted alone. Shift the whole Shorts fragment up by most of the
        // seekbar lift instead: footer, video and seekbar move as one
        // stack, no remeasure, no surface recreation. The seekbar takes
        // any remaining lift itself.
        View seekbar=cachedProgress.get();
        float fragmentLift=0;
        if(seekbar!=null&&seekbar.isAttachedToWindow()){
            float[] state=lifted.get(seekbar);
            float base=state==null?seekbar.getTranslationY():state[0];
            seekbar.getLocationInWindow(xy);
            float bottomAtRest=xy[1]+seekbar.getHeight()-seekbar.getTranslationY()+base;
            // Undo the fragment shift already applied, if any.
            float[] fragmentState=lifted.get(fragment);
            if(fragmentState!=null)bottomAtRest+=fragmentState[0]-fragmentState[1];
            // Cap the fragment shift so the Shorts top header stays below
            // the status bar; the seekbar takes the remaining lift itself.
            fragmentLift=Math.min(Math.max(0f,bottomAtRest-ceiling),24*density);
        }
        if(fragmentLift>0.75f){
            float[] state=lifted.get(fragment);
            float base=state==null?fragment.getTranslationY():state[0];
            if(state!=null&&Math.abs(fragment.getTranslationY()-state[1])>0.75f)base=fragment.getTranslationY();
            float next=base-fragmentLift;
            if(Math.abs(next-fragment.getTranslationY())>0.75f)fragment.setTranslationY(next);
            lifted.put(fragment,new float[]{base,next});
            active.add(fragment);
        }
        // Stack order above the capsule: seekbar line at the video's bottom
        // edge, footer (channel/title/audio) above the seekbar. Lifting
        // both to the same ceiling overlapped them.
        float footerCeiling=ceiling-28*density;
        for(View footer:cachedFooters){
            if(footer.isAttachedToWindow()&&footer.isShown()&&liftAbove(footer,footerCeiling,160*density))active.add(footer);
        }
        View progress=cachedProgress.get();
        boolean progressInFooter=false;
        if(progress!=null)for(View footer:cachedFooters)if(contains(footer,progress))progressInFooter=true;
        // Seekbar sits a little lower than the capsule ceiling so its
        // line clears the title/audio row instead of cutting through it.
        if(progress!=null&&!progressInFooter&&progress.isAttachedToWindow()&&progress.isShown()
                &&liftAbove(progress,ceiling+10*density,120*density))active.add(progress);
        for(View v:new java.util.ArrayList<>(lifted.keySet()))
            if(!active.contains(v))restoreLift(v);
    }
    /** Translate a bottom-anchored overlay so its bottom sits at the ceiling. */
    private boolean liftAbove(View v,float ceiling,float maxLift){
        float[] state=lifted.get(v);
        float current=v.getTranslationY();
        float base=state==null?current:state[0];
        if(state!=null&&Math.abs(current-state[1])>0.75f)base=current; // native moved it
        v.getLocationInWindow(xy);
        float bottomAtRest=xy[1]+v.getHeight()-current+base;
        float lift=Math.min(maxLift,Math.max(0f,bottomAtRest-ceiling));
        float next=base-lift;
        if(lift<=0.75f){restoreLift(v);return false;}
        if(Math.abs(next-current)>0.75f)v.setTranslationY(next);
        lifted.put(v,new float[]{base,next});
        return true;
    }
    private void restoreLift(View v){
        float[] state=lifted.remove(v);
        if(v!=null&&state!=null&&Math.abs(v.getTranslationY()-state[1])<0.75f)
            v.setTranslationY(state[0]);
    }
    private static String idName(View v){
        try{return v.getId()>0?v.getResources().getResourceEntryName(v.getId()):"none";}
        catch(RuntimeException e){return "?";}
    }
    private static View findSeekbar(View v,int depth,int[] budget){
        if(v==null||depth>16||budget[0]--<=0||v.getVisibility()!=View.VISIBLE)return null;
        View best=null;
        try{
            String name=idName(v).toLowerCase(java.util.Locale.ROOT);
            String cls=v.getClass().getSimpleName().toLowerCase(java.util.Locale.ROOT);
            View root=v.getRootView();
            float density=v.getResources().getDisplayMetrics().density;
            if((name.contains("progress")||name.contains("seek")
                    ||cls.contains("seekbar")||cls.contains("progressbar"))
                    &&v.getWidth()>=root.getWidth()*0.7f
                    &&v.getHeight()>0&&v.getHeight()<=72*density){
                int[] pos=new int[2];v.getLocationInWindow(pos);
                int[] rootPos=new int[2];root.getLocationInWindow(rootPos);
                // Anchored in the bottom strip, where the capsule sits.
                if(pos[1]+v.getHeight()>=rootPos[1]+root.getHeight()*0.80f)best=v;
            }
        }catch(RuntimeException ignored){}
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View candidate=findSeekbar(g.getChildAt(i),depth+1,budget);
                if(candidate!=null&&(best==null||candidate.getWidth()>best.getWidth()))best=candidate;
            }
        }
        return best;
    }
    /**
     * The Shorts seekbar is an obfuscated custom view with no id (logged as
     * class "jla", full width, ~51dp tall, bottom just above the screen
     * bottom). Fall back to the thin full-width bottom-strip view that is
     * neither the navbar nor its container and does not sit flush with the
     * screen bottom.
     */
    private static View findSeekbarFallback(View v,View bar,int depth,int[] budget){
        if(v==null||depth>16||budget[0]--<=0||v.getVisibility()!=View.VISIBLE)return null;
        View best=null;
        try{
            String name=idName(v);
            View root=v.getRootView();
            float density=v.getResources().getDisplayMetrics().density;
            if(v!=bar&&!contains(v,bar)&&!contains(bar,v)
                    &&!"bottom_bar_container".equals(name)&&!"pivot_bar".equals(name)
                    &&v.getWidth()>=root.getWidth()*0.9f
                    &&v.getHeight()>=16*density&&v.getHeight()<=72*density){
                int[] pos=new int[2];v.getLocationInWindow(pos);
                int[] rootPos=new int[2];root.getLocationInWindow(rootPos);
                int bottom=pos[1]+v.getHeight()-rootPos[1];
                if(bottom>=root.getHeight()*0.85f&&bottom<root.getHeight()-8*density)best=v;
            }
        }catch(RuntimeException ignored){}
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View candidate=findSeekbarFallback(g.getChildAt(i),bar,depth+1,budget);
                if(candidate!=null&&(best==null||candidate.getHeight()<best.getHeight()))best=candidate;
            }
        }
        return best;
    }
    /**
     * Footer ids do not resolve on current builds (logged empty), so fall
     * back to shape: a wide overlay block taller than the seekbar, sitting
     * in the bottom strip above the seekbar, neither navbar nor container.
     */
    private static void collectFooters(View v,View bar,View progress,int depth,int[] budget,java.util.List<View> out){
        if(v==null||depth>16||budget[0]--<=0||v.getVisibility()!=View.VISIBLE)return;
        try{
            String name=idName(v);
            View root=v.getRootView();
            float density=v.getResources().getDisplayMetrics().density;
            if(v!=bar&&v!=progress&&!contains(v,bar)&&!contains(bar,v)
                    &&!"bottom_bar_container".equals(name)&&!"pivot_bar".equals(name)
                    &&v.getWidth()>=root.getWidth()*0.5f
                    &&v.getHeight()>48*density&&v.getHeight()<=root.getHeight()*0.40f){
                int[] pos=new int[2];v.getLocationInWindow(pos);
                int[] rootPos=new int[2];root.getLocationInWindow(rootPos);
                int bottom=pos[1]+v.getHeight()-rootPos[1];
                if(bottom>=root.getHeight()*0.75f&&bottom<=root.getHeight())out.add(v);
            }
        }catch(RuntimeException ignored){}
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)collectFooters(g.getChildAt(i),bar,progress,depth+1,budget,out);
        }
    }
    private static String lastFooterCandidateLog="";
    private static void logFooterCandidates(View root,View bar){
        StringBuilder out=new StringBuilder();
        collectFooterCandidates(root,bar,0,new int[]{2000},out);
        String line=out.toString();
        if(!line.equals(lastFooterCandidateLog)){
            lastFooterCandidateLog=line;
            Log.i("KrakenGlass","Shorts footer candidates:"+line);
        }
    }
    private static void collectFooterCandidates(View v,View bar,int depth,int[] budget,StringBuilder out){
        if(v==null||depth>16||budget[0]--<=0||out.length()>900)return;
        try{
            View root=v.getRootView();
            float density=v.getResources().getDisplayMetrics().density;
            if(v.getVisibility()==View.VISIBLE&&v!=bar
                    &&v.getWidth()>=root.getWidth()*0.4f
                    &&v.getHeight()>24*density&&v.getHeight()<=root.getHeight()*0.5f){
                int[] pos=new int[2];v.getLocationInWindow(pos);
                int[] rootPos=new int[2];root.getLocationInWindow(rootPos);
                int bottom=pos[1]+v.getHeight()-rootPos[1];
                if(bottom>=root.getHeight()*0.75f)
                    out.append(" [").append(v.getClass().getSimpleName())
                       .append(" id=").append(idName(v))
                       .append(" ").append(v.getWidth()).append("x").append(v.getHeight())
                       .append(" bottom=").append(bottom).append("]");
            }
        }catch(RuntimeException ignored){}
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)collectFooterCandidates(g.getChildAt(i),bar,depth+1,budget,out);
        }
    }
    private static String lastCandidateLog="";
    private static String lastSeekbarLog="";
    private static String lastFooterLog="";
    /** One diagnostic line naming thin full-width views in the bottom strip. */
    private static void logSeekbarCandidates(View root){
        StringBuilder out=new StringBuilder();
        collectCandidates(root,0,new int[]{2000},out);
        String line=out.toString();
        if(!line.equals(lastCandidateLog)){
            lastCandidateLog=line;
            Log.i("KrakenGlass","Shorts seekbar not found; bottom candidates:"+line);
        }
    }
    private static void collectCandidates(View v,int depth,int[] budget,StringBuilder out){
        if(v==null||depth>16||budget[0]--<=0||out.length()>600)return;
        try{
            View root=v.getRootView();
            float density=v.getResources().getDisplayMetrics().density;
            if(v.getVisibility()==View.VISIBLE&&v.getWidth()>=root.getWidth()*0.7f
                    &&v.getHeight()>0&&v.getHeight()<=72*density){
                int[] pos=new int[2];v.getLocationInWindow(pos);
                int[] rootPos=new int[2];root.getLocationInWindow(rootPos);
                if(pos[1]+v.getHeight()>=rootPos[1]+root.getHeight()*0.85f)
                    out.append(" [").append(v.getClass().getSimpleName())
                       .append(" id=").append(idName(v))
                       .append(" ").append(v.getWidth()).append("x").append(v.getHeight())
                       .append(" bottom=").append(pos[1]+v.getHeight()-rootPos[1]).append("]");
            }
        }catch(RuntimeException ignored){}
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)collectCandidates(g.getChildAt(i),depth+1,budget,out);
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
        for(View v:new java.util.ArrayList<>(lifted.keySet()))restoreLift(v);
        cachedFragment=new WeakReference<>(null);cachedFooters=new java.util.ArrayList<>();
        cachedProgress=new WeakReference<>(null);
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
