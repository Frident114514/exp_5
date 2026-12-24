package edu.szu.moments.auth;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static org.assertj.core.api.Assertions.*;
@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"moments.auth.requests-per-second=1000","moments.auth.burst=1000"})
class InterestRecommendationIntegrationTest {
 record User(long id,String account,String token){UserProfile profile(){return new UserProfile(id,account,account,"USER");}}
 @Autowired TestRestTemplate http; @Autowired JdbcTemplate db; @Autowired AuthService auth;
 @Autowired InterestService interests; @Autowired FriendRecommendationService recommendations;
 @Test void firstInterestSaveRefreshesAnExistingEmptyBatchAndPublishesRevision(){
  var a=user();var b=user();interests.replace(b.profile(),0,List.of(40L));
  assertThat(items(a).size()).isZero();
  var saved=ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(40)),200);
  assertThat(saved.path("version").asLong()).isEqualTo(1);
  assertThat(saved.path("updatedAt").isTextual()).isTrue();
  assertThat(saved.path("firstNonemptyAt").isTextual()).isTrue();
  var result=items(a);
  assertThat(result).noneMatch(row->row.path("user").path("id").asLong()==a.id());
  assertThat(result).anySatisfy(row->{
   assertThat(row.path("user").path("id").asLong()).isEqualTo(b.id());
   assertThat(row.path("interestSimilarity").asDouble()).isEqualTo(1);
   assertThat(row.path("reasons").toString()).contains("共同兴趣");
  });
  var generated=ok("GET","/friends/recommendations",a,null,200);
  var unchanged=ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(40)),200);
  assertThat(unchanged).isEqualTo(saved);
  var edited=ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(39)),200);
  assertThat(edited.path("version").asLong()).isEqualTo(2);
  assertThat(edited.path("firstNonemptyAt")).isEqualTo(saved.path("firstNonemptyAt"));
  assertThat(ok("GET","/friends/recommendations",a,null,200)).isEqualTo(generated);
  ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(999)),400);
  assertThat(ok("GET","/users/me/interests",a,null,200)).isEqualTo(edited);
 }
 @Test void firstInterestRebuildKeepsRejectedCandidatesAndDoesNotRefillTheirSlots(){
  var a=user();var middle=user();link(a,middle);for(int i=0;i<7;i++)link(middle,user());
  var initial=items(a);long rejected=initial.get(0).path("user").path("id").asLong();
  ok("DELETE","/friends/recommendations/"+rejected,a,null,200);
  ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(38)),200);
  var after=items(a);assertThat(after.size()).isEqualTo(4);
  for(var row:after)assertThat(row.path("user").path("id").asLong()).isNotEqualTo(rejected);
  ok("DELETE","/friends/recommendations/"+rejected,a,null,200);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_pool WHERE user_id=? AND candidate_id=? AND state='REJECTED'",Long.class,a.id(),rejected)).isEqualTo(1);
 }
 @Test void firstInterestWhileDisabledDoesNotGenerateUntilEnabled(){
  var a=user();var b=user();interests.replace(b.profile(),0,List.of(37L));
  items(a);configure(a,false,true);
  interests.replace(a.profile(),0,List.of(37L));
  assertThat(items(a).size()).isZero();
  assertThat(db.queryForObject("SELECT interest_initialized FROM friend_recommendation_batches WHERE user_id=?",Boolean.class,a.id())).isFalse();
  configure(a,true,true);
  assertThat(items(a)).anySatisfy(row->assertThat(row.path("user").path("id").asLong()).isEqualTo(b.id()));
  assertThat(db.queryForObject("SELECT interest_initialized FROM friend_recommendation_batches WHERE user_id=?",Boolean.class,a.id())).isTrue();
 }
 @Test void firstInterestRebuildRetainsAcceptedHistoryEvenAfterUnfriending(){
  var a=user();var middle=user();link(a,middle);for(int i=0;i<7;i++)link(middle,user());
  long accepted=items(a).get(0).path("user").path("id").asLong();
  link(a,new User(accepted,"unused","unused"));items(a);
  ok("DELETE","/friends/"+accepted,a,null,200);
  interests.replace(a.profile(),0,List.of(33L));
  for(var row:items(a))assertThat(row.path("user").path("id").asLong()).isNotEqualTo(accepted);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_pool WHERE user_id=? AND candidate_id=? AND state='ACCEPTED'",Long.class,a.id(),accepted)).isEqualTo(1);
 }
 @Test void newInterestCandidatesRespectExclusionsAndAllRejectedRemainExhausted(){
  var a=user();var valid=user();var friend=user();var pending=user();var disabled=user();var hidden=user();
  for(var u:List.of(valid,friend,pending,disabled,hidden))interests.replace(u.profile(),0,List.of(35L));
  link(a,friend);ok("POST","/friend-requests",a,Map.of("userId",pending.id()),201);
  db.update("UPDATE users SET status='DISABLED',token_version=1 WHERE id=?",disabled.id());
  configure(hidden,true,false);interests.replace(a.profile(),0,List.of(35L));
  var initial=items(a);assertThat(initial.size()).isEqualTo(1);
  assertThat(initial.get(0).path("user").path("id").asLong()).isEqualTo(valid.id());
  ok("DELETE","/friends/recommendations/"+valid.id(),a,null,200);
  interests.replace(a.profile(),0,List.of(34L));
  var result=ok("GET","/friends/recommendations",a,null,200);
  assertThat(result.path("items").size()).isZero();assertThat(result.path("exhausted").asBoolean()).isTrue();
 }
 @Test void concurrentFirstSaveAndReadsInitializeOnceAndDoNotExposeOtherUsers()throws Exception{
  var a=user();var b=user();interests.replace(b.profile(),0,List.of(36L));items(a);
  try(var pool=Executors.newFixedThreadPool(4)){
   var gate=new CountDownLatch(1);var jobs=new ArrayList<Future<?>>();
   jobs.add(pool.submit(()->{gate.await();return interests.replace(a.profile(),0,List.of(36L));}));
   for(int i=0;i<3;i++)jobs.add(pool.submit(()->{gate.await();return recommendations.getAt(a.profile(),0,Instant.now());}));
   gate.countDown();for(var job:jobs)job.get(30,TimeUnit.SECONDS);
  }
  var result=items(a);
  assertThat(result).anySatisfy(row->assertThat(row.path("user").path("id").asLong()).isEqualTo(b.id()));
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_batches WHERE user_id=?",Long.class,a.id())).isEqualTo(1);
  assertThat(interests.interests(a.profile()).version()).isEqualTo(1);
  assertThat(interests.interests(b.profile()).tagIds()).isEqualTo(List.of(36L));
 }
 @Test void catalogReplacementValidationDefaultsAndPermissions(){
  var a=user(); assertThat(ok("GET","/interests",a,null,200).path("items").size()).isEqualTo(40);
  assertThat(ok("GET","/users/me/interests",a,null,200).path("tagIds").size()).isZero();
  ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of(1,8,29)),200);
  assertThat(ok("GET","/users/me/interests",a,null,200).path("tagIds").toString()).isEqualTo("[1,8,29]");
  for(Object ids:List.of(List.of(1,1),List.of(999),List.of("1"),List.of(1.2),java.util.stream.IntStream.rangeClosed(1,13).boxed().toList())) ok("PUT","/users/me/interests",a,Map.of("tagIds",ids),400);
  ok("PUT","/users/me/interests",a,Map.of(),400);
  assertThat(ok("GET","/users/me/interests",a,null,200).path("tagIds").size()).isEqualTo(3);
  ok("PUT","/users/me/interests",a,Map.of("tagIds",List.of()),200);
  var settings=ok("GET","/users/me/recommendation-settings",a,null,200);
  assertThat(settings.path("receiveRecommendations").asBoolean()).isTrue();assertThat(settings.path("allowBeingRecommended").asBoolean()).isTrue();
  ok("PUT","/users/me/recommendation-settings",a,Map.of("receiveRecommendations",false),400);
  ok("PUT","/users/me/recommendation-settings",a,Map.of("receiveRecommendations","false","allowBeingRecommended",true),400);
  ok("GET","/interests",null,null,401);
  String name="ad_"+UUID.randomUUID().toString().replace("-","").substring(0,14);auth.initializeAdmin(name,"Test-password-2026","管理员");
  var admin=login(db.queryForObject("SELECT id FROM users WHERE account=?",Long.class,name),name);
  for(String path:List.of("/interests","/users/me/interests","/users/me/recommendation-settings","/friends/recommendations","/users/"+a.id()+"/relationship"))ok("GET",path,admin,null,403);
 }
 @Test void rankCommonFriendsBeforeTagsFreezeWeekAndRollover(){
  var a=user();var m=user();var b=user();var c=user();var d=user();link(a,m);link(m,b);
  String tag="t"+a.id();post(a,tag);post(c,tag);post(b,"x"+a.id());
  var first=ok("GET","/friends/recommendations",a,null,200);var rows=first.path("items");
  assertThat(rows.size()).isEqualTo(2);assertThat(rows.get(0).path("user").path("id").asLong()).isEqualTo(b.id());
  assertThat(rows.get(0).path("mutualFriendCount").asInt()).isEqualTo(1);assertThat(rows.get(1).path("tagSimilarity").asDouble()).isEqualTo(1);
  link(m,d);assertThat(ok("GET","/friends/recommendations",a,null,200)).isEqualTo(first);
  var next=recommendations.getAt(a.profile(),0,Instant.now().plus(Duration.ofDays(7)));
  assertThat(next.items()).extracting(i->i.user().id()).contains(d.id());
  assertThat(next.weekStart()).isEqualTo(LocalDate.parse(first.path("weekStart").asText()).plusWeeks(1));
 }
 @Test void switchesPendingAndFriendExclusionsAreImmediate(){
  var a=user();var m=user();var b=user();link(a,m);link(m,b);assertThat(items(a).size()).isEqualTo(1);
  configure(b,true,false);assertThat(items(a).size()).isZero();configure(b,false,true);assertThat(items(a).size()).isEqualTo(1);
  configure(a,false,true);assertThat(items(a).size()).isZero();configure(a,true,true);assertThat(items(a).size()).isEqualTo(1);
  long id=ok("POST","/friend-requests",a,Map.of("userId",b.id()),201).path("id").asLong();assertThat(items(a).size()).isZero();
  ok("PUT","/friend-requests/"+id,b,Map.of("action","ACCEPT"),200);assertThat(items(a).size()).isZero();
 }
 @Test void disabledHiddenPendingAndStaleTokenExcluded(){
  var a=user();var m=user();var b=user();var c=user();var d=user();link(a,m);link(m,b);link(m,c);link(m,d);
  db.update("UPDATE users SET status='DISABLED',token_version=1 WHERE id=?",b.id());configure(c,true,false);
  ok("POST","/friend-requests",d,Map.of("userId",a.id()),201);assertThat(items(a).size()).isZero();
  var fresh=user();var e=user();link(fresh,m);link(m,e);items(fresh);
  db.update("UPDATE users SET status='DISABLED',token_version=1 WHERE id=?",e.id());
  for(var row:items(fresh))assertThat(row.path("user").path("id").asLong()).isNotEqualTo(e.id());
  db.update("UPDATE users SET token_version=1 WHERE id=?",a.id());
  assertThatThrownBy(()->interests.replace(a.profile(),0,List.of(1L))).isInstanceOf(edu.szu.moments.api.ApiFailure.class);
  ok("GET","/friends/recommendations",a,null,401);
 }
 @Test void noSignalEmptyAndMaximumFive(){
  var a=user();assertThat(items(a).size()).isZero();assertThat(items(a).size()).isZero();
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_batches WHERE user_id=?",Long.class,a.id())).isEqualTo(1);
  var owner=user();var m=user();link(owner,m);for(int i=0;i<7;i++)link(m,user());assertThat(items(owner).size()).isEqualTo(5);
 }
 @Test void concurrentFirstGenerationAndAtomicInterestReplacement()throws Exception{
  var a=user();var m=user();var b=user();link(a,m);link(m,b);var now=Instant.now();
  try(var pool=Executors.newFixedThreadPool(2)){
   var gate=new CountDownLatch(1);var x=pool.submit(()->{gate.await();return recommendations.getAt(a.profile(),0,now);});var y=pool.submit(()->{gate.await();return recommendations.getAt(a.profile(),0,now);});gate.countDown();
   assertThat(x.get(20,TimeUnit.SECONDS)).isEqualTo(y.get(20,TimeUnit.SECONDS));
   var write=new CountDownLatch(1);var one=pool.submit(()->{write.await();return interests.replace(a.profile(),0,List.of(1L,2L));});var two=pool.submit(()->{write.await();return interests.replace(a.profile(),0,List.of(3L,4L));});write.countDown();one.get(10,TimeUnit.SECONDS);two.get(10,TimeUnit.SECONDS);
  }
  assertThat(interests.interests(a.profile()).tagIds()).isIn(List.of(1L,2L),List.of(3L,4L));
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_batches WHERE user_id=?",Long.class,a.id())).isEqualTo(1);
 }
 @Test void parallelHttpReadsNeverMixUsersAndNeverRetry()throws Exception{
  var owners=new ArrayList<User>();var targets=new HashMap<Long,Long>();
  for(int i=0;i<4;i++){var a=user();var m=user();var b=user();link(a,m);link(m,b);items(a);owners.add(a);targets.put(a.id(),b.id());}
  var durations=new ArrayList<Long>();long start=System.nanoTime();
  try(var pool=Executors.newFixedThreadPool(32)){
   var gate=new CountDownLatch(1);var jobs=new ArrayList<Future<Long>>();
   for(int i=0;i<256;i++){var a=owners.get(i%4);jobs.add(pool.submit(()->{gate.await();long begin=System.nanoTime();var body=items(a);assertThat(body.size()).isEqualTo(1);assertThat(body.get(0).path("user").path("id").asLong()).isEqualTo(targets.get(a.id()));return System.nanoTime()-begin;}));}
   gate.countDown();for(var job:jobs)durations.add(job.get(30,TimeUnit.SECONDS));
  }
  durations.sort(Long::compare);System.out.printf("M01 recommendation HTTP: requests=256 workers=32 success=256 wrongUser=0 retries=0 p95Ms=%.3f elapsedMs=%.3f%n",durations.get(243)/1e6,(System.nanoTime()-start)/1e6);
  for(var a:owners)assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_batches WHERE user_id=?",Long.class,a.id())).isEqualTo(1);
 }
 @Test void rejectingIsIdempotentDoesNotRefillAndAllRejectedExplain(){
  var a=user();var middle=user();link(a,middle);for(int i=0;i<7;i++)link(middle,user());
  var initial=items(a);assertThat(initial.size()).isEqualTo(5);
  for(var row:initial){long id=row.path("user").path("id").asLong();ok("DELETE","/friends/recommendations/"+id,a,null,200);ok("DELETE","/friends/recommendations/"+id,a,null,200);}
  var result=ok("GET","/friends/recommendations",a,null,200);
  assertThat(result.path("items").size()).isZero();assertThat(result.path("exhausted").asBoolean()).isTrue();
  assertThat(result.path("message").asText()).contains("关闭好友推荐");
  assertThat(interests.settings(a.profile()).receiveRecommendations()).isTrue();
  var other=user();ok("DELETE","/friends/recommendations/"+initial.get(0).path("user").path("id").asLong(),other,null,404);
 }
 @Test void acceptanceRefillsOnceEvenWithConcurrentRefresh()throws Exception{
  var a=user();var middle=user();link(a,middle);for(int i=0;i<8;i++)link(middle,user());
  var original=items(a);long accepted=original.get(0).path("user").path("id").asLong();
  link(a,new User(accepted,"unused","unused"));
  try(var pool=Executors.newFixedThreadPool(4)){
   var gate=new CountDownLatch(1);var jobs=new ArrayList<Future<FriendRecommendationService.Result>>();
   for(int i=0;i<4;i++)jobs.add(pool.submit(()->{gate.await();return recommendations.getAt(a.profile(),0,Instant.now());}));gate.countDown();
   for(var job:jobs){var result=job.get(30,TimeUnit.SECONDS);assertThat(result.items()).hasSize(5);assertThat(result.items()).extracting(x->x.user().id()).doesNotContain(accepted).doesNotHaveDuplicates();}
  }
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendation_pool WHERE user_id=? AND state='ACCEPTED'",Long.class,a.id())).isEqualTo(1);
  assertThat(db.queryForObject("SELECT COUNT(*) FROM friend_recommendations WHERE user_id=?",Long.class,a.id())).isEqualTo(5);
 }
 @Test void acceptingThenRejectingRemainingCandidatesShowsExhaustion(){
  var a=user();var middle=user();link(a,middle);for(int i=0;i<6;i++)link(middle,user());
  var initial=items(a);long accepted=initial.get(0).path("user").path("id").asLong();link(a,new User(accepted,"unused","unused"));
  var remaining=items(a);assertThat(remaining.size()).isEqualTo(5);
  for(var row:remaining)ok("DELETE","/friends/recommendations/"+row.path("user").path("id").asLong(),a,null,200);
  assertThat(ok("GET","/friends/recommendations",a,null,200).path("exhausted").asBoolean()).isTrue();
 }
 @Test void naturalWeekExcludesLastWeekAndScheduledTags(){
  var a=user();var b=user();String tag="week"+a.id();post(a,tag);post(b,tag);
  var monday=LocalDate.now(ZoneId.of("Asia/Shanghai")).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(ZoneId.of("Asia/Shanghai")).toInstant();
  db.update(c->{var ps=c.prepareStatement("UPDATE posts SET created_at=? WHERE author_id=?");ps.setTimestamp(1,java.sql.Timestamp.from(monday.minusSeconds(1)),Calendar.getInstance(TimeZone.getTimeZone("UTC")));ps.setLong(2,b.id());return ps;});
  assertThat(items(a).size()).isZero();
  var c=user();var d=user();String other="hidden"+c.id();post(c,other);post(d,other);
  db.update("UPDATE posts SET kind='HELP_WANTED' WHERE author_id=?",d.id());
  assertThat(items(c).size()).isZero();
 }
 private JsonNode items(User a){return ok("GET","/friends/recommendations",a,null,200).path("items");}
 private void configure(User a,boolean r,boolean b){ok("PUT","/users/me/recommendation-settings",a,Map.of("receiveRecommendations",r,"allowBeingRecommended",b),200);}
 private void link(User a,User b){db.update("INSERT INTO friendships VALUES (?,?,UTC_TIMESTAMP(6))",Math.min(a.id(),b.id()),Math.max(a.id(),b.id()));}
 private void post(User a,String tag){ok("POST","/posts",a,Map.of("text","推荐测试","tags",List.of(tag)),200);}
 private User user(){String name="i_"+UUID.randomUUID().toString().replace("-","").substring(0,18);long id=ok("POST","/auth/register",null,Map.of("account",name,"password","Test-password-2026","nickname",name),201).path("id").asLong();return login(id,name);}
 private User login(long id,String name){String token=ok("POST","/auth/login",null,Map.of("account",name,"password","Test-password-2026"),200).path("accessToken").asText();return new User(id,name,token);}
 private JsonNode ok(String method,String path,User user,Object body,int status){var h=new HttpHeaders();h.setContentType(MediaType.APPLICATION_JSON);if(user!=null)h.setBearerAuth(user.token());var r=http.exchange("/api/v1"+path,HttpMethod.valueOf(method),new HttpEntity<>(body,h),JsonNode.class);assertThat(r.getStatusCode().value()).as(r.toString()).isEqualTo(status);return r.getBody().path("data");}
}
