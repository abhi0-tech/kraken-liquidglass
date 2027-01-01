package dev.kraken.glass;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.RuntimeShader;

/** Shared optical geometry, artwork placement and shader configuration for the live navbar and preview. */
final class NavbarVisuals {
    private NavbarVisuals(){}
    static float pillWidth(RectF bar,float density,float scale,int count){
        float usable=bar.width()-4*density*scale;
        float cell=usable/Math.max(1,count)*KrakenSettings.iconSpacing()/100f;
        return Math.min(usable,Math.max(cell*1.12f,Math.min(cell*1.22f,bar.height()*1.50f)));
    }
    static float slotCenter(RectF bar,float density,float scale,int count,int index){
        if(count<2)return bar.centerX();
        float edge=2*density*scale+pillWidth(bar,density,scale,count)*.5f;
        float x=bar.left+edge+(bar.width()-2*edge)*index/(count-1);
        return bar.centerX()+(x-bar.centerX())*KrakenSettings.iconSpacing()/100f;
    }
    static final class Artwork {
        float width,height,cut,cx,cy,iconTop,iconBottom,iconLeft,iconRight;
        void set(RectF tab,RectF icon,float bottom){
            width=tab.width();height=tab.height();cut=bottom-tab.top;
            cx=icon.centerX()-tab.left;cy=icon.centerY()-tab.top;
            iconTop=icon.top-tab.top;iconBottom=icon.bottom-tab.top;
            iconLeft=icon.left-tab.left;iconRight=icon.right-tab.left;
        }
    }
    interface Drawer {void draw(Canvas c);}
    /** Native art coordinates are relative to its tab, in window pixels. */
    static void drawArtwork(Canvas canvas,Artwork a,float x,float y,boolean labels,float scale,Drawer drawer){
        if(a.width<=0||a.height<=0)return;
        int save=canvas.save();
        try{
            if(!labels){
                canvas.translate(x-a.cx,y-a.cy);
                canvas.scale(scale,scale,a.cx,a.cy);
                canvas.clipRect(-a.width,-a.height,2*a.width,a.cut);
                drawer.draw(canvas);
            }else{
                canvas.translate(x-a.width*.5f,y-a.height*.5f);
                // The 100% setting is the untouched native icon + label.
                if(scale==1f){drawer.draw(canvas);return;}
                int labelPass=canvas.save();
                canvas.clipRect(-a.width,a.cut,2*a.width,2*a.height);
                drawer.draw(canvas);
                canvas.restoreToCount(labelPass);
                // Grow around the icon center, moving upward only if needed
                // to preserve the label baseline; the badge grows with the icon.
                float shift=Math.min(0f,a.cut-(a.cy+(a.iconBottom-a.cy)*scale));
                canvas.clipRect(-a.width,-a.height,2*a.width,a.cut);
                canvas.translate(0,shift);
                canvas.scale(scale,scale,a.cx,a.cy);
                canvas.clipRect(-a.width,-a.height,2*a.width,a.cut);
                drawer.draw(canvas);
            }
        }finally{canvas.restoreToCount(save);}
    }
    static final class Tab {
        final Artwork artwork;
        final Bitmap bitmap;
        final String key;
        Tab(Artwork artwork,Bitmap bitmap,String key){this.artwork=artwork;this.bitmap=bitmap;this.key=key;}
        boolean hasArtwork(){return bitmap!=null&&!bitmap.isRecycled();}
    }
    static final class Snapshot {
        final Tab[] tabs;
        final int selected;
        final boolean dark;
        final Bitmap avatar;
        final float density,screenWidth,width,height,bottomInset,scale,widthScale;
        Snapshot(Tab[] tabs,int selected,boolean dark,float density,float screenWidth,
                 float width,float height,float bottomInset,float scale,float widthScale,Bitmap avatar){
            this.tabs=tabs;this.selected=selected;this.dark=dark;this.density=density;
            this.screenWidth=screenWidth;this.width=width;this.height=height;this.bottomInset=bottomInset;
            this.scale=scale;this.widthScale=widthScale;this.avatar=avatar;
        }
        boolean valid(){
            if(screenWidth<=0||width<=0||height<=0||tabs.length<2)return false;
            // A single unsupported drawable must not hide every other tab.
            // Geometry remains usable even when one or more tabs need fallback art.
            return true;
        }
    }
    static void baseUniforms(RuntimeShader shader,RectF bar,boolean dark,boolean save){
        shader.setFloatUniform("bounds",bar.left,bar.top,bar.right,bar.bottom);
        shader.setFloatUniform("dark",dark?1f:0f);shader.setFloatUniform("lift",0f);
        shader.setFloatUniform("tintAmount",KrakenSettings.navbarTint()/100f);
        shader.setFloatUniform("pad",0f);shader.setFloatUniform("frost",save?1f:0f);
        shader.setFloatUniform("chromatic",KrakenSettings.chromatic()&&!save?1f:0f);
        shader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
        shader.setFloatUniform("roundness",KrakenSettings.rounding()/100f);
    }
    static void pillUniforms(RuntimeShader shader,RectF pill,RectF bar,int px,int py,float lift,boolean dark,boolean save){
        shader.setFloatUniform("pill",pill.left-px,pill.top-py,pill.right-px,pill.bottom-py);
        shader.setFloatUniform("bounds",bar.left-px,bar.top-py,bar.right-px,bar.bottom-py);
        shader.setFloatUniform("tintAmount",KrakenSettings.navbarTint()/100f);
        shader.setFloatUniform("dark",dark?1f:0f);
        shader.setFloatUniform("lift",lift);shader.setFloatUniform("pad",0f);
        shader.setFloatUniform("frost",save?1f:0f);
        shader.setFloatUniform("chromatic",KrakenSettings.chromatic()&&!save?1f:0f);
        shader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
        shader.setFloatUniform("roundness",KrakenSettings.rounding()/100f);
    }
    static void iconUniforms(RuntimeShader shader,RectF pill,float lift,boolean dark,boolean save){
        shader.setFloatUniform("pill",pill.left,pill.top,pill.right,pill.bottom);
        shader.setFloatUniform("lift",save?0f:Math.min(lift,1f));
        shader.setFloatUniform("pad",0f);
        shader.setFloatUniform("chromatic",KrakenSettings.chromatic()&&!save?1f:0f);
        shader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
        shader.setFloatUniform("roundness",KrakenSettings.rounding()/100f);
        shader.setFloatUniform("dark",dark?1f:0f);
    }
    static float halo(float density,boolean dark){return Math.max(.65f,density*(dark?.75f:.70f));}
    static float glowStrength(boolean dark){return dark?.46f:.19f;}
}
