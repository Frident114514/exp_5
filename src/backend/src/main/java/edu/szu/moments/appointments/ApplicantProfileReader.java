package edu.szu.moments.appointments;

import java.util.Optional;
import edu.szu.moments.appointments.AppointmentModels.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ApplicantProfileReader {
    private final JdbcTemplate jdbc;
    public ApplicantProfileReader(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<ApplicantProfile> find(long userId) {
        return jdbc.query("select id, account, nickname, role, status from users where id = ?",
            rs -> rs.next() ? Optional.of(new ApplicantProfile(
                rs.getLong("id"), rs.getString("account"), rs.getString("nickname"),
                Role.valueOf(rs.getString("role")), rs.getString("status"))) : Optional.empty(), userId);
    }
}