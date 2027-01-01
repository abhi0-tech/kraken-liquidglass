package dev.kraken.glass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

/** Local, interactive sample scene using the same three optical layers as GlassOverlay. */
final class NavbarPreview {
    private static final String[] NAMES={"Home","Shorts","Subscriptions","Notifications","You"};
    private final View host;
    private final boolean dark;
    private final NavbarVisuals.Snapshot nativeArt;
    private final RenderNode scene=new RenderNode("PreviewScene"),base=new RenderNode("PreviewBase"),
        lens=new RenderNode("PreviewLens"),glyphs=new RenderNode("PreviewGlyphs");
    private final RuntimeShader baseShader=new RuntimeShader(GlassShader.BAR_LAYER),
        pillShader=new RuntimeShader(GlassShader.PILL_LAYER),iconShader=new RuntimeShader(GlassShader.ICONS),
        glowShader=new RuntimeShader(GlassShader.GLOW);
    private final GlassController.Spring left=new GlassController.Spring(),right=new GlassController.Spring(),
        lift=new GlassController.Spring();
    private final RectF bar=new RectF(),pill=new RectF();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private int selected;
    private float density,scale,ratio=1,dragX=Float.NaN;
    private int w,h,count=5;
    private long lastFrame,pulseElapsed=400;
    private boolean pressed,dragging;
    private float downX;
    NavbarPreview(View host,boolean dark){
        this.host=host;this.dark=dark;
        NavbarVisuals.Snapshot snapshot=GlassController.previewSnapshot;
        nativeArt=snapshot!=null&&snapshot.dark==dark&&snapshot.valid()?snapshot:null;
        if(nativeArt!=null){count=nativeArt.tabs.length;selected=nativeArt.selected;}
        host.setClickable(true);
    }
    void changed(String key){
        if("strength".equals(key)||"chromatic".equals(key)||"pill_enlarge".equals(key))
            pulseElapsed=0;
    }
    private static float clamp(float v,float min,float max){return Math.max(min,Math.min(max,v));}
    private float slot(int index){return NavbarVisuals.slotCenter(bar,density,scale,count,index);}
    private int nearest(float x){
        int index=0;float best=Float.MAX_VALUE;
        for(int i=0;i<count;i++){float d=Math.abs(slot(i)-x);if(d<best){best=d;index=i;}}
        return index;
    }
    boolean touch(MotionEvent event){
        if(bar.isEmpty())return false;
        float x=event.getX()/ratio,y=event.getY()/ratio;
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                if(!bar.contains(x,y)&&!pill.contains(x,y))return false;
                pressed=true;dragging=false;downX=x;dragX=Float.NaN;
                host.getParent().requestDisallowInterceptTouchEvent(true);break;
            case MotionEvent.ACTION_MOVE:
                if(!pressed)return false;
                if(KrakenSettings.slide()&&(dragging||Math.abs(x-downX)>3*density)){
                    dragging=true;dragX=clamp(x,bar.left,bar.right);
                }break;
            case MotionEvent.ACTION_UP:
                if(!pressed)return false;
                selected=nearest(dragging?dragX:x);pulseElapsed=0;
                pressed=false;dragging=false;dragX=Float.NaN;
                host.getParent().requestDisallowInterceptTouchEvent(false);host.performClick();break;
            case MotionEvent.ACTION_CANCEL:
                pressed=false;dragging=false;dragX=Float.NaN;pulseElapsed=400;
                host.getParent().requestDisallowInterceptTouchEvent(false);break;
            default:return pressed;
        }
        host.postInvalidateOnAnimation();return true;
    }
    void draw(Canvas canvas,Bitmap backdrop){
        if(!canvas.isHardwareAccelerated()||host.getWidth()<2||host.getHeight()<2)return;
        // Render in the real navbar's physical pixel coordinate system, then
        // fit the result into the settings card. Pixel blur and dispersion keep
        // precisely the same relative size on devices with different densities.
        boolean captured=nativeArt!=null&&nativeArt.valid();
        float screen=captured?nativeArt.screenWidth:host.getResources().getDisplayMetrics().widthPixels;
        density=captured?nativeArt.density:host.getResources().getDisplayMetrics().density;
        int newW=Math.max(1,Math.round(screen));
        ratio=host.getWidth()/(float)newW;
        int newH=Math.max(1,Math.round(host.getHeight()/ratio));
        boolean resized=w!=newW||h!=newH;
        w=newW;h=newH;
        scale=KrakenSettings.size()/100f;
        float widthScale=KrakenSettings.width()/100f;
        float sx=captured?scale/nativeArt.scale*widthScale/nativeArt.widthScale:1f;
        float sy=captured?scale/nativeArt.scale:1f;
        float bw=captured?nativeArt.width*sx:w*scale*widthScale;
        float bh=captured?nativeArt.height*sy:68*density*scale;
        // Keep the full enlarged lens inside the preview rather than cropping it
        // off at the rounded card's bottom. The navbar's gap is still respected.
        float bottom=Math.max(0,KrakenSettings.gap()*density+(captured?nativeArt.bottomInset:0));
        float cy=h-bottom-bh*.5f;
        bar.set((w-bw)/2,cy-bh/2,(w+bw)/2,cy+bh/2);
        PowerManager power=(PowerManager)host.getContext().getSystemService(android.content.Context.POWER_SERVICE);
        boolean save=power!=null&&power.isPowerSaveMode();

        long now=SystemClock.uptimeMillis();
        float dt=lastFrame==0||now-lastFrame>50?1f/60f:Math.max(0f,Math.min(.024f,(now-lastFrame)/1000f));
        lastFrame=now;
        pulseElapsed=Math.min(400,pulseElapsed+Math.min(20L,Math.round(dt*1000)));
        float release=clamp((pulseElapsed-140f)/260f,0,1);
        float envelope=pulseElapsed<400?1-release*release*(3-2*release):0;
        float liftTarget=save?0:(pressed?1:envelope);
        if(liftTarget>.5f)lift.step(liftTarget,650,44,dt);else lift.step(liftTarget,300,30,dt);
        float l=clamp(lift.value,0,1.18f);
        float innerPadding=2*density*scale,pillHeight=bh-2*innerPadding;
        float pw=NavbarVisuals.pillWidth(bar,density,scale,count);
        float center=clamp(Float.isNaN(dragX)?slot(Math.min(count-1,selected)):dragX,bar.left+innerPadding,bar.right-innerPadding);
        float halfRest=pw/2*.95f;
        if(resized||Float.isNaN(left.value)){left.snap(center);right.snap(halfRest);}
        if(save)left.snap(center);
        else if(dragging)left.step(center,1600,72,dt);
        else left.step(center,650,44,dt);
        float stretch=Math.min(.07f,Math.abs(left.velocity)/Math.max(1f,bw*2.2f))*Math.min(1f,l+.35f);
        float growth=Math.min(1f,l);growth=growth*growth*(3-2*growth);
        float enlarge=KrakenSettings.pillEnlarge()/100f;
        float targetHalf=halfRest*(1+.22f*(enlarge/1.3f)*growth)*(1+stretch);
        if(save)right.snap(targetHalf);else right.step(targetHalf,520,42,dt);
        float half=Math.min(Math.max(1f,right.value),bw/2);
        float middle=clamp(left.value,half*.35f,w-half*.35f);
        float room=Math.max(pillHeight*.5f,h-cy);
        float restHeight=pillHeight*.95f,lensHeight=Math.min(pw*1.15f,pillHeight*enlarge);
        float renderedHeight=Math.min(2*room,(restHeight+(lensHeight-restHeight)*growth)*(1-stretch*.35f));
        pill.set(middle-half,cy-renderedHeight/2,middle+half,cy+renderedHeight/2);

        // Record only the small preview card, never the settings window or feed.
        scene.setPosition(0,0,w,h);base.setPosition(0,0,w,h);glyphs.setPosition(0,0,w,h);
        Canvas sc=scene.beginRecording(w,h);
        try{sc.drawBitmap(backdrop,null,new RectF(0,0,w,h),paint);}finally{scene.endRecording();}
        float blur=KrakenSettings.blur()?KrakenSettings.blurAmount():0;
        scene.setRenderEffect(blur>0?RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP):null);
        Canvas bc=base.beginRecording(w,h);
        try{bc.drawRenderNode(scene);}finally{base.endRecording();}
        NavbarVisuals.baseUniforms(baseShader,bar,dark,save);
        base.setRenderEffect(RenderEffect.createRuntimeShaderEffect(baseShader,"scene"));

        int px=(int)Math.floor(pill.left)-3,py=(int)Math.floor(pill.top)-3;
        int lw=Math.max(1,(int)Math.ceil(pill.right)-px+3),lh=Math.max(1,(int)Math.ceil(pill.bottom)-py+3);
        lens.setPosition(px,py,px+lw,py+lh);
        Canvas pc=lens.beginRecording(lw,lh);
        try{pc.translate(-px,-py);pc.drawRenderNode(scene);pc.drawRenderNode(base);}finally{lens.endRecording();}
        NavbarVisuals.pillUniforms(pillShader,pill,bar,px,py,l,dark,save);
        lens.setRenderEffect(RenderEffect.createRuntimeShaderEffect(pillShader,"scene"));

        Canvas ic=glyphs.beginRecording(w,h);
        try{
            for(int i=0;i<count;i++){
                float x=slot(i);
                if(captured){
                    NavbarVisuals.Tab artwork=nativeArt.tabs[i];
                    int saved=ic.save();
                    ic.translate(x,cy);ic.scale(sx,sy);
                    NavbarVisuals.drawArtwork(ic,artwork.artwork,0,0,KrakenSettings.iconLabels(),
                        KrakenSettings.iconSize()/100f,artCanvas->artCanvas.drawRenderNode(artwork.node));
                    ic.restoreToCount(saved);
                }else fallbackIcon(ic,i,x,cy);
            }
        }finally{glyphs.endRecording();}
        NavbarVisuals.iconUniforms(iconShader,pill,l,dark,save);
        RenderEffect iconFx=RenderEffect.createRuntimeShaderEffect(iconShader,"scene");
        if(KrakenSettings.glow()){
            glowShader.setFloatUniform("halo",NavbarVisuals.halo(density,dark));
            glowShader.setFloatUniform("strength",NavbarVisuals.glowStrength(dark));
            iconFx=RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(glowShader,"scene"),iconFx);
        }
        glyphs.setRenderEffect(iconFx);
        int saved=canvas.save();
        try{
            canvas.scale(ratio,ratio);
            canvas.drawRenderNode(base);canvas.drawRenderNode(lens);canvas.drawRenderNode(glyphs);
        }finally{canvas.restoreToCount(saved);}
        if(pressed||lift.moving()||left.moving()||right.moving()||pulseElapsed<400)host.postInvalidateOnAnimation();
    }

    /** First-run/disabled fallback. Real native artwork replaces it when available. */
    private void fallbackIcon(Canvas c,int i,float x,float y){
        boolean labels=KrakenSettings.iconLabels();
        float unit=density*scale,sz=unit*KrakenSettings.iconSize()/100f;
        int saved=c.save();
        c.translate(x,y-(labels?7*unit:0));c.scale(sz,sz);
        paint.reset();paint.setAntiAlias(true);
        paint.setColor(dark?0xfffafafa:0xff151515);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.9f);
        paint.setStrokeJoin(Paint.Join.ROUND);paint.setStrokeCap(Paint.Cap.ROUND);
        Path p=new Path();
        switch(i%5){
            case 0:
                p.moveTo(-11,-2);p.lineTo(0,-11);p.lineTo(11,-2);p.lineTo(8,-2);
                p.lineTo(8,10);p.lineTo(2.5f,10);p.lineTo(2.5f,3);p.lineTo(-2.5f,3);
                p.lineTo(-2.5f,10);p.lineTo(-8,10);p.lineTo(-8,-2);p.close();
                if(i==selected)paint.setStyle(Paint.Style.FILL);c.drawPath(p,paint);break;
            case 1:
                c.drawRoundRect(-10,-11,10,11,5,5,paint);
                p.moveTo(-3,-5);p.lineTo(5,0);p.lineTo(-3,5);p.close();paint.setStyle(Paint.Style.FILL);c.drawPath(p,paint);break;
            case 2:
                c.drawLine(-7,-10,7,-10,paint);c.drawRoundRect(-11,-6,11,10,1.5f,1.5f,paint);
                p.moveTo(-3,-3);p.lineTo(5,2);p.lineTo(-3,7);p.close();paint.setStyle(Paint.Style.FILL);c.drawPath(p,paint);break;
            case 3:
                p.moveTo(-9,6);p.cubicTo(-5,1,-8,-9,0,-9);p.cubicTo(8,-9,5,1,9,6);p.close();
                c.drawPath(p,paint);c.drawArc(-3,6,3,11,0,180,false,paint);break;
            default:
                c.drawCircle(0,0,11,paint);paint.setStyle(Paint.Style.FILL);
                c.drawCircle(0,-4,3.5f,paint);c.drawRoundRect(-6,1,6,8,4,4,paint);break;
        }
        c.restoreToCount(saved);
        if(labels){
            paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(9.5f*unit);
            c.drawText(NAMES[i%5],x,y+12*unit,paint);
        }
        paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
    }
}
