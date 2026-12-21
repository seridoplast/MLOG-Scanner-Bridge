package br.com.seridoplast.mlogbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** The local agent stays the default. No pairing data is modified by this switch. */
final class AccessibilityDirectMode {
    static final String PREF="accessibility_direct_v410";
    static final String EDITOR_ACTION="accessibility_direct_editor_action_v410";
    private AccessibilityDirectMode(){}
    static boolean enabled(Context c){
        SharedPreferences p=c.getSharedPreferences(ScanCoordinator.PREFS,Context.MODE_PRIVATE);
        return AccessibilityDirectPolicy.active(Build.VERSION.SDK_INT,p.getBoolean(PREF,false),
            ZebraPassiveMode.enabled(c),p.getBoolean(AdbScanMode.PREF,false));
    }
}
