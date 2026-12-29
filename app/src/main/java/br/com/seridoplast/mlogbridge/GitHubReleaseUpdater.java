package br.com.seridoplast.mlogbridge;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import java.io.*;
import java.security.MessageDigest;
import java.util.Locale;

/** Compatibility name: only offline APK verification, never connects to GitHub. */
public final class GitHubReleaseUpdater {
    private static final String TRUSTED_CERT = "8151376de33abdee4c98cda4c88c102a8b9165a0db7edc18b1ad0403a7222fae";
    static final String PREF_APPROVED_AT="update_stable_approval_at_v3619";
    static final String PREF_APPROVED_TAG="update_stable_approval_tag_v3619";
    private GitHubReleaseUpdater(){}
    static String sha256(File file) throws Exception {
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream in=new java.io.FileInputStream(file)) {
            byte[] buffer=new byte[16384]; int n;
            while((n=in.read(buffer))!=-1) digest.update(buffer,0,n);
        }
        return hex(digest.digest());
    }


    static long code(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    static void verifyApk(PackageManager pm, String packageName, File file,
                                  long expectedVersion, String expectedVersionName) throws Exception {
        final int flags = Build.VERSION.SDK_INT >= 28 ? PackageManager.GET_SIGNING_CERTIFICATES : PackageManager.GET_SIGNATURES;
        PackageInfo info = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
        if (info == null) throw new IOException("APK não reconhecido pelo Android.");
        if (!packageName.equals(info.packageName)) throw new IOException("O APK não pertence ao Scanner Bridge.");
        if (code(info) != expectedVersion) throw new IOException("O versionCode do APK não corresponde à Release.");
        if (!expectedVersionName.equals(info.versionName))
            throw new IOException("O versionName do APK não corresponde à Release.");
        Signature[] sigs;
        if (Build.VERSION.SDK_INT >= 28) {
            if (info.signingInfo == null) throw new IOException("APK sem assinatura verificável.");
            sigs = info.signingInfo.getApkContentsSigners();
        } else sigs = info.signatures;
        if (sigs == null || sigs.length != 1) throw new IOException("Assinatura inesperada no APK.");
        String cert = hex(MessageDigest.getInstance("SHA-256").digest(sigs[0].toByteArray()));
        if (!TRUSTED_CERT.equalsIgnoreCase(cert)) throw new IOException("Assinatura não corresponde à chave corporativa do Bridge.");
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format(Locale.ROOT, "%02x", b & 255));
        return out.toString();
    }
}
