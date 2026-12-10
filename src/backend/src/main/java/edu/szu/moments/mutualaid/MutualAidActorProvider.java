package edu.szu.moments.mutualaid;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.auth.UserProfile;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** 互助模块的身份来源：只认已验证的登录上下文，不从请求体读取用户 ID。 */
@Component
public class MutualAidActorProvider {
    public UserProfile requireUser() {
        UserProfile actor = optionalUser();
        if (actor == null) {
            throw new ApiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请登录后操作");
        }
        return actor;
    }

    public UserProfile requireAdmin() {
        UserProfile actor = requireUser();
        if (!"ADMIN".equals(actor.role())) {
            throw new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "仅管理员可访问");
        }
        return actor;
    }

    public UserProfile optionalUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof UserProfile profile)) {
            return null;
        }
        return profile;
    }
}
