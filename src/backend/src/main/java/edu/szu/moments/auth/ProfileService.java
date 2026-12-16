package edu.szu.moments.auth;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.media.search.SearchSensitiveWordPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.Semaphore;

/** Avatars are independent of post media: upload and assign are one operation. */
@Service
class ProfileService {
    record PublicProfile(long id, String nickname, String avatarUrl) {}
    private final UserRepository users;
    private final JdbcTemplate db;
    private final SearchSensitiveWordPort words;
    private final TransactionTemplate tx;
    private final Path directory;
    private final Semaphore uploads = new Semaphore(2);

    ProfileService(UserRepository users, JdbcTemplate db, SearchSensitiveWordPort words,
                   PlatformTransactionManager manager, @Value("${moments.media.storage-dir}") String root) {
        this.users=users; this.db=db; this.words=words;
        directory=Path.of(root).toAbsolutePath().normalize().resolve("avatars");
        tx=new TransactionTemplate(manager); tx.setTimeout(5);
    }

    UserProfile rename(UserProfile actor,int version,String raw) {
        String name=raw==null ? "" : raw.strip();
        if(name.isEmpty() || name.codePointCount(0,name.length())>32
                || name.codePoints().anyMatch(c->Character.isISOControl(c) || Character.getType(c)==Character.FORMAT)
                || words.containsSensitive(name)) throw invalid("昵称须为1–32个字符，不能含控制字符或敏感词");
        return tx.execute(s->{var u=lock(actor,version); u.rename(name); return u.profile();});
    }

    PublicProfile publicProfile(long id) {
        if(id<1) throw missing();
        return db.query("SELECT id,nickname,avatar_key FROM users WHERE id=? AND status='ACTIVE' AND role='USER'",
                (rs,n)->new PublicProfile(rs.getLong(1),rs.getString(2),UserProfile.avatarUrl(rs.getString(3))),id)
                .stream().findFirst().orElseThrow(ProfileService::missing);
    }

    UserProfile avatar(UserProfile actor,int version,MultipartFile file) {
        InterestService.ordinary(actor);
        if(!uploads.tryAcquire()) throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_BUSY","头像处理繁忙，请稍后重试");
        Path target=null;
        try {
            if(file==null || file.isEmpty() || file.getSize()>2*1024*1024) throw invalid("头像须为2MB以内的JPEG或PNG图片");
            BufferedImage source;
            try(var input=ImageIO.createImageInputStream(file.getInputStream())) {
                var readers=ImageIO.getImageReaders(input);
                if(!readers.hasNext()) throw invalid("头像不是有效图片");
                var reader=readers.next();
                try {
                    reader.setInput(input,true,true);
                    String format=reader.getFormatName();
                    if(!format.equalsIgnoreCase("JPEG") && !format.equalsIgnoreCase("PNG")) throw invalid("头像只支持JPEG或PNG");
                    int w=reader.getWidth(0),h=reader.getHeight(0);
                    if(w<1 || h<1 || w>4096 || h>4096 || (long)w*h>16_000_000) throw invalid("头像尺寸不得超过4096像素或1600万像素");
                    source=reader.read(0);
                } finally {reader.dispose();}
            }
            BufferedImage output=new BufferedImage(256,256,BufferedImage.TYPE_INT_RGB);
            var g=output.createGraphics();
            try { g.setColor(java.awt.Color.WHITE);g.fillRect(0,0,256,256);
                int side=Math.min(source.getWidth(),source.getHeight());
                int x=(source.getWidth()-side)/2,y=(source.getHeight()-side)/2;
                g.drawImage(source,0,0,256,256,x,y,x+side,y+side,null);
            } finally {g.dispose();}
            String key=UUID.randomUUID().toString();
            Files.createDirectories(directory); target=directory.resolve(key+".jpg");
            try(var out=Files.newOutputStream(target,StandardOpenOption.CREATE_NEW)) {ImageIO.write(output,"JPEG",out);}
            // File decoding and disk writes happen before taking the short user row lock.
            UserProfile result=tx.execute(s->{var u=lock(actor,version);u.avatar(key);return u.profile();});
            target=null; // Committed file. Superseded files remain private and can be removed by offline GC.
            return result;
        } catch(IOException ex) {throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_BUSY","头像读取或保存失败");}
        finally {
            if(target!=null) try {Files.deleteIfExists(target);} catch(IOException ignored) { /* offline GC can remove an orphan */ }
            uploads.release();
        }
    }

    byte[] content(String key) {
        if(key==null || !key.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")) throw missing();
        if(!Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM users WHERE avatar_key=? AND status='ACTIVE' AND role='USER')",Boolean.class,key))) throw missing();
        try {return Files.readAllBytes(directory.resolve(key+".jpg"));} catch(IOException ex) {throw missing();}
    }
    private UserAccount lock(UserProfile actor,int version) {
        InterestService.ordinary(actor);
        var u=users.lockById(actor.id()).orElseThrow(()->new ApiFailure(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请重新登录"));
        if(!u.active() || u.tokenVersion()!=version) throw new ApiFailure(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请重新登录");
        return u;
    }
    private static ApiFailure invalid(String text){return new ApiFailure(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR",text);}
    private static ApiFailure missing(){return new ApiFailure(HttpStatus.NOT_FOUND,"NOT_FOUND","公开资料或头像不存在");}
}
