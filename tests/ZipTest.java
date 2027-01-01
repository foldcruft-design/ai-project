package dev.foldcruft.slate;
import java.io.*;
import java.util.zip.*;

public class ZipTest {
    static void check(String path, byte[] bytes, boolean valid) throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(ZipOutputStream zip=new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry(path));
            zip.write(bytes);
            zip.closeEntry();
        }
        try {
            String actual=ProjectZip.decode(new ByteArrayInputStream(out.toByteArray())).get(path);
            if(!valid || !new String(bytes,"UTF-8").equals(actual))throw new AssertionError(path);
        } catch(IOException e) {
            if(valid)throw e;
        }
    }
    public static void main(String[] args) throws Exception {
        byte[] text="print('Привет')".getBytes("UTF-8");
        check("src/main.py",text,true);
        check("../main.py",text,false);
        check("/main.py",text,false);
        check("bin",new byte[]{0},false);
        check("bad",new byte[]{(byte)0xfe},false);
        check("large",new byte[730000],false);
        System.out.println("PASS: ZIP import and rejection checks");
    }
}
