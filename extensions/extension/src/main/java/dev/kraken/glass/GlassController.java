package dev.kraken.glass;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.drawable.Drawable;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;
import android.util.Log;

/** Experimental, view-local glass implementation. Does not consume touches or change tab actions. */
final class GlassController implements View.OnAttachStateChangeListener, ViewTreeObserver.OnPreDrawListener {
    private static final WeakHashMap<View, WeakReference<GlassController>> INSTANCES = new WeakHashMap<>();
    private final View bar;
    private final PowerManager power;
    private GlassDrawable glass;
    private boolean transformed;
    private float baseScaleX=1,baseScaleY=1,baseY,appliedY,scale=1;
    private ViewGroup unclippedParent;
    private boolean parentClip, parentPaddingClip;
    private View iconLayer;
    private RuntimeShader iconShader;
    private boolean iconActive;
    private final int[] iconXY=new int[2];
    static void refreshAll() {
        for (WeakReference<GlassController> ref : INSTANCES.values()) {
            GlassController c=ref.get();
            if(c!=null) c.bar.postInvalidateOnAnimation();
        }
    }
    private Drawable stock;
    private ViewTreeObserver observer;
    private WeakReference<View> selected = new WeakReference<>(null);
    private boolean failed, pressed;
    private float dragX = Float.NaN;
    private final int[] barXY = new int[2], tabXY = new int[2];
    private final RectF tabRect = new RectF();

