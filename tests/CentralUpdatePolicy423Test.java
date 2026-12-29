package br.com.seridoplast.mlogbridge;
public class CentralUpdatePolicy423Test {
    static void check(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        String hash="a".repeat(64),id="b".repeat(32),device="c".repeat(32);
        long installed=GitHubReleaseVersion.versionCode("v4.2.3");
        check(CentralUpdatePolicy423.release(hash,"v4.2.4",installed));
        check(!CentralUpdatePolicy423.release(hash,"v4.2.3",installed));
        check(!CentralUpdatePolicy423.release(hash,"v4.2.2",installed));
        check(!CentralUpdatePolicy423.release("../private","v4.2.4",installed));
        check(!CentralUpdatePolicy423.release(hash,"v4.2.999",installed));
        check(CentralUpdatePolicy423.job(id,device,device));
        check(!CentralUpdatePolicy423.job(id,device,"f".repeat(32)));
        check(!CentralUpdatePolicy423.job("../job",device,device));
        check(CentralUpdatePolicy423.validSize(50L*1024));
        check(!CentralUpdatePolicy423.validSize(1));
        check(!CentralUpdatePolicy423.validSize(120L*1024*1024+1));
        System.out.println("CentralUpdatePolicy423Test OK");
    }
}
