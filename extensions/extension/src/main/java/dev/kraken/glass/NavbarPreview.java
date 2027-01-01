package dev.kraken.glass;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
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
    private NavbarVisuals.Snapshot nativeArt;
    private Bitmap accountAvatar;
    private final RenderNode scene=new RenderNode("PreviewScene"),base=new RenderNode("PreviewBase"),
        lens=new RenderNode("PreviewLens");
    private final RuntimeShader baseShader=new RuntimeShader(GlassShader.BAR_LAYER),
        pillShader=new RuntimeShader(GlassShader.PILL_LAYER),iconShader=new RuntimeShader(GlassShader.ICONS),
        glowShader=new RuntimeShader(GlassShader.GLOW);
    private final GlassController.Spring left=new GlassController.Spring(),right=new GlassController.Spring(),
        lift=new GlassController.Spring();
    private final RectF bar=new RectF(),pill=new RectF();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Paint glyphPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private Bitmap glyphBitmap;
    private BitmapShader glyphTexture;
    private int glyphKey;
    private boolean glyphReady;
    private int selected,hovered=-1;
    private boolean interacted;
    private float density,scale,ratio=1,dragX=Float.NaN;
    private int w,h,count=5;
    private long lastFrame,pulseElapsed=400;
    private boolean pressed,dragging;
    private float downX,dragAnchor;
    NavbarPreview(View host,boolean dark){
        this.host=host;this.dark=dark;
        refreshNativeArtwork();
        host.setClickable(true);
    }
    private void refreshNativeArtwork(){
        NavbarVisuals.Snapshot latest=GlassController.previewSnapshot;
        accountAvatar=latest!=null?latest.avatar:null;
        NavbarVisuals.Snapshot matching=latest!=null&&latest.dark==dark&&latest.valid()?latest:null;
        if(matching==nativeArt)return;
        nativeArt=matching;
        count=matching!=null?matching.tabs.length:5;
        selected=matching!=null&&!interacted?matching.selected:Math.max(0,Math.min(count-1,selected));
        glyphReady=false;
    }
    private int visualSelected(){return pressed&&hovered>=0?hovered:selected;}
    private void tick(){host.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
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
    private int dragTarget(float x,int current){
        if(current<0||current>=count)return nearest(x);
        int direction=x>=slot(current)?1:-1;
        for(int i=current+direction;i>=0&&i<count;i+=direction){
            if(!TabDragThreshold.crossed(x,slot(current),slot(i)))break;
            current=i;
        }
        return current;
    }
    boolean touch(MotionEvent event){
        if(bar.isEmpty())return false;
        float x=event.getX()/ratio,y=event.getY()/ratio;
        switch(event.getActionMasked()){
            case MotionEvent.ACTION_DOWN:
                if(!bar.contains(x,y)&&!pill.contains(x,y))return false;
                interacted=true;pressed=true;dragging=false;downX=x;
                hovered=nearest(x);dragAnchor=slot(hovered);dragX=dragAnchor;
                host.getParent().requestDisallowInterceptTouchEvent(true);break;
            case MotionEvent.ACTION_MOVE:
                if(!pressed)return false;
                if(KrakenSettings.slide()&&(dragging||Math.abs(x-downX)>3*density)){
                    dragging=true;dragX=clamp(dragAnchor+x-downX,bar.left,bar.right);
                    int next=dragTarget(dragX,hovered);if(next!=hovered){hovered=next;tick();}
                }break;
            case MotionEvent.ACTION_UP:
                if(!pressed)return false;
                selected=hovered>=0?hovered:nearest(x);pulseElapsed=0;if(!dragging)tick();
                pressed=false;dragging=false;dragX=Float.NaN;hovered=-1;
                host.getParent().requestDisallowInterceptTouchEvent(false);host.performClick();break;
            case MotionEvent.ACTION_CANCEL:
                pressed=false;dragging=false;dragX=Float.NaN;hovered=-1;pulseElapsed=400;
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
        refreshNativeArtwork();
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
        scene.setPosition(0,0,w,h);base.setPosition(0,0,w,h);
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

        prepareGlyphs(captured,sx,sy,cy);
        int saved=canvas.save();
        try{
            canvas.scale(ratio,ratio);
            canvas.drawRenderNode(base);canvas.drawRenderNode(lens);
            drawGlyphs(canvas,l,save);
        }finally{canvas.restoreToCount(saved);}
        if(pressed||lift.moving()||left.moving()||right.moving()||pulseElapsed<400)host.postInvalidateOnAnimation();
    }

    /** Cache only the isolated icon row, invalidating when its actual appearance changes. */
    private void prepareGlyphs(boolean captured,float sx,float sy,float cy){
        int active=visualSelected();
        int key=java.util.Objects.hash(w,h,count,active,cy,sx,sy,bar.left,bar.right,bar.height(),
            density,scale,KrakenSettings.iconSize(),KrakenSettings.iconLabels(),KrakenSettings.iconSpacing(),captured,
            NativeTabArt.revision,System.identityHashCode(nativeArt),System.identityHashCode(accountAvatar));
        if(glyphReady&&glyphKey==key)return;
        if(glyphBitmap==null||glyphBitmap.getWidth()!=w||glyphBitmap.getHeight()!=h){
            glyphBitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            glyphBitmap.setDensity(Bitmap.DENSITY_NONE);
        }else glyphBitmap.eraseColor(0);
        Canvas ic=new Canvas(glyphBitmap);
        for(int i=0;i<count;i++){
            float x=slot(i);
            NavbarVisuals.Tab current=captured?nativeArt.tabs[i]:null;
            // Account artwork always comes from the latest native account tab;
            // never reuse a selected-state cache from a different account.
            NavbarVisuals.Tab alternate=current!=null?NativeTabArt.variant(current.key,i==active):null;
            final NavbarVisuals.Tab tab=alternate!=null?alternate:current;
            if(tab!=null&&tab.hasArtwork()){
                float ax=current.artwork.width>0&&tab.artwork.width>0?sx*current.artwork.width/tab.artwork.width:sx;
                float ay=current.artwork.height>0&&tab.artwork.height>0?sy*current.artwork.height/tab.artwork.height:sy;
                int saved=ic.save();
                try{
                    ic.translate(x,cy);ic.scale(ax,ay);
                    NavbarVisuals.drawArtwork(ic,tab.artwork,0,0,KrakenSettings.iconLabels(),
                        KrakenSettings.iconSize()/100f,artCanvas->artCanvas.drawBitmap(tab.bitmap,0,0,glyphPaint));
                }finally{ic.restoreToCount(saved);}
                if(!hasRenderedIcon(x,cy,tab,ay))fallbackIcon(ic,i,x,cy);
            }else fallbackIcon(ic,i,x,cy);
        }
        glyphTexture=new BitmapShader(glyphBitmap,Shader.TileMode.DECAL,Shader.TileMode.DECAL);
        glyphKey=key;glyphReady=true;
    }
    private boolean hasRenderedIcon(float x,float cy,NavbarVisuals.Tab tab,float sy){
        NavbarVisuals.Artwork a=tab.artwork;
        float size=KrakenSettings.iconSize()/100f;
        float centerY=cy;
        if(KrakenSettings.iconLabels()){
            float shift=Math.min(0f,a.cut-(a.cy+(a.iconBottom-a.cy)*size));
            centerY+=(a.cy-a.height*.5f+shift)*sy;
        }
        float radius=Math.max(4,Math.min(12*density*scale*size,
            Math.abs(a.iconBottom-a.iconTop)*sy*.5f*size));
        int x0=Math.max(0,(int)Math.floor(x-radius)),x1=Math.min(w,(int)Math.ceil(x+radius));
        int y0=Math.max(0,(int)Math.floor(centerY-radius)),y1=Math.min(h,(int)Math.ceil(centerY+radius));
        if(x1<=x0||y1<=y0)return false;
        int[] pixels=new int[(x1-x0)*(y1-y0)];
        glyphBitmap.getPixels(pixels,0,x1-x0,x0,y0,x1-x0,y1-y0);
        int ink=0;for(int pixel:pixels)if((pixel>>>24)>=32&&++ink>=4)return true;
        return false;
    }

    /** Apply the same icon optics directly to owned pixels, not a nested display list. */
    private void drawGlyphs(Canvas canvas,float l,boolean save){
        glyphPaint.setShader(null);
        try{
            NavbarVisuals.iconUniforms(iconShader,pill,l,dark,save);
            iconShader.setInputShader("scene",glyphTexture);
            Shader effect=iconShader;
            if(KrakenSettings.glow()){
                glowShader.setFloatUniform("halo",NavbarVisuals.halo(density,dark));
                glowShader.setFloatUniform("strength",NavbarVisuals.glowStrength(dark));
                glowShader.setInputShader("scene",iconShader);
                effect=glowShader;
            }
            glyphPaint.setShader(effect);
            canvas.drawRect(0,0,w,h,glyphPaint);
        }catch(RuntimeException|LinkageError ignored){
            // Prefer visible icons over losing the entire foreground on a
            // device that cannot compose runtime shaders in the preview.
            glyphPaint.setShader(null);
            canvas.drawBitmap(glyphBitmap,0,0,glyphPaint);
        }finally{glyphPaint.setShader(null);}
    }

    /** First-run/disabled/unsupported-native fallback. */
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
        boolean active=i==visualSelected();
        int iconColor=dark?0xfffafafa:0xff151515,cutColor=dark?0xff151515:0xfffafafa;
        switch(i%5){
            case 0:
                p.moveTo(-11,-2);p.lineTo(0,-11);p.lineTo(11,-2);p.lineTo(8,-2);
                p.lineTo(8,10);p.lineTo(2.5f,10);p.lineTo(2.5f,3);p.lineTo(-2.5f,3);
                p.lineTo(-2.5f,10);p.lineTo(-8,10);p.lineTo(-8,-2);p.close();
                if(active)paint.setStyle(Paint.Style.FILL);c.drawPath(p,paint);break;
            case 1:
                if(active)paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(-10,-11,10,11,5,5,paint);
                p.moveTo(-3,-5);p.lineTo(5,0);p.lineTo(-3,5);p.close();paint.setStyle(Paint.Style.FILL);
                paint.setColor(active?cutColor:iconColor);c.drawPath(p,paint);break;
            case 2:
                c.drawLine(-7,-10,7,-10,paint);if(active)paint.setStyle(Paint.Style.FILL);
                c.drawRoundRect(-11,-6,11,10,1.5f,1.5f,paint);
                p.moveTo(-3,-3);p.lineTo(5,2);p.lineTo(-3,7);p.close();paint.setStyle(Paint.Style.FILL);
                paint.setColor(active?cutColor:iconColor);c.drawPath(p,paint);break;
            case 3:
                p.moveTo(-9,6);p.cubicTo(-5,1,-8,-9,0,-9);p.cubicTo(8,-9,5,1,9,6);p.close();
                if(active)paint.setStyle(Paint.Style.FILL);
                c.drawPath(p,paint);c.drawArc(-3,6,3,11,0,180,false,paint);break;
            default:
                if(accountAvatar!=null&&!accountAvatar.isRecycled()){
                    int clip=c.save();Path circle=new Path();circle.addCircle(0,0,11,Path.Direction.CW);c.clipPath(circle);
                    paint.setStyle(Paint.Style.FILL);paint.setFilterBitmap(true);
                    c.drawBitmap(accountAvatar,null,new RectF(-11,-11,11,11),paint);c.restoreToCount(clip);
                    if(active){paint.setStyle(Paint.Style.STROKE);paint.setColor(iconColor);c.drawCircle(0,0,11.4f,paint);}
                }else{
                    c.drawCircle(0,0,11,paint);paint.setStyle(Paint.Style.FILL);
                    c.drawCircle(0,-4,3.5f,paint);c.drawRoundRect(-6,1,6,8,4,4,paint);
                }break;
        }
        c.restoreToCount(saved);
        if(labels){
            paint.setColor(iconColor);paint.setStyle(Paint.Style.FILL);paint.setTextAlign(Paint.Align.CENTER);paint.setTextSize(9.5f*unit);
            c.drawText(NAMES[i%5],x,y+12*unit,paint);
        }
        paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
    }
}
