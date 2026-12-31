package br.com.seridoplast.mlogbridge;

import java.util.Set;

/** Pure routing rules. MLOG always keeps its dedicated productivity path. */
final class ExternalScanPolicy {
    static final String MLOG="com.targetsistemas.target_mlog2";
    static final String BRIDGE="br.com.seridoplast.mlogbridge";
    enum Route { MLOG, EXTERNAL, BLOCK }
    private ExternalScanPolicy(){}

    static boolean authorizable(String pkg){
        if(pkg==null || !pkg.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+"))return false;
        if(MLOG.equals(pkg)||BRIDGE.equals(pkg))return false;
        String lower=pkg.toLowerCase(java.util.Locale.ROOT);
        return !lower.equals("com.android.settings") &&
            !lower.startsWith("com.android.systemui") &&
            !lower.startsWith("com.android.packageinstaller") &&
            !lower.startsWith("com.android.permissioncontroller") &&
            !lower.startsWith("com.google.android.packageinstaller") &&
            !lower.startsWith("com.google.android.permissioncontroller") &&
            !lower.startsWith("com.android.inputmethod") &&
            !lower.startsWith("com.google.android.inputmethod");
    }

    static Route route(String pkg,boolean externalEnabled,Set<String> allowed){
        if(MLOG.equals(pkg))return Route.MLOG;
        if(externalEnabled && authorizable(pkg) && allowed!=null && allowed.contains(pkg))return Route.EXTERNAL;
        return Route.BLOCK;
    }

    /** Extra defense for web/Android fields whose password flag is inconsistent. */
    static boolean passwordInputType(int type){
        int base=type&0x0f, variation=type&0x0ff0;
        return (base==1 && (variation==0x80 || variation==0x90 || variation==0xe0))
            || (base==2 && variation==0x10);
    }

    static boolean safeField(boolean editable,boolean focused,boolean enabled,boolean visible,
                             boolean password,int inputType){
        return editable && focused && enabled && visible && !password && !passwordInputType(inputType);
    }
}
