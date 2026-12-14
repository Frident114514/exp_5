package edu.szu.moments.appointments;

import edu.szu.moments.api.ApiFailure;
import edu.szu.moments.auth.UserProfile;
import edu.szu.moments.appointments.AppointmentModels.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

@Component
public class AppointmentActorProvider {
    public Actor requireUser() {
        Actor actor = optionalUser();
        if (actor == null) throw new ApiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请登录后操作预约");
        if (actor.role() != Role.USER) throw new ApiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "管理员不能发布或报名预约");
        return actor;
    }

    public Actor optionalUser() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || !(auth.getPrincipal() instanceof UserProfile profile)) return null;
        try {
            return new Actor(profile.id(), profile.account(), Role.valueOf(profile.role()));
        } catch (RuntimeException ignored) {
            return null;
        }
    }
}