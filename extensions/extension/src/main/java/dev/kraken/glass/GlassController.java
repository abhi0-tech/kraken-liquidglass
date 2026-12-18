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
    private final GlassDrawable glass;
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
        if (c == null) return;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                c.pressed = true;
                c.dragX = Float.NaN;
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
        glass = new GlassDrawable(this);
    }
    @Override public void onViewAttachedToWindow(View view) {
        observer = bar.getViewTreeObserver();
        observer.addOnPreDrawListener(this);
    }
    @Override public void onViewDetachedFromWindow(View view) {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(this);
        observer = null;
        restore();
        glass.release();
        pressed = false;
        dragX = Float.NaN;
    }
    private void restore() {
        if (bar.getBackground() == glass) setBackgroundPreservingPadding(stock);
        stock = null;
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
            if (!eligible()) { restore(); return true; }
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
        if (v == null || !v.isShown()) v = findSelected(bar);
        if (v == null || v == bar || v.getWidth() == 0) return null;
        bar.getLocationInWindow(barXY);
        v.getLocationInWindow(tabXY);
        tabRect.set(tabXY[0]-barXY[0],tabXY[1]-barXY[1],
                tabXY[0]-barXY[0]+v.getWidth(),tabXY[1]-barXY[1]+v.getHeight());
        return tabRect;
    }

    /**
     * Record only intersecting siblings below the bar's branch plus ancestor backgrounds.
     * No screenshots, PixelCopy, video surface readback or bitmap allocations.
     * This supports ordinary hardware-drawn views; separate video surfaces are not sampleable.
     */
    private void capture(RenderNode node, int width, int height) {
        bar.getLocationInWindow(barXY);
        Canvas canvas = node.beginRecording(width,height);
        try {
            canvas.drawColor(dark()?0xff171719:0xffeeeeef);
            drawBehind(canvas, bar, width, height);
        } finally { node.endRecording(); }
    }
    private void drawBehind(Canvas canvas, View branch, int width, int height) {
        ViewParent parent = branch.getParent();
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) parent;
        drawBehind(canvas, group, width,height);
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
            if (x>=width || y>=height || x+sibling.getWidth()<=0 || y+sibling.getHeight()<=0) continue;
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
        private final RenderNode backdrop = new RenderNode("KrakenBackdrop");
        private final RenderNode capsuleNode = new RenderNode("KrakenCapsule");
        private final RenderNode pillNode = new RenderNode("KrakenPill");
        private final RuntimeShader capsuleShader = new RuntimeShader(GlassShader.CODE);
        private final RuntimeShader pillShader = new RuntimeShader(GlassShader.CODE);
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF capsule = new RectF(), pill = new RectF();
        private float x = Float.NaN, velocity, lift, pillWidth;
        private long lastFrame, lastCapture;
        private int width,height;
        private boolean lastSaving, prepared, hasPill;
        private final float density;
        GlassDrawable(GlassController c) {
            this.c=c;
            density=c.bar.getResources().getDisplayMetrics().density;
        }
        void release() {
            backdrop.discardDisplayList(); capsuleNode.discardDisplayList(); pillNode.discardDisplayList();
            prepared=false; lastCapture=0; lastFrame=0; x=Float.NaN; velocity=lift=0;
        }
        void update() {
            int w=c.bar.getWidth(), h=c.bar.getHeight();
            if (w<=0 || h<=0) return;
            long now=SystemClock.uptimeMillis();
            boolean save=c.saving(), modeChanged=save!=lastSaving;
            if (save) lift=0;
            if (modeChanged) velocity=0;
            lastSaving=save;
            float dt=lastFrame==0?0.016f:Math.min(0.035f,(now-lastFrame)/1000f);
            lastFrame=now;
            boolean resized=w!=width||h!=height;
            width=w;height=h;
            if (resized) {
                for (RenderNode n:new RenderNode[]{backdrop,capsuleNode,pillNode}) n.setPosition(0,0,w,h);
                prepared=false;
            }
            float margin=12*density;
            float bottom=Math.max(0,h-c.bar.getPaddingBottom()-3*density);
            capsule.set(margin,2*density,w-margin,bottom);
            if (capsule.width()<2 || capsule.height()<2) { prepared=false; return; }
            RectF tab=c.selectedRect();
            hasPill=tab!=null;
            boolean moving=false;
            if (hasPill) {
                float pw=Math.min(tab.width()-4*density,capsule.width()-6*density);
                pillWidth=Math.max(12*density,pw);
                float target=Float.isNaN(c.dragX)?tab.centerX():c.dragX;
                target=Math.max(capsule.left+pillWidth/2,Math.min(capsule.right-pillWidth/2,target));
                if (Float.isNaN(x)) x=target;
                if (save) {
                    x+=(target-x)*Math.min(1,dt*22);
                    if (Math.abs(x-target)<0.25f) x=target;
                    lift=0;
                } else {
                    velocity+=(260*(target-x)-27*velocity)*dt;
                    x+=velocity*dt;
                    lift+=((c.pressed?1:0)-lift)*Math.min(1,dt*18);
                    if (Math.abs(x-target)<0.25f&&Math.abs(velocity)<1) {x=target;velocity=0;}
                    if (!c.pressed&&lift<0.01f) lift=0;
                }
                float expansion=save?0:4*density*lift;
                float cy=capsule.centerY()-(save?0:3*density*lift);
                float ph=capsule.height()-6*density+expansion;
                pill.set(x-pillWidth/2-expansion,cy-ph/2,x+pillWidth/2+expansion,cy+ph/2);
                moving=Math.abs(x-target)>0.25f||velocity!=0||(!save&&Math.abs(lift-(c.pressed?1:0))>0.01);
            }
            boolean capture=!prepared||resized||modeChanged||now-lastCapture>=(save?66:32);
            if (capture) {
                c.capture(backdrop,w,h);
                recordWrapper(capsuleNode,w,h);
                recordWrapper(pillNode,w,h);
                lastCapture=now; prepared=true;
            }
            // Shader objects are retained; the effect snapshots updated uniforms.
            configure(capsuleShader,capsuleNode,capsule,save,false);
            if(hasPill) configure(pillShader,pillNode,pill,save,true);
            // While idle, rely on normal application pre-draw (e.g. scrolling).
            if(moving) c.bar.postInvalidateOnAnimation();
            else if(capture) c.bar.invalidate();
            // Avoid a perpetual invalidation when the scene is idle.
        }
        private void recordWrapper(RenderNode wrapper,int w,int h) {
            Canvas canvas=wrapper.beginRecording(w,h);
            try { canvas.drawRenderNode(backdrop); } finally { wrapper.endRecording(); }
        }
        private void configure(RuntimeShader shader,RenderNode node,RectF rect,boolean save,boolean selected) {
            shader.setFloatUniform("rect",rect.left,rect.top,rect.right,rect.bottom);
            shader.setFloatUniform("blur",save?5f:2f);
            shader.setFloatUniform("refraction",save?0f:(selected?5f:3.5f)*density);
            shader.setFloatUniform("dispersion",save?0f:1.1f*density);
            shader.setFloatUniform("tint",c.dark()?0.12f:0.16f);
            shader.setFloatUniform("dark",c.dark()?1f:0f);
            shader.setFloatUniform("selected",selected?1f:0f);
            node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"content"));
        }
        @Override public void draw(Canvas canvas) {
            if (c.failed || !prepared||!canvas.isHardwareAccelerated()) {
                paint.setColor(c.dark()?0xff202023:0xffeeeeef);
                canvas.drawRoundRect(capsule,capsule.height()/2,capsule.height()/2,paint);
                return;
            }
            try {
                canvas.drawRenderNode(capsuleNode);
                if(hasPill) canvas.drawRenderNode(pillNode);
            } catch (RuntimeException|LinkageError e) {c.fail(e);}
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter filter) {}
        @Override public int getOpacity() {return PixelFormat.TRANSLUCENT;}
    }
}
