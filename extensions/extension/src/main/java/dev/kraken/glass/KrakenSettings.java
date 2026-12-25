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
    private static boolean autoBackupDone;
    private static final String BACKUP_NAME="kraken-config.json";
    private static final String BACKUP_PATH="Download/KrakenLiquidGlass";
    static void init(Context context) {
        Context app=context.getApplicationContext();
        if (prefs==null) {
            prefs=app.getSharedPreferences("kraken_liquid_glass",Context.MODE_PRIVATE);
            if(!prefs.contains("enabled"))prefs.edit().putBoolean("enabled",false).apply();
            for(String key:new String[]{"strength","menu_strength"})
                if(prefs.getInt(key,100)>100)prefs.edit().putInt(key,100).apply();
            // Upgrade only the previous default, retaining manually adjusted values.
            if(!prefs.getBoolean("menu_v046",false)){
                SharedPreferences.Editor edit=prefs.edit().putBoolean("menu_v046",true);
                if(prefs.getInt("menu_blur_px",5)==5)edit.putInt("menu_blur_px",3);
                edit.apply();
            }

        }
        if (!autoBackupDone) {
            autoBackupDone=true;
            // Kraken settings live in their own preferences file, so
            // Morphe's backup/restore does not include them. Optional
            // auto-backup keeps one fresh copy in Download/KrakenLiquidGlass,
            // replacing the previous file on every app start.
            if (autoBackup()) new Thread(()->{
                try{writeBackup(app);}catch(Exception e){android.util.Log.w("KrakenGlass","Auto-backup failed",e);}
            },"KrakenAutoBackup").start();
        }
        if (!registered && app instanceof Application) {
            ((Application)app).registerActivityLifecycleCallbacks(new KrakenSettings());
            registered=true;
        }
    }
    static boolean enabled() { return prefs!=null && prefs.getBoolean("enabled",false); }
    static boolean chromatic() { return prefs==null || prefs.getBoolean("chromatic",true); }
    static int size() { return number("size",88); }
    static int gap() { return number("gap",10); }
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
    static boolean iconLabels() { return bool("icon_labels",true); }
    static int iconSpacing() { return Math.max(70,Math.min(110,number("icon_spacing",100))); }
    static boolean autoBackup() { return bool("auto_backup",false); }
    static int pillEnlarge() { return Math.max(100,Math.min(220,number("pill_enlarge",130))); }
    private static boolean bool(String key,boolean fallback){return prefs==null?fallback:prefs.getBoolean(key,fallback);}
    private static int number(String key,int fallback){return prefs==null?fallback:prefs.getInt(key,fallback);}

    /** Serialize every Kraken setting (with types) to JSON. */
    private static String backupJson() throws Exception {
        org.json.JSONObject root=new org.json.JSONObject();
        root.put("kraken_liquid_glass_backup",1);
        org.json.JSONObject values=new org.json.JSONObject();
        for(java.util.Map.Entry<String,?> e:prefs.getAll().entrySet()){
            Object v=e.getValue();
            org.json.JSONObject item=new org.json.JSONObject();
            if(v instanceof Boolean){item.put("t","b");item.put("v",v);}
            else if(v instanceof Integer){item.put("t","i");item.put("v",v);}
            else if(v instanceof Long){item.put("t","l");item.put("v",v);}
            else if(v instanceof Float){item.put("t","f");item.put("v",((Float)v).doubleValue());}
            else {item.put("t","s");item.put("v",String.valueOf(v));}
            values.put(e.getKey(),item);
        }
        root.put("values",values);
        return root.toString(2);
    }
    private static android.net.Uri findBackup(Context context){
        android.content.ContentResolver resolver=context.getContentResolver();
        try(android.database.Cursor c=resolver.query(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                new String[]{android.provider.MediaStore.Downloads._ID},
                android.provider.MediaStore.Downloads.DISPLAY_NAME+"=? AND "
                    +android.provider.MediaStore.Downloads.RELATIVE_PATH+" LIKE ?",
                new String[]{BACKUP_NAME,BACKUP_PATH+"%"},
                android.provider.MediaStore.Downloads.DATE_MODIFIED+" DESC")){
            if(c!=null&&c.moveToFirst())return android.content.ContentUris.withAppendedId(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,c.getLong(0));
        }catch(RuntimeException ignored){}
        return null;
    }
    /** Write the single backup file, deleting any older copy first. */
    private static void writeBackup(Context context) throws Exception {
        android.content.ContentResolver resolver=context.getContentResolver();
        android.net.Uri old=findBackup(context);
        if(old!=null)try{resolver.delete(old,null,null);}catch(RuntimeException ignored){}
        android.content.ContentValues values=new android.content.ContentValues();
        values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME,BACKUP_NAME);
        values.put(android.provider.MediaStore.Downloads.MIME_TYPE,"application/json");
        values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,BACKUP_PATH);
        values.put(android.provider.MediaStore.Downloads.IS_PENDING,1);
        android.net.Uri uri=resolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);
        if(uri==null)throw new java.io.IOException("Could not create backup file");
        try(java.io.OutputStream out=resolver.openOutputStream(uri)){
            if(out==null)throw new java.io.IOException("Could not open backup file");
            out.write(backupJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        values.clear();values.put(android.provider.MediaStore.Downloads.IS_PENDING,0);
        resolver.update(uri,values,null,null);
    }
    private static void restoreBackup(Context context) throws Exception {
        android.net.Uri uri=findBackup(context);
        if(uri==null)throw new java.io.FileNotFoundException("No backup in "+BACKUP_PATH);
        StringBuilder text=new StringBuilder();
        try(java.io.InputStream in=context.getContentResolver().openInputStream(uri);
            java.io.BufferedReader reader=new java.io.BufferedReader(
                new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8))){
            String line;while((line=reader.readLine())!=null)text.append(line).append('\n');
        }
        org.json.JSONObject root=new org.json.JSONObject(text.toString());
        if(root.optInt("kraken_liquid_glass_backup",0)!=1)
            throw new org.json.JSONException("Not a Kraken backup");
        org.json.JSONObject values=root.getJSONObject("values");
        SharedPreferences.Editor edit=prefs.edit().clear();
        java.util.Iterator<String> keys=values.keys();
        while(keys.hasNext()){
            String key=keys.next();org.json.JSONObject item=values.getJSONObject(key);
            switch(item.optString("t")){
                case "b":edit.putBoolean(key,item.getBoolean("v"));break;
                case "i":edit.putInt(key,item.getInt("v"));break;
                case "l":edit.putLong(key,item.getLong("v"));break;
                case "f":edit.putFloat(key,(float)item.getDouble("v"));break;
                default:edit.putString(key,item.optString("v"));break;
            }
        }
        edit.apply();requireRestart();changed();
    }
    private static void toast(Activity a,String message){
        a.runOnUiThread(()->android.widget.Toast.makeText(a,message,android.widget.Toast.LENGTH_LONG).show());
    }
    // Morphe handles both toolbar Up and system Back using this shared flag.
    private static java.lang.reflect.Method restartFlag;
    private static void requireRestart(){
        try{
            if(restartFlag==null)restartFlag=Class.forName("app.morphe.extension.shared.settings.preference.AbstractPreferenceFragment")
                .getMethod("setRestartNeeded");
            restartFlag.invoke(null);
        }catch(ReflectiveOperationException|LinkageError e){
            android.util.Log.w("KrakenGlass","Morphe restart hook unavailable",e);
        }
    }
    private static void changed(){GlassController.refreshAll();GlassBridge.refreshBottomRoom();}
    private static void set(String key, boolean value) {
        prefs.edit().putBoolean(key,value).apply();requireRestart();changed();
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
        // Match the native Morphe single-line row, including its icon column.
        for(int i=0;i<screen.getPreferenceCount();i++){
            Preference sibling=screen.getPreference(i);
            if(sibling.getIcon()!=null&&!(sibling instanceof PreferenceCategory)&&sibling.getLayoutResource()!=0){
                page.setLayoutResource(sibling.getLayoutResource());break;
            }
        }
        page.setIconSpaceReserved(true);
        page.setIcon(new GlassIcon(activity));
        page.setOrder(Integer.MAX_VALUE-100);
        screen.addPreference(page);
        populate(page,activity);
        activity.getWindow().getDecorView().post(()->{
            if(fragment.getView()==null)return;
            View list=fragment.getView().findViewById(android.R.id.list);
            if(!(list instanceof android.widget.ListView))return;
            android.widget.ListView rows=(android.widget.ListView)list;
            rows.getViewTreeObserver().addOnGlobalLayoutListener(()->alignEntry(rows));
            rows.getViewTreeObserver().addOnScrollChangedListener(()->alignEntry(rows));
            alignEntry(rows);
        });
        page.setOnPreferenceClickListener(p->{
            // PreferenceScreen opens a separate native dialog. Apply real system-bar insets
            // to that window, rather than to the outer Morphe settings activity.
            activity.getWindow().getDecorView().post(()->insetPage(page,activity));
            activity.getWindow().getDecorView().postDelayed(()->insetPage(page,activity),100);
            return false;
        });
    }
    private static void alignEntry(android.widget.ListView rows){
        View icon=null,label=null,peer=null,peerLabel=null;
        for(int i=0;i<rows.getChildCount();i++){
            View row=rows.getChildAt(i);
            View image=row.findViewById(android.R.id.icon);
            TextView title=row.findViewById(android.R.id.title);
            if(!(image instanceof android.widget.ImageView)||title==null||!image.isShown()||image.getWidth()==0)continue;
            if(((android.widget.ImageView)image).getDrawable() instanceof GlassIcon){icon=image;label=title;break;}
            if(((android.widget.ImageView)image).getDrawable()!=null){peer=image;peerLabel=title;}
        }
        if(icon==null||peer==null)return;
        int[] a=new int[2],b=new int[2];
        icon.getLocationInWindow(a);peer.getLocationInWindow(b);
        float dx=b[0]-a[0]+(peer.getWidth()-icon.getWidth())*.5f;
        if(Math.abs(dx)>=1)icon.setTranslationX(icon.getTranslationX()+dx);
        label.getLocationInWindow(a);peerLabel.getLocationInWindow(b);
        // Move the text column as a unit. Translating just the TextView clips its first letters.
        View column=label;
        while(column.getParent() instanceof ViewGroup){
            ViewGroup parent=(ViewGroup)column.getParent();
            if(parent==rows||parent.findViewById(android.R.id.icon)!=null)break;
            column=parent;
        }
        if(a[0]!=b[0])column.setTranslationX(column.getTranslationX()+b[0]-a[0]);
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
            int height=dp(activity,56);
            int previewHeight=android.os.Build.VERSION.SDK_INT>=33?
                Math.min(dp(activity,126),activity.getResources().getDisplayMetrics().heightPixels/5):0;
            for(int i=0;i<frame.getChildCount();i++){
                View child=frame.getChildAt(i);
                android.widget.FrameLayout.LayoutParams lp=(android.widget.FrameLayout.LayoutParams)child.getLayoutParams();
                lp.topMargin+=height+previewHeight;child.setLayoutParams(lp);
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
            if(previewHeight>0){
                Preview preview=new Preview(activity,"kraken_section_menus".equals(page.getKey()));
                android.widget.FrameLayout.LayoutParams pl=new android.widget.FrameLayout.LayoutParams(-1,previewHeight-dp(activity,8));
                pl.setMargins(dp(activity,16),height,dp(activity,16),0);
                preview.setOutlineProvider(new android.view.ViewOutlineProvider(){
                    public void getOutline(View v,android.graphics.Outline o){o.setRoundRect(0,0,v.getWidth(),v.getHeight(),dp(activity,16));}
                });
                preview.setClipToOutline(true);frame.addView(preview,pl);
            }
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
        child.setIcon("optics".equals(key)?new GlassIcon(a):new Mark(a,key));child.setKey("kraken_section_"+key);child.setTitle(title);child.setSummary(summary);parent.addPreference(child);
        child.setOnPreferenceClickListener(p->{
            View decor=a.getWindow().getDecorView();
            decor.post(()->insetPage(child,a));decor.postDelayed(()->insetPage(child,a),120);return false;
        });
        return child;
    }
    private static void populate(PreferenceScreen page,Context context){
        if(!(context instanceof Activity))return;Activity a=(Activity)context;
        page.removeAll();
        SwitchPreference master=toggle(page,a,"Liquid Glass","enabled",false);
        master.setSummary("Turn the Kraken glass navbar and menus on or off");

        PreferenceScreen navigation=subpage(page,a,"navigation","Navigation bar",
            "Bar size, icon spacing, labels and gestures");
        PreferenceCategory shape=category(navigation,a,"Bar shape");
        slider(shape,a,"Bar height","%",75,100,"size",88);
        slider(shape,a,"Bar width","%",80,100,"width",92);
        slider(shape,a,"Distance from bottom"," dp",0,40,"gap",10);
        slider(shape,a,"Corner roundness","%",30,100,"rounding",100);
        PreferenceCategory icons=category(navigation,a,"Icons");
        slider(icons,a,"Icon spacing","%",70,110,"icon_spacing",100);
        toggle(icons,a,"Show icon labels","icon_labels",true)
            .setSummary("Home, Shorts, Subscriptions and other names under the icons");
        PreferenceCategory gesture=category(navigation,a,"Gestures");
        toggle(gesture,a,"Slide to change tabs","slide",true)
            .setSummary("Hold and drag the enlarged pill across tabs");

        PreferenceScreen optics=subpage(page,a,"optics","Glass effect",
            "Refraction, rim light and icon readability");
        PreferenceCategory lens=category(optics,a,"Pill and refraction");
        slider(lens,a,"Refraction strength","%",0,100,"strength",100);
        slider(lens,a,"Pill enlargement","%",100,220,"pill_enlarge",130);
        toggle(lens,a,"Colour split at edges","chromatic",true)
            .setSummary("Rainbow fringe where the glass curves, like real liquid glass");
        toggle(lens,a,"Icon contrast glow","glow",true)
            .setSummary("Soft halo so icons stay readable over bright content");
        PreferenceCategory backdrop=category(optics,a,"Behind the bar");
        slider(backdrop,a,"Navbar tint","%",0,35,"navbar_tint",18);
        SwitchPreference blur=toggle(backdrop,a,"Blur behind navbar","blur",false);
        blur.setSummary("Frost the content showing through the bar");
        SliderPreference amount=slider(backdrop,a,"Blur amount"," px",1,20,"blur_amount",4);

        PreferenceScreen menus=subpage(page,a,"menus","Menus and popups",
            "Glass for video options, share sheets and dialogs");
        SwitchPreference panels=toggle(menus,a,"Glass menus","panels",true);
        panels.setSummary("Apply liquid glass to supported menus and sheets");
        PreferenceCategory menuOptics=category(menus,a,"Menu appearance");
        slider(menuOptics,a,"Menu blur"," px",0,32,"menu_blur_px",3);
        slider(menuOptics,a,"Menu opacity","%",20,85,"menu_opacity",30);
        slider(menuOptics,a,"Menu refraction","%",0,100,"menu_strength",100);

        PreferenceScreen backup=subpage(page,a,"backup","Backup and restore",
            "Save or restore all Kraken settings");
        Preference note=new Preference(a);note.setSelectable(false);
        note.setTitle("Morphe backup does not include Kraken");
        note.setSummary("Kraken settings are stored separately, so they are not part of "
            +"Morphe's backup/restore. Use the options below instead. "
            +"Backup file: Download/KrakenLiquidGlass/kraken-config.json");
        backup.addPreference(note);
        Preference backupNow=new Preference(a);backupNow.setIcon(new Mark(a,"backup"));
        backupNow.setTitle("Back up now");
        backupNow.setSummary("Save all Kraken settings to Download/KrakenLiquidGlass");
        backupNow.setOnPreferenceClickListener(pref->{
            new Thread(()->{
                try{writeBackup(a);toast(a,"Kraken settings backed up");}
                catch(Exception e){toast(a,"Backup failed: "+e.getMessage());}
            },"KrakenBackup").start();
            return true;
        });backup.addPreference(backupNow);
        Preference restore=new Preference(a);restore.setIcon(new Mark(a,"restore"));
        restore.setTitle("Restore backup");
        restore.setSummary("Replace current Kraken settings with the saved backup");
        restore.setOnPreferenceClickListener(pref->{
            new android.app.AlertDialog.Builder(a).setTitle("Restore Kraken settings?")
                .setMessage("Your current Kraken settings will be replaced by the backup in Download/KrakenLiquidGlass.")
                .setNegativeButton("Cancel",null).setPositiveButton("Restore",(dialog,which)->
                    new Thread(()->{
                        try{restoreBackup(a);toast(a,"Kraken settings restored");a.runOnUiThread(()->populate(page,a));}
                        catch(Exception e){toast(a,"Restore failed: "+e.getMessage());}
                    },"KrakenRestore").start())
                .show();
            return true;
        });backup.addPreference(restore);
        toggle(backup,a,"Auto-backup on app start","auto_backup",false)
            .setSummary("Every time YouTube starts, save a fresh backup and delete the older one");

        Runnable update=()->{navigation.setEnabled(enabled());optics.setEnabled(enabled());menus.setEnabled(enabled());amount.setEnabled(enabled()&&blur());menuOptics.setEnabled(enabled()&&panels());};
        master.setOnPreferenceChangeListener((p,v)->{set("enabled",(Boolean)v);update.run();return true;});
        blur.setOnPreferenceChangeListener((p,v)->{set("blur",(Boolean)v);update.run();return true;});
        panels.setOnPreferenceChangeListener((p,v)->{set("panels",(Boolean)v);update.run();return true;});
        update.run();

        PreferenceCategory maintenance=category(page,a,"Maintenance");
        Preference reset=new Preference(a);reset.setIcon(new Mark(a,"reset"));reset.setTitle("Reset all settings");
        reset.setSummary("Back to defaults, without turning Liquid Glass off");
        reset.setOnPreferenceClickListener(p->{
            new android.app.AlertDialog.Builder(a).setTitle("Reset Liquid Glass settings?").setMessage("Your custom sizes, effects and menu settings will return to their defaults.")
                .setNegativeButton("Cancel",null).setPositiveButton("Reset",(dialog,which)->{
                    boolean on=enabled();boolean auto=autoBackup();
                    prefs.edit().clear().putBoolean("enabled",on).putBoolean("auto_backup",auto).apply();
                    requireRestart();changed();populate(page,a);
                }).show();return true;
        });maintenance.addPreference(reset);
        PreferenceCategory about=category(page,a,"About");
        Preference version=new Preference(a);version.setTitle("Version");version.setSummary("0.4.60");
        version.setIcon(new GlassIcon(a));version.setSelectable(false);about.addPreference(version);
        Preference github=new Preference(a);github.setTitle("GitHub");github.setIcon(new Mark(a,"link"));
        github.setSummary("Source code and releases");
        github.setOnPreferenceClickListener(p->{
            try{a.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("https://github.com/abhi0-tech/kraken-liquidglass")));}
            catch(android.content.ActivityNotFoundException e){android.widget.Toast.makeText(a,"No browser available",android.widget.Toast.LENGTH_SHORT).show();}
            return true;
        });about.addPreference(github);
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
                public void onProgressChanged(SeekBar s,int p,boolean user){valueText.setText((p+min)+unit);if(user&&number(key,fallback)!=p+min){prefs.edit().putInt(key,p+min).apply();requireRestart();}}
                public void onStartTrackingTouch(SeekBar s){}
                public void onStopTrackingTouch(SeekBar s){changed();}
            });
        }
    }
    /** Theme-tinted vector stencil, matching design/kraken-settings.svg. */
    /** A self-contained scene. Never capture the settings window or the user's feed. */
    private static final class Preview extends View implements SharedPreferences.OnSharedPreferenceChangeListener {
        final boolean menu;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);

        final boolean dark;
        android.graphics.RuntimeShader lens;
        PanelGlass.Frame scene;
        android.graphics.BitmapShader texture;
        int lastBlur=-1;
        float selected=0,goal=0;long pulse;
        Preview(Context context,boolean menus){
            super(context);menu=menus;
            dark=android.graphics.Color.red(new TextView(context).getCurrentTextColor())>140;
            setContentDescription(menu?"Menu preview":"Navigation preview. Tap to change tabs.");
            if(!menu)setOnClickListener(v->{goal=(goal+1)%3;pulse=android.os.SystemClock.uptimeMillis();invalidate();});
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();prefs.registerOnSharedPreferenceChangeListener(this);}
        @Override protected void onDetachedFromWindow(){prefs.unregisterOnSharedPreferenceChangeListener(this);super.onDetachedFromWindow();}
        public void onSharedPreferenceChanged(SharedPreferences p,String key){
            if("strength".equals(key)||"chromatic".equals(key))pulse=android.os.SystemClock.uptimeMillis();
            postInvalidateOnAnimation();
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            if(w<2||h<2)return;
            float scale=Math.min(1f,340f/w);
            android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(Math.round(w*scale),Math.max(1,Math.round(h*scale)),android.graphics.Bitmap.Config.ARGB_8888);
            Canvas c=new Canvas(b);
            float x=b.getWidth(),y=b.getHeight();
            paint.reset();paint.setAntiAlias(true);
            paint.setShader(new android.graphics.LinearGradient(0,0,x,y,new int[]{0xff143157,0xff527baf,0xffd8b4a0},null,android.graphics.Shader.TileMode.CLAMP));
            c.drawPaint(paint);paint.setShader(null);
            paint.setColor(0xfff7c78c);c.drawCircle(.73f*x,.35f*y,.28f*y,paint);
            for(int i=0;i<4;i++){
                paint.setColor(new int[]{0xff628ea1,0xff356780,0xff24445f,0xff122a47}[i]);
                android.graphics.Path hill=new android.graphics.Path();
                hill.moveTo(0,y);
                for(int j=0;j<=80;j++)hill.lineTo(x*j/80,y*(float)(.44+.135*i+.155*Math.cos(j*.082+i*1.9)));
                hill.lineTo(x,y);hill.close();c.drawPath(hill,paint);
            }
            // Curved contour lines make distortion visible even over flat colours.
            paint.setStrokeWidth(1.4f);paint.setStyle(Paint.Style.STROKE);
            for(int i=0;i<15;i++){
                paint.setColor(i%3==0?0xa3ffdfab:0x6694e6ff);
                float offset=(i-2)*x/11f;
                android.graphics.Path path=new android.graphics.Path();
                path.moveTo(offset,0);path.cubicTo(offset+x*.26f,y*.34f,offset-x*.18f,y*.73f,offset+x*.08f,y);
                c.drawPath(path,paint);
            }
            paint.setStyle(Paint.Style.FILL);
            scene=new PanelGlass.Frame(b,0,0,w,h);lastBlur=-1;
        }
        private float smooth(float t){
            float f=Math.max(0f,(t-.45f)/.55f);return f*f*(3f-2f*f);
        }
        private void render(Canvas c,float w,float h,float u){
            if(lens==null)lens=new android.graphics.RuntimeShader(menu?GlassShader.PANEL_COMPOSITE:GlassShader.CODE);
            int blurPx=menu?menuBlur():blur()?blurAmount():0;
            if(lastBlur!=blurPx){
                android.graphics.Bitmap image=scene.blurred(blurPx);
                android.graphics.Shader.TileMode clamp=android.graphics.Shader.TileMode.CLAMP;
                texture=new android.graphics.BitmapShader(image,clamp,clamp);
                android.graphics.Matrix m=new android.graphics.Matrix();m.setScale(w/image.getWidth(),h/image.getHeight());texture.setLocalMatrix(m);
                lastBlur=blurPx;
            }
            lens.setFloatUniform("dark",dark?1f:0f);
            lens.setFloatUniform("strengthScale",(menu?menuStrength():strength())/100f);
            lens.setFloatUniform("chromatic",chromatic()?1f:0f);
            float bw=w*width()/100f,bh=54*u*size()/100f;
            float left=(w-bw)/2,top=h-bh-gap()*u,cell=bw/3;
            float center=left+bw/2+(cell*(selected+.5f)-bw/2)*iconSpacing()/100f;
            if(menu){
                android.graphics.Matrix m=new android.graphics.Matrix();
                m.setScale(w/scene.bitmap.getWidth(),h/scene.bitmap.getHeight());m.postTranslate(-w*.14f,-h*.1f);texture.setLocalMatrix(m);
                lens.setInputShader("backdrop",texture);lens.setInputShader("video",texture);
                lens.setInputShader("scene",new android.graphics.LinearGradient(0,0,1,1,0,0,android.graphics.Shader.TileMode.CLAMP));
                lens.setFloatUniform("sheetTop",0f);lens.setFloatUniform("sheetBottom",h*.8f);lens.setFloatUniform("videoBlur",0f);lens.setFloatUniform("videoArea",0,0,0,0);lens.setFloatUniform("hasVideo",0f);
                lens.setFloatUniform("size",w*.72f,h*.8f);lens.setFloatUniform("density",u);
                lens.setFloatUniform("radius",18*u);lens.setFloatUniform("opacity",menuOpacity()/100f);
            }else{
                lens.setInputShader("scene",texture);lens.setFloatUniform("bounds",left,top,left+bw,top+bh);
                float t=Math.min(1f,(android.os.SystemClock.uptimeMillis()-pulse)/820f);
                float lift=1f-smooth(t);
                if(t<1f)postInvalidateOnAnimation();
                float half=cell*(.40f+.12f*lift);
                center=Math.max(half,Math.min(w-half,center));
                float cy=top+bh*.5f,ry=Math.min(h-cy,bh*.5f-2*u+14*u*lift);
                lens.setFloatUniform("pill",center-half,cy-ry,center+half,cy+ry);
                lens.setFloatUniform("roundness",rounding()/100f);lens.setFloatUniform("pad",0f);
                lens.setFloatUniform("lift",lift);
                lens.setFloatUniform("frost",0f);lens.setFloatUniform("tintAmount",navbarTint()/100f);
            }
            paint.setShader(lens);paint.setColor(0xffffffff);
            if(menu)c.translate(w*.14f,h*.1f);
            if(enabled()&&(!menu||panels()))c.drawRect(0,0,menu?w*.72f:w,menu?h*.8f:h,paint);
            else{
                paint.setShader(null);paint.setColor(dark?0xff181818:0xfffafafa);
                if(menu)c.drawRoundRect(0,0,w*.72f,h*.8f,16*u,16*u,paint);
                else c.drawRect(0,top,w,h,paint);
            }
            paint.setShader(null);paint.setColor(dark?0xffffffff:0xff15171a);
            paint.setTextSize((menu?14:11)*u);paint.setTextAlign(menu?Paint.Align.LEFT:Paint.Align.CENTER);
            if(menu){
                c.drawText("Playback speed",18*u,h*.31f,paint);
                c.drawText("Quality",18*u,h*.62f,paint);
                paint.setTextAlign(Paint.Align.RIGHT);c.drawText("1×",w*.72f-18*u,h*.31f,paint);c.drawText("1080p",w*.72f-18*u,h*.62f,paint);
            }else{
                if(glow())paint.setShadowLayer(2*u,0,0,dark?0xff000000:0xffffffff);
                for(int i=0;i<3;i++){
                    float x=left+bw/2+(cell*(i+.5f)-bw/2)*iconSpacing()/100f;
                    paint.setStyle(i==Math.round(selected)?Paint.Style.FILL:Paint.Style.STROKE);paint.setStrokeWidth(1.6f*u);
                    float iconCy=iconLabels()?top+bh*.42f:top+bh*.5f;
                    c.drawRoundRect(x-7*u,iconCy-7*u,x+7*u,iconCy+7*u,(i+1)*2.5f*u,(i+1)*2.5f*u,paint);
                    paint.setStyle(Paint.Style.FILL);
                    if(iconLabels()){
                        paint.setTextSize(8*u);paint.setTextAlign(Paint.Align.CENTER);
                        c.drawText(new String[]{"Home","Shorts","Subs"}[i],x,top+bh*.86f,paint);
                    }
                }
            }
        }
        @Override protected void onDraw(Canvas c){
            if(scene==null)return;
            float w=getWidth(),h=getHeight(),u=Math.min(h/114f,w/310f);
            paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
            c.drawBitmap(scene.bitmap,null,new RectF(0,0,w,h),paint);
            selected+=slide()?(goal-selected)*.22f:goal-selected;
            if(Math.abs(goal-selected)>.005f)postInvalidateOnAnimation();else selected=goal;
            int save=c.save();
            try{render(c,w,h,u);}catch(RuntimeException e){
                paint.reset();paint.setColor(0xffffffff);paint.setTextSize(14*u);c.drawText("Preview unavailable",16*u,h/2,paint);
            }finally{c.restoreToCount(save);}
        }
    }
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
                case "link":c.drawLine(5,19,19,5,pen);c.drawLine(9,5,19,5,pen);c.drawLine(19,5,19,15,pen);break;
                case "back":c.drawLine(4,12,20,12,pen);c.drawLine(4,12,11,5,pen);c.drawLine(4,12,11,19,pen);break;
                case "enabled":c.drawArc(4,4,20,20,-55,290,false,pen);c.drawLine(12,2,12,11,pen);break;
                case "navigation":case "slide":
                    c.drawRoundRect(1,7,23,17,5,5,pen);c.drawCircle(7,12,2.4f,pen);c.drawPoint(14,12,pen);c.drawPoint(18,12,pen);break;
                case "menus":case "panels":
                    c.drawRoundRect(3,4,21,20,3,3,pen);c.drawLine(7,9,17,9,pen);c.drawLine(7,14,14,14,pen);break;
                case "reset":c.drawArc(4,4,20,20,210,285,false,pen);c.drawLine(4,4,4,10,pen);c.drawLine(4,10,10,10,pen);break;
                case "chromatic":c.drawCircle(9,12,6,pen);c.drawCircle(15,12,6,pen);break;
                case "glow":c.drawCircle(12,12,5,pen);for(int i=0;i<8;i++){c.drawLine(12,2,12,4,pen);c.rotate(45,12,12);}break;
                case "backup":c.drawRoundRect(4,3,20,21,3,3,pen);c.drawLine(12,8,12,15,pen);c.drawLine(8,12,12,16,pen);c.drawLine(16,12,12,16,pen);break;
                case "restore":c.drawRoundRect(4,3,20,21,3,3,pen);c.drawLine(12,16,12,9,pen);c.drawLine(8,12,12,8,pen);c.drawLine(16,12,12,8,pen);break;
                case "icon_labels":c.drawCircle(12,9,4,pen);c.drawLine(6,19,18,19,pen);break;
                case "icon_spacing":c.drawCircle(5,12,2.4f,pen);c.drawCircle(19,12,2.4f,pen);c.drawLine(9,12,15,12,pen);break;
                case "auto_backup":c.drawArc(4,4,20,20,210,285,false,pen);c.drawLine(4,4,4,10,pen);c.drawLine(4,10,10,10,pen);break;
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
            canvas.drawCircle(12,12,9.6f,paint);
            canvas.drawArc(5.7f,5.7f,18.3f,18.3f,193,65,false,paint);
            canvas.drawArc(4.8f,4.8f,19.2f,19.2f,26,39,false,paint);
            paint.setStyle(Paint.Style.FILL);canvas.drawCircle(14.5f,6.5f,1.15f,paint);
            paint.setStyle(Paint.Style.STROKE);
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
        if(android.os.Build.VERSION.SDK_INT>=33){
            PanelGlass.resumed(a);
            GlassController.resumeRoot(a.getWindow().getDecorView());
        }
        a.getWindow().getDecorView().post(() -> { if(!a.isFinishing()&&!a.isDestroyed()) { try { scan(a.getFragmentManager(),0); } catch (RuntimeException e) { android.util.Log.w("KrakenGlass","Settings scan failed",e); } } });
    }
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
    private static int dp(Context c,int n) { return Math.round(n*c.getResources().getDisplayMetrics().density); }
}
