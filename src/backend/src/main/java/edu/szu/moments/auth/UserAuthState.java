package edu.szu.moments.auth;

/** JWT validation never needs the password hash or the full managed user entity. */
public record UserAuthState(Long id, String account, String nickname,
                            UserAccount.Role role, UserAccount.Status status, int tokenVersion, String avatarKey) {
    public UserAuthState(Long id, String account, String nickname, UserAccount.Role role, UserAccount.Status status, int tokenVersion) {
        this(id,account,nickname,role,status,tokenVersion,null);
    }
    boolean active() { return status == UserAccount.Status.ACTIVE; }
    UserProfile profile() { return new UserProfile(id, account, nickname, role.name(), UserProfile.avatarUrl(avatarKey)); }
}
