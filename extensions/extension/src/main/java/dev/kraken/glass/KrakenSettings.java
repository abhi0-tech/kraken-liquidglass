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
        if (prefs==null) {
            prefs=app.getSharedPreferences("kraken_liquid_glass",Context.MODE_PRIVATE);
            // Upgrade only the previous default, retaining manually adjusted values.
            if(!prefs.getBoolean("menu_v046",false)){
                SharedPreferences.Editor edit=prefs.edit().putBoolean("menu_v046",true);
                if(prefs.getInt("menu_blur_px",5)==5)edit.putInt("menu_blur_px",3);
                edit.apply();
            }

        }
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
    static int menuBlur(){return number("menu_blur_px",3);}
    static int navbarTint(){return number("navbar_tint",18);}
    static int menuOpacity(){return number("menu_opacity",30);}
    static int menuStrength(){return number("menu_strength",100);}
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
        insetPages.put(content,true);
        View oldTitle=window.findViewById(android.R.id.title);
        if(oldTitle!=null)oldTitle.setVisibility(View.GONE);
        if(content instanceof android.widget.FrameLayout){
            android.widget.FrameLayout frame=(android.widget.FrameLayout)content;
            int height=dp(activity,60);
            for(int i=0;i<frame.getChildCount();i++){
                View child=frame.getChildAt(i);
                android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)child.getLayoutParams();
                lp.topMargin+=height;child.setLayoutParams(lp);
            }
            LinearLayout header=new LinearLayout(activity);
            header.setGravity(android.view.Gravity.CENTER_VERTICAL);
            header.setPaddingRelative(dp(activity,4),0,dp(activity,16),0);
            TextView title=new TextView(activity);
            title.setText(page.getTitle());title.setTextSize(21);
            title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            title.setAccessibilityHeading(true);
            android.widget.ImageButton back=new android.widget.ImageButton(activity);
            back.setImageDrawable(new Mark(activity,"back"));
            back.setContentDescription("Back");back.setOnClickListener(v->dialog.dismiss());
            android.util.TypedValue ripple=new android.util.TypedValue();
            if(activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,ripple,true))
                back.setBackgroundResource(ripple.resourceId);
            header.addView(back,dp(activity,52),dp(activity,52));
            title.setPaddingRelative(dp(activity,10),0,0,0);
            header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
            frame.addView(header,new android.widget.FrameLayout.LayoutParams(-1,height,android.view.Gravity.TOP));
        }else dialog.setTitle(page.getTitle());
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
    private static PreferenceScreen subpage(PreferenceScreen parent, Activity a,String key,String title,String summary){
        PreferenceScreen child=parent.getPreferenceManager().createPreferenceScreen(a);
        child.setIcon(new Mark(a,key));child.setKey("kraken_section_"+key);child.setTitle(title);child.setSummary(summary);parent.addPreference(child);
        child.setOnPreferenceClickListener(p->{
            View decor=a.getWindow().getDecorView();
            decor.post(()->insetPage(child,a));decor.postDelayed(()->insetPage(child,a),120);return false;
        });
        return child;
    }
    private static void populate(PreferenceScreen page,Context context){
        if(!(context instanceof Activity))return;Activity a=(Activity)context;
        page.removeAll();
        SwitchPreference master=toggle(page,a,"Enable Liquid Glass","enabled",false);
        master.setSummary("Apply the Kraken appearance to YouTube");
        PreferenceScreen navigation=subpage(page,a,"navigation","Navigation bar","Size, position and swipe gestures");
        PreferenceCategory layout=category(navigation,a,"Shape and position");
        slider(layout,a,"Navigation size","%",75,100,"size",88);
        slider(layout,a,"Bar width","%",80,100,"width",92);
        slider(layout,a,"Bottom clearance"," dp",0,40,"gap",16);
        slider(layout,a,"Corner roundness","%",30,100,"rounding",100);
        PreferenceCategory gesture=category(navigation,a,"Interaction");
        toggle(gesture,a,"Slide to change tabs","slide",true).setSummary("Drag the active lens across tabs");
        PreferenceScreen optics=subpage(page,a,"optics","Navbar glass","Refraction, color split and icon readability");
        PreferenceCategory lens=category(optics,a,"Lens");
        slider(lens,a,"Refraction strength","%",0,150,"strength",100);
        toggle(lens,a,"Chromatic aberration","chromatic",true).setSummary("Separate colors at curved glass edges");
        toggle(lens,a,"Icon contrast glow","glow",true).setSummary("Keep icons readable over bright content");
        PreferenceCategory backdrop=category(optics,a,"Backdrop");
        slider(backdrop,a,"Adaptive navbar tint","%",0,35,"navbar_tint",18);
        SwitchPreference blur=toggle(backdrop,a,"Blur navbar backdrop","blur",false);
        SliderPreference amount=slider(backdrop,a,"Blur amount"," dp",1,20,"blur_amount",4);
        PreferenceScreen menus=subpage(page,a,"menus","Menus and popups","Separate glass appearance for supported menus");
        SwitchPreference panels=toggle(menus,a,"Enable glass menus","panels",true);
        panels.setSummary("Video options, share sheets and supported dialogs");
        PreferenceCategory menuOptics=category(menus,a,"Menu appearance");
        slider(menuOptics,a,"Menu blur"," px",0,32,"menu_blur_px",3);
        slider(menuOptics,a,"Menu surface opacity","%",20,85,"menu_opacity",30);
        slider(menuOptics,a,"Menu refraction","%",0,150,"menu_strength",100);
        Runnable update=()->{navigation.setEnabled(enabled());optics.setEnabled(enabled());menus.setEnabled(enabled());amount.setEnabled(enabled()&&blur());menuOptics.setEnabled(enabled()&&panels());};
        master.setOnPreferenceChangeListener((p,v)->{set("enabled",(Boolean)v);update.run();return true;});
        blur.setOnPreferenceChangeListener((p,v)->{set("blur",(Boolean)v);update.run();return true;});
        panels.setOnPreferenceChangeListener((p,v)->{set("panels",(Boolean)v);update.run();return true;});
        update.run();
        PreferenceCategory maintenance=category(page,a,"Maintenance");
        Preference reset=new Preference(a);reset.setIcon(new Mark(a,"reset"));reset.setTitle("Reset customizations");
        reset.setSummary("Restore defaults without disabling Liquid Glass");
        reset.setOnPreferenceClickListener(p->{
            new android.app.AlertDialog.Builder(a).setTitle("Reset Liquid Glass settings?").setMessage("Your custom sizes, effects and menu settings will return to their defaults.")
                .setNegativeButton("Cancel",null).setPositiveButton("Reset",(dialog,which)->{
                    boolean on=enabled();prefs.edit().clear().putBoolean("enabled",on).apply();changed();populate(page,a);
                }).show();return true;
        });maintenance.addPreference(reset);
    }
    private static PreferenceCategory category(PreferenceScreen screen,Context c,String title){
        PreferenceCategory category=new PreferenceCategory(c);category.setTitle(title);screen.addPreference(category);return category;
    }
    private static SwitchPreference toggle(android.preference.PreferenceGroup group,Context c,String title,String key,boolean fallback){
        SwitchPreference p=new SwitchPreference(c);p.setTitle(title);p.setKey("kraken_"+key);p.setPersistent(false);
        p.setIcon(new Mark(c,key));p.setChecked(bool(key,fallback));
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
            layout.setPadding(dp(c,20),dp(c,9),dp(c,20),dp(c,5));
            LinearLayout row=new LinearLayout(c);row.setOrientation(LinearLayout.HORIZONTAL);
            TextView label=new TextView(c);label.setTextSize(15);label.setText(title);
            row.addView(label,new LinearLayout.LayoutParams(0,dp(c,26),1));
            TextView value=new TextView(c);value.setTextSize(14);value.setAlpha(0.75f);
            row.addView(value,new LinearLayout.LayoutParams(-2,dp(c,26)));
            layout.addView(row);SeekBar seek=new SeekBar(c);layout.addView(seek);return layout;
        }
        @Override protected void onBindView(View view){
            super.onBindView(view);
            LinearLayout layout=(LinearLayout)view;LinearLayout row=(LinearLayout)layout.getChildAt(0);TextView label=(TextView)row.getChildAt(0);TextView valueText=(TextView)row.getChildAt(1);SeekBar seek=(SeekBar)layout.getChildAt(1);
            int value=number(key,fallback);label.setText(title);valueText.setText(value+unit);
            seek.setOnSeekBarChangeListener(null);seek.setMax(max-min);seek.setProgress(Math.max(0,Math.min(max-min,value-min)));
            seek.setEnabled(isEnabled());label.setEnabled(isEnabled());valueText.setEnabled(isEnabled());
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                public void onProgressChanged(SeekBar s,int p,boolean user){valueText.setText((p+min)+unit);if(user)prefs.edit().putInt(key,p+min).apply();}
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){changed();}
            });
        }
    }
    /** Theme-tinted vector stencil, matching design/kraken-settings.svg. */
    private static final class Mark extends Drawable{
        final int size;final String key;final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        Mark(Context c,String key){
            size=dp(c,24);this.key=key;
            pen.setColor(new TextView(c).getCurrentTextColor());pen.setStrokeWidth(1.8f);
            pen.setStyle(Paint.Style.STROKE);pen.setStrokeCap(Paint.Cap.ROUND);
            setAutoMirrored(true);
        }
        public int getIntrinsicWidth(){return size;}
        public int getIntrinsicHeight(){return size;}
        public int getOpacity(){return PixelFormat.TRANSLUCENT;}
        public void setAlpha(int a){pen.setAlpha(a);invalidateSelf();}
        public void setColorFilter(ColorFilter f){pen.setColorFilter(f);invalidateSelf();}
        public void draw(Canvas c){
            int save=c.save();c.translate(getBounds().left,getBounds().top);
            c.scale(getBounds().width()/24f,getBounds().height()/24f);
            switch(key){
                case "back":c.drawLine(4,12,20,12,pen);c.drawLine(4,12,11,5,pen);c.drawLine(4,12,11,19,pen);break;
                case "enabled":c.drawArc(4,4,20,20,-55,290,false,pen);c.drawLine(12,2,12,11,pen);break;
                case "navigation":case "slide":
                    c.drawRoundRect(1,7,23,17,5,5,pen);c.drawCircle(7,12,2.4f,pen);c.drawPoint(14,12,pen);c.drawPoint(18,12,pen);break;
                case "menus":case "panels":
                    c.drawRoundRect(3,4,21,20,3,3,pen);c.drawLine(7,9,17,9,pen);c.drawLine(7,14,14,14,pen);break;
                case "reset":c.drawArc(4,4,20,20,210,285,false,pen);c.drawLine(4,4,4,10,pen);c.drawLine(4,10,10,10,pen);break;
                case "chromatic":c.drawCircle(9,12,6,pen);c.drawCircle(15,12,6,pen);break;
                case "glow":c.drawCircle(12,12,5,pen);for(int i=0;i<8;i++){c.drawLine(12,2,12,4,pen);c.rotate(45,12,12);}break;
                case "blur":for(int i=5;i<=19;i+=7)for(int j=5;j<=19;j+=7)c.drawCircle(i,j,1,pen);break;
                default:c.drawCircle(12,12,9,pen);c.drawArc(7,7,17,17,190,80,false,pen);
            }
            c.restoreToCount(save);
        }
    }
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
