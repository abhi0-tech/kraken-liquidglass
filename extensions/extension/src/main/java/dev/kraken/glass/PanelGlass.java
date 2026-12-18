package dev.kraken.glass;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Bitmap;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.PixelCopy;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.ViewTreeObserver;
import android.widget.PopupWindow;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** In-process menu backgrounds only. Native layout, content, input and dismissal stay intact. */
final class PanelGlass extends Drawable implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    private static final WeakHashMap<View,Long> scans=new WeakHashMap<>();
    private static final WeakHashMap<View,WeakReference<View>> visibleSheets=new WeakHashMap<>();
    private static final String[] SHEETS={"design_bottom_sheet","bottom_sheet_container",
        "bottom_sheet_modal_container_contents","rounded_corners_bottom_sheet","share_panel",
        "share_panel_container","unified_share_panel","player_settings_menu","bottom_sheet_contents"};
    private final WeakReference<View> target;
    private final Frame frame;
    private final Drawable original;
    private final RenderNode node=new RenderNode("KrakenPanel"), scene=new RenderNode("KrakenPanelScene");
    private final RuntimeShader shader=new RuntimeShader(GlassShader.PANEL);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] a=new int[2],b=new int[2];
    private final float density;
    private final boolean dark;
    private boolean failed,ready;
    private ViewTreeObserver observer;
    private int lastX,lastY,lastW,lastH,stable;
    private int width,height,pad;
    private static final WeakHashMap<View,Backdrop> backdrops=new WeakHashMap<>();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final class Frame {
        final Bitmap bitmap; final int x,y,w,h;
        Frame(Bitmap b,int x,int y,int w,int h){bitmap=b;this.x=x;this.y=y;this.w=w;this.h=h;}
    }
    // Never draw the host view tree into a second canvas. PixelCopy captures the
    // composed window asynchronously; freeze the last clean frame during a modal.
    private static final class Backdrop implements ViewTreeObserver.OnPreDrawListener {
        final WeakReference<Window> window; final WeakReference<View> root;
        Frame clean; boolean pending; long last; WeakReference<View> external=new WeakReference<>(null);
        Backdrop(Window w,View v){window=new WeakReference<>(w);root=new WeakReference<>(v);}
        boolean blocked(View v){
            View e=external.get();
            return (e!=null&&e.isAttachedToWindow()&&e.isShown())||inspect(v)||!v.hasWindowFocus();
        }
        @Override public boolean onPreDraw(){
            View v=root.get();Window w=window.get();
            if(v==null||w==null||!enabled()||pending||v.getWidth()<80||v.getHeight()<80)return true;
            long now=SystemClock.uptimeMillis();
            if(blocked(v)||now-last<450)return true;
            last=now;int[] xy=new int[2];v.getLocationOnScreen(xy);
            int vw=v.getWidth(),vh=v.getHeight();
            Bitmap bitmap=Bitmap.createBitmap(Math.max(1,vw/3),Math.max(1,vh/3),Bitmap.Config.ARGB_8888);
            pending=true;
            try{
                PixelCopy.request(w,bitmap,result->{
                    pending=false;View target=root.get();
                    if(result==PixelCopy.SUCCESS&&target!=null&&enabled()&&!blocked(target)
                       &&target.getWidth()==vw&&target.getHeight()==vh)
                        clean=new Frame(bitmap,xy[0],xy[1],vw,vh);
                    else bitmap.recycle();
                },MAIN);
            }catch(RuntimeException e){pending=false;bitmap.recycle();}
            return true;
        }
    }
    static void resumed(Activity a){
        activity=new WeakReference<>(a);
        Window w=a.getWindow();if(w==null)return;
        View v=w.getDecorView();if(backdrops.containsKey(v))return;
        Backdrop b=new Backdrop(w,v);backdrops.put(v,b);
        v.getViewTreeObserver().addOnPreDrawListener(b);
    }
    static void watch(Context context){Activity a=owner(context);if(a!=null)resumed(a);}
    private static void freeze(View host,View external){
        Backdrop b=backdrops.get(host);if(b!=null)b.external=new WeakReference<>(external);
    }
    private static boolean enabled(){return KrakenSettings.enabled()&&KrakenSettings.panels();}
    private static Activity owner(Context c){
        for(int i=0;i<12&&c instanceof ContextWrapper;i++){
            if(c instanceof Activity)return (Activity)c;
            Context next=((ContextWrapper)c).getBaseContext();if(next==c)break;c=next;
        }
        return activity.get();
    }
    static void shown(Object popup){
        if(!enabled())return;
        try{
            if(popup instanceof Dialog){
                Dialog dialog=(Dialog)popup;Window w=dialog.getWindow();if(w==null)return;
                View decor=w.getDecorView();Activity a=owner(dialog.getContext());if(a==null)return;
                resumed(a);View backdrop=a.getWindow().getDecorView();freeze(backdrop,decor);
                decor.post(()->{try{
                    if(!dialog.isShowing()||!enabled())return;
                    View sheet=findSheet(decor);
                    if(sheet!=null){install(sheet,backdrop);return;}
                    View content=decor.findViewById(android.R.id.content);
                    // Do not recolor fullscreen dialogs, permission activities, or web pages.
                    if(content==null||decor.getHeight()>backdrop.getHeight()*0.90f)return;
                    install(content,backdrop);
                }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Dialog glass fallback",e);}});
            }else if(popup instanceof PopupWindow){
                PopupWindow p=(PopupWindow)popup;View content=p.getContentView();if(content==null)return;
                Activity a=owner(content.getContext());if(a==null)return;
                resumed(a);freeze(a.getWindow().getDecorView(),content);
                content.post(()->{try{
                    if(p.isShowing())install(content,a.getWindow().getDecorView());
                }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Popup glass fallback",e);}});
            }
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel hook unavailable",e);}
    }
    static boolean inspect(View root){
        if(root==null)return false;
        long now=SystemClock.uptimeMillis();Long prev=scans.get(root);
        WeakReference<View> ref=visibleSheets.get(root);View sheet=ref==null?null:ref.get();
        if(prev==null||now-prev>=90||sheet!=null&&!sheet.isShown()){
            scans.put(root,now);sheet=findSheet(root);visibleSheets.put(root,new WeakReference<>(sheet));
            if(sheet!=null&&enabled()&&!(sheet.getBackground() instanceof PanelGlass)){
                View candidate=sheet;candidate.post(()->{if(candidate.isShown())install(candidate,root);});
            }
        }
        return sheet!=null&&sheet.isShown()&&sheet.isAttachedToWindow();
    }
    private static View findSheet(View root){
        for(String name:SHEETS){
            int id=root.getResources().getIdentifier(name,"id",root.getContext().getPackageName());
            if(id==0)continue;
            View v=root.findViewById(id);
            if(v instanceof ViewGroup&&v.isShown()&&v.getAlpha()>0.05f&&v.getGlobalVisibleRect(new Rect())&&v.getHeight()>48*v.getResources().getDisplayMetrics().density
                &&v.getHeight()<root.getHeight()*0.92f&&v.getWidth()>root.getWidth()*0.35f
                &&(v.getBackground()!=null||name.equals("design_bottom_sheet")))return v;
        }
        return null;
    }
    private static boolean install(View v,View host){
        if(!enabled()||v==host||!v.isAttachedToWindow()||!v.isHardwareAccelerated()||v.getWidth()<80||v.getHeight()<48)return false;
        if(v.getBackground() instanceof PanelGlass)return true;
        Backdrop capture=backdrops.get(host);Frame frame=capture==null?null:capture.clean;
        if(frame==null||frame.w!=host.getWidth()||frame.h!=host.getHeight())return false;
        if(v.getWidth()<=0||v.getHeight()>host.getHeight()*0.94f)return false;
        try{
            int l=v.getPaddingLeft(),t=v.getPaddingTop(),r=v.getPaddingRight(),b=v.getPaddingBottom();
            for(ViewParent p=v.getParent();p instanceof View;p=p.getParent())
                if(((View)p).getBackground() instanceof PanelGlass)return true;
            PanelGlass panel=new PanelGlass(v,frame);
            v.setBackground(panel);v.setPadding(l,t,r,b);
            panel.bind(v);Log.i("KrakenGlass","Menu glass "+v.getWidth()+"x"+v.getHeight()+" uses frozen window frame");return true;
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel shader unavailable",e);return false;}
    }
    private PanelGlass(View v,Frame frame){
        target=new WeakReference<>(v);this.frame=frame;original=v.getBackground();
        paint.setFilterBitmap(true);
        density=v.getResources().getDisplayMetrics().density;
        dark=(v.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    private void restore(View v){
        unbind(v);
        if(v!=null&&v.getBackground()==this)v.post(()->{
            if(v.getBackground()!=this)return;
            int l=v.getPaddingLeft(),t=v.getPaddingTop(),r=v.getPaddingRight(),b=v.getPaddingBottom();
            v.setBackground(original);v.setPadding(l,t,r,b);
        });
    }
    private void fallback(Canvas canvas){
        if(original!=null){original.setBounds(getBounds());original.draw(canvas);}
        else{paint.setColor(dark?0xff262629:0xfff5f5f7);canvas.drawRoundRect(new RectF(getBounds()),20*density,20*density,paint);}
    }
    private void bind(View v){
        observer=v.getViewTreeObserver();observer.addOnPreDrawListener(this);
        v.addOnAttachStateChangeListener(this);v.postInvalidateOnAnimation();
    }
    private void unbind(View v){
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=null;if(v!=null)v.removeOnAttachStateChangeListener(this);
    }
    @Override public void onViewAttachedToWindow(View v){}
    @Override public void onViewDetachedFromWindow(View v){restore(v);}
    @Override public boolean onPreDraw(){
        View v=target.get();
        if(v==null||!enabled()||failed){restore(v);return true;}
        if(v.getBackground()!=this){unbind(v);return true;}
        if(!v.isShown()||!v.isAttachedToWindow()){restore(v);return true;}
        try{
            int w=v.getWidth(),h=v.getHeight();if(w<=0||h<=0)return true;
            v.getLocationOnScreen(a);int x=a[0],y=a[1];
            if(x!=lastX||y!=lastY||w!=lastW||h!=lastH){stable=0;lastX=x;lastY=y;lastW=w;lastH=h;}
            else stable++;
            // Keep a valid previous image through the native slide-in animation. Never
            // traverse another view tree from Drawable.draw or change a window background.
            if(stable<2&&ready&&w==width&&h==height){v.postInvalidateDelayed(48);return true;}
            if(!ready||w!=width||h!=height||x!=b[0]||y!=b[1]){
                b[0]=x;b[1]=y;
                width=w;height=h;pad=Math.round(48*density);
                int rw=w+2*pad,rh=h+2*pad;
                scene.setPosition(0,0,rw,rh);node.setPosition(0,0,rw,rh);
                Canvas rec=scene.beginRecording(rw,rh);
                try{
                    rec.drawColor(dark?0xff242428:0xffededf0);
                    float left=frame.x-x+pad,top=frame.y-y+pad;
                    rec.drawBitmap(frame.bitmap,null,new RectF(left,top,left+frame.w,top+frame.h),paint);
                }finally{scene.endRecording();}
                Canvas out=node.beginRecording(rw,rh);
                try{out.drawRenderNode(scene);}finally{node.endRecording();}
                shader.setFloatUniform("size",w,h);shader.setFloatUniform("density",density);
                shader.setFloatUniform("radius",Math.min(24*density,h*0.5f));
                shader.setFloatUniform("dark",dark?1:0);shader.setFloatUniform("pad",pad);
                shader.setFloatUniform("strengthScale",KrakenSettings.menuStrength()/100f);
                shader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1:0);
                shader.setFloatUniform("frost",0);
                RenderEffect effect=RenderEffect.createRuntimeShaderEffect(shader,"scene");
                float blur=KrakenSettings.menuBlur()*density;
                if(blur>0)effect=RenderEffect.createChainEffect(effect,RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP));
                node.setRenderEffect(effect);ready=true;v.invalidate();
            }

        }catch(RuntimeException|LinkageError e){failed=true;restore(v);Log.w("KrakenGlass","Panel preparation failed",e);}
        return true;
    }
    @Override public void draw(Canvas canvas){
        if(!ready||failed||!canvas.isHardwareAccelerated()){fallback(canvas);return;}
        int count=canvas.save();try{
            canvas.translate(getBounds().left-pad,getBounds().top-pad);canvas.drawRenderNode(node);
        }catch(RuntimeException|LinkageError e){failed=true;}
        finally{canvas.restoreToCount(count);}
        if(failed)fallback(canvas);
    }
    @Override public void setAlpha(int a){}
    @Override public void setColorFilter(ColorFilter f){}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
