package br.com.seridoplast.mlogbridge;

import android.app.Activity;
import android.app.AlertDialog;
import androidx.core.content.FileProvider;
import java.io.File;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;

import android.widget.EditText;
import android.text.InputType;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;


/**
 * v1.8. Interface monocromatica, teclado nativo e recuperacao de Enter.
 * O teste exibe leituras somente na tela; o codigo nao vai para preferências.
 */
public final class MainActivity extends Activity {
    private static final class ScanRecord {
        final String code;
        final String format;
        final String time;
        ScanRecord(String code,String format,String time){
            this.code=code;
            this.format=format;
            this.time=time;
        }
    }
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private String themeChoice;
    private int page = 0;
    private int bg, card, line, ink, muted, inverse, inkSurface;
    private int primary, primarySoft, surfaceAlt, success, amber, heroBase;
    private LinearLayout root, content, footer;
    private TextView preview, lastStatus, barcodeFormatStatus, barcodeArtifactStatus, barcodeFieldsStatus, serviceState, adbSettingsStatus, scannerConnectionStatus;
    private TextView scannerConnectionTitle, scanHint, historyCount;
    private ImageView scannerConnectionDot;
    private LinearLayout recentReadsList;
    private String lastRenderedRead="";
    private final ArrayDeque<ScanRecord> recentReads = new ArrayDeque<>();
    private static final int MAX_RECENT_READS = 4;
    private LinearLayout setupWarningCard;
    private TextView setupWarningLabel;
    private TextView setupAccessibilityStep, setupFloatingStep;
    private boolean receiving;
    private int scanCount;
    private String lastSample;
    private long lastReceivedAt;
    private String lastSymbology;
    private String lastMetadataFields;
    private long lastThemeTapAt;
    private TextView centralUpdateStatus, adbStatus, recoveryStatus;
    private boolean centralChecking;
    private ReadyUpdate centralPendingInstall;

