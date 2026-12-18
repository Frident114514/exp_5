package edu.szu.moments.media.postcard;

import java.time.Duration;
import java.util.regex.Pattern;

import edu.szu.moments.media.MediaFailure;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 记忆明信片背景图服务（M03）：从服务端资源目录提供已审核的深圳大学实景照片。
 * 路径为 /api/v1/media/postcard-background/cover?name=...，命中 M01 公开白名单
 * GET /api/v1/media/*\/cover，无需登录即可作为图片加载；文件名白名单校验防路径穿越。
 */
@RestController
@RequestMapping("/api/v1/media/postcard-background")
public class PostcardBackgroundController {
    private static final Pattern ALLOWED_NAME = Pattern.compile("^[a-z0-9-]+\\.(jpg|jpeg|png)$");

    @GetMapping("/cover")
    public ResponseEntity<Resource> cover(@RequestParam("name") String name) {
        if (name == null || !ALLOWED_NAME.matcher(name).matches()) {
            throw MediaFailure.invalidFile("背景图名称无效");
        }
        ClassPathResource resource = new ClassPathResource("postcard-backgrounds/" + name);
        if (!resource.exists() || !resource.isReadable()) {
            throw MediaFailure.notFound();
        }
        MediaType type = name.endsWith(".png") ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG;
        return ResponseEntity.ok()
            .contentType(type)
            .cacheControl(CacheControl.maxAge(Duration.ofDays(30)).cachePublic())
            .body(resource);
    }
}
