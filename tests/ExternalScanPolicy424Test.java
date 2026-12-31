package br.com.seridoplast.mlogbridge;

import java.util.Set;
import static br.com.seridoplast.mlogbridge.ExternalScanPolicy.Route.*;

public final class ExternalScanPolicy424Test {
    private static void check(boolean value,String msg){if(!value)throw new AssertionError(msg);}
    public static void main(String[] args){
        Set<String> allowed=Set.of("com.android.chrome","org.mozilla.firefox","br.com.seridoplast.patrimonio",
            ExternalScanPolicy.BRIDGE,"com.android.settings","com.android.systemui","com.google.android.permissioncontroller");
        check(ExternalScanPolicy.route(ExternalScanPolicy.MLOG,false,allowed)==MLOG,"MLOG remains default");
        check(ExternalScanPolicy.route(ExternalScanPolicy.MLOG,true,allowed)==MLOG,"MLOG never becomes external");
        check(ExternalScanPolicy.route("com.android.chrome",false,allowed)==BLOCK,"Opt-in required");
        check(ExternalScanPolicy.route("com.android.chrome",true,allowed)==EXTERNAL,"Chrome");
        check(ExternalScanPolicy.route("org.mozilla.firefox",true,allowed)==EXTERNAL,"Firefox");
        check(ExternalScanPolicy.route("br.com.seridoplast.patrimonio",true,allowed)==EXTERNAL,"Other authorized app");
        check(ExternalScanPolicy.route("com.microsoft.emmx",true,allowed)==BLOCK,"Unselected app");
        check(ExternalScanPolicy.route("com.android.chrome",true,Set.of())==BLOCK,"Revoked");
        for(String pkg:new String[]{null,"",ExternalScanPolicy.BRIDGE,"android","com.android.settings","com.android.systemui","com.google.android.permissioncontroller","com.android.inputmethod.latin"}){
            check(ExternalScanPolicy.route(pkg,true,allowed)==BLOCK,"Protected or invalid: "+pkg);
        }
        check(ExternalScanPolicy.safeField(true,true,true,true,false,1),"Normal text");
        check(ExternalScanPolicy.safeField(true,true,true,true,false,0),"Web field without declared input type");
        check(!ExternalScanPolicy.safeField(false,true,true,true,false,1),"Not editable");
        check(!ExternalScanPolicy.safeField(true,false,true,true,false,1),"No focus");
        check(!ExternalScanPolicy.safeField(true,true,false,true,false,1),"Disabled");
        check(!ExternalScanPolicy.safeField(true,true,true,false,false,1),"Invisible");
        check(!ExternalScanPolicy.safeField(true,true,true,true,true,1),"Password flag");
        for(int type:new int[]{0x81,0x91,0xe1,0x12,0x20081}){
            check(!ExternalScanPolicy.safeField(true,true,true,true,false,type),"Password input type: "+type);
        }
        check(AdbScanMode.supported("SP-12345678"),"Equipment label");
        check(AdbScanMode.supported("TI-001234"),"Legacy equipment label");
        check(!AdbScanMode.supported("SP-'1234567"),"Unsafe shell character rejected");
        System.out.println("ExternalScanPolicy424Test OK");
    }
}
