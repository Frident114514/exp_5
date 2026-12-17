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
    record Item(UserProfile user,int mutualFriendCount,double tagSimilarity,double interestSimilarity,List<String> reasons) {}
    record Result(LocalDate weekStart,Instant generatedAt,List<Item> items,boolean exhausted,String message) {
        Result(LocalDate w,Instant g,List<Item> i){this(w,g,i,false,null);}
    }
    record Score(long id,int mutual,double similarity,double interestSimilarity) {}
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
        if(!exists(actor.id(),week) || needsInterestInitialization(actor.id(),week) || needsRefill(actor.id(),week)) {
            if(!generation.tryAcquire()) throw new ApiFailure(HttpStatus.SERVICE_UNAVAILABLE,"SERVICE_BUSY","推荐生成繁忙，请稍后重试");
            try {
                tx.executeWithoutResult(s->{
                    // A database row lock serializes first generation across instances, and guards stale credentials.
                    interests.lock(actor,version);
                    if(interests.settings(actor).receiveRecommendations()) {
                        if(!exists(actor.id(),week) || needsInterestInitialization(actor.id(),week)) generate(actor.id(),week,now);
                        refill(actor.id(),week);
                    }
                });
            } finally {generation.release();}
        }
        var times=db.query("SELECT generated_at FROM friend_recommendation_batches WHERE user_id=? AND week_start=?",
                (rs,n)->rs.getTimestamp(1,utc()).toInstant(),actor.id(),java.sql.Date.valueOf(week));
        if(times.isEmpty()) return new Result(week,null,List.of());
        String sql="SELECT u.id,u.account,u.nickname,r.mutual_count,r.tag_similarity,r.interest_similarity,u.avatar_key FROM friend_recommendations r "
                +"JOIN users u ON u.id=r.candidate_id JOIN users caller ON caller.id=r.user_id "
                +"LEFT JOIN recommendation_settings cs ON cs.user_id=u.id LEFT JOIN recommendation_settings mine ON mine.user_id=r.user_id "
                +"WHERE r.user_id=? AND r.week_start=? AND EXISTS(SELECT 1 FROM friend_recommendation_pool rp WHERE rp.user_id=r.user_id AND rp.week_start=r.week_start AND rp.candidate_id=r.candidate_id AND rp.state='SHOWN') AND caller.status='ACTIVE' AND caller.token_version=? "
                +"AND COALESCE(mine.receive_recommendations,TRUE)=TRUE AND "+eligible("u","r.user_id")
                +" ORDER BY r.rank_no LIMIT 5";
        var items=db.query(sql,(rs,n)->{
            int mutual=rs.getInt(4);double similarity=rs.getDouble(5);var reasons=new ArrayList<String>();
            if(mutual>0) reasons.add("有"+mutual+"位共同好友");
            if(similarity>0) reasons.add("近期发布内容的标签相似");
            double interestSimilarity=rs.getDouble(6);
            if(interestSimilarity>0) reasons.add("与你有共同兴趣");
            return new Item(new UserProfile(rs.getLong(1),rs.getString(2),rs.getString(3),"USER",UserProfile.avatarUrl(rs.getString(7))),
                    mutual,similarity,interestSimilarity,reasons);
        },actor.id(),java.sql.Date.valueOf(week),version);
        boolean exhausted=items.isEmpty() && Boolean.TRUE.equals(db.queryForObject(
                "SELECT COUNT(*)>0 AND SUM(state='REJECTED')=COUNT(*) FROM friend_recommendation_pool WHERE user_id=? AND week_start=? AND state IN ('SHOWN','REJECTED')",
                Boolean.class,actor.id(),java.sql.Date.valueOf(week)));
        return new Result(week,times.getFirst(),items,exhausted,exhausted?"本周推荐已处理完，可在设置中关闭好友推荐":null);
    }
    private boolean exists(long user,LocalDate week) {
        return db.queryForObject("SELECT EXISTS(SELECT 1 FROM friend_recommendation_batches WHERE user_id=? AND week_start=?)",
                Boolean.class,user,java.sql.Date.valueOf(week));
    }
    private boolean needsInterestInitialization(long user,LocalDate week) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM friend_recommendation_batches b
                JOIN user_interest_state s ON s.user_id=b.user_id
                WHERE b.user_id=? AND b.week_start=? AND NOT b.interest_initialized
                  AND s.first_nonempty_at IS NOT NULL)
                """,Boolean.class,user,java.sql.Date.valueOf(week)));
    }
    private static String eligible(String u,String actor) {
        return u+".id<>"+actor+" AND "+u+".role='USER' AND "+u+".status='ACTIVE' AND COALESCE(cs.allow_being_recommended,TRUE)=TRUE "
                +"AND NOT EXISTS(SELECT 1 FROM friendships f WHERE f.user_low=LEAST("+u+".id,"+actor+") AND f.user_high=GREATEST("+u+".id,"+actor+")) "
                +"AND NOT EXISTS(SELECT 1 FROM friend_requests q WHERE q.user_low=LEAST("+u+".id,"+actor+") AND q.user_high=GREATEST("+u+".id,"+actor+") AND q.status='PENDING')";
    }
    private void generate(long user,LocalDate week,Instant now) {
        var rejected=db.query("""
                SELECT candidate_id,mutual_count,tag_similarity,interest_similarity
                FROM friend_recommendation_pool WHERE user_id=? AND week_start=? AND state='REJECTED'
                ORDER BY rank_no
                """,(rs,n)->new Score(rs.getLong(1),rs.getInt(2),rs.getDouble(3),rs.getDouble(4)),
                user,java.sql.Date.valueOf(week));
        var accepted=db.query("""
                SELECT candidate_id,mutual_count,tag_similarity,interest_similarity
                FROM friend_recommendation_pool WHERE user_id=? AND week_start=? AND state='ACCEPTED'
                ORDER BY rank_no
                """,(rs,n)->new Score(rs.getLong(1),rs.getInt(2),rs.getDouble(3),rs.getDouble(4)),
                user,java.sql.Date.valueOf(week));
        var retained=new ArrayList<>(rejected);retained.addAll(accepted);
        var candidates=new HashMap<Long,Integer>();
        String mutual="WITH mine AS (SELECT user_high id FROM friendships WHERE user_low=? UNION ALL SELECT user_low FROM friendships WHERE user_high=?), "
                +"links AS (SELECT f.user_high id,m.id friend FROM mine m JOIN friendships f ON f.user_low=m.id "
                +"UNION ALL SELECT f.user_low,m.id FROM mine m JOIN friendships f ON f.user_high=m.id) "
                +"SELECT u.id,COUNT(*) amount FROM links l JOIN users u ON u.id=l.id JOIN users m ON m.id=l.friend "
                +"LEFT JOIN recommendation_settings cs ON cs.user_id=u.id WHERE m.status='ACTIVE' AND "
                +eligible("u",Long.toString(user))+" GROUP BY u.id ORDER BY amount DESC,u.id LIMIT 500";
        db.query(mutual,(org.springframework.jdbc.core.RowCallbackHandler)rs->candidates.put(rs.getLong(1),rs.getInt(2)),user,user);
        // The interest reverse index supplies at most 500 candidates, including new users without posts.
        var interestScores=new HashMap<Long,Double>();
        int ownInterestCount=db.queryForObject("SELECT COUNT(*) FROM user_interests WHERE user_id=?",Integer.class,user);
        if(ownInterestCount>0) {
            db.query("""
                    SELECT u.id,COUNT(*) overlap_count,
                      (SELECT COUNT(*) FROM user_interests all_i WHERE all_i.user_id=u.id) total_count
                    FROM user_interests mine JOIN user_interests other ON other.interest_id=mine.interest_id
                    JOIN users u ON u.id=other.user_id
                    LEFT JOIN recommendation_settings cs ON cs.user_id=u.id
                    WHERE mine.user_id=? AND
                    """+eligible("u",Long.toString(user))+"""
                     GROUP BY u.id ORDER BY overlap_count DESC,u.id LIMIT 500
                    """,(org.springframework.jdbc.core.RowCallbackHandler)rs->{
                long id=rs.getLong(1),overlap=rs.getLong(2);
                candidates.putIfAbsent(id,0);
                interestScores.put(id,(double)overlap/(ownInterestCount+rs.getInt(3)-overlap));
            },user);
        }
        String start=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC).format(week.atStartOfDay(ZONE).toInstant());
        String end=java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC).format(now);
        String window="p.status='ACTIVE' AND p.created_at>=? AND p.created_at<? AND EXISTS(SELECT 1 FROM users pa WHERE pa.id=p.author_id AND pa.status='ACTIVE') "
                +"AND ((p.kind NOT IN ('HELP_WANTED','LOST_FOUND') AND NOT EXISTS(SELECT 1 FROM appointments a WHERE a.post_id=p.id)) "
                +"OR EXISTS(SELECT 1 FROM appointments a WHERE a.post_id=p.id AND a.visibility_status<>'HIDDEN' AND a.publish_at<=TIMESTAMP('"+end+"')))";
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
        var excluded=new HashSet<Long>();
        retained.forEach(score->excluded.add(score.id()));
        var rejectedIds=new HashSet<Long>();rejected.forEach(score->rejectedIds.add(score.id()));
        candidates.forEach((id,count)->{if(!excluded.contains(id))scores.add(new Score(id,count,
                similarities.getOrDefault(id,0.0),interestScores.getOrDefault(id,0.0)));});
        scores.sort(Comparator.comparingInt(Score::mutual).reversed()
                .thenComparing(Comparator.comparingDouble((Score score)->Math.max(score.similarity(),score.interestSimilarity())).reversed())
                .thenComparingLong(Score::id));
        var bounded=scores.stream().limit(1000-retained.size()).toList();
        int shownLimit=Math.max(0,5-rejected.size());
        // This is the one permitted first-interest rebuild. Keep rejections and their occupied slots.
        db.update("DELETE FROM friend_recommendations WHERE user_id=? AND week_start=?",user,java.sql.Date.valueOf(week));
        db.update("DELETE FROM friend_recommendation_pool WHERE user_id=? AND week_start=?",user,java.sql.Date.valueOf(week));
        db.update("DELETE FROM friend_recommendation_batches WHERE user_id=? AND week_start=?",user,java.sql.Date.valueOf(week));
        boolean initialized=Boolean.TRUE.equals(db.queryForObject(
                "SELECT EXISTS(SELECT 1 FROM user_interest_state WHERE user_id=? AND first_nonempty_at IS NOT NULL)",Boolean.class,user));
        db.update(c->{var ps=c.prepareStatement("INSERT INTO friend_recommendation_batches(user_id,week_start,generated_at,interest_initialized) VALUES (?,?,?,?)");
            ps.setLong(1,user);ps.setDate(2,java.sql.Date.valueOf(week));ps.setTimestamp(3,Timestamp.from(now),utc());ps.setBoolean(4,initialized);return ps;});
        var all=new ArrayList<>(retained); all.addAll(bounded);
        var rankCounter=new java.util.concurrent.atomic.AtomicInteger();
        db.batchUpdate("INSERT INTO friend_recommendation_pool(user_id,week_start,candidate_id,rank_no,mutual_count,tag_similarity,state,interest_similarity) VALUES (?,?,?,?,?,?,?,?)",
                all,100,(ps,score)->{ps.setLong(1,user);ps.setDate(2,java.sql.Date.valueOf(week));ps.setLong(3,score.id());
                    int rank=rankCounter.incrementAndGet(); ps.setInt(4,rank);ps.setInt(5,score.mutual());ps.setDouble(6,score.similarity());
                    ps.setString(7,rejectedIds.contains(score.id())?"REJECTED":excluded.contains(score.id())?"ACCEPTED":
                            rank-retained.size()<=shownLimit?"SHOWN":"WAITING");
                    ps.setDouble(8,score.interestSimilarity());});
        int rank=0;
        for(var score:bounded.stream().limit(shownLimit).toList()) db.update("INSERT INTO friend_recommendations(user_id,week_start,candidate_id,rank_no,mutual_count,tag_similarity,interest_similarity) VALUES (?,?,?,?,?,?,?)",
                user,java.sql.Date.valueOf(week),score.id(),++rank,score.mutual(),score.similarity(),score.interestSimilarity());
    }
    private boolean needsRefill(long user,LocalDate week) {
        return Boolean.TRUE.equals(db.queryForObject("SELECT EXISTS(SELECT 1 FROM friend_recommendations r JOIN friend_recommendation_pool p ON p.user_id=r.user_id AND p.week_start=r.week_start AND p.candidate_id=r.candidate_id JOIN friendships f ON f.user_low=LEAST(r.user_id,r.candidate_id) AND f.user_high=GREATEST(r.user_id,r.candidate_id) WHERE r.user_id=? AND r.week_start=? AND p.state='SHOWN')",Boolean.class,user,java.sql.Date.valueOf(week)));
    }
    /** Lazy replacement after a confirmed friendship; rejection never creates a vacancy. */
    private void refill(long user,LocalDate week) {
        var accepted=db.queryForList("SELECT r.rank_no FROM friend_recommendations r JOIN friend_recommendation_pool p ON p.user_id=r.user_id AND p.week_start=r.week_start AND p.candidate_id=r.candidate_id JOIN friendships f ON f.user_low=LEAST(r.user_id,r.candidate_id) AND f.user_high=GREATEST(r.user_id,r.candidate_id) WHERE r.user_id=? AND r.week_start=? AND p.state='SHOWN' ORDER BY r.rank_no",Integer.class,user,java.sql.Date.valueOf(week));
        for(int slot:accepted) {
            db.update("UPDATE friend_recommendation_pool p JOIN friend_recommendations r ON p.user_id=r.user_id AND p.week_start=r.week_start AND p.candidate_id=r.candidate_id SET p.state='ACCEPTED' WHERE r.user_id=? AND r.week_start=? AND r.rank_no=?",user,java.sql.Date.valueOf(week),slot);
            var next=db.query("SELECT p.candidate_id,p.mutual_count,p.tag_similarity,p.interest_similarity FROM friend_recommendation_pool p JOIN users u ON u.id=p.candidate_id LEFT JOIN recommendation_settings cs ON cs.user_id=u.id WHERE p.user_id=? AND p.week_start=? AND p.state='WAITING' AND "+eligible("u","p.user_id")+" ORDER BY p.rank_no LIMIT 1",
                    (rs,n)->new Score(rs.getLong(1),rs.getInt(2),rs.getDouble(3),rs.getDouble(4)),user,java.sql.Date.valueOf(week));
            if(!next.isEmpty()) {
                var c=next.getFirst();
                db.update("UPDATE friend_recommendations SET candidate_id=?,mutual_count=?,tag_similarity=?,interest_similarity=? WHERE user_id=? AND week_start=? AND rank_no=?",c.id(),c.mutual(),c.similarity(),c.interestSimilarity(),user,java.sql.Date.valueOf(week),slot);
                db.update("UPDATE friend_recommendation_pool SET state='SHOWN' WHERE user_id=? AND week_start=? AND candidate_id=?",user,java.sql.Date.valueOf(week),c.id());
            }
        }
    }
    void reject(UserProfile actor,int version,long candidate) {
        InterestService.ordinary(actor);
        if(candidate<1) throw InterestService.invalid();
        LocalDate week=Instant.now().atZone(ZONE).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        tx.executeWithoutResult(s->{
            interests.lock(actor,version);
            int changed=db.update("UPDATE friend_recommendation_pool SET state='REJECTED' WHERE user_id=? AND week_start=? AND candidate_id=? AND state IN ('SHOWN','REJECTED')",actor.id(),java.sql.Date.valueOf(week),candidate);
            if(changed==0) throw new ApiFailure(HttpStatus.NOT_FOUND,"NOT_FOUND","本周没有此推荐");
        });
    }
    private static Calendar utc() {return Calendar.getInstance(TimeZone.getTimeZone("UTC"));}
}
