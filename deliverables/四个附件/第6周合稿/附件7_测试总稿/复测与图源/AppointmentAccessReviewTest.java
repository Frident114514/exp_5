package edu.szu.moments.appointments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import edu.szu.moments.api.M01Diagnostics;
import edu.szu.moments.auth.UserProfile;
import edu.szu.moments.appointments.AppointmentModels.*;
import edu.szu.moments.posts.PostAccess;
import edu.szu.moments.posts.PostModels.PostState;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.AutowireCapableBeanFactory;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@DataJpaTest(showSql=false, properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop"})
@Import({AppointmentConfiguration.class, AppointmentService.class, AppointmentLockRegistry.class,
    AppointmentActorProvider.class, AppointmentController.class})
@Transactional(propagation=Propagation.NOT_SUPPORTED)
class AppointmentAccessReviewTest {
    @Autowired AppointmentService service;
    @Autowired AppointmentController controller;
    @Autowired AppointmentRepository appointments;
    @Autowired JdbcTemplate db;
    @Autowired AutowireCapableBeanFactory beans;
    @MockBean PostAccess postAccess;
    @MockBean ApplicantProfileReader profiles;
    @MockBean M01Diagnostics diagnostics;
    MockMvc mvc;
    long aid, rid;
    String base, registration;
    void as(long id) {
        SecurityContextHolder.clearContext();
        if (id != 0) SecurityContextHolder.getContext().setAuthentication(
            new UsernamePasswordAuthenticationToken(new UserProfile(id,"user"+id,"fixture","USER"), null, List.of()));
    }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }
    @BeforeEach void fixture() throws Exception {
        var advice=beans.createBean(Class.forName("edu.szu.moments.api.ApiErrorHandler"));
        mvc=MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(advice).build();
        Instant now=Instant.now();
        long postId=100+appointments.count();
        aid=appointments.saveAndFlush(new AppointmentEntity(postId,1,Kind.HELP_WANTED,
            now.minusSeconds(60),now.plusSeconds(3600),1,Conditions.empty(),now)).getId();
        when(postAccess.requireVisible(postId)).thenReturn(new PostState(postId,1));
        when(profiles.find(7)).thenReturn(Optional.of(new ApplicantProfile(7,"user7","fixture",Role.USER,"ACTIVE")));
        as(7);
        rid=service.register(aid,new RegistrationRequest("fixture")).id();
        base="/api/v1/appointments/"+aid;
        registration=base+"/registrations/"+rid;
    }
    List<?> snapshot() {
        return List.of(db.queryForMap("select * from appointments where id=?",aid),
            db.queryForMap("select * from appointment_registrations where id=?",rid),
            db.queryForList("select * from appointment_inventory_adjustments where appointment_id=? order by id",aid));
    }
    void denied(String label, MockHttpServletRequestBuilder request,int http) throws Exception {
        var before=snapshot();
        String code=http==401?"UNAUTHENTICATED":"FORBIDDEN";
        var req=mvc.perform(request).andExpect(status().is(http)).andExpect(jsonPath("$.code").value(code))
            .andReturn().getRequest();
        assertThat(snapshot()).isEqualTo(before);
        System.out.println("S03 "+label+" "+req.getMethod()+" "+req.getRequestURI()+" "+http+" "+code+" SQL unchanged");
    }
    MockHttpServletRequestBuilder approve(){
        return patch(registration).contentType("application/json").content("{\"action\":\"APPROVE\"}");
    }
    MockHttpServletRequestBuilder edit(){
        return patch(base).contentType("application/json").content("{\"capacity\":2}");
    }
    @Test void anonymous() throws Exception {
        as(0);
        denied("13a",approve(),401);
        denied("13a",edit(),401);
        denied("13a",delete(registration),401);
    }
    @Test void thirdPartyReview() throws Exception { as(9); denied("13b",approve(),403); }
    @Test void thirdPartyEdit() throws Exception { as(9); denied("13c",edit(),403); }
    @Test void thirdPartyCancel() throws Exception { as(9); denied("13d",delete(registration),403); }
    @Test void applicantCancelsTwice() throws Exception {
        as(1);
        mvc.perform(approve()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("APPROVED"));
        assertThat(appointments.findById(aid).orElseThrow().getRemainingCount()).isZero();
        as(7);
        List<?> saved=null;
        for(int i=1;i<=2;i++){
            mvc.perform(delete(registration)).andExpect(status().isOk()).andExpect(jsonPath("$.code").value("OK"))
                .andExpect(jsonPath("$.data.id").value((int)rid)).andExpect(jsonPath("$.data.status").value("CANCELLED"));
            var a=appointments.findById(aid).orElseThrow();
            assertThat(a.getRemainingCount()).isOne();
            assertThat(a.getApprovedCount()).isZero();
            assertThat(db.queryForObject("select status from appointment_registrations where id=?",String.class,rid)).isEqualTo("CANCELLED");
            assertThat(db.queryForList("select source from appointment_inventory_adjustments where appointment_id=? order by id",String.class,aid))
                .containsExactly("REVIEW_APPROVE","CANCEL_APPROVED");
            if(i==1) saved=snapshot(); else assertThat(snapshot()).isEqualTo(saved);
            System.out.println("S03 13e DELETE "+registration+" attempt="+i+" 200 OK CANCELLED approved=0 remaining=1 releaseRows=1");
        }
    }
}
