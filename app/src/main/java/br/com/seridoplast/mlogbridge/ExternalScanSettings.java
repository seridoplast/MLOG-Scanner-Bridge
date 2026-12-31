package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.HashSet;
import java.util.Set;
import java.util.Collections;

/** Opt-in preferences kept separate from the MLOG and Zebra modes. */
final class ExternalScanSettings {
    static final String ENABLED="external_scan_enabled_v424";
    static final String APPS="external_scan_allowed_apps_v424";
    private ExternalScanSettings(){}

    static SharedPreferences prefs(Context c){
        return c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);
    }
    static boolean configured(Context c){return prefs(c).getBoolean(ENABLED,false);}
    static boolean enabled(Context c){
        return configured(c) && !ZebraPassiveMode.enabled(c) && !AccessibilityDirectMode.enabled(c)
            && prefs(c).getBoolean(AdbScanMode.PREF,false);
    }
    static Set<String> allowed(Context c){
        Set<String> saved=prefs(c).getStringSet(APPS,Collections.emptySet());
        Set<String> result=new HashSet<>();
        if(saved!=null)for(String pkg:saved)if(ExternalScanPolicy.authorizable(pkg))result.add(pkg);
        return result;
    }
    static void save(Context c,Set<String> packages,boolean on){
        Set<String> clean=new HashSet<>();
        for(String pkg:packages)if(ExternalScanPolicy.authorizable(pkg))clean.add(pkg);
        prefs(c).edit().putStringSet(APPS,clean).putBoolean(ENABLED,on&&!clean.isEmpty()).apply();
    }
    static ExternalScanPolicy.Route route(Context c,CharSequence pkg){
        String name=pkg==null?null:pkg.toString();
        boolean active=enabled(c);
        return ExternalScanPolicy.route(name,active,active?allowed(c):Collections.emptySet());
    }
}
