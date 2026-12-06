package edu.szu.moments.auth;

import edu.szu.moments.api.ApiFailure;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.concurrent.Semaphore;

@Service
class FriendRecommendationService {
    record Item(UserProfile user,int mutualFriendCount,double tagSimilarity,List<String> reasons) {}
    record Result(LocalDate weekStart,Instant generatedAt,List<Item> items) {}
    record Score(long id,int mutual,double similarity) {}
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    private final JdbcTemplate db;
    private final InterestService interests;
    private final TransactionTemplate tx;
    private final Semaphore generation=new Semaphore(4);
    FriendRecommendationService(JdbcTemplate jdbc,InterestService interests,PlatformTransactionManager manager) {
        this.db=new JdbcTemplate(Objects.requireNonNull(jdbc.getDataSource()));
        this.db.setQueryTimeout(5);
        this.interests=interests;
        this.tx=new TransactionTemplate(manager);
        tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        tx.setTimeout(15);
    }
    Result get(UserProfile actor,int version) {return getAt(actor,version,Instant.now());}
    Result getAt(UserProfile actor,int version,Instant now) {
        InterestService.ordinary(actor);
        LocalDate week=now.atZone(ZONE).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if(!interests.settings(actor).receiveRecommendations()) return new Result(week,null,List.of());
        if(!exists(actor.id(),week)) {
            if(!generation.tryAcquire()) throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_BUSY","推荐生成繁忙，请稍后重试");
            try {
                tx.executeWithoutResult(s->{
                    // A database row lock serializes first generation across instances, and guards stale credentials.
                    interests.lock(actor,version);
                    if(interests.settings(actor).receiveRecommendations() && !exists(actor.id(),week)) generate(actor.id(),week,now);
                });
            } finally {generation.release();}
        }
        var times=db.query("SELECT generated_at FROM friend_recommendation_batches WHERE user_id=? AND week_start=?",
                (rs,n)->rs.getTimestamp(1,utc()).toInstant(),actor.id(),java.sql.Date.valueOf(week));
        if(times.isEmpty()) return new Result(week,null,List.of());
        String sql="SELECT u.id,u.account,u.nickname,r.mutual_count,r.tag_similarity FROM friend_recommendations r "
                +"JOIN users u ON u.id=r.candidate_id JOIN users caller ON caller.id=r.user_id "
                +"LEFT JOIN recommendation_settings cs ON cs.user_id=u.id LEFT JOIN recommendation_settings mine ON mine.user_id=r.user_id "
                +"WHERE r.user_id=? AND r.week_start=? AND caller.status='ACTIVE' AND caller.token_version=? "
                +"AND COALESCE(mine.receive_recommendations,TRUE)=TRUE AND "+eligible("u","r.user_id")
                +" ORDER BY r.rank_no LIMIT 5";
        var items=db.query(sql,(rs,n)->{
            int mutual=rs.getInt(4);double similarity=rs.getDouble(5);var reasons=new ArrayList<String>();
            if(mutual>0) reasons.add("有"+mutual+"位共同好友");
            if(similarity>0) reasons.add("近期发布内容的标签相似");
            return new Item(new UserProfile(rs.getLong(1),rs.getString(2),rs.getString(3),"USER"),mutual,similarity,reasons);
        },actor.id(),java.sql.Date.valueOf(week),version);
        return new Result(week,times.getFirst(),items);
    }
    private boolean exists(long user,LocalDate week) {
        return db.queryForObject("SELECT EXISTS(SELECT 1 FROM friend_recommendation_batches WHERE user_id=? AND week_start=?)",
                Boolean.class,user,java.sql.Date.valueOf(week));
    }
    private static String eligible(String u,String actor) {
        return u+".id<>"+actor+" AND "+u+".role='USER' AND "+u+".status='ACTIVE' AND COALESCE(cs.allow_being_recommended,TRUE)=TRUE "
                +"AND NOT EXISTS(SELECT 1 FROM friendships f WHERE f.user_low=LEAST("+u+".id,"+actor+") AND f.user_high=GREATEST("+u+".id,"+actor+")) "
                +"AND NOT EXISTS(SELECT 1 FROM friend_requests q WHERE q.user_low=LEAST("+u+".id,"+actor+") AND q.user_high=GREATEST("+u+".id,"+actor+") AND q.status='PENDING')";
    }
    private void generate(long user,LocalDate week,Instant now) {
        var candidates=new HashMap<Long,Integer>();
        String mutual="WITH mine AS (SELECT user_high id FROM friendships WHERE user_low=? UNION ALL SELECT user_low FROM friendships WHERE user_high=?), "
                +"links AS (SELECT f.user_high id,m.id friend FROM mine m JOIN friendships f ON f.user_low=m.id "
                +"UNION ALL SELECT f.user_low,m.id FROM mine m JOIN friendships f ON f.user_high=m.id) "
                +"SELECT u.id,COUNT(*) amount FROM links l JOIN users u ON u.id=l.id JOIN users m ON m.id=l.friend "
                +"LEFT JOIN recommendation_settings cs ON cs.user_id=u.id WHERE m.status='ACTIVE' AND "
                +eligible("u",Long.toString(user))+" GROUP BY u.id ORDER BY amount DESC,u.id LIMIT 500";
        db.query(mutual,(org.springframework.jdbc.core.RowCallbackHandler)rs->candidates.put(rs.getLong(1),rs.getInt(2)),user,user);
        String start=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC).format(now.minus(Duration.ofDays(7)));
        String end=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC).format(now);
        String window="p.status='ACTIVE' AND p.created_at>=? AND p.created_at<?";
        Set<Long> own=new HashSet<>(db.queryForList("SELECT DISTINCT pt.tag_id FROM posts p JOIN post_tags pt ON pt.post_id=p.id WHERE p.author_id=? AND "+window+" ORDER BY pt.tag_id LIMIT 128",Long.class,user,start,end));
        if(!own.isEmpty()) {
            String placeholders=String.join(",",Collections.nCopies(own.size(),"?"));
            var args=new ArrayList<Object>();args.add(start);args.add(end);args.addAll(own);
            db.query("SELECT u.id,COUNT(DISTINCT pt.tag_id) amount FROM posts p JOIN post_tags pt ON pt.post_id=p.id "
                    +"JOIN users u ON u.id=p.author_id LEFT JOIN recommendation_settings cs ON cs.user_id=u.id WHERE "+window
                    +" AND pt.tag_id IN ("+placeholders+") AND "+eligible("u",Long.toString(user))
                    +" GROUP BY u.id ORDER BY amount DESC,u.id LIMIT 500",
                    (org.springframework.jdbc.core.RowCallbackHandler)rs->candidates.putIfAbsent(rs.getLong(1),0),args.toArray());
        }
        var similarities=new HashMap<Long,Double>();
        if(!own.isEmpty() && !candidates.isEmpty()) {
            var args=new ArrayList<Object>();args.addAll(own);args.add(start);args.add(end);args.addAll(candidates.keySet());
            db.query("SELECT p.author_id,COUNT(DISTINCT pt.tag_id) total,COUNT(DISTINCT CASE WHEN pt.tag_id IN ("
                    +String.join(",",Collections.nCopies(own.size(),"?"))+") THEN pt.tag_id END) overlap "
                    +"FROM posts p JOIN post_tags pt ON pt.post_id=p.id WHERE "+window
                    +" AND p.author_id IN ("+String.join(",",Collections.nCopies(candidates.size(),"?"))+") GROUP BY p.author_id",
                    (org.springframework.jdbc.core.RowCallbackHandler)rs->{
                        long intersection=rs.getLong(3),total=rs.getLong(2);
                        similarities.put(rs.getLong(1),intersection==0?0:(double)intersection/(own.size()+total-intersection));
                    },args.toArray());
        }
        var scores=new ArrayList<Score>();
        candidates.forEach((id,count)->scores.add(new Score(id,count,similarities.getOrDefault(id,0.0))));
        scores.sort(Comparator.comparingInt(Score::mutual).reversed().thenComparing(Comparator.comparingDouble(Score::similarity).reversed()).thenComparingLong(Score::id));
        db.update(c->{var ps=c.prepareStatement("INSERT INTO friend_recommendation_batches(user_id,week_start,generated_at) VALUES (?,?,?)");
            ps.setLong(1,user);ps.setDate(2,java.sql.Date.valueOf(week));ps.setTimestamp(3,Timestamp.from(now),utc());return ps;});
        int rank=0;
        for(var score:scores.stream().limit(5).toList()) db.update("INSERT INTO friend_recommendations(user_id,week_start,candidate_id,rank_no,mutual_count,tag_similarity) VALUES (?,?,?,?,?,?)",
                user,java.sql.Date.valueOf(week),score.id(),++rank,score.mutual(),score.similarity());
    }
    private static Calendar utc() {return Calendar.getInstance(TimeZone.getTimeZone("UTC"));}
}
