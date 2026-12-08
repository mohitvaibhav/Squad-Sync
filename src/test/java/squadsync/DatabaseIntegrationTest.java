package squadsync;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.time.LocalDate;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfSystemProperty(named="integrationTests", matches="true")
class DatabaseIntegrationTest {
    @TempDir Path temporary;
    private DatabaseFixture f;
    private static final List<String> TABLES = List.of("Users","Skills","Events","Teams","EventRegistrations","UserSkills","Applications","TeamMemberships","Invitations","RecruitmentPosts");
    private static Map<String, DataTable> before;
    static Map<String, DataTable> snapshot() throws SQLException {
        Map<String, DataTable> data = new LinkedHashMap<>();
        SquadSyncService service = new SquadSyncService(new DatabaseConnection());
        for (String table : TABLES) data.put(table, service.query("SELECT * FROM " + table + " ORDER BY 1,2"));
        return data;
    }
    @BeforeAll static void baseline() throws SQLException { before = snapshot(); }
    @AfterAll static void unchangedSampleData() throws SQLException { assertEquals(before, snapshot(), "Every pre-existing row and value must be unchanged after fixture cleanup"); }
    @BeforeEach void create() throws SQLException { f = new DatabaseFixture(); }
    @AfterEach void cleanup() throws SQLException { if (f != null) f.close(); }

    @Test void connectionSchemaCrudAndSafeDelete() throws Exception {
        assertTrue(SchemaInspector.inspect(f.database).contains("Ten tables"));
        int application = f.service.submitApplication(f.team, f.student, "I can build the JDBC layer.");
        assertEquals(1, f.service.applications(f.student).rows().size());
        f.service.updateApplication(application, f.student, "Updated message ' quoted safely");
        assertEquals("Updated message ' quoted safely", f.service.applications(f.student).rows().get(0).get(4));
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Duplicate"));
        assertThrows(SQLException.class, () -> f.service.updateApplication(application, f.otherLeader, "Unauthorized"));
        assertThrows(SQLException.class, () -> f.service.updateApplication(Integer.MAX_VALUE, f.student, "Missing"));
        int post = f.service.createDemoPost(f.team, f.leader);
        assertEquals(1, f.service.demoPosts(f.leader).rows().size());
        assertThrows(SQLException.class, () -> f.service.deleteDemoPost(post, f.otherLeader));
        SquadSyncService otherSession = new SquadSyncService(f.database);
        assertThrows(SQLException.class, () -> otherSession.deleteDemoPost(post, f.leader));
        f.service.deleteDemoPost(post, f.leader);
        assertTrue(f.service.demoPosts(f.leader).rows().isEmpty());
        assertThrows(SQLException.class, () -> f.service.deleteDemoPost(post, f.leader));
    }

    @Test void callableStatementAcceptsAndWithdrawsCompetingApplications() throws Exception {
        int a = f.service.submitApplication(f.team, f.student, "First choice");
        int competing = f.service.submitApplication(f.otherTeam, f.student, "Second choice");
        assertThrows(SQLException.class, () -> f.service.acceptApplication(a, f.otherLeader));
        assertTrue(f.service.acceptApplication(a, f.leader).contains("accepted"));
        assertEquals(1, f.count("SELECT COUNT(*) FROM Applications WHERE application_id=? AND status='ACCEPTED'", a));
        assertEquals(1, f.count("SELECT COUNT(*) FROM Applications WHERE application_id=? AND status='WITHDRAWN'", competing));
        assertEquals(1, f.count("SELECT COUNT(*) FROM TeamMemberships WHERE team_id=? AND student_id=? AND left_at IS NULL", f.team, f.student));
        assertEquals(0, f.count("SELECT GetAvailableSlots(?)", f.team));
        assertThrows(SQLException.class, () -> f.service.acceptApplication(a, f.leader));
        assertThrows(SQLException.class, () -> f.service.updateApplication(a, f.student, "Too late"));
        assertThrows(SQLException.class, () -> f.service.acceptApplication(Integer.MAX_VALUE, f.leader));
    }

