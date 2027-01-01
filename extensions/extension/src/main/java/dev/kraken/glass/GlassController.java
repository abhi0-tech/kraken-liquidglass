package dev.kraken.glass;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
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
    private float shieldDownX,shieldDownY,dragAnchor;
    private long quietUntil;
    // Set when the page under the bar changes (tab dispatch, entering or
    // leaving Shorts). The backdrop scene must be re-recorded on the very
    // next frame, not after the selector settles: deferring it left the
    // capsule sampling the Shorts black scene over the light feed for
    // ~0.8 s (until the 900 ms delayed invalidate finally ran an update).
    private boolean captureBackdropNow;
    private boolean shortsStateInit,lastShortsState;
    private boolean splashHeld,capsuleShownOnce,gateRetryPosted;
    private long firstEligibleAt,tabCountStableSince;
    private int lastTabCount=-1;
    // Total room the capsule needs below content, from the root bottom
    // to the capsule top plus margin. Published through the native
    // bottom-UI height hook so every miniplayer type (stock and
    // Morphe's) sits above the capsule instead of under it.
    private static volatile int bottomRoomPx;
    static int bottomRoom(){return bottomRoomPx;}
    private int shieldDownTab=-1;
    private static final float BAR_PADDING_DP=6f;
    private View root;
    private boolean active,failed,pressed,logged,suspended,nativeSuppressed;
    private float originalTransitionAlpha=1f,visualOffsetY;
    private long suspendedAt;
    private void suppressNative(){
        if(!nativeSuppressed){originalTransitionAlpha=bar.getTransitionAlpha();nativeSuppressed=true;}
        if(bar.getTransitionAlpha()!=NATIVE_ALPHA)bar.setTransitionAlpha(NATIVE_ALPHA);
    }
    private void revealNative(){
        if(!nativeSuppressed)return;
        nativeSuppressed=false;
        if(bar.getTransitionAlpha()==NATIVE_ALPHA)bar.setTransitionAlpha(originalTransitionAlpha);
    }
    private void suspend(){
        // YouTube owns the native alpha and translation. Keep the renderer and
        // mini-player clearance while its native pivot is temporarily hidden.
        if(!suspended){
            suspended=true;suspendedAt=SystemClock.uptimeMillis();
            pressed=false;dragging=false;dragWindowX=Float.NaN;shieldOwned=false;
            navigationId++;
            if(glass!=null)glass.invalidateSelf();
        }
        if(shield!=null)shield.setVisibility(View.INVISIBLE);
        if(active||bar.getWidth()>bar.getHeight()*2&&bar.getHeight()>0&&bar.isHardwareAccelerated())suppressNative();
    }
    private float dragWindowX=Float.NaN,baseScaleX,baseScaleY,baseY,baseAlpha,scale=1;
    private int lastDragTab=-1;
    private WeakReference<View> ticked=new WeakReference<>(null);
    private boolean dragging, shorts, modal;
    private long recoveryUntil;
    private boolean recoverShorts;
    private float recoverAlpha=1f,recoverY,containerY,containerAlpha;
    private long lastShortsBar;
    private WeakReference<View> savedRoot=new WeakReference<>(null);
    private WeakReference<View> recoverContainer=new WeakReference<>(null);
    private float normalTabHeight;
    private boolean retryPosted;
    private long selectionPulse,downFrame,dispatchAt;
    // A pivot can be remeasured/recreated during native navigation. Preserve the
    // last presented optical position for the replacement in the same decor.
    private static final WeakHashMap<View,MotionState> MOTION=new WeakHashMap<>();
    private static final class MotionState {
        final float center,half,lift;
        final long time,pulse,pulseElapsed;
        MotionState(float center,float half,float lift,long time,long pulse,long pulseElapsed){
            this.center=center;this.half=half;this.lift=lift;this.time=time;this.pulse=pulse;this.pulseElapsed=pulseElapsed;
        }
    }
    private boolean switching(long now){
        return pressed||(selectionPulse>0&&now-selectionPulse<550);
    }
    private void saveMotion(){
        if(root!=null&&glass!=null&&glass.prepared&&!modal&&!shorts&&!parked
                &&selectionPulse>0&&SystemClock.uptimeMillis()-selectionPulse<650
                &&!bounds.isEmpty()&&!Float.isNaN(glass.left.value)){
            MOTION.put(root,new MotionState((glass.left.value-bounds.left)/bounds.width(),
                glass.right.value/bounds.width(),glass.lift.value,SystemClock.uptimeMillis(),selectionPulse,glass.pulseElapsed));
        }
    }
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
    static void resumeRoot(View decor){
        for(WeakReference<GlassController> ref:INSTANCES.values()){
            GlassController c=ref.get();
            if(c!=null&&c.bar.isAttachedToWindow()&&c.bar.getRootView()==decor){
                c.failed=false;c.retries=0;
                c.onViewAttachedToWindow(c.bar);
                c.refreshLayer=true;
                decor.postInvalidateOnAnimation();
                decor.postDelayed(()->{if(c.bar.getRootView()==decor){
                    c.refreshLayer=true;decor.postInvalidateOnAnimation();
                }},350);
            }
        }
    }
    private boolean refreshLayer,hadFocus;
    private WeakReference<View> pendingTab=new WeakReference<>(null);
    private long nextSheetCheck,nextClearance;
    private int hostWidth,hostHeight;
    // Only anchored popups on the Subscriptions feed need the locked-polarity
    // path. Ask the real pivot selection instead of guessing from feed views.
    static boolean subscriptionsActive(View decor){
        for(WeakReference<GlassController> ref:INSTANCES.values()){
            GlassController c=ref.get();
            if(c==null||!c.bar.isAttachedToWindow()||c.bar.getRootView()!=decor)continue;
            ViewGroup group=c.tabs();View tab=c.selectedTab();
            if(group!=null&&tab!=null&&"subscriptions".equals(c.tabRole(tab,group.indexOfChild(tab),group.getChildCount())))return true;
        }
        return false;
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
            if(c!=null){c.selected=new WeakReference<>(tab);if(!c.pressed&&(c.pendingTab.get()==tab||SystemClock.uptimeMillis()-c.selectionPulse>900))c.dragWindowX=Float.NaN;if(c.glass!=null)c.glass.foregroundDirty=true;c.bar.postInvalidateOnAnimation();return;}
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
        if(modal||suspended||splashHeld||!active||glass==null||!glass.prepared||!KrakenSettings.enabled()||!bar.isShown())return false;
        y-=glass.entryOffset;
        if(insideRounded(bounds,x,y))return true;
        // On Shorts the seekbar runs along the very bottom, under the
        // capsule. Touches starting in the navbar strip (capsule width,
        // from its top edge to the screen bottom) belong to the navbar,
        // never to the seekbar scrubber underneath.
        if(shorts&&x>=bounds.left&&x<=bounds.right&&y>=bounds.top-4*density)return true;
        // The animated selector can extend past the resting capsule. It is glass too.
        return insideRounded(glass.pill,x-glass.ox,y-glass.oy);
    }
    private long navigationId;
    private void tickTab(){
        if(!saving())bar.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
    }
    private void chooseTab(int index,boolean tap){
        ViewGroup group=tabs();
        if(group==null||index<0||index>=group.getChildCount())return;
        View target=group.getChildAt(index);
        if(!target.isEnabled()||!target.isShown())return;
        if(modal||!active||!bar.isAttachedToWindow())return;
        if(tap)tickTab();
        View from=selectedTab();View last=null;
        for(int i=group.getChildCount()-1;i>=0;i--)if(group.getChildAt(i).isShown()){last=group.getChildAt(i);break;}
        // A drag that does not cross the new latch threshold returns to the
        // current tab; do not trigger YouTube's native reselect/refresh action.
        if(!tap&&from==target){
            pendingTab.clear();dragWindowX=Float.NaN;selectionPulse=SystemClock.uptimeMillis();
            bar.postInvalidateOnAnimation();return;
        }
        rect(target,tmp);dragWindowX=tmp.centerX();selectionPulse=SystemClock.uptimeMillis();
        final float destination=dragWindowX;
        boolean profileHandoff=from!=target&&(from==last||target==last);
        quietUntil=selectionPulse+260;
        dispatchAt=0;
        PanelGlass.prioritizeNavigation(root);
        long token=++navigationId;
        pendingTab=new WeakReference<>(target);
        // On the Profile handoff, let the short selector movement reach the
        // target before the expensive native listener runs on this UI thread.
        // Fast drags already at the destination and other tabs dispatch normally.
        bar.postInvalidateOnAnimation();
        final Runnable click=()->dispatchTab(target,group,token);
        if(profileHandoff&&glass!=null&&Math.abs(glass.left.value-destination)>2*density){
            final long deadline=SystemClock.uptimeMillis()+190;
            Runnable gate=new Runnable(){
                public void run(){
                    if(navigationId!=token||!active||modal||!bar.isAttachedToWindow())return;
                    if(glass==null||Math.abs(glass.left.value-destination)<=2*density||SystemClock.uptimeMillis()>=deadline){
                        bar.post(click);return;
                    }
                    bar.postOnAnimation(this);
                }
            };
            bar.postOnAnimation(gate);
        }else if(glass!=null&&glass.lastFrame>downFrame)bar.post(click);
        else bar.postOnAnimation(()->bar.post(click));
        bar.postDelayed(()->{
            if(!pressed&&navigationId==token){dragWindowX=Float.NaN;bar.postInvalidateOnAnimation();}
        },900);
    }
    private void dispatchTab(View target,ViewGroup group,long token){
        if(navigationId!=token||modal||!active||!bar.isAttachedToWindow())return;
        if(!target.isShown()||!target.isEnabled()||target.getParent()!=group)return;
        boolean clicked;
        long started=SystemClock.uptimeMillis();
        dispatchAt=started;quietUntil=started+260;
        PanelGlass.prioritizeNavigation(root);
        // Refresh once native layout finishes even if the selector settled meanwhile.
        bar.postDelayed(()->{if(navigationId==token&&bar.isAttachedToWindow())bar.postInvalidateOnAnimation();},280);
        try{clicked=target.callOnClick();}catch(RuntimeException e){Log.w("KrakenGlass","Tab listener failed",e);return;}
        if(!clicked)clicked=clickDescendant(target);
        if(!clicked){
            // Fall back to the native tab's accessibility action only if no listener exists.
            clicked=target.performAccessibilityAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK,null);
        }
        if(navigationId!=token)return;
        if(!clicked||target.isSelected()||target.isActivated())dragWindowX=Float.NaN;
        long spent=SystemClock.uptimeMillis()-started;
        if(spent>=32)Log.i("KrakenGlass","Native tab dispatch "+spent+" ms index="+group.indexOfChild(target));
        if(clicked){
            if(glass!=null)glass.foregroundDirty=true;
            captureBackdropNow=true;
            bar.postInvalidateOnAnimation();
            // Keep frames coming until the new page, its theme and the
            // backdrop have all landed. Without this, updates stop when
            // the pill settles (~410 ms) and nothing re-runs until the
            // 900 ms delayed invalidate, which is the black-capsule lag.
            final long deadline=SystemClock.uptimeMillis()+650;
            Runnable frames=new Runnable(){
                public void run(){
                    if(navigationId!=token||!bar.isAttachedToWindow())return;
                    bar.postInvalidateOnAnimation();
                    if(SystemClock.uptimeMillis()<deadline)bar.postOnAnimation(this);
                }
            };
            bar.postOnAnimation(frames);
        }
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
        if(modal||root==null)return false;
        root.getLocationOnScreen(rootScreenXY);
        root.getLocationInWindow(rootXY);
        float x=event.getRawX()-(rootScreenXY[0]-rootXY[0]),y=event.getRawY()-(rootScreenXY[1]-rootXY[1]);
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            shieldOwned=hitGlass(x,y);
            if(!shieldOwned)return false; // The feed owns gestures that start outside the glass.
            PanelGlass.prioritizeNavigation(root);
            navigationId++;quietUntil=SystemClock.uptimeMillis()+160;pressed=true;dragging=false;dragWindowX=Float.NaN;downFrame=glass==null?0:glass.lastFrame;
            shieldMoved=false;shieldMultiTouch=false;shieldDownX=x;shieldDownY=y;
            shieldDownTab=nearestTab(x);lastDragTab=shieldDownTab;ticked.clear();
            // A press starts the lens over the touched tab immediately; only UP navigates.
            if(shieldDownTab>=0){View t=tabs().getChildAt(shieldDownTab);rect(t,tmp);dragAnchor=tmp.centerX();dragWindowX=dragAnchor;}
            bar.postInvalidateOnAnimation();return true;
        }
        if(!shieldOwned)return false;
        switch(action){
            case MotionEvent.ACTION_POINTER_DOWN:
                shieldMultiTouch=true;pressed=false;dragging=false;dragWindowX=Float.NaN;break;
            case MotionEvent.ACTION_MOVE:
                // Keep backdrop capture / sheet scans paused for the whole
                // drag, not just the first 550 ms after the initial press.
                PanelGlass.prioritizeNavigation(root);
                quietUntil=Math.max(quietUntil,SystemClock.uptimeMillis()+260);
                if(!shieldMultiTouch){
                    float dx=Math.abs(x-shieldDownX),dy=Math.abs(y-shieldDownY);
                    int slop=android.view.ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
                    if(dx>slop||dy>slop)shieldMoved=true;
                    if(!dragging&&KrakenSettings.slide()&&dx>Math.max(1f,density*1.5f)&&dx>dy){
                        dragging=true;shieldMoved=true;
                    }
                    if(dragging){
                        dragWindowX=dragAnchor+x-shieldDownX;int index=dragTarget(dragWindowX,lastDragTab);
                        if(index>=0&&index!=lastDragTab){lastDragTab=index;ticked=new WeakReference<>(tabs().getChildAt(index));tickTab();}
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                if(!shieldMultiTouch){
                    if(dragging&&lastDragTab>=0){
                        View latched=ticked.get();
                        ViewGroup group=tabs();
                        chooseTab(latched!=null&&group!=null&&latched.getParent()==group
                            ?group.indexOfChild(latched):lastDragTab,false);
                    }else if(!shieldMoved&&hitGlass(x,y)){chooseTab(shieldDownTab,true);}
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
        observer=null;unpark();modal=false;failed=false;retries=0;restore();
    }
    private boolean saving(){return power!=null&&power.isPowerSaveMode();}
    private boolean navigationDark;
    private boolean dark(){return shorts||navigationDark;}
    private ViewGroup tabs(){
        if(!(bar instanceof ViewGroup))return null;
        ViewGroup g=(ViewGroup)bar;
        for(int i=0;i<g.getChildCount();i++){
            View child=g.getChildAt(i);
            if(child instanceof android.widget.LinearLayout&&child.getVisibility()==View.VISIBLE
                &&((ViewGroup)child).getChildCount()>=2)return (ViewGroup)child;
        }
        return null;
    }
    private boolean eligible(){
        if(!KrakenSettings.enabled()||!bar.isShown()||!bar.isHardwareAccelerated()
            ||bar.getWidth()<bar.getHeight()*2||bar.getWidth()==0||bar.getHeight()==0||tabs()==null)return false;
        Drawable bg=bar.getBackground();
        if(bg!=null&&bg.getClass().getName().contains("GlassCapsuleDrawable"))return false;
        return bar.getGlobalVisibleRect(visible)&&visible.width()>0&&visible.height()>0;
    }
    private int visibleCount;
    private float pillWidth(){
        return NavbarVisuals.pillWidth(bounds,density,scale,visibleCount);
    }
    // The visual slots, hit testing and the selected lens share the same centers.
    private void rect(View v,RectF out){
        nativeRect(v,out);
        if(visibleCount<2||bounds.isEmpty())return;
        ViewGroup group=tabs();if(group==null)return;
        int index=0;
        for(int i=0;i<group.getChildCount();i++){
            View candidate=group.getChildAt(i);
            if(candidate==v)break;
            if(candidate.getVisibility()==View.VISIBLE&&candidate.getWidth()>0&&candidate.getHeight()>0)index++;
        }
        index=Math.min(visibleCount-1,index);
        float x=NavbarVisuals.slotCenter(bounds,density,scale,visibleCount,index);
        out.offset(x-out.centerX(),bounds.centerY()-out.centerY());
    }
    private View findArtwork(View v,boolean label,int depth){
        if(depth>8||v.getVisibility()!=View.VISIBLE||v.getWidth()==0)return null;
        if(label&&v instanceof android.widget.TextView&&v.getWidth()>density*18
            &&((android.widget.TextView)v).getText().length()>1)return v;
        if(!label&&v instanceof android.widget.ImageView&&v.getWidth()>=16*density&&v.getHeight()>=16*density)return v;
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View found=findArtwork(g.getChildAt(i),label,depth+1);
                if(found!=null)return found;
            }
        }
        return null;
    }
    private String tabRole(View child,int index,int count){
        View label=findArtwork(child,true,0);
        CharSequence text=label instanceof android.widget.TextView?((android.widget.TextView)label).getText():child.getContentDescription();
        String name=text==null?"":text.toString().trim().toLowerCase(java.util.Locale.ROOT);
        if(name.startsWith("home"))return "home";
        if(name.startsWith("shorts"))return "shorts";
        if(name.startsWith("subscriptions"))return "subscriptions";
        if(name.startsWith("notifications"))return "notifications";
        if(name.equals("you")||name.startsWith("account")||name.startsWith("profile"))return "profile";
        if(count==5&&index>=0&&index<5)return new String[]{"home","shorts","subscriptions","notifications","profile"}[index];
        return null;
    }
    private String artKey(View child,int index,int count){
        String role=tabRole(child,index,count);
        return (dark()?"dark:":"light:")+count+":"+index+":"+(role==null?child.getClass().getName():role);
    }
    private View visualHover(ViewGroup group){
        if(group==null)return null;
        if(pressed&&lastDragTab>=0&&lastDragTab<group.getChildCount())return group.getChildAt(lastDragTab);
        View next=pendingTab.get();
        return !Float.isNaN(dragWindowX)&&next!=null&&next.getParent()==group?next:null;
    }
    private final android.graphics.Paint variantPaint=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG|android.graphics.Paint.FILTER_BITMAP_FLAG);
    private final RectF artwork=new RectF(),labelBox=new RectF(),childBox=new RectF();
    private final NavbarVisuals.Artwork tabArtwork=new NavbarVisuals.Artwork();
    private void measureArtwork(View child,NavbarVisuals.Artwork out){
        nativeRect(child,childBox);artwork.set(childBox);
        View icon=findArtwork(child,false,0),label=findArtwork(child,true,0);
        float cut=artwork.top+artwork.height()*.68f;
        if(label!=null){
            nativeRect(label,labelBox);
            if(labelBox.top>artwork.centerY()-density*2)cut=labelBox.top;
        }
        if(icon!=null){
            nativeRect(icon,artwork);
            cut=Math.max(cut,artwork.bottom);
        }else artwork.bottom=cut;
        out.set(childBox,artwork,cut);
    }
    private void drawIcon(Canvas canvas,View child,int ox,int oy,View hover,View nativeSelected,int index,int count){
        rect(child,tmp);
        float x=tmp.centerX(),y=bounds.centerY();
        // Preserve the existing native layout/hit targets. Only the drawn optical
        // copy of the icon and its badge is scaled; labels remain at native size.
        measureArtwork(child,tabArtwork);
        // Optical selection only: no setSelected(), listener or click while
        // hovering. Use the native selected/unselected artwork cached on idle.
        if(hover!=null&&(child==hover)!=(child==nativeSelected)&&!"profile".equals(tabRole(child,index,count))){
            NavbarVisuals.Tab variant=NativeTabArt.variant(artKey(child,index,count),child==hover);
            if(variant!=null&&variant.artwork.width>0&&variant.artwork.height>0){
                int save=canvas.save();
                try{
                    canvas.translate(x-ox,y-oy);
                    canvas.scale(tabArtwork.width/variant.artwork.width,tabArtwork.height/variant.artwork.height);
                    NavbarVisuals.drawArtwork(canvas,variant.artwork,0,0,KrakenSettings.iconLabels(),
                        KrakenSettings.iconSize()/100f,draw->draw.drawBitmap(variant.bitmap,0,0,variantPaint));
                    return;
                }finally{canvas.restoreToCount(save);}
            }
        }
        matrixInWindow(child,viewMatrix);
        final float sourceX=childBox.left,sourceY=childBox.top;
        NavbarVisuals.drawArtwork(canvas,tabArtwork,x-ox,y-oy,KrakenSettings.iconLabels(),
            KrakenSettings.iconSize()/100f,draw->{
                draw.translate(-sourceX,-sourceY);draw.concat(viewMatrix);child.draw(draw);
            });
    }

    // A tiny in-memory snapshot of native tab artwork, not the user's feed.
    // Capture only once the bar is idle, never while sliding or handing off to
    // Profile. The settings screen can then use actual icons, labels and badges.
    static NavbarVisuals.Snapshot previewSnapshot;
    private static long lastPreviewCapture;
    private static int lastAvatarStamp;
    static void refreshPreviewForSettings(){
        // The last active native pivot may still be attached when Morphe opens.
        // Recheck its account drawable before presenting the settings preview.
        for(WeakReference<GlassController> ref:new java.util.ArrayList<>(INSTANCES.values())){
            GlassController c=ref.get();
            if(c==null||!c.active||c.root==null||c.pressed||c.dragging||c.shorts||!c.bar.isAttachedToWindow())continue;
            ViewGroup group=c.tabs();
            if(group!=null&&!c.bounds.isEmpty()){c.capturePreview(group,SystemClock.uptimeMillis(),true);break;}
        }
    }
    private void capturePreview(ViewGroup group,long now){capturePreview(group,now,false);}
    private void capturePreview(ViewGroup group,long now,boolean openingSettings){
        if(!openingSettings&&(now-lastPreviewCapture<1500||now-selectionPulse<1200))return;
        NavbarVisuals.Snapshot old=previewSnapshot;
        // The account ImageView may update independently of navigation after
        // signing in or switching accounts. Include that native drawable in
        // the snapshot validity, not a static placeholder/profile URL.
        android.widget.ImageView accountImage=null;
        int actualIndex=0,visibleIndex=0;
        View chosen=selectedTab();
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child.getVisibility()!=View.VISIBLE||child.getWidth()==0||child.getHeight()==0)continue;
            if(child==chosen)actualIndex=visibleIndex;
            if("profile".equals(tabRole(child,i,group.getChildCount()))){
                View art=findArtwork(child,false,0);
                if(art instanceof android.widget.ImageView)accountImage=(android.widget.ImageView)art;
            }
            visibleIndex++;
        }
        int avatarStamp=NativeTabArt.avatarStamp(accountImage);
        if(old!=null&&old.tabs.length==visibleCount&&old.dark==dark()&&old.valid()
            &&old.screenWidth==root.getWidth()&&Math.abs(old.width-bounds.width())<1f
            &&Math.abs(old.height-bounds.height())<1f&&old.selected==actualIndex
            &&avatarStamp==lastAvatarStamp&&selectionPulse<=lastPreviewCapture)return;
        lastPreviewCapture=now;
        try{
            java.util.ArrayList<NavbarVisuals.Tab> icons=new java.util.ArrayList<>();
            int selectedIndex=0;
            Bitmap account=old!=null&&avatarStamp==lastAvatarStamp&&old.avatar!=null?old.avatar:NativeTabArt.avatar(accountImage);
            for(int i=0;i<group.getChildCount();i++){
                View child=group.getChildAt(i);
                if(child.getVisibility()!=View.VISIBLE||child.getWidth()==0||child.getHeight()==0)continue;
                NavbarVisuals.Artwork a=new NavbarVisuals.Artwork();
                measureArtwork(child,a);
                // Render once into owned pixels. A recorded child RenderNode can
                // retain YouTube display lists that are discarded on entering settings.
                Bitmap raw=capturePreviewArtwork(child,a);
                boolean active=child==chosen;
                if(active)selectedIndex=icons.size();
                String key=artKey(child,i,group.getChildCount()),role=tabRole(child,i,group.getChildCount());
                NavbarVisuals.Tab tab=new NavbarVisuals.Tab(a,raw,key);
                icons.add(tab);
                // Native observed filled glyphs supersede prewarmed variants.
                // Do not retain alternate profile art across account changes.
                if(!"profile".equals(role)){
                    NativeTabArt.remember(tab,active);
                    View image=findArtwork(child,false,0);
                    if(image instanceof android.widget.ImageView)
                        NativeTabArt.prewarm(tab,(android.widget.ImageView)image,!active,role,dark());
                }
            }
            if(icons.size()<2)return;
            previewSnapshot=new NavbarVisuals.Snapshot(icons.toArray(new NavbarVisuals.Tab[0]),selectedIndex,
                dark(),density,root.getWidth(),bounds.width(),bounds.height(),
                Math.max(0,rootXY[1]+root.getHeight()-bounds.bottom-KrakenSettings.gap()*density),
                KrakenSettings.size()/100f,KrakenSettings.width()/100f,account);
            lastAvatarStamp=avatarStamp;
        }catch(RuntimeException|LinkageError ignored){
            // An unsupported native drawable must never break the live navbar.
        }
    }
    /** Isolate preview pixels from the native view's display-list lifetime. */
    private Bitmap capturePreviewArtwork(View child,NavbarVisuals.Artwork a){
        int width=Math.max(1,(int)Math.ceil(a.width)),height=Math.max(1,(int)Math.ceil(a.height));
        if(a.width<=0||a.height<=0||width>1024||height>1024)return null;
        Bitmap raw=null;
        try{
            raw=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            raw.setDensity(Bitmap.DENSITY_NONE);
            Canvas art=new Canvas(raw);
            art.translate(-childBox.left,-childBox.top);
            matrixInWindow(child,viewMatrix);art.concat(viewMatrix);child.draw(art);
            // Check the icon portion itself, not just the label. A bitmap
            // with only text or a solid background isn't usable icon art.
            int rows=Math.min(height,Math.max(0,(int)Math.ceil(a.cut)));
            if(rows==0){raw.recycle();return null;}
            int[] pixels=new int[width*rows];raw.getPixels(pixels,0,width,0,0,width,rows);
            int ink=0;for(int pixel:pixels)if((pixel>>>24)>=32)ink++;
            if(ink<Math.max(8,pixels.length/200)||ink>pixels.length*.95f){
                raw.recycle();return null;
            }
            return raw;
        }catch(RuntimeException|LinkageError ignored){
            // Hardware-only drawables (including some profile images) are
            // handled by the preview's local icon fallback, never the live bar.
            if(raw!=null)raw.recycle();
            return null;
        }
    }
    private void nativeRect(View v,RectF out){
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
        matrix.postTranslate(xy[0]-matrixOrigin[0],xy[1]-matrixOrigin[1]+visualOffsetY);
    }
    private boolean measureTabs(){
        ViewGroup t=tabs();if(t==null)return false;
        tabUnion.setEmpty();visibleCount=0;
        for(int i=0;i<t.getChildCount();i++){
            View v=t.getChildAt(i);
            if(v.getVisibility()!=View.VISIBLE||v.getWidth()<=0||v.getHeight()<=0)continue;
            nativeRect(v,tmp);tabUnion.union(tmp);visibleCount++;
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
    // Keep the optical lens tracking the finger, but latch only after travelling
    // 65% between adjacent centres. The reverse threshold has its own hysteresis.
    // Walk visible/enabled slots so a fast swipe can still cross several tabs.
    private int dragTarget(float x,int current){
        ViewGroup group=tabs();
        if(group==null||current<0||current>=group.getChildCount())return nearestTab(x);
        rect(group.getChildAt(current),tmp);float center=tmp.centerX();
        int direction=x>=center?1:-1;
        for(int i=current+direction;i>=0&&i<group.getChildCount();i+=direction){
            View next=group.getChildAt(i);
            if(next.getVisibility()!=View.VISIBLE||next.getWidth()==0||!next.isEnabled())continue;
            rect(next,tmp);float nextCenter=tmp.centerX();
            if(!TabDragThreshold.crossed(x,center,nextCenter))break;
            current=i;center=nextCenter;
        }
        return current;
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
        saveMotion();
        navigationId++;clearance.restore();bottomRoomPx=0;splashHeld=false;
        if(!capsuleShownOnce){firstEligibleAt=0;lastTabCount=-1;}
        if(shorts){shorts=false;GlassBridge.setShortsActive(false);}
        removeShield();
        if(glass!=null){
            if(root!=null)root.getOverlay().remove(glass);
            glass.release();glass=null;
        }
        if(active){bar.setScaleX(baseScaleX);bar.setScaleY(baseScaleY);}
        revealNative();visualOffsetY=0;suspended=false;suspendedAt=0;
        root=null;active=false;pressed=false;dragging=false;dragWindowX=Float.NaN;lastDragTab=-1;
    }
    private boolean position(){
        float current=bar.getTranslationY();
        baseY=current;baseAlpha=bar.getAlpha();
        if(baseAlpha<0.05f||baseY>bar.getHeight()*0.35f)return false;
        if(!active){baseScaleX=bar.getScaleX();baseScaleY=bar.getScaleY();active=true;}
        visualOffsetY=0;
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
        // Shift the optical coordinates, not the property YouTube animates.
        // The shield uses the same transformed tab rectangles.
        visualOffsetY=Math.min(0f,desiredBottom-tabUnion.bottom-opticalPadding);
        tabUnion.offset(0,visualOffsetY);
        // Use the actual native tab bounds, not the scroll view's inner padding or scroll origin.
        // Add vertical breathing room beyond the icons/labels and let the lens overhang safely.
        bounds.set(tabUnion.left,tabUnion.top-opticalPadding,
                   tabUnion.right,tabUnion.bottom+opticalPadding);
        if(bounds.width()>bounds.height()*2&&bounds.height()>8)
            bottomRoomPx=Math.max(0,(int)Math.ceil(rootXY[1]+root.getHeight()-bounds.top+8*density));
        return bounds.width()>bounds.height()*2&&bounds.height()>8;
    }
    private boolean parked;
    private float parkedY,originalY;
    private int retries;
    private void unpark(){
        if(parked&&Math.abs(bar.getTranslationY()-parkedY)<1f)bar.setTranslationY(originalY);
        parked=false;
    }
    // Cold start: the native bar becomes eligible while YouTube's splash
    // logo is still covering the feed, so the capsule used to appear
    // over the splash. Hold it until the splash branch is gone, then
    // run the normal entry slide. Only checked until the capsule has
    // shown once, so the hierarchy walk never runs during normal use.
    private boolean splashCover(){
        if(root==null||shorts||modal||!(root instanceof ViewGroup))return false;
        return splashBranch(root,0,new int[]{900});
    }
    private boolean splashBranch(View v,int depth,int[] budget){
        if(depth>9||budget[0]--<=0||!v.isShown()||v.getAlpha()<0.05f)return false;
        if(v!=root&&v.getWidth()>=root.getWidth()*0.92f&&v.getHeight()>=root.getHeight()*0.88f
                &&!containsView(v,bar,0)){
            boolean[] flags=new boolean[3]; // splash hint, real content, opaque cover
            int[] count=new int[1];
            splashLike(v,0,new int[]{80},flags,count);
            // The splash logo is custom-drawn, not always an ImageView
            // with a splash id, so an opaque full-screen branch with a
            // tiny subtree and no real content also counts as a cover.
            if(!flags[1]&&count[0]<=20&&(flags[0]||flags[2])){
                if(!splashHeld)Log.i("KrakenGlass","Holding navbar for splash "+v.getClass().getSimpleName()
                    +" "+v.getWidth()+"x"+v.getHeight()+" views="+count[0]);
                return true;
            }
        }
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)
                if(splashBranch(g.getChildAt(i),depth+1,budget))return true;
        }
        return false;
    }
    private static boolean containsView(View v,View target,int depth){
        if(v==target)return true;
        if(depth>10||!(v instanceof ViewGroup))return false;
        ViewGroup g=(ViewGroup)v;
        for(int i=0;i<g.getChildCount();i++)if(containsView(g.getChildAt(i),target,depth+1))return true;
        return false;
    }
    private void splashLike(View v,int depth,int[] budget,boolean[] flags,int[] count){
        if(depth>6||budget[0]--<=0||!v.isShown())return;
        count[0]++;
        if(root!=null&&v.getWidth()>=root.getWidth()*0.92f&&v.getHeight()>=root.getHeight()*0.88f){
            android.graphics.drawable.Drawable bg=v.getBackground();
            if(bg instanceof android.graphics.drawable.ColorDrawable
                    &&(((android.graphics.drawable.ColorDrawable)bg).getColor()>>>24)>200)flags[2]=true;
            if(!(v instanceof ViewGroup))flags[2]=true; // custom-drawn full-screen leaf
        }
        String type=v.getClass().getSimpleName();
        String name=type.toLowerCase(java.util.Locale.ROOT);
        try{if(v.getId()>0)name+=" "+v.getResources().getResourceEntryName(v.getId()).toLowerCase(java.util.Locale.ROOT);}
        catch(android.content.res.Resources.NotFoundException ignored){}
        if(name.contains("splash")||name.contains("startup")||name.contains("launch_logo"))flags[0]=true;
        if(v instanceof android.view.SurfaceView||v instanceof android.view.TextureView
                ||type.contains("RecyclerView")||v instanceof android.widget.AbsListView
                ||v instanceof android.widget.ScrollView||type.contains("WebView"))flags[1]=true;
        if(v instanceof android.widget.TextView){
            String text=String.valueOf(((android.widget.TextView)v).getText()).trim();
            if(text.length()>3&&!text.equalsIgnoreCase("youtube"))flags[1]=true;
        }
        if(v instanceof android.widget.ImageView&&root!=null){
            int[] pos=new int[2];v.getLocationInWindow(pos);
            float centerY=pos[1]+v.getHeight()/2f-rootXY[1];
            if(v.getWidth()>root.getWidth()*0.12f&&v.getWidth()<root.getWidth()*0.45f
                    &&v.getHeight()>root.getHeight()*0.03f&&v.getHeight()<root.getHeight()*0.30f
                    &&centerY>root.getHeight()*0.30f&&centerY<root.getHeight()*0.70f)flags[0]=true;
        }
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++)splashLike(g.getChildAt(i),depth+1,budget,flags,count);
        }
    }
    @Override public boolean onPreDraw(){
        if(failed)return true;
        try{
            if(!KrakenSettings.enabled()){modal=false;unpark();restore();return true;}
            boolean previousModal=modal;
            View currentRoot=bar.getRootView();
            boolean focus=currentRoot.hasWindowFocus();
            if((focus&&!hadFocus)||hostWidth!=currentRoot.getWidth()||hostHeight!=currentRoot.getHeight()){
                refreshLayer=true;hostWidth=currentRoot.getWidth();hostHeight=currentRoot.getHeight();
            }
            hadFocus=focus;
            // External windows already handle stacking and touch interception.
            // Keep the underlying capsule and its native alpha intact.
            boolean external=PanelGlass.externalPopup(currentRoot);
            long checkTime=SystemClock.uptimeMillis();
            boolean switching=switching(checkTime);
            // While the pill is under the finger or sliding, every vsync belongs
            // to the pill. The periodic sheet scan, backdrop capture and
            // clearance traversals below each walk large parts of YouTube's
            // hierarchy; running them mid-slide is what capped the pill at
            // roughly 10 FPS on a 120 Hz display. They resume on settle.
            boolean interacting=!previousModal&&!external&&(pressed||dragging||(glass!=null&&glass.animating));
            if(pressed||dragging){
                quietUntil=Math.max(quietUntil,checkTime+260);
                PanelGlass.prioritizeNavigation(currentRoot);
            }
            boolean blocking=false;
            boolean navigationQuiet=checkTime<quietUntil&&active&&!shorts&&!previousModal&&!external&&focus&&currentRoot==root&&!refreshLayer;
            if(!interacting&&!navigationQuiet&&(!switching||previousModal||external||shorts||currentRoot!=root||refreshLayer
                    ||checkTime>=nextSheetCheck)){
                blocking=PanelGlass.shortsSheetOpen(currentRoot);
                modal=(!external&&PanelGlass.inspect(currentRoot))||blocking;
                nextSheetCheck=checkTime+64;
            }
            if(blocking){
                // Release the decor overlay AND the actual PivotBar hit rectangle.
                if(!parked){
                    restore();
                    originalY=bar.getTranslationY();
                    parked=true;
                }
                parkedY=currentRoot.getHeight()+bar.getHeight()+Math.max(0f,originalY);
                if(bar.getTranslationY()!=parkedY)bar.setTranslationY(parkedY);
                recoverShorts=savedRoot.get()==currentRoot&&lastShortsBar!=0;
                recoveryUntil=SystemClock.uptimeMillis()+3000;
                retryVisibility();return true;
            }
            unpark();
            if(!modal&&external&&active&&glass!=null&&glass.prepared&&bar.isShown()){
                pressed=false;dragging=false;dragWindowX=Float.NaN;shieldOwned=false;
                if(shield!=null)shield.setVisibility(View.INVISIBLE);
                suppressNative();
                return true;
            }
            long now=SystemClock.uptimeMillis();
            boolean recent=lastShortsBar!=0&&now-lastShortsBar<1500&&savedRoot.get()==currentRoot;
            if(now>=recoveryUntil)recoverShorts=false;
            if(!modal&&recent&&!recoverShorts&&(!bar.isShown()||bar.getAlpha()==0f||bar.getTranslationY()>recoverY+bar.getHeight()*0.35f)&&PlayerClearance.isShorts(currentRoot,bar)){
                recoverShorts=true;recoveryUntil=now+3000;
            }
            if(!modal&&recoverShorts&&now<recoveryUntil&&savedRoot.get()==currentRoot
                    &&bar.isAttachedToWindow()&&currentRoot.hasWindowFocus()
                    &&(PlayerClearance.isShorts(currentRoot,bar)||previousModal||recent)){
                View container=recoverContainer.get();
                if(container!=null&&container.getRootView()==currentRoot){
                    if(container.getVisibility()!=View.VISIBLE)container.setVisibility(View.VISIBLE);
                    if(container.getAlpha()<0.05f)container.setAlpha(containerAlpha);
                    if(container.getTranslationY()>containerY+bar.getHeight()*0.35f)container.setTranslationY(containerY);
                }
                if(bar.getVisibility()!=View.VISIBLE)bar.setVisibility(View.VISIBLE);
                if(bar.getAlpha()<0.05f)bar.setAlpha(recoverAlpha);
                if(bar.getTranslationY()>recoverY+bar.getHeight()*0.35f)bar.setTranslationY(recoverY);
            }
            if(modal){
                // Give the native sheet ownership of visibility during its transition.
                if(glass!=null)glass.animating=false;
                if(!previousModal){
                    recoverShorts=recent||recoverShorts&&now<recoveryUntil;
                    if(active)suppressNative();
                    pressed=false;dragging=false;dragWindowX=Float.NaN;shieldOwned=false;
                    if(shield!=null)shield.setVisibility(View.INVISIBLE);
                    if(glass!=null)glass.invalidateSelf();
                }
                recoveryUntil=SystemClock.uptimeMillis()+3000;
                retryVisibility();
                return true;
            }
            if(previousModal){
                if(recoverShorts)lastShortsBar=now;
                if(active)suspend();
                recoveryUntil=SystemClock.uptimeMillis()+3000;
            }
            if(!eligible()){
                // Keep genuine unsupported nav rails on stock. A hidden native
                // pivot in a watch/miniplayer transition is only suspended.
                if(bar.isShown()&&bar.getWidth()>0&&bar.getHeight()>0
                    &&(bar.getWidth()<bar.getHeight()*2||!bar.isHardwareAccelerated()||
                    bar.getBackground()!=null&&bar.getBackground().getClass().getName().contains("GlassCapsuleDrawable")))restore();
                else suspend();
                retryVisibility();return true;
            }
            View next=bar.getRootView();
            if(next==null){restore();return true;}
            if(root!=null&&root!=next)restore();
            root=next;
            shorts=PlayerClearance.isShorts(root,bar);GlassBridge.setShortsActive(shorts);
            if(shortsStateInit&&shorts!=lastShortsState)captureBackdropNow=true;
            shortsStateInit=true;lastShortsState=shorts;
            // Read the theme on every frame, including mid-switch. Gating
            // this on !switching kept the Shorts dark tint over the light
            // feed for 550 ms+; the vote self-corrects on the next frame
            // if native label colours have not flipped yet.
            if(!shorts)navigationDark=PanelGlass.navigationDark(root,bar);
            if(!position()){suspend();retryVisibility();return true;}
            if(!capsuleShownOnce){
                // First show only: wait out the splash animation. The
                // cover check alone missed it (custom-drawn logo), so
                // also require the native bar fully faded in and the
                // tab set stable — during splash only 4 tabs exist, the
                // create tab arrives with the feed. Bounded at 2.5 s so
                // a false positive can never hide the capsule for good.
                long gateNow=SystemClock.uptimeMillis();
                if(firstEligibleAt==0)firstEligibleAt=gateNow;
                if(visibleCount!=lastTabCount){lastTabCount=visibleCount;tabCountStableSince=gateNow;}
                boolean settling=baseAlpha<0.98f||gateNow-tabCountStableSince<350;
                if(gateNow-firstEligibleAt<2500&&(settling||splashCover())){
                    if(!splashHeld)Log.i("KrakenGlass","Holding navbar for splash alpha="+baseAlpha
                        +" tabs="+visibleCount+" settling="+settling);
                    splashHeld=true;suppressNative();
                    if(shield!=null)shield.setVisibility(View.INVISIBLE);
                    if(glass!=null)glass.invalidateSelf();
                    if(!gateRetryPosted){
                        gateRetryPosted=true;
                        bar.postDelayed(()->{gateRetryPosted=false;
                            if(bar.isAttachedToWindow())bar.getRootView().postInvalidateOnAnimation();},370);
                    }
                    return true;
                }
            }
            boolean entering=suspended||splashHeld;
            if(splashHeld){splashHeld=false;captureBackdropNow=true;}
            suspended=false;suspendedAt=0;
            suppressNative();
            if(shorts&&baseAlpha>=0.05f){
                if(savedRoot.get()!=root||recoverContainer.get()==null||!recoverContainer.get().isAttachedToWindow()){
                    savedRoot=new WeakReference<>(root);
                    int id=bar.getResources().getIdentifier("bottom_bar_container","id",bar.getContext().getPackageName());
                    View container=id==0?null:root.findViewById(id);
                    recoverContainer=new WeakReference<>(container==bar?null:container);
                }
                View container=recoverContainer.get();
                if(container==null||container.getAlpha()>=0.05f){
                    if(container!=null){containerAlpha=container.getAlpha();containerY=container.getTranslationY();}
                    lastShortsBar=now;recoverAlpha=baseAlpha;recoverY=baseY;
                }
            }
            if(glass!=null&&glass.getCallback()==null){
                saveMotion();root.getOverlay().remove(glass);glass.release();glass=null;
            }
            if(glass!=null&&refreshLayer){
                root.getOverlay().remove(glass);root.getOverlay().add(glass);
                glass.rebuild=true;glass.foregroundDirty=true;glass.lastCapture=0;
            }
            refreshLayer=false;
            if(glass==null){
                glass=new GlassOverlay(this);root.getOverlay().add(glass);
                MotionState motion=MOTION.remove(root);
                if(motion!=null&&!shorts&&!modal&&now-motion.time<=650){
                    selectionPulse=motion.pulse;glass.continueFrom=motion;glass.seenPulse=motion.pulse;glass.pulseElapsed=motion.pulseElapsed;glass.lift.snap(motion.lift);
                }
            }
            if(entering){glass.rebuild=true;glass.beginEntry();}
            ensureShield();
            if(shield!=null)shield.setVisibility(modal?View.INVISIBLE:View.VISIBLE);
            if(modal){glass.invalidateSelf();return true;}
            if(!root.hasWindowFocus()&&glass.prepared)return true;
            if(!recoverShorts||SystemClock.uptimeMillis()>recoveryUntil){recoveryUntil=0;recoverShorts=false;}
            glass.update();
            if(glass.prepared){retries=0;capsuleShownOnce=true;}
            // Clearance runs on its 80 ms throttle even while the capsule
            // is entering or the pill is sliding, so a minimized player
            // is already above the capsule when it lands instead of
            // jumping up after the entry animation. Only a finger on
            // the pill defers it.
            if(!pressed&&!dragging&&checkTime>=nextClearance){
                clearance.apply(root,bar,bounds,density,glass.pill.isEmpty()?bounds.top:glass.oy+glass.pill.top);
                nextClearance=checkTime+80;
            }
            // Preserve native accessibility/input and layout; draw actual native children on the
            // optical layer. A non-zero alpha avoids marking the interactive views invisible.
            if(glass.prepared)suppressNative();
            if(!logged&&glass.prepared){
                logged=true;Log.i("KrakenGlass","Overlay ready; native tabs="+tabs().getChildCount()+" bounds="+bounds+" root="+root.getWidth()+"x"+root.getHeight());
            }
        }catch(RuntimeException|LinkageError e){fail(e);}
        return true;
    }
    private void retryVisibility(){
        if(retryPosted||!bar.isAttachedToWindow()||(!modal&&SystemClock.uptimeMillis()>recoveryUntil&&(!suspended||SystemClock.uptimeMillis()-suspendedAt>1600)))return;
        retryPosted=true;
        bar.postDelayed(()->{retryPosted=false;if(bar.isAttachedToWindow())bar.getRootView().postInvalidateOnAnimation();},100);
    }
    private void fail(Throwable e){
        if(failed)return;failed=true;
        Log.w("KrakenGlass","Overlay failed; restoring native navigation",e);
        bar.post(()->{
            unpark();restore();
            if(++retries<=3)bar.postDelayed(()->{
                if(bar.isAttachedToWindow()){failed=false;bar.postInvalidateOnAnimation();}
            },250L*retries);
        });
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
        if(view.getVisibility()!=View.VISIBLE||view.getAlpha()<=0)return false;
        if(view instanceof android.view.SurfaceView||view instanceof android.view.TextureView)return true;
        if(view instanceof ViewGroup){ViewGroup g=(ViewGroup)view;
            for(int i=0;i<g.getChildCount();i++)if(containsVideo(g.getChildAt(i)))return true;}
        return false;
    }
    private static void drawSafeBackdrop(Canvas canvas,View v){
        if(v instanceof android.view.SurfaceView||v instanceof android.view.TextureView)return;
        if(canvas.quickReject(0f,0f,v.getWidth(),v.getHeight()))return;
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
        private final RenderNode scene=new RenderNode("KrakenScene"),base=new RenderNode("KrakenBase"),
            pillNode=new RenderNode("KrakenMovingLens"),glyphs=new RenderNode("KrakenGlyphs");
        private final RuntimeShader baseShader=new RuntimeShader(GlassShader.BAR_LAYER),
            pillShader=new RuntimeShader(GlassShader.PILL_LAYER),glowShader=new RuntimeShader(GlassShader.GLOW),
            iconShader=new RuntimeShader(GlassShader.ICONS);
        private boolean hasPill,rebuild;
        private float entryOffset;
        private long entryStart;
        void beginEntry(){
            entryStart=SystemClock.uptimeMillis();entryOffset=Math.max(c.bounds.height()+c.density*12,c.rootXY[1]+c.root.getHeight()-c.bounds.top);
            lastCapture=0;c.bar.postInvalidateOnAnimation();
        }
        private RenderEffect glowEffect,glyphGlow;private float lastHalo=-1,lastGlowStrength=-1;
        private final Spring left=new Spring(),right=new Spring(),lift=new Spring();
        private float lastCenter=Float.NaN;
        private final RectF capsule=new RectF(),pill=new RectF(),tab=new RectF();
        private boolean prepared,lastSaving,foregroundDirty=true,wasMoving;
        // True while the pill is sliding/lifting/entering. The controller
        // defers its periodic hierarchy scans while this is set, and a
        // Choreographer callback keeps requesting a frame on every vsync
        // (whatever the display refresh rate is) until the pill settles.
        boolean animating;
        private boolean framePosted;
        private final android.view.Choreographer.FrameCallback frameTick=new android.view.Choreographer.FrameCallback(){
            @Override public void doFrame(long frameTimeNanos){
                framePosted=false;
                if(animating&&c.bar.isAttachedToWindow()){invalidateSelf();c.bar.postInvalidateOnAnimation();}
            }
        };
        private long lastForeground;
        private RenderEffect blurEffect;
        private float lastBlur=-1;
        private long lastConfig=Long.MIN_VALUE;
        private int lastIconSize=-1;
        private View lastVisualHover;
        private int ox,oy,w,h;
        private long lastFrame,lastCapture,seenPulse,pulseElapsed;
        private MotionState continueFrom;
        private WeakReference<View> lastTab=new WeakReference<>(null);
        GlassOverlay(GlassController c){this.c=c;}
        void release(){prepared=false;animating=false;framePosted=false;android.view.Choreographer.getInstance().removeFrameCallback(frameTick);scene.discardDisplayList();base.discardDisplayList();pillNode.discardDisplayList();glyphs.discardDisplayList();}
        void update(){
            long now=android.view.animation.AnimationUtils.currentAnimationTimeMillis();
            boolean save=c.saving(),changed=save!=lastSaving;lastSaving=save;
            float dt=lastFrame==0||now-lastFrame>50?1f/60f:Math.max(0f,Math.min(0.024f,(now-lastFrame)/1000f));lastFrame=now;
            // Pad in absolute pixels; all shader coordinates are already local to this padded
            // node. Set shader pad=0 and never give nodes negative positions.
            int pad=Math.round(Math.max(36*c.density,c.bounds.height()*0.65f));
            int x=(int)Math.floor(c.bounds.left)-pad,y=(int)Math.floor(c.bounds.top)-pad;
            int width=(int)Math.ceil(c.bounds.right)-x+pad,height=(int)Math.ceil(c.bounds.bottom)-y+pad;
            // A retained Java node can lose its GPU display list while hidden.
            boolean rebuildLayers=rebuild||!scene.hasDisplayList()||!base.hasDisplayList()
                ||!glyphs.hasDisplayList()||hasPill&&!pillNode.hasDisplayList();
            rebuild=false;
            boolean moved=rebuildLayers||x!=ox||y!=oy||width!=w||height!=h;
            ox=x;oy=y;w=width;h=height;
            if(moved||!prepared){
                scene.setPosition(0,0,w,h);base.setPosition(0,0,w,h);glyphs.setPosition(0,0,w,h);
                setBounds(ox-c.rootXY[0],oy-c.rootXY[1],ox-c.rootXY[0]+w,oy-c.rootXY[1]+h);
            }
            capsule.set(c.bounds);capsule.offset(-ox,-oy);
            // Keep the lift tied to presented frames as well as the slide.
            // A blocked UI traversal must not consume the whole release envelope.
            if(c.selectionPulse!=seenPulse){seenPulse=c.selectionPulse;pulseElapsed=0;}
            else if(seenPulse>0)pulseElapsed+=Math.min(20L,Math.round(dt*1000));
            long elapsed=pulseElapsed;
            // Hold the lens aloft during selection, then ease it down once.
            // No oscillating pulse, overshoot, or bounce on release.
            float release=Math.max(0f,Math.min(1f,(elapsed-140f)/260f));
            float envelope=c.selectionPulse>0&&elapsed>=0&&elapsed<400?1f-release*release*(3f-2f*release):0f;
            float liftTarget=save?0f:(c.dragging||c.pressed?1f:envelope);
            // Flexible feedback: the lift is a spring, not an ease. It
            // overshoots a little on press and bounces past rest on
            // release, like ColorOS / iOS liquid glass. Spring constants
            // adapted from Glisse's segment lens (REST/DRAG), loosened
            // for the bouncier reference feel.
            if(liftTarget>0.5f)lift.step(liftTarget,650f,44f,dt);
            else lift.step(liftTarget,300f,30f,dt);
            float l=Math.max(0,Math.min(1.18f,lift.value));
            boolean moving=c.pressed||c.dragging||lift.moving()||(!save&&c.selectionPulse>0&&elapsed>=0&&elapsed<400);
            View selected=c.selectedTab();
            if(!Float.isNaN(c.dragWindowX)){
                ViewGroup group=c.tabs();
                View pending=c.pendingTab.get();
                if(!c.pressed&&pending!=null&&pending.getParent()==group&&pending.isShown()){
                    selected=pending;
                    if(pending.isSelected()||pending.isActivated())c.dragWindowX=Float.NaN;
                }else{
                    int index=c.dragging?c.lastDragTab:c.nearestTab(c.dragWindowX);
                    if(group!=null&&index>=0&&index<group.getChildCount())selected=group.getChildAt(index);
                }
            }
            if(selected!=null&&Float.isNaN(c.dragWindowX)&&lastTab.get()!=selected)lastTab=new WeakReference<>(selected);
            if(selected==null&&lastTab.get()!=null&&lastTab.get().getParent()==c.tabs()&&lastTab.get().isShown())
                selected=lastTab.get();
            if(selected!=null){
                if(Float.isNaN(c.dragWindowX))c.rect(selected,tab);
                boolean continuing=continueFrom!=null;
                if(continuing){
                    MotionState m=continueFrom;continueFrom=null;
                    left.snap(c.bounds.left+m.center*c.bounds.width());
                    right.snap(m.half*c.bounds.width());
                }
                float center=Float.isNaN(c.dragWindowX)?tab.centerX():c.dragWindowX;
                float innerPadding=2*c.density*c.scale;
                float pillHeight=c.bounds.height()-2*innerPadding;
                float minX=c.bounds.left+innerPadding,maxX=c.bounds.right-innerPadding;
                float pillWidth=c.pillWidth();
                center=Math.max(minX,Math.min(maxX,center));
                float halfRest=pillWidth/2*0.95f; // a touch smaller, close to the navbar
                if(changed&&!continuing){left.snap(center);right.snap(halfRest);}
                if(!continuing&&(!prepared||Float.isNaN(left.value)))left.snap(center);
                // Analytic spring (Glisse-style): exact at any refresh
                // rate, so no jitter from frame timing. Dragging is
                // stiff with a slight elastic lag behind the finger;
                // a tap slide is underdamped and overshoots a little
                // before settling, carrying its velocity through
                // rapid retargets.
                if(save)left.snap(center);
                else if(c.dragging)left.step(center,1600f,72f,dt);
                else left.step(center,650f,44f,dt);
                // Velocity stretch: fast movement elongates the lens
                // along travel and squashes it across, then it relaxes.
                float stretch=Math.min(0.07f,Math.abs(left.velocity)/Math.max(1f,c.bounds.width()*2.2f))*Math.min(1f,l+0.35f);
                // Apple-style morph: the pill grows modestly and stays a
                // capsule, centred exactly on its tab/icon at every lift
                // value. Growth is smoothstepped so the first and last
                // frames of the morph have no velocity pop. No end-tab
                // remap: that shifted the Home/Profile lens off its icon
                // as it enlarged.
                float growth=Math.min(1f,l);growth=growth*growth*(3f-2f*growth);
                float enlarge=KrakenSettings.pillEnlarge()/100f;
                float targetHalf=halfRest*(1+0.22f*(enlarge/1.3f)*growth)*(1+stretch);
                if(save)right.snap(targetHalf);else right.step(targetHalf,520f,42f,dt);
                float middle=left.value,half=Math.min(Math.max(1f,right.value),c.bounds.width()/2f);
                // Screen-edge safety only, with generous overhang allowed;
                // never recentres the lens away from the tab.
                middle=Math.max(c.rootXY[0]+half*0.35f,
                    Math.min(c.rootXY[0]+c.root.getWidth()-half*0.35f,middle));
                float cy=capsule.centerY();
                float room=Math.max(pillHeight*.5f,c.rootXY[1]+c.root.getHeight()-oy-cy);
                float restHeight=pillHeight*0.95f;
                float lensHeight=Math.min(pillWidth*1.15f,pillHeight*enlarge);
                float renderedHeight=Math.min(2f*room,
                    (restHeight+(lensHeight-restHeight)*growth)*(1-stretch*0.35f));
                pill.set(middle-half-ox,cy-renderedHeight/2,middle+half-ox,cy+renderedHeight/2);
                moving|=left.moving()||right.moving();
            }else pill.setEmpty();
            boolean settled=wasMoving&&!moving;wasMoving=moving;
            boolean crossing=selected!=null&&left.moving()&&!c.dragging;
            // Reuse the already recorded glass scene during the native page handoff.
            // The new page is sampled as soon as the selector settles, or after a
            // short bounded interval if the user keeps sliding.
            boolean handingOff=SystemClock.uptimeMillis()<c.quietUntil;
            // Never re-record the backdrop hierarchy repeatedly mid-slide
            // or mid-drag: that recording is the most expensive thing in
            // this frame. The one exception is a page change, where a
            // single immediate recording is what stops the capsule from
            // showing the previous page (black after Shorts) until settle.
            boolean capture=c.captureBackdropNow||!prepared||moved||changed
                ||(!handingOff&&!crossing&&(settled||(!moving&&!c.pressed&&!c.dragging&&now-lastCapture>=(save?110:42))));
            if(capture)c.captureBackdropNow=false;
            if(capture){
                Canvas sc=scene.beginRecording(w,h);
                try{
                    sc.drawColor(c.shorts?0xff000000:c.dark()?0xff171719:0xffeeeeef);
                    // Shorts runs full-bleed behind the capsule; sample
                    // its overlay UI there too instead of clipping the
                    // scene at the capsule top (which left a flat black
                    // band). The video surface itself is skipped by
                    // drawSafeBackdrop, so the fill stays dark there.
                    c.drawBehind(sc,c.bar,ox,oy,w,h);
                }
                finally{scene.endRecording();}
                {
                    Canvas bc=base.beginRecording(w,h);
                    try{bc.drawRenderNode(scene);}finally{base.endRecording();}
                }
                lastCapture=now;
            }
            long cfg=KrakenSettings.strength()+1000L*KrakenSettings.rounding()+1000000L*KrakenSettings.blurAmount()
                +10000000000L*KrakenSettings.navbarTint()+(KrakenSettings.chromatic()?100000000L:0)+(KrakenSettings.blur()?200000000L:0)+(KrakenSettings.glow()?400000000L:0)+(save?800000000L:0)+(c.shorts?1600000000L:0)+(c.dark()?3200000000L:0)
                +100000000000L*KrakenSettings.iconSpacing()+(KrakenSettings.iconLabels()?200000000000L:0)+10000000000000L*KrakenSettings.pillEnlarge();
            boolean configChanged=cfg!=lastConfig||lastIconSize!=KrakenSettings.iconSize();lastConfig=cfg;lastIconSize=KrakenSettings.iconSize();
            if(!prepared||moved||configChanged){
                NavbarVisuals.baseUniforms(baseShader,capsule,c.dark(),save);
                float blur=KrakenSettings.blur()?KrakenSettings.blurAmount():0f;
                if(blur>0&&blur!=lastBlur)blurEffect=RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP);
                lastBlur=blur;scene.setRenderEffect(blur>0?blurEffect:null);
                base.setRenderEffect(RenderEffect.createRuntimeShaderEffect(baseShader,"scene"));
            }
            // Native artwork is recorded only when it changes. The pill will
            // sample this same artwork and the actual base glass underneath it.
            ViewGroup tabs=c.tabs();
            View hover=c.visualHover(tabs);
            boolean hoverChanged=hover!=lastVisualHover;
            boolean redrawIcons=!prepared||moved||settled||configChanged||hoverChanged||(!moving&&!c.pressed&&!c.dragging&&(foregroundDirty||now-lastForeground>=180));
            if(redrawIcons){
                View nativeSelected=hover!=null?c.selectedTab():null;
                lastVisualHover=hover;
                Canvas ic=glyphs.beginRecording(w,h);
                try{
                    for(int i=0;i<tabs.getChildCount();i++){
                        View child=tabs.getChildAt(i);
                        if(child.getVisibility()!=View.VISIBLE||child.getWidth()==0)continue;
                        c.drawIcon(ic,child,ox,oy,hover,nativeSelected,i,tabs.getChildCount());
                    }
                }finally{glyphs.endRecording();}
                foregroundDirty=false;lastForeground=now;
                if(!moving&&!handingOff&&!c.pressed&&!c.dragging&&!c.shorts)c.capturePreview(tabs,now);
            }
            if(!prepared||configChanged||redrawIcons){
                RenderEffect glow=null;
                if(KrakenSettings.glow()){
                    float halo=NavbarVisuals.halo(c.density,c.dark());
                    float glowStrength=NavbarVisuals.glowStrength(c.dark());
                    if(glowEffect==null||halo!=lastHalo||glowStrength!=lastGlowStrength){
                        glowShader.setFloatUniform("halo",halo);
                        glowShader.setFloatUniform("strength",glowStrength);
                        glowEffect=RenderEffect.createRuntimeShaderEffect(glowShader,"scene");lastHalo=halo;lastGlowStrength=glowStrength;
                    }
                    glow=glowEffect;
                }
                glyphGlow=glow;
                glyphs.setRenderEffect(glow);
            }
            if(!prepared||moved||moving||settled||configChanged||redrawIcons){
                hasPill=!pill.isEmpty();
                if(hasPill){
                    // Two refraction paths: the lens shader bends the
                    // navbar itself (backdrop, base glass, rim light and
                    // edge) in every direction, while the glyph layer
                    // gets its own shader that bends icons horizontally
                    // only — left/right edges, never top/bottom, which
                    // stretched icons vertically. Icon bend is at full
                    // strength the moment the pill edge reaches them.
                    int px=(int)Math.floor(pill.left)-3,py=(int)Math.floor(pill.top)-3;
                    int pw=(int)Math.ceil(pill.right)-px+3,ph=(int)Math.ceil(pill.bottom)-py+3;
                    pillNode.setPosition(px,py,px+pw,py+ph);
                    Canvas pc=pillNode.beginRecording(pw,ph);
                    try{
                        pc.translate(-px,-py);
                        pc.drawRenderNode(scene);pc.drawRenderNode(base);
                    }finally{pillNode.endRecording();}
                    NavbarVisuals.pillUniforms(pillShader,pill,capsule,px,py,l,c.dark(),save);
                    pillNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(pillShader,"scene"));
                    NavbarVisuals.iconUniforms(iconShader,pill,l,c.dark(),save);
                    // Chain, don't replace: icon refraction inner,
                    // contrast glow outer, so both survive.
                    RenderEffect iconFx=RenderEffect.createRuntimeShaderEffect(iconShader,"scene");
                    glyphs.setRenderEffect(glyphGlow!=null
                        ? RenderEffect.createChainEffect(glyphGlow,iconFx)
                        : iconFx);
                }else{
                    glyphs.setRenderEffect(glyphGlow);
                }
            }
            boolean entering=entryStart!=0;
            if(entering){
                float t=Math.min(1f,Math.max(0f,(SystemClock.uptimeMillis()-entryStart)/235f));
                float remain=1f-t;
                entryOffset=Math.max(c.bounds.height()+c.density*12,c.rootXY[1]+c.root.getHeight()-c.bounds.top)*remain*remain*remain;
                if(t>=1f){entryStart=0;entryOffset=0f;}
            }
            prepared=true;
            animating=moving||entering;
            if(animating){
                c.bar.postInvalidateOnAnimation();
                if(!framePosted){
                    framePosted=true;
                    android.view.Choreographer.getInstance().postFrameCallback(frameTick);
                }
            }
            if(moving||entering||settled||capture||redrawIcons||configChanged)invalidateSelf();
        }
        @Override public void draw(Canvas canvas){
            if(c.modal||c.suspended||c.splashHeld||!prepared||!canvas.isHardwareAccelerated())return;
            int saved=canvas.save();
            try{
                canvas.translate(getBounds().left,getBounds().top+entryOffset);
                canvas.drawRenderNode(base);
                if(hasPill)canvas.drawRenderNode(pillNode);
                canvas.drawRenderNode(glyphs);
            }catch(RuntimeException|LinkageError e){c.fail(e);}
            finally{canvas.restoreToCount(saved);}
        }
        @Override public void setAlpha(int a){}
        @Override public void setColorFilter(ColorFilter f){}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    /**
     * Analytic damped spring, after Glisse's internal/spring.ts (MIT):
     * exact integration at any frame rate, so motion is identical at
     * 60/90/120 Hz with no integration jitter. Underdamped constants
     * give the flexible-feedback overshoot and release bounce.
     */
    static final class Spring {
        float value=Float.NaN,velocity,target=Float.NaN;
        void snap(float v){value=target=v;velocity=0;}
        boolean moving(){
            return !Float.isNaN(value)&&!Float.isNaN(target)
                &&(Math.abs(value-target)>0.05f||Math.abs(velocity)>0.5f);
        }
        void step(float nextTarget,float stiffness,float damping,float dt){
            if(Float.isNaN(value)){snap(nextTarget);return;}
            target=nextTarget;
            if(dt<=0)return;
            dt=Math.min(dt,0.05f);
            double x=value-target,v=velocity,half=damping/2.0;
            double disc=half*half-stiffness;
            if(Math.abs(disc)<1e-4){
                double decay=Math.exp(-half*dt),b=v+half*x;
                value=(float)(target+decay*(x+b*dt));
                velocity=(float)(decay*(v-half*b*dt));
            }else if(disc>0){
                double root=Math.sqrt(disc),r1=-half+root,r2=-half-root;
                double a=(v-r2*x)/(r1-r2),b=x-a;
                value=(float)(target+a*Math.exp(r1*dt)+b*Math.exp(r2*dt));
                velocity=(float)(a*r1*Math.exp(r1*dt)+b*r2*Math.exp(r2*dt));
            }else{
                double omega=Math.sqrt(-disc),decay=Math.exp(-half*dt);
                double cos=Math.cos(omega*dt),sin=Math.sin(omega*dt);
                value=(float)(target+decay*(x*cos+((v+half*x)/omega)*sin));
                velocity=(float)(decay*(v*cos-((half*v+stiffness*x)/omega)*sin));
            }
            if(!moving())snap(target);
        }
    }
}
