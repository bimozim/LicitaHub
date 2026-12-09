package br.com.licitahub.documents;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

@Component
class LocalDocumentFileStorage implements DocumentFileStorage {
    private final Path root;
    private final Path quarantine;
    private final long maxBytes;

    LocalDocumentFileStorage(@Value("${licitahub.documents.storage-path}") String storagePath,
            @Value("${licitahub.documents.max-bytes:10485760}") long maxBytes) {
        this.root=Path.of(storagePath).toAbsolutePath().normalize();
        this.quarantine=root.resolve("quarantine");
        this.maxBytes=Math.min(maxBytes,10_485_760L);
        if(this.maxBytes<1) throw new IllegalStateException("Document size limit must be positive");
    }

    @Override public Stored store(InputStream source,String originalName,String declaredType)throws IOException {
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(quarantine))throw new IOException("Private document storage directory cannot be a symbolic link");
        Files.createDirectories(root);
        Files.createDirectories(quarantine);
        if(Files.isSymbolicLink(root)||Files.isSymbolicLink(quarantine))throw new IOException("Private document storage directory cannot be a symbolic link");
        setPermissionsIfSupported(root,Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
        setPermissionsIfSupported(quarantine,Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE,PosixFilePermission.OWNER_EXECUTE));
        String safeName=safeName(originalName);String extension=extension(safeName);
        UUID key=UUID.randomUUID();Path target=path(key);Path temporary=createPrivateTemporaryFile();
        try {
            MessageDigest digest=sha256();long count=0;
            try(var input=new DigestInputStream(source,digest);var output=Files.newOutputStream(temporary,StandardOpenOption.WRITE,StandardOpenOption.TRUNCATE_EXISTING)){
                byte[] buffer=new byte[8192];int read;
                while((read=input.read(buffer))!=-1){count+=read;if(count>maxBytes)throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);output.write(buffer,0,read);}
            }
            if(count==0)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Arquivo vazio.");
            String detected=detect(temporary);
            if(!extensionMatches(extension,detected)||knownMismatch(declaredType,detected))throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"O conteúdo do arquivo não corresponde a PDF, PNG ou JPEG permitido.");
            Files.move(temporary,target,StandardCopyOption.ATOMIC_MOVE);
            return new Stored(key,safeName,detected,count,HexFormat.of().formatHex(digest.digest()));
        } catch(RuntimeException|IOException failure){Files.deleteIfExists(temporary);Files.deleteIfExists(target);throw failure;}
    }

    @Override public byte[] read(UUID key)throws IOException {
        Path file=path(key);
        if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(file))throw new NoSuchFileException("File unavailable");
        try(var channel=Files.newByteChannel(file,StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS);var input=java.nio.channels.Channels.newInputStream(channel)){
            return input.readNBytes(Math.toIntExact(maxBytes)+1);
        }
    }
    @Override public void delete(UUID key)throws IOException{Files.deleteIfExists(path(key));}
    @Override public int removeOrphans(java.util.Set<UUID> referenced,Instant olderThan)throws IOException{
        if(!Files.isDirectory(quarantine,LinkOption.NOFOLLOW_LINKS))return 0;int removed=0;
        try(var entries=Files.list(quarantine)){
            for(Path entry:entries.toList()){
                if(Files.isSymbolicLink(entry)||!Files.isRegularFile(entry,LinkOption.NOFOLLOW_LINKS)||Files.getLastModifiedTime(entry,LinkOption.NOFOLLOW_LINKS).toInstant().isAfter(olderThan))continue;
                String name=entry.getFileName().toString();
                if(name.endsWith(".part")){Files.deleteIfExists(entry);removed++;continue;}
                try{UUID key=UUID.fromString(name);if(!referenced.contains(key)){Files.deleteIfExists(entry);removed++;}}catch(IllegalArgumentException invalidName){/* Unknown local artifacts require manual review. */}
            }
        }
        return removed;
    }
    private Path path(UUID key){Path result=quarantine.resolve(key.toString()).normalize();if(!result.getParent().equals(quarantine))throw new ResponseStatusException(HttpStatus.BAD_REQUEST);return result;}
    private Path createPrivateTemporaryFile()throws IOException{
        try{return Files.createTempFile(quarantine,"upload-",".part",PosixFilePermissions.asFileAttribute(Set.of(PosixFilePermission.OWNER_READ,PosixFilePermission.OWNER_WRITE)));}
        catch(UnsupportedOperationException unsupported){return Files.createTempFile(quarantine,"upload-",".part");}
    }
    private static void setPermissionsIfSupported(Path path,Set<PosixFilePermission> permissions)throws IOException{
        try{Files.setPosixFilePermissions(path,permissions);}catch(UnsupportedOperationException unsupported){/* Non-POSIX providers rely on their private storage ACL. */}
    }
    private static String safeName(String name){String base=name==null?"documento":name.replace('\\','/');base=base.substring(base.lastIndexOf('/')+1).replaceAll("[^\\p{L}\\p{N}._ -]","_").strip();if(base.isBlank()||base.length()>180)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Nome de arquivo inválido.");return base;}
    private static String extension(String name){int dot=name.lastIndexOf('.');if(dot<0)throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE);return name.substring(dot+1).toLowerCase(Locale.ROOT);}
    private static boolean extensionMatches(String ext,String type){return switch(type){case "application/pdf"->ext.equals("pdf");case "image/png"->ext.equals("png");case "image/jpeg"->ext.equals("jpg")||ext.equals("jpeg");default->false;};}
    private static boolean knownMismatch(String declared,String detected){return declared!=null&&!declared.isBlank()&&!declared.equalsIgnoreCase("application/octet-stream")&&!declared.equalsIgnoreCase(detected);}
    private static String detect(Path file)throws IOException{byte[] h=new byte[12];try(InputStream in=Files.newInputStream(file)){int n=in.read(h);if(n>=5&&h[0]=='%'&&h[1]=='P'&&h[2]=='D'&&h[3]=='F'&&h[4]=='-')return "application/pdf";if(n>=8&&(h[0]&255)==137&&h[1]=='P'&&h[2]=='N'&&h[3]=='G'&&h[4]==13&&h[5]==10&&h[6]==26&&h[7]==10)return "image/png";if(n>=3&&(h[0]&255)==255&&(h[1]&255)==216&&(h[2]&255)==255)return "image/jpeg";}throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,"Formato não permitido.");}
    private static MessageDigest sha256(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
