package dev.kraken.glass;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Canvas;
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
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.widget.PopupWindow;
import java.lang.ref.WeakReference;
import java.util.WeakHashMap;

/** In-process menu backgrounds only. Native layout, content, input and dismissal stay intact. */
final class PanelGlass extends Drawable {
    private static WeakReference<Activity> activity=new WeakReference<>(null);
    private static final WeakHashMap<View,Long> scans=new WeakHashMap<>();
    private static final String[] SHEETS={"design_bottom_sheet","bottom_sheet_container",
        "bottom_sheet_modal_container_contents","rounded_corners_bottom_sheet","share_panel",
        "share_panel_container","player_settings_menu","bottom_sheet_contents"};
    private final WeakReference<View> target,host;
    private final Drawable original;
    private final RenderNode node=new RenderNode("KrakenPanel");
    private final RuntimeShader shader=new RuntimeShader(GlassShader.PANEL);
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] a=new int[2],b=new int[2];
    private final float density;
    private final boolean dark;
    private boolean recording,failed;
    private long last;
    private int width,height,pad;
    static void resumed(Activity a){activity=new WeakReference<>(a);}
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
                View backdrop=a.getWindow().getDecorView();
                decor.post(()->{try{
                    if(!dialog.isShowing()||!enabled())return;
                    View sheet=findSheet(decor);
                    if(sheet!=null){install(sheet,backdrop);return;}
                    View content=decor.findViewById(android.R.id.content);
                    // Do not recolor fullscreen dialogs, permission activities, or web pages.
                    if(content==null||decor.getHeight()>backdrop.getHeight()*0.90f)return;
                    if(install(content,backdrop)){
                        w.setBackgroundDrawableResource(android.R.color.transparent);
                    }
                }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Dialog glass fallback",e);}});
            }else if(popup instanceof PopupWindow){
                PopupWindow p=(PopupWindow)popup;View content=p.getContentView();if(content==null)return;
                Activity a=owner(content.getContext());if(a==null)return;
                content.post(()->{try{
                    if(p.isShowing()&&install(content,a.getWindow().getDecorView()))
                        p.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
                }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Popup glass fallback",e);}});
            }
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel hook unavailable",e);}
    }
    static void inspect(View root){
        if(root==null||!enabled())return;
        long now=SystemClock.uptimeMillis();Long prev=scans.get(root);
        if(prev!=null&&now-prev<180)return;scans.put(root,now);
        View sheet=findSheet(root);
        if(sheet!=null)install(sheet,root);
    }
    private static View findSheet(View root){
        for(String name:SHEETS){
            int id=root.getResources().getIdentifier(name,"id",root.getContext().getPackageName());
            if(id==0)continue;
            View v=root.findViewById(id);
            if(v instanceof ViewGroup&&v.isShown()&&v.getHeight()>48*v.getResources().getDisplayMetrics().density
                &&v.getHeight()<root.getHeight()*0.92f&&v.getWidth()>root.getWidth()*0.35f
                &&(v.getBackground()!=null||name.equals("design_bottom_sheet")))return v;
        }
        return null;
    }
    private static boolean install(View v,View host){
        if(!enabled()||v==host||!v.isAttachedToWindow()||!v.isHardwareAccelerated()||v.getWidth()<80||v.getHeight()<48)return false;
        if(v.getBackground() instanceof PanelGlass)return true;
        if(v.getWidth()<=0||v.getHeight()>host.getHeight()*0.94f)return false;
        try{
            int l=v.getPaddingLeft(),t=v.getPaddingTop(),r=v.getPaddingRight(),b=v.getPaddingBottom();
            v.setBackground(new PanelGlass(v,host));v.setPadding(l,t,r,b);return true;
        }catch(RuntimeException|LinkageError e){Log.w("KrakenGlass","Panel shader unavailable",e);return false;}
    }
    private PanelGlass(View v,View host){
        target=new WeakReference<>(v);this.host=new WeakReference<>(host);original=v.getBackground();
        density=v.getResources().getDisplayMetrics().density;
        dark=(v.getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    private void restore(View v){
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
    @Override public void draw(Canvas canvas){
        View v=target.get(),source=host.get();
        if(v==null||source==null||failed||!enabled()||!canvas.isHardwareAccelerated()){
            fallback(canvas);if(failed||!enabled())restore(v);return;
        }
        if(recording){fallback(canvas);return;}
        Rect bounds=getBounds();int w=bounds.width(),h=bounds.height();
        if(w<=0||h<=0)return;
        try{
            long now=SystemClock.uptimeMillis();
            PowerManager pm=(PowerManager)v.getContext().getSystemService(Context.POWER_SERVICE);
            boolean save=pm!=null&&pm.isPowerSaveMode();
            if(w!=width||h!=height||now-last>(save?150:48)){
                width=w;height=h;pad=Math.round(48*density);
                int rw=w+2*pad,rh=h+2*pad;
                node.setPosition(0,0,rw,rh);
                v.getLocationOnScreen(a);source.getLocationOnScreen(b);
                Canvas rec=node.beginRecording(rw,rh);recording=true;
                try{
                    rec.drawColor(dark?0xff202025:0xffeeeeef);
                    if(v.getRootView()!=source.getRootView()){
                        rec.translate(b[0]-a[0]+pad,b[1]-a[1]+pad);source.draw(rec);
                    }else drawBehind(rec,v,a[0]-pad,a[1]-pad,rw,rh);
                }finally{recording=false;node.endRecording();}
                shader.setFloatUniform("size",w,h);shader.setFloatUniform("density",density);
                shader.setFloatUniform("radius",Math.min(24*density,h*0.5f));
                shader.setFloatUniform("dark",dark?1:0);shader.setFloatUniform("pad",pad);
                shader.setFloatUniform("strengthScale",KrakenSettings.strength()/100f);
                shader.setFloatUniform("chromatic",!save&&KrakenSettings.chromatic()?1:0);
                shader.setFloatUniform("frost",save?1:0);
                RenderEffect effect=RenderEffect.createRuntimeShaderEffect(shader,"scene");
                if(KrakenSettings.blur()&&!save){
                    float blur=KrakenSettings.blurAmount()*density;
                    if(blur>0)effect=RenderEffect.createChainEffect(effect,RenderEffect.createBlurEffect(blur,blur,Shader.TileMode.CLAMP));
                }
                node.setRenderEffect(effect);last=now;
            }
            int count=canvas.save();
            canvas.translate(bounds.left-pad,bounds.top-pad);
            canvas.drawRenderNode(node);canvas.restoreToCount(count);
            if(v.isShown())v.postInvalidateDelayed(save?150:48);
        }catch(RuntimeException|LinkageError e){failed=true;fallback(canvas);restore(v);Log.w("KrakenGlass","Panel rendering failed",e);}
    }
    private void drawBehind(Canvas c,View branch,int ox,int oy,int w,int h){
        ViewParent p=branch.getParent();if(!(p instanceof ViewGroup))return;
        ViewGroup group=(ViewGroup)p;drawBehind(c,group,ox,oy,w,h);
        int[] pos=new int[2];group.getLocationOnScreen(pos);
        Drawable bg=group.getBackground();
        if(bg!=null&&!(bg instanceof PanelGlass)){
            int save=c.save();c.translate(pos[0]-ox,pos[1]-oy);bg.draw(c);c.restoreToCount(save);
        }
        int index=group.indexOfChild(branch);
        for(int i=0;i<group.getChildCount();i++){
            View child=group.getChildAt(i);
            if(child==branch||child.getVisibility()!=View.VISIBLE||child.getAlpha()<=0
                ||child.getBackground() instanceof PanelGlass||child.getZ()>branch.getZ()
                ||(child.getZ()==branch.getZ()&&i>=index))continue;
            child.getLocationOnScreen(pos);int x=pos[0]-ox,y=pos[1]-oy;
            if(x>=w||y>=h||x+child.getWidth()<=0||y+child.getHeight()<=0)continue;
            int save=c.save();c.translate(x,y);child.draw(c);c.restoreToCount(save);
        }
    }
    @Override public void setAlpha(int a){}
    @Override public void setColorFilter(ColorFilter f){}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
