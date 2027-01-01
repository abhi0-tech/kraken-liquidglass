package dev.kraken.glass;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.ColorDrawable;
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
    private static final WeakHashMap<View,WeakReference<View>> visibleShareWrappers=new WeakHashMap<>();
    private static final WeakHashMap<View,PanelGlass> installed=new WeakHashMap<>();
    private static final WeakHashMap<View,PanelGlass> byHost=new WeakHashMap<>();
    private static final WeakHashMap<View,Boolean> qualityViews=new WeakHashMap<>();
    private static final WeakHashMap<View,Integer> submenus=new WeakHashMap<>();
    private static final WeakHashMap<View,Long> lastPlayerMenu=new WeakHashMap<>();
    private static final WeakHashMap<View,Long> lastSheetAt=new WeakHashMap<>();
    private static final WeakHashMap<View,Integer> lastSheetHeight=new WeakHashMap<>();
    private static final WeakHashMap<View,View> mainSheetView=new WeakHashMap<>();
    private static final java.util.regex.Pattern RESOLUTION=java.util.regex.Pattern.compile("(?i)(?<![0-9])[0-9]{3,4}p(?:[0-9]{2})?(?![0-9])");
    private static final java.util.regex.Pattern SPEED=java.util.regex.Pattern.compile("(?i)(?<![0-9.])(?:0[.][0-9]+|[1-8](?:[.][0-9]+)?)[ ]*[x×](?![0-9a-z])");
    private static boolean special(View v){return qualityViews.containsKey(v)||submenus.containsKey(v);}
    private static final class Labels{
        final java.util.HashSet<String> speeds=new java.util.HashSet<>(),qualities=new java.util.HashSet<>();
        boolean qualityTitle,normal,slider,list,autoShorts,description,clearScreen,unsubscribe,hide;
        int remaining=360;
        void read(CharSequence value){
            if(value==null)return;
            String text=value.toString();
            String lower=text.toLowerCase(java.util.Locale.ROOT);
            lower=lower.trim();
            unsubscribe|=lower.equals("unsubscribe");
            hide|=lower.equals("hide");
            autoShorts|=lower.contains("autoplay shorts");
            description|=lower.equals("description");
            clearScreen|=lower.contains("clear screen");
            qualityTitle|=lower.contains("quality for current video");
            normal|=lower.equals("normal")||lower.contains("playback speed");
            java.util.regex.Matcher q=RESOLUTION.matcher(text);
            while(q.find())qualities.add(q.group().toLowerCase(java.util.Locale.ROOT));
            java.util.regex.Matcher m=SPEED.matcher(text.replaceAll("([.,])\\s+",".").replace(",", "."));
            while(m.find())speeds.add(m.group().replace(" ","").replace('×','x'));
        }
        void visit(View v,int depth){
            if(remaining--<=0||depth>12||!v.isShown())return;
            read(v.getContentDescription());
            if(v instanceof android.widget.TextView)read(((android.widget.TextView)v).getText());
            slider|=v instanceof android.widget.SeekBar;
            list|=v instanceof android.widget.AbsListView;
            if(v instanceof ViewGroup){
                ViewGroup g=(ViewGroup)v;
                for(int i=0;i<g.getChildCount()&&remaining>0;i++)visit(g.getChildAt(i),depth+1);
            }
        }
        int kind(){
            if(autoShorts&&(description||clearScreen))return 4;
            if(qualityTitle||qualities.size()>=4)return 1;
            if(speeds.size()>=3&&(normal||slider)||speeds.size()>=5)return 2;
            return 0;
        }
    }
    // Promote only an actual bounded submenu. The watch/Shorts page, comments
    // and any branch containing a media surface are explicitly excluded.
    private static boolean submenuBounds(View v,View host){
        return v!=host&&v instanceof ViewGroup&&actuallyVisible(v)&&validSurface(v,host)
            &&!containsPlayer(v)&&!comments(v)&&visibleId(v,"bottom_bar_container")==null;
    }
    private static boolean isSheetId(View v){
        int id=v.getId();if(id<=0)return false;
        try{
            String name=v.getResources().getResourceEntryName(id);
            return name.equals("design_bottom_sheet")||name.equals("rounded_corners_bottom_sheet")
                ||name.equals("bottom_sheet_modal_container_contents")||name.equals("bottom_sheet_container")
                ||name.equals("bottom_sheet_contents")||name.equals("player_settings_menu");
        }catch(android.content.res.Resources.NotFoundException ignored){return false;}
    }
    private static boolean fitsSurface(View parent,View seed,View host){
        return submenuBounds(parent,host)&&parent.getWidth()>=seed.getWidth()*.82f
            &&parent.getWidth()<=host.getWidth()*1.02f
            &&parent.getHeight()>=seed.getHeight()*.85f;
    }
    // Work in the actual dialog's hierarchy, including header/footer siblings.
    // The preset grid can be much shorter than the complete speed sheet.
    private static boolean tightSurface(View parent,View host){
        if(!(parent instanceof ViewGroup))return false;
        ViewGroup group=(ViewGroup)parent;
        int minY=Integer.MAX_VALUE,maxY=Integer.MIN_VALUE,sections=0;
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(!child.isShown()||child.getWidth()<parent.getWidth()*.32f||child.getHeight()<1)continue;
            minY=Math.min(minY,child.getTop());maxY=Math.max(maxY,child.getBottom());sections++;
        }
        if(sections==0)return false;
        float tolerance=Math.max(parent.getResources().getDisplayMetrics().density*24,parent.getHeight()*.10f);
        // Reject the full-height coordinator with a large empty area above its
        // moving content. A panel with the slider + grid or header + list is tight.
        return minY<=tolerance&&maxY>=parent.getHeight()-tolerance;
    }
    private static View outerSubmenu(View v,View host,int kind){
        if(kind!=1&&kind!=2&&kind!=3){
            submenus.put(v,kind);return v;
        }
        View shell=v,explicit=null;
        View decor=v.getRootView();
        View material=visibleId(decor,"design_bottom_sheet");
        if(material!=null&&ancestor(material,v)&&fitsSurface(material,v,host)){
            submenus.put(material,kind);return material;
        }
        for(ViewParent p=v.getParent();p instanceof View;p=p.getParent()){
            View parent=(View)p;
            if(parent==host||parent==decor||!fitsSurface(parent,v,host))break;
            if(isSheetId(parent)){
                if(tightSurface(parent,host))explicit=parent;
            }
            if(tightSurface(parent,host)){
                // Lowest full-content sheet can include independent header,
                // slider, preset grid, list and footer subtrees.
                shell=parent;
            }else if(parent.getHeight()>shell.getHeight()*1.25f)break;
        }
        if(explicit!=null&&ancestor(explicit,shell))shell=explicit;
        submenus.put(shell,kind);
        return shell;
    }
    private static View typedSubmenu(View v,View host,int depth,int[] budget){
        if(depth>10||budget[0]--<=0||!(v instanceof ViewGroup)||!actuallyVisible(v))return null;
        // Do not inspect the actual host decor, only its bounded sheet descendants.
        if(v!=v.getRootView()&&submenuBounds(v,host)){
            Labels labels=new Labels();labels.visit(v,0);
            int kind=labels.kind();
            if(kind!=0)return outerSubmenu(v,host,kind);
        }
        ViewGroup g=(ViewGroup)v;
        for(int i=g.getChildCount()-1;i>=0;i--){
            View hit=typedSubmenu(g.getChildAt(i),host,depth+1,budget);
            if(hit!=null)return hit;
        }
        return null;
    }
    // Some speed pickers expose a single custom-drawn view instead of TextViews.
    // Look for a slider plus its preset grid inside the native bottom dialog.
    private static View speedPicker(View v,View host,int depth,int[] budget){
        if(depth>14||budget[0]--<=0||!(v instanceof ViewGroup)||!v.isShown())return null;
        ViewGroup group=(ViewGroup)v;
        if(v!=v.getRootView()&&v.getHeight()>host.getHeight()*.18f&&v.getHeight()<host.getHeight()*.72f
            &&v.getWidth()>host.getWidth()*.65f&&submenuBounds(v,host)&&!heading(v,"Comments")
            &&visibleId(v,"unified_share_panel")==null){
            Labels labels=new Labels();labels.visit(v,0);
            if(labels.slider&&(labels.normal||labels.speeds.size()>0)||labels.speeds.size()>=3)
                return outerSubmenu(v,host,2);
            int[] xy=new int[2],origin=new int[2];v.getLocationOnScreen(xy);host.getLocationOnScreen(origin);
            if(xy[1]+v.getHeight()>=origin[1]+host.getHeight()*.88f
                &&(paintedContent(v,0)||labels.slider)&&!heading(v,"Quality")&&!heading(v,"Share"))
                return outerSubmenu(v,host,3);
        }
        for(int i=group.getChildCount()-1;i>=0;i--){
            View found=speedPicker(group.getChildAt(i),host,depth+1,budget);
            if(found!=null)return found;
        }
        return null;
    }
    private static View submenuSurface(View root,View host){
        View quality=registeredQuality(root,host);
        if(quality!=null)return outerSubmenu(quality,host,1);
        Long last=lastPlayerMenu.get(host);
        boolean external=root.getRootView()!=host.getRootView();
        if(!external&&(last==null||SystemClock.uptimeMillis()-last>=4000))return null;
        if(external&&(comments(root)||heading(root,"Comments")||containsPlayer(root)))return null;
        View material=visibleId(root,"design_bottom_sheet");
        if(material!=null&&submenuBounds(material,host)){
            Labels l=new Labels();l.visit(material,0);
            int kind=l.kind();
            if(kind!=0)return outerSubmenu(material,host,kind);
        }
        // Prefer positive identification across the hierarchy over generic
        // fallback or a previously chosen preset-grid child.
        View typed=typedSubmenu(root,host,0,new int[]{240});
        if(typed!=null)return typed;
        for(String id:POPUP_SHEETS){
            View v=visibleId(root,id);
            if(v==null)continue;
            View match=typedSubmenu(v,host,0,new int[]{100});
            if(match!=null)return match;
        }
        if(external&&last!=null&&SystemClock.uptimeMillis()-last<1800
                &&!heading(root,"Share")){
            View speed=speedPicker(root,host,0,new int[]{160});
            if(speed!=null)return speed;
            for(String id:POPUP_SHEETS){
                View v=visibleId(root,id);
                if(v!=null&&submenuBounds(v,host)&&!heading(v,"Quality")
                        &&!heading(v,"Playback speed")&&visibleId(v,"unified_share_panel")==null)
                    return outerSubmenu(v,host,3);
            }
        }
        return null;
    }
    // Common native bottom-sheet Window layout hook. It only observes the
    // existing decor and never creates a window or changes its sizing.
    static void sheetWindow(Window w){
        if(!enabled()||w==null)return;
        Activity a=owner(w.getContext());if(a==null)return;
        View decor=w.getDecorView(),host=a.getWindow().getDecorView();
        if(decor==host)return;
        resumed(a);
        if(watchedWindows.put(decor,true)!=null)return;
        watchPopup(decor,host,()->decor.isAttachedToWindow(),true,w,true);
        decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){watchedWindows.remove(v);v.removeOnAttachStateChangeListener(this);}
        });
    }
    private static final WeakHashMap<View,Boolean> watchedWindows=new WeakHashMap<>();
    static void qualityView(View v){
        Log.i("KrakenGlass","qualityView hook "+(v==null?"null":viewTag(v)));
        if(!enabled()||qualityViews.containsKey(v))return;
        Activity a=owner(v.getContext());if(a==null)return;
        qualityViews.put(v,true);
        resumed(a);View host=a.getWindow().getDecorView();
        // The list is created before its DialogFragment has measured a window.
        // Reuse that very view, waiting only for native layout.
        View.OnAttachStateChangeListener listener=new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View view){
                watchQuality(view,host);
            }
            @Override public void onViewDetachedFromWindow(View view){}
        };
        v.addOnAttachStateChangeListener(listener);
        if(v.isAttachedToWindow())watchQuality(v,host);
    }
    private static void watchQuality(View v,View host){
        ViewTreeObserver observer=v.getViewTreeObserver();
        if(!observer.isAlive())return;
        observer.addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            int tries;
            @Override public boolean onPreDraw(){
                boolean done=!enabled()||!v.isAttachedToWindow()||++tries>45;
                if(!done&&validSurface(v,host)&&safePanel(v,host)){
                    Backdrop b=backdrops.get(host);
                    if(b!=null&&v.getRootView()!=host.getRootView()&&!b.externalOpen(host))
                        freeze(host,v.getRootView());
                    if(b!=null&&b.externalOpen(host))b.captureWindow(100);
                    done=install(outerSubmenu(v,host,1),host);
                }
                if(done&&observer.isAlive())observer.removeOnPreDrawListener(this);
                return true;
            }
        });
        v.postInvalidateOnAnimation();
    }
    private static View registeredQuality(View root,View host){
        for(View v:qualityViews.keySet()){
            if(v!=null&&v.getRootView()==root.getRootView()&&actuallyVisible(v)
                    &&validSurface(v,host)&&safePanel(v,host))return v;
        }
        return null;
    }
    // Only explicit menu IDs are safe in the activity. Generic containers
    // can also be persistent parts of the watch page.
    private static final String[] SHEETS={"player_settings_menu","settings_menu","share_panel",
        "share_panel_container","unified_share_panel"};
    private static final String[] POPUP_SHEETS={"design_bottom_sheet","bottom_sheet_container","bottom_sheet_list_view","playlist_editor_menu",
        "bottom_sheet_modal_container_contents","rounded_corners_bottom_sheet","bottom_sheet_contents"};
    private final WeakReference<View> target;
    private Frame frame;
    private VideoFrame videoFrame;
    private final WeakReference<View> host;
    private final RuntimeShader shader=new RuntimeShader(GlassShader.PANEL_COMPOSITE);
    private BitmapShader backdrop,videoShader;
    private final WeakHashMap<View,Drawable> backgrounds=new WeakHashMap<>();
    private GlassBackground nativeGlass;
    private boolean running,playerSettings,reelHostCached,wholeSheet,subscriptionOverflow; private int lastKind=-1;
    private RenderEffect sheetEffect;
    private long lastSurfaceCheck;
    private long lastValidation,lastThemeCheck,lastGeometryChange;
    private float lastContentTop=-1,lastContentBottom=-1;
    private boolean seenContent;
    private final float[] contentBounds=new float[2];
    private final Matrix matrix=new Matrix();
    private final int[] xy=new int[2];
    private final float density;
    private boolean dark;
    private ViewTreeObserver observer;
    private int lastX=Integer.MIN_VALUE,lastY,lastW,lastH;
    private static final WeakHashMap<View,Backdrop> backdrops=new WeakHashMap<>();
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    // Keep at most one pending capture while a popup moves.
    private static final java.util.concurrent.ThreadPoolExecutor BLUR =
        new java.util.concurrent.ThreadPoolExecutor(1,1,10,java.util.concurrent.TimeUnit.SECONDS,
            new java.util.concurrent.ArrayBlockingQueue<Runnable>(1),
            new java.util.concurrent.ThreadPoolExecutor.DiscardOldestPolicy());
    private Frame requested;
    private void soften(Frame input){
        requested=input;
        float radius=KrakenSettings.menuBlur();
        if(radius<=0){frame=input;backdrop=bitmapShader(input.bitmap);lastX=Integer.MIN_VALUE;return;}
        BLUR.execute(()->{
            Bitmap result=input.blurred(radius);
            MAIN.post(()->{
                View v=target.get();
                if(!running||v==null||input.w!=requested.w||input.h!=requested.h)return;
                frame=input;
                backdrop=bitmapShader(result);
                lastX=Integer.MIN_VALUE;
                v.postInvalidateOnAnimation();
            });
        });
    }
    static final class Frame {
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
    // One in-flight frame per host. Work buffers are shared only by the serial worker.
    private static final java.util.concurrent.ExecutorService VIDEO_BLUR=
        java.util.concurrent.Executors.newSingleThreadExecutor(r->new Thread(r,"Kraken video blur"));
    private static int[] pixels=new int[0],scratch=new int[0];
    private static void filterVideo(Bitmap image,int totalRadius){
        int w=image.getWidth(),h=image.getHeight(),size=w*h;
        if(pixels.length<size){pixels=new int[size];scratch=new int[size];}
        image.getPixels(pixels,0,w,0,0,w,h);
        for(int pass=0;pass<3;pass++){
            int radius=(totalRadius+pass)/3;
            if(radius==0)continue;
            Frame.box(pixels,scratch,w,h,radius,true);
            Frame.box(scratch,pixels,w,h,radius,false);
        }
        image.setPixels(pixels,0,w,0,0,w,h);
    }
    private static final class VideoFrame {
        final Bitmap bitmap;final Rect full,visible;
        VideoFrame(Bitmap b,Rect f,Rect v){bitmap=b;full=f;visible=v;}
    }
    // A Window's own backing surface does not contain an external PopupWindow.
    // Same-window sheets must never copy themselves. Sample their separate video
    // surface directly, retaining only the last clean non-video host frame.
    private static final class Backdrop implements ViewTreeObserver.OnPreDrawListener {
        final WeakReference<Window> window; final WeakReference<View> root;
        long navigationUntil;
        Frame clean; VideoFrame video; boolean pending,videoPending; long last,lastSearch;
        WeakReference<View> surface=new WeakReference<>(null);
        final Bitmap[] buffers=new Bitmap[4];
        int cursor;
        Bitmap nextBuffer(int w,int h){
            int i=cursor++ & 3;
            Bitmap image=buffers[i];
            if(image==null||image.getWidth()!=w||image.getHeight()!=h)
                buffers[i]=image=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            return image;
        }
        WeakReference<View> external=new WeakReference<>(null);
        Backdrop(Window w,View v){window=new WeakReference<>(w);root=new WeakReference<>(v);}
        boolean externalOpen(View v){
            View e=external.get();return e!=null&&actuallyVisible(e)&&e.getRootView()!=v;
        }
        @Override public boolean onPreDraw(){
            View v=root.get();if(v==null||!enabled())return true;
            long now=SystemClock.uptimeMillis();
            if(now>=navigationUntil&&v.hasWindowFocus()&&!externalOpen(v)&&!inspect(v)&&now-last>=320)captureWindow(320);
            return true;
        }
        void captureWindow(int interval){
            View v=root.get();Window w=window.get();
            if(v==null||w==null||!enabled()||pending||v.getWidth()<80||v.getHeight()<80)return;
            long now=SystemClock.uptimeMillis();if(now-last<interval)return;
            boolean externalNow=externalOpen(v);
            // Never capture the previous in-activity sheet as the next dialog's background.
            PanelGlass active=byHost.get(v);
            if(externalNow&&active!=null&&active.target.get()!=null&&active.target.get().getRootView()==v)return;
            if(!externalNow&&(now<navigationUntil||!v.hasWindowFocus()||findSheet(v)!=null))return;
            last=now;int[] xy=new int[2];v.getLocationOnScreen(xy);
            int vw=v.getWidth(),vh=v.getHeight();
            Bitmap bitmap=Bitmap.createBitmap(Math.max(1,vw/2),Math.max(1,vh/2),Bitmap.Config.ARGB_8888);
            pending=true;
            try{
                PixelCopy.request(w,bitmap,result->{
                    pending=false;View target=root.get();
                    if(result==PixelCopy.SUCCESS&&target!=null&&enabled()
                       &&target.getWidth()==vw&&target.getHeight()==vh
                       &&(externalOpen(target)||(SystemClock.uptimeMillis()>=navigationUntil&&target.hasWindowFocus()&&findSheet(target)==null)))
                        clean=new Frame(bitmap,xy[0],xy[1],vw,vh);
                    else bitmap.recycle();
                },MAIN);
            }catch(RuntimeException e){pending=false;bitmap.recycle();}
        }
        void submitVideo(View source,Bitmap image,Rect full,Rect visible){
            int radius=Math.round(3f*Math.max(0f,KrakenSettings.menuBlur()*.84f*image.getWidth()/full.width()-.5f));
            Runnable publish=()->{
                videoPending=false;
                if(source.isShown()&&source.isAttachedToWindow()&&source.getRootView()==root.get())
                    video=new VideoFrame(image,full,visible);
            };
            if(radius<1||KrakenSettings.menuBlur()<=5){publish.run();return;}
            videoPending=true;
            VIDEO_BLUR.execute(()->{
                try{filterVideo(image,radius);MAIN.post(publish);}
                catch(RuntimeException e){MAIN.post(()->videoPending=false);}
            });
        }
        boolean captureVideo(View panel){
            View v=root.get();if(v==null||!enabled())return false;
            if(videoPending)return true;
            long now=SystemClock.uptimeMillis();
            View cached=surface.get();
            if(cached==null||!cached.isShown()||cached.getRootView()!=v||now-lastSearch>=450){
                cached=findVideo(v,0);surface=new WeakReference<>(cached);lastSearch=now;
            }
            final View source=cached;
            Rect visible=new Rect();
            if(source==null||!source.getGlobalVisibleRect(visible)){video=null;surface.clear();return false;}
            int[] xy=new int[2];source.getLocationOnScreen(xy);
            Rect full=new Rect(xy[0],xy[1],xy[0]+source.getWidth(),xy[1]+source.getHeight());
            // global visible rect is root-relative on some Android versions.
            int[] rootPos=new int[2];v.getLocationOnScreen(rootPos);
            visible.offset(rootPos[0],rootPos[1]);if(!visible.intersect(full))visible.set(full);
            panel.getLocationOnScreen(xy);
            if(full.width()<64||full.height()<64||!visible.intersects(xy[0],xy[1],xy[0]+panel.getWidth(),xy[1]+panel.getHeight())){
                video=null;return false;
            }
            // Broader kernels use a smaller source so adjacent GPU taps overlap.
            float down=Math.max(Math.max(2f,Math.min(5f,2f+KrakenSettings.menuBlur()*.19f)),Math.max(full.width(),full.height())/800f);
            int bw=Math.max(1,Math.round(full.width()/down)),bh=Math.max(1,Math.round(full.height()/down));
            if(source instanceof android.view.SurfaceView){
                Bitmap b=nextBuffer(bw,bh);videoPending=true;
                try{
                    PixelCopy.request((android.view.SurfaceView)source,b,result->{
                        videoPending=false;
                        if(result==PixelCopy.SUCCESS&&source.isAttachedToWindow()&&source.isShown())
                            submitVideo(source,b,full,visible);
                        else if(!source.isShown())video=null;
                    },MAIN);
                }catch(RuntimeException e){videoPending=false;surface.clear();video=null;}
            }else if(source instanceof android.view.TextureView){
                try{Bitmap b=((android.view.TextureView)source).getBitmap(nextBuffer(bw,bh));if(b!=null)submitVideo(source,b,full,visible);}
                catch(RuntimeException e){video=null;}
            }
            return true;
        }
    }
    private static View findVideo(View root,int depth){
        if(depth>48||!root.isShown())return null;
        if(root instanceof android.view.SurfaceView||root instanceof android.view.TextureView){
            Rect visible=new Rect();
            if(!root.getGlobalVisibleRect(visible)||visible.width()<64||visible.height()<64)return null;
        }
        if(root instanceof android.view.SurfaceView)return ((android.view.SurfaceView)root).getHolder().getSurface().isValid()?root:null;
        if(root instanceof android.view.TextureView)return ((android.view.TextureView)root).isAvailable()?root:null;
        View best=null;
        if(root instanceof ViewGroup){ViewGroup g=(ViewGroup)root;
            for(int i=0;i<g.getChildCount();i++){
                View item=findVideo(g.getChildAt(i),depth+1);
                if(item!=null&&(best==null||(long)item.getWidth()*item.getHeight()>(long)best.getWidth()*best.getHeight()))best=item;
            }
        }
        return best;
    }
    static void resumed(Activity a){
        activity=new WeakReference<>(a);
        Window w=a.getWindow();if(w==null)return;
        View v=w.getDecorView();if(backdrops.containsKey(v))return;
        Backdrop b=new Backdrop(w,v);backdrops.put(v,b);
        v.getViewTreeObserver().addOnPreDrawListener(b);
        v.getViewTreeObserver().addOnWindowFocusChangeListener(focused->{
            if(!focused&&enabled())probeDialog(v);
        });
    }
    // Some native DialogFragments never call a patched show site. Probe only
    // on focus handoff and sheet dismissal, never during scrolling.
    private static final WeakHashMap<View,Runnable> probes=new WeakHashMap<>();
    private static void probeDialog(View host){
        if(probes.containsKey(host))return;
        Runnable task=new Runnable(){
            int tries;
            public void run(){
                probes.remove(host);
                if(!enabled()||!host.isAttachedToWindow())return;
                try{
                    for(View decor:android.view.inspector.WindowInspector.getGlobalWindowViews()){
                        if(decor==host||!decor.hasWindowFocus()||!actuallyVisible(decor)
                            ||owner(decor.getContext())!=owner(host.getContext())
                            ||comments(decor)||heading(decor,"Comments")||containsPlayer(decor))continue;
                        View sheet=submenuSurface(decor,host);
                        if(sheet==null&&reelHost(host))sheet=engagementSurface(decor,host);
                        if(sheet==null&&reelHost(host))sheet=findSheet(decor,SHEETS);
                        if(sheet==null||!safePanel(sheet,host))continue;
                        if(installed.containsKey(sheet)&&installed.get(sheet).wholeSheet)return;
                        Backdrop b=backdrops.get(host);
                        if(b!=null&&b.external.get()!=decor)freeze(host,decor);
                        if(install(sheet,host))return;
                    }
                }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Dialog scan",e);return;}
                if(++tries<8){probes.put(host,this);host.postDelayed(this,90);}
            }
        };
        probes.put(host,task);host.postDelayed(task,50);
    }
    static void watch(Context context){Activity a=owner(context);if(a!=null)resumed(a);}
    private static void freeze(View host,View external){
        Backdrop b=backdrops.get(host);if(b==null)return;
        b.external=new WeakReference<>(external);
        external.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            public void onViewAttachedToWindow(View v){}
            public void onViewDetachedFromWindow(View v){
                v.removeOnAttachStateChangeListener(this);
                if(b.external.get()==v)b.external.clear();
                if(enabled()&&b.root.get()!=null)probeDialog(b.root.get());
                View root=b.root.get();if(root!=null)root.postInvalidateOnAnimation();
            }
        });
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
        watchPopup(decor,host,showing,dialog,window,false);
    }
    private static void watchPopup(View decor,View host,java.util.function.BooleanSupplier showing,boolean dialog,Window window,boolean submenuOnly){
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
                            if(decor.getRootView()==host.getRootView()){
                                observer.removeOnPreDrawListener(this);return true;
                            }
                            View sheet=submenuSurface(decor,host);
                            if(submenuOnly){
                                if(sheet==null)return true;
                                Backdrop b=backdrops.get(host);
                                if(b!=null&&!b.externalOpen(host))freeze(host,decor);
                            }
                            if(sheet==null)sheet=findSheet(decor);
                            if(sheet==null)sheet=engagementSurface(decor,host);
                            if(sheet==null)sheet=findSheet(decor,POPUP_SHEETS);
                            if(sheet==null&&!dialog&&(decor.getHeight()<host.getHeight()*0.94f||decor.getWidth()<host.getWidth()*0.82f))sheet=popupContent(decor);
                            if(sheet==null&&host.getWidth()>host.getHeight()&&!comments(decor)&&!heading(decor,"Comments"))
                                sheet=landscapeChild(decor,host,0);
                            if(sheet==null&&(!dialog||decor.getHeight()<host.getHeight()*0.90f))
                                sheet=dialog?decor.findViewById(android.R.id.content):decor;
                            if(sheet!=null){Backdrop b=backdrops.get(host);if(b!=null)b.captureWindow(100);done=install(sheet,host);if(done&&window!=null)window.setDimAmount(0.20f);}
                        }
                    }catch(RuntimeException|LinkageError e){done=true;Log.w("KrakenGlass","Popup surface fallback",e);}
                    if(done&&observer.isAlive())observer.removeOnPreDrawListener(this);
                    return true;
                }
            });
            decor.invalidate();
        });
    }
    static void prioritizeNavigation(View root){
        Backdrop b=backdrops.get(root);
        if(b!=null)b.navigationUntil=SystemClock.uptimeMillis()+550;
    }
    static boolean externalPopup(View root){
        Backdrop b=backdrops.get(root);
        return b!=null&&b.externalOpen(root);
    }
    // Visibility only. Comments keep their original drawing and input handling.
    private static final String[] REEL_HEADERS={"shorts_engagement_panel_top_bar","engagement_panel_top_bar","engagement_panel_header",
        "engagement_panel_elements_header","engagement_panel_drag_handle","comments_header_layout",
        "comments_header","comments_title","comment_dialog_root","engagement_panel_content"};
    static boolean shortsSheetOpen(View root){
        View overlay=visibleId(root,"reel_engagement_panel_overlay");
        if(overlay==null)overlay=visibleId(root,"reel_engagement_panel_overlay_root");
        boolean reel=PlayerClearance.isShorts(root,null);
        if(!reel&&overlay==null)return false;
        Backdrop bg=backdrops.get(root);
        View external=bg==null?null:bg.external.get();
        if(external!=null&&actuallyVisible(external)&&comments(external.getRootView()))return true;
        android.view.WindowInsets wi=root.getRootWindowInsets();
        if(reel&&wi!=null&&wi.isVisible(android.view.WindowInsets.Type.ime()))return true;
        Rect bounds=new Rect();
        for(String name:REEL_HEADERS){
            View part=visibleId(overlay==null?root:overlay,name);
            if(part!=null&&part.getGlobalVisibleRect(bounds)&&bounds.bottom>0&&bounds.top<root.getHeight()
                &&(!"engagement_panel_content".equals(name)||bounds.top>0&&bounds.height()>root.getHeight()/5))return true;
        }
        // Litho can render the entire sheet as one unnamed view.
        if(overlay instanceof ViewGroup&&overlay.getGlobalVisibleRect(bounds)){
            if(bounds.top>0&&bounds.height()>root.getHeight()/5&&bounds.bottom>=root.getHeight()*0.85f)return true;
            ViewGroup g=(ViewGroup)overlay;
            for(int i=0;i<g.getChildCount();i++){
                View child=g.getChildAt(i);
                if(actuallyVisible(child)&&child.getGlobalVisibleRect(bounds)&&bounds.top>0
                    &&bounds.width()>root.getWidth()*0.7f&&bounds.height()>root.getHeight()/5
                    &&bounds.bottom>=root.getHeight()*0.85f)return true;
            }
        }
        return false;
    }
    static boolean inspect(View root){
        if(root==null)return false;
        Backdrop bg=backdrops.get(root);if(bg!=null&&bg.externalOpen(root))return true;
        long now=SystemClock.uptimeMillis();Long prev=scans.get(root);

        WeakReference<View> ref=visibleSheets.get(root);View sheet=ref==null?null:ref.get();
        if(prev==null||now-prev>=90||sheet!=null&&!actuallyVisible(sheet)){
            scans.put(root,now);sheet=findSheet(root);visibleSheets.put(root,new WeakReference<>(sheet));
            visibleShareWrappers.put(root,new WeakReference<>(visibleId(root,"unified_share_panel")));
            if(sheet!=null&&enabled()&&!installed.containsKey(sheet)){
                View candidate=sheet;candidate.post(()->{if(candidate.isShown())install(candidate,root);});
            }
        }
        if(sheet!=null&&actuallyVisible(sheet)&&validSurface(sheet,root)&&safePanel(sheet,root))return true;
        // A fullscreen share wrapper is a modal, but is not itself a glass panel.
        WeakReference<View> shareRef=visibleShareWrappers.get(root);
        View share=shareRef==null?null:shareRef.get();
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
    private static final String[] PANEL_IDS={"engagement_panel_wrapper","reel_engagement_panel_overlay_root","engagement_panel","engagement_panel_content_swipable_container",
        "engagement_panel_content","engagement_panel_root_view","reel_engagement_panel_overlay"};
    private static boolean reelHost(View host){
        return PlayerClearance.isShorts(host,null)||visibleId(host,"reel_engagement_panel_overlay")!=null||visibleId(host,"shorts_engagement_panel_top_bar")!=null;
    }
    private static boolean namedSheet(View v,View host){
        if(comments(v)||containsPlayer(v)||heading(v,"Comments"))return false;
        if(visibleId(v,"unified_share_panel")!=null||visibleId(v,"share_panel_title_layout")!=null)return true;
        if(reelHost(host)&&descriptionOnly(v))return true;
        return host.getWidth()>host.getHeight()&&v.getWidth()<host.getWidth()*0.83f
            &&heading(v,"Playback speed")&&heading(v,"Quality");
    }
    // The Shorts toolbar and description body can be sibling Litho hosts.
    private static View shortsDescription(View root,View host){
        View header=visibleId(root,"shorts_engagement_panel_top_bar");
        if(header==null)header=visibleId(root,"engagement_panel_top_bar");
        if(header==null||!reelHost(host)||heading(header,"Comments"))return null;
        boolean title=heading(header,"Description");
        for(ViewParent p=header.getParent();p instanceof View&&p!=root;p=p.getParent()){
            View v=(View)p;
            if(containsPlayer(v)||comments(v)||visibleId(v,"bottom_bar_container")!=null)break;
            if(!validSurface(v,host)||v.getHeight()<host.getHeight()*.19f)continue;
            if(title||heading(v,"Description")||visibleId(v,"expanded_description")!=null||visibleId(v,"description_container")!=null)return v;
        }
        return null;
    }
    private static View engagementSurface(View root,View host){
        View description=shortsDescription(root,host);
        if(description!=null)return description;
        for(String name:PANEL_IDS){
            View outer=visibleId(root,name);
            if(!(outer instanceof ViewGroup)||!namedSheet(outer,host))continue;
            if(validSurface(outer,host))return outer;
            View bounded=boundedChild((ViewGroup)outer,host,0);
            if(bounded!=null&&!containsPlayer(bounded))return bounded;
        }
        return null;
    }
    private static View findSheet(View root){
        View registered=registeredQuality(root,root);
        if(registered!=null)return outerSubmenu(registered,root,1);
        View menu=findSheet(root,SHEETS);
        if(menu!=null){
            // A player settings wrapper can be reused for a second screen.
            Labels labels=new Labels();labels.visit(menu,0);
            int kind=labels.kind();
            if(kind!=0&&submenuBounds(menu,root))return outerSubmenu(menu,root,kind);
            return menu;
        }
        View sub=submenuSurface(root,root);
        if(sub!=null)return sub;
        if(root.getWidth()>root.getHeight()){
            View landscape=findSheet(root,POPUP_SHEETS);
            if(landscape!=null&&landscape.getWidth()<root.getWidth()*0.82f
                &&safePanel(landscape,root))return landscape;
        }
        if(reelHost(root)||root.getWidth()>root.getHeight()){
            View engagement=engagementSurface(root,root);
            if(engagement!=null)return engagement;
            View nativeSheet=findSheet(root,POPUP_SHEETS);
            if(nativeSheet!=null&&namedSheet(nativeSheet,root))return nativeSheet;
        }
        return null;
    }
    private static View findSheet(View root,String[] ids){
        for(String name:ids){
            int id=viewId(root,name);
            if(id==0)continue;
            View v=root.findViewById(id);
            if(!(v instanceof ViewGroup)||!actuallyVisible(v))continue;
            if(validSurface(v,root))return innerSurface(v);
            // Android's bounded sheet may live inside a full-window share wrapper.
            if(name.equals("unified_share_panel")||root.getWidth()>root.getHeight()&&ids==POPUP_SHEETS){
                View inner=boundedChild((ViewGroup)v,root,0);
                if(inner!=null)return innerSurface(inner);
            }
        }
        return null;
    }
    // Optional audio / caption rows can take the Shorts sheet past 90%.
    // Require a known menu or description inside an inset, bounded surface.
    private static boolean tallShorts(View v,View host){
        if(v==host||v==v.getRootView()||v.getHeight()>=host.getHeight()*.97f
            ||v.getWidth()>=host.getWidth()*.995f||!reelHost(host)
            ||comments(v)||heading(v,"Comments")||containsPlayer(v)
            ||visibleId(v,"bottom_bar_container")!=null)return false;
        if(descriptionOnly(v)||heading(v,"Clear screen"))return true;
        Labels l=new Labels();l.visit(v,0);return l.autoShorts;
    }
    private static boolean validSurface(View v,View root){
        Rect r=new Rect();
        return v.getGlobalVisibleRect(r)&&r.height()>48*v.getResources().getDisplayMetrics().density
            &&(v.getHeight()<root.getHeight()*0.90f||tallShorts(v,root)||root.getWidth()>root.getHeight()&&v.getWidth()<root.getWidth()*0.82f)&&v.getWidth()>root.getWidth()*0.28f;
    }
    private static View boundedChild(ViewGroup group,View root,int depth){
        if(depth>5)return null;
        View best=null;
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(!(child instanceof ViewGroup)||!child.isShown())continue;
            if(validSurface(child,root)&&child.getWidth()>root.getWidth()*(root.getWidth()>root.getHeight()?0.30f:0.70f)
                    &&child.getHeight()>root.getHeight()*0.16f
                    &&!containsPlayer(child))
                {if(best==null||child.getHeight()>best.getHeight())best=child;}
            else{
                View below=boundedChild((ViewGroup)child,root,depth+1);
                if(below!=null&&(best==null||below.getHeight()>best.getHeight()))best=below;
            }
        }
        return best;
    }
    private static View landscapeChild(View v,View host,int depth){
        if(depth>8||!(v instanceof ViewGroup)||!actuallyVisible(v))return null;
        if(v.getWidth()>host.getWidth()*0.30f&&v.getWidth()<host.getWidth()*0.80f
            &&v.getHeight()>host.getHeight()*0.30f&&safePanel(v,host))return v;
        ViewGroup group=(ViewGroup)v;
        for(int i=0;i<group.getChildCount();i++){
            View hit=landscapeChild(group.getChildAt(i),host,depth+1);
            if(hit!=null)return hit;
        }
        return null;
    }
    private static View popupContent(View v){
        View cur=v;
        for(int i=0;i<5&&cur instanceof ViewGroup;i++){
            ViewGroup g=(ViewGroup)cur;
            if(g.getChildCount()!=1||g instanceof android.widget.AbsListView||g.getClass().getName().contains("RecyclerView"))break;
            View next=g.getChildAt(0);
            if(!(next instanceof ViewGroup)||next.getWidth()<v.getWidth()*0.72f||next.getHeight()<v.getHeight()*0.5f)break;
            cur=next;
        }
        return cur;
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
    private static boolean ancestor(View a,View b){
        for(View v=b;v!=null;){if(v==a)return true;ViewParent p=v.getParent();v=p instanceof View?(View)p:null;}return false;
    }
    private static boolean install(View v,View host){
        if(!enabled()||v==host||!v.isAttachedToWindow()||!v.isHardwareAccelerated()||v.getWidth()<80||v.getHeight()<48)return false;
        // Canonicalize even an already registered child. A newer layout can
        // expose the sheet's header after its list is attached.
        Labels labels=new Labels();labels.visit(v,0);
        Integer registered=submenus.get(v);
        int kind=labels.kind();
        if(qualityViews.containsKey(v))kind=1;
        if(kind==0&&registered!=null)kind=registered;
        if(kind!=0&&submenuBounds(v,host))v=outerSubmenu(v,host,kind);
        if(!safePanel(v,host))return false;
        // The Subscriptions overflow list can be partly transparent (including
        // the upcoming/live menu). Its empty margin samples can contain only
        // foreground glyphs. Voting on those pixels mistakes text for the plate,
        // reversing the shader's key and erasing the very glyphs it must keep.
        // Scope this to narrow external feed popups, never watch/Shorts sheets.
        boolean subscriptionOverflow=kind==0&&v.getRootView()!=host.getRootView()
            &&v.getWidth()<host.getWidth()*.90f
            &&(GlassController.subscriptionsActive(host)||labels.unsubscribe&&labels.hide);
        boolean playerMenu=heading(v,"Quality")&&heading(v,"Playback speed");
        int playerId=viewId(v,"player_settings_menu");
        for(View n=v;n!=null&&n!=host&&!playerMenu;){
            playerMenu=playerId!=0&&n.getId()==playerId;
            ViewParent parent=n.getParent();n=parent instanceof View?(View)parent:null;
        }
        if(!playerMenu&&!special(v)&&!reelHost(host)&&visibleId(v,"unified_share_panel")==null
            &&(heading(v,"Quality")||heading(v,"Playback speed")||visibleId(v,"player_settings_menu")!=null))playerMenu=true;
        if(playerMenu)lastPlayerMenu.put(host,SystemClock.uptimeMillis());
        PanelGlass previous=byHost.get(host);
        // Logs show a generic kind=0 install alternating with the kind=3
        // submenu panel every second or so while quality is open, breaking
        // the glass each swap. Once a whole-sheet submenu panel is up, a
        // generic install must not replace it during the same session;
        // the shell panel keeps tracking content bounds if the sheet
        // swaps back to the main settings content.
        if(kind==0&&previous!=null&&previous.wholeSheet){
            View old=previous.target.get();Long at=lastSheetAt.get(host);
            if(old!=null&&actuallyVisible(old)&&at!=null
                    &&SystemClock.uptimeMillis()-at<10000){
                Log.i("KrakenGlass","Keeping submenu panel, ignoring generic "+viewTag(v));
                return true;
            }
        }
        // Device logs show the quality/speed submenus install as kind=0:
        // their labels are not in the view hierarchy (Litho-drawn), so
        // classification never fires and they get the generic panel path.
        // A shorter bounded sheet replacing the player settings sheet within
        // a few seconds is a player submenu; treat it as one (whole-sheet
        // compositor + plate clearing) even without label evidence. The
        // previous panel may already be restored by transition time, so
        // this keys off the last installed sheet's time/height, not it.
        boolean sessionAlive=false;
        if(kind==0&&!subscriptionOverflow){
            Long at=lastSheetAt.get(host);Integer lastH=lastSheetHeight.get(host);
            long nowMs=SystemClock.uptimeMillis();
            sessionAlive=at!=null&&nowMs-at<15000;
            // Identity, not height: quality first installs TALLER than main
            // (1282 vs 1131) and only later settles shorter, so the old
            // shorter-than-main rule fired seconds late (glass breaks, then
            // comes back); track submenu is ~same height as main and never
            // fired. A different sheet view during a live settings session
            // is a submenu; returning to main reuses the main view.
            View mainView=mainSheetView.get(host);
            if(sessionAlive&&mainView!=null&&v!=mainView
                    &&v.getWidth()>host.getWidth()*.8f
                    &&v.getHeight()>host.getHeight()*.3f&&v.getHeight()<host.getHeight()*.78f){
                kind=3;
                // Install directly on the complete Material sheet shell.
                // Installing on the inner atlk surface first and letting
                // resync swap to design_bottom_sheet a frame later made
                // the glass break and come back.
                v=outerSubmenu(v,host,3);
                Log.i("KrakenGlass","Player submenu fallback kind=3 "+viewTag(v)+" lastH="+lastH);
            }
        }
        if(previous!=null){
            View old=previous.target.get();
            if(old==v){
                if(special(v)&&previous.finish==null&&!previous.wholeSheet){
                    Integer type=submenus.get(v);
                    previous.restore(v);
                    if(type!=null)submenus.put(v,type);
                    old=null;
                }else return true;
            }
            // Never layer glass on a parent and its child; keep the existing
            // actual native surface for the lifetime of this popup.
            if(old!=null&&actuallyVisible(old)&&ancestor(old,v)
                    &&previous.wholeSheet&&old.getRootView()==v.getRootView())return true;
            if(old!=null&&actuallyVisible(old)&&(ancestor(old,v)||ancestor(v,old))
                    &&!special(v))return true;
            if(old!=null)previous.restore(old);
        }
        if(installed.containsKey(v))return true;
        Backdrop capture=backdrops.get(host);Frame frame=capture==null?null:capture.clean;
        if(frame==null||frame.w!=host.getWidth()||frame.h!=host.getHeight()){
            if(capture==null)return false;
            int[] pos=new int[2];host.getLocationOnScreen(pos);
            Bitmap solid=Bitmap.createBitmap(2,2,Bitmap.Config.ARGB_8888);solid.eraseColor(probablyDark(v,host)?0xff111216:0xfff3f4f7);
            frame=new Frame(solid,pos[0],pos[1],host.getWidth(),host.getHeight());
        }
        try{
            PanelGlass panel=new PanelGlass(v,host,frame);panel.playerSettings=playerMenu;panel.reelHostCached=reelHost(host)&&visibleId(v,"unified_share_panel")==null&&(descriptionOnly(v)||heading(v,"Clear screen")||playerMenu);
            panel.subscriptionOverflow=subscriptionOverflow;
            if(subscriptionOverflow)panel.dark=hostDark(host);
            installed.put(v,panel);byHost.put(host,panel);panel.bind(v);
            if(installed.get(v)!=panel)return false;
            if(!subscriptionOverflow){
                lastSheetAt.put(host,SystemClock.uptimeMillis());lastSheetHeight.put(host,v.getHeight());
                if(kind==0&&!sessionAlive)mainSheetView.put(host,v);
            }
            Log.i("KrakenGlass","Native menu kind="+kind+" whole="+panel.wholeSheet+" player="+playerMenu
                +" subscriptionOverflow="+subscriptionOverflow+" "+viewTag(v));
            if(panel.wholeSheet)logSheet(v);
            return true;
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel shader unavailable",e);return false;}
    }
    private static String viewTag(View v){
        String id="none";try{if(v.getId()>0)id=v.getResources().getResourceEntryName(v.getId());}
        catch(android.content.res.Resources.NotFoundException ignored){}
        int[] xy=new int[2];v.getLocationOnScreen(xy);
        return v.getClass().getSimpleName()+"/"+id+" "+v.getWidth()+"x"+v.getHeight()+" at "+xy[0]+","+xy[1];
    }
    private static void logSheet(View v){
        StringBuilder b=new StringBuilder("Sheet hierarchy");
        int[] remaining={28};
        describeSheet(v,b,0,remaining);
        Log.i("KrakenGlass",b.toString());
    }
    private static void describeSheet(View v,StringBuilder b,int depth,int[] remaining){
        if(depth>5||remaining[0]--<=0||!v.isShown())return;
        b.append("\n");for(int i=0;i<depth;i++)b.append(' ');b.append(viewTag(v));
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount()&&remaining[0]>0;i++)describeSheet(group.getChildAt(i),b,depth+1,remaining);
        }
    }
    private static final WeakHashMap<View,Boolean> hostThemes=new WeakHashMap<>();
    static boolean navigationDark(View root,View bar){
        int vote=textPolarity(bar,0);
        if(vote!=0)hostThemes.put(root,vote>0);
        return hostDark(root);
    }
    private static boolean hostDark(View root){
        Boolean cached=hostThemes.get(root);
        if(cached!=null)return cached;
        android.view.WindowInsetsController controller=root.getWindowInsetsController();
        if(controller!=null)return (controller.getSystemBarsAppearance()
                &android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS)==0;
        return (root.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    private static boolean probablyDark(View v,View host){
        int vote=textPolarity(v,0);
        if(vote!=0)return vote>0;
        return hostDark(host);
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
    private PanelGlass(View v,View h,Frame frame){
        target=new WeakReference<>(v);host=new WeakReference<>(h);this.frame=frame;
        density=v.getResources().getDisplayMetrics().density;dark=probablyDark(v,h);
        backdrop=bitmapShader(frame.bitmap);videoShader=backdrop;
    }
    private static BitmapShader transparent;
    private static BitmapShader transparentShader(){
        if(transparent==null)transparent=bitmapShader(Bitmap.createBitmap(1,1,Bitmap.Config.ARGB_8888));
        return transparent;
    }
    private static BitmapShader bitmapShader(Bitmap b){
        BitmapShader s=new BitmapShader(b,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        s.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);return s;
    }
    private static void replaceBackground(View v,Drawable drawable){
        int l=v.getPaddingLeft(),t=v.getPaddingTop(),r=v.getPaddingRight(),b=v.getPaddingBottom();
        v.setBackground(drawable);v.setPadding(l,t,r,b);
    }
    private static boolean visibleBackground(View v){
        Drawable d=v.getBackground();
        if(d==null||d.getAlpha()<12)return false;
        if(d instanceof ColorDrawable)return (((ColorDrawable)d).getColor()>>>24)>20;
        return true;
    }
    private void clearBackground(View v){
        if(!backgrounds.containsKey(v)){backgrounds.put(v,v.getBackground());replaceBackground(v,null);}
    }
    private boolean clearDominant(View v,View outer,int depth){
        if(depth>5||!(v instanceof ViewGroup))return false;
        boolean found=false;ViewGroup g=(ViewGroup)v;
        for(int i=0;i<g.getChildCount();i++){
            View child=g.getChildAt(i);
            if(!(child instanceof ViewGroup)||!child.isShown()||child.getWidth()<outer.getWidth()*0.92f||child.getHeight()<outer.getHeight()*0.86f)continue;
            if(visibleBackground(child)){clearBackground(child);found=true;}
            found|=clearDominant(child,outer,depth+1);
        }
        return found;
    }
    private static boolean containsPlayer(View v){
        // A player may attach its surface after the sheet has been measured.
        if(v instanceof android.view.SurfaceView||v instanceof android.view.TextureView)return true;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)
                if(containsPlayer(group.getChildAt(i)))return true;
        }
        return false;
    }
    // Only identifiers are shared. Views still belong to their current window.
    private static final WeakHashMap<android.content.res.Resources,java.util.HashMap<String,Integer>> idsByResources=new WeakHashMap<>();
    private static int viewId(View parent,String name){
        android.content.res.Resources res=parent.getResources();
        java.util.HashMap<String,Integer> ids=idsByResources.get(res);
        if(ids==null){ids=new java.util.HashMap<>();idsByResources.put(res,ids);}
        Integer id=ids.get(name);
        if(id==null){id=res.getIdentifier(name,"id",parent.getContext().getPackageName());ids.put(name,id);}
        return id;
    }
    private static View visibleId(View parent,String name){
        int id=viewId(parent,name);
        View v=id==0?null:parent.findViewById(id);
        return v!=null&&actuallyVisible(v)?v:null;
    }
    private static boolean matchesTitle(String title,String text){
        return title.equalsIgnoreCase(text)||("Comments".equals(title)
            &&text.regionMatches(true,0,"Comments",0,8)&&text.length()>8
            &&!Character.isLetter(text.charAt(8)));
    }
    private static boolean heading(View v,String title){
        if(v==null||!v.isShown())return false;
        String label=String.valueOf(v.getContentDescription()).trim();
        if(matchesTitle(title,label)||label.startsWith(title+",")||label.startsWith(title+"\n"))return true;
        if(v instanceof android.widget.TextView&&matchesTitle(title,
                String.valueOf(((android.widget.TextView)v).getText()).trim()))return true;
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)
                if(heading(group.getChildAt(i),title))return true;
        }
        return false;
    }
    private static boolean comments(View v){
        return visibleId(v,"comment_dialog_root")!=null||visibleId(v,"comments_header")!=null||visibleId(v,"comments_header_layout")!=null||visibleId(v,"comments_title")!=null
            ||heading(visibleId(v,"engagement_panel_top_bar"),"Comments")||heading(visibleId(v,"engagement_panel_header"),"Comments");
    }
    private static boolean descriptionOnly(View v){
        return !comments(v)&&(heading(v,"Description")
            ||visibleId(v,"expanded_description")!=null);
    }
    private static boolean safePanel(View v,View host){
        if(v==host||containsPlayer(v))return false;
        if(v.getRootView()==host.getRootView()&&visibleId(v,"bottom_bar_container")!=null)return false;
        if(v.getHeight()>host.getHeight()*.88f&&tallShorts(v,host))return true;
        boolean narrow=v.getWidth()<host.getWidth()*0.82f;
        if(v.getHeight()>=host.getHeight()*0.90f&&!(narrow&&(host.getWidth()>host.getHeight()||v.getRootView()!=host.getRootView())))return false;
        if(v.getRootView()==host.getRootView()&&v.getWidth()>host.getWidth()*0.90f&&v.getHeight()>host.getHeight()*0.88f)return false;
        if(comments(v))return false;
        if(v.getRootView()!=host.getRootView()&&comments(v.getRootView()))return false;
        // Only the native list registered by the quality fragment is allowed.
        if(special(v))return true;
        if((visibleId(v,"shorts_engagement_panel_top_bar")!=null||visibleId(v,"engagement_panel_top_bar")!=null)&&shortsDescription(v.getRootView(),host)==v)return true;
        if(v.getRootView()!=host.getRootView()){
            View panel=visibleId(v,"engagement_panel");
            return panel==null||namedSheet(panel,host)||namedSheet(v,host);
        }
        for(View node=v;node!=null&&node!=host;){
            if(node.getId()>0)try{
                String name=node.getResources().getResourceEntryName(node.getId());
                for(String id:PANEL_IDS)if(id.equals(name)&&namedSheet(node,host))return true;
                for(String id:POPUP_SHEETS)if(id.equals(name)&&reelHost(host)&&namedSheet(v,host))return true;
                for(String id:SHEETS)if(id.equals(name))return true;
                if(host.getWidth()>host.getHeight()&&v.getWidth()<host.getWidth()*0.82f)
                    for(String id:POPUP_SHEETS)if(id.equals(name))return true;
            }catch(android.content.res.Resources.NotFoundException ignored){}
            ViewParent parent=node.getParent();node=parent instanceof View?(View)parent:null;
        }
        return false;
    }
    private static boolean paintedContent(View v,int depth){
        if(v.getClass().getName().contains("Litho"))return true;
        if(depth<7&&v instanceof ViewGroup){
            ViewGroup g=(ViewGroup)v;
            for(int i=0;i<g.getChildCount();i++){
                View child=g.getChildAt(i);
                if(child.isShown()&&paintedContent(child,depth+1))return true;
            }
        }
        return false;
    }
    private boolean hardwareMenu(View v){
        View h=host.get();
        return h!=null&&(h.getWidth()>h.getHeight()||reelHost(h));
    }
    // Quality headers, recycled rows and the speed grid have separate plates.
    // Preserve small controls, selectable drawables and non-neutral artwork.
    private void clearPlates(View v,int width,int depth){
        if(depth>12||v.getWidth()<width*.72f||!v.isShown())return;
        Drawable d=v.getBackground();
        if(d instanceof ColorDrawable){
            int color=((ColorDrawable)d).getColor();
            int r=(color>>16)&255,g=(color>>8)&255,b=color&255;
            if((color>>>24)>210&&(Math.max(r,Math.max(g,b))<65||Math.min(r,Math.min(g,b))>225))
                clearBackground(v);
        }
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)clearPlates(group.getChildAt(i),width,depth+1);
        }
    }
    // The outer shell can be a stationary full-height coordinator while the
    // actual sheet content translates inside it during drag/expand. Track
    // the union of the sheet's sections (header + list + footer, or slider
    // + preset grid) so the glass box moves with the text and never clips
    // a section out of the mask.
    private void contentBounds(View v,int depth,float[] out){
        out[0]=0;out[1]=v.getHeight();
        if(depth>8||!(v instanceof ViewGroup))return;
        ViewGroup g=(ViewGroup)v;
        float top=Float.MAX_VALUE,bottom=0;int sections=0;View dominant=null;
        for(int i=0;i<g.getChildCount();i++){
            View child=g.getChildAt(i);
            if(child.getVisibility()!=View.VISIBLE||child.getAlpha()<0.05f
                    ||child.getWidth()<v.getWidth()*.32f||child.getHeight()<1)continue;
            // A full-height plain plate is a background/dim layer, not a
            // section; including it would pin the mask to the whole shell.
            if(!(child instanceof ViewGroup)&&child.getHeight()>=v.getHeight()*.92f
                    &&g.getChildCount()>1)continue;
            sections++;
            if(child.getWidth()>=v.getWidth()*.90f&&child.getHeight()>=v.getHeight()*.90f)
                dominant=child;
            top=Math.min(top,child.getTop()+child.getTranslationY());
            bottom=Math.max(bottom,child.getBottom()+child.getTranslationY());
        }
        if(sections==0)return;
        if(dominant!=null&&sections==1){
            float offset=dominant.getTranslationY()+dominant.getTop()-v.getScrollY()-v.getPaddingTop();
            float[] inner=new float[2];
            contentBounds(dominant,depth+1,inner);
            out[0]=Math.max(0,offset+inner[0]);
            out[1]=Math.min(v.getHeight(),offset+inner[1]);
        }else{
            out[0]=Math.max(0,top-v.getScrollY()-v.getPaddingTop());
            out[1]=Math.min(v.getHeight(),bottom-v.getScrollY()-v.getPaddingTop());
        }
        // Content entirely outside the shell (speed sheet still below the
        // screen during entry) is empty bounds at the nearest edge, never
        // a fake full-height 0..height: the fake bounds made entry look
        // like exit and restored the panel, so glass worked when the
        // sheet installed late (content already in) and vanished when it
        // installed early (content still below the screen).
        out[0]=Math.max(0,Math.min(v.getHeight(),out[0]));
        out[1]=Math.max(out[0],Math.min(v.getHeight(),out[1]));
    }
    private final WeakHashMap<android.widget.AbsListView,Integer> listColors=new WeakHashMap<>();
    // Quality header/list/rows carry independent opaque plates. Clear them
    // (restored on dismiss) so the glass shows through instead of black.
    private void clearQualityRows(View v,int width,int depth){
        if(depth>14||!v.isShown()||v.getWidth()<width*.65f)return;
        if(v instanceof android.widget.AbsListView){
            android.widget.AbsListView list=(android.widget.AbsListView)v;
            if(list.getCacheColorHint()!=0){
                if(!listColors.containsKey(list))listColors.put(list,list.getCacheColorHint());
                list.setCacheColorHint(0);
            }
        }
        Drawable bg=v.getBackground();
        if(bg!=null&&bg!=nativeGlass&&!(bg instanceof android.graphics.drawable.RippleDrawable)
                &&!(v instanceof android.widget.ImageView)&&v.getHeight()>12*density){
            // Recycled rows can regain an opaque plate; clear it again while
            // keeping the first original for restore on dismiss.
            if(!backgrounds.containsKey(v))backgrounds.put(v,bg);
            replaceBackground(v,null);
        }
        if(v instanceof ViewGroup){
            ViewGroup group=(ViewGroup)v;
            for(int i=0;i<group.getChildCount();i++)clearQualityRows(group.getChildAt(i),width,depth+1);
        }
    }
    private SheetFinish finish;
    private final class SheetFinish extends Drawable{
        final android.graphics.RenderNode node=new android.graphics.RenderNode("KrakenSheetContent");
        final Drawable original;
        boolean recording;
        SheetFinish(View v){original=v.getForeground();}
        void record(View v){
            int w=v.getWidth(),h=v.getHeight();
            node.setPosition(0,0,w,h);
            Canvas canvas=node.beginRecording(w,h);
            recording=true;
            try{canvas.translate(-v.getScrollX(),-v.getScrollY());v.draw(canvas);}
            finally{recording=false;node.endRecording();}
        }
        @Override public void draw(Canvas canvas){
            if(recording||!canvas.isHardwareAccelerated()||!node.hasDisplayList()){
                if(original!=null){original.setBounds(getBounds());original.draw(canvas);}
                return;
            }
            int save=canvas.save();canvas.translate(getBounds().left,getBounds().top);
            canvas.drawRenderNode(node);canvas.restoreToCount(save);
        }
        @Override public void setAlpha(int alpha){}
        @Override public void setColorFilter(ColorFilter filter){}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private void attachNativeBackground(View v){
        // Keep baked surface pixels for the compositor's foreground mask.
        // PopupBackgroundView can contain the original rounded opaque plate.
        // Clear only a close-fitting ancestor, preserving its layout and padding.
        for(ViewParent p=v.getParent();p instanceof View;p=p.getParent()){
            View wrapper=(View)p;if(wrapper==host.get()||wrapper.getRootView()==host.get()||containsPlayer(wrapper))break;
            if(wrapper.getWidth()>v.getWidth()*1.40f||wrapper.getHeight()>v.getHeight()*2.0f)break;
            if(wrapper.getBackground()!=null)clearBackground(wrapper);
        }
        // The quality list has independent header/list backgrounds; composite
        // the whole registered surface so opaque child rows cannot hide the glass.
        Integer type=submenus.get(v);
        wholeSheet=qualityViews.containsKey(v)||type!=null&&(type==1||type==2||type==3);
        if(wholeSheet)return; // compositor runs on the entire native moving View.
        if(special(v)||reelHostCached){
            finish=new SheetFinish(v);
            v.setForeground(finish);
            return;
        }
        if(hardwareMenu(v)||paintedContent(v,0)||v.getRootView()!=host.get()&&v.getHeight()<240f*density)return;
        // Prefer replacing a real native panel drawable. No RenderEffect is
        // applied to glyphs/icons in this path, including white share-app logos.
        boolean found=visibleBackground(v);
        found|=clearDominant(v,v,0);
        if(found){
            if(!backgrounds.containsKey(v))backgrounds.put(v,v.getBackground());
            nativeGlass=new GlassBackground();replaceBackground(v,nativeGlass);
        }
    }
    private final class GlassBackground extends Drawable {
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas canvas){paint.setShader(shader);canvas.drawRect(getBounds(),paint);}
        @Override public void setAlpha(int a){paint.setAlpha(a);}
        @Override public void setColorFilter(ColorFilter f){paint.setColorFilter(f);}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private final android.view.Choreographer.FrameCallback tick=new android.view.Choreographer.FrameCallback(){
        long due;
        @Override public void doFrame(long time){
            if(!running)return;
            View v=target.get(),h=host.get();
            if(v==null||h==null||!enabled()||!actuallyVisible(v)){restore(v);return;}
            if(!subscriptionOverflow)lastSheetAt.put(h,SystemClock.uptimeMillis());
            android.view.Choreographer clock=android.view.Choreographer.getInstance();
            if(running)clock.postFrameCallback(this);
            // Track sheet motion on every vsync: if the shell or its content
            // moved/resized, redraw so the glass box follows the text.
            v.getLocationOnScreen(xy);
            int kind=submenus.containsKey(v)?submenus.get(v):qualityViews.containsKey(v)?1:0;
            if(subscriptionOverflow){contentBounds[0]=0;contentBounds[1]=v.getHeight();}
            else contentBounds(v,0,contentBounds);
            // Glass rides the sheet for the whole dismissal. Restoring
            // once content had translated 35% of the shell height dropped
            // the glass at the start of the swipe-down, leaving the
            // native black sheet visible for the rest of the exit (and
            // re-opening settings brought glass back, so it read as
            // falling back to non-glass). The mask tracks contentTop
            // every vsync, so no empty box is left behind; restore only
            // when no real content remains in the shell. Empty bounds
            // before content was ever seen mean the sheet is still
            // entering from below and must not be restored.
            boolean validContent=contentBounds[1]-contentBounds[0]>=24*density;
            if(validContent)seenContent=true;
            if(!subscriptionOverflow&&seenContent&&!validContent){restore(v);return;}
            if(xy[0]!=lastX||xy[1]!=lastY||v.getWidth()!=lastW||v.getHeight()!=lastH
                    ||Math.abs(contentBounds[0]-lastContentTop)>0.5f
                    ||Math.abs(contentBounds[1]-lastContentBottom)>0.5f){
                lastGeometryChange=SystemClock.uptimeMillis();
                v.invalidate();
            }
            if(time+500000L<due)return;
            Backdrop b=backdrops.get(h);
            boolean live=false;
            if(b!=null){
                if(b.externalOpen(h))b.captureWindow(120);
                live=b.captureVideo(v);
            }
            if(live||videoFrame!=null)v.invalidate();
            long period=live?16666667L:83333333L;
            due=due==0||time-due>=period?time+period:due+period;
        }
    };
    private void restore(View v){
        running=false;android.view.Choreographer.getInstance().removeFrameCallback(tick);
        if(observer!=null&&observer.isAlive())observer.removeOnPreDrawListener(this);
        observer=null;View h=host.get();if(h!=null&&playerSettings){lastPlayerMenu.put(h,SystemClock.uptimeMillis());probeDialog(h);}
        if(h!=null&&byHost.get(h)==this)byHost.remove(h);
        if(v!=null){
            v.removeOnAttachStateChangeListener(this);
            if(installed.get(v)==this){
                installed.remove(v);submenus.remove(v);
                if(finish!=null){
                    if(v.getForeground()==finish)v.setForeground(finish.original);
                    finish.node.discardDisplayList();finish=null;
                }else if(nativeGlass==null)v.setRenderEffect(null);
            }
        }
        for(java.util.Map.Entry<View,Drawable> e:new java.util.ArrayList<>(backgrounds.entrySet())){
            View child=e.getKey();if(child!=null&&(child.getBackground()==null||child.getBackground()==nativeGlass))replaceBackground(child,e.getValue());
        }
        backgrounds.clear();
        for(java.util.Map.Entry<android.widget.AbsListView,Integer> e:listColors.entrySet())
            if(e.getKey()!=null&&e.getKey().getCacheColorHint()==0)e.getKey().setCacheColorHint(e.getValue());
        listColors.clear();
    }
    private void bind(View v){
        attachNativeBackground(v);
        requested=frame;observer=v.getViewTreeObserver();observer.addOnPreDrawListener(this);
        v.addOnAttachStateChangeListener(this);onPreDraw();v.invalidate();
        if(installed.get(v)==this){running=true;soften(frame);android.view.Choreographer.getInstance().postFrameCallback(tick);}
    }
    @Override public void onViewAttachedToWindow(View v){}
    @Override public void onViewDetachedFromWindow(View v){restore(v);}
    @Override public boolean onPreDraw(){
        View v=target.get(),h=host.get();
        if(v==null||h==null||!enabled()||!actuallyVisible(v)){restore(v);return true;}
        long now=SystemClock.uptimeMillis();
        if(now-lastValidation>=(wholeSheet?500:100)){lastValidation=now;if(!safePanel(v,h)){restore(v);return true;}}
        try{
            int w=v.getWidth(),height=v.getHeight();if(w<=0||height<=0)return true;
            v.getLocationOnScreen(xy);int x=xy[0],y=xy[1];
            Backdrop b=backdrops.get(h);
            Frame fresh=b==null?null:b.clean;VideoFrame vf=b==null?null:b.video;
            boolean themeChanged=false;
            if(!subscriptionOverflow&&now-lastThemeCheck>=500){lastThemeCheck=now;boolean nextDark=probablyDark(v,h);themeChanged=nextDark!=dark;dark=nextDark;}
            if(fresh!=null&&fresh!=requested&&fresh.w==h.getWidth()&&fresh.h==h.getHeight())soften(fresh);
            boolean videoChanged=vf!=videoFrame;
            int kind=submenus.containsKey(v)?submenus.get(v):qualityViews.containsKey(v)?1:0;
            if(kind==0&&reelHostCached)kind=4;
            if(kind==3&&lastKind!=3){
                Labels current=new Labels();current.visit(v,0);
                if(current.kind()==1||registeredQuality(v.getRootView(),h)!=null){submenus.put(v,1);kind=1;}
            }
            boolean resync=wholeSheet&&kind==1&&now-lastSurfaceCheck>=160&&now-lastGeometryChange>=160;
            if(resync){
                lastSurfaceCheck=now;
                View registered=kind==1?registeredQuality(v.getRootView(),h):null;
                View complete=outerSubmenu(registered!=null?registered:v,h,kind);
                if(complete!=v&&ancestor(complete,v)){
                    complete.post(()->{if(actuallyVisible(complete))install(complete,h);});
                }
            }
            // The anchored overflow's viewport is the surface. Scrolling its
            // rows (including an edge stretch) must never resize the glass.
            if(subscriptionOverflow){contentBounds[0]=0;contentBounds[1]=height;}
            else contentBounds(v,0,contentBounds);
            float contentTop=contentBounds[0],contentBottom=contentBounds[1];
            boolean validContent=contentBottom-contentTop>=24*density;
            if(validContent)seenContent=true;
            boolean boundsChanged=Math.abs(contentTop-lastContentTop)>0.5f
                ||Math.abs(contentBottom-lastContentBottom)>0.5f;
            if(boundsChanged)lastGeometryChange=now;
            lastContentTop=contentTop;lastContentBottom=contentBottom;
            if(kind==1||kind==3)clearQualityRows(v,w,0);
            boolean modeChanged=kind!=lastKind||boundsChanged;
            if(kind!=lastKind)Log.i("KrakenGlass","Sheet kind="+kind+" whole="+wholeSheet+" "+viewTag(v)
                +" content="+Math.round(contentTop)+".."+Math.round(contentBottom)
                +" frame="+frame.bitmap.getWidth()+"x"+frame.bitmap.getHeight()
                +" at "+frame.x+","+frame.y+" dark="+dark);
            lastKind=kind;
            // No content in the shell yet (entry): empty mask at the
            // bottom edge, so no glass box flashes ahead of the sheet.
            shader.setFloatUniform("sheetTop",kind>=1&&kind<=3?(validContent?contentTop:height):0f);
            // Bottom sheets are bottom-anchored: never let the mask bottom
            // clip the footer/More row when content scrolls under it.
            shader.setFloatUniform("sheetBottom",height);
            if(finish!=null){
                if(v.getForeground()!=finish){restore(v);return true;}
                finish.record(v);
            }else if(!wholeSheet&&modeChanged&&kind!=0&&nativeGlass==null)clearPlates(v,w,0);
            if(!modeChanged&&!themeChanged&&!videoChanged&&x==lastX&&y==lastY&&w==lastW&&height==lastH){
                if(resync&&sheetEffect!=null)v.setRenderEffect(sheetEffect);
                return true;
            }

            if(videoChanged){videoFrame=vf;videoShader=vf!=null?bitmapShader(vf.bitmap):backdrop;}
            lastX=x;lastY=y;lastW=w;lastH=height;
            matrix.setScale(frame.w/(float)frame.bitmap.getWidth(),frame.h/(float)frame.bitmap.getHeight());
            matrix.postTranslate(frame.x-x,frame.y-y);backdrop.setLocalMatrix(matrix);
            shader.setInputShader("backdrop",backdrop);
            // Large radii have already been filtered before bilinear upsampling.
            shader.setFloatUniform("videoBlur",Math.min(5f,KrakenSettings.menuBlur()));
            if(videoFrame!=null){
                Rect f=videoFrame.full,r=videoFrame.visible;
                Matrix vm=new Matrix();vm.setScale(f.width()/(float)videoFrame.bitmap.getWidth(),f.height()/(float)videoFrame.bitmap.getHeight());
                vm.postTranslate(f.left-x,f.top-y);videoShader.setLocalMatrix(vm);
                shader.setInputShader("video",videoShader);
                shader.setFloatUniform("videoArea",r.left-x,r.top-y,r.right-x,r.bottom-y);
                shader.setFloatUniform("hasVideo",1f);
            }else{
                shader.setInputShader("video",backdrop);shader.setFloatUniform("videoArea",0f,0f,0f,0f);shader.setFloatUniform("hasVideo",0f);
            }
            shader.setFloatUniform("size",w,height);shader.setFloatUniform("density",density);
            shader.setFloatUniform("radius",Math.min(24*density,height*0.5f));
            shader.setFloatUniform("dark",dark?1:0);
            shader.setFloatUniform("forceSurface",subscriptionOverflow?5f:(float)kind);
            shader.setFloatUniform("strengthScale",KrakenSettings.menuStrength()/100f);
            shader.setFloatUniform("chromatic",KrakenSettings.chromatic()?1:0);
            shader.setFloatUniform("opacity",KrakenSettings.menuOpacity()/100f);
            if(nativeGlass!=null){
                // The runtime shader's source is transparent: only the native background
                // is drawn. Native menu content is rendered by Android on top.
                shader.setInputShader("scene",transparentShader());
                nativeGlass.invalidateSelf();
            }else if(finish!=null){
                finish.node.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader,"scene"));
                finish.invalidateSelf();
            }else{
                sheetEffect=RenderEffect.createRuntimeShaderEffect(shader,"scene");
                v.setRenderEffect(sheetEffect);
            }
        }catch(RuntimeException|LinkageError e){restore(v);Log.w("KrakenGlass","Native menu compositor failed",e);}
        return true;
    }
}
