package dev.kraken.glass;

import android.app.Activity;
import android.app.Dialog;
import android.view.Window;
import android.view.WindowInsets;
import android.app.Application;
import android.app.Fragment;
import android.app.FragmentManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.preference.PreferenceCategory;
import android.preference.SwitchPreference;
import android.view.ViewGroup;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

/** Independent preferences; no dependency on Morphe's internal extension classes. */
@SuppressWarnings("deprecation")
final class KrakenSettings implements Application.ActivityLifecycleCallbacks {
    private static final String KEY="kraken_liquid_glass_settings";
    private static SharedPreferences prefs;
    private static boolean registered;
    static void init(Context context) {
        Context app=context.getApplicationContext();
        if (prefs==null) prefs=app.getSharedPreferences("kraken_liquid_glass",Context.MODE_PRIVATE);
        if (!registered && app instanceof Application) {
            ((Application)app).registerActivityLifecycleCallbacks(new KrakenSettings());
            registered=true;
        }
    }
    static boolean enabled() { return prefs!=null && prefs.getBoolean("enabled",false); }
    static boolean chromatic() { return prefs==null || prefs.getBoolean("chromatic",true); }
    static int size() { return number("size",88); }
    static int gap() { return number("gap",16); }
    static int width() { return number("width",92); }
    static int rounding() { return number("rounding",100); }
    static int strength() { return number("strength",100); }
    static int blurAmount() { return number("blur_amount",4); }
    static boolean blur() { return bool("blur",false); }
    static boolean slide() { return bool("slide",true); }
    static boolean panels(){return bool("panels",true);}
    static boolean glow() { return bool("glow",true); }
    private static boolean bool(String key,boolean fallback){return prefs==null?fallback:prefs.getBoolean(key,fallback);}
    private static int number(String key,int fallback){return prefs==null?fallback:prefs.getInt(key,fallback);}
    private static void changed(){GlassController.refreshAll();GlassBridge.refreshBottomRoom();}
    private static void set(String key, boolean value) {
        prefs.edit().putBoolean(key,value).apply(); changed();
    }
    private static void set(String key, int value) {
        prefs.edit().putInt(key,value).apply(); changed();
    }
    private static void add(Fragment f) {
        try { addUnchecked(f); } catch (RuntimeException | LinkageError e) { android.util.Log.w("KrakenGlass","Settings entry unavailable",e); }
    }
    private static void addUnchecked(Fragment f) {
        if (!(f instanceof PreferenceFragment) || !f.getClass().getName().endsWith("YouTubePreferenceFragment")) return;
        PreferenceFragment fragment=(PreferenceFragment)f;
        PreferenceScreen screen=fragment.getPreferenceScreen();
        if (screen==null || screen.findPreference(KEY)!=null) return;
        Activity activity=fragment.getActivity(); if(activity==null)return;
        PreferenceScreen page=fragment.getPreferenceManager().createPreferenceScreen(activity);
        page.setKey(KEY);page.setTitle("Kraken Liquid Glass");
        page.setSummary("Floating navigation, optical effects and gestures");
        page.setIcon(new GlassIcon(activity));
        page.setOrder(Integer.MAX_VALUE-100);
        screen.addPreference(page);
        populate(page,activity);
        page.setOnPreferenceClickListener(p->{
            // PreferenceScreen opens a separate native dialog. Apply real system-bar insets
            // to that window, rather than to the outer Morphe settings activity.
            activity.getWindow().getDecorView().post(()->insetPage(page,activity));
            activity.getWindow().getDecorView().postDelayed(()->insetPage(page,activity),100);
            return false;
        });
    }
    private static final java.util.WeakHashMap<View,Boolean> insetPages=new java.util.WeakHashMap<>();
    private static void insetPage(PreferenceScreen page,Activity activity){
        Dialog dialog=page.getDialog();if(dialog==null)return;
        Window window=dialog.getWindow();if(window==null)return;
        View content=window.findViewById(android.R.id.content);
        if(content==null||insetPages.containsKey(content))return;
        insetPages.put(content,true);dialog.setTitle("Kraken Liquid Glass");
        final int left=content.getPaddingLeft(),top=content.getPaddingTop(),right=content.getPaddingRight(),bottom=content.getPaddingBottom();
        final int[] loc=new int[2];
        java.util.function.BiConsumer<View,WindowInsets> apply=(v,insets)->{
            if(insets==null)return;
            android.graphics.Insets bars=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.getLocationInWindow(loc);
            int safeTop=Math.max(top,Math.max(0,bars.top-loc[1])+dp(activity,8));
            int rootBottom=window.getDecorView().getHeight();
            int safeBottom=Math.max(bottom,Math.max(0,loc[1]+v.getHeight()-(rootBottom-bars.bottom)));
            if(v.getPaddingTop()!=safeTop||v.getPaddingBottom()!=safeBottom)v.setPadding(left,safeTop,right,safeBottom);
        };
        content.setOnApplyWindowInsetsListener((v,insets)->{apply.accept(v,insets);return insets;});
        // Some dialog themes consume insets before dispatch to the content view.
        content.post(()->{
            WindowInsets wi=window.getDecorView().getRootWindowInsets();
            if(wi==null)wi=activity.getWindow().getDecorView().getRootWindowInsets();
            apply.accept(content,wi);
        });
        content.requestApplyInsets();
    }
    private static void populate(PreferenceScreen page,Context a){
        page.removeAll();
        SwitchPreference master=toggle(page,a,"Enable Liquid Glass","enabled",false);
        PreferenceCategory gestures=category(page,a,"Navigation");
        toggle(gestures,a,"Slide to change tabs","slide",true);
        slider(gestures,a,"Navigation size","%",75,100,"size",88);
        slider(gestures,a,"Bar width","%",80,100,"width",92);
        slider(gestures,a,"Bottom clearance"," dp",0,40,"gap",16);
        slider(gestures,a,"Corner roundness","%",30,100,"rounding",100);
        PreferenceCategory optical=category(page,a,"Optical effects");
        toggle(optical,a,"Glass menus and popups","panels",true);
        toggle(optical,a,"Icon contrast glow","glow",true);
        toggle(optical,a,"Chromatic aberration","chromatic",true);
        slider(optical,a,"Refraction strength","%",0,150,"strength",100);
        SwitchPreference blur=toggle(optical,a,"Blur backdrop","blur",false);
        SliderPreference amount=slider(optical,a,"Blur amount"," dp",1,20,"blur_amount",4);
        Runnable update=()->{gestures.setEnabled(enabled());optical.setEnabled(enabled());amount.setEnabled(enabled()&&blur());};
        master.setOnPreferenceChangeListener((p,v)->{set("enabled",(Boolean)v);update.run();return true;});
        blur.setOnPreferenceChangeListener((p,v)->{set("blur",(Boolean)v);update.run();return true;});
        update.run();
        Preference reset=new Preference(a);reset.setTitle("Reset customizations");
        reset.setSummary("Restore default optical and navigation values");
        reset.setOnPreferenceClickListener(p->{
            boolean on=enabled();prefs.edit().clear().putBoolean("enabled",on).apply();
            changed();populate(page,a);return true;
        });page.addPreference(reset);
    }
    private static PreferenceCategory category(PreferenceScreen screen,Context c,String title){
        PreferenceCategory category=new PreferenceCategory(c);category.setTitle(title);screen.addPreference(category);return category;
    }
    private static SwitchPreference toggle(android.preference.PreferenceGroup group,Context c,String title,String key,boolean fallback){
        SwitchPreference p=new SwitchPreference(c);p.setTitle(title);p.setKey("kraken_"+key);p.setPersistent(false);
        p.setChecked(bool(key,fallback));
        p.setOnPreferenceChangeListener((pref,v)->{set(key,(Boolean)v);return true;});
        group.addPreference(p);return p;
    }
    private static SliderPreference slider(android.preference.PreferenceGroup group,Context c,String title,String unit,int min,int max,String key,int fallback){
        SliderPreference p=new SliderPreference(c,title,unit,min,max,key,fallback);group.addPreference(p);return p;
    }
    private static final class SliderPreference extends Preference{
        final String title,unit,key;final int min,max,fallback;
        SliderPreference(Context c,String title,String unit,int min,int max,String key,int fallback){
            super(c);this.title=title;this.unit=unit;this.min=min;this.max=max;this.key=key;this.fallback=fallback;
            setKey("kraken_"+key);setPersistent(false);setSelectable(false);
        }
        @Override protected View onCreateView(ViewGroup parent){
            Context c=getContext();LinearLayout layout=new LinearLayout(c);layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(dp(c,20),dp(c,12),dp(c,20),dp(c,8));
            TextView label=new TextView(c);label.setTextSize(16);layout.addView(label);
            SeekBar seek=new SeekBar(c);layout.addView(seek);return layout;
        }
        @Override protected void onBindView(View view){
            super.onBindView(view);
            LinearLayout layout=(LinearLayout)view;TextView label=(TextView)layout.getChildAt(0);SeekBar seek=(SeekBar)layout.getChildAt(1);
            int value=number(key,fallback);label.setText(title+": "+value+unit);
            seek.setOnSeekBarChangeListener(null);seek.setMax(max-min);seek.setProgress(Math.max(0,Math.min(max-min,value-min)));
            seek.setEnabled(isEnabled());label.setEnabled(isEnabled());
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int p,boolean user){label.setText(title+": "+(p+min)+unit);if(user)prefs.edit().putInt(key,p+min).apply();}
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){changed();}
            });
        }
    }
    /** Theme-tinted vector stencil, matching design/kraken-settings.svg. */
    private static final class GlassIcon extends Drawable{
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);final int size;
        GlassIcon(Context c){
            size=dp(c,24);
            android.util.TypedValue attr=new android.util.TypedValue();
            boolean dark=(c.getResources().getConfiguration().uiMode&android.content.res.Configuration.UI_MODE_NIGHT_MASK)==android.content.res.Configuration.UI_MODE_NIGHT_YES;
            int color=dark?0xffdedede:0xff444444;
            if(c.getTheme().resolveAttribute(android.R.attr.colorControlNormal,attr,true)){
                try{color=attr.resourceId!=0?c.getColorStateList(attr.resourceId).getDefaultColor():attr.data;}
                catch(RuntimeException ignored){}
            }
            paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.7f);
            paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);
        }
        @Override public int getIntrinsicWidth(){return size;}
        @Override public int getIntrinsicHeight(){return size;}
        @Override public void draw(Canvas canvas){
            android.graphics.Rect bounds=getBounds();
            float scale=Math.min(bounds.width(),bounds.height())/24f;
            int save=canvas.save();
            canvas.translate(bounds.exactCenterX()-12*scale,bounds.exactCenterY()-12*scale);
            canvas.scale(scale,scale);
            canvas.drawRoundRect(2,7,22,17,5,5,paint);
            canvas.drawRoundRect(4.5f,9.5f,13,14.5f,2.5f,2.5f,paint);
            canvas.drawLine(16,12,19,12,paint);
            canvas.restoreToCount(save);
        }
        @Override public void setAlpha(int a){paint.setAlpha(a);invalidateSelf();}
        @Override public void setColorFilter(ColorFilter cf){paint.setColorFilter(cf);invalidateSelf();}
        @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    }
    private static void scan(FragmentManager fm,int depth) {
        if (depth>4) return;
        if(fm.isDestroyed()) return;
        for (Fragment f:fm.getFragments()) if (f!=null && f.isAdded()) {
            add(f);
            scan(f.getChildFragmentManager(),depth+1);
        }
    }
    @Override public void onActivityCreated(Activity a,Bundle state) {
        a.getFragmentManager().registerFragmentLifecycleCallbacks(new FragmentManager.FragmentLifecycleCallbacks() {
            @Override public void onFragmentViewCreated(FragmentManager fm,Fragment f,View v,Bundle b) { add(f); }
            @Override public void onFragmentResumed(FragmentManager fm,Fragment f) { add(f); }
        },true);
    }
    @Override public void onActivityResumed(Activity a) {
        if(android.os.Build.VERSION.SDK_INT>=33)PanelGlass.resumed(a);
        a.getWindow().getDecorView().post(() -> { if(!a.isFinishing()&&!a.isDestroyed()) { try { scan(a.getFragmentManager(),0); } catch (RuntimeException e) { android.util.Log.w("KrakenGlass","Settings scan failed",e); } } });
    }
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
    private static int dp(Context c,int n) { return Math.round(n*c.getResources().getDisplayMetrics().density); }
}