    static void attach(View bar) {
        if (get(bar) != null) return;
        GlassController c = new GlassController(bar);
        INSTANCES.put(bar, new WeakReference<>(c));
        bar.addOnAttachStateChangeListener(c);
        if (bar.isAttachedToWindow()) c.onViewAttachedToWindow(bar);
    }
    private static GlassController get(View bar) {
        WeakReference<GlassController> ref = INSTANCES.get(bar);
        return ref == null ? null : ref.get();
    }
    static void selection(View tab, boolean active) {
        if (!active) return;
        for (View v = tab; v != null; ) {
            GlassController c = get(v);
            if (c != null) {
                c.selected = new WeakReference<>(tab);
                c.bar.postInvalidateOnAnimation();
                return;
            }
            ViewParent p = v.getParent();
            v = p instanceof View ? (View)p : null;
        }
    }
    static void touch(View bar, MotionEvent event) {
        GlassController c = get(bar);
        if (c == null || !KrakenSettings.enabled()) return;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                c.pressed = true;
                c.dragX = event.getX();
                break;
            case MotionEvent.ACTION_MOVE:
                if (c.pressed) c.dragX = event.getX();
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                c.pressed = false;
                c.dragX = Float.NaN;
                break;
            default: return;
        }
        bar.postInvalidateOnAnimation();
    }
    private GlassController(View bar) {
        this.bar = bar;
        power = (PowerManager) bar.getContext().getSystemService(Context.POWER_SERVICE);
        
    }
    @Override public void onViewAttachedToWindow(View view) {
        observer = bar.getViewTreeObserver();
        observer.addOnPreDrawListener(this);
    }
    @Override public void onViewDetachedFromWindow(View view) {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
        observer = null;
        restore();
        if(glass!=null) glass.release();
        pressed = false;
        dragX = Float.NaN;
    }
    private void restore() {
        if (glass!=null && bar.getBackground() == glass) setBackgroundPreservingPadding(stock);
        stock = null;
        clearIcons();
        if(transformed) {
            if(Math.abs(bar.getTranslationY()-appliedY)<0.5f) bar.setTranslationY(baseY);
            bar.setScaleX(baseScaleX); bar.setScaleY(baseScaleY);
            transformed=false; scale=1;
        }
        if(unclippedParent!=null) {
            unclippedParent.setClipChildren(parentClip);
            unclippedParent.setClipToPadding(parentPaddingClip);
            unclippedParent=null;
        }
        pressed=false; dragX=Float.NaN;
        if(glass!=null) {glass.release();glass=null;}
    }
    private void setBackgroundPreservingPadding(Drawable background) {
        int l=bar.getPaddingLeft(), t=bar.getPaddingTop(), r=bar.getPaddingRight(), b=bar.getPaddingBottom();
        bar.setBackground(background);
        bar.setPadding(l,t,r,b);
    }
    boolean saving() { return power != null && power.isPowerSaveMode(); }
    boolean dark() {
        return (bar.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
    }
    private boolean eligible() {
        if (!bar.isShown() || bar.getWidth() <= 0 || bar.getHeight() <= 0 ||
                bar.getWidth() < bar.getHeight()*2 || !bar.isHardwareAccelerated()) return false;
        Drawable background = bar.getBackground();
        // Never fight the official floating-glass pre-draw listener.
        return background == null || background == glass ||
                !background.getClass().getName().contains("GlassCapsuleDrawable");
    }
    @Override public boolean onPreDraw() {
        if (failed) return true;
        try {
            if (!KrakenSettings.enabled() || !eligible()) { restore(); return true; }
            if(glass==null) glass=new GlassDrawable(this);
            transform();
            if (!transformed) { restore(); return true; }
            if (bar.getBackground() != glass) {
                stock = bar.getBackground();
                setBackgroundPreservingPadding(glass);
            }
            glass.update();
        } catch (RuntimeException | LinkageError error) {
            fail(error);
        }
        return true;
    }
    private void transform() {
        float current=bar.getTranslationY();
        if(!transformed) {
            baseScaleX=bar.getScaleX(); baseScaleY=bar.getScaleY(); baseY=current;
        } else if(Math.abs(current-appliedY)>0.5f) baseY=current;
        // Native hide/show translations take priority.
        if(baseY>bar.getHeight()*0.5f) { restore(); return; }
        scale=KrakenSettings.size()/100f;
        bar.setScaleX(baseScaleX*scale); bar.setScaleY(baseScaleY*scale);
        float density=bar.getResources().getDisplayMetrics().density;
        float shrink=(bar.getHeight()-bar.getPivotY())*(1-scale);
        appliedY=baseY-Math.max(0,KrakenSettings.gap()*density-shrink);
        bar.setTranslationY(appliedY);
        transformed=true;
        if(unclippedParent==null && bar.getParent() instanceof ViewGroup) {
            unclippedParent=(ViewGroup)bar.getParent();
            parentClip=unclippedParent.getClipChildren();
            parentPaddingClip=unclippedParent.getClipToPadding();
            unclippedParent.setClipChildren(false);
            unclippedParent.setClipToPadding(false);
        }
    }
    private void clearIcons() {
        if(iconActive && iconLayer!=null) iconLayer.setRenderEffect(null);
        iconActive=false; iconLayer=null;
    }
    private void refractIcons(RectF pill,float lift) {
        if(lift<0.002f || !(bar instanceof ViewGroup)) { clearIcons(); return; }
        ViewGroup g=(ViewGroup)bar;
        if(g.getChildCount()==0 || !(g.getChildAt(0) instanceof ViewGroup)) {
            // A single native tab container is the safe foreground render layer.
            clearIcons(); return;
        }
        View layer=g.getChildAt(0);
        if(iconLayer!=layer) { clearIcons(); iconLayer=layer; }
        if(iconShader==null) iconShader=new RuntimeShader(GlassShader.ICONS);
        bar.getLocationInWindow(barXY); layer.getLocationInWindow(iconXY);
        float dx=(iconXY[0]-barXY[0])/scale,dy=(iconXY[1]-barXY[1])/scale;
        iconShader.setFloatUniform("pill",pill.left-dx,pill.top-dy,pill.right-dx,pill.bottom-dy);
        iconShader.setFloatUniform("lift",lift);
        iconShader.setFloatUniform("pad",0f);
        iconShader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1f:0f);
        layer.setRenderEffect(RenderEffect.createRuntimeShaderEffect(iconShader,"scene"));
        iconActive=true;
    }
    private ViewGroup tabs() {
        if(bar instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)bar;
            if(g.getChildCount()>0 && g.getChildAt(0) instanceof ViewGroup) return (ViewGroup)g.getChildAt(0);
            return g;
        }
        return null;
    }
    private int tabCount() {
        ViewGroup g=tabs(); int count=0;
        if(g!=null) for(int i=0;i<g.getChildCount();i++) if(g.getChildAt(i).getVisibility()==View.VISIBLE) count++;
        return Math.max(1,count);
    }
    private boolean nativePressed(View v) {
        if(v.isPressed()) return true;
        if(v instanceof ViewGroup) {
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++) if(nativePressed(g.getChildAt(i))) return true;
        }
        return false;
    }
    void fail(Throwable error) {
        if (failed) return;
        failed = true;
        Log.w("KrakenGlass", "Renderer disabled for this navigation instance", error);
        bar.post(this::restore);
    }
    private View findSelected(View view) {
        if (view != bar && view.isShown() && view.isSelected() && view.getWidth() > 0) return view;
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup)view;
            for (int i=0;i<g.getChildCount();i++) {
                View found = findSelected(g.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }
    RectF selectedRect() {
        View v = selected.get();
        if (v == null || !v.isShown() || !v.isSelected()) v = findSelected(bar);
        if (v == null || v == bar || v.getWidth() == 0) return null;
        bar.getLocationInWindow(barXY);
        v.getLocationInWindow(tabXY);
        float x=(tabXY[0]-barXY[0])/scale,y=(tabXY[1]-barXY[1])/scale;
        tabRect.set(x,y,x+v.getWidth(),y+v.getHeight());
        return tabRect;
    }

    /**
     * Record only intersecting siblings below the bar's branch plus ancestor backgrounds.
     * No screenshots, PixelCopy, video surface readback or bitmap allocations.
     * This supports ordinary hardware-drawn views; separate video surfaces are not sampleable.
     */
    private void capture(RenderNode node, int width, int height, int pad) {
        bar.getLocationInWindow(barXY);
        Canvas canvas = node.beginRecording(width+2*pad,height+2*pad);
        try {
            canvas.drawColor(dark()?0xff171719:0xffeeeeef);
            canvas.translate(pad,pad);
            canvas.scale(1/scale,1/scale);
            drawBehind(canvas, bar, width,height,pad);
        } finally { node.endRecording(); }
    }
    private void drawBehind(Canvas canvas, View branch, int width, int height,int pad) {
        ViewParent parent = branch.getParent();
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) parent;
        drawBehind(canvas, group, width,height,pad);
        // More opaque ancestor backgrounds legitimately occlude content below them.
        Drawable background = group.getBackground();
        if (background != null) {
            group.getLocationInWindow(tabXY);
            int save=canvas.save();
            canvas.translate(tabXY[0]-barXY[0],tabXY[1]-barXY[1]);
            background.draw(canvas);
            canvas.restoreToCount(save);
        }
        int branchIndex = group.indexOfChild(branch);
        for (int i=0;i<group.getChildCount();i++) {
            View sibling = group.getChildAt(i);
            if (sibling == branch || sibling.getVisibility()!=View.VISIBLE ||
                sibling.getZ()>branch.getZ() || (sibling.getZ()==branch.getZ() && i>=branchIndex)) continue;
            sibling.getLocationInWindow(tabXY);
            int x=tabXY[0]-barXY[0], y=tabXY[1]-barXY[1];
            if (x>=scale*(width+pad) || y>=scale*(height+pad) || x+sibling.getWidth()<=-scale*pad || y+sibling.getHeight()<=-scale*pad) continue;
            int save=canvas.save();
            canvas.translate(x,y);
            if (sibling.getAlpha()<1f) {
                int alpha=Math.round(sibling.getAlpha()*255);
                canvas.saveLayerAlpha(0,0,sibling.getWidth(),sibling.getHeight(),alpha);
            }
            sibling.draw(canvas);
            canvas.restoreToCount(save);
        }
    }

    private static final class GlassDrawable extends Drawable {
        private final GlassController c;
        private final RenderNode backdrop=new RenderNode("KrakenBackdrop");
        private final RenderNode lens=new RenderNode("KrakenMessagesLens");
        private final RuntimeShader shader=new RuntimeShader(GlassShader.CODE);
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF capsule=new RectF(),pill=new RectF();
        private final Spring left=new Spring(),right=new Spring(),lift=new Spring();
        private final float density;
        private int width,height,pad;
        private long lastFrame,lastCapture;
        private boolean prepared,lastSaving,hasPill;
        GlassDrawable(GlassController c) {
            this.c=c; density=c.bar.getResources().getDisplayMetrics().density;
        }
        void release() {
            backdrop.discardDisplayList(); lens.discardDisplayList();
            prepared=false; lastFrame=lastCapture=0;
            left.reset();right.reset();lift.reset();
        }
        void update() {
            int w=c.bar.getWidth(), h=c.bar.getHeight();
            if(w<=0||h<=0)return;
            long now=SystemClock.uptimeMillis();
            boolean save=c.saving(), modeChanged=save!=lastSaving;
            lastSaving=save;
            float dt=lastFrame==0?0.016f:Math.min(0.032f,(now-lastFrame)/1000f);
            lastFrame=now;
            int p=Math.round(36*density);
            boolean resized=w!=width||h!=height||p!=pad;
            width=w;height=h;pad=p;
            if(resized) {
                backdrop.setPosition(0,0,w+2*p,h+2*p);
                lens.setPosition(-p,-p,w+p,h+p);
                prepared=false;
            }
            float margin=12*density;
            capsule.set(margin,3*density,w-margin,Math.max(0,h-c.bar.getPaddingBottom()-3*density));
            if(capsule.width()<2||capsule.height()<2)return;
            RectF tab=c.selectedRect();
            hasPill=tab!=null;
            boolean touching=!save&&(c.pressed||c.nativePressed(c.bar));
            float liftTarget=touching?1:0;
            if(save) lift.snap(0); else lift.step(liftTarget,20,dt);
            float l=Math.max(0,Math.min(1,lift.value));
            boolean moving=lift.moving(liftTarget);
            if(hasPill) {
                float slot=capsule.width()/c.tabCount();
                float center=Float.isNaN(c.dragX)?tab.centerX():c.dragX;
                center=Math.max(capsule.left+slot/2,Math.min(capsule.right-slot/2,center));
                float targetL=center-slot/2+2*density,targetR=center+slot/2-2*density;
                if(modeChanged) {left.velocity=right.velocity=0;}
                left.step(targetL,touching?27:17,dt); right.step(targetR,touching?27:17,dt);
                float inset=2*density*(1-l);
                float expandX=(right.value-left.value)*0.25f*l;
                float expandY=capsule.height()*0.38f*l;
                pill.set(left.value+inset-expandX,capsule.top+inset-expandY,
                         right.value-inset+expandX,capsule.bottom-inset+expandY);
                moving|=left.moving(targetL)||right.moving(targetR);
            } else pill.setEmpty();
            boolean capture=!prepared||resized||modeChanged||now-lastCapture>=(save?66:24);
            if(capture) {
                c.capture(backdrop,w,h,p);
                Canvas canvas=lens.beginRecording(w+2*p,h+2*p);
                try {canvas.drawRenderNode(backdrop);} finally {lens.endRecording();}
                lastCapture=now;prepared=true;
            }
            shader.setFloatUniform("bounds",capsule.left,capsule.top,capsule.right,capsule.bottom);
            shader.setFloatUniform("pill",pill.left,pill.top,pill.right,pill.bottom);
            shader.setFloatUniform("dark",c.dark()?1f:0f);
            shader.setFloatUniform("lift",l);
            shader.setFloatUniform("pad",(float)p);
            shader.setFloatUniform("frost",save?1f:0f);
            shader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1f:0f);
            RenderEffect effect=RenderEffect.createRuntimeShaderEffect(shader,"scene");
            RenderEffect blur=RenderEffect.createBlurEffect(save?5f:2f,save?5f:2f,android.graphics.Shader.TileMode.CLAMP);
            lens.setRenderEffect(RenderEffect.createChainEffect(effect,blur));
            if(hasPill&&!save) c.refractIcons(pill,l); else c.clearIcons();
            if(moving)c.bar.postInvalidateOnAnimation();else if(capture)c.bar.invalidate();
        }
        @Override public void draw(Canvas canvas) {
            if(c.failed||!prepared||!canvas.isHardwareAccelerated()) {
                paint.setColor(c.dark()?0xff202023:0xffeeeeef);
                canvas.drawRoundRect(capsule,capsule.height()/2,capsule.height()/2,paint); return;
            }
            try {canvas.drawRenderNode(lens);} catch(RuntimeException|LinkageError e){c.fail(e);}
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private static final class Spring {
        float value=Float.NaN,velocity;
        void reset(){value=Float.NaN;velocity=0;}
        void snap(float target){value=target;velocity=0;}
        boolean moving(float target){return Math.abs(value-target)>0.01f||Math.abs(velocity)>0.05f;}
        void step(float target,float omega,float dt) {
            if(Float.isNaN(value)){snap(target);return;}
            float delta=value-target,temp=velocity+omega*delta;
            float decay=(float)Math.exp(-omega*dt);
            value=target+(delta+temp*dt)*decay;
            velocity=(velocity-omega*temp*dt)*decay;
            if(!moving(target))snap(target);
        }
    }
}
