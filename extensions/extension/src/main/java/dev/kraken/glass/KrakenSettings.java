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
    static int iconSize() { return Math.max(80,Math.min(150,number("icon_size",110))); }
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
            refreshSavedAnchors(page);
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
            boolean showPreview="kraken_section_navigation".equals(page.getKey())
                ||"kraken_section_optics".equals(page.getKey())||"kraken_section_advanced".equals(page.getKey())
                ||"kraken_section_menus".equals(page.getKey());
            int previewHeight=showPreview&&android.os.Build.VERSION.SDK_INT>=33?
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
                if(!"kraken_section_menus".equals(page.getKey()))GlassController.refreshPreviewForSettings();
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
            refreshSavedAnchors(child);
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
            "Make the bar and icons fit your screen");
        PreferenceCategory shape=category(navigation,a,"Size and position");
        slider(shape,a,"Bar height","%",75,100,"size",88);
        slider(shape,a,"Bar width","%",80,100,"width",92);
        slider(shape,a,"Distance from bottom"," dp",0,40,"gap",10);
        PreferenceCategory icons=category(navigation,a,"Icons");
        slider(icons,a,"Icon size","%",80,150,"icon_size",110);
        toggle(icons,a,"Show icon labels","icon_labels",true)
            .setSummary("Home, Shorts, Subscriptions and other names under the icons");
        PreferenceCategory gesture=category(navigation,a,"Gestures");
        toggle(gesture,a,"Slide to change tabs","slide",true)
            .setSummary("Drag over icons to switch tabs when you release");

        PreferenceScreen optics=subpage(page,a,"optics","Glass appearance",
            "Choose how clear, tinted or frosted the glass looks");
        PreferenceCategory lens=category(optics,a,"Look and feel");
        slider(lens,a,"Glass distortion","%",0,100,"strength",100);
        slider(lens,a,"Glass tint","%",0,35,"navbar_tint",18);
        // One control replaces the old blur switch + amount, retaining both
        // stored keys for existing backups and the live renderer.
        slider(lens,a,"Background blur"," px",0,20,"navbar_blur",0);
        PreferenceScreen advanced=subpage(optics,a,"advanced","Advanced appearance",
            "Optional fine-tuning of shape, spacing and optical details");
        PreferenceCategory fineShape=category(advanced,a,"Shape");
        slider(fineShape,a,"Corner roundness","%",30,100,"rounding",100);
        slider(fineShape,a,"Icon spacing","%",70,110,"icon_spacing",100);
        slider(fineShape,a,"Selected bubble size","%",100,220,"pill_enlarge",130);
        PreferenceCategory details=category(advanced,a,"Details");
        toggle(details,a,"Colour at glass edges","chromatic",true)
            .setSummary("Subtle rainbow highlights where the glass bends");
        toggle(details,a,"Improve icon contrast","glow",true)
            .setSummary("Soft outline keeps icons readable over bright content");

        PreferenceScreen menus=subpage(page,a,"menus","Menus and popups",
            "Glass for video options, share sheets and dialogs");
        SwitchPreference panels=toggle(menus,a,"Glass menus","panels",true);
        panels.setSummary("Apply liquid glass to supported menus and sheets");
        PreferenceCategory menuOptics=category(menus,a,"Menu appearance");
        slider(menuOptics,a,"Menu blur"," px",0,32,"menu_blur_px",3);
        slider(menuOptics,a,"Menu tint","%",20,85,"menu_opacity",30);
        slider(menuOptics,a,"Menu glass distortion","%",0,100,"menu_strength",100);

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

        Runnable update=()->{menuOptics.setEnabled(panels());};
        master.setOnPreferenceChangeListener((p,v)->{set("enabled",(Boolean)v);update.run();return true;});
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
        Preference version=new Preference(a);version.setTitle("Version");version.setSummary("0.4.70");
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
        SwitchPreference p=new ResetSwitchPreference(c,key,fallback);p.setTitle(title);p.setKey("kraken_"+key);p.setPersistent(false);
        p.setIcon(new Mark(c,key));p.setChecked(bool(key,fallback));
        p.setOnPreferenceChangeListener((pref,v)->{set(key,(Boolean)v);return true;});
        group.addPreference(p);return p;
    }
    private static SliderPreference slider(android.preference.PreferenceGroup group,Context c,String title,String unit,int min,int max,String key,int fallback){
        SliderPreference p=new SliderPreference(c,title,unit,min,max,key,fallback);group.addPreference(p);return p;
    }
    /** The saved anchor is the value when this settings page was opened. */
    private static void refreshSavedAnchors(android.preference.PreferenceGroup group){
        for(int i=0;i<group.getPreferenceCount();i++){
            Preference p=group.getPreference(i);
            if(p instanceof SliderPreference)((SliderPreference)p).rememberSaved();
            else if(p instanceof ResetSwitchPreference)((ResetSwitchPreference)p).rememberSaved();
            else if(p instanceof android.preference.PreferenceGroup&&!(p instanceof PreferenceScreen))
                refreshSavedAnchors((android.preference.PreferenceGroup)p);
        }
    }
    private static void tick(View v){v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);}
    private static android.widget.ImageButton resetButton(Context c,String description){
        android.widget.ImageButton b=new android.widget.ImageButton(c);
        b.setImageDrawable(new Mark(c,"reset"));b.setContentDescription(description);
        b.setFocusable(false);
        android.util.TypedValue ripple=new android.util.TypedValue();
        if(c.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,ripple,true)&&ripple.resourceId!=0)
            b.setBackgroundResource(ripple.resourceId);
        b.setPadding(dp(c,9),dp(c,9),dp(c,9),dp(c,9));
        return b;
    }
    private static final class ResetSwitchPreference extends SwitchPreference{
        final String setting;final boolean fallback;boolean saved;
        private java.lang.ref.WeakReference<View> row=new java.lang.ref.WeakReference<>(null);
        ResetSwitchPreference(Context c,String setting,boolean fallback){
            super(c);this.setting=setting;this.fallback=fallback;rememberSaved();
        }
        void rememberSaved(){boolean value=bool(setting,fallback);if(saved!=value){saved=value;notifyChanged();}}
        @Override protected void onClick(){
            boolean old=isChecked();super.onClick();
            View v=row.get();if(v!=null&&old!=isChecked())tick(v);
        }
        @Override protected void onBindView(View v){
            super.onBindView(v);row=new java.lang.ref.WeakReference<>(v);
            View summary=v.findViewById(android.R.id.summary);
            if(summary instanceof TextView){
                CharSequence original=getSummary();
                ((TextView)summary).setText((original==null||original.length()==0?"":original+"\n")
                    +"Default: "+(fallback?"On":"Off")+" · Saved: "+(saved?"On":"Off"));
                summary.setVisibility(View.VISIBLE);
            }
            View frame=v.findViewById(android.R.id.widget_frame);
            if(!(frame instanceof ViewGroup))return;
            LinearLayout widgets;
            if(frame instanceof LinearLayout)widgets=(LinearLayout)frame;
            else{
                ViewGroup container=(ViewGroup)frame;
                widgets=container.findViewWithTag("kraken_switch_widgets");
                if(widgets==null){
                    widgets=new LinearLayout(getContext());widgets.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    widgets.setTag("kraken_switch_widgets");
                    while(container.getChildCount()>0){
                        View child=container.getChildAt(0);container.removeViewAt(0);widgets.addView(child);
                    }
                    container.addView(widgets);
                }
            }
            final String tag="kraken_switch_reset";
            android.widget.ImageButton reset=widgets.findViewWithTag(tag);
            if(reset==null){
                reset=resetButton(getContext(),"Reset "+getTitle());reset.setTag(tag);
                widgets.addView(reset,0,new LinearLayout.LayoutParams(dp(getContext(),42),dp(getContext(),42)));
            }
            reset.setContentDescription("Reset "+getTitle()+" to "+(fallback?"On":"Off")+". Hold to restore saved value.");
            reset.setEnabled(isEnabled()&&(isChecked()!=fallback||isChecked()!=saved));
            reset.setAlpha(reset.isEnabled()?1f:.35f);
            reset.setOnClickListener(b->{
                if(isChecked()!=fallback&&callChangeListener(fallback)){setChecked(fallback);tick(b);notifyChanged();}
            });
            reset.setOnLongClickListener(b->{
                if(isChecked()!=saved&&callChangeListener(saved)){setChecked(saved);tick(b);notifyChanged();}
                return true;
            });
        }
    }
    /** Small markers below the track show the two magnetic values. */
    private static final class AnchorSeekBar extends SeekBar{
        final Paint marks=new Paint(Paint.ANTI_ALIAS_FLAG);
        int defaultAnchor,savedAnchor;
        AnchorSeekBar(Context c){super(c);marks.setColor(new TextView(c).getCurrentTextColor());}
        void anchors(int defaults,int saved){defaultAnchor=defaults;savedAnchor=saved;invalidate();}
        @Override protected synchronized void onDraw(Canvas canvas){
            super.onDraw(canvas);
            if(getMax()<=0)return;
            float left=getPaddingLeft(),right=getWidth()-getPaddingRight();
            float y=getHeight()-dp(getContext(),5),radius=dp(getContext(),2);
            for(int i=0;i<2;i++){
                float at=(i==0?defaultAnchor:savedAnchor)/(float)getMax();
                if(getLayoutDirection()==View.LAYOUT_DIRECTION_RTL)at=1-at;
                marks.setAlpha(i==0?150:230);marks.setStyle(i==0?Paint.Style.STROKE:Paint.Style.FILL);
                marks.setStrokeWidth(Math.max(1,dp(getContext(),1)));
                canvas.drawCircle(left+(right-left)*at,y,radius,marks);
            }
        }
    }
    private static final class SliderPreference extends Preference{
        final String title,unit,key;final int min,max,fallback;
        int saved;
        SliderPreference(Context c,String title,String unit,int min,int max,String key,int fallback){
            super(c);this.title=title;this.unit=unit;this.min=min;this.max=max;this.key=key;this.fallback=fallback;
            setKey("kraken_"+key);setPersistent(false);setSelectable(false);rememberSaved();
        }
        private int read(){
            int value="navbar_blur".equals(key)?(blur()?blurAmount():0):number(key,fallback);
            return Math.max(min,Math.min(max,value));
        }
        void rememberSaved(){int value=read();if(saved!=value){saved=value;notifyChanged();}}
        private String format(int value){
            if(value==0&&("navbar_blur".equals(key)||"menu_blur_px".equals(key)))return "Off";
            return value+unit;
        }
        private void write(int value){
            if(read()==value)return;
            if("navbar_blur".equals(key)){
                SharedPreferences.Editor edit=prefs.edit().putBoolean("blur",value>0);
                if(value>0)edit.putInt("blur_amount",value);
                edit.apply();
            }else prefs.edit().putInt(key,value).apply();
            requireRestart();
        }
        @Override protected View onCreateView(ViewGroup parent){
            Context c=getContext();LinearLayout layout=new LinearLayout(c);layout.setOrientation(LinearLayout.VERTICAL);
            layout.setPadding(dp(c,20),dp(c,8),dp(c,16),dp(c,9));
            LinearLayout row=new LinearLayout(c);row.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView label=new TextView(c);label.setTextSize(16);label.setText(title);
            row.addView(label,new LinearLayout.LayoutParams(0,-2,1));
            TextView value=new TextView(c);value.setTextSize(15);value.setAlpha(.85f);
            row.addView(value,new LinearLayout.LayoutParams(-2,-2));
            row.addView(resetButton(c,"Reset "+title),new LinearLayout.LayoutParams(dp(c,44),dp(c,44)));
            layout.addView(row);AnchorSeekBar seek=new AnchorSeekBar(c);layout.addView(seek,new LinearLayout.LayoutParams(-1,dp(c,40)));
            LinearLayout anchors=new LinearLayout(c);anchors.setGravity(android.view.Gravity.CENTER_VERTICAL);
            TextView defaults=new TextView(c),savedText=new TextView(c);
            for(TextView anchor:new TextView[]{defaults,savedText}){
                anchor.setTextSize(12);anchor.setAlpha(.72f);anchor.setPadding(dp(c,9),dp(c,5),dp(c,9),dp(c,5));
                anchor.setClickable(true);anchor.setFocusable(false);
            }
            anchors.addView(defaults,new LinearLayout.LayoutParams(0,-2,1));
            savedText.setGravity(android.view.Gravity.END);anchors.addView(savedText,new LinearLayout.LayoutParams(0,-2,1));
            layout.addView(anchors);return layout;
        }
        @Override protected void onBindView(View view){
            super.onBindView(view);
            LinearLayout layout=(LinearLayout)view;LinearLayout row=(LinearLayout)layout.getChildAt(0);
            TextView label=(TextView)row.getChildAt(0),valueText=(TextView)row.getChildAt(1);
            android.widget.ImageButton reset=(android.widget.ImageButton)row.getChildAt(2);
            AnchorSeekBar seek=(AnchorSeekBar)layout.getChildAt(1);LinearLayout anchors=(LinearLayout)layout.getChildAt(2);
            TextView defaults=(TextView)anchors.getChildAt(0),savedText=(TextView)anchors.getChildAt(1);
            label.setText(title);seek.setOnSeekBarChangeListener(null);seek.setMax(max-min);seek.setProgress(read()-min);
            seek.setContentDescription(title);seek.anchors(fallback-min,saved-min);
            defaults.setContentDescription("Reset "+title+" to default "+format(fallback));
            savedText.setContentDescription("Restore "+title+" to the value when this page opened: "+format(saved));
            defaults.setText("Default: "+format(fallback));savedText.setText("Saved: "+format(saved));
            Runnable sync=()->{
                int value=read();valueText.setText(format(value));reset.setEnabled(isEnabled()&&value!=fallback);
                reset.setAlpha(reset.isEnabled()?1f:.35f);
            };
            sync.run();
            for(View item:new View[]{seek,label,valueText,defaults,savedText})item.setEnabled(isEnabled());
            java.util.function.IntConsumer jump=target->{
                if(!isEnabled())return;
                if(read()!=target){write(target);seek.setProgress(target-min);tick(seek);sync.run();changed();}
            };
            reset.setContentDescription("Reset "+title+" to "+format(fallback));
            reset.setOnClickListener(v->jump.accept(fallback));defaults.setOnClickListener(v->jump.accept(fallback));
            savedText.setOnClickListener(v->jump.accept(saved));
            seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                int lastSnap=Integer.MIN_VALUE;boolean tracking;
                public void onProgressChanged(SeekBar s,int p,boolean user){
                    if(!user)return;
                    int raw=p+min,value=raw,anchor=Integer.MIN_VALUE;
                    int tolerance=Math.max(1,Math.round((max-min)*.025f));
                    int d0=Math.abs(raw-fallback),d1=Math.abs(raw-saved);
                    if(Math.min(d0,d1)<=tolerance){anchor=d0<=d1?fallback:saved;value=anchor;}
                    if(anchor!=Integer.MIN_VALUE&&anchor!=lastSnap)tick(s);
                    lastSnap=anchor;
                    if(value!=raw)s.setProgress(value-min);
                    write(value);sync.run();
                    if(!tracking)changed();
                }
                public void onStartTrackingTouch(SeekBar s){tracking=true;lastSnap=Integer.MIN_VALUE;}
                public void onStopTrackingTouch(SeekBar s){tracking=false;lastSnap=Integer.MIN_VALUE;changed();}
            });
        }
    }
    /** Theme-tinted vector stencil, matching design/kraken-settings.svg. */
    /** A self-contained scene. Never capture the settings window or the user's feed. */
    private static final class Preview extends View implements SharedPreferences.OnSharedPreferenceChangeListener {
        final boolean menu;
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);

        final boolean dark;
        final NavbarPreview navbar;
        android.graphics.RuntimeShader lens;
        PanelGlass.Frame scene;
        android.graphics.BitmapShader texture;
        int lastBlur=-1;
        private android.graphics.Bitmap motionTile;
        private Canvas motionCanvas;
        private final Paint motionPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final android.graphics.Rect motionSource=new android.graphics.Rect(),motionTarget=new android.graphics.Rect();
        private long motionStart;
        Preview(Context context,boolean menus){
            super(context);menu=menus;
            dark=android.graphics.Color.red(new TextView(context).getCurrentTextColor())>140;
            setContentDescription(menu?"Menu preview":"Navigation preview. Tap to change tabs.");
            navbar=menu?null:new NavbarPreview(this,dark);
        }
        @Override protected void onAttachedToWindow(){super.onAttachedToWindow();prefs.registerOnSharedPreferenceChangeListener(this);}
        @Override protected void onDetachedFromWindow(){prefs.unregisterOnSharedPreferenceChangeListener(this);super.onDetachedFromWindow();}
        @Override public boolean onTouchEvent(android.view.MotionEvent e){
            return navbar!=null?navbar.touch(e):super.onTouchEvent(e);
        }
        @Override public boolean performClick(){super.performClick();return true;}
        public void onSharedPreferenceChanged(SharedPreferences p,String key){
            if(navbar!=null)navbar.changed(key);
            postInvalidateOnAnimation();
        }
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            if(w<2||h<2)return;
            float scale=Math.min(1f,(menu?340f:660f)/w);
            android.graphics.Bitmap b=android.graphics.Bitmap.createBitmap(Math.round(w*scale),Math.max(1,Math.round(h*scale)),android.graphics.Bitmap.Config.ARGB_8888);
            if(!menu){
                // High-contrast moving test card: edges and colours cross the
                // lens continuously so even small distortion changes are clear.
                int bw=b.getWidth(),bh=b.getHeight();
                motionTile=android.graphics.Bitmap.createBitmap(bw*2,bh,android.graphics.Bitmap.Config.ARGB_8888);
                Canvas sample=new Canvas(motionTile);
                paint.reset();paint.setAntiAlias(true);
                paint.setShader(new android.graphics.LinearGradient(0,0,bw*2f,bh,
                    new int[]{0xff071b31,0xff1742a2,0xffdb384e,0xfff7b844,0xff266b6d},null,android.graphics.Shader.TileMode.CLAMP));
                sample.drawPaint(paint);paint.setShader(null);
                float step=bh*.32f;
                for(int i=0;i<12;i++){
                    float x=i*bw/5f-bw*.12f;
                    paint.setColor(new int[]{0xffefebe5,0xff17244c,0xfffd913c,0xff33b9a9}[i%4]);
                    sample.save();sample.rotate(-22,x,bh*.55f);
                    sample.drawRoundRect(x,bh*.04f,x+bw*.14f,bh*.96f,step*.23f,step*.23f,paint);
                    paint.setColor(i%2==0?0xff121827:0xfff9f7ed);
                    for(int j=0;j<3;j++)sample.drawRect(x+bw*.017f,bh*(.24f+.18f*j),x+bw*.12f,bh*(.28f+.18f*j),paint);
                    sample.restore();
                }
                paint.setColor(0x99ffffff);paint.setStrokeWidth(Math.max(1.5f,bh*.009f));
                for(float x=0;x<bw*2;x+=step)sample.drawLine(x,0,x+bh*.16f,bh,paint);
                for(float y=step*.4f;y<bh;y+=step)sample.drawLine(0,y,bw*2,y,paint);
                motionCanvas=new Canvas(b);motionTarget.set(0,0,bw,bh);
                motionStart=android.os.SystemClock.uptimeMillis();
                scene=new PanelGlass.Frame(b,0,0,w,h);lastBlur=-1;return;
            }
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
        private void render(Canvas c,float w,float h,float u){
            if(lens==null)lens=new android.graphics.RuntimeShader(GlassShader.PANEL_COMPOSITE);
            int blurPx=menuBlur();
            if(lastBlur!=blurPx){
                android.graphics.Bitmap image=scene.blurred(blurPx);
                android.graphics.Shader.TileMode clamp=android.graphics.Shader.TileMode.CLAMP;
                texture=new android.graphics.BitmapShader(image,clamp,clamp);
                android.graphics.Matrix m=new android.graphics.Matrix();m.setScale(w/image.getWidth(),h/image.getHeight());texture.setLocalMatrix(m);
                lastBlur=blurPx;
            }
            lens.setFloatUniform("dark",dark?1f:0f);
            lens.setFloatUniform("strengthScale",menuStrength()/100f);
            lens.setFloatUniform("chromatic",chromatic()?1f:0f);
            android.graphics.Matrix m=new android.graphics.Matrix();
            m.setScale(w/scene.bitmap.getWidth(),h/scene.bitmap.getHeight());m.postTranslate(-w*.14f,-h*.1f);texture.setLocalMatrix(m);
            lens.setInputShader("backdrop",texture);lens.setInputShader("video",texture);
            lens.setInputShader("scene",new android.graphics.LinearGradient(0,0,1,1,0,0,android.graphics.Shader.TileMode.CLAMP));
            lens.setFloatUniform("sheetTop",0f);lens.setFloatUniform("sheetBottom",h*.8f);lens.setFloatUniform("videoBlur",0f);lens.setFloatUniform("videoArea",0,0,0,0);lens.setFloatUniform("hasVideo",0f);
            lens.setFloatUniform("size",w*.72f,h*.8f);lens.setFloatUniform("density",u);
            lens.setFloatUniform("radius",18*u);lens.setFloatUniform("opacity",menuOpacity()/100f);
            paint.setShader(lens);paint.setColor(0xffffffff);
            c.translate(w*.14f,h*.1f);
            if(panels())c.drawRect(0,0,w*.72f,h*.8f,paint);
            else{
                paint.setShader(null);paint.setColor(dark?0xff181818:0xfffafafa);
                c.drawRoundRect(0,0,w*.72f,h*.8f,16*u,16*u,paint);
            }
            paint.setShader(null);paint.setColor(dark?0xffffffff:0xff15171a);
            paint.setTextSize(14*u);paint.setTextAlign(Paint.Align.LEFT);
            c.drawText("Playback speed",18*u,h*.31f,paint);
            c.drawText("Quality",18*u,h*.62f,paint);
            paint.setTextAlign(Paint.Align.RIGHT);c.drawText("1×",w*.72f-18*u,h*.31f,paint);c.drawText("1080p",w*.72f-18*u,h*.62f,paint);
        }
        @Override protected void onDraw(Canvas c){
            if(scene==null)return;
            float w=getWidth(),h=getHeight(),u=Math.min(h/114f,w/310f);
            if(navbar!=null&&motionTile!=null&&motionCanvas!=null){
                android.os.PowerManager power=(android.os.PowerManager)getContext().getSystemService(Context.POWER_SERVICE);
                boolean animate=power==null||!power.isPowerSaveMode();
                int span=motionTile.getWidth()-scene.bitmap.getWidth();
                long elapsed=android.os.SystemClock.uptimeMillis()-motionStart;
                float phase=animate?(elapsed%10000L)/10000f:0f;
                int offset=Math.round(span*(.5f-.5f*(float)Math.cos(phase*2*Math.PI)));
                motionSource.set(offset,0,offset+scene.bitmap.getWidth(),scene.bitmap.getHeight());
                motionCanvas.drawBitmap(motionTile,motionSource,motionTarget,motionPaint);
                if(animate&&isAttachedToWindow()&&isShown()&&getWindowVisibility()==View.VISIBLE)postInvalidateDelayed(40);
            }
            paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
            c.drawBitmap(scene.bitmap,null,new RectF(0,0,w,h),paint);
            if(navbar!=null){
                try{navbar.draw(c,scene.bitmap);}catch(RuntimeException|LinkageError e){
                    paint.reset();paint.setColor(0xffffffff);paint.setTextSize(14*u);c.drawText("Preview unavailable",16*u,h/2,paint);
                }
                return;
            }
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
