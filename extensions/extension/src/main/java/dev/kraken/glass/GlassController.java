package dev.kraken.glass;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/**
 * YouTube 21.35.448 PivotBar is a HorizontalScrollView containing one LinearLayout.
 * Compose in window pixels on a decor overlay, not inside that scroll view's clipped
 * background. Native tab views remain the source of rendering and handle input.
 */
final class GlassController implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private static final WeakHashMap<View,WeakReference<GlassController>> INSTANCES=new WeakHashMap<>();
    private final View bar;
    private final PowerManager power;
    private final float density;
    private final int[] xy=new int[2],rootXY=new int[2];
    private final Rect visible=new Rect();
    private final RectF bounds=new RectF(),tabUnion=new RectF(),tmp=new RectF();
    private ViewTreeObserver observer;
    private WeakReference<View> selected=new WeakReference<>(null);
    private GlassOverlay glass;
    private TouchShield shield;
    private final PlayerClearance clearance=new PlayerClearance();
    private final int[] rootScreenXY=new int[2];
    private boolean shieldOwned,shieldMoved,shieldMultiTouch;
    private float shieldDownX,shieldDownY;
    private int shieldDownTab=-1;
    private static final float BAR_PADDING_DP=9f;
    private View root;
    private boolean active,failed,pressed,logged;
    private float dragWindowX=Float.NaN,baseScaleX,baseScaleY,baseY,baseAlpha,appliedY,scale=1;
    private int lastDragTab=-1,downTab=-1;
    private float downX,downY;
    private boolean dragging,cancelling;
    private static final float NATIVE_ALPHA=0.001f;

    static void attach(View bar) {
        if(get(bar)!=null)return;
        GlassController c=new GlassController(bar);
        INSTANCES.put(bar,new WeakReference<>(c));
        bar.addOnAttachStateChangeListener(c);
        if(bar.isAttachedToWindow()) c.onViewAttachedToWindow(bar);
    }
    private static GlassController get(View bar) {
        WeakReference<GlassController> ref=INSTANCES.get(bar);
        return ref==null?null:ref.get();
    }
    static void refreshAll() {
        for(WeakReference<GlassController> ref:INSTANCES.values()){
            GlassController c=ref.get();
            if(c!=null)c.bar.postInvalidateOnAnimation();
        }
    }
    static void selection(View tab,boolean active) {
        if(!active)return;
        for(View v=tab;v!=null;){
            GlassController c=get(v);
            if(c!=null){c.selected=new WeakReference<>(tab);if(!c.pressed)c.dragWindowX=Float.NaN;if(c.glass!=null)c.glass.foregroundDirty=true;c.bar.postInvalidateOnAnimation();return;}
            ViewParent p=v.getParent();v=p instanceof View?(View)p:null;
        }
    }
    static boolean touch(View bar,MotionEvent event) {
        GlassController c=get(bar);
        if(c==null||!c.active||!KrakenSettings.enabled()||c.cancelling)return false;
        boolean consume=false;
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                c.pressed=true;c.dragging=false;c.dragWindowX=Float.NaN;c.downX=event.getRawX();c.downY=event.getRawY();
                c.downTab=c.nearestTab(c.downX);c.lastDragTab=c.downTab;c.dragWindowX=Float.NaN;
                break;
            case MotionEvent.ACTION_MOVE:
                if(c.pressed){
                    float x=event.getRawX(),dx=Math.abs(x-c.downX),dy=Math.abs(event.getRawY()-c.downY);
                    if(!c.dragging&&KrakenSettings.slide()&&dx>android.view.ViewConfiguration.get(bar.getContext()).getScaledTouchSlop()&&dx>dy*1.2f){
                        // Let YouTube cancel its original down event before Kraken takes the drag.
                        MotionEvent cancel=MotionEvent.obtain(event);cancel.setAction(MotionEvent.ACTION_CANCEL);
                        c.cancelling=true;try{bar.dispatchTouchEvent(cancel);}finally{c.cancelling=false;cancel.recycle();}
                        c.dragging=true;
                    }
                    if(c.dragging){
                        consume=true;c.dragWindowX=x;
                        int tab=c.nearestTab(x);
                        if(tab!=c.lastDragTab&&tab>=0){c.lastDragTab=tab;if(!c.saving())bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                consume=c.dragging;
                if(c.dragging){
                    int index=c.nearestTab(event.getRawX());ViewGroup tabs=c.tabs();
                    if(tabs!=null&&index>=0&&index<tabs.getChildCount()){
                        View target=tabs.getChildAt(index);
                        if(target.isEnabled()&&target.isShown()){
                            c.dragWindowX=event.getRawX();
                            c.chooseTab(index);
                            bar.postDelayed(()->{if(!c.pressed){c.dragWindowX=Float.NaN;bar.postInvalidateOnAnimation();}},160);
                        }
                    }
                }
                c.pressed=false;c.dragging=false;if(!consume)c.dragWindowX=Float.NaN;c.lastDragTab=-1;break;
            case MotionEvent.ACTION_CANCEL:
                consume=c.dragging;c.pressed=false;c.dragging=false;c.dragWindowX=Float.NaN;c.lastDragTab=-1;break;
            default:consume=c.dragging;
        }
        bar.postInvalidateOnAnimation();
        return consume;
    }
    private void ensureShield(){
        if(shield!=null&&shield.getParent()==root)return;
        if(!(root instanceof FrameLayout))return;
        shield=new TouchShield(bar.getContext(),this);
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT);
        ((FrameLayout)root).addView(shield,lp);
        shield.setElevation(100*density);
        shield.bringToFront();
    }
    private void removeShield(){
        if(shield!=null&&shield.getParent() instanceof ViewGroup)((ViewGroup)shield.getParent()).removeView(shield);
        shield=null;shieldOwned=false;shieldMoved=false;shieldMultiTouch=false;
    }
    private static boolean insideRounded(RectF r,float x,float y){
        if(r.isEmpty()||!r.contains(x,y))return false;
        float radius=Math.min(r.width(),r.height())*0.5f*KrakenSettings.rounding()/100f;
        float dx=Math.max(0,Math.abs(x-r.centerX())-(r.width()/2-radius));
        float dy=Math.max(0,Math.abs(y-r.centerY())-(r.height()/2-radius));
        return dx*dx+dy*dy<=radius*radius;
    }
    private boolean hitGlass(float x,float y){
        if(!active||glass==null||!glass.prepared||!KrakenSettings.enabled()||!bar.isShown())return false;
        if(insideRounded(bounds,x,y))return true;
        // The animated selector can extend past the resting capsule. It is glass too.
        return insideRounded(glass.pill,x-glass.ox,y-glass.oy);
    }
    private void chooseTab(int index){
        ViewGroup group=tabs();
        if(group==null||index<0||index>=group.getChildCount())return;
        View target=group.getChildAt(index);
        if(!target.isEnabled()||!target.isShown())return;
        // Replay the native PivotBar touch path after releasing our gesture. This preserves
        // YouTube/Morphe listeners and handles tabs whose direct performClick is not enough.
        bar.post(()->{
            if(!target.isShown()||!target.isEnabled())return;
            rect(target,tmp);float cx=tmp.centerX(),cy=tmp.centerY();
            bar.getLocationInWindow(xy);
            float x=(cx-xy[0])/Math.max(0.01f,bar.getScaleX());
            float y=(cy-xy[1])/Math.max(0.01f,bar.getScaleY());
            long now=SystemClock.uptimeMillis();
            MotionEvent down=MotionEvent.obtain(now,now,MotionEvent.ACTION_DOWN,x,y,0);
            MotionEvent up=MotionEvent.obtain(now,now+1,MotionEvent.ACTION_UP,x,y,0);
            boolean accepted=false;
            cancelling=true;
            try{accepted=bar.dispatchTouchEvent(down);if(accepted)bar.dispatchTouchEvent(up);}
            catch(RuntimeException e){Log.w("KrakenGlass","Native tab tap failed",e);}
            finally{cancelling=false;down.recycle();up.recycle();}
            if(!accepted&&target.isClickable())target.performClick();
            Log.d("KrakenGlass","Native tab "+index+" touch accepted="+accepted);
        });
    }
    private boolean shieldTouch(MotionEvent event){
        if(root==null)return false;
        root.getLocationOnScreen(rootScreenXY);
        root.getLocationInWindow(rootXY);
        float x=event.getRawX()-(rootScreenXY[0]-rootXY[0]),y=event.getRawY()-(rootScreenXY[1]-rootXY[1]);
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            shieldOwned=hitGlass(x,y);
            if(!shieldOwned)return false; // The feed owns gestures that start outside the glass.
            pressed=true;dragging=false;dragWindowX=Float.NaN;
            shieldMoved=false;shieldMultiTouch=false;shieldDownX=x;shieldDownY=y;
            shieldDownTab=nearestTab(x);lastDragTab=shieldDownTab;
            bar.postInvalidateOnAnimation();return true;
        }
        if(!shieldOwned)return false;
        switch(action){
            case MotionEvent.ACTION_POINTER_DOWN:
                shieldMultiTouch=true;pressed=false;dragging=false;dragWindowX=Float.NaN;break;
            case MotionEvent.ACTION_MOVE:
                if(!shieldMultiTouch){
                    float dx=Math.abs(x-shieldDownX),dy=Math.abs(y-shieldDownY);
                    int slop=android.view.ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
                    if(dx>slop||dy>slop)shieldMoved=true;
                    if(!dragging&&KrakenSettings.slide()&&dx>slop&&dx>dy*1.2f)dragging=true;
                    if(dragging){
                        dragWindowX=x;int index=nearestTab(x);
                        if(index>=0&&index!=lastDragTab){lastDragTab=index;if(!saving())bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                if(!shieldMultiTouch){
                    if(dragging&&y>=bounds.top-24*density&&y<=bounds.bottom+24*density){
                        dragWindowX=x;chooseTab(nearestTab(x));
                        bar.postDelayed(()->{if(!pressed){dragWindowX=Float.NaN;bar.postInvalidateOnAnimation();}},160);
                    }else if(!shieldMoved&&hitGlass(x,y)){chooseTab(shieldDownTab);dragWindowX=Float.NaN;}
                    else dragWindowX=Float.NaN;
                }else dragWindowX=Float.NaN;
                shieldOwned=false;pressed=false;dragging=false;lastDragTab=-1;break;
            case MotionEvent.ACTION_CANCEL:
                shieldOwned=false;pressed=false;dragging=false;dragWindowX=Float.NaN;lastDragTab=-1;break;
            default:break;
        }
        bar.postInvalidateOnAnimation();return true;
    }
    private static final class TouchShield extends View{
        final GlassController controller;
        TouchShield(Context context,GlassController controller){
            super(context);this.controller=controller;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            setFocusable(false);setClickable(false);setWillNotDraw(true);
        }
        @Override public boolean onTouchEvent(MotionEvent event){
            return controller.shieldTouch(event);
        }
    }
    private GlassController(View bar){
        this.bar=bar;density=bar.getResources().getDisplayMetrics().density;
        power=(PowerManager)bar.getContext().getSystemService(Context.POWER_SERVICE);
    }
    @Override public void onViewAttachedToWindow(View v){
        observer=bar.getViewTreeObserver();observer.addOnPreDrawListener(this);
    }
    @Override public void onViewDetachedFromWindow(View v){
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=null;restore();
    }
    private boolean saving(){return power!=null&&power.isPowerSaveMode();}
    private boolean dark(){return (bar.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;}
    private ViewGroup tabs(){
        if(!(bar instanceof ViewGroup))return null;
        ViewGroup g=(ViewGroup)bar;
        return g.getChildCount()==1&&g.getChildAt(0) instanceof android.widget.LinearLayout?(ViewGroup)g.getChildAt(0):null;
    }
    private boolean eligible(){
        if(!KrakenSettings.enabled()||!bar.isShown()||!bar.isHardwareAccelerated()
            ||bar.getWidth()<bar.getHeight()*2||bar.getWidth()==0||bar.getHeight()==0||tabs()==null)return false;
        Drawable bg=bar.getBackground();
        if(bg!=null&&bg.getClass().getName().contains("GlassCapsuleDrawable"))return false;
        return bar.getGlobalVisibleRect(visible)&&visible.width()>0&&visible.height()>0;
    }
    private void rect(View v,RectF out){
        v.getLocationInWindow(xy);
        out.set(xy[0],xy[1],xy[0]+v.getWidth()*bar.getScaleX(),xy[1]+v.getHeight()*bar.getScaleY());
    }
    private boolean measureTabs(){
        ViewGroup t=tabs();if(t==null)return false;
        tabUnion.setEmpty();
        for(int i=0;i<t.getChildCount();i++){
            View v=t.getChildAt(i);
            if(v.getVisibility()!=View.VISIBLE||v.getWidth()<=0||v.getHeight()<=0)continue;
            rect(v,tmp);tabUnion.union(tmp);
        }
        return !tabUnion.isEmpty();
    }
    private int nearestTab(float x){
        ViewGroup t=tabs();if(t==null)return -1;
        int best=-1;float distance=Float.MAX_VALUE;
        for(int i=0;i<t.getChildCount();i++){
            View v=t.getChildAt(i);if(v.getVisibility()!=View.VISIBLE||v.getWidth()==0)continue;
            rect(v,tmp);float d=Math.abs(x-tmp.centerX());
            if(d<distance){distance=d;best=i;}
        }
        return best;
    }
    private View selectedTab(){
        ViewGroup t=tabs();if(t==null)return null;
        View v=selected.get();
        if(v!=null&&v.getParent()==t&&v.isShown()&&v.isSelected())return v;
        for(int i=0;i<t.getChildCount();i++){
            View child=t.getChildAt(i);
            if(child.isShown()&&(child.isSelected()||child.isActivated()))return child;
        }
        return null;
    }
    private void restore(){
        clearance.restore();
        removeShield();
        if(glass!=null){
            if(root!=null)root.getOverlay().remove(glass);
            glass.release();glass=null;
        }
        if(active){
            if(Math.abs(bar.getTranslationY()-appliedY)<1f)bar.setTranslationY(baseY);
            bar.setScaleX(baseScaleX);bar.setScaleY(baseScaleY);
            if(Math.abs(bar.getAlpha()-NATIVE_ALPHA)<0.0001f)bar.setAlpha(baseAlpha);
        }
        root=null;active=false;pressed=false;dragging=false;dragWindowX=Float.NaN;lastDragTab=-1;
    }
    private boolean position(){
        float current=bar.getTranslationY();
        if(!active){
            baseScaleX=bar.getScaleX();baseScaleY=bar.getScaleY();
            baseY=current;baseAlpha=bar.getAlpha();
            if(baseAlpha<0.05f||baseY>bar.getHeight()*0.35f)return false;
            active=true;
        }else{
            if(Math.abs(current-appliedY)>1f)baseY=current;
            if(Math.abs(bar.getAlpha()-NATIVE_ALPHA)>0.0001f)baseAlpha=bar.getAlpha();
            if(baseAlpha<0.05f||baseY>bar.getHeight()*0.35f)return false;
        }
        scale=KrakenSettings.size()/100f;
        bar.setScaleX(baseScaleX*scale*KrakenSettings.width()/100f);bar.setScaleY(baseScaleY*scale);
        if(!measureTabs())return false;
        root.getLocationInWindow(rootXY);
        int inset=0;
        WindowInsets wi=root.getRootWindowInsets();
        if(wi!=null)inset=wi.getInsets(WindowInsets.Type.navigationBars()).bottom;
        float opticalPadding=BAR_PADDING_DP*density*scale;
        float edge=rootXY[1]+root.getHeight()-inset;
        float desiredBottom=edge-KrakenSettings.gap()*density;
        // Native hit targets and displayed tabs move together. Never move the native bar down
        // beyond its own layout/animation baseline.
        float target=Math.min(baseY,current+desiredBottom-tabUnion.bottom-opticalPadding);
        bar.setTranslationY(target);appliedY=bar.getTranslationY();
        if(!measureTabs())return false;
        // Use the actual native tab bounds, not the scroll view's inner padding or scroll origin.
        // Add vertical breathing room beyond the icons/labels and let the lens overhang safely.
        bounds.set(tabUnion.left+2*density*scale,tabUnion.top-opticalPadding,
                   tabUnion.right-2*density*scale,tabUnion.bottom+opticalPadding);
        return bounds.width()>bounds.height()*2&&bounds.height()>8;
    }
    @Override public boolean onPreDraw(){
        if(failed)return true;
        try{
            if(!eligible()){restore();return true;}
            View next=bar.getRootView();
            if(next==null){restore();return true;}
            if(root!=null&&root!=next)restore();
            root=next;
            if(!position()){restore();return true;}
            if(glass==null){glass=new GlassOverlay(this);root.getOverlay().add(glass);}
            ensureShield();
            glass.update();
            clearance.apply(root,bar,bounds,density,glass.pill.isEmpty()?bounds.top:glass.oy+glass.pill.top);
            // Preserve native accessibility/input and layout; draw actual native children on the
            // optical layer. A non-zero alpha avoids marking the interactive views invisible.
            if(glass.prepared&&bar.getAlpha()!=NATIVE_ALPHA)bar.setAlpha(NATIVE_ALPHA);
            if(!logged&&glass.prepared){
                logged=true;Log.i("KrakenGlass","Overlay ready; native tabs="+tabs().getChildCount()+" bounds="+bounds+" root="+root.getWidth()+"x"+root.getHeight());
            }
        }catch(RuntimeException|LinkageError e){fail(e);}
        return true;
    }
    private void fail(Throwable e){
        if(failed)return;failed=true;
        Log.w("KrakenGlass","Overlay failed; restoring native navigation",e);
        bar.post(this::restore);
    }
    /** Sample only native layers beneath the PivotBar branch, in absolute window coordinates. */
    private void drawBehind(Canvas canvas,View branch,int ox,int oy,int width,int height){
        ViewParent p=branch.getParent();if(!(p instanceof ViewGroup))return;
        ViewGroup g=(ViewGroup)p;
        drawBehind(canvas,g,ox,oy,width,height);
        Drawable bg=g.getBackground();
        if(bg!=null){
            g.getLocationInWindow(xy);int saved=canvas.save();
            canvas.translate(xy[0]-ox,xy[1]-oy);bg.draw(canvas);canvas.restoreToCount(saved);
        }
        int index=g.indexOfChild(branch);
        for(int i=0;i<g.getChildCount();i++){
            View sibling=g.getChildAt(i);
            if(sibling==branch||sibling==shield||sibling.getVisibility()!=View.VISIBLE||sibling.getAlpha()<=0
                ||sibling.getZ()>branch.getZ()||(sibling.getZ()==branch.getZ()&&i>=index))continue;
            sibling.getLocationInWindow(xy);int x=xy[0]-ox,y=xy[1]-oy;
            if(x>=width||y>=height||x+sibling.getWidth()<=0||y+sibling.getHeight()<=0)continue;
            int saved=canvas.save();canvas.translate(x,y);
            if(sibling.getAlpha()<1f)canvas.saveLayerAlpha(0,0,sibling.getWidth(),sibling.getHeight(),Math.round(sibling.getAlpha()*255));
            sibling.draw(canvas);canvas.restoreToCount(saved);
        }
    }
    private static final class GlassOverlay extends Drawable {
        private final GlassController c;
        private final RenderNode scene=new RenderNode("KrakenScene"),lens=new RenderNode("KrakenLens"),icons=new RenderNode("KrakenIcons");
        private final RuntimeShader shader=new RuntimeShader(GlassShader.CODE),iconShader=new RuntimeShader(GlassShader.ICONS),glowShader=new RuntimeShader(GlassShader.GLOW);
        private RenderEffect glowEffect;private float lastHalo=-1;
        private final Spring left=new Spring(),right=new Spring(),lift=new Spring();
        private final RectF capsule=new RectF(),pill=new RectF(),tab=new RectF();
        private boolean prepared,lastSaving,foregroundDirty=true;
        private long lastForeground;
        private RenderEffect blurEffect;
        private float lastBlur=-1;
        private long lastConfig=Long.MIN_VALUE;
        private int ox,oy,w,h;
        private long lastFrame,lastCapture;
        GlassOverlay(GlassController c){this.c=c;}
        void release(){prepared=false;scene.discardDisplayList();lens.discardDisplayList();icons.discardDisplayList();}
        void update(){
            long now=SystemClock.uptimeMillis();
            boolean save=c.saving(),changed=save!=lastSaving;lastSaving=save;
            float dt=lastFrame==0?0.016f:Math.min(0.075f,(now-lastFrame)/1000f);lastFrame=now;
            // Pad in absolute pixels; all shader coordinates are already local to this padded
            // node. Set shader pad=0 and never give nodes negative positions.
            int pad=Math.round(Math.max(40*c.density,c.bounds.height()*0.55f));
            int x=(int)Math.floor(c.bounds.left)-pad,y=(int)Math.floor(c.bounds.top)-pad;
            int width=(int)Math.ceil(c.bounds.right)-x+pad,height=(int)Math.ceil(c.bounds.bottom)-y+pad;
            boolean moved=x!=ox||y!=oy||width!=w||height!=h;
            ox=x;oy=y;w=width;h=height;
            if(moved||!prepared){
                scene.setPosition(0,0,w,h);lens.setPosition(0,0,w,h);icons.setPosition(0,0,w,h);
                setBounds(ox-c.rootXY[0],oy-c.rootXY[1],ox-c.rootXY[0]+w,oy-c.rootXY[1]+h);
            }
            capsule.set(c.bounds);capsule.offset(-ox,-oy);
            float liftTarget=!save&&(c.dragging||c.pressed)?1:0;
            if(save)lift.snap(0);else lift.step(liftTarget,20,dt);
            float l=Math.max(0,Math.min(1,lift.value));
            boolean moving=lift.moving(liftTarget);
            View selected=c.selectedTab();
            if(selected!=null){
                c.rect(selected,tab);
                float slot=tab.width();
                float center=Float.isNaN(c.dragWindowX)?tab.centerX():c.dragWindowX;
                float innerPadding=4*c.density*c.scale;
                float pillHeight=Math.min(c.bounds.height()-2*innerPadding,tab.height()+8*c.density*c.scale);
                float pillWidth=Math.min(c.bounds.width()-2*innerPadding,Math.max(slot*1.27f,pillHeight*1.55f));
                center=Math.max(c.bounds.left+pillWidth/2,Math.min(c.bounds.right-pillWidth/2,center));
                float targetL=center-pillWidth/2,targetR=center+pillWidth/2;
                if(changed)left.velocity=right.velocity=0;
                left.step(targetL,c.dragging?32:26,dt);right.step(targetR,c.dragging?32:26,dt);
                float expandX=(right.value-left.value)*0.25f*l,expandY=pillHeight*0.38f*l;
                float cy=capsule.centerY();
                float minX=c.rootXY[0]+2*c.density-ox,maxX=c.rootXY[0]+c.root.getWidth()-2*c.density-ox;
                pill.set(Math.max(minX,left.value-expandX-ox),cy-pillHeight/2-expandY,
                         Math.min(maxX,right.value+expandX-ox),cy+pillHeight/2+expandY);
                moving|=left.moving(targetL)||right.moving(targetR);
            }else pill.setEmpty();
            boolean capture=!prepared||moved||changed||now-lastCapture>=(save?110:(moving||c.pressed?110:42));
            if(capture){
                Canvas sc=scene.beginRecording(w,h);
                try{sc.drawColor(c.dark()?0xff171719:0xffeeeeef);c.drawBehind(sc,c.bar,ox,oy,w,h);}
                finally{scene.endRecording();}
                Canvas lc=lens.beginRecording(w,h);
                try{lc.drawRenderNode(scene);}finally{lens.endRecording();}
                lastCapture=now;
            }
            long cfg=KrakenSettings.strength()+1000L*KrakenSettings.rounding()+1000000L*KrakenSettings.blurAmount()
                +(KrakenSettings.chromatic()?100000000L:0)+(KrakenSettings.blur()?200000000L:0)+(KrakenSettings.glow()?400000000L:0)+(save?800000000L:0);
            boolean configChanged=cfg!=lastConfig;lastConfig=cfg;
            if(!prepared||moved||moving||configChanged||capture||foregroundDirty){
            shader.setFloatUniform("bounds",capsule.left,capsule.top,capsule.right,capsule.bottom);
            shader.setFloatUniform("pill",pill.left,pill.top,pill.right,pill.bottom);
            shader.setFloatUniform("dark",c.dark()?1f:0f);shader.setFloatUniform("lift",l);
            shader.setFloatUniform("pad",0f);shader.setFloatUniform("frost",save?1f:0f);
            shader.setFloatUniform("chromatic",KrakenSettings.chromatic()&&!save?1f:0f);
            shader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
            shader.setFloatUniform("roundness",KrakenSettings.rounding()/100f);
            RenderEffect refr=RenderEffect.createRuntimeShaderEffect(shader,"scene");
            float blur=KrakenSettings.blur()?KrakenSettings.blurAmount()*c.density:0f;
            if(blur>0&&blur!=lastBlur)blurEffect=RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP);
            lastBlur=blur;
            lens.setRenderEffect(blur>0?RenderEffect.createChainEffect(refr,blurEffect):refr);
            }
            // Reuse the native foreground recording while the optical spring is moving.
            boolean redrawIcons=!prepared||moved||foregroundDirty||now-lastForeground>=(moving?66:42);
            if(redrawIcons){
                ViewGroup tabs=c.tabs();tabs.getLocationInWindow(c.xy);
                Canvas ic=icons.beginRecording(w,h);
                try{ic.translate(c.xy[0]-ox,c.xy[1]-oy);ic.scale(c.bar.getScaleX(),c.bar.getScaleY());tabs.draw(ic);}
                finally{icons.endRecording();}
                foregroundDirty=false;lastForeground=now;
            }
            if(!prepared||moved||moving||configChanged||redrawIcons){
                RenderEffect glow=null,warp=null;
                if(KrakenSettings.glow()){
                    float halo=Math.max(1f,c.density*1.15f);
                    if(glowEffect==null||halo!=lastHalo){
                        glowShader.setFloatUniform("halo",halo);
                        glowEffect=RenderEffect.createRuntimeShaderEffect(glowShader,"scene");lastHalo=halo;
                    }
                    glow=glowEffect;
                }
                if(!save&&l>0.002f&&!pill.isEmpty()){
                    iconShader.setFloatUniform("pill",pill.left,pill.top,pill.right,pill.bottom);
                    iconShader.setFloatUniform("lift",l);iconShader.setFloatUniform("pad",0f);
                    iconShader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1f:0f);
                    iconShader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
                    iconShader.setFloatUniform("roundness",KrakenSettings.rounding()/100f);
                    warp=RenderEffect.createRuntimeShaderEffect(iconShader,"scene");
                }
                // Inner effect adds stroke to the actual glyph image; outer effect then refracts
                // the entire composite, not a second unwarped copy of the foreground.
                icons.setRenderEffect(warp!=null&&glow!=null?RenderEffect.createChainEffect(warp,glow):warp!=null?warp:glow);
            }
            prepared=true;
            if(moving)c.bar.postInvalidateOnAnimation();
            if(moving||capture||redrawIcons||configChanged)invalidateSelf();
        }
        @Override public void draw(Canvas canvas){
            if(!prepared||!canvas.isHardwareAccelerated())return;
            int saved=canvas.save();
            try{
                canvas.translate(getBounds().left,getBounds().top);
                canvas.drawRenderNode(lens);canvas.drawRenderNode(icons);
            }catch(RuntimeException|LinkageError e){c.fail(e);}
            finally{canvas.restoreToCount(saved);}
        }
        @Override public void setAlpha(int a){}
        @Override public void setColorFilter(ColorFilter f){}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private static final class Spring {
        float value=Float.NaN,velocity;
        void snap(float t){value=t;velocity=0;}
        boolean moving(float t){return Math.abs(value-t)>0.01f||Math.abs(velocity)>0.05f;}
        void step(float t,float omega,float dt){
            if(Float.isNaN(value)){snap(t);return;}
            float delta=value-t,temp=velocity+omega*delta,decay=(float)Math.exp(-omega*dt);
            value=t+(delta+temp*dt)*decay;velocity=(velocity-omega*temp*dt)*decay;
            if(!moving(t))snap(t);
        }
    }
}
