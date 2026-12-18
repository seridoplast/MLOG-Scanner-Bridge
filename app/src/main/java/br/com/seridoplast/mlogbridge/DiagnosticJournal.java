package br.com.seridoplast.mlogbridge;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Separate bounded, persistent history of connection transitions. */
final class DiagnosticJournal {
    private final File current, previous;
    private final int max;
    DiagnosticJournal(File dir,int max){
        this.max=max;current=new File(dir,"eventos-criticos.log");previous=new File(dir,"eventos-criticos-anterior.log");
    }
    synchronized void append(String line)throws IOException{
        byte[] data=(line.replace('\n',' ').replace('\r',' ')+"\n").getBytes(StandardCharsets.UTF_8);
        if(data.length>max)return;
        if(current.length()+data.length>max)Files.move(current.toPath(),previous.toPath(),StandardCopyOption.REPLACE_EXISTING);
        try(FileOutputStream out=new FileOutputStream(current,true)){out.write(data);out.getFD().sync();}
    }
    synchronized String snapshot()throws IOException{
        StringBuilder out=new StringBuilder();
        for(File f:new File[]{previous,current})if(f.isFile()&&f.length()<=max)
            out.append(new String(Files.readAllBytes(f.toPath()),StandardCharsets.UTF_8));
        return out.toString();
    }
}
