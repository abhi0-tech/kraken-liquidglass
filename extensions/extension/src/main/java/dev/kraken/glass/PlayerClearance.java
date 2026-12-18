package dev.kraken.glass;

import android.graphics.Rect;
import android.graphics.RectF;
import android.view.View;
import android.view.ViewParent;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;

/** Direct clearance for the verified Shorts fragment and docked mini-player container. */
final class PlayerClearance {
    private static WeakReference<View> shortsRoot=new WeakReference<>(null);
    private static Field miniContainerField;
    private static boolean searchedMiniField;
    private final int[] xy=new int[2];
    private final Rect visible=new Rect();
    private View paddedShorts, shiftedMini;
    private int basePadding,appliedPadding;
    private float baseTranslation,appliedTranslation;
    private int watchPlayerId;
    private View idRoot;
    static void registerShorts(View view){if(view!=null)shortsRoot=new WeakReference<>(view);}
    void apply(View root,View bar,RectF glass,float density,float liftedTop){
        if(root==null)return;
        // Both content types keep a small physical gap above the resting glass.
        float ceiling=glass.top-6*density;
        applyShorts(root,bar,ceiling);
        applyMini(root,bar,Math.min(ceiling,liftedTop-6*density),density);
    }
    private void applyShorts(View root,View bar,float ceiling){
        View v=shortsRoot.get();
        if(v==null||v.getRootView()!=root||!v.isShown()||!v.isAttachedToWindow()||contains(v,bar)
            ||!v.getGlobalVisibleRect(visible)||visible.height()<root.getHeight()/3){
            restoreShorts();return;
        }
        if(paddedShorts!=v){restoreShorts();paddedShorts=v;basePadding=appliedPadding=v.getPaddingBottom();}
        int current=v.getPaddingBottom();
        if(current!=appliedPadding)basePadding=current;
        v.getLocationInWindow(xy);
        int target=Math.max(basePadding,Math.max(0,(int)Math.ceil(xy[1]+v.getHeight()-ceiling)));
        // Avoid modifying a fragment that is not laid out as the full-height Shorts player.
        if(target>v.getHeight()/3){restoreShorts();return;}
        if(current!=target)v.setPadding(v.getPaddingLeft(),v.getPaddingTop(),v.getPaddingRight(),target);
        appliedPadding=target;
    }
    private void applyMini(View root,View bar,float ceiling,float density){
        View mini=miniContainer(root,bar,density);
        if(mini==null){restoreMini();return;}
        if(shiftedMini!=mini){restoreMini();shiftedMini=mini;baseTranslation=appliedTranslation=mini.getTranslationY();}
        float current=mini.getTranslationY();
        if(Math.abs(current-appliedTranslation)>0.75f)baseTranslation=current;
        mini.getLocationInWindow(xy);
        float bottom=xy[1]+mini.getHeight()*mini.getScaleY();
        float target=Math.min(baseTranslation,current+ceiling-bottom);
        if(Math.abs(current-target)>0.6f)mini.setTranslationY(target);
        appliedTranslation=mini.getTranslationY();
    }
    private View miniContainer(View root,View bar,float density){
        if(!searchedMiniField){
            searchedMiniField=true;
            try{
                Class<?> cls=Class.forName("app.morphe.extension.youtube.patches.MinimalMiniplayerPatch");
                miniContainerField=cls.getDeclaredField("barContainerRef");miniContainerField.setAccessible(true);
            }catch(ReflectiveOperationException|LinkageError|RuntimeException ignored){}
        }
        if(miniContainerField!=null){
            try{
                Object value=miniContainerField.get(null);
                Object v=value instanceof WeakReference?((WeakReference<?>)value).get():null;
                if(v instanceof View&&isMini((View)v,root,bar,density))return (View)v;
            }catch(ReflectiveOperationException|RuntimeException ignored){}
        }
        // The APK's miniplayer extension resolves the same watch_player resource and parent.
        if(idRoot!=root){idRoot=root;watchPlayerId=root.getResources().getIdentifier("watch_player","id",root.getContext().getPackageName());}
        if(watchPlayerId==0)return null;
        View player=root.findViewById(watchPlayerId);
        View best=null;
        for(int i=0;player!=null&&i<6;i++){
            if(isMini(player,root,bar,density))best=player;
            ViewParent parent=player.getParent();player=parent instanceof View?(View)parent:null;
        }
        return best;
    }
    private boolean isMini(View v,View root,View bar,float density){
        if(v==root||v==bar||v.getRootView()!=root||contains(v,bar)||!v.isAttachedToWindow()||!v.isShown()||v.getAlpha()<0.05f
            ||v.getWidth()<root.getWidth()*0.45f||v.getHeight()<18*density||v.getHeight()>Math.min(root.getHeight()*0.28f,150*density))return false;
        v.getLocationInWindow(xy);int bottom=xy[1]+v.getHeight();
        root.getLocationInWindow(xy);
        return bottom>xy[1]+root.getHeight()*0.55f;
    }
    private static boolean contains(View ancestor,View child){
        for(View v=child;v!=null;){if(v==ancestor)return true;ViewParent p=v.getParent();v=p instanceof View?(View)p:null;}
        return false;
    }
    private void restoreShorts(){
        if(paddedShorts!=null&&paddedShorts.getPaddingBottom()==appliedPadding)
            paddedShorts.setPadding(paddedShorts.getPaddingLeft(),paddedShorts.getPaddingTop(),paddedShorts.getPaddingRight(),basePadding);
        paddedShorts=null;
    }
    private void restoreMini(){
        if(shiftedMini!=null&&Math.abs(shiftedMini.getTranslationY()-appliedTranslation)<0.75f)shiftedMini.setTranslationY(baseTranslation);
        shiftedMini=null;
    }
    void restore(){restoreShorts();restoreMini();idRoot=null;watchPlayerId=0;}
}
