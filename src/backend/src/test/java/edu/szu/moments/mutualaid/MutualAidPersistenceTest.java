package edu.szu.moments.mutualaid;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;

import edu.szu.moments.mutualaid.MutualAidModels.HelpStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/** H2 上验证实体映射、唯一键与状态约束（正式 Flyway 迁移仍需隔离 MySQL 8.4 复验）。 */
@DataJpaTest(properties = {
    "spring.flyway.enabled=false",
    "spring.jpa.hibernate.ddl-auto=create-drop"
})
@Import({MutualAidConfiguration.class, OperationLogger.class})
class MutualAidPersistenceTest {
    private static final Instant NOW = Instant.parse("2026-12-09T03:00:00Z");

    @Autowired HelpRequestRepository helpRequests;
    @Autowired AttendanceRepository attendance;
    @Autowired OperationLogRepository logs;
    @Autowired OperationLogger logger;
    @Autowired JdbcTemplate db;

    @Test
    void helpRequestKeepsStatusAndResolutionFields() {
        HelpRequestEntity entity = new HelpRequestEntity(71001, NOW);
        helpRequests.saveAndFlush(entity);
        assertThat(entity.getStatus()).isEqualTo(HelpStatus.UNRESOLVED);
        assertThat(entity.getResolvedAt()).isNull();

        entity.resolve(70001, NOW.plusSeconds(60));
        helpRequests.saveAndFlush(entity);

        HelpRequestEntity reloaded = helpRequests.findById(71001L).orElseThrow();
        assertThat(reloaded.getStatus()).isEqualTo(HelpStatus.RESOLVED);
        assertThat(reloaded.getResolvedBy()).isEqualTo(70001L);
        assertThat(reloaded.getResolvedAt()).isEqualTo(NOW.plusSeconds(60));
    }

    @Test
    void attendanceIsCountedPerAppointment() {
        attendance.saveAndFlush(new AttendanceEntity(72001, 70002, 70001, NOW));
        attendance.saveAndFlush(new AttendanceEntity(72001, 70003, 70001, NOW));
        assertThat(attendance.countByAppointmentId(72001)).isEqualTo(2);
        assertThat(attendance.existsByAppointmentIdAndUserId(72001, 70002)).isTrue();
        assertThat(attendance.existsByAppointmentIdAndUserId(72002, 70002)).isFalse();
    }

    @Test
    void duplicateAttendanceRowIsRejectedByDatabase() {
        attendance.saveAndFlush(new AttendanceEntity(72001, 70002, 70001, NOW));
        // 唯一键 uq_attendance_appointment_user 是幂等登记的最后一道防线
        assertThrows(DataIntegrityViolationException.class,
            () -> attendance.saveAndFlush(new AttendanceEntity(72001, 70002, 70001, NOW.plusSeconds(1))));
    }

    @Test
    void operationLogRecordsEveryStatusChange() {
        logger.record(71001, 70001, "CREATE_HELP", null, "UNRESOLVED", null, NOW);
        logger.record(71001, 70001, "RESOLVE_HELP", "UNRESOLVED", "RESOLVED", null, NOW.plusSeconds(60));
        logger.record(72001, 70001, "MARK_ARRIVED", null, null, "appointmentId=72001, userId=70002", NOW);

        Integer forPost = db.queryForObject(
            "select count(*) from mutual_aid_operation_logs where post_id = ?", Integer.class, 71001);
        assertThat(forPost).isEqualTo(2);
        assertThat(logs.findAllByOrderByCreatedAtDescIdDesc(
            org.springframework.data.domain.PageRequest.of(0, 10)).getTotalElements()).isEqualTo(3);
        assertThat(logs.findByPostIdOrderByCreatedAtDescIdDesc(71001,
            org.springframework.data.domain.PageRequest.of(0, 10)).getContent())
            .extracting(OperationLogEntity::getAction)
            .containsExactly("RESOLVE_HELP", "CREATE_HELP");
    }
}
