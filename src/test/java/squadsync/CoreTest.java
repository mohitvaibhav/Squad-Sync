package squadsync;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CoreTest {
    @TempDir Path directory;
    @Test void missingAndIncompleteConfigurationAreActionable() throws Exception {
        SQLException missing = assertThrows(SQLException.class, () -> new DatabaseConnection(directory.resolve("absent.properties")).open());
        assertTrue(Errors.message(missing).contains("database.properties"));
        Path file = directory.resolve("database.properties");
        Files.writeString(file, "db.url=bad\ndb.username=demo\ndb.password=private-example\n");
        SQLException invalid = assertThrows(SQLException.class, () -> new DatabaseConnection(file).open());
        assertEquals("CFG01", invalid.getSQLState());
        assertFalse(Errors.message(invalid).contains("private-example"));
    }

    @Test void driverErrorsNeverExposeCredentials() {
        assertFalse(Errors.message(new SQLException("password=private-example jdbc:mysql://private", "HY000", 999)).contains("private-example"));
        assertTrue(Errors.message(new SQLException("secret", "28000", 1045)).contains("credentials"));
        assertTrue(Errors.message(new SQLException("secret", "08S01")).contains("MySQL"));
        assertTrue(Errors.message(new SQLException("secret", "23000", 1452)).contains("related record"));
        assertEquals("Team has reached maximum capacity.", Errors.message(new SQLException("Team has reached maximum capacity", "45000")));
        assertFalse(Errors.message(new SQLException("unknown private routine details", "45000")).contains("private"));
    }

    @Test void invalidIdsAndOversizedMessagesFailBeforeConnecting() {
        SquadSyncService service = new SquadSyncService(new DatabaseConnection(directory.resolve("absent")));
        assertThrows(IllegalArgumentException.class, () -> service.acceptApplication(0, 1));
        assertThrows(IllegalArgumentException.class, () -> service.submitApplication(1, 1, "a".repeat(4001)));
        assertThrows(IllegalArgumentException.class, () -> service.deleteDemoPost(-1, 1));
        assertThrows(IllegalArgumentException.class, () -> service.changeUserRole(1, 2, "STUDENT", "OWNER"));
        assertThrows(IllegalArgumentException.class, () -> service.changeUserRole(1, 2, "STUDENT", null));
        assertThrows(IllegalArgumentException.class, () -> service.transferTeamLeadership(1, 1, 2, 2));
    }

    @Test void rolePolicyProtectsTheLastAdminAndRejectsStaleAuthority() throws Exception {
        var admin = new SquadSyncService.User(1, "Admin", "ADMIN");
        var student = new SquadSyncService.User(2, "Student", "STUDENT");
        var lastAdmin = List.of(admin, student);
        SQLException last = assertThrows(SQLException.class,
                () -> SquadSyncService.authorizeRoleChange(lastAdmin, 1, 1, "ADMIN", "STUDENT"));
        assertTrue(last.getMessage().contains("last administrator"));
        assertThrows(SQLException.class, () -> SquadSyncService.authorizeRoleChange(lastAdmin, 2, 2, "STUDENT", "ADMIN"));
        assertThrows(SQLException.class, () -> SquadSyncService.authorizeRoleChange(lastAdmin, 1, 2, "ADMIN", "STUDENT"));
        assertThrows(SQLException.class, () -> SquadSyncService.authorizeRoleChange(lastAdmin, 1, 99, "STUDENT", "ADMIN"));
        assertEquals(student, SquadSyncService.authorizeRoleChange(lastAdmin, 1, 2, "STUDENT", "ADMIN"));
        var twoAdmins = List.of(admin, new SquadSyncService.User(2, "Second admin", "ADMIN"));
        assertEquals(admin, SquadSyncService.authorizeRoleChange(twoAdmins, 1, 1, "ADMIN", "STUDENT"));
    }
}
