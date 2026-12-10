package edu.szu.moments.mutualaid;

import static org.assertj.core.api.Assertions.assertThat;

import edu.szu.moments.MomentsApplication;
import edu.szu.moments.appointments.AppointmentService;
import edu.szu.moments.posts.PostMutualAidPort;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * 用 H2 启动完整应用上下文，验证互助模块的 bean 装配（仓储扫描、端口实现、控制器）。
 * 正式迁移仍在隔离 MySQL 8.4 上验证，这里关闭 Flyway 并由 Hibernate 建表。
 */
@SpringBootTest(classes = MomentsApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "spring.datasource.url=jdbc:h2:mem:mutualaidctx;DB_CLOSE_DELAY=-1;MODE=MySQL",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false",
        "MOMENTS_ADMIN_ACCOUNT=",
        "MOMENTS_ADMIN_PASSWORD=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "moments.jwt.secret=c2VjcmV0LXNlY3JldC1zZWNyZXQtc2VjcmV0LXNlY3JldC0xMjM0NTY3OA==",
        "moments.media.storage-dir=${java.io.tmpdir}/moments-mutual-aid-context",
        "moments.auth.requests-per-second=1000",
        "moments.auth.burst=1000"
    })
class MutualAidContextTest {
    @Autowired ApplicationContext context;
    @Autowired HelpRequestController helpRequestController;
    @Autowired MutualAidController mutualAidController;
    @Autowired MutualAidAdminController adminController;
    @Autowired AppointmentArrivalService arrivalService;
    @Autowired AppointmentService appointmentService;
    @Autowired PostMutualAidPort postMutualAidPort;

    @Test
    void mutualAidWiringIsComplete() {
        assertThat(helpRequestController).isNotNull();
        assertThat(mutualAidController).isNotNull();
        assertThat(adminController).isNotNull();
        assertThat(arrivalService).isInstanceOf(edu.szu.moments.appointments.ArrivalRegistry.class);
        assertThat(postMutualAidPort).isInstanceOf(PostMutualAidAdapter.class);
        assertThat(context.getBean(HelpRequestService.class)).isNotNull();
        assertThat(context.getBean(OperationLogger.class)).isNotNull();
    }
}