    @Test void commitAndRollbackLeaveNoTemporaryRows() throws Exception {
        long count = f.count("SELECT COUNT(*) FROM RecruitmentPosts");
        assertTrue(f.service.demonstrateTransaction(f.team, f.leader, false).contains("commit()"));
        assertTrue(f.service.demonstrateTransaction(f.team, f.leader, true).contains("rollback()"));
        assertEquals(count, f.count("SELECT COUNT(*) FROM RecruitmentPosts"));
        assertThrows(SQLException.class, () -> f.service.demonstrateTransaction(f.team, f.otherLeader, true));
        try (Connection c = f.database.open()) { assertTrue(c.getAutoCommit()); }
    }

    @Test void registrationCapacityAndRecruitmentRestrictions() throws Exception {
        f.update("DELETE FROM EventRegistrations WHERE event_id=? AND user_id=?", f.event, f.student);
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Unregistered"));
        f.service.registerForEvent(f.event, f.student);
        assertThrows(SQLException.class, () -> f.service.registerForEvent(f.event, f.student));
        f.update("UPDATE Teams SET recruitment_status='CLOSED' WHERE team_id=?", f.team);
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Closed"));
        f.update("UPDATE Teams SET recruitment_status='OPEN' WHERE team_id=?", f.team);
        f.update("UPDATE Events SET registration_deadline=CURRENT_DATE-INTERVAL 1 DAY WHERE event_id=?", f.event);
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Late"));
        f.update("UPDATE Events SET registration_deadline=CURRENT_DATE+INTERVAL 1 DAY,status='CLOSED' WHERE event_id=?", f.event);
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Closed event"));
        f.update("UPDATE Events SET status='OPEN' WHERE event_id=?", f.event);
        f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.team, f.student);
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.otherTeam, f.student, "Already member"));
        assertThrows(SQLException.class, () -> f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.otherTeam, f.student));
        // Historical memberships no longer count toward vacancies or same-event exclusivity.
        f.update("UPDATE TeamMemberships SET left_at=CURRENT_TIMESTAMP WHERE team_id=? AND student_id=?", f.team, f.student);
        assertEquals(1, f.count("SELECT GetAvailableSlots(?)", f.team));
        assertTrue(f.service.submitApplication(f.otherTeam, f.student, "Eligible again") > 0);
    }

    @Test void procedureRollsBackOnCapacityAndMembershipViolations() throws Exception {
        int application = f.service.submitApplication(f.team, f.student, "Pending");
        // Add a third test student to the full team without touching any sample records.
        f.update("UPDATE TeamMemberships SET left_at=CURRENT_TIMESTAMP WHERE team_id=? AND student_id=?", f.otherTeam, f.otherLeader);
        f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.team, f.otherLeader);
        SQLException full = assertThrows(SQLException.class, () -> f.service.acceptApplication(application, f.leader));
        assertTrue(Errors.message(full).contains("capacity"));
        assertEquals(1, f.count("SELECT COUNT(*) FROM Applications WHERE application_id=? AND status='PENDING'", application));
        assertEquals(0, f.count("SELECT COUNT(*) FROM TeamMemberships WHERE team_id=? AND student_id=?", f.team, f.student));
        f.update("UPDATE TeamMemberships SET left_at=CURRENT_TIMESTAMP WHERE team_id=? AND student_id=?", f.team, f.otherLeader);
        f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.otherTeam, f.student);
        assertThrows(SQLException.class, () -> f.service.acceptApplication(application, f.leader));
    }

    @Test void reportsAndSearchUseRealAggregates() throws Exception {
        f.service.submitApplication(f.team, f.student, "Pending");
        List<Object> row = f.service.reports().rows().stream().filter(r -> ((Number) r.get(0)).intValue() == f.team).findFirst().orElseThrow();
        assertEquals(1L, ((Number) row.get(3)).longValue());
        assertEquals(1L, ((Number) row.get(4)).longValue());
        assertEquals(0L, ((Number) row.get(5)).longValue());
        assertEquals(1, ((Number) row.get(6)).intValue());
        assertEquals(2, f.service.teams("", true, f.event).rows().size());
        assertTrue(f.service.teams("' OR 1=1 --", false, null).rows().isEmpty());
        assertTrue(f.service.teams("%__", false, null).rows().isEmpty());
        assertFalse(f.service.events().rows().isEmpty());
        assertEquals(f.count("SELECT COUNT(*) FROM Users WHERE user_type='STUDENT'"), ((Number) f.service.dashboard().rows().get(0).get(0)).longValue());
        assertFalse(f.service.leaderApplications(f.leader).rows().isEmpty());
    }

    @Test void concurrentDuplicateApplicationsAreSerialized() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Boolean> submit = () -> { start.await(); try { f.service.submitApplication(f.team, f.student, "Concurrent"); return true; } catch (SQLException e) { if ("APP01".equals(e.getSQLState())) return false; throw e; } };
            Future<Boolean> first = pool.submit(submit), second = pool.submit(submit); start.countDown();
            assertNotEquals(first.get(20, TimeUnit.SECONDS), second.get(20, TimeUnit.SECONDS));
            assertEquals(1, f.count("SELECT COUNT(*) FROM Applications WHERE team_id=? AND applicant_id=?", f.team, f.student));
        } finally { pool.shutdownNow(); pool.awaitTermination(20, TimeUnit.SECONDS); }
    }

    @Test void administratorEventEditingChecksOwnershipAndInput() throws Exception {
        var valid = new SquadSyncService.EventInput("Updated test event", "Updated description", "Coding", LocalDate.now().plusDays(30), LocalDate.now().plusDays(31), LocalDate.now().plusDays(20), 2, "OPEN");
        assertEquals(f.event, f.service.saveEvent(f.event, f.admin, valid));
        assertThrows(SQLException.class, () -> f.service.saveEvent(f.event, f.student, valid));
        var invalid = new SquadSyncService.EventInput("", "", "", null, null, null, 1, "INVALID");
        assertThrows(IllegalArgumentException.class, () -> f.service.saveEvent(null, f.admin, invalid));
        int created = f.service.saveEvent(null, f.admin, valid);
        try { assertEquals(1, f.count("SELECT COUNT(*) FROM Events WHERE event_id=? AND created_by=?", created, f.admin)); }
        finally { f.update("DELETE FROM Events WHERE event_id=?", created); }
    }

    @Test void concurrentAcceptancesCannotOverfillTheLastSlot() throws Exception {
        int otherStudent = f.additionalStudent();
        int firstApplication = f.service.submitApplication(f.team, f.student, "First");
        int secondApplication = f.service.submitApplication(f.team, otherStudent, "Second");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int application : List.of(firstApplication, secondApplication)) results.add(pool.submit(() -> {
                start.await();
                try { f.service.acceptApplication(application, f.leader); return true; }
                catch (SQLException e) { if ("45000".equals(e.getSQLState())) return false; throw e; }
            }));
            start.countDown();
            assertNotEquals(results.get(0).get(20, TimeUnit.SECONDS), results.get(1).get(20, TimeUnit.SECONDS));
            assertEquals(2, f.count("SELECT COUNT(*) FROM TeamMemberships WHERE team_id=? AND left_at IS NULL", f.team));
        } finally { pool.shutdownNow(); pool.awaitTermination(20, TimeUnit.SECONDS); }
    }

    @Test void realConnectionFailuresAndForeignKeysHaveSafeMessages() throws Exception {
        Path config = temporary.resolve("database.properties");
        Files.writeString(config, "db.url=jdbc:mysql://127.0.0.1:3306/squad_sync\ndb.username=invalid_" + UUID.randomUUID().toString().substring(0,8) + "\ndb.password=test-only\n");
        SQLException credentials = assertThrows(SQLException.class, () -> new DatabaseConnection(config).open());
        assertTrue(Errors.message(credentials).contains("credentials"));
        Files.writeString(config, "db.url=jdbc:mysql://127.0.0.1:1/squad_sync\ndb.username=test\ndb.password=test-only\n");
        SQLException unavailable = assertThrows(SQLException.class, () -> new DatabaseConnection(config).open());
        assertTrue(Errors.message(unavailable).contains("Cannot connect"));
        SQLException foreignKey = assertThrows(SQLException.class, () -> f.update("INSERT INTO RecruitmentPosts(team_id,title,content) VALUES(?, 'Temporary FK test', 'Never inserted')", Integer.MAX_VALUE));
        assertTrue(Errors.message(foreignKey).contains("related record"));
    }

    @Test void roleChangesPersistAndRevocationAppliesToPrivilegedActions() throws Exception {
        assertThrows(SQLException.class, () -> f.service.accessUsers(f.student));
        assertThrows(SQLException.class, () -> f.service.accessTeams(f.student));
        assertThrows(SQLException.class, () -> f.service.changeUserRole(f.student, f.student, "STUDENT", "ADMIN"));
        assertFalse(f.service.accessUsers(f.admin).rows().isEmpty());
        assertEquals("ADMIN", f.service.changeUserRole(f.admin, f.student, "STUDENT", "ADMIN").type());
        assertEquals("ADMIN", new SquadSyncService(f.database).user(f.student).type());
        assertThrows(SQLException.class, () -> f.service.submitApplication(f.team, f.student, "Admin cannot apply"));
        assertTrue(f.service.permissions(f.student).rows().stream()
                .anyMatch(row -> row.get(0).equals("Manage user roles and team leadership") && row.get(1).equals("Allowed")));
        var input = new SquadSyncService.EventInput("Temporary access test", "", "Coding",
                LocalDate.now().plusDays(30), LocalDate.now().plusDays(31), LocalDate.now().plusDays(20), 2, "OPEN");
        int created = f.service.saveEvent(null, f.student, input);
        try {
            assertEquals("STUDENT", f.service.changeUserRole(f.student, f.student, "ADMIN", "STUDENT").type());
            assertThrows(SQLException.class, () -> f.service.saveEvent(created, f.student, input));
            assertThrows(SQLException.class, () -> f.service.changeUserRole(f.student, f.leader, "STUDENT", "ADMIN"));
            assertThrows(SQLException.class, () -> f.service.changeUserRole(f.admin, f.student, "ADMIN", "STUDENT"));
            assertThrows(SQLException.class, () -> f.service.changeUserRole(f.admin, Integer.MAX_VALUE, "STUDENT", "ADMIN"));
            assertEquals(1, f.count("SELECT COUNT(*) FROM EventRegistrations WHERE user_id=? AND event_id=?", f.student, f.event));
        } finally { f.update("DELETE FROM Events WHERE event_id=?", created); }
    }

    @Test void concurrentRevocationsRecheckTheActingAdministratorsRole() throws Exception {
        f.service.changeUserRole(f.admin, f.student, "STUDENT", "ADMIN");
        f.service.changeUserRole(f.admin, f.otherLeader, "STUDENT", "ADMIN");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int[] pair : List.of(new int[]{f.student, f.otherLeader}, new int[]{f.otherLeader, f.student})) {
                results.add(pool.submit(() -> {
                    start.await();
                    try { f.service.changeUserRole(pair[0], pair[1], "ADMIN", "STUDENT"); return true; }
                    catch (SQLException e) { if ("APP01".equals(e.getSQLState())) return false; throw e; }
                }));
            }
            start.countDown();
            assertNotEquals(results.get(0).get(20, TimeUnit.SECONDS), results.get(1).get(20, TimeUnit.SECONDS));
            assertEquals(1, f.count("SELECT COUNT(*) FROM Users WHERE user_id IN (?,?) AND user_type='ADMIN'", f.student, f.otherLeader));
        } finally { pool.shutdownNow(); pool.awaitTermination(20, TimeUnit.SECONDS); }
    }

    @Test void leadershipTransferChecksEligibilityAndChangesActualPermissions() throws Exception {
        assertThrows(SQLException.class, () -> f.service.transferTeamLeadership(f.student, f.team, f.leader, f.otherLeader));
        assertThrows(SQLException.class, () -> f.service.transferTeamLeadership(f.admin, f.team, f.leader, f.student));
        assertThrows(SQLException.class, () -> f.service.transferTeamLeadership(f.admin, f.team, f.otherLeader, f.student));
        assertEquals(f.leader, ((Number) f.service.query("SELECT leader_id FROM Teams WHERE team_id=?", f.team).rows().get(0).get(0)).intValue());
        int post = f.service.createDemoPost(f.team, f.leader);
        f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.team, f.student);
        f.update("UPDATE EventRegistrations SET registration_status='WITHDRAWN' WHERE user_id=? AND event_id=?", f.student, f.event);
        assertTrue(f.service.leadershipCandidates(f.admin, f.team).rows().isEmpty());
        assertThrows(SQLException.class, () -> f.service.transferTeamLeadership(f.admin, f.team, f.leader, f.student));
        f.update("UPDATE EventRegistrations SET registration_status='REGISTERED' WHERE user_id=? AND event_id=?", f.student, f.event);
        f.service.changeUserRole(f.admin, f.student, "STUDENT", "ADMIN");
        assertThrows(SQLException.class, () -> f.service.transferTeamLeadership(f.admin, f.team, f.leader, f.student));
        f.service.changeUserRole(f.admin, f.student, "ADMIN", "STUDENT");
        assertEquals(f.student, ((Number) f.service.leadershipCandidates(f.admin, f.team).rows().get(0).get(0)).intValue());
        f.service.transferTeamLeadership(f.admin, f.team, f.leader, f.student);
        assertTrue(f.service.leaderTeams(f.leader).isEmpty());
        assertEquals(f.team, f.service.leaderTeams(f.student).get(0).id());
        assertEquals(1, f.count("SELECT COUNT(*) FROM TeamMemberships WHERE team_id=? AND student_id=? AND left_at IS NULL", f.team, f.leader));
        assertThrows(SQLException.class, () -> f.service.createDemoPost(f.team, f.leader));
        assertThrows(SQLException.class, () -> f.service.deleteDemoPost(post, f.leader));
        f.service.deleteDemoPost(post, f.student);
        assertEquals(0, f.count("SELECT COUNT(*) FROM RecruitmentPosts WHERE post_id=?", post));
        f.service.transferTeamLeadership(f.admin, f.team, f.student, f.leader);
        assertEquals(f.team, f.service.leaderTeams(f.leader).get(0).id());
    }

    private String terminal(String commands) {
        var output = new ByteArrayOutputStream();
        new TerminalApp(f.service, new ByteArrayInputStream(commands.getBytes(StandardCharsets.UTF_8)), new PrintStream(output)).run();
        return output.toString(StandardCharsets.UTF_8);
    }

    @Test void terminalAccessMenuHonorsCancellationAndRefreshesSelfDemotion() throws Exception {
        String view = terminal("1\n" + f.student + "\n9\n1\n0\n0\n");
        assertTrue(view.contains("ADMIN role required"));
        assertFalse(view.contains("Error:"));
        String cancelled = terminal("1\n" + f.admin + "\n9\n3\n" + f.student + "\n2\nn\n0\n0\n");
        assertTrue(cancelled.contains("Cancelled. No access changed."));
        assertEquals("STUDENT", f.service.user(f.student).type());
        String promoted = terminal("1\n" + f.admin + "\n9\n3\n" + f.student + "\n2\ny\n0\n0\n");
        assertTrue(promoted.contains("Role saved:"));
        assertFalse(promoted.contains("Error:"));
        String demoted = terminal("1\n" + f.student + "\n9\n3\n" + f.student + "\n1\ny\n2\n0\n");
        assertTrue(demoted.contains("You are changing your own role"));
        assertTrue(demoted.contains("Current user: JDBC test Applicant · STUDENT"));
        assertTrue(demoted.contains("Only a current administrator"));
        assertEquals("STUDENT", f.service.user(f.student).type());
        String eof = terminal("1\n" + f.admin + "\n9\n3\n" + f.student + "\n2\n");
        assertTrue(eof.contains("Input closed. Goodbye."));
        assertEquals("STUDENT", f.service.user(f.student).type());
    }

    @Test void terminalLeadershipTransferRequiresConfirmation() throws Exception {
        f.update("INSERT INTO TeamMemberships(team_id,student_id) VALUES(?,?)", f.team, f.student);
        String prefix = "1\n" + f.admin + "\n9\n4\n" + f.team + "\n" + f.student + "\n";
        assertTrue(terminal(prefix + "n\n0\n0\n").contains("Cancelled. No access changed."));
        assertEquals(f.team, f.service.leaderTeams(f.leader).get(0).id());
        String confirmed = terminal(prefix + "y\n0\n0\n");
        assertTrue(confirmed.contains("Leadership saved."));
        assertFalse(confirmed.contains("Error:"));
        assertEquals(f.team, f.service.leaderTeams(f.student).get(0).id());
    }
}
