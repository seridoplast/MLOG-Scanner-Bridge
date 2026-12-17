package br.com.seridoplast.mlogbridge;

import java.util.ArrayDeque;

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
        int length=line.length()+1;
        while(size+length>capacity&&!lines.isEmpty())size-=lines.removeFirst().length()+1;
        lines.addLast(line);size+=length;
    }
    synchronized String snapshot(){
        StringBuilder out=new StringBuilder(size);
        for(String line:lines)out.append(line).append('\n');
        return out.toString();
    }
    synchronized void clear(){lines.clear();size=0;}
}
