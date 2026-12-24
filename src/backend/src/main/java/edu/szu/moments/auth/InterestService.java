package edu.szu.moments.auth;

import edu.szu.moments.api.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.util.List;
import java.time.Instant;
import java.util.Calendar;
import java.util.TimeZone;

@Service
class InterestService {
    record Interest(long id,String name,String category) {}
    record Catalog(List<Interest> items,int maxSelected) {}
    record Selection(List<Long> tagIds,long version,Instant updatedAt,Instant firstNonemptyAt) {}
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
        // One statement keeps tags and revision consistent with an atomic replacement.
        return db.query("""
                SELECT s.version,s.updated_at,s.first_nonempty_at,i.interest_id
                FROM users u LEFT JOIN user_interest_state s ON s.user_id=u.id
                LEFT JOIN user_interests i ON i.user_id=u.id
                WHERE u.id=? ORDER BY i.interest_id
                """,rs->{
            var ids=new java.util.ArrayList<Long>();
            long version=0; Instant updated=null,first=null;
            while(rs.next()) {
                version=rs.getLong("version");
                var changed=rs.getTimestamp("updated_at",utc());
                var initial=rs.getTimestamp("first_nonempty_at",utc());
                updated=changed==null?null:changed.toInstant();
                first=initial==null?null:initial.toInstant();
                Long id=rs.getObject("interest_id",Long.class);
                if(id!=null) ids.add(id);
            }
            return new Selection(List.copyOf(ids),version,updated,first);
        },actor.id());
    }
    @Transactional
    public Selection replace(UserProfile actor,int version,List<Long> ids) {
        if(ids==null || ids.size()>12 || ids.stream().anyMatch(id->id==null || id<1)
                || ids.stream().distinct().count()!=ids.size()) throw invalid();
        lock(actor,version);
        if(!catalog(actor).items().stream().map(Interest::id).toList().containsAll(ids)) throw invalid();
        var current=interests(actor);
        var sorted=ids.stream().sorted().toList();
        if(current.tagIds().equals(sorted)) return current;
        if (!sorted.isEmpty() || current.firstNonemptyAt() != null) {
            var today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Shanghai"));
            var monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));
            var snapshot = current.firstNonemptyAt() == null && current.tagIds().isEmpty()
                ? sorted : current.tagIds();
            db.update("""
                INSERT INTO post_feed_interest_snapshots(user_id,week_start,interest_ids) VALUES (?,?,?)
                ON DUPLICATE KEY UPDATE interest_ids=post_feed_interest_snapshots.interest_ids
                """, actor.id(), monday, snapshot.toString());
        }
        db.update("DELETE FROM user_interests WHERE user_id=?",actor.id());
        db.batchUpdate("INSERT INTO user_interests(user_id,interest_id) VALUES (?,?)",ids,12,
                (ps,id)->{ps.setLong(1,actor.id());ps.setLong(2,id);});
        db.update("""
                INSERT INTO user_interest_state(user_id,version,updated_at,first_nonempty_at)
                VALUES (?,1,UTC_TIMESTAMP(6),IF(?,UTC_TIMESTAMP(6),NULL))
                ON DUPLICATE KEY UPDATE version=version+1,updated_at=UTC_TIMESTAMP(6),
                    first_nonempty_at=COALESCE(first_nonempty_at,IF(?,UTC_TIMESTAMP(6),NULL))
                """,actor.id(),!ids.isEmpty(),!ids.isEmpty());
        return interests(actor);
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
    private static Calendar utc() {return Calendar.getInstance(TimeZone.getTimeZone("UTC"));}
}
