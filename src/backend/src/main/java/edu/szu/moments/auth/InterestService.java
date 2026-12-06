package edu.szu.moments.auth;

import edu.szu.moments.api.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;

@Service
class InterestService {
    record Interest(long id,String name,String category) {}
    record Catalog(List<Interest> items,int maxSelected) {}
    record Selection(List<Long> tagIds) {}
    record Settings(boolean receiveRecommendations,boolean allowBeingRecommended) {}
    private final JdbcTemplate db;
    private final UserRepository users;
    InterestService(JdbcTemplate db,UserRepository users) { this.db=db; this.users=users; }
    Catalog catalog(UserProfile actor) {
        ordinary(actor);
        return new Catalog(db.query("SELECT id,name,category FROM interest_catalog ORDER BY id",
                (rs,n)->new Interest(rs.getLong(1),rs.getString(2),rs.getString(3))),12);
    }
    Selection interests(UserProfile actor) {
        ordinary(actor);
        return new Selection(db.queryForList("SELECT interest_id FROM user_interests WHERE user_id=? ORDER BY interest_id",Long.class,actor.id()));
    }
    @Transactional
    public Selection replace(UserProfile actor,int version,List<Long> ids) {
        if(ids==null || ids.size()>12 || ids.stream().anyMatch(id->id==null || id<1)
                || ids.stream().distinct().count()!=ids.size()) throw invalid();
        lock(actor,version);
        if(!catalog(actor).items().stream().map(Interest::id).toList().containsAll(ids)) throw invalid();
        db.update("DELETE FROM user_interests WHERE user_id=?",actor.id());
        db.batchUpdate("INSERT INTO user_interests(user_id,interest_id) VALUES (?,?)",ids,12,
                (ps,id)->{ps.setLong(1,actor.id());ps.setLong(2,id);});
        return new Selection(ids.stream().sorted().toList());
    }
    Settings settings(UserProfile actor) {
        ordinary(actor);
        return db.query("SELECT receive_recommendations,allow_being_recommended FROM recommendation_settings WHERE user_id=?",
                (rs,n)->new Settings(rs.getBoolean(1),rs.getBoolean(2)),actor.id()).stream().findFirst().orElse(new Settings(true,true));
    }
    @Transactional
    public Settings configure(UserProfile actor,int version,Settings settings) {
        lock(actor,version);
        db.update("INSERT INTO recommendation_settings(user_id,receive_recommendations,allow_being_recommended) VALUES (?,?,?) "
                +"ON DUPLICATE KEY UPDATE receive_recommendations=?,allow_being_recommended=?",actor.id(),
                settings.receiveRecommendations(),settings.allowBeingRecommended(),settings.receiveRecommendations(),settings.allowBeingRecommended());
        return settings;
    }
    void lock(UserProfile actor,int version) {
        ordinary(actor);
        var u=users.lockById(actor.id()).orElseThrow(()->new ApiFailure(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请重新登录"));
        if(!u.active() || u.tokenVersion()!=version) throw new ApiFailure(HttpStatus.UNAUTHORIZED,"UNAUTHENTICATED","请重新登录");
        if(u.role()!=UserAccount.Role.USER) throw new ApiFailure(HttpStatus.FORBIDDEN,"FORBIDDEN","仅普通用户可用");
    }
    static void ordinary(UserProfile actor) {
        if(!"USER".equals(actor.role())) throw new ApiFailure(HttpStatus.FORBIDDEN,"FORBIDDEN","仅普通用户可用");
    }
    static ApiFailure invalid() { return new ApiFailure(HttpStatus.BAD_REQUEST,"VALIDATION_ERROR","兴趣最多12项且须为目录中不重复的整数ID；推荐设置须为布尔值"); }
}
