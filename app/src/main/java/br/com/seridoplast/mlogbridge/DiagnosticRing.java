package br.com.seridoplast.mlogbridge;

import java.util.ArrayDeque;
import java.nio.charset.StandardCharsets;

/** Bounded, thread-safe recent history; retains new entries instead of
 * stopping log collection after the first buffer fills. */
final class DiagnosticRing {
    private final int capacity;
    private final ArrayDeque<String> lines=new ArrayDeque<>();
    private int size;
    DiagnosticRing(int capacity){if(capacity<2)throw new IllegalArgumentException();this.capacity=capacity;}
    synchronized void add(String line){
        if(line==null)return;
        int limit=Math.min(capacity-1,4096);
        if(line.length()>limit)line=line.substring(0,limit);
        while(bytes(line)>limit&&!line.isEmpty())line=line.substring(0,line.offsetByCodePoints(line.length(),-1));
        int length=bytes(line)+1;
        while(size+length>capacity&&!lines.isEmpty())size-=bytes(lines.removeFirst())+1;
        lines.addLast(line);size+=length;
    }
    private static int bytes(String line){return line.getBytes(StandardCharsets.UTF_8).length;}
    synchronized String snapshot(){
        StringBuilder out=new StringBuilder(size);
        for(String line:lines)out.append(line).append('\n');
        return out.toString();
    }
    synchronized void clear(){lines.clear();size=0;}
}
