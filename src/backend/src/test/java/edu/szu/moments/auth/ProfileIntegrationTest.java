package edu.szu.moments.auth;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.RestClient;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT,properties={"moments.auth.requests-per-second=1000","moments.auth.burst=1000"})
class ProfileIntegrationTest {
    @Autowired TestRestTemplate http;
    @Autowired JdbcTemplate db;
    @Autowired ProfileService profiles;
    record User(long id,String account,String token){UserProfile profile(){return new UserProfile(id,account,account,"USER");}}
    @Test void renameAllowsDuplicatesUnicodeAndRejectsBadNames() {
        var a=user();var b=user();
        for(var u:List.of(a,b)) {
            assertThat(rename(u,"  同名🌸  ",200).path("nickname").asText()).isEqualTo("同名🌸");
            assertThat(call(HttpMethod.GET,"/users/me",u,null,200).path("nickname").asText()).isEqualTo("同名🌸");
        }
        for(String name:List.of(" ","x".repeat(33),"bad\nname","代写服务","a\u202Eb")) rename(a,name,400);
        rename(null,"名字",401);
    }
    @Test void publicProfileHidesAccountAndDisabledUsers() {
        var a=user();var result=call(HttpMethod.GET,"/users/"+a.id()+"/profile",null,null,200);
        assertThat(result.has("account")).isFalse();assertThat(result.has("role")).isFalse();assertThat(result.has("passwordHash")).isFalse();
        db.update("UPDATE users SET status='DISABLED',token_version=token_version+1 WHERE id=?",a.id());
        call(HttpMethod.GET,"/users/"+a.id()+"/profile",null,null,404);rename(a,"更名",401);
    }
    @Test void avatarUploadsAreIndependentOfPostsReplaceAndRejectForgedFiles() throws Exception {
        var a=user();var b=user();
        String first=upload(a,png(320,180),200).path("avatarUrl").asText();
        assertThat(first).startsWith("/api/v1/avatars/");
        var bytes=http.getForEntity(first,byte[].class);assertThat(bytes.getStatusCode()).isEqualTo(HttpStatus.OK);
        var decoded=ImageIO.read(new java.io.ByteArrayInputStream(bytes.getBody()));assertThat(decoded.getWidth()).isEqualTo(256);assertThat(decoded.getHeight()).isEqualTo(256);
        assertThat(call(HttpMethod.GET,"/users/me",a,null,200).path("avatarUrl").asText()).isEqualTo(first);
        assertThat(call(HttpMethod.GET,"/users/me",b,null,200).path("avatarUrl").isNull()).isTrue();
        upload(a,"fake image".getBytes(),400);upload(a,new byte[2*1024*1024+1],400);
        String second=upload(a,png(64,64),200).path("avatarUrl").asText();assertThat(second).isNotEqualTo(first);
        assertThat(http.getForEntity(first,String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET,"/users/"+a.id()+"/profile",null,null,200).path("avatarUrl").asText()).isEqualTo(second);
        db.update("UPDATE users SET status='DISABLED',token_version=token_version+1 WHERE id=?",a.id());
        assertThat(http.getForEntity(second,String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
    @Test void updatedAuthorNameAndAvatarAppearInPostAndComment() throws Exception {
        var a=user();var b=user();
        long id=call(HttpMethod.POST,"/posts",a,Map.of("text","资料一致性"),200).path("id").asLong();
        call(HttpMethod.POST,"/posts/"+id+"/comments",b,Map.of("content","评论测试"),200);
        String avatar=upload(a,png(32,32),200).path("avatarUrl").asText();rename(a,"新作者",200);rename(b,"新评论者",200);
        var post=call(HttpMethod.GET,"/posts/"+id,null,null,200);
        assertThat(post.path("author").path("nickname").asText()).isEqualTo("新作者");assertThat(post.path("author").path("avatarUrl").asText()).isEqualTo(avatar);
        assertThat(call(HttpMethod.GET,"/posts/"+id+"/comments?page=1&pageSize=5",null,null,200).path("items").get(0).path("author").path("nickname").asText()).isEqualTo("新评论者");
    }
    @Test void parallelRenamesDoNotModifyOtherAccounts()throws Exception {
        var a=user();var b=user();
        try(var pool=Executors.newFixedThreadPool(8)){
            var jobs=new ArrayList<Future<?>>();
            for(int i=0;i<32;i++){String name="昵称"+i;jobs.add(pool.submit(()->profiles.rename(a.profile(),0,name)));}
            for(var job:jobs)job.get(20,TimeUnit.SECONDS);
        }
        assertThat(call(HttpMethod.GET,"/users/me",a,null,200).path("nickname").asText()).startsWith("昵称");
        assertThat(call(HttpMethod.GET,"/users/me",b,null,200).path("nickname").asText()).isEqualTo(b.account());
        db.update("UPDATE users SET token_version=1 WHERE id=?",a.id());
        assertThatThrownBy(()->profiles.rename(a.profile(),0,"旧会话")).isInstanceOf(edu.szu.moments.api.ApiFailure.class);
    }
    @Test void parallelProfileHttpReadsKeepAccountAndAuthorIdentity()throws Exception {
        var owners=List.of(user(),user(),user(),user());
        var durations=new ArrayList<Long>();long started=System.nanoTime();
        try(var pool=Executors.newFixedThreadPool(32)) {
            var gate=new CountDownLatch(1);var jobs=new ArrayList<Future<Long>>();
            for(int i=0;i<1000;i++) {
                var u=owners.get(i%owners.size());
                jobs.add(pool.submit(()->{gate.await();long begin=System.nanoTime();
                    var me=call(HttpMethod.GET,"/users/me",u,null,200);
                    assertThat(me.path("id").asLong()).isEqualTo(u.id());assertThat(me.path("account").asText()).isEqualTo(u.account());
                    var author=call(HttpMethod.GET,"/users/"+u.id()+"/profile",null,null,200);
                    assertThat(author.path("id").asLong()).isEqualTo(u.id());assertThat(author.has("account")).isFalse();
                    return System.nanoTime()-begin;}));
            }
            gate.countDown();for(var job:jobs)durations.add(job.get(60,TimeUnit.SECONDS));
        }
        durations.sort(Long::compare);
        System.out.printf("M01 profile HTTP: workflows=1000 requests=2000 workers=32 success=2000 wrongUser=0 retries=0 workflowP95Ms=%.3f elapsedMs=%.3f%n",durations.get(949)/1e6,(System.nanoTime()-started)/1e6);
    }
    private JsonNode rename(User u,String name,int status) {
        // JDK request factory supports PATCH without adding an HTTP client dependency.
        var client=RestClient.builder().requestFactory(new org.springframework.http.client.JdkClientHttpRequestFactory()).build();
        var request=client.patch().uri(http.getRootUri()+"/api/v1/users/me/profile").contentType(MediaType.APPLICATION_JSON);
        if(u!=null)request.header("Authorization","Bearer "+u.token());
        return request.body(Map.of("nickname",name)).exchange((req,res)->{assertThat(res.getStatusCode().value()).isEqualTo(status);return new com.fasterxml.jackson.databind.ObjectMapper().readTree(res.getBody()).path("data");});
    }
    private JsonNode upload(User u,byte[] bytes,int status){
        var parts=new LinkedMultiValueMap<String,Object>();parts.add("file",new ByteArrayResource(bytes){public String getFilename(){return "avatar.png";}});
        var headers=new HttpHeaders();headers.setBearerAuth(u.token());headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        var result=http.postForEntity("/api/v1/users/me/avatar",new HttpEntity<>(parts,headers),JsonNode.class);
        assertThat(result.getStatusCode().value()).as(result.toString()).isEqualTo(status);return result.getBody().path("data");
    }
    private byte[] png(int w,int h)throws Exception{var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB),"PNG",out);return out.toByteArray();}
    private User user(){String name="p_"+UUID.randomUUID().toString().replace("-","").substring(0,18);long id=call(HttpMethod.POST,"/auth/register",null,Map.of("account",name,"password","Test-password-2026","nickname",name),201).path("id").asLong();String token=call(HttpMethod.POST,"/auth/login",null,Map.of("account",name,"password","Test-password-2026"),200).path("accessToken").asText();return new User(id,name,token);}
    private JsonNode call(HttpMethod method,String path,User u,Object body,int status){var h=new HttpHeaders();h.setContentType(MediaType.APPLICATION_JSON);if(u!=null)h.setBearerAuth(u.token());var res=http.exchange("/api/v1"+path,method,new HttpEntity<>(body,h),JsonNode.class);assertThat(res.getStatusCode().value()).as(res.toString()).isEqualTo(status);return res.getBody().path("data");}
}
