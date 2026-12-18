package dev.kraken.glass;

import android.app.Activity;
import android.app.Application;
import android.app.Fragment;
import android.app.FragmentManager;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceFragment;
import android.preference.PreferenceScreen;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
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
    static int size() { return prefs==null?88:prefs.getInt("size",88); }
    static int gap() { return prefs==null?16:prefs.getInt("gap",16); }
    private static void set(String key, boolean value) {
        prefs.edit().putBoolean(key,value).apply(); GlassController.refreshAll();
    }
    private static void set(String key, int value) {
        prefs.edit().putInt(key,value).apply(); GlassController.refreshAll();
    }
    private static void add(Fragment f) {
        try { addUnchecked(f); } catch (RuntimeException | LinkageError e) { android.util.Log.w("KrakenGlass","Settings entry unavailable",e); }
    }
    private static void addUnchecked(Fragment f) {
        if (!(f instanceof PreferenceFragment) || !f.getClass().getName().endsWith("YouTubePreferenceFragment")) return;
        PreferenceFragment fragment=(PreferenceFragment)f;
        PreferenceScreen screen=fragment.getPreferenceScreen();
        if (screen==null || screen.findPreference(KEY)!=null) return;
        Preference row=new Preference(fragment.getActivity());
        row.setKey(KEY);
        row.setTitle("Kraken Liquid Glass");
        row.setSummary("Floating navigation, optical effects and size");
        row.setOrder(Integer.MAX_VALUE-100);
        row.setOnPreferenceClickListener(p -> { show(fragment.getActivity()); return true; });
        screen.addPreference(row);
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
        a.getWindow().getDecorView().post(() -> { if(!a.isFinishing()&&!a.isDestroyed()) { try { scan(a.getFragmentManager(),0); } catch (RuntimeException e) { android.util.Log.w("KrakenGlass","Settings scan failed",e); } } });
    }
    @Override public void onActivityStarted(Activity a) {}
    @Override public void onActivityPaused(Activity a) {}
    @Override public void onActivityStopped(Activity a) {}
    @Override public void onActivitySaveInstanceState(Activity a,Bundle b) {}
    @Override public void onActivityDestroyed(Activity a) {}
    private static int dp(Context c,int n) { return Math.round(n*c.getResources().getDisplayMetrics().density); }
    private static void show(Activity a) {
        if(a==null || a.isFinishing()) return;
        LinearLayout panel=new LinearLayout(a);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(a,24),dp(a,8),dp(a,24),dp(a,16));
        Switch enable=new Switch(a);
        enable.setText("Enable Liquid Glass");
        enable.setChecked(enabled());
        panel.addView(enable);
        Switch chroma=new Switch(a);
        chroma.setText("Chromatic aberration");
        chroma.setChecked(chromatic());
        panel.addView(chroma);
        SeekBar scale=slider(a,panel,"Navigation size","%",75,100,size(),"size");
        SeekBar clearance=slider(a,panel,"Bottom clearance"," dp",0,40,gap(),"gap");
        Runnable state=() -> {
            chroma.setEnabled(enable.isChecked());
            scale.setEnabled(enable.isChecked());
            clearance.setEnabled(enable.isChecked());
        };
        enable.setOnCheckedChangeListener((v,b)->{set("enabled",b);state.run();});
        chroma.setOnCheckedChangeListener((v,b)->set("chromatic",b));
        state.run();
        TextView note=new TextView(a);
        note.setText("Disable Morphe's original Glass navigation bar before enabling Kraken. Changes apply when you return to YouTube.");
        note.setPadding(0,dp(a,12),0,0);
        panel.addView(note);
        ScrollView scroll=new ScrollView(a); scroll.addView(panel);
        new AlertDialog.Builder(a).setTitle("Kraken Liquid Glass").setView(scroll)
                .setNeutralButton("Reset",(d,w)-> {set("size",88);set("gap",16);set("chromatic",true);})
                .setPositiveButton("Done",null).show();
    }
    private static SeekBar slider(Context a,LinearLayout panel,String title,String unit,int min,int max,int value,String key) {
        TextView label=new TextView(a);
        label.setPadding(0,dp(a,16),0,0);
        label.setText(title+": "+value+unit);
        panel.addView(label);
        SeekBar seek=new SeekBar(a); seek.setMax(max-min);
        seek.setProgress(value-min); panel.addView(seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar s,int p,boolean user) {
                label.setText(title+": "+(p+min)+unit); if(user) set(key,p+min);
            }
            public void onStartTrackingTouch(SeekBar s) {}
            public void onStopTrackingTouch(SeekBar s) {}
        });
        return seek;
    }
}
