package squadsync;

import java.sql.*;
import java.util.*;

/** Test-owned rows only. No schema changes and no updates to sample records. */
final class DatabaseFixture implements AutoCloseable {
    final DatabaseConnection database = new DatabaseConnection();
    final SquadSyncService service = new SquadSyncService(database);
    int admin, leader, otherLeader, student, event, team, otherTeam;
    private final List<Integer> users = new ArrayList<>();
    private final List<Integer> teams = new ArrayList<>();
    private final String token = UUID.randomUUID().toString();

    DatabaseFixture() throws SQLException {
        try (Connection c = database.open()) {
            admin = ((Number) SquadSyncService.query(c, "SELECT user_id FROM Users WHERE user_type='ADMIN' ORDER BY user_id LIMIT 1").rows().get(0).get(0)).intValue();
            leader = user(c, "Leader"); otherLeader = user(c, "Other leader"); student = user(c, "Applicant");
            event = SquadSyncService.insert(c, "INSERT INTO Events(event_name,description,event_type,start_date,end_date,registration_deadline,max_team_size,status,created_by) VALUES(?,?,?,CURRENT_DATE+INTERVAL 30 DAY,CURRENT_DATE+INTERVAL 31 DAY,CURRENT_DATE+INTERVAL 20 DAY,2,'OPEN',?)", "JDBC test " + token, "Temporary integration fixture", "Hackathon", admin);
            for (int id : users) SquadSyncService.update(c, "INSERT INTO EventRegistrations(user_id,event_id) VALUES(?,?)", id, event);
            team = team(c, leader, "A"); otherTeam = team(c, otherLeader, "B");
        } catch (SQLException | RuntimeException e) { try { close(); } catch (SQLException cleanup) { e.addSuppressed(cleanup); } throw e; }
    }
    private int user(Connection c, String name) throws SQLException {
        int id = SquadSyncService.insert(c, "INSERT INTO Users(full_name,email,user_type,department,bio) VALUES(?,?,'STUDENT','Test department','Temporary test fixture')", "JDBC test " + name, name.replace(" ", "") + "." + token + "@example.invalid");
        users.add(id); return id;
    }
    int additionalStudent() throws SQLException {
        try (Connection c = database.open()) {
            int id = user(c, "Additional applicant");
            SquadSyncService.update(c, "INSERT INTO EventRegistrations(user_id,event_id) VALUES(?,?)", id, event);
            return id;
        }
    }
    private int team(Connection c, int owner, String suffix) throws SQLException {
        int id = SquadSyncService.insert(c, "INSERT INTO Teams(event_id,leader_id,team_name,team_bio,max_members) VALUES(?,?,?,?,2)", event, owner, "JDBC test " + suffix + " " + token, "Temporary test fixture");
        teams.add(id);
        SquadSyncService.update(c, "INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", id, owner);
        return id;
    }
    long count(String sql, Object... args) throws SQLException { try (Connection c = database.open()) { return SquadSyncService.count(c, sql, args); } }
    void update(String sql, Object... args) throws SQLException { try (Connection c = database.open()) { SquadSyncService.update(c, sql, args); } }
    @Override public void close() throws SQLException {
        try (Connection c = database.open()) {
            boolean original = c.getAutoCommit(); c.setAutoCommit(false);
            try {
                for (int id : teams) {
                    for (String table : List.of("Applications", "TeamMemberships", "Invitations", "RecruitmentPosts"))
                        SquadSyncService.update(c, "DELETE FROM " + table + " WHERE team_id=?", id);
                    SquadSyncService.update(c, "DELETE FROM Teams WHERE team_id=?", id);
                }
                if (event != 0) {
                    SquadSyncService.update(c, "DELETE FROM EventRegistrations WHERE event_id=?", event);
                    SquadSyncService.update(c, "DELETE FROM Events WHERE event_id=?", event);
                }
                for (int id : users) SquadSyncService.update(c, "DELETE FROM Users WHERE user_id=?", id);
                c.commit();
            } catch (SQLException e) { c.rollback(); throw e; }
            finally { c.setAutoCommit(original); }
        }
    }
}
