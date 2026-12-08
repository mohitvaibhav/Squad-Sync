package squadsync;

import java.sql.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** JDBC operations and business checks, used by the terminal menus. */
public final class SquadSyncService {
    private final DatabaseConnection database;
    private final String demoMarker = "SquadSync JDBC demonstration / " + UUID.randomUUID();

    public record User(int id, String name, String type) {
        @Override public String toString() { return name + " · " + type + " · #" + id; }
    }
    public record Team(int id, String name) {
        @Override public String toString() { return name + " · #" + id; }
    }
    public record EventInput(String name, String description, String type, LocalDate start,
                             LocalDate end, LocalDate deadline, int capacity, String status) {}

    public SquadSyncService(DatabaseConnection database) { this.database = database; }

    public DataTable query(String sql, Object... parameters) throws SQLException {
        try (Connection c = database.open()) { return query(c, sql, parameters); }
    }

    static DataTable query(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, parameters);
            try (ResultSet rs = ps.executeQuery()) { return DataTable.read(rs); }
        }
    }

    static void bind(PreparedStatement ps, Object... parameters) throws SQLException {
        for (int i = 0; i < parameters.length; i++) ps.setObject(i + 1, parameters[i]);
    }

    static int update(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, parameters);
            return ps.executeUpdate();
        }
    }

    static int insert(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            bind(ps, parameters);
            if (ps.executeUpdate() != 1) throw problem("The record could not be created.");
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) throw problem("The database did not return a new record ID.");
                return keys.getInt(1);
            }
        }
    }

    static long count(Connection c, String sql, Object... parameters) throws SQLException {
        return ((Number) query(c, sql, parameters).rows().get(0).get(0)).longValue();
    }

    static SQLException problem(String message) { return new SQLException(message, "APP01"); }
    private static void positive(int id) {
        if (id <= 0) throw new IllegalArgumentException("Select a valid record with a positive ID.");
    }
    private static String message(String text) {
        String value = text == null ? "" : text.strip();
        if (value.length() > 4000) throw new IllegalArgumentException("Keep the message within 4,000 characters.");
        return value;
    }

    @FunctionalInterface private interface Transaction<T> { T run(Connection c) throws SQLException; }
    private <T> T transaction(Transaction<T> work) throws SQLException {
        try (Connection c = database.open()) {
            boolean original = c.getAutoCommit();
            int originalIsolation = c.getTransactionIsolation();
            // Re-read current committed rows after waiting for the shared event lock.
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            c.setAutoCommit(false);
            try {
                T result = work.run(c);
                c.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                try { c.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); }
                throw e;
            } finally {
                c.setAutoCommit(original);
                c.setTransactionIsolation(originalIsolation);
            }
        }
    }

    public List<User> users() throws SQLException {
        List<User> users = new ArrayList<>();
        for (List<Object> row : query("SELECT user_id, full_name, user_type FROM Users ORDER BY full_name, user_id").rows())
            users.add(new User(((Number) row.get(0)).intValue(), row.get(1).toString(), row.get(2).toString()));
        return users;
    }

    public User user(int id) throws SQLException {
        positive(id);
        DataTable data = query("SELECT user_id, full_name, user_type FROM Users WHERE user_id=?", id);
        if (data.rows().isEmpty()) throw problem("User not found. Select an existing user from the main menu.");
        List<Object> row = data.rows().get(0);
        return new User(((Number) row.get(0)).intValue(), row.get(1).toString(), row.get(2).toString());
    }

    private static void requireAdministrator(Connection c, int admin, boolean lock) throws SQLException {
        DataTable data = query(c, "SELECT user_type FROM Users WHERE user_id=?" + (lock ? " FOR UPDATE" : ""), admin);
        if (data.rows().isEmpty() || !"ADMIN".equals(data.rows().get(0).get(0)))
            throw problem("Only a current administrator can manage user access or events. Select an administrator first.");
    }

    public DataTable accessUsers(int admin) throws SQLException {
        positive(admin);
        try (Connection c = database.open()) {
            requireAdministrator(c, admin, false);
            return query(c, """
                SELECT u.user_id AS ID, u.full_name AS Name, u.user_type AS Role,
                       (SELECT COUNT(*) FROM Teams t WHERE t.leader_id=u.user_id) AS `Teams led`,
                       (SELECT COUNT(*) FROM Events e WHERE e.created_by=u.user_id) AS `Events owned`
                FROM Users u ORDER BY u.full_name, u.user_id
                """);
        }
    }

    public DataTable permissions(int id) throws SQLException {
        User selected = user(id);
        boolean admin = "ADMIN".equals(selected.type());
        List<Team> teams = leaderTeams(id);
        String leadership = teams.isEmpty() ? "No assigned teams" : teams.toString();
        return new DataTable(List.of("Permission", "Access"), List.of(
                List.of("Selected user", selected.toString()),
                List.of("Browse dashboard, events, teams and reports", "Allowed"),
                List.of("Register for events and apply to teams", admin ? "Not allowed with ADMIN role" : "Allowed when event and team eligibility rules are met"),
                List.of("Edit application messages", "Own pending applications only"),
                List.of("Create events", admin ? "Allowed" : "ADMIN role required"),
                List.of("Edit events", admin ? "Own events only" : "ADMIN role required"),
                List.of("Manage user roles and team leadership", admin ? "Allowed" : "ADMIN role required"),
                List.of("Accept applicants and manage demonstration posts", leadership)));
    }

    /** Called with locked Users rows, so revocation and last-admin checks are atomic. */
    static User authorizeRoleChange(List<User> users, int admin, int target, String expectedRole, String role) throws SQLException {
        if (users.stream().noneMatch(u -> u.id() == admin && "ADMIN".equals(u.type())))
            throw problem("Only a current administrator can change user roles.");
        User selected = users.stream().filter(u -> u.id() == target).findFirst()
                .orElseThrow(() -> problem("User not found. Refresh the user list."));
        if (!selected.type().equals(expectedRole)) throw problem("This user's role changed. Review their current access and retry.");
        if (selected.type().equals(role)) throw problem("This user already has the selected role.");
        if ("ADMIN".equals(selected.type()) && "STUDENT".equals(role)
                && users.stream().filter(u -> "ADMIN".equals(u.type())).count() <= 1)
            throw problem("The last administrator cannot be demoted. Promote another user first.");
        return selected;
    }

    public User changeUserRole(int admin, int target, String expectedRole, String role) throws SQLException {
        positive(admin); positive(target);
        if (!List.of("ADMIN", "STUDENT").contains(role == null ? "" : role)
                || !List.of("ADMIN", "STUDENT").contains(expectedRole == null ? "" : expectedRole))
            throw new IllegalArgumentException("Choose ADMIN or STUDENT.");
        return transaction(c -> {
            // Serialize role changes across this small demonstration user directory.
            // Counting admins from these locked rows prevents two concurrent demotions
            // from each removing what they believe is a non-final administrator.
            List<User> locked = new ArrayList<>();
            for (List<Object> row : query(c, "SELECT user_id,full_name,user_type FROM Users ORDER BY user_id FOR UPDATE").rows())
                locked.add(new User(((Number) row.get(0)).intValue(), row.get(1).toString(), row.get(2).toString()));
            User selected = authorizeRoleChange(locked, admin, target, expectedRole, role);
            if (update(c, "UPDATE Users SET user_type=? WHERE user_id=? AND user_type=?", role, target, expectedRole) != 1)
                throw problem("This user's role changed. Review their current access and retry.");
            return new User(selected.id(), selected.name(), role);
        });
    }

    public DataTable accessTeams(int admin) throws SQLException {
        positive(admin);
        try (Connection c = database.open()) {
            requireAdministrator(c, admin, false);
            return query(c, """
                SELECT t.team_id AS ID, t.team_name AS Team, e.event_name AS Event,
                       t.leader_id AS `Leader ID`, u.full_name AS Leader
                FROM Teams t JOIN Events e ON e.event_id=t.event_id JOIN Users u ON u.user_id=t.leader_id
                ORDER BY t.team_name, t.team_id
                """);
        }
    }

    public DataTable leadershipCandidates(int admin, int team) throws SQLException {
        positive(admin); positive(team);
        try (Connection c = database.open()) {
            requireAdministrator(c, admin, false);
            return query(c, """
                SELECT DISTINCT u.user_id AS ID, u.full_name AS Name
                FROM Teams t JOIN TeamMemberships m ON m.team_id=t.team_id AND m.left_at IS NULL
                JOIN Users u ON u.user_id=m.student_id AND u.user_type='STUDENT'
                JOIN EventRegistrations r ON r.user_id=u.user_id AND r.event_id=t.event_id AND r.registration_status='REGISTERED'
                WHERE t.team_id=? AND u.user_id<>t.leader_id
                  AND NOT EXISTS (SELECT 1 FROM Teams other WHERE other.event_id=t.event_id AND other.leader_id=u.user_id)
                ORDER BY u.full_name, u.user_id
                """, team);
        }
    }

    public void transferTeamLeadership(int admin, int team, int expectedLeader, int nextLeader) throws SQLException {
        positive(admin); positive(team); positive(expectedLeader); positive(nextLeader);
        if (expectedLeader == nextLeader) throw new IllegalArgumentException("Choose a different team member as the new leader.");
        transaction(c -> {
            DataTable initial = query(c, "SELECT event_id FROM Teams WHERE team_id=?", team);
            if (initial.rows().isEmpty()) throw problem("Team not found. Refresh the team list.");
            int event = ((Number) initial.rows().get(0).get(0)).intValue();
            // Same event -> team -> user lock order as recruitment and registration.
            query(c, "SELECT event_id FROM Events WHERE event_id=? FOR UPDATE", event);
            DataTable locked = query(c, "SELECT event_id,leader_id FROM Teams WHERE team_id=? FOR UPDATE", team);
            if (locked.rows().isEmpty() || ((Number) locked.rows().get(0).get(0)).intValue() != event
                    || ((Number) locked.rows().get(0).get(1)).intValue() != expectedLeader)
                throw problem("The team's event or leader changed. Review its current access and retry.");
            query(c, "SELECT user_id FROM Users WHERE user_id IN (?,?) ORDER BY user_id FOR UPDATE", admin, nextLeader);
            requireAdministrator(c, admin, false);
            requireStudent(c, nextLeader);
            if (count(c, "SELECT COUNT(*) FROM TeamMemberships WHERE team_id=? AND student_id=? AND left_at IS NULL", team, nextLeader) == 0)
                throw problem("The new leader must be an active member of this team.");
            if (count(c, "SELECT COUNT(*) FROM EventRegistrations WHERE event_id=? AND user_id=? AND registration_status='REGISTERED'", event, nextLeader) == 0)
                throw problem("The new leader must be registered for this team's event.");
            if (count(c, "SELECT COUNT(*) FROM Teams WHERE event_id=? AND leader_id=? AND team_id<>?", event, nextLeader, team) > 0)
                throw problem("This student already leads another team in the same event.");
            if (update(c, "UPDATE Teams SET leader_id=? WHERE team_id=? AND leader_id=?", nextLeader, team, expectedLeader) != 1)
                throw problem("The team's leader changed. Refresh and retry.");
            return null;
        });
    }

    public List<Team> leaderTeams(int leader) throws SQLException {
        List<Team> teams = new ArrayList<>();
        for (List<Object> row : query("SELECT team_id, team_name FROM Teams WHERE leader_id = ? ORDER BY team_name", leader).rows())
            teams.add(new Team(((Number) row.get(0)).intValue(), row.get(1).toString()));
        return teams;
    }

    public DataTable dashboard() throws SQLException {
        return query("""
            SELECT (SELECT COUNT(*) FROM Users WHERE user_type='STUDENT') AS Students,
                   (SELECT COUNT(*) FROM Events) AS Events,
                   (SELECT COUNT(*) FROM Teams) AS Teams,
                   (SELECT COUNT(*) FROM Applications WHERE status='PENDING') AS `Pending applications`,
                   (SELECT COUNT(*) FROM TeamMemberships WHERE left_at IS NULL) AS `Active memberships`
            """);
    }

    public DataTable events() throws SQLException {
        return query("""
            SELECT e.event_id AS ID, e.event_name AS Event, e.event_type AS Type,
                   e.start_date AS Starts, e.end_date AS Ends, e.registration_deadline AS Deadline,
                   e.status AS Status, e.max_team_size AS `Max team size`,
                   u.full_name AS Organizer, e.description AS Description
            FROM Events e JOIN Users u ON u.user_id=e.created_by ORDER BY e.start_date, e.event_id
            """);
    }

    public DataTable teams(String search, boolean vacanciesOnly, Integer eventId) throws SQLException {
        String term = "%" + (search == null ? "" : search.strip()).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        return query("""
            SELECT t.team_id AS ID, t.team_name AS Team, e.event_name AS Event, u.full_name AS Leader,
                   t.max_members AS Capacity,
                   (SELECT COUNT(*) FROM TeamMemberships m WHERE m.team_id=t.team_id AND m.left_at IS NULL) AS Members,
                   GetAvailableSlots(t.team_id) AS Slots, t.recruitment_status AS Recruitment,
                   e.status AS `Event status`, t.team_bio AS Description
            FROM Teams t JOIN Events e ON e.event_id=t.event_id JOIN Users u ON u.user_id=t.leader_id
            WHERE (t.team_name LIKE ? ESCAPE '!' OR e.event_name LIKE ? ESCAPE '!')
              AND (? = FALSE OR GetAvailableSlots(t.team_id) > 0)
              AND (? IS NULL OR t.event_id = ?) ORDER BY t.team_name
            """, term, term, vacanciesOnly, eventId, eventId);
    }

    public DataTable applications(int student) throws SQLException {
        return query("""
            SELECT a.application_id AS ID, t.team_name AS Team, e.event_name AS Event,
                   a.status AS Status, a.application_message AS Message, a.applied_at AS Applied,
                   a.reviewed_at AS Reviewed
            FROM Applications a JOIN Teams t ON t.team_id=a.team_id JOIN Events e ON e.event_id=t.event_id
            WHERE a.applicant_id=? ORDER BY a.applied_at DESC, a.application_id DESC
            """, student);
    }

    public DataTable leaderApplications(int leader) throws SQLException {
        return query("""
            SELECT a.application_id AS ID, t.team_name AS Team, u.full_name AS Applicant,
                   u.department AS Department, u.bio AS Biography,
                   (SELECT GROUP_CONCAT(s.skill_name ORDER BY s.skill_name SEPARATOR ', ')
                    FROM UserSkills us JOIN Skills s ON s.skill_id=us.skill_id WHERE us.user_id=u.user_id) AS Skills,
                   a.status AS Status, a.application_message AS Message, a.applied_at AS Applied
            FROM Applications a JOIN Teams t ON t.team_id=a.team_id JOIN Users u ON u.user_id=a.applicant_id
            WHERE t.leader_id=? ORDER BY (a.status='PENDING') DESC, a.applied_at DESC
            """, leader);
    }

    public DataTable reports() throws SQLException {
        // Join applications only; a membership join would multiply application counts.
        return query("""
            SELECT t.team_id AS ID, t.team_name AS Team, e.event_name AS Event,
                   COUNT(a.application_id) AS Applications,
                   COALESCE(SUM(a.status='PENDING'),0) AS Pending,
                   COALESCE(SUM(a.status='ACCEPTED'),0) AS Accepted,
                   GetAvailableSlots(t.team_id) AS Slots, t.recruitment_status AS Recruitment,
                   e.status AS `Event status`
            FROM Teams t JOIN Events e ON e.event_id=t.event_id
            LEFT JOIN Applications a ON a.team_id=t.team_id
            GROUP BY t.team_id, t.team_name, e.event_name, t.recruitment_status, e.status
            ORDER BY Applications DESC, t.team_name
            """);
    }

    /** Event row is the shared lock order also used by the installed procedure. */
    private static void lockOpenEvent(Connection c, int event) throws SQLException {
        DataTable data = query(c, "SELECT status, registration_deadline >= CURRENT_DATE AS within_deadline FROM Events WHERE event_id=? FOR UPDATE", event);
        if (data.rows().isEmpty()) throw problem("Event not found. Refresh the event list.");
        List<Object> row = data.rows().get(0);
        if (!"OPEN".equals(row.get(0))) throw problem("The event is not open for registration or recruitment.");
        if (((Number) row.get(1)).intValue() == 0) throw problem("The event registration deadline has passed.");
    }

    public int submitApplication(int team, int student, String text) throws SQLException {
        positive(team); positive(student);
        String applicationMessage = message(text);
        return transaction(c -> {
            DataTable target = query(c, "SELECT event_id FROM Teams WHERE team_id=?", team);
            if (target.rows().isEmpty()) throw problem("Team not found. Refresh the team list.");
            int event = ((Number) target.rows().get(0).get(0)).intValue();
            lockOpenEvent(c, event);
            DataTable locked = query(c, "SELECT leader_id, recruitment_status, event_id FROM Teams WHERE team_id=? FOR UPDATE", team);
            if (locked.rows().isEmpty() || ((Number) locked.rows().get(0).get(2)).intValue() != event)
                throw problem("The team changed. Refresh and retry.");
            List<Object> row = locked.rows().get(0);
            if (!"OPEN".equals(row.get(1))) throw problem("Team recruitment is closed.");
            if (((Number) row.get(0)).intValue() == student) throw problem("A team leader cannot apply to their own team.");
            requireStudent(c, student);
            if (count(c, "SELECT COUNT(*) FROM EventRegistrations WHERE user_id=? AND event_id=? AND registration_status='REGISTERED'", student, event) == 0)
                throw problem("Register for this event from the Events menu before applying.");
            if (count(c, "SELECT COUNT(*) FROM TeamMemberships m JOIN Teams t ON t.team_id=m.team_id WHERE m.student_id=? AND t.event_id=? AND m.left_at IS NULL", student, event) > 0)
                throw problem("The student already belongs to a team in this event.");
            if (count(c, "SELECT COUNT(*) FROM Teams WHERE event_id=? AND leader_id=?", event, student) > 0)
                throw problem("The student already leads a team in this event.");
            if (count(c, "SELECT GetAvailableSlots(?)", team) <= 0) throw problem("The team has reached maximum capacity.");
            if (count(c, "SELECT COUNT(*) FROM Applications WHERE team_id=? AND applicant_id=? AND status='PENDING'", team, student) > 0)
                throw problem("A pending application already exists for this student and team.");
            return insert(c, "INSERT INTO Applications(team_id, applicant_id, application_message) VALUES(?,?,?)", team, student, applicationMessage);
        });
    }

    private static void requireStudent(Connection c, int student) throws SQLException {
        DataTable data = query(c, "SELECT user_type FROM Users WHERE user_id=? FOR UPDATE", student);
        if (data.rows().isEmpty() || !"STUDENT".equals(data.rows().get(0).get(0)))
            throw problem("Select an existing student from the user menu.");
    }

    public void registerForEvent(int event, int student) throws SQLException {
        positive(event); positive(student);
        transaction(c -> {
            lockOpenEvent(c, event);
            requireStudent(c, student);
            DataTable existing = query(c, "SELECT registration_status FROM EventRegistrations WHERE user_id=? AND event_id=? FOR UPDATE", student, event);
            if (!existing.rows().isEmpty() && "REGISTERED".equals(existing.rows().get(0).get(0)))
                throw problem("This student is already registered for the event.");
            if (existing.rows().isEmpty()) update(c, "INSERT INTO EventRegistrations(user_id,event_id) VALUES(?,?)", student, event);
            else update(c, "UPDATE EventRegistrations SET registration_status='REGISTERED',registered_at=CURRENT_TIMESTAMP WHERE user_id=? AND event_id=?", student, event);
            return null;
        });
    }

    public void updateApplication(int application, int student, String text) throws SQLException {
        positive(application); positive(student);
        String applicationMessage = message(text);
        try (Connection c = database.open()) {
            if (update(c, "UPDATE Applications SET application_message=? WHERE application_id=? AND applicant_id=? AND status='PENDING'", applicationMessage, application, student) != 1)
                throw problem("Application not found, not owned by the selected student, or no longer pending.");
        }
    }

    public String acceptApplication(int application, int leader) throws SQLException {
        positive(application); positive(leader);
        // The inspected routine STARTs/COMMITs its own transaction. Do not wrap it in transaction().
        try (Connection c = database.open(); CallableStatement call = c.prepareCall("{call AcceptTeamApplication(?, ?)}")) {
            // The routine reads the event before locking it; avoid an older repeatable-read snapshot.
            c.setTransactionIsolation(Connection.TRANSACTION_READ_COMMITTED);
            call.setInt(1, application); call.setInt(2, leader);
            boolean result = call.execute();
            boolean success = false;
            do {
                if (result) {
                    try (ResultSet rs = call.getResultSet()) {
                        while (rs.next()) if ("SUCCESS".equals(rs.getString("result"))) success = true;
                    }
                } else if (call.getUpdateCount() == -1) break;
                result = call.getMoreResults();
            } while (true);
            if (!success) throw problem("The procedure did not return its expected SUCCESS result. Refresh before retrying and inspect the installed definition.");
            return "Application #" + application + " accepted. The procedure created the membership and withdrew competing pending applications in this event.";
        }
    }

    private static void requireLeader(Connection c, int team, int leader) throws SQLException {
        DataTable rows = query(c, "SELECT leader_id FROM Teams WHERE team_id=? FOR UPDATE", team);
        if (rows.rows().isEmpty() || ((Number) rows.rows().get(0).get(0)).intValue() != leader)
            throw problem("Only the designated team leader can manage this team's demonstration posts.");
    }

    private int insertDemoPost(Connection c, int team, String title) throws SQLException {
        return insert(c, "INSERT INTO RecruitmentPosts(team_id,title,content,is_active) VALUES(?,?,?,FALSE)", team, title, demoMarker);
    }

    public int createDemoPost(int team, int leader) throws SQLException {
        positive(team); positive(leader);
        return transaction(c -> { requireLeader(c, team, leader); return insertDemoPost(c, team, "JDBC demo — safe to delete"); });
    }

    public DataTable demoPosts(int leader) throws SQLException {
        return query("""
            SELECT p.post_id AS ID, t.team_name AS Team, p.title AS Title, p.created_at AS Created
            FROM RecruitmentPosts p JOIN Teams t ON t.team_id=p.team_id
            WHERE p.content=? AND t.leader_id=? ORDER BY p.post_id DESC
            """, demoMarker, leader);
    }

    public void deleteDemoPost(int post, int leader) throws SQLException {
        positive(post); positive(leader);
        try (Connection c = database.open()) {
            if (update(c, "DELETE p FROM RecruitmentPosts p JOIN Teams t ON t.team_id=p.team_id WHERE p.post_id=? AND t.leader_id=? AND p.content=? AND p.is_active=FALSE", post, leader, demoMarker) != 1)
                throw problem("Only an inactive demonstration post created in this session by the selected team leader can be deleted.");
        }
    }

    /** Both paths leave zero rows: commit inserts/updates/deletes; failure rolls back the insert. */
    public String demonstrateTransaction(int team, int leader, boolean fail) throws SQLException {
        positive(team); positive(leader);
        try (Connection c = database.open()) {
            boolean original = c.getAutoCommit();
            int post = -1;
            StringBuilder log = new StringBuilder("setAutoCommit(false)\n");
            c.setAutoCommit(false);
            try {
                requireLeader(c, team, leader);
                post = insertDemoPost(c, team, "JDBC transaction demonstration");
                log.append("INSERT temporary post #").append(post).append("; visible inside this transaction.\n");
                if (count(c, "SELECT COUNT(*) FROM RecruitmentPosts WHERE post_id=?", post) != 1) throw problem("Transaction verification failed.");
                if (fail) {
                    // Deliberately violate the inspected NOT NULL constraint, after a real INSERT.
                    update(c, "UPDATE RecruitmentPosts SET title=NULL WHERE post_id=? AND content=?", post, demoMarker);
                    throw problem("The expected NOT NULL constraint did not reject the update. Inspect the schema.");
                }
                update(c, "UPDATE RecruitmentPosts SET title=? WHERE post_id=? AND content=?", "JDBC transaction verified", post, demoMarker);
                update(c, "DELETE FROM RecruitmentPosts WHERE post_id=? AND content=?", post, demoMarker);
                c.commit();
                log.append("UPDATE temporary post; DELETE temporary post; commit().\nAll three changes committed together; no demonstration row remains.\n");
            } catch (SQLException e) {
                try { c.rollback(); } catch (SQLException rollback) { e.addSuppressed(rollback); throw e; }
                if (!fail || post == -1 || e.getErrorCode() != 1048) throw e;
                log.append("UPDATE title=NULL rejected by MySQL (NOT NULL constraint).\nrollback() undid the earlier INSERT.\n");
            } finally {
                c.setAutoCommit(original);
            }
            if (count(c, "SELECT COUNT(*) FROM RecruitmentPosts WHERE post_id=?", post) != 0) throw problem("A temporary post unexpectedly remains. Refresh demonstration posts.");
            return log.append("Verified: temporary post absent. Original auto-commit restored to ").append(original).append('.').toString();
        }
    }

    public int saveEvent(Integer eventId, int admin, EventInput input) throws SQLException {
        if (input.name() == null || input.name().isBlank() || input.name().length() > 150
                || input.type() == null || input.type().isBlank() || input.type().length() > 50)
            throw new IllegalArgumentException("Enter an event name (up to 150 characters) and type (up to 50).");
        if (input.start() == null || input.end() == null || input.deadline() == null
                || input.end().isBefore(input.start()) || input.deadline().isAfter(input.start()))
            throw new IllegalArgumentException("Use valid dates: deadline on or before start, and end on or after start.");
        if (input.capacity() < 2 || input.capacity() > 20) throw new IllegalArgumentException("Maximum team size must be between 2 and 20.");
        if (!List.of("UPCOMING", "OPEN", "CLOSED", "COMPLETED").contains(input.status())) throw new IllegalArgumentException("Select a valid event status.");
        String description = message(input.description());
        return transaction(c -> {
            DataTable event = eventId == null ? null : query(c, "SELECT created_by FROM Events WHERE event_id=? FOR UPDATE", eventId);
            requireAdministrator(c, admin, true);
            Object[] values = {input.name().strip(), description, input.type().strip(), input.start(), input.end(), input.deadline(), input.capacity(), input.status(), admin};
            if (eventId == null) return insert(c, "INSERT INTO Events(event_name,description,event_type,start_date,end_date,registration_deadline,max_team_size,status,created_by) VALUES(?,?,?,?,?,?,?,?,?)", values);
            if (event.rows().isEmpty() || ((Number) event.rows().get(0).get(0)).intValue() != admin) throw problem("Only the event's creating administrator can edit it.");
            if (count(c, "SELECT COUNT(*) FROM Teams WHERE event_id=? AND max_members>?", eventId, input.capacity()) > 0) throw problem("The limit cannot be smaller than an existing team's capacity.");
            update(c, "UPDATE Events SET event_name=?,description=?,event_type=?,start_date=?,end_date=?,registration_deadline=?,max_team_size=?,status=? WHERE event_id=? AND created_by=?",
                input.name().strip(), description, input.type().strip(), input.start(), input.end(), input.deadline(), input.capacity(), input.status(), eventId, admin);
            return eventId;
        });
    }
}