    private final BroadcastReceiver scannerTest = new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent){
            if(!isActiveAppScreen() || page!=0)return;
            String code=ScannerProtocol.barcodeRaw(intent);
            if(code==null){
                lastSample=null;
                if(preview!=null)preview.setText("Sinal recebido sem codigo");
                if(barcodeFormatStatus!=null)barcodeFormatStatus.setText("Formato lido: nao informado");
                if(barcodeArtifactStatus!=null)barcodeArtifactStatus.setText("Não foi possível inspecionar o código recebido.");
                return;
            }
            if(code.equals(lastSample) && android.os.SystemClock.elapsedRealtime()-lastReceivedAt<140){
                // Alguns CMX enviam dois broadcasts para a mesma leitura.
                // Aproveitar metadados do segundo mesmo que o valor seja eco.
                String maybeType=ScannerProtocol.type(intent);
                if(!BarcodeFormatLabel.UNKNOWN.equals(maybeType)){
                    lastSymbology=maybeType;
                    if(barcodeFormatStatus!=null)barcodeFormatStatus.setText("Formato lido: "+maybeType);
                    if(!recentReads.isEmpty()){
                        ScanRecord first=recentReads.removeFirst();
                        recentReads.addFirst(new ScanRecord(first.code,maybeType,first.time));
                        lastRenderedRead="";
                    }
                    refreshHomeScannerUi();
                }
                return;
            }
            lastReceivedAt=android.os.SystemClock.elapsedRealtime();
            scanCount++;
            lastSample=code;
            lastSymbology=ScannerProtocol.type(intent);
            lastMetadataFields=ScannerProtocol.receivedFields(intent);
            String visibleCode=BarcodeCleaner.clean(code);
            if(preview!=null)preview.setText(visibleCode==null || visibleCode.isEmpty()?
                    "Somente caracteres invisíveis":visibleCode);
            if(barcodeArtifactStatus!=null){
                String report=BarcodeArtifactReport.describe(code);
                barcodeArtifactStatus.setText(report);
                barcodeArtifactStatus.setTextColor(report.startsWith("Atenção:")?0xffd97706:muted);
            }
            if(lastStatus!=null)lastStatus.setText("Leitura "+scanCount);
            if(barcodeFormatStatus!=null)barcodeFormatStatus.setText("Formato lido: "+lastSymbology);
            if(barcodeFieldsStatus!=null){
                barcodeFieldsStatus.setText(BarcodeFormatLabel.UNKNOWN.equals(lastSymbology)?
                    "CMX não informou o tipo. Campos recebidos: "+lastMetadataFields:
                    "Simbologia declarada pelo scanner. Valor acima é o conteúdo decodificado.");
            }
            recordRecentScan(visibleCode==null || visibleCode.isEmpty()?"Somente caracteres invisíveis":visibleCode,lastSymbology);
            refreshHomeScannerUi();
        }
    };
    private TextView diagProgress,diagAutoStatus,diagZipStatus;
    private static final int CAPTURE_DIAGNOSTIC=40510, SAVE_DIAGNOSTIC=40511;
    private static final java.util.concurrent.ExecutorService UI_IO=java.util.concurrent.Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"bridge-ui-file");t.setDaemon(true);return t;});
    private boolean isActiveAppScreen(){return !isFinishing() && !isDestroyed();}
    private final Runnable ticker=new Runnable(){
        @Override public void run(){
            if(serviceState!=null){
                boolean adb=prefs.getBoolean(AdbScanMode.PREF,false);
                boolean active=MlogFocusAccessibilityService.current()!=null;
                boolean zebra=ZebraPassiveMode.enabled(MainActivity.this);
                boolean ready=adbAuthorized();
                boolean experimental=AccessibilityDirectMode.enabled(MainActivity.this);
                boolean statusOk=(zebra || experimental || (adb && ready)) && active;
                serviceState.setText(zebra?(active?"Zebra · monitoramento nativo":"Ative a acessibilidade"):experimental?(active?"Acessibilidade experimental ativa":"Ative a acessibilidade"):!adb?"Ative a leitura privilegiada em Ajustes":
                    statusOk?readingState():
                    !ready?"Conecte o ADB local":"Ative a acessibilidade");
                int tone=statusOk?0xff86efc2:0xffffd482;
                serviceState.setTextColor(tone);
                leadingIcon(serviceState,statusOk?R.drawable.ui_check_circle:R.drawable.ui_alert_circle,
                    tone,16);
            }
            if(prefs.getBoolean(AdbScanMode.PREF,false))
                LocalAdbBridge.tick(MainActivity.this);
            if(adbStatus!=null)adbStatus.setText(LocalAdbBridge.status());
            if(recoveryStatus!=null)recoveryStatus.setText(AdbWifiRecovery.status(MainActivity.this));
            updateAdbUiStatus();
            FleetTelemetry.tick(MainActivity.this);
            ProductivityLog.tick(MainActivity.this);
            refreshSetupWarning();
            refreshScannerStatus();
            if(diagProgress!=null)diagProgress.setText(DiagnosticRecordingService.progress(MainActivity.this));
            if(diagAutoStatus!=null)diagAutoStatus.setText(DiagnosticMonitor.status(MainActivity.this));
            if(diagZipStatus!=null)diagZipStatus.setText(DiagnosticArchive.status(MainActivity.this));
            if(page==2 && lastStatus!=null){
                lastStatus.setText(prefs.getString("last_status","Nenhum diagnostico ainda."));
            }
            if(page==4)refreshRanking();
            handler.postDelayed(this,1000);
        }
    };

    @Override public void onCreate(Bundle saved){
        prefs=getSharedPreferences(ScanCoordinator.PREFS,MODE_PRIVATE);
        BridgePreferences.enableOnUpgrade(prefs);
        BridgePreferences.adbOnly(prefs);
        prefs.edit().putBoolean(AccessibilityDirectMode.PREF,false).apply();
        themeChoice=prefs.getString("theme_choice","auto");
        // Corrige preferencia que podia ter sido alterada por Enter do scanner
        // em versoes antigas. A partir de agora, apenas toque real alterna tema.
        if(!prefs.getBoolean("migrated_theme_v8",false)){
            prefs.edit().putString("theme_choice","auto")
                .putBoolean("migrated_theme_v8",true).apply();
            themeChoice="auto";
        }
        if(!prefs.getBoolean("migrated_scan_v9",false)){
            // Remover ocultacao antiga e manter comportamento do scanner original.
            prefs.edit().putBoolean("hide_keyboard_on_scan",false)
                .putBoolean("layout_fallback",true)
                .putBoolean("migrated_scan_v9",true).apply();
        }
        if(!prefs.getBoolean("migrated_enter_v10",false)){
            // Registro da migracao anterior; a confirmacao agora e automatica,
            // sem preferencia visivel.
            prefs.edit().putBoolean("migrated_enter_v10",true).apply();
        }
        if(!prefs.getBoolean("migrated_bipe_only_v13",false)){
            // O teclado nativo deve ser acionado apenas com um bipe real.
            prefs.edit().putBoolean("prearm_field",false)
                .putBoolean("migrated_bipe_only_v13",true).apply();
        }
        // Pre-foco autorizado na v2.3. Se o usuario desligar depois,
        // esta migracao nao volta a alterar a escolha.
        if(!prefs.getBoolean("prefocus_v23_migrated",false)){
            prefs.edit().putBoolean("trigger_prefocus",true)
                .putBoolean("prefocus_v23_migrated",true).apply();
        }
        boolean dark=darkNow();
        setTheme(dark?R.style.BridgeThemeDark:R.style.BridgeThemeLight);
        super.onCreate(saved);
        if(saved!=null)page=saved.getInt("page",0);
        palette(dark);
        displayPage();
        DiagnosticMonitor.start(this);
        MlogFocusAccessibilityService svc=MlogFocusAccessibilityService.current();
        if(svc!=null)svc.refreshEventThrottle();
    }
    @Override protected void onSaveInstanceState(Bundle out){super.onSaveInstanceState(out);out.putInt("page",page);}
    private void palette(boolean dark){
        bg=dark?0xff0c1422:0xfff3f6fc;
        card=dark?0xff172337:0xffffffff;
        line=dark?0xff29394f:0xffe4ebf5;
        ink=dark?0xfff4f7fd:0xff17233a;
        muted=dark?0xffa1b0c6:0xff75839a;
        inverse=0xffffffff;
        inkSurface=ink;
        primary=dark?0xff6b9aff:0xff2864e8;
        primarySoft=dark?0xff243c67:0xffe9f0ff;
        surfaceAlt=dark?0xff1e2c42:0xfff5f8fd;
        success=dark?0xff4bd79c:0xff149463;
        amber=dark?0xffffc56a:0xffbc761a;
        heroBase=dark?0xff132a58:0xff18346c;
        getWindow().setStatusBarColor(bg);
        getWindow().setNavigationBarColor(bg);
        getWindow().getDecorView().setSystemUiVisibility(dark?0:View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR|View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
    }
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    private GradientDrawable shape(int color,int stroke,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(color);d.setCornerRadius(dp(radius));
        if(stroke!=0)d.setStroke(dp(1),stroke);
        return d;
    }
    private GradientDrawable gradient(int top,int bottom,int radius){
        GradientDrawable d=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{top,bottom});
        d.setCornerRadius(dp(radius));return d;
    }
    private LinearLayout column(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);return l;}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.HORIZONTAL);l.setGravity(Gravity.CENTER_VERTICAL);return l;}
    private TextView label(String value,int sp,int color,boolean bold){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);
        if(bold)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setIncludeFontPadding(false);t.setLineSpacing(dp(2),1f);return t;
    }
    private ImageView icon(int res,int tint,int size){
        ImageView view=new ImageView(this);view.setImageResource(res);
        view.setColorFilter(tint,android.graphics.PorterDuff.Mode.SRC_IN);
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(size),dp(size)));
        return view;
    }
    private void leadingIcon(TextView view,int res,int tint,int size){
        android.graphics.drawable.Drawable drawable=getDrawable(res);
        if(drawable==null)return;
        drawable=drawable.mutate();
        drawable.setTint(tint);
        drawable.setBounds(0,0,dp(size),dp(size));
        view.setCompoundDrawablesRelative(drawable,null,null,null);
        view.setCompoundDrawablePadding(dp(8));
    }
    private TextView capsule(String value,int color,int back){
        TextView v=label(value,11,color,true);
        v.setGravity(Gravity.CENTER);v.setPadding(dp(11),dp(6),dp(11),dp(6));
        v.setBackground(shape(back,0,24));return v;
    }
    private void space(LinearLayout dest,int px){View v=new View(this);dest.addView(v,new LinearLayout.LayoutParams(1,dp(px)));}
    private LinearLayout card(){
        LinearLayout c=column();c.setPadding(dp(16),dp(18),dp(16),dp(18));
        c.setBackground(shape(card,line,18));c.setElevation(0);
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);
        cp.bottomMargin=dp(14);content.addView(c,cp);return c;
    }
    private void subtitle(LinearLayout c,String value){
        TextView t=label(value,12,muted,false);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(6);c.addView(t,lp);
    }
    /** One consistent monochrome vector icon set for all command buttons. */
    private int actionIcon(String label){
        String n=label.toLowerCase(Locale.ROOT);
        if(n.contains("parear")||n.contains("porta"))return R.drawable.ui_terminal;
        if(n.contains("wi-fi")||n.contains("redes"))return R.drawable.ui_wifi;
        if(n.contains("desligar")||n.contains("desativar")||n.contains("desconectar")||n.contains("fechar"))return R.drawable.ui_square;
        if(n.contains("buscar")||n.contains("procurar")||n.contains("verificar")||
           n.contains("reconectar")||n.contains("reconfigurar"))return R.drawable.ui_refresh;
        if(n.contains("instalar")||n.contains("ativar")||n.contains("confirmar"))return R.drawable.ui_check_circle;
        if(n.contains("acessibilidade")||n.contains("permiss")||n.contains("senha"))return R.drawable.ui_lock;
        if(n.contains("ferrament")||n.contains("ajuste"))return R.drawable.ui_sliders;
        if(n.contains("copiar")||n.contains("diagn"))return R.drawable.ui_history;
        if(n.contains("desligar")||n.contains("desativar")||n.contains("fechar"))return R.drawable.ui_square;
        if(n.contains("informações")||n.contains("informaç"))return R.drawable.ui_info;
        if(n.contains("mlog")||n.contains("leitor"))return R.drawable.ui_scan;
        return R.drawable.ui_info;
    }
    private TextView action(String name,boolean filled,Runnable callback){
        TextView b=label(name,14,filled?0xffffffff:primary,true);
        b.setGravity(Gravity.CENTER_VERTICAL);b.setMinHeight(dp(48));b.setPadding(dp(14),dp(12),dp(14),dp(12));
        b.setBackground(filled?shape(primary,0,12):shape(primarySoft,0,12));
        b.setGravity(Gravity.CENTER);
        b.setFocusable(false);b.setFocusableInTouchMode(false);
        b.setOnClickListener(w->callback.run());b.setClickable(true);
        return b;
    }
    private void button(LinearLayout dest,String text,boolean filled,Runnable callback){
        TextView b=action(text,filled,callback);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);params.topMargin=dp(10);
        dest.addView(b,params);
    }
    private void displayPage(){
        root=column();root.setBackgroundColor(bg);setContentView(root);
        if(Build.VERSION.SDK_INT>=35)root.setOnApplyWindowInsetsListener((v,insets)->{android.graphics.Insets i=insets.getInsets(android.view.WindowInsets.Type.systemBars()|android.view.WindowInsets.Type.displayCutout()); v.setPadding(i.left,i.top,i.right,i.bottom);return insets;});
        root.requestApplyInsets();
        LinearLayout head=row();head.setPadding(dp(18),dp(13),dp(18),dp(13));
        LinearLayout left=row();
        ImageView logo=new ImageView(this);
        logo.setImageResource(darkNow()?R.drawable.brand_home_dark:R.drawable.brand_home_light);
        logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        left.addView(logo,new LinearLayout.LayoutParams(dp(38),dp(38)));
        LinearLayout branding=column();
        ImageView name=new ImageView(this);
        name.setImageResource(darkNow()?R.drawable.brand_name_dark:R.drawable.brand_name_light);
        name.setScaleType(ImageView.ScaleType.FIT_START);
        name.setContentDescription("Seridóplast MLOG Bridge");
        branding.addView(name,new LinearLayout.LayoutParams(-1,dp(36)));
        LinearLayout.LayoutParams blp=new LinearLayout.LayoutParams(0,-2,1);blp.leftMargin=dp(8);
        left.addView(branding,blp);
        head.addView(left,new LinearLayout.LayoutParams(0,-2,1));
        TextView version=capsule("v"+installedVersionName(),primary,primarySoft);
        LinearLayout.LayoutParams vlp=new LinearLayout.LayoutParams(-2,-2);vlp.rightMargin=dp(8);
        head.addView(version,vlp);
        ImageView moon=icon(darkNow()?R.drawable.ui_sun:R.drawable.ui_moon,ink,22);
        moon.setPadding(dp(11),dp(11),dp(11),dp(11));
        moon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        moon.setBackground(shape(card,line,13));
        moon.setContentDescription("Alternar tema com toque na tela");
        moon.setOnTouchListener((v,event)->{
            if(event.getActionMasked()==MotionEvent.ACTION_UP){
                long now=android.os.SystemClock.elapsedRealtime();
                if(now-lastThemeTapAt>650){lastThemeTapAt=now;nextTheme();}
                return true;
            }
            return true;
        });
        head.addView(moon,new LinearLayout.LayoutParams(dp(44),dp(44)));
        root.addView(head);
        ScrollView sc=new ScrollView(this);sc.setFillViewport(true);sc.setClipToPadding(false);
        sc.setVerticalScrollBarEnabled(false);
        content=column();content.setPadding(dp(17),dp(8),dp(17),dp(11));sc.addView(content);
        root.addView(sc,new LinearLayout.LayoutParams(-1,0,1));
        footer=row();footer.setPadding(dp(12),dp(9),dp(12),dp(12));
        footer.setBackground(shape(card,0,22));footer.setElevation(dp(10));
        String[] names={"Início","Ajustes","Diagnóstico","Atualizar","Estatísticas"};
        int[] icons={R.drawable.ui_scan,R.drawable.ui_sliders,R.drawable.ui_pulse,R.drawable.ui_info,R.drawable.ui_check_circle};
        for(int i=0;i<names.length;i++){
            final int target=i;
            LinearLayout tab=column();tab.setGravity(Gravity.CENTER);
            tab.setPadding(dp(3),dp(10),dp(3),dp(9));
            boolean selected=page==i;
            tab.setBackground(shape(selected?primarySoft:card,0,15));
            ImageView tabIcon=icon(icons[i],selected?primary:muted,21);
            tab.addView(tabIcon);
            TextView text=label(names[i],10,selected?primary:muted,selected);
            text.setGravity(Gravity.CENTER);text.setSingleLine(true);
            LinearLayout.LayoutParams tip=new LinearLayout.LayoutParams(-1,-2);tip.topMargin=dp(4);
            tab.addView(text,tip);
            tab.setClickable(true);tab.setFocusable(false);
            tab.setContentDescription("Abrir "+names[i]);
            tab.setOnClickListener(v->show(target));
            LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(0,-2,1);
            if(i>0)tlp.leftMargin=dp(4);
            footer.addView(tab,tlp);
        }
        root.addView(footer);
        rankBody=null;rankStatus=null;
        diagProgress=null;diagAutoStatus=null;diagZipStatus=null;centralUpdateStatus=null;adbStatus=null;recoveryStatus=null;preview=null;lastStatus=null;barcodeFormatStatus=null;barcodeArtifactStatus=null;
        barcodeFieldsStatus=null;serviceState=null;adbSettingsStatus=null;scannerConnectionStatus=null;
        scannerConnectionTitle=null;scannerConnectionDot=null;scanHint=null;historyCount=null;
        recentReadsList=null;lastRenderedRead="";setupWarningCard=null;setupWarningLabel=null;
        setupAccessibilityStep=null;setupFloatingStep=null;
        if(page==0)home();else if(page==1)settings();else if(page==2)diagnostic();else if(page==4)statistics();else about();
    }
    private void show(int p){page=p;displayPage();}
    private void title(String s,String explanation){
        
        TextView t=label(s,27,ink,true);
        LinearLayout.LayoutParams tlp=new LinearLayout.LayoutParams(-1,-2);tlp.topMargin=dp(6);
        content.addView(t,tlp);
        if(explanation!=null && !explanation.isEmpty()){
            TextView e=label(explanation,12,muted,false);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.topMargin=dp(5);lp.bottomMargin=dp(15);content.addView(e,lp);
        }else space(content,16);
    }
    // Android sempre exige que o operador autorize acessibilidade, IME e overlay.
    // Nunca tentar ativar permissões protegidas silenciosamente.
    private boolean accessibilityReady(){
        return MlogFocusAccessibilityService.current()!=null;
    }
    private void openAccessibilitySettings(){
        startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
    }
    /** Cada autorização mostra um check verde ASSIM QUE o Android confirmar. */
    private TextView setupStep(String title,Runnable open){
        TextView t=label(title,13,ink,true);
        t.setPadding(dp(12),dp(11),dp(12),dp(11));
        t.setBackground(shape(surfaceAlt,line,12));
        t.setOnClickListener(v->open.run());
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
        lp.topMargin=dp(7);setupWarningCard.addView(t,lp);return t;
    }
    private void updateSetupStep(TextView t,boolean ready,String name){
        if(t==null)return;
        t.setText(name+(ready?"  ·  Ativado":"  ·  Configurar"));
        leadingIcon(t,ready?R.drawable.ui_check_circle:R.drawable.ui_circle,
            ready?success:muted,17);
        t.setTextColor(ready?success:ink);
        t.setBackground(shape(ready?primarySoft:surfaceAlt,ready?0:line,12));
        t.setContentDescription(name+(ready?", concluído":", pendente"));
    }
    private void showSetupWarning(){
        setupWarningCard=card();
        setupWarningCard.setBackground(shape(card,0,20));
        LinearLayout heading=row();
        heading.addView(icon(R.drawable.ui_alert,amber,22));
        TextView headline=label("Configuração pendente",15,ink,true);
        LinearLayout.LayoutParams h=new LinearLayout.LayoutParams(-1,-2);h.leftMargin=dp(9);
        heading.addView(headline,h);setupWarningCard.addView(heading);
        setupWarningLabel=label("Conclua os passos para usar o leitor.",12,muted,false);
        space(setupWarningCard,5);setupWarningCard.addView(setupWarningLabel);
        setupAccessibilityStep=setupStep("Acessibilidade",this::openAccessibilitySettings);
        setupFloatingStep=setupStep("ADB local",()->show(1));
        refreshSetupWarning();
    }
    private void refreshSetupWarning(){
        if(setupWarningCard==null || setupWarningLabel==null)return;
        boolean access=accessibilityReady();boolean experimental=AccessibilityDirectMode.enabled(this);
        boolean zebra=ZebraPassiveMode.enabled(this);
        boolean floating=zebra || experimental || LocalAdbBridge.ready();
        updateSetupStep(setupAccessibilityStep,access,"Acessibilidade");
        updateSetupStep(setupFloatingStep,floating,experimental?"Sem ADB (experimental)":"ADB local");
        setupFloatingStep.setVisibility(zebra?View.GONE:View.VISIBLE);
        setupWarningCard.setVisibility(access && floating?View.GONE:View.VISIBLE);
    }

    private void home(){
        title("Central de leitura",null);
        showSetupWarning();
        LinearLayout topCard=card();
        LinearLayout top=row();
        scannerConnectionDot=icon(R.drawable.ui_check_circle,success,22);
        top.addView(scannerConnectionDot);
        LinearLayout topText=column();
        scannerConnectionTitle=label("Leitor detectado",16,ink,true);
        topText.addView(scannerConnectionTitle);
        scannerConnectionStatus=label("Verificando...",12,muted,false);
        LinearLayout.LayoutParams ssp=new LinearLayout.LayoutParams(-1,-2);ssp.topMargin=dp(3);
        topText.addView(scannerConnectionStatus,ssp);
        LinearLayout.LayoutParams ltp=new LinearLayout.LayoutParams(0,-2,1);ltp.leftMargin=dp(10);
        top.addView(topText,ltp);
        TextView model=capsule(Build.MODEL==null?"CMX":Build.MODEL,primary,primarySoft);
        model.setMaxWidth(dp(95));model.setSingleLine(true);
        model.setEllipsize(android.text.TextUtils.TruncateAt.END);
        top.addView(model);
        topCard.addView(top);

        LinearLayout testCard=column();
        testCard.setPadding(dp(16),dp(17),dp(16),dp(16));
        testCard.setBackground(gradient(0xff17376b,0xff101e40,26));testCard.setElevation(dp(5));
        LinearLayout.LayoutParams tc=new LinearLayout.LayoutParams(-1,-2);tc.bottomMargin=dp(15);
        content.addView(testCard,tc);
        TextView heroTitle=label("Testar leitura",21,0xffffffff,true);
        heroTitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams htp=new LinearLayout.LayoutParams(-1,-2);htp.topMargin=dp(0);
        testCard.addView(heroTitle,htp);
        scanHint=label("Aponte e bipe um código",13,0xffbdd0ef,false);
        scanHint.setGravity(Gravity.CENTER);space(testCard,4);testCard.addView(scanHint);
        LinearLayout codePlate=column();
        codePlate.setPadding(dp(13),dp(14),dp(13),dp(14));
        codePlate.setBackground(shape(0xff233d69,0xff315282,16));
        LinearLayout.LayoutParams cp=new LinearLayout.LayoutParams(-1,-2);cp.topMargin=dp(12);
        testCard.addView(codePlate,cp);
        preview=label("Aguardando...",20,0xffffffff,true);
        preview.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
        preview.setGravity(Gravity.CENTER);preview.setTextIsSelectable(true);
        codePlate.addView(preview);
        lastStatus=label("Nenhuma leitura ainda",12,0xffbdd0ef,false);
        lastStatus.setGravity(Gravity.CENTER);space(codePlate,5);codePlate.addView(lastStatus);
        serviceState=label("Verificando leitura…",12,0xffb9d1fc,false);
        serviceState.setGravity(Gravity.CENTER);space(testCard,12);testCard.addView(serviceState);
        LinearLayout actions=row();actions.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams alp=new LinearLayout.LayoutParams(-1,-2);alp.topMargin=dp(17);
        testCard.addView(actions,alp);
        TextView open=action("Abrir MLOG",true,this::openMlog);
        open.setBackground(shape(0xffffffff,0,14));open.setTextColor(0xff1a4692);
        actions.addView(open,new LinearLayout.LayoutParams(-1,-2));

        LinearLayout recentCard=card();
        LinearLayout recentHead=row();
        
        TextView recentTitle=label("Últimas leituras",17,ink,true);
        LinearLayout.LayoutParams rtp=new LinearLayout.LayoutParams(0,-2,1);rtp.leftMargin=dp(9);
        recentHead.addView(icon(R.drawable.ui_scan,primary,19));
        recentHead.addView(recentTitle,rtp);
        historyCount=capsule("0/4",primary,primarySoft);
        recentHead.addView(historyCount);
        recentCard.addView(recentHead);
        recentReadsList=column();
        LinearLayout.LayoutParams rlp=new LinearLayout.LayoutParams(-1,-2);rlp.topMargin=dp(15);
        recentCard.addView(recentReadsList,rlp);
        refreshHomeScannerUi();refreshScannerStatus();
    }
    private void recordRecentScan(String code,String format){
        String stamp=new SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(new Date());
        recentReads.addFirst(new ScanRecord(code,format==null?BarcodeFormatLabel.UNKNOWN:format,stamp));
        while(recentReads.size()>MAX_RECENT_READS)recentReads.removeLast();
    }

    private void refreshScannerStatus(){
        if(scannerConnectionStatus==null && scannerConnectionTitle==null)return;
        boolean zebra=ZebraPassiveMode.enabled(this);
        boolean available=zebra || NativeScannerController.isInstalled(this);
        boolean ready=accessibilityReady() && (zebra || (available && prefs.getBoolean(AdbScanMode.PREF,false)
            && (AccessibilityDirectMode.enabled(this) || adbAuthorized())));
        if(scannerConnectionTitle!=null)scannerConnectionTitle.setText(zebra?"Modo Zebra":available?"Leitor disponível":"Leitor não detectado");
        if(scannerConnectionDot!=null){
            scannerConnectionDot.setImageResource(ready?R.drawable.ui_check_circle:R.drawable.ui_alert_circle);
            scannerConnectionDot.setColorFilter(ready?success:amber,android.graphics.PorterDuff.Mode.SRC_IN);
        }
        if(scannerConnectionStatus!=null){
            scannerConnectionStatus.setText(zebra?(ready?"Teste uma leitura no MLOG":"Ative a acessibilidade"):ready?(AccessibilityDirectMode.enabled(this)?"Bipe experimental: teste no MLOG":readingState()):
                !available?"Serviço CMX não localizado":AccessibilityDirectMode.enabled(this)?"Confira a acessibilidade":"Confira Adb e acessibilidade");
            scannerConnectionStatus.setTextColor(ready?success:amber);
        }
    }
    private void refreshHomeScannerUi(){
        if(page!=0)return;
        if(preview!=null){
            String visible=lastSample==null?"Aguardando...":BarcodeCleaner.clean(lastSample);
            String result=visible==null || visible.isEmpty()?"Somente caracteres invisíveis":visible;
            if(!result.contentEquals(preview.getText()))preview.setText(result);
        }
        if(lastStatus!=null){
            String result=scanCount==0?"Nenhuma leitura ainda":
                (lastSymbology==null || BarcodeFormatLabel.UNKNOWN.equals(lastSymbology)?"Leitura recebida":lastSymbology)+
                "  ·  "+scanCount+(scanCount==1?" leitura":" leituras");
            if(!result.contentEquals(lastStatus.getText()))lastStatus.setText(result);
        }
        if(scanHint!=null)scanHint.setText(scanCount==0?"Aponte e bipe um código":"Leitura recebida com sucesso");
        if(historyCount!=null)historyCount.setText(recentReads.size()+"/4");
        if(recentReadsList==null)return;
        // Recria apenas quando muda a leitura, nao a cada tick do relogio.
        String signature=scanCount+":"+recentReads.size();
        if(signature.equals(lastRenderedRead))return;
        lastRenderedRead=signature;
        recentReadsList.removeAllViews();
        if(recentReads.isEmpty()){
            TextView empty=label("Os últimos quatro bipes aparecerão aqui.",13,muted,false);
            empty.setPadding(dp(3),dp(12),dp(3),dp(12));recentReadsList.addView(empty);
            return;
        }
        int i=0;
        for(ScanRecord item:recentReads){
            if(i>0){
                View divider=new View(this);divider.setBackgroundColor(line);
                LinearLayout.LayoutParams dlp=new LinearLayout.LayoutParams(-1,dp(1));
                dlp.topMargin=dp(10);dlp.bottomMargin=dp(10);
                recentReadsList.addView(divider,dlp);
            }
            LinearLayout itemRow=row();
            TextView index=label(String.format(Locale.getDefault(),"%02d",i+1),11,primary,true);
            index.setGravity(Gravity.CENTER);
            index.setBackground(shape(primarySoft,0,11));
            itemRow.addView(index,new LinearLayout.LayoutParams(dp(35),dp(35)));
            LinearLayout details=column();
            TextView code=label(item.code,15,ink,true);
            code.setTypeface(Typeface.MONOSPACE,Typeface.BOLD);
            code.setSingleLine(true);code.setEllipsize(android.text.TextUtils.TruncateAt.END);
            details.addView(code);
            TextView fmt=label(item.format==null?BarcodeFormatLabel.UNKNOWN:item.format,11,success,false);
            LinearLayout.LayoutParams fpl=new LinearLayout.LayoutParams(-1,-2);fpl.topMargin=dp(3);
            details.addView(fmt,fpl);
            LinearLayout.LayoutParams dp1=new LinearLayout.LayoutParams(0,-2,1);dp1.leftMargin=dp(10);
            itemRow.addView(details,dp1);
            itemRow.addView(label(item.time,11,muted,false));
            itemRow.setContentDescription("Leitura "+item.code+", "+item.format+", "+item.time);
            itemRow.setOnLongClickListener(v->{
                android.content.ClipboardManager cm=(android.content.ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
                if(cm!=null){cm.setPrimaryClip(android.content.ClipData.newPlainText("Código de barras",item.code));toast("Código copiado.");}
                return true;
            });
            recentReadsList.addView(itemRow);
            i++;
        }
    }

    private String readingState(){
        return OfflineShell.ready()?"Agente local ativo":LocalAdbBridge.validating()?"Verificando resposta do ADB":"ADB ativo · recuperando agente";
    }
    private boolean adbAuthorized(){
        return LocalAdbBridge.ready();
    }
    private void updateAdbUiStatus(){
        if(adbSettingsStatus==null)return;
        if(ZebraPassiveMode.enabled(this)){adbSettingsStatus.setText("Zebra · monitoramento nativo, sem ADB");adbSettingsStatus.setTextColor(success);return;}
        if(AccessibilityDirectMode.enabled(this)){
            boolean accessible=accessibilityReady();
            adbSettingsStatus.setText(accessible?"Modo experimental ativo · teste no MLOG":"Ative a acessibilidade");
            adbSettingsStatus.setTextColor(accessible?success:amber);return;
        }
        boolean ready=adbAuthorized();
        boolean accessible=accessibilityReady();
        boolean statusOk=ready && accessible;
        adbSettingsStatus.setText(statusOk?readingState():
            !ready?"Conecte o ADB local":"Ative a acessibilidade");
        adbSettingsStatus.setTextColor(statusOk?success:amber);
        leadingIcon(adbSettingsStatus,statusOk?R.drawable.ui_check_circle:R.drawable.ui_alert_circle,
            statusOk?success:amber,16);
    }
    private boolean advancedExpanded;
    private LinearLayout advancedCard(LinearLayout parent){
        LinearLayout c=card();content.removeView(c);parent.addView(c);return c;
    }
    private void settings(){
        title("Ajustes",null);
        LinearLayout adb=card();
        sectionHeader(adb,R.drawable.ui_terminal,"Conexão ADB");
        subtitle(adb,ZebraPassiveMode.enabled(this)?"Zebra · leitura nativa":"Híbrido · TCP local + Wi-Fi");
        adbStatus=label(LocalAdbBridge.status(),13,ink,true);
        space(adb,7);adb.addView(adbStatus);
        button(adb,"Parear · Depuração Wi-Fi",true,()->LocalAdbPairReceiver.showPairing(this));
        button(adb,"Informar porta de conexão",false,()->{
            EditText field=new EditText(this);field.setInputType(InputType.TYPE_CLASS_TEXT);field.setHint("IP:porta ou apenas porta");field.setPadding(dp(18),dp(14),dp(18),dp(14));
            new AlertDialog.Builder(this).setTitle("Porta de conexão (não de pareamento)").setMessage("Use a porta da tela de Depuração sem fio.").setView(field)
                .setPositiveButton("Conectar",(d,w)->{try{String[] ep=field.getText().toString().trim().split(":");if(ep.length>2)throw new IllegalArgumentException();LocalAdbBridge.setConnectionPort(this,ep.length==2?ep[0]:"127.0.0.1",Integer.parseInt(ep[ep.length-1]));}catch(Exception ex){toast("Verifique o endereço local, a porta e o pareamento.");}}).setNegativeButton("Cancelar",null).show();
        });
        if(ZebraPassiveMode.enabled(this)){
            adb.removeAllViews();sectionHeader(adb,R.drawable.ui_scan,"Conexão");
            subtitle(adb,"Zebra ativo · sem ADB");adbStatus=null;
        }
        LinearLayout observations=card();
        LinearLayout obsHead=row();
        
        TextView obsTitle=label("Identificação",17,ink,true);
        LinearLayout.LayoutParams obsTitleLp=new LinearLayout.LayoutParams(-1,-2);obsTitleLp.leftMargin=0;
        obsHead.addView(obsTitle,obsTitleLp);observations.addView(obsHead);
        String userNow=OrderNotesClient.mlogOperator(this);
        String userLast=OrderNotesClient.lastMlogOperator(this);
        subtitle(observations,!userNow.isEmpty()?"Operador MLOG: "+userNow:
            !userLast.isEmpty()?"Último login MLOG: "+userLast:
                "Aguardando login no MLOG");
        button(observations,"Nome: "+OrderNotesClient.deviceName(this),false,()->{
            final EditText name=new EditText(this);
            name.setSingleLine(true);
            name.setText(OrderNotesClient.deviceName(this));
            name.setSelectAllOnFocus(true);
            name.setPadding(dp(16),dp(12),dp(16),dp(12));
            new AlertDialog.Builder(this)
                .setTitle("Nome do separador / coletor")
                
                .setView(name)
                .setPositiveButton("Salvar",(dialog,which)->{
                    if(!OrderNotesClient.setDeviceName(this,name.getText().toString())){
                        toast("Use um nome de 1 a 60 caracteres.");return;
                    }
                    OrderNotesClient.heartbeat(this);
                    displayPage();
                }).setNegativeButton("Cancelar",null).show();
        });
        LinearLayout advancedHeader=card();
        LinearLayout advanced=column();
        TextView expand=action(advancedExpanded?"Avançado  ▴":"Avançado  ▾",false,()->{});
        expand.setOnClickListener(v->{
            advancedExpanded=!advancedExpanded;
            expand.setText(advancedExpanded?"Avançado  ▴":"Avançado  ▾");
            advanced.setVisibility(advancedExpanded?View.VISIBLE:View.GONE);
        });
        advancedHeader.addView(expand);
        content.addView(advanced);
        advanced.setVisibility(advancedExpanded?View.VISIBLE:View.GONE);
        LinearLayout mode=advancedCard(advanced);
        LinearLayout lineHead=row();
        
        LinearLayout modeName=column();
        modeName.addView(label(ZebraPassiveMode.enabled(this)?"Leitor Zebra":"Leitor CMX",18,ink,true));
        modeName.addView(label(ZebraPassiveMode.enabled(this)?"DataWedge":AccessibilityDirectMode.enabled(this)?"Acessibilidade direta (experimental)":"Agente local · ADB de apoio",12,muted,false));
        LinearLayout.LayoutParams mn=new LinearLayout.LayoutParams(0,-2,1);mn.leftMargin=0;
        lineHead.addView(modeName,mn);mode.addView(lineHead);
        adbSettingsStatus=label("Verificando...",13,muted,true);
        LinearLayout.LayoutParams st=new LinearLayout.LayoutParams(-1,-2);st.topMargin=dp(10);
        mode.addView(adbSettingsStatus,st);updateAdbUiStatus();
        
        button(mode,"Acessibilidade",false,this::openAccessibilitySettings);
        space(mode,7);
        if(!ZebraPassiveMode.enabled(this) && !AccessibilityDirectMode.enabled(this))check(mode,"Recuperação por Volume","camera_auto_recovery_v348",true);
        if(!ZebraPassiveMode.enabled(this))button(mode,"Reconfigurar leitor",false,()->toast(NativeScannerController.configure(this)?
            "Leitor reconfigurado.":"Falha ao configurar o leitor."));

        if(!ZebraPassiveMode.enabled(this))button(mode,"Verificar conexão",false,()->{
            if(!LocalAdbBridge.enabled(this)){toast("Pareie o ADB primeiro.");return;}
            LocalAdbBridge.verifyNow(this);toast("Verificando o agente local…");
        });
        if(!ZebraPassiveMode.enabled(this))button(mode,"Desconectar ADB",false,()->new AlertDialog.Builder(this)
            .setTitle("Desconectar ADB?").setMessage("A leitura poderá parar até parear novamente.")
            .setPositiveButton("Desconectar",(dlg,w)->{LocalAdbBridge.disable(this);AdbWifiRecovery.clear(this);displayPage();})
            .setNegativeButton("Cancelar",null).show());
        if(!ZebraPassiveMode.enabled(this) && !AccessibilityDirectMode.enabled(this)){
            LinearLayout external=advancedCard(advanced);
            sectionHeader(external,R.drawable.ui_scan,"Bipagem em outros apps");
            boolean on=ExternalScanSettings.enabled(this);
            java.util.Set<String> allowed=ExternalScanSettings.allowed(this);
            subtitle(external,on?"Ativo · "+allowed.size()+" app(s) autorizado(s)":"Desativado · somente MLOG");
            subtitle(external,"Digite em um campo selecionado. Leituras externas não entram no ranking.");
            button(external,on?"Aplicativos permitidos":"Ativar e escolher aplicativos",!on,this::chooseExternalScanApps);
            if(on)button(external,"Desativar outros apps",false,()->{
                ExternalScanSettings.save(this,allowed,false);displayPage();
            });
        }
        LinearLayout recovery=advancedCard(advanced);
        sectionHeader(recovery,R.drawable.ui_wifi,"Recuperação automática");
        recoveryStatus=label(AdbWifiRecovery.status(this),13,muted,false);space(recovery,10);recovery.addView(recoveryStatus);
        button(recovery,"Autorizar Wi-Fi atual",true,this::authorizeRecoveryNetwork);
        button(recovery,"Remover redes e desativar",false,()->{AdbWifiRecovery.clear(this);displayPage();});
        button(recovery,"Permissões do Android",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+getPackageName()))));
        button(recovery,"Testar recuperação",false,()->{LocalAdbBridge.verifyNow(this);toast("Verificando recuperação ADB...");});

        if(ZebraPassiveMode.enabled(this)||AccessibilityDirectMode.enabled(this))recovery.setVisibility(View.GONE);
        LinearLayout central=advancedCard(advanced);
        sectionHeader(central,R.drawable.ui_wifi,"Central de operações");
        TextView noteConnection=label(OrderNotesClient.connectionStatus(this),12,muted,false);
        LinearLayout.LayoutParams noteLp=new LinearLayout.LayoutParams(-1,-2);
        noteLp.topMargin=dp(12);central.addView(noteConnection,noteLp);
        button(central,"Procurar painel agora",true,()->{
            noteConnection.setText("Procurando na rede local...");
            OrderNotesClient.reconnect(this,(ok,message)->{
                if(!isFinishing()&&!isDestroyed())noteConnection.setText(message);
            });
        });
        diagnosticAdvanced(advanced);
        LinearLayout appearance=advancedCard(advanced);appearance.addView(label("Aparência",17,ink,true));
        LinearLayout themes=row();
        for(String[] opt:new String[][]{{"auto","Sistema"},{"dark","Escuro"},{"light","Claro"}}){
            TextView choice=action(opt[1],opt[0].equals(themeChoice),()->chooseTheme(opt[0]));
            // A largura no coletor e pequena: reduzir padding e ajustar fonte,
            // mantendo os três nomes sempre em uma única linha.
            choice.setCompoundDrawablesRelative(null,null,null,null);choice.setGravity(Gravity.CENTER);choice.setSingleLine(true);
            choice.setMaxLines(1);
            choice.setPadding(dp(4),dp(12),dp(4),dp(12));
            choice.setAutoSizeTextTypeUniformWithConfiguration(11,14,1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);
            if(themes.getChildCount()>0)lp.leftMargin=dp(4);
            themes.addView(choice,lp);
        }
        space(appearance,12);appearance.addView(themes);
        LinearLayout zebra=advancedCard(advanced);sectionHeader(zebra,R.drawable.ui_scan,"Modo Zebra");
        button(zebra,ZebraPassiveMode.enabled(this)?"Voltar ao modo CMX":"Ativar modo Zebra",false,()->requirePassword(true,()->{
            boolean on=!ZebraPassiveMode.enabled(this);
            MlogFocusAccessibilityService active=MlogFocusAccessibilityService.current();
            if(active!=null&&!active.canChangeDirectMode()){toast("Aguarde a conclusão das leituras.");return;}
            if(on){prefs.edit().putBoolean(ExternalScanSettings.ENABLED,false).putBoolean("zebra_saved_adb",prefs.getBoolean(LocalAdbBridge.PREF,false)).putBoolean(ZebraPassiveMode.PREF,true).putBoolean(AccessibilityDirectMode.PREF,false).putBoolean(AdbScanMode.PREF,false).putBoolean(ZebraImeMode.PREF,false).putBoolean(NativeScannerController.PREF,false).apply();LocalAdbBridge.disable(this);}
            else {prefs.edit().putBoolean(ZebraPassiveMode.PREF,false).putBoolean(AdbScanMode.PREF,true).putBoolean(NativeScannerController.PREF,true).putBoolean(LocalAdbBridge.PREF,prefs.getBoolean("zebra_saved_adb",false)).apply();NativeScannerController.configure(this);LocalAdbBridge.retry(this);}
            MlogFocusAccessibilityService svc=MlogFocusAccessibilityService.current();if(svc!=null)svc.prepareAdb();displayPage();
        }));
        if(ZebraPassiveMode.enabled(this))subtitle(zebra,"DataWedge: saída por teclado + broadcast ZEBRA_SCAN.");

    }
    private void chooseExternalScanApps(){
        java.util.Map<String,String> apps=new java.util.LinkedHashMap<>();
        android.content.pm.PackageManager pm=getPackageManager();
        Intent launcher=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        try{
            for(android.content.pm.ResolveInfo info:pm.queryIntentActivities(launcher,0)){
                if(info.activityInfo==null)continue;
                String pkg=info.activityInfo.packageName;
                if(!ExternalScanPolicy.authorizable(pkg))continue;
                CharSequence name=info.loadLabel(pm);
                apps.put(pkg,name==null?pkg:name.toString());
            }
        }catch(RuntimeException ignored){}
        java.util.Set<String> saved=ExternalScanSettings.allowed(this);
        // Preserve saved choices even if an app was temporarily disabled/uninstalled.
        for(String pkg:saved)if(!apps.containsKey(pkg))apps.put(pkg,pkg);
        if(apps.isEmpty()){toast("Nenhum aplicativo disponível para autorizar.");return;}
        List<String> packages=new ArrayList<>(apps.keySet());
        packages.sort((a,b)->{int cmp=apps.get(a).compareToIgnoreCase(apps.get(b));return cmp!=0?cmp:a.compareTo(b);});
        String[] names=new String[packages.size()];
        boolean[] checked=new boolean[packages.size()];
        for(int i=0;i<packages.size();i++){
            String pkg=packages.get(i);
            names[i]=apps.get(pkg)+"\n"+pkg;
            checked[i]=saved.contains(pkg);
        }
        new AlertDialog.Builder(this)
            .setTitle("Aplicativos permitidos")
            .setMultiChoiceItems(names,checked,(d,i,on)->checked[i]=on)
            .setPositiveButton("Salvar",(d,w)->{
                java.util.Set<String> chosen=new java.util.HashSet<>();
                for(int i=0;i<packages.size();i++)if(checked[i])chosen.add(packages.get(i));
                ExternalScanSettings.save(this,chosen,!chosen.isEmpty());
                toast(chosen.isEmpty()?"Somente MLOG":"Bipagem externa ativada");
                displayPage();
            })
            .setNegativeButton("Cancelar",null).show();
    }
    private void sectionHeader(LinearLayout dest,int drawable,String text){
        LinearLayout h=row();h.setGravity(Gravity.CENTER_VERTICAL);
        h.addView(icon(drawable,primary,20));
        TextView title=label(text,17,ink,true);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(0,-2,1);lp.leftMargin=dp(9);h.addView(title,lp);dest.addView(h);
    }
    private void authorizeRecoveryNetwork(){
        if(!LocalAdbBridge.enabled(this)){toast("Pareie o ADB primeiro.");return;}
        if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
            requestPermissions(new String[]{android.Manifest.permission.ACCESS_FINE_LOCATION,android.Manifest.permission.ACCESS_COARSE_LOCATION},3621);return;
        }
        new AlertDialog.Builder(this).setTitle("Autorizar recuperação nesta rede")
          .setMessage("Permite recuperar o ADB nesta rede autorizada usando as permissões do Android e de localização.")
          .setPositiveButton("Autorizar",(dlg,w)->{toast(AdbWifiRecovery.enroll(this));displayPage();}).setNegativeButton("Cancelar",null).show();
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] results){
        super.onRequestPermissionsResult(requestCode,permissions,results);
        if(requestCode==3619){
            if(results.length>0 && results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED)
                handler.post(()->{if(!isFinishing()&&!isDestroyed())LocalAdbPairReceiver.showPairing(this);});
            else toast("O pareamento usa a notificação para receber o código.");
            return;
        }
        if(requestCode==3621){
            if(checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)
                handler.post(()->{if(isActiveAppScreen())authorizeRecoveryNetwork();});
            else toast("Localização precisa é necessária para reconhecer o Wi-Fi autorizado.");
        }
    }
    private static final java.util.concurrent.ExecutorService RANK_IO=java.util.concurrent.Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"bridge-ranking");t.setDaemon(true);return t;});
    private RankingClient422.Snapshot rankSnapshot;
    private LinearLayout rankBody;
    private TextView rankStatus;
    private long nextRankRefresh;
    private boolean rankBusy,rankError,visibleActivity,rankExpanded;
    private String rankProblem="";
    private void statistics(){
        title("Estatísticas",null);
        LinearLayout c=card();
        sectionHeader(c,R.drawable.ui_check_circle,"Ranking da Central");
        rankStatus=label("Consultando…",12,muted,true);space(c,8);c.addView(rankStatus);
        rankBody=column();space(c,8);c.addView(rankBody);
        TextView expandRanking=action(rankExpanded?"Recolher ranking  ▴":"Expandir ranking completo  ▾",false,()->{});
        LinearLayout.LayoutParams expandRankLp=new LinearLayout.LayoutParams(-1,-2);
        expandRankLp.topMargin=dp(16);
        c.addView(expandRanking,expandRankLp);
        expandRanking.setOnClickListener(v->{rankExpanded=!rankExpanded;expandRanking.setText(rankExpanded?"Recolher ranking  ▴":"Expandir ranking completo  ▾");renderRanking();});
        button(c,"Atualizar ranking",false,()->{nextRankRefresh=0;refreshRanking();});
        renderRanking();
        nextRankRefresh=0;refreshRanking();
        LinearLayout own=card();sectionHeader(own,R.drawable.ui_scan,"Minhas leituras");
        LinearLayout logs=column();logs.setVisibility(View.GONE);
        TextView expand=action("Ver detalhes  ▾",false,()->{});
        own.addView(expand);own.addView(logs);
        final int[] pageNumber={0};
        TextView output=label("",13,ink,false);output.setTextIsSelectable(true);logs.addView(output);
        Runnable reload=()->loadLocalStats(output,pageNumber[0]);
        expand.setOnClickListener(v->{
            boolean show=logs.getVisibility()!=View.VISIBLE;
            logs.setVisibility(show?View.VISIBLE:View.GONE);expand.setText(show?"Ocultar detalhes  ▴":"Ver detalhes  ▾");
            if(show)reload.run();
        });
        button(logs,"Atualizar leituras",false,reload);
        LinearLayout controls=row();space(logs,8);logs.addView(controls);
        TextView prev=action("Anterior",false,()->{pageNumber[0]=Math.max(0,pageNumber[0]-1);reload.run();});
        TextView next=action("Próxima",false,()->{pageNumber[0]++;reload.run();});
        controls.addView(prev,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams nlp=new LinearLayout.LayoutParams(0,-2,1);nlp.leftMargin=dp(6);controls.addView(next,nlp);
    }
    private void loadLocalStats(TextView label,int p){
        label.setText("Consultando…");
        UI_IO.execute(()->{
            String data=ProductivityLog.stats(getApplicationContext(),p);
            handler.post(()->{if(!isDestroyed()&&page==4&&label.isAttachedToWindow())label.setText(data);});
        });
    }
    private void refreshRanking(){
        if(!visibleActivity||page!=4||rankBody==null||rankBusy||
            android.os.SystemClock.elapsedRealtime()<nextRankRefresh)return;
        rankBusy=true;
        nextRankRefresh=android.os.SystemClock.elapsedRealtime()+30000L;
        if(rankSnapshot==null)rankStatus.setText("Consultando…");
        RANK_IO.execute(()->{
            RankingClient422.Snapshot result=null;String issue="";
            try{result=RankingClient422.fetch(getApplicationContext());}
            catch(javax.net.ssl.SSLException | java.security.GeneralSecurityException ex){issue="Confira o certificado HTTPS em Avançado.";}
            catch(Exception ex){issue="Central indisponível";}
            final RankingClient422.Snapshot snapshot=result;final String error=issue;
            handler.post(()->{
                rankBusy=false;
                if(isDestroyed()||isFinishing())return;
                if(snapshot!=null)rankSnapshot=snapshot;
                rankError=snapshot==null;rankProblem=error;
                if(visibleActivity&&page==4&&rankBody!=null)renderRanking();
            });
        });
    }
    private String criterionLabel(String k){
        switch(k){case "completed":return "notas concluídas";case "notes":return "notas / pedidos";case "orders":return "pedidos";case "tp":return "s/item";case "pph":return "itens/h";default:return "itens";}
    }
    private String rankValue(MobileRanking422.Row item,String key){
        if(("tp".equals(key)||"pph".equals(key))&&item.intervals<=0)return "—";
        java.text.NumberFormat f=java.text.NumberFormat.getNumberInstance(new Locale("pt","BR"));
        f.setMaximumFractionDigits("tp".equals(key)?2:0);
        return f.format(item.value(key));
    }
    private void renderRanking(){
        if(rankBody==null||rankStatus==null)return;
        rankBody.removeAllViews();
        RankingClient422.Snapshot s=rankSnapshot;
        if(s!=null){
            try{if(!s.endpoint.equals(RankingClient422.endpoint(this)))s=null;}
            catch(Exception ex){s=null;}
        }
        if(s==null){
            LinearLayout focus=column();focus.setPadding(dp(13),dp(12),dp(13),dp(12));focus.setBackground(shape(primarySoft,0,13));
            focus.addView(label("Seu coletor",12,primary,true));
            focus.addView(label(OrderNotesClient.deviceName(this),16,ink,true));
            focus.addView(label("Posição indisponível",14,muted,false));
            addRankCollectorState(focus);
            rankBody.addView(focus);
            rankStatus.setTextColor(rankError?amber:muted);
            rankStatus.setText(rankError?rankProblem:"Aguardando Central");
            subtitle(rankBody,"O ranking aparece assim que a Central responder.");
            return;
        }
        String time=new SimpleDateFormat("HH:mm",Locale.ROOT).format(new Date(s.received));
        boolean stale=rankError||System.currentTimeMillis()-s.received>90000;
        rankStatus.setTextColor(stale?amber:success);
        rankStatus.setText((stale?"Desatualizado · ":"Atualizado · ")+time);
        if(stale&&rankError)subtitle(rankBody,rankProblem);
        String name=OrderNotesClient.deviceName(this);
        int sep=MobileRanking422.ownIndex(s.sep,name),conf=MobileRanking422.ownIndex(s.conf,name);
        String role=sep>=0&&conf>=0?"Ambas as funções":sep>=0?"Separação":conf>=0?"Conferência":"Fora do ranking";
        LinearLayout focus=column();focus.setPadding(dp(13),dp(12),dp(13),dp(12));focus.setBackground(shape(primarySoft,0,13));
        focus.addView(label("Seu coletor · "+role,12,primary,true));
        TextView who=label(name,16,ink,true);space(focus,3);focus.addView(who);
        if(sep>=0&&conf>=0){
            focus.addView(label("Separação "+(sep+1)+"º · Conferência "+(conf+1)+"º",16,ink,true));
        }else if(sep>=0||conf>=0){
            int index=sep>=0?sep:conf;
            MobileRanking422.Row item=(sep>=0?s.sep:s.conf).get(index);
            focus.addView(label((index+1)+"º lugar  ·  "+rankValue(item,s.criterion)+" "+criterionLabel(s.criterion),20,primary,true));
            focus.addView(label(item.products+" itens · "+item.completed+" notas concluídas",12,muted,false));
        }else focus.addView(label("Sem posição nesta seleção",14,muted,false));
        addRankCollectorState(focus);
        rankBody.addView(focus);
        if(!s.start.isEmpty())subtitle(rankBody,s.start.equals(s.end)?rankDate(s.start):rankDate(s.start)+" a "+rankDate(s.end));
        if(s.showSep)rankSection(rankBody,"Separadores",s.sep,sep,s.criterion);
        if(s.showConf)rankSection(rankBody,"Conferentes",s.conf,conf,s.criterion);
        if(!s.showSep&&!s.showConf)subtitle(rankBody,"Rankings ocultos na Central.");
    }
    private void addRankCollectorState(LinearLayout focus){
        boolean zebra=ZebraPassiveMode.enabled(this),local=OfflineShell.ready(),adb=LocalAdbBridge.transportReady();
        TextView state=label(zebra?"Zebra · sem ADB":local?"Agente local ativo":adb?"ADB ativo · agente em espera":"Aguardando conexão",12,zebra||local||adb?success:amber,true);
        space(focus,5);focus.addView(state);
    }
    private String rankDate(String raw){
        return raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")?raw.substring(8)+"/"+raw.substring(5,7)+"/"+raw.substring(0,4):raw;
    }
    private void rankSection(LinearLayout body,String heading,List<MobileRanking422.Row> rows,int own,String criterion){
        space(body,14);body.addView(label(heading+" · "+criterionLabel(criterion),13,ink,true));
        if(rows.isEmpty()){subtitle(body,"Sem participantes");return;}
        List<Integer> positions=MobileRanking422.compact(rows.size(),own);
        if(rankExpanded){positions=new ArrayList<>();for(int i=0;i<rows.size();i++)positions.add(i);}
        for(int i:positions){
            if(!rankExpanded&&i>3)subtitle(body,"…");
            MobileRanking422.Row item=rows.get(i);
            boolean mine=i==own;
            LinearLayout r=row();r.setGravity(Gravity.CENTER_VERTICAL);r.setPadding(dp(9),dp(9),dp(9),dp(9));
            r.setBackground(shape(mine?primarySoft:surfaceAlt,mine?primary:0,10));
            LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.topMargin=dp(5);body.addView(r,rp);
            int tone=i==0?0xffa77a1f:i==1?0xff7b8799:i==2?0xffb27650:muted;
            TextView position=label((i+1)+"º",14,tone,true);position.setGravity(Gravity.CENTER);
            r.addView(position,new LinearLayout.LayoutParams(dp(34),-2));
            TextView n=label(item.name+(mine?" · você":""),13,ink,mine);n.setMaxLines(2);n.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams np=new LinearLayout.LayoutParams(0,-2,1);np.leftMargin=dp(5);r.addView(n,np);
            TextView score=label(rankValue(item,criterion),14,mine?primary:ink,true);score.setGravity(Gravity.END);score.setMaxLines(1);r.addView(score);
        }
    }
    private void diagnostic(){
        title("Diagnóstico",null);
        LinearLayout file=card();
        sectionHeader(file,R.drawable.ui_history,"Relatório do coletor");
        diagAutoStatus=label(DiagnosticMonitor.status(this),13,success,true);space(file,9);file.addView(diagAutoStatus);
        diagZipStatus=label(DiagnosticArchive.status(this),12,muted,false);space(file,6);file.addView(diagZipStatus);
        button(file,"Salvar ZIP em pasta",true,()->prepareDiagnostic(false));
        button(file,"Enviar ZIP para Central",false,()->prepareDiagnostic(true));
    }
    private void prepareDiagnostic(boolean send){
        DiagnosticMonitor.prepareZip(this,ok->handler.post(()->{
            if(isFinishing()||isDestroyed())return;
            if(!ok){toast("Nenhum ZIP pronto. Encerre a gravação em Ajustes > Avançado.");return;}
            if(send){
                if(!OrderNotesClient.configured(this)){toast("Central não localizada. Confira Avançado.");return;}
                DiagnosticArchive.sendNow(this);
                toast(DiagnosticRecordingService.busy()?"Envio pendente até encerrar a gravação.":"Envio solicitado.");return;
            }
            Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE,"diagnostico-"+new SimpleDateFormat("yyyyMMdd-HHmmss",Locale.ROOT).format(new Date())+".zip");
            try{startActivityForResult(intent,SAVE_DIAGNOSTIC);}
            catch(android.content.ActivityNotFoundException ex){
                File f=DiagnosticArchive.latest(this);
                Uri uri=FileProvider.getUriForFile(this,getPackageName()+".updates",f);
                Intent share=new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(share,"Salvar ZIP"));
            }
        }));
    }
    private void diagnosticAdvanced(LinearLayout advanced){
        LinearLayout capture=advancedCard(advanced);capture.addView(label("Gravação de tela e logs",17,ink,true));
        diagProgress=label(DiagnosticRecordingService.progress(this),14,muted,false);capture.addView(diagProgress);
        subtitle(capture,"Vídeo até 10 min. Logs até encerrar. Evite senhas.");
        button(capture,"Iniciar diagnóstico",true,()->{
            if(DiagnosticRecordingService.busy()){toast("Diagnóstico em andamento.");return;}
            android.media.projection.MediaProjectionManager manager=getSystemService(android.media.projection.MediaProjectionManager.class);
            if(manager!=null)startActivityForResult(manager.createScreenCaptureIntent(),CAPTURE_DIAGNOSTIC);
        });
        button(capture,"Encerrar diagnóstico",false,()->{
            if(DiagnosticRecordingService.busy())startService(new Intent(this,DiagnosticRecordingService.class).setAction(DiagnosticRecordingService.STOP));
            else toast("Nenhum diagnóstico manual em andamento.");
        });
        LinearLayout auto=advancedCard(advanced);auto.addView(label("Diagnóstico automático",17,ink,true));
        diagAutoStatus=label(DiagnosticMonitor.status(this),14,muted,false);auto.addView(diagAutoStatus);
        android.widget.Switch autoSwitch=new android.widget.Switch(this);
        autoSwitch.setText("Monitorar desconexões");autoSwitch.setTextColor(ink);
        autoSwitch.setChecked(DiagnosticMonitor.enabled(this));
        autoSwitch.setOnCheckedChangeListener((v,on)->DiagnosticMonitor.setEnabled(this,on));auto.addView(autoSwitch);
        LinearLayout config=advancedCard(advanced);
        sectionHeader(config,R.drawable.ui_lock,"Diagnósticos · Central");
        button(config,"Endereço HTTPS (opcional)",false,()->{
            EditText field=new EditText(this);field.setSingleLine(true);field.setHint("https://192.168.0.250:8443");field.setText(DiagnosticArchive.endpoint(this));
            new AlertDialog.Builder(this).setTitle("Endereço HTTPS da Central").setMessage("Vazio: usar endereço da Central e porta 8443.").setView(field)
                .setPositiveButton("Salvar",(d,w)->{if(!DiagnosticArchive.setEndpoint(this,field.getText().toString()))toast("Informe uma URL HTTPS com porta.");else{DiagnosticArchive.retry(this);toast("Endereço salvo.");}}).setNegativeButton("Cancelar",null).show();
        });
        button(config,"Certificado HTTPS da Central",false,()->{
            EditText field=new EditText(this);field.setSingleLine(false);field.setHint("SHA-256 (64 caracteres)");field.setText(DiagnosticArchive.pin(this));
            new AlertDialog.Builder(this).setTitle("Certificado da Central").setMessage("SHA-256 exibido em Diagnósticos na Central.").setView(field)
                .setPositiveButton("Salvar",(d,w)->{if(!DiagnosticArchive.setPin(this,field.getText().toString()))toast("SHA-256 inválido.");else{DiagnosticArchive.retry(this);toast("Certificado salvo.");}}).setNegativeButton("Cancelar",null).show();
        });
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode==SAVE_DIAGNOSTIC && resultCode==RESULT_OK && data!=null && data.getData()!=null){
            final Uri uri=data.getData();
            UI_IO.execute(()->{
                boolean ok=false;
                try(java.io.InputStream in=new java.io.FileInputStream(DiagnosticArchive.latest(this));
                    java.io.OutputStream out=getContentResolver().openOutputStream(uri,"w")){
                    if(out==null)throw new java.io.IOException("Pasta indisponível");
                    byte[] buf=new byte[32768];int n;while((n=in.read(buf))!=-1)out.write(buf,0,n);ok=true;
                }catch(Exception ignored){}
                final boolean saved=ok;handler.post(()->{if(!isDestroyed())toast(saved?"ZIP salvo.":"Falha ao salvar ZIP.");});
            });
            return;
        }
        if(requestCode==CAPTURE_DIAGNOSTIC&&resultCode==RESULT_OK&&data!=null){
            Intent start=new Intent(this,DiagnosticRecordingService.class).putExtra("consent",data);
            try{startForegroundService(start);toast("Diagnóstico iniciado. Abra o MLOG.");}
            catch(RuntimeException ex){toast("Android não permitiu iniciar a captura.");}
        }
    }
    private String installedVersionName(){
        try{
            String value=getPackageManager().getPackageInfo(getPackageName(),0).versionName;
            return value==null || value.isEmpty()?"?":value;
        }catch(Exception ignored){return "?";}
    }
    private void about(){
        title("Versão "+installedVersionName(),null);
        LinearLayout updates=card();updates.addView(label("Atualizações",17,ink,true));
        centralUpdateStatus=label(prefs.getString(BridgeUpdater.LAST_STATUS,"Aguardando verificação."),13,muted,false);
        space(updates,9);updates.addView(centralUpdateStatus);
        subtitle(updates,"Versões liberadas pela Central de Operações.");
        button(updates,"Verificar atualizações",true,this::checkCentralUpdates);

        LinearLayout control=card();control.addView(label("Permissões",17,ink,true));
        button(control,"Acessibilidade",false,()->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        button(control,"Informações do app",false,()->startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:"+getPackageName()))));
    }
    private void setUpdateStatus(String text){
        BridgeUpdater.status(this,text);
        if(centralUpdateStatus!=null)centralUpdateStatus.setText(text);
    }
    private void requirePassword(boolean zebra,Runnable action){
        if(!zebra && DebugUpdateAccess.allowed()){action.run();return;}
        EditText field=new EditText(this);
        field.setSingleLine(true);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setHint("Senha de Atualizações");
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        int padding=dp(18);
        field.setPadding(padding,padding,padding,padding);
        new AlertDialog.Builder(this)
            .setTitle(zebra?(ZebraPassiveMode.enabled(this)?"Voltar ao modo CMX?":"Ativar modo Zebra?"):"Autorizar versão de teste")
            .setView(field)
            .setPositiveButton("Autorizar",(d,w)->{
                boolean ok;
                try{ok=DebugUpdateAccess.unlock(field.getText().toString());}
                finally{
                    if(zebra)DebugUpdateAccess.lock();
                    field.getText().clear();
                }
                if(ok)action.run();
                else {if(!zebra)setUpdateStatus("Senha incorreta.");toast("Senha incorreta.");}
            })
            .setNegativeButton("Cancelar",null).show();
    }

    private static final class ReadyUpdate {
        final CentralUpdateClient423.Job job;final File apk;
        ReadyUpdate(CentralUpdateClient423.Job job,File apk){this.job=job;this.apk=apk;}
    }
    private void checkCentralUpdates(){
        if(centralChecking){toast("Busca em andamento.");return;}
        centralChecking=true;
        setUpdateStatus("Consultando a Central…");OrderNotesClient.heartbeat(this);
        UI_IO.execute(()->{
            List<CentralUpdateClient423.Release> releases=null;String error="";
            try{releases=CentralUpdateClient423.catalog(getApplicationContext());}
            catch(Exception ex){error="Central: "+String.valueOf(ex.getMessage());}
            final List<CentralUpdateClient423.Release> result=releases;final String issue=error;
            handler.post(()->{
                centralChecking=false;
                if(isDestroyed()||isFinishing())return;
                if(result==null){setUpdateStatus(issue);return;}
                if(result.isEmpty()){setUpdateStatus("Nenhuma atualização liberada para este coletor.");return;}
                setUpdateStatus(result.size()+" versão(ões) liberada(s).");
                if(page==3&&visibleActivity)showCentralReleases(result);
            });
        });
    }
    private void showCentralReleases(List<CentralUpdateClient423.Release> releases){
        ScrollView scroll=new ScrollView(this);
        LinearLayout panel=column();panel.setPadding(dp(20),dp(18),dp(20),dp(18));scroll.addView(panel);
        panel.addView(label("Versões liberadas",20,ink,true));
        final AlertDialog dialog=new AlertDialog.Builder(this).setView(scroll).create();
        for(CentralUpdateClient423.Release release:releases){
            LinearLayout box=column();box.setPadding(dp(13),dp(10),dp(13),dp(10));box.setBackground(shape(surfaceAlt,line,12));
            box.addView(label(release.tag,17,ink,true));
            subtitle(box,String.format(Locale.forLanguageTag("pt-BR"),"%.1f MB · disponível na Central",release.size/1048576.0));
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);panel.addView(box,lp);
            box.setOnClickListener(v->{dialog.dismiss();downloadCentral(release);});
        }
        button(panel,"Fechar",false,dialog::dismiss);dialog.show();
        if(dialog.getWindow()!=null)dialog.getWindow().setLayout((int)(getResources().getDisplayMetrics().widthPixels*.92f),-2);
    }
    private void downloadCentral(CentralUpdateClient423.Release release){
        if(centralChecking){toast("Aguarde a consulta atual.");return;}
        centralChecking=true;setUpdateStatus("Baixando "+release.tag+" da Central…");
        UI_IO.execute(()->{
            ReadyUpdate result=null;String issue="";CentralUpdateClient423.Job job=null;
            try{
                Context c=getApplicationContext();job=CentralUpdateClient423.select(c,release);
                File folder=new File(c.getFilesDir(),"updates");
                // Keep only the chosen, verified manual APK; auto fleet work has its own directory.
                File[] older=folder.listFiles();
                if(older!=null)for(File f:older)if(f.getName().matches("[a-f0-9]{64}\\.(apk|part)")&&!f.getName().startsWith(job.hash))f.delete();
                File apk=CentralUpdateClient423.download(c,job,folder,()->false);
                CentralUpdateClient423.status(c,job,"waiting","APK verificado; confirme a instalação");
                result=new ReadyUpdate(job,apk);
            }catch(Exception ex){
                issue="Falha: "+String.valueOf(ex.getMessage());
                if(job!=null)try{CentralUpdateClient423.status(getApplicationContext(),job,ex instanceof SecurityException?"rejected":"retry",issue);}catch(Exception ignored){}
            }
            final ReadyUpdate ready=result;final String error=issue;
            handler.post(()->{
                centralChecking=false;if(isDestroyed()||isFinishing())return;
                if(ready==null){setUpdateStatus(error);return;}
                setUpdateStatus(ready.job.tag+" pronto para instalar.");
                if(page==3&&visibleActivity)showCentralInstall(ready);
            });
        });
    }
    private void showCentralInstall(ReadyUpdate ready){
        LinearLayout panel=column();panel.setPadding(dp(20),dp(18),dp(20),dp(18));panel.addView(label(ready.job.tag+" pronta",20,ink,true));
        subtitle(panel,"Encerre a separação antes de instalar.");
        AlertDialog dialog=new AlertDialog.Builder(this).setView(panel).create();
        if(!ZebraPassiveMode.enabled(this)&&LocalAdbApkInstaller.available(this))
            button(panel,"Instalar via agente local",true,()->{dialog.dismiss();installCentral(ready,false);});
        button(panel,"Instalar pelo Android",true,()->{dialog.dismiss();installCentral(ready,true);});
        button(panel,"Depois",false,dialog::dismiss);dialog.show();
    }
    private void installCentral(ReadyUpdate ready,boolean androidInstaller){
        if(centralChecking){toast("Aguarde a operação atual.");return;}
        if(androidInstaller&&Build.VERSION.SDK_INT>=26&&!getPackageManager().canRequestPackageInstalls()){
            centralPendingInstall=ready;
            new AlertDialog.Builder(this).setTitle("Permitir instalação")
                .setMessage("Autorize a instalação pelo Bridge e retorne ao app.")
                .setPositiveButton("Abrir configurações",(d,w)->startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+getPackageName()))))
                .setNegativeButton("Cancelar",(d,w)->centralPendingInstall=null).show();return;
        }
        centralChecking=true;setUpdateStatus("Validando autorização…");
        UI_IO.execute(()->{
            String message="";boolean openAndroid=false;
            Context c=getApplicationContext();
            try{
                CentralUpdateClient423.verify(c,ready.job,ready.apk);
                if(androidInstaller){
                    // Recheck the exact assignment at the last possible moment before Android takes over.
                    CentralUpdateClient423.status(c,ready.job,"waiting","Instalador Android autorizado; aguarda confirmação");
                    openAndroid=true;
                }else{
                    if(!LocalAdbApkInstaller.available(c)||!BridgeIdleInstallWorker.isCollectorIdle(c))
                        throw new java.io.IOException("Coletor em uso ou ADB indisponível. Aguarde ou instale pelo Android.");
                    CentralUpdateClient423.status(c,ready.job,"installing","Instalando "+ready.job.tag);
                    LocalAdbApkInstaller.installFleet(c,ready.apk,ready.job.tag);
                    ready.apk.delete();message="Instalação enviada.";
                }
            }catch(Exception ex){
                message=String.valueOf(ex.getMessage());
                try{CentralUpdateClient423.status(c,ready.job,ex instanceof SecurityException?"rejected":"retry",message);}catch(Exception ignored){}
            }
            final boolean open=openAndroid;final String result=message;
            handler.post(()->{
                centralChecking=false;if(isDestroyed()||isFinishing())return;
                if(open&&visibleActivity&&page==3){
                    try{
                        Uri uri=FileProvider.getUriForFile(this,getPackageName()+".updates",ready.apk);
                        Intent intent=new Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(intent);setUpdateStatus("Confirme a atualização no Android.");
                    }catch(Exception ex){setUpdateStatus("Falha ao abrir instalador.");}
                } else if(open)setUpdateStatus("APK pronto. Verifique as atualizações novamente.");
                else {setUpdateStatus(result);if(!androidInstaller&&result.contains("Coletor em uso")&&ready.apk.isFile()&&page==3&&visibleActivity)showCentralInstall(ready);}
            });
        });
    }

    private void check(LinearLayout dest,String text,String key,boolean fallback){
        TextView b=label(text,14,ink,true);b.setGravity(Gravity.CENTER_VERTICAL);b.setMinHeight(dp(48));b.setPadding(dp(12),dp(10),dp(12),dp(10));
        Runnable render=()->{boolean checked=prefs.getBoolean(key,fallback);leadingIcon(b,checked?R.drawable.ui_check_circle:R.drawable.ui_circle,checked?success:muted,21);b.setBackground(shape(surfaceAlt,line,12));b.setContentDescription(text+(checked?", ativado":", desativado"));};render.run();
        b.setOnClickListener(v->{boolean on=!prefs.getBoolean(key,fallback);
            prefs.edit().putBoolean(key,on).apply();
            if(BridgeUpdater.PREF_ENABLED.equals(key) || BridgeUpdater.PREF_INSTALL.equals(key)){
                BridgeUpdater.schedule(this);
                if(on && BridgeUpdater.PREF_ENABLED.equals(key))BridgeUpdater.checkSoon(this);
            }
            if("fast_ime_mode".equals(key) || "experimental_bridge_ime".equals(key) ||
                "trigger_prefocus".equals(key) || NativeScannerController.LONG_HOLD_PREF.equals(key)){
                if(NativeScannerController.LONG_HOLD_PREF.equals(key) && !on){
                    MlogFocusAccessibilityService active=MlogFocusAccessibilityService.current();
                    if(active!=null)active.stopLongHold();
                }
                MlogFocusAccessibilityService svc=MlogFocusAccessibilityService.current();
                if(svc!=null)svc.refreshEventThrottle();
            }
            render.run();
        });
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.topMargin=dp(8);dest.addView(b,lp);
    }
    private void openMlog(){
        Intent i=getPackageManager().getLaunchIntentForPackage(ScanCoordinator.TARGET);
        if(i==null){toast("MLOG não encontrado.");return;}
        startActivity(i);
    }
    private boolean darkNow(){
        if("dark".equals(themeChoice))return true;
        if("light".equals(themeChoice))return false;
        return (getResources().getConfiguration().uiMode&Configuration.UI_MODE_NIGHT_MASK)==Configuration.UI_MODE_NIGHT_YES;
    }
    private void chooseTheme(String value){
        prefs.edit().putString("theme_choice",value).apply();themeChoice=value;
        recreate();
    }
    private void nextTheme(){chooseTheme(darkNow()?"light":"dark");}
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        // Protege botoes e tema contra Enter emitido pelo scanner (keyboard wedge).
        // Esta tela nao tem campo de texto para edicao manual.
        int k=event.getKeyCode();
        if(k==KeyEvent.KEYCODE_ENTER || k==KeyEvent.KEYCODE_NUMPAD_ENTER ||
           k==KeyEvent.KEYCODE_TAB) return true;
        return super.dispatchKeyEvent(event);
    }
    private void toast(String text){Toast.makeText(this,text,Toast.LENGTH_SHORT).show();}
    @Override protected void onResume(){
        super.onResume();
        visibleActivity=true;
        if(page==4){nextRankRefresh=0;refreshRanking();}
        if(centralPendingInstall!=null){
            ReadyUpdate pending=centralPendingInstall;centralPendingInstall=null;
            if(Build.VERSION.SDK_INT<26||getPackageManager().canRequestPackageInstalls())handler.post(()->installCentral(pending,true));
            else setUpdateStatus("Instalação não autorizada no Android.");
        }
        BridgeUpdater.schedule(this);
        AdbRecoveryWorker.schedule(this,false);
        // Reaplicar ao abrir o Bridge, pois o servico CMX pode reiniciar
        // com a saida padrao apos atualizacao/reboot do coletor.
        if(!ZebraPassiveMode.enabled(this) && prefs.getBoolean(AdbScanMode.PREF,false))
            NativeScannerController.configure(this);
        else if(ZebraProfile0Mode.isSelected(prefs.getBoolean(ZebraImeMode.PREF,false),
                prefs.getBoolean(ZebraProfile0Mode.PREF,false)))
            NativeScannerController.configureProfile0Keyboard(this);
        BridgeUpdater.checkSoon(this);
        IntentFilter f=new IntentFilter();for(String a:ScannerProtocol.ACTIONS)f.addAction(a);
        try{
            if(Build.VERSION.SDK_INT>=33)registerReceiver(scannerTest,f,Context.RECEIVER_EXPORTED);
            else registerReceiver(scannerTest,f);
            receiving=true;
        }catch(RuntimeException ignored){}
        LocalAdbBridge.wakeIfUnavailable(this);
        handler.post(ticker);
        LocalAdbBridge.tick(this);
        FleetTelemetry.tick(this);
        refreshSetupWarning();
    }
    @Override protected void onDestroy(){
        super.onDestroy();
    }
    @Override protected void onPause(){
        visibleActivity=false;
        handler.removeCallbacks(ticker);
        if(receiving)try{unregisterReceiver(scannerTest);}catch(RuntimeException ignored){}
        receiving=false;
        super.onPause();
    }
}
