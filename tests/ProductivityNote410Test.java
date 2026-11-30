package br.com.seridoplast.mlogbridge;
public final class ProductivityNote410Test {
 public static void main(String[] args){
  check("note",ProductivityPolicy.kind("separacao",false,"00000101"));
  check("product",ProductivityPolicy.kind("conferencia_produto",false,"00000017"));
  check("note",ProductivityPolicy.kind("notas",false,"123"));
  check("",ProductivityPolicy.kind("separacao",true,"00000101"));
 }
 static void check(String a,String b){if(!a.equals(b))throw new AssertionError(a+" != "+b);}
}
