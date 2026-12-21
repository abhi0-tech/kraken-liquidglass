package dev.kraken.glass;

import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.util.Log;

/** No references to the official Morphe runtime. All Android 13 APIs are isolated. */
public final class GlassBridge {
    private GlassBridge() {}
    private static boolean loggedBottomRoom;
    public static void attach(View bar) {
        if (Build.VERSION.SDK_INT < 33 || bar == null) return;
        // A chained constructor can return while the outer constructor is still initializing.
        // Posting ensures layout and native listeners are ready before installing the renderer.
        bar.post(() -> {
            try { KrakenSettings.init(bar.getContext()); PanelGlass.watch(bar.getContext()); GlassController.attach(bar); refreshBottomRoom(); }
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
    public static void sheetWindow(android.view.Window window){
        if(Build.VERSION.SDK_INT>=33)try{PanelGlass.sheetWindow(window);}
        catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Native submenu window hook unavailable",e);}
    }
    public static void qualityView(View view){
        if(Build.VERSION.SDK_INT>=33&&view!=null)try{PanelGlass.qualityView(view);}
        catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Quality sheet hook unavailable",e);}
    }
    public static void popupShown(Object popup){if(Build.VERSION.SDK_INT>=33)PanelGlass.shown(popup);}
    public static void shortsRoot(View view){if(Build.VERSION.SDK_INT>=33)PlayerClearance.registerShorts(view);}
    public static void shortsViewport(View v){if(Build.VERSION.SDK_INT>=33)PlayerClearance.registerViewport(v);}
    public static void shortsController(Object c){if(Build.VERSION.SDK_INT>=33)PlayerClearance.registerShortsController(c);}
    public static int shortsBottomRoom(int room){return Build.VERSION.SDK_INT>=33?PlayerClearance.shortsBottomRoom(room):room;}
    static void setShortsActive(boolean active){}
    public static int bottomHeight(Object owner,Enum<?> type,int height){
        // Native bottom-UI height publisher. Only the pivot bar's room
        // grows, to the capsule's full footprint, so the stock
        // miniplayer (and anything else reserving bottom room) sits
        // above the floating capsule instead of under it. The
        // miniplayer's own height type is never inflated.
        if(Build.VERSION.SDK_INT<33||type==null||!KrakenSettings.enabled())return height;
        String name=type.name();
        if(name.contains("PIVOT")||name.contains("NAVIGATION")){
            int room=Math.max(height,GlassController.bottomRoom());
            if(room!=height&&!loggedBottomRoom){
                loggedBottomRoom=true;
                Log.i("KrakenGlass","Bottom room "+name+" "+height+" -> "+room);
            }
            return room;
        }
        return height;
    }
    static void refreshBottomRoom(){}
}
