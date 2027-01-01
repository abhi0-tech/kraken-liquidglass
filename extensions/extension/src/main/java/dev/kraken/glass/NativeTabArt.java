package dev.kraken.glass;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;
import java.util.LinkedHashMap;

/** Local snapshots of native artwork; no view selection changes or account/network access. */
final class NativeTabArt {
    private NativeTabArt(){}
    private static final LinkedHashMap<String,NavbarVisuals.Tab[]> bank=new LinkedHashMap<>(24,.75f,true);
    static int revision;
    static NavbarVisuals.Tab variant(String key,boolean selected){
        if(key==null)return null;
        NavbarVisuals.Tab[] pair=bank.get(key);
        NavbarVisuals.Tab tab=pair==null?null:pair[selected?1:0];
        return tab!=null&&tab.hasArtwork()?tab:null;
    }
    static void remember(NavbarVisuals.Tab tab,boolean selected){
        if(tab==null||!tab.hasArtwork()||tab.key==null)return;
        NavbarVisuals.Tab[] pair=bank.get(tab.key);
        if(pair==null){pair=new NavbarVisuals.Tab[2];bank.put(tab.key,pair);}
        pair[selected?1:0]=tab;revision++;
        while(bank.size()>24)bank.remove(bank.keySet().iterator().next());
    }
    static int avatarStamp(ImageView image){
        Drawable drawable=image==null?null:image.getDrawable();
        int stamp=System.identityHashCode(drawable);
        if(drawable instanceof BitmapDrawable){
            Bitmap b=((BitmapDrawable)drawable).getBitmap();
            if(b!=null&&!b.isRecycled())stamp=31*stamp+b.getGenerationId();
        }
        return stamp;
    }
    /** Copy the actual already-loaded native account image, never fetch a profile URL. */
    static Bitmap avatar(ImageView image){
        if(image==null)return null;
        Drawable drawable=image.getDrawable();
        if(drawable==null)return null;
        Bitmap owned=null;
        try{
            owned=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);
            owned.setDensity(Bitmap.DENSITY_NONE);
            Canvas c=new Canvas(owned);
            Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
            if(drawable instanceof BitmapDrawable){
                Bitmap source=((BitmapDrawable)drawable).getBitmap();
                if(source==null||source.isRecycled()){owned.recycle();return null;}
                Bitmap converted=null;
                try{
                    if(source.getConfig()==Bitmap.Config.HARDWARE){converted=source.copy(Bitmap.Config.ARGB_8888,false);source=converted;}
                    if(source==null){owned.recycle();return null;}
                    int side=Math.min(source.getWidth(),source.getHeight());
                    Rect src=new Rect((source.getWidth()-side)/2,(source.getHeight()-side)/2,
                        (source.getWidth()+side)/2,(source.getHeight()+side)/2);
                    c.drawBitmap(source,src,new RectF(0,0,128,128),paint);
                }finally{if(converted!=null)converted.recycle();}
            }else{
                // Some account images use a custom rounded Drawable. Draw a
                // clone when possible, preserving the actual native bitmap.
                Drawable.ConstantState state=drawable.getConstantState();
                Drawable clone=state==null?null:state.newDrawable(image.getResources(),image.getContext().getTheme());
                if(clone!=null){clone.setState(drawable.getState());clone.setBounds(0,0,128,128);clone.draw(c);}
                else{
                    Rect b=drawable.getBounds();
                    if(b.isEmpty()){owned.recycle();return null;}
                    c.scale(128f/b.width(),128f/b.height());c.translate(-b.left,-b.top);drawable.draw(c);
                }
            }
            // Reject placeholders that rendered completely transparent.
            int[] pixels=new int[128*128];owned.getPixels(pixels,0,128,0,0,128,128);
            int ink=0;for(int pixel:pixels)if((pixel>>>24)>32)ink++;
            if(ink<256){owned.recycle();return null;}
            return owned;
        }catch(RuntimeException|LinkageError e){if(owned!=null)owned.recycle();return null;}
    }
    private static int[] stateFor(int[] original,boolean selected){
        int[] result=new int[original.length+2];int n=0;
        for(int value:original)if(value!=android.R.attr.state_selected&&value!=-android.R.attr.state_selected
                &&value!=android.R.attr.state_activated&&value!=-android.R.attr.state_activated&&value!=0)result[n++]=value;
        if(selected){result[n++]=android.R.attr.state_selected;result[n++]=android.R.attr.state_activated;}
        return java.util.Arrays.copyOf(result,n);
    }
    /** Resolve a real native selected/unselected drawable without altering the View. */
    private static Drawable alternate(ImageView image,boolean selected,String role,boolean dark){
        Drawable original=image.getDrawable();if(original==null)return null;
        Drawable.ConstantState cs=original.getConstantState();
        if(cs!=null&&original.isStateful()){
            Drawable clone=cs.newDrawable(image.getResources(),image.getContext().getTheme()).mutate();
            clone.setState(stateFor(original.getState(),!selected));clone.jumpToCurrentState();
            Drawable before=clone.getCurrent();
            clone.setState(stateFor(original.getState(),selected));clone.jumpToCurrentState();
            // A stateful native icon selector supplies the exact other glyph.
            if(clone.getCurrent()!=before)return clone;
        }
        // This is a best-effort lookup in the installed app's existing named
        // drawable resources, never a bundled or recreated YouTube asset.
        if(role==null)return null;
        String[] names;
        switch(role){
            case "home":names=new String[]{"home"};break;
            case "shorts":names=new String[]{"shorts","shorts_logo"};break;
            case "subscriptions":names=new String[]{"subscriptions","subscription","subscription_tab"};break;
            case "notifications":names=new String[]{"notifications","notification","bell"};break;
            default:return null;
        }
        Context context=image.getContext();Resources resources=context.getResources();
        String prefix=selected?"yt_fill_":"yt_outline_";
        for(String name:names)for(String suffix:new String[]{"_black_24","_white_24","_24"}){
            int id=resources.getIdentifier(prefix+name+suffix,"drawable",context.getPackageName());
            if(id==0)continue;
            Drawable d=resources.getDrawable(id,context.getTheme()).mutate();
            if(image.getImageTintList()!=null)d.setTintList(image.getImageTintList());
            else d.setTint(dark?Color.WHITE:Color.BLACK);
            return d;
        }
        return null;
    }
    /** Prewarm an alternate native glyph on idle. Real observed artwork wins on a visit. */
    static void prewarm(NavbarVisuals.Tab tab,ImageView image,boolean selected,String role,boolean dark){
        if(tab==null||!tab.hasArtwork()||image==null||variant(tab.key,selected)!=null)return;
        Bitmap copy=null;
        try{
            Drawable d=alternate(image,selected,role,dark);if(d==null)return;
            NavbarVisuals.Artwork a=tab.artwork;
            float iw=a.iconRight-a.iconLeft,ih=a.iconBottom-a.iconTop;
            if(iw<=0||ih<=0||image.getWidth()<=0||image.getHeight()<=0)return;
            Drawable original=image.getDrawable();Rect bounds=original.getBounds();
            if(bounds.isEmpty())return;
            copy=tab.bitmap.copy(Bitmap.Config.ARGB_8888,true);if(copy==null)return;
            copy.setDensity(Bitmap.DENSITY_NONE);
            Canvas canvas=new Canvas(copy);
            Paint clear=new Paint();clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
            canvas.drawRect(a.iconLeft,a.iconTop,a.iconRight,a.iconBottom,clear);
            int save=canvas.save();
            canvas.translate(a.iconLeft,a.iconTop);canvas.scale(iw/image.getWidth(),ih/image.getHeight());
            canvas.translate(image.getPaddingLeft(),image.getPaddingTop());canvas.concat(image.getImageMatrix());
            d.setBounds(bounds);d.draw(canvas);canvas.restoreToCount(save);
            int x0=Math.max(0,(int)a.iconLeft),y0=Math.max(0,(int)a.iconTop);
            int x1=Math.min(copy.getWidth(),(int)Math.ceil(a.iconRight)),y1=Math.min(copy.getHeight(),(int)Math.ceil(a.iconBottom));
            if(x1<=x0||y1<=y0){copy.recycle();return;}
            int[] pixels=new int[(x1-x0)*(y1-y0)];copy.getPixels(pixels,0,x1-x0,x0,y0,x1-x0,y1-y0);
            int ink=0;for(int pixel:pixels)if((pixel>>>24)>32)ink++;
            if(ink<8){copy.recycle();return;}
            remember(new NavbarVisuals.Tab(a,copy,tab.key),selected);
        }catch(RuntimeException|LinkageError ignored){if(copy!=null)copy.recycle();}
    }
}
