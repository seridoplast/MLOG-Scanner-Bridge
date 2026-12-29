package br.com.seridoplast.mlogbridge;

/** Local validation is independent of the server's catalog filtering. */
final class CentralUpdatePolicy423 {
    static boolean release(String hash,String tag,long installed){
        return hash!=null&&hash.matches("[a-f0-9]{64}")&&GitHubReleaseVersion.versionCode(tag)>installed;
    }
    static boolean job(String id,String device,String expected){
        return id!=null&&id.matches("[a-f0-9]{32}")&&expected!=null&&expected.equals(device);
    }
    static boolean validSize(long size){return size>=50L*1024&&size<=120L*1024*1024;}
}
