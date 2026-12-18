package dev.kraken.glass;

import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.util.Log;

/** No references to the official Morphe runtime. All Android 13 APIs are isolated. */
public final class GlassBridge {
    private GlassBridge() {}
    public static void attach(View bar) {
        if (Build.VERSION.SDK_INT < 33 || bar == null) return;
        // A chained constructor can return while the outer constructor is still initializing.
        // Posting ensures layout and native listeners are ready before installing the renderer.
        bar.post(() -> {
            try { KrakenSettings.init(bar.getContext()); density=bar.getResources().getDisplayMetrics().density; GlassController.attach(bar); refreshBottomRoom(); }
            catch (RuntimeException | LinkageError e) { Log.w("KrakenGlass", "Stock navigation retained", e); }
        });
    }
    public static void selected(View tab, boolean selected) {
        if (Build.VERSION.SDK_INT < 33 || tab == null) return;
        try { GlassController.selection(tab, selected); }
        catch (RuntimeException | LinkageError e) { Log.w("KrakenGlass", "Selection hook failed", e); }
    }
    public static boolean touch(View bar, MotionEvent event) {
        if (Build.VERSION.SDK_INT < 33 || bar == null || event == null) return false;
        try { GlassController.attach(bar); return GlassController.touch(bar, event); }
        catch (RuntimeException | LinkageError e) { Log.w("KrakenGlass", "Touch hook failed", e); return false; }
    }
    public static void popupShown(Object popup){if(Build.VERSION.SDK_INT>=33)PanelGlass.shown(popup);}
    public static void shortsRoot(View view){if(Build.VERSION.SDK_INT>=33)PlayerClearance.registerShorts(view);}
    public static void shortsController(Object c){if(Build.VERSION.SDK_INT>=33)PlayerClearance.registerShortsController(c);}
    public static int shortsBottomRoom(int room){return Build.VERSION.SDK_INT>=33?PlayerClearance.shortsBottomRoom(room):room;}
    private static java.lang.ref.WeakReference<Object> publisher=new java.lang.ref.WeakReference<>(null);
    private static Enum<?> kind;
    private static int nativeHeight,reportedHeight;
    private static boolean shortsActive;
    static void setShortsActive(boolean active){if(shortsActive!=active){shortsActive=active;refreshBottomRoom();}}
    private static float density=android.content.res.Resources.getSystem().getDisplayMetrics().density;
    public static int bottomHeight(Object owner,Enum<?> type,int height){
        if(type==null||!"PIVOT_BAR".equals(type.name()))return height;
        publisher=new java.lang.ref.WeakReference<>(owner);kind=type;nativeHeight=height;
        int extra=0;
        if(Build.VERSION.SDK_INT>=33&&KrakenSettings.enabled()&&!shortsActive&&height>0){
            extra=Math.max(0,Math.round((KrakenSettings.gap()+16)*density-height*(1-KrakenSettings.size()/100f)));
        }
        reportedHeight=height+extra;
        return reportedHeight;
    }
    static void refreshBottomRoom(){
        Object owner=publisher.get();Enum<?> type=kind;
        if(owner==null||type==null||nativeHeight<=0)return;
        int target=nativeHeight;
        if(KrakenSettings.enabled()&&!shortsActive)target+=Math.max(0,Math.round((KrakenSettings.gap()+16)*density-nativeHeight*(1-KrakenSettings.size()/100f)));
        if(target==reportedHeight)return;
        try{
            java.lang.reflect.Method m=owner.getClass().getDeclaredMethod("f",type.getDeclaringClass(),int.class);
            m.setAccessible(true);m.invoke(owner,type,nativeHeight);
        }catch(ReflectiveOperationException|RuntimeException e){Log.w("KrakenGlass","Bottom room refresh failed",e);}
    }
}
