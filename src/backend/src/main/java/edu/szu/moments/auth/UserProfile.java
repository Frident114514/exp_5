package edu.szu.moments.auth;

public record UserProfile(Long id, String account, String nickname, String role, String avatarUrl) {
    public UserProfile(Long id, String account, String nickname, String role) { this(id,account,nickname,role,null); }
    public static String avatarUrl(String key) { return key == null ? null : "/api/v1/avatars/" + key; }
}
