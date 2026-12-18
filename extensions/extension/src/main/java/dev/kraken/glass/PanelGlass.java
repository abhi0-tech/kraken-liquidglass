package dev.kraken.glass;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.BitmapShader;
import android.graphics.Matrix;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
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
final class PanelGlass implements ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    private static final WeakHashMap<View,Long> scans=new WeakHashMap<>();
    private static final WeakHashMap<View,WeakReference<View>> visibleSheets=new WeakHashMap<>();
    private static final WeakHashMap<View,PanelGlass> installed=new WeakHashMap<>();
    private static final String[] SHEETS={"design_bottom_sheet","bottom_sheet_container",
        "bottom_sheet_modal_container_contents","rounded_corners_bottom_sheet","share_panel",
        "share_panel_container","unified_share_panel","player_settings_menu","bottom_sheet_contents"};
    private final WeakReference<View> target;
    private final Frame frame;
    private final RuntimeShader shader=new RuntimeShader(GlassShader.PANEL_COMPOSITE);
    private final BitmapShader backdrop;
    private final Matrix matrix=new Matrix();
    private final int[] xy=new int[2];
    private final float density;
    private final boolean dark;
    private ViewTreeObserver observer;
    private int lastX=Integer.MIN_VALUE,lastY,lastW,lastH;
    private static final WeakHashMap<View,Backdrop> backdrops=new WeakHashMap<>();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static final class Frame {
        final Bitmap bitmap; final int x,y,w,h;
        private Bitmap softened; private int cachedRadius=-1;
        Bitmap blurred(float pixels){
            if(pixels<=0)return bitmap;
            int radius=Math.max(1,(int)Math.floor(pixels*bitmap.getWidth()/w));
            if(radius==cachedRadius&&softened!=null)return softened;
            cachedRadius=radius;
            // Three separable box passes approximate a Gaussian without repeated
            // displaced copies of sharp thumbnail text. Computed once per sheet.
            int bw=bitmap.getWidth(),bh=bitmap.getHeight();
            int[] a=new int[bw*bh],b=new int[a.length];
            bitmap.getPixels(a,0,bw,0,0,bw,bh);
            for(int i=0;i<3;i++){box(a,b,bw,bh,radius,true);box(b,a,bw,bh,radius,false);}
            softened=Bitmap.createBitmap(a,bw,bh,Bitmap.Config.ARGB_8888);
            return softened;
        }
        private static void box(int[] src,int[] dst,int w,int h,int r,boolean horizontal){
            int len=horizontal?w:h,lines=horizontal?h:w,step=horizontal?1:w;
            int count=2*r+1;
            for(int line=0;line<lines;line++){
                int start=horizontal?line*w:line,red=0,green=0,blue=0;
                for(int i=-r;i<=r;i++){
                    int c=src[start+Math.max(0,Math.min(len-1,i))*step];
                    red+=(c>>16)&255;green+=(c>>8)&255;blue+=c&255;
                }
                for(int i=0;i<len;i++){
                    dst[start+i*step]=0xff000000|((red/count)<<16)|((green/count)<<8)|(blue/count);
                    int remove=src[start+Math.max(0,i-r)*step],add=src[start+Math.min(len-1,i+r+1)*step];
                    red+=((add>>16)&255)-((remove>>16)&255);
                    green+=((add>>8)&255)-((remove>>8)&255);
                    blue+=(add&255)-(remove&255);
                }
            }
        }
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
            if(blocked(v)||now-last<320)return true;
            last=now;int[] xy=new int[2];v.getLocationOnScreen(xy);
            int vw=v.getWidth(),vh=v.getHeight();
            Bitmap bitmap=Bitmap.createBitmap(Math.max(1,vw/2),Math.max(1,vh/2),Bitmap.Config.ARGB_8888);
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
                watchPopup(decor,backdrop,()->dialog.isShowing(),true,w);
            }else if(popup instanceof PopupWindow){
                PopupWindow p=(PopupWindow)popup;View content=p.getContentView();if(content==null)return;
                Activity a=owner(content.getContext());if(a==null)return;
                resumed(a);freeze(a.getWindow().getDecorView(),content);
                watchPopup(content,a.getWindow().getDecorView(),()->p.isShowing(),false,null);
            }
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel hook unavailable",e);}
    }
    // Show hooks sometimes run before the sheet has measured. Observe only
    // until a bounded native surface is available; remove the observer afterwards.
    private static void watchPopup(View decor,View host,java.util.function.BooleanSupplier showing,boolean dialog,Window window){
        decor.post(()->{
            ViewTreeObserver observer=decor.getViewTreeObserver();
            if(!observer.isAlive())return;
            observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
                int attempts;
                @Override public boolean onPreDraw(){
                    boolean done=false;
                    try{
                        if(!showing.getAsBoolean()||!enabled()||++attempts>45)done=true;
                        else{
                            View sheet=findSheet(decor);
                            if(sheet==null&&(!dialog||decor.getHeight()<host.getHeight()*0.90f))
                                sheet=dialog?decor.findViewById(android.R.id.content):decor;
                            if(sheet!=null){done=install(sheet,host);if(done&&window!=null)window.setDimAmount(0.20f);}
                        }
                    }catch(RuntimeException|LinkageError e){done=true;Log.w("KrakenGlass","Popup surface fallback",e);}
                    if(done&&observer.isAlive())observer.removeOnPreDrawListener(this);
                    return true;
                }
            });
            decor.invalidate();
        });
    }
    static boolean inspect(View root){
        if(root==null)return false;
        long now=SystemClock.uptimeMillis();Long prev=scans.get(root);
        WeakReference<View> ref=visibleSheets.get(root);View sheet=ref==null?null:ref.get();
        if(prev==null||now-prev>=90||sheet!=null&&!actuallyVisible(sheet)){
            scans.put(root,now);sheet=findSheet(root);visibleSheets.put(root,new WeakReference<>(sheet));
            if(sheet!=null&&enabled()&&!installed.containsKey(sheet)){
                View candidate=sheet;candidate.post(()->{if(candidate.isShown())install(candidate,root);});
            }
        }
        if(sheet!=null&&actuallyVisible(sheet))return true;
        // A fullscreen share wrapper is a modal, but is not itself a glass panel.
        int id=root.getResources().getIdentifier("unified_share_panel","id",root.getContext().getPackageName());
        View share=id==0?null:root.findViewById(id);
        return share!=null&&actuallyVisible(share);
    }
    private static boolean actuallyVisible(View v){
        if(!v.isShown()||!v.isAttachedToWindow()||!v.getGlobalVisibleRect(new Rect()))return false;
        for(View current=v;current!=null;){
            if(current.getAlpha()<0.05f||current.getVisibility()!=View.VISIBLE)return false;
            ViewParent parent=current.getParent();current=parent instanceof View?(View)parent:null;
        }
        return true;
    }
    private static View findSheet(View root){
        for(String name:SHEETS){
            int id=root.getResources().getIdentifier(name,"id",root.getContext().getPackageName());
            if(id==0)continue;
            View v=root.findViewById(id);
            if(!(v instanceof ViewGroup)||!actuallyVisible(v))continue;
            if(validSurface(v,root))return innerSurface(v);
            // Android's bounded sheet may live inside a full-window share wrapper.
            if(name.equals("unified_share_panel")){
                View inner=boundedChild((ViewGroup)v,root,0);
                if(inner!=null)return innerSurface(inner);
            }
        }
        return null;
    }
    private static boolean validSurface(View v,View root){
        Rect r=new Rect();
        return v.getGlobalVisibleRect(r)&&r.height()>48*v.getResources().getDisplayMetrics().density
            &&v.getHeight()<root.getHeight()*0.94f&&v.getWidth()>root.getWidth()*0.35f;
    }
    private static View boundedChild(ViewGroup group,View root,int depth){
        if(depth>5)return null;
        View best=null;
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(!(child instanceof ViewGroup)||!child.isShown())continue;
            if(validSurface(child,root)&&child.getWidth()>root.getWidth()*0.75f
                    &&child.getHeight()>root.getHeight()*0.18f
                    &&(child.getBackground()!=null||child.getClass().getName().contains("Litho")))
                {if(best==null||child.getHeight()>best.getHeight())best=child;}
            else{
                View below=boundedChild((ViewGroup)child,root,depth+1);
                if(below!=null&&(best==null||below.getHeight()>best.getHeight()))best=below;
            }
        }
        return best;
    }
    private static View innerSurface(View outer){
        if(!(outer instanceof ViewGroup))return outer;
        Rect bounds=new Rect();if(!outer.getGlobalVisibleRect(bounds))return outer;
        View current=outer, surface=outer;
        // A rounded wrapper can contain another opaque full-size sheet. Select a
        // dominant child only when it occupies almost the entire panel, not a row.
        for(int depth=0;depth<6&&current instanceof ViewGroup;depth++){
            ViewGroup g=(ViewGroup)current;View best=null;
            for(int i=0;i<g.getChildCount();i++){
                View child=g.getChildAt(i);Rect r=new Rect();
                if(!(child instanceof ViewGroup)||!child.isShown()||!child.getGlobalVisibleRect(r))continue;
                if(r.width()<bounds.width()*0.86f||r.height()<bounds.height()*0.72f
                    ||Math.abs(r.bottom-bounds.bottom)>bounds.height()*0.08f)continue;
                if(best==null||child.getHeight()>best.getHeight())best=child;
            }
            if(best==null)break;
            current=best;
            if(best.getBackground()!=null||best.getClass().getName().contains("Litho"))surface=best;
        }
        // If the branch is only a recycler/list (with header siblings), retain
        // the wrapper so all native foreground and background are composited together.
        String type=surface.getClass().getName();
        if(type.contains("RecyclerView")||type.contains("ListView")||type.contains("ScrollView"))return outer;
        return surface;
    }
    private static boolean install(View v,View host){
        if(!enabled()||v==host||!v.isAttachedToWindow()||!v.isHardwareAccelerated()||v.getWidth()<80||v.getHeight()<48)return false;
        if(installed.containsKey(v))return true;
        Backdrop capture=backdrops.get(host);Frame frame=capture==null?null:capture.clean;
        if(frame==null||frame.w!=host.getWidth()||frame.h!=host.getHeight()||v.getHeight()>host.getHeight()*0.94f)return false;
        try{
            for(ViewParent p=v.getParent();p instanceof View;p=p.getParent())
                if(installed.containsKey((View)p))return true;
            PanelGlass panel=new PanelGlass(v,frame);
            installed.put(v,panel);panel.bind(v);
            if(installed.get(v)!=panel)return false;
            Log.i("KrakenGlass","Compositing native menu "+v.getClass().getName()+" "+v.getWidth()+"x"+v.getHeight());
            return true;
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel shader unavailable",e);return false;}
    }
    private static boolean probablyDark(View v){
        int vote=textPolarity(v,0);
        if(vote!=0)return vote>0;
        return (v.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    private static int textPolarity(View v,int depth){
        if(depth>6||!v.isShown())return 0;
        if(v instanceof android.widget.TextView){
            int c=((android.widget.TextView)v).getCurrentTextColor();
            float lum=(0.2126f*((c>>16)&255)+0.7152f*((c>>8)&255)+0.0722f*(c&255))/255f;
            if(lum>0.76f)return 1;
            if(lum<0.24f)return -1;
        }
        int vote=0;
        if(v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<Math.min(16,g.getChildCount());i++)vote+=textPolarity(g.getChildAt(i),depth+1);
        }
        return vote;
    }
    private PanelGlass(View v,Frame frame){
        target=new WeakReference<>(v);this.frame=frame;
        density=v.getResources().getDisplayMetrics().density;
        dark=probablyDark(v);
        backdrop=new BitmapShader(frame.blurred(KrakenSettings.menuBlur()),Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        backdrop.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        shader.setInputShader("backdrop",backdrop);
    }
    private void restore(View v){
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=null;
        if(v!=null){
            v.removeOnAttachStateChangeListener(this);
            if(installed.get(v)==this){installed.remove(v);v.setRenderEffect(null);}
        }
    }
    private void bind(View v){
        observer=v.getViewTreeObserver();observer.addOnPreDrawListener(this);
        v.addOnAttachStateChangeListener(this);onPreDraw();v.invalidate();
    }
    @Override public void onViewAttachedToWindow(View v){}
    @Override public void onViewDetachedFromWindow(View v){restore(v);}
    @Override public boolean onPreDraw(){
        View v=target.get();
        if(v==null||!enabled()||!v.isShown()||!v.isAttachedToWindow()){restore(v);return true;}
        try{
            int w=v.getWidth(),h=v.getHeight();if(w<=0||h<=0)return true;
            v.getLocationOnScreen(xy);int x=xy[0],y=xy[1];
            if(x==lastX&&y==lastY&&w==lastW&&h==lastH)return true;
            lastX=x;lastY=y;lastW=w;lastH=h;
            matrix.setScale(frame.w/(float)frame.bitmap.getWidth(),frame.h/(float)frame.bitmap.getHeight());
            matrix.postTranslate(frame.x-x,frame.y-y);
            backdrop.setLocalMatrix(matrix);
            shader.setInputShader("backdrop",backdrop);
            shader.setFloatUniform("size",w,h);shader.setFloatUniform("density",density);
            shader.setFloatUniform("radius",Math.min(24*density,h*0.5f));
            shader.setFloatUniform("dark",dark?1:0);
            shader.setFloatUniform("strengthScale",KrakenSettings.menuStrength()/100f);
            shader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1:0);
            shader.setFloatUniform("opacity",KrakenSettings.menuOpacity()/100f);
            // Composite in a single native RenderNode. No background replacements,
            // extra rounded wrapper, duplicated text, or recursive video drawing.
            v.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"scene"));
        }catch(RuntimeException|LinkageError e){restore(v);Log.w("KrakenGlass","Native menu compositor failed",e);}
        return true;
    }
}
