package com.projectai.scaffoldapp.module.oss.service;

import com.projectai.scaffoldapp.common.core.exception.Problem;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import static com.projectai.scaffoldapp.common.core.exception.Problem.*;

record UploadContent(Path path,String name,String extension,String mime,long size,String digest) implements AutoCloseable {
    private static final Map<String,String> MIME=Map.ofEntries(
        Map.entry("jpg","image/jpeg"),Map.entry("jpeg","image/jpeg"),Map.entry("png","image/png"),
        Map.entry("webp","image/webp"),Map.entry("pdf","application/pdf"),Map.entry("txt","text/plain"),
        Map.entry("doc","application/msword"),Map.entry("xls","application/vnd.ms-excel"),
        Map.entry("ppt","application/vnd.ms-powerpoint"),Map.entry("zip","application/zip"),
        Map.entry("rar","application/vnd.rar"),Map.entry("7z","application/x-7z-compressed"),
        Map.entry("docx","application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
        Map.entry("xlsx","application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
        Map.entry("pptx","application/vnd.openxmlformats-officedocument.presentationml.presentation"));

    static UploadContent read(String raw,String declared,InputStream input) throws IOException {
        String name=required(raw,255);
        check(!name.contains("/") && !name.contains("\\") && name.chars().noneMatch(Character::isISOControl),400);
        int dot=name.lastIndexOf('.');
        String ext=name.substring(dot+1).toLowerCase(Locale.ROOT);
        String mime=MIME.get(ext);
        String type=declared==null?"":declared.split(";",2)[0].strip().toLowerCase(Locale.ROOT);
        if (dot<=0 || mime==null || !(type.isEmpty() || type.equals(mime) || type.equals("application/octet-stream")
            || ext.equals("zip") && type.equals("application/x-zip-compressed")
            || ext.equals("rar") && type.equals("application/x-rar-compressed")))
            throw new Problem(415,"UNSUPPORTED_FILE_TYPE");

        MessageDigest hash;
        try { hash=MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
        Path path=Files.createTempFile("scaffold-upload-", ".tmp");
        try {
            long size=0;
            byte[] buf=new byte[65536];
            try (var out=Files.newOutputStream(path)) {
                for (int n;(n=input.read(buf))!=-1;) {
                    size+=n;
                    if (size>52428800) throw new Problem(413,"FILE_TOO_LARGE");
                    if (ext.equals("txt")) for (int i=0;i<n;i++)
                        if (buf[i]==0) throw new Problem(415,"UNSUPPORTED_FILE_TYPE");
                    hash.update(buf,0,n);
                    out.write(buf,0,n);
                }
            }
            check(size>0,400);
            if (!matches(path,ext)) throw new Problem(415,"UNSUPPORTED_FILE_TYPE");
            return new UploadContent(path,name,ext,mime,size,HexFormat.of().formatHex(hash.digest()));
        } catch (RuntimeException | IOException failure) {
            try { Files.deleteIfExists(path); } catch (IOException e) { failure.addSuppressed(e); }
            throw failure;
        }
    }

    private static boolean matches(Path path,String ext) throws IOException {
        String sig;
        try (var in=Files.newInputStream(path)) { sig=HexFormat.of().formatHex(in.readNBytes(16)); }
        return switch (ext) {
            case "jpg","jpeg" -> sig.startsWith("ffd8ff");
            case "png" -> sig.startsWith("89504e470d0a1a0a");
            case "webp" -> sig.startsWith("52494646") && sig.startsWith("57454250",16);
            case "pdf" -> sig.startsWith("255044462d");
            case "doc","xls","ppt" -> sig.startsWith("d0cf11e0a1b11ae1");
            case "docx","xlsx","pptx" -> office(path,ext);
            case "zip" -> sig.startsWith("504b0304") || sig.startsWith("504b0506");
            case "rar" -> sig.startsWith("526172211a07");
            case "7z" -> sig.startsWith("377abcaf271c");
            case "txt" -> true;
            default -> false;
        };
    }

    private static boolean office(Path path,String ext) throws IOException {
        String entry=switch(ext) {
            case "docx" -> "word/document.xml";
            case "xlsx" -> "xl/workbook.xml";
            default -> "ppt/presentation.xml";
        };
        try (var zip=new ZipFile(path.toFile())) {
            return zip.getEntry("[Content_Types].xml")!=null && zip.getEntry(entry)!=null;
        } catch (ZipException e) {
            System.getLogger(UploadContent.class.getName()).log(System.Logger.Level.DEBUG,"无效的 Office 文件",e);
            return false;
        }
    }

    public void close() throws IOException { Files.deleteIfExists(path); }
}
