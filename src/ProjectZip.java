package dev.foldcruft.slate;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

/** Decode in memory only. Never resolve archive paths against the Android filesystem. */
final class ProjectZip {
    static Map<String,String> decode(InputStream input) throws IOException {
        Map<String,String> files=new LinkedHashMap<>();
        byte[] buffer=new byte[8192];
        int remaining=720000, entries=0;
        try(ZipInputStream zip=new ZipInputStream(input)){
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;){
                String path=entry.getName();
                if(++entries>180 || path.length()>120 || path.startsWith("/") ||
                        path.contains("..") || path.contains("\\") || path.contains("//"))
                    throw new IOException("Недопустимый путь или размер проекта");
                ByteArrayOutputStream data=new ByteArrayOutputStream();
                int n;
                while((n=zip.read(buffer))!=-1) {
                    if((remaining-=n)<0)throw new IOException("Слишком большой проект");
                    data.write(buffer,0,n);
                }
                if(entry.isDirectory())continue;
                String text=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data.toByteArray())).toString();
                if(files.size()>=60 || files.containsKey(path) || text.indexOf(0)>=0)
                    throw new IOException("Требуется до 60 текстовых файлов без дубликатов");
                files.put(path,text);
            }
        }
        if(files.isEmpty())throw new IOException("Нет исходников");
        return files;
    }
}
