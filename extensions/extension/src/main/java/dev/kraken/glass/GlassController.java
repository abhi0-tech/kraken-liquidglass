package dev.kraken.glass;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Matrix;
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
    private final Matrix viewMatrix=new Matrix();
    private final float[] matrixOrigin=new float[2];
    private ViewTreeObserver observer;
    private WeakReference<View> selected=new WeakReference<>(null);
    private GlassOverlay glass;
    private TouchShield shield;
    private final PlayerClearance clearance=new PlayerClearance();
    private final int[] rootScreenXY=new int[2];
    private boolean shieldOwned,shieldMoved,shieldMultiTouch;
    private float shieldDownX,shieldDownY;
    private int shieldDownTab=-1;
    private static final float BAR_PADDING_DP=6f;
    private View root;
    private boolean active,failed,pressed,logged;
    private float dragWindowX=Float.NaN,baseScaleX,baseScaleY,baseY,baseAlpha,appliedY,scale=1;
    private int lastDragTab=-1;
    private boolean dragging, shorts, modal;
    private long recoveryUntil;
    private float normalTabHeight;
    private boolean retryPosted;
    private long selectionPulse;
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
            if(c!=null){c.selected=new WeakReference<>(tab);if(!c.pressed&&SystemClock.uptimeMillis()-c.selectionPulse>500)c.dragWindowX=Float.NaN;if(c.glass!=null)c.glass.foregroundDirty=true;c.bar.postInvalidateOnAnimation();return;}
            ViewParent p=v.getParent();v=p instanceof View?(View)p:null;
        }
    }
    static boolean touch(View bar,MotionEvent event) {
        GlassController c=get(bar);
        if(c==null||!c.active||!KrakenSettings.enabled())return false;
        // The same hit-test and gesture state is used by the decor shield and the native
        // dispatch entry point. Do not synthesize a second PivotBar gesture with false raw coordinates.
        return c.shieldTouch(event);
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
        if(modal||!active||glass==null||!glass.prepared||!KrakenSettings.enabled()||!bar.isShown())return false;
        if(insideRounded(bounds,x,y))return true;
        // The animated selector can extend past the resting capsule. It is glass too.
        return insideRounded(glass.pill,x-glass.ox,y-glass.oy);
    }
    private void chooseTab(int index){
        ViewGroup group=tabs();
        if(group==null||index<0||index>=group.getChildCount())return;
        View target=group.getChildAt(index);
        if(!target.isEnabled()||!target.isShown())return;
        rect(target,tmp);dragWindowX=tmp.centerX();selectionPulse=SystemClock.uptimeMillis();
        long token=selectionPulse;bar.postDelayed(()->{if(!pressed&&selectionPulse==token){dragWindowX=Float.NaN;bar.postInvalidateOnAnimation();}},440);
        // Latte.u(View,int,boolean) installs a real navigation OnClickListener on
        // each direct tab. Invoke it directly, bypassing PivotBar's raw-coordinate gesture detector.
        bar.post(()->{
            if(!target.isShown()||!target.isEnabled()||target.getParent()!=group)return;
            boolean clicked;
            try{clicked=target.callOnClick();}catch(RuntimeException e){Log.w("KrakenGlass","Tab listener failed",e);return;}
            if(!clicked)clicked=clickDescendant(target);
            if(!clicked){
                // Fall back to the native tab's accessibility action only if no listener exists.
                clicked=target.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK,null);
            }
            Log.i("KrakenGlass","Tab "+index+" native listener invoked="+clicked+" id="+target.getId());
            if(clicked){if(glass!=null)glass.foregroundDirty=true;bar.postInvalidateOnAnimation();}
        });
    }
    private static boolean clickDescendant(View view){
        if(!(view instanceof ViewGroup))return false;
        ViewGroup g=(ViewGroup)view;
        for(int i=0;i<g.getChildCount();i++){
            View child=g.getChildAt(i);
            if(child.isShown()&&child.isEnabled()&&(child.callOnClick()||clickDescendant(child)))return true;
        }
        return false;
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
            // A press starts the lens over the touched tab immediately; only UP navigates.
            if(shieldDownTab>=0){View t=tabs().getChildAt(shieldDownTab);rect(t,tmp);dragWindowX=tmp.centerX();}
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
                    if(!dragging&&KrakenSettings.slide()&&dx>slop&&dx>dy)dragging=true;
                    if(dragging){
                        dragWindowX=x;int index=nearestTab(x);
                        if(index>=0&&index!=lastDragTab){lastDragTab=index;if(!saving())bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                if(!shieldMultiTouch){
                    if(dragging&&y>=bounds.top-48*density&&y<=bounds.bottom+48*density){
                        chooseTab(nearestTab(x));
                    }else if(!shieldMoved&&hitGlass(x,y)){chooseTab(shieldDownTab);}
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
            setFocusable(false);setClickable(true);setWillNotDraw(true);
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
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=bar.getViewTreeObserver();observer.addOnPreDrawListener(this);
        bar.postInvalidateOnAnimation();
    }
    @Override public void onViewDetachedFromWindow(View v){
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=null;restore();
    }
    private boolean saving(){return power!=null&&power.isPowerSaveMode();}
    private boolean dark(){return shorts||(bar.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;}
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
        matrixInWindow(v,viewMatrix);
        out.set(0,0,v.getWidth(),v.getHeight());
        viewMatrix.mapRect(out);
    }
    private void matrixInWindow(View v,Matrix matrix){
        matrix.reset();v.transformMatrixToGlobal(matrix);
        // Android's global matrix uses root-view coordinates; compare its origin to the
        // platform window location to retain translation while preserving full ancestor scaling.
        matrixOrigin[0]=matrixOrigin[1]=0;matrix.mapPoints(matrixOrigin);
        v.getLocationInWindow(xy);
        matrix.postTranslate(xy[0]-matrixOrigin[0],xy[1]-matrixOrigin[1]);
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
            View v=t.getChildAt(i);if(v.getVisibility()!=View.VISIBLE||v.getWidth()==0||!v.isEnabled())continue;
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
        if(shorts){shorts=false;GlassBridge.setShortsActive(false);}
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
        // Some YouTube configurations report a shorter native pivot row on Shorts.
        // Preserve the measured feed height (in physical pixels), without changing
        // the width or the meaning of the user's size slider.
        if(!shorts)normalTabHeight=tabUnion.height()/scale;
        else if(normalTabHeight>0){
            float ratio=normalTabHeight*scale/Math.max(1f,tabUnion.height());
            if(ratio>0.70f&&ratio<1.45f&&Math.abs(ratio-1f)>0.02f){
                bar.setScaleY(baseScaleY*scale*ratio);
                if(!measureTabs())return false;
            }
        }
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
        bounds.set(tabUnion.left,tabUnion.top-opticalPadding,
                   tabUnion.right,tabUnion.bottom+opticalPadding);
        return bounds.width()>bounds.height()*2&&bounds.height()>8;
    }
    @Override public boolean onPreDraw(){
        if(failed)return true;
        try{
            if(!KrakenSettings.enabled()){modal=false;restore();return true;}
            boolean previousModal=modal;
            modal=PanelGlass.inspect(bar.getRootView());
            if(modal){
                // Give the native sheet ownership of visibility during its transition.
                if(!previousModal){
                    if(active&&Math.abs(bar.getAlpha()-NATIVE_ALPHA)<0.0001f)bar.setAlpha(baseAlpha);
                    pressed=false;dragging=false;dragWindowX=Float.NaN;shieldOwned=false;
                    if(shield!=null)shield.setVisibility(View.INVISIBLE);
                    if(glass!=null)glass.invalidateSelf();
                }
                recoveryUntil=SystemClock.uptimeMillis()+1800;
                retryVisibility();
                return true;
            }
            if(previousModal){
                if(active&&Math.abs(bar.getAlpha()-NATIVE_ALPHA)<0.0001f)bar.setAlpha(baseAlpha);
                restore();recoveryUntil=SystemClock.uptimeMillis()+1800;
            }
            if(!eligible()){restore();retryVisibility();return true;}
            View next=bar.getRootView();
            if(next==null){restore();return true;}
            if(root!=null&&root!=next)restore();
            root=next;
            shorts=PlayerClearance.isShorts(root,bar);GlassBridge.setShortsActive(shorts);
            if(!position()){restore();retryVisibility();return true;}
            if(glass==null){glass=new GlassOverlay(this);root.getOverlay().add(glass);}
            ensureShield();
            if(shield!=null)shield.setVisibility(modal?View.INVISIBLE:View.VISIBLE);
            if(modal){glass.invalidateSelf();return true;}
            if(!root.hasWindowFocus()&&glass.prepared)return true;
            recoveryUntil=0;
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
    private void retryVisibility(){
        if(retryPosted||!bar.isAttachedToWindow()||(!modal&&SystemClock.uptimeMillis()>recoveryUntil))return;
        retryPosted=true;
        bar.postDelayed(()->{retryPosted=false;if(bar.isAttachedToWindow())bar.getRootView().postInvalidateOnAnimation();},100);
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
            // Re-recording a SurfaceView/TextureView branch can change the native video
            // position and crop overlays (including the Shorts title). Leave it to Android.
            drawSafeBackdrop(canvas,sibling);canvas.restoreToCount(saved);
        }
    }
    private static boolean containsVideo(View view){
        if(view instanceof android.view.SurfaceView||view instanceof android.view.TextureView)return true;
        if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)if(containsVideo(g.getChildAt(i)))return true;}
        return false;
    }
    private static void drawSafeBackdrop(Canvas canvas,View v){
        if(v instanceof android.view.SurfaceView||v instanceof android.view.TextureView)return;
        if(!containsVideo(v)){v.draw(canvas);return;}
        Drawable bg=v.getBackground();if(bg!=null)bg.draw(canvas);
        if(v instanceof ViewGroup){ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View child=g.getChildAt(i);if(child.getVisibility()!=View.VISIBLE||child.getAlpha()<=0)continue;
                int save=canvas.save();canvas.translate(child.getLeft()-g.getScrollX(),child.getTop()-g.getScrollY());
                canvas.concat(child.getMatrix());drawSafeBackdrop(canvas,child);canvas.restoreToCount(save);
            }
        }
    }
    private static final class GlassOverlay extends Drawable {
        private final GlassController c;
        private final RenderNode scene=new RenderNode("KrakenScene"),lens=new RenderNode("KrakenLens"),icons=new RenderNode("KrakenIcons");
        private final RuntimeShader shader=new RuntimeShader(GlassShader.CODE),iconShader=new RuntimeShader(GlassShader.ICONS),glowShader=new RuntimeShader(GlassShader.GLOW);
        private RenderEffect glowEffect;private float lastHalo=-1,lastGlowStrength=-1;
        private final Spring left=new Spring(),right=new Spring(),lift=new Spring(),stretch=new Spring();
        private float lastCenter=Float.NaN;
        private final RectF capsule=new RectF(),pill=new RectF(),tab=new RectF();
        private boolean prepared,lastSaving,foregroundDirty=true,wasMoving;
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
            float dt=lastFrame==0?0.016f:Math.max(0.001f,Math.min(0.05f,(now-lastFrame)/1000f));lastFrame=now;
            // Pad in absolute pixels; all shader coordinates are already local to this padded
            // node. Set shader pad=0 and never give nodes negative positions.
            int pad=Math.round(Math.max(48*c.density,c.bounds.height()*0.65f));
            int x=(int)Math.floor(c.bounds.left)-pad,y=(int)Math.floor(c.bounds.top)-pad;
            int width=(int)Math.ceil(c.bounds.right)-x+pad,height=(int)Math.ceil(c.bounds.bottom)-y+pad;
            boolean moved=x!=ox||y!=oy||width!=w||height!=h;
            ox=x;oy=y;w=width;h=height;
            if(moved||!prepared){
                scene.setPosition(0,0,w,h);lens.setPosition(0,0,w,h);icons.setPosition(0,0,w,h);
                setBounds(ox-c.rootXY[0],oy-c.rootXY[1],ox-c.rootXY[0]+w,oy-c.rootXY[1]+h);
            }
            capsule.set(c.bounds);capsule.offset(-ox,-oy);
            float age=(now-c.selectionPulse)/440f;
            float pulse=!save&&age>=0&&age<1?(float)(Math.sin(Math.PI*age)*Math.exp(-age)):0;
            float liftTarget=!save&&(c.dragging||c.pressed)?1:Math.min(1,pulse*2.25f);
            if(save)lift.snap(0);else lift.step(liftTarget,25,dt,0.65f);
            float l=Math.max(0,Math.min(1,lift.value));
            boolean moving=lift.moving(liftTarget)||(!save&&c.selectionPulse>0&&age>=0&&age<1);
            View selected=c.selectedTab();
            if(selected!=null){
                c.rect(selected,tab);
                float slot=tab.width();
                float center=Float.isNaN(c.dragWindowX)?tab.centerX():c.dragWindowX;
                float innerPadding=2*c.density*c.scale;
                float pillHeight=Math.min(c.bounds.height()-2*innerPadding,tab.height()+6*c.density*c.scale);
                float minX=c.bounds.left+innerPadding,maxX=c.bounds.right-innerPadding;
                // At the ends, fit a rounder lens around the actual icon center.
                // Middle tabs have longer labels and retain the wide capsule.
                boolean edgeTab=tab.left<=c.tabUnion.left+1f||tab.right>=c.tabUnion.right-1f;
                float sideRoom=Math.max(1f,Math.min(tab.centerX()-minX,maxX-tab.centerX()));
                float pillWidth=edgeTab?Math.min(2*sideRoom,Math.max(pillHeight,slot*0.88f))
                    :Math.min(c.bounds.width()-2*innerPadding,Math.max(slot*1.16f,pillHeight*1.58f));
                center=Math.max(minX,Math.min(maxX,center));
                float halfRest=pillWidth/2;
                if(changed){left.velocity=right.velocity=0;stretch.snap(0);}
                // Independent center and width springs: no crossing edge springs or clamp feedback.
                left.step(center,c.pressed?30:21,dt,save?1:0.72f);
                float speed=Math.min(1,Math.abs(left.velocity)/(950*c.density));
                float targetStretch=save?0:Math.min(0.30f,speed*0.25f+pulse*0.15f);
                stretch.step(targetStretch,22,dt,0.85f);
                float targetHalf=halfRest*(1+0.33f*l+Math.max(0,stretch.value));
                right.step(targetHalf,22,dt,save?1:0.85f);
                // At rest the lens is fully inside the bar. Only the active optical lift
                // can overhang vertically, and never outside the screen horizontally.
                float middle=left.value,half=Math.max(1f,right.value);
                float activeMin=c.bounds.left+innerPadding-7*c.density*l;
                float activeMax=c.bounds.right-innerPadding+7*c.density*l;
                activeMin=Math.max(activeMin,c.rootXY[0]+2*c.density);
                activeMax=Math.min(activeMax,c.rootXY[0]+c.root.getWidth()-2*c.density);
                middle=Math.max(activeMin+1f,Math.min(activeMax-1f,middle));
                half=Math.min(half,Math.min(middle-activeMin,activeMax-middle));
                float cy=capsule.centerY()-5.5f*c.density*l;
                float renderedHeight=pillHeight*(1+0.40f*l);
                pill.set(middle-half-ox,cy-renderedHeight/2,middle+half-ox,cy+renderedHeight/2);
                moving|=stretch.moving(targetStretch)||left.moving(center)||right.moving(targetHalf);
            }else pill.setEmpty();
            boolean settled=wasMoving&&!moving;wasMoving=moving;
            boolean capture=!prepared||moved||changed||now-lastCapture>=(save?110:(moving||c.pressed?110:42));
            if(capture){
                Canvas sc=scene.beginRecording(w,h);
                try{sc.drawColor(c.shorts?0xff000000:c.dark()?0xff171719:0xffeeeeef);c.drawBehind(sc,c.bar,ox,oy,w,h);}
                finally{scene.endRecording();}
                Canvas lc=lens.beginRecording(w,h);
                try{lc.drawRenderNode(scene);}finally{lens.endRecording();}
                lastCapture=now;
            }
            long cfg=KrakenSettings.strength()+1000L*KrakenSettings.rounding()+1000000L*KrakenSettings.blurAmount()
                +(KrakenSettings.chromatic()?100000000L:0)+(KrakenSettings.blur()?200000000L:0)+(KrakenSettings.glow()?400000000L:0)+(save?800000000L:0)+(c.shorts?1600000000L:0);
            boolean configChanged=cfg!=lastConfig;lastConfig=cfg;
            if(!prepared||moved||moving||settled||configChanged||capture||foregroundDirty){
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
            boolean redrawIcons=!prepared||moved||foregroundDirty||now-lastForeground>=180;
            if(redrawIcons){
                ViewGroup tabs=c.tabs();
                Canvas ic=icons.beginRecording(w,h);
                try{
                    for(int i=0;i<tabs.getChildCount();i++){
                        View child=tabs.getChildAt(i);
                        if(child.getVisibility()!=View.VISIBLE||child.getWidth()==0)continue;
                        c.matrixInWindow(child,c.viewMatrix);
                        int count=ic.save();ic.translate(-ox,-oy);ic.concat(c.viewMatrix);
                        child.draw(ic);ic.restoreToCount(count);
                    }
                }
                finally{icons.endRecording();}
                foregroundDirty=false;lastForeground=now;
            }
            if(!prepared||moved||moving||settled||configChanged||redrawIcons){
                RenderEffect glow=null,warp=null;
                if(KrakenSettings.glow()){
                    float halo=Math.max(0.65f,c.density*(c.dark()?1.1f:0.45f));
                    float glowStrength=c.dark()?0.72f:0.19f;
                    if(glowEffect==null||halo!=lastHalo||glowStrength!=lastGlowStrength){
                        glowShader.setFloatUniform("halo",halo);
                        glowShader.setFloatUniform("strength",glowStrength);
                        glowEffect=RenderEffect.createRuntimeShaderEffect(glowShader,"scene");lastHalo=halo;lastGlowStrength=glowStrength;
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
            if(moving||settled||capture||redrawIcons||configChanged)invalidateSelf();
        }
        @Override public void draw(Canvas canvas){
            if(c.modal||!prepared||!canvas.isHardwareAccelerated())return;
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
        void step(float t,float omega,float dt,float damping){
            if(Float.isNaN(value)){snap(t);return;}
            float delta=value-t;
            if(damping>=0.999f){
                float temp=velocity+omega*delta,decay=(float)Math.exp(-omega*dt);
                value=t+(delta+temp*dt)*decay;velocity=(velocity-omega*temp*dt)*decay;
            }else{
                double decay=omega*damping, wd=omega*Math.sqrt(1-damping*damping);
                double a=delta,b=(velocity+decay*delta)/wd, sn=Math.sin(wd*dt),cs=Math.cos(wd*dt), exp=Math.exp(-decay*dt);
                value=t+(float)(exp*(a*cs+b*sn));
                velocity=(float)(exp*((-a*wd*sn+b*wd*cs)-decay*(a*cs+b*sn)));
            }
            if(!moving(t))snap(t);
        }
    }
}
