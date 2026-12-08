package squadsync;

import java.sql.SQLException;
import java.util.Set;
import java.util.concurrent.ExecutionException;

/** Shows reviewed business messages, never raw driver messages, URLs or credentials. */
public final class Errors {
    private Errors() {}
    private static final Set<String> ROUTINE_MESSAGES = Set.of(
        "Application ID and leader ID are required", "Application not found",
        "Event is not open for recruitment", "Application or team changed unexpectedly",
        "Only the designated team leader can approve", "Application is not pending",
        "Team recruitment is closed", "Applicant is not an eligible student",
        "Student is not registered for this event", "Student already has a team in this event",
        "Team has reached maximum capacity", "Application status could not be updated",
        "Team does not exist", "Student already belongs to a team in this event");

    public static String message(Throwable error) {
        while (error instanceof ExecutionException && error.getCause() != null) error = error.getCause();
        if (error instanceof IllegalArgumentException) return error.getMessage();
        if (error instanceof SQLException sql) {
            String state = sql.getSQLState() == null ? "" : sql.getSQLState();
            if (state.equals("CFG01") || state.equals("APP01") || state.equals("SCH01")) return sql.getMessage();
            if (state.equals("45000")) return ROUTINE_MESSAGES.contains(sql.getMessage())
                ? sql.getMessage() + "." : "The stored routine rejected this operation. Ask the database administrator to inspect its rules.";
            if (state.startsWith("08")) return "Cannot connect to MySQL, or the connection was interrupted. Check that the local server is running and retry after refreshing.";
            if (state.startsWith("28") || sql.getErrorCode() == 1045) return "MySQL rejected the credentials. Check database.properties.";
            if (sql.getErrorCode() == 1049) return "The configured database does not exist. Use the existing squad_sync database.";
            if (sql.getErrorCode() == 1062) return "This record already exists. Refresh and choose a different value.";
            if (sql.getErrorCode() == 1451 || sql.getErrorCode() == 1452) return "A related record is missing or still in use. Refresh the data and retry.";
            if (sql.getErrorCode() == 1305) return "A required stored routine is missing. Restore it with your database administrator; the application does not replace routines.";
            if (sql.getErrorCode() == 1142 || sql.getErrorCode() == 1370) return "The MySQL account does not have permission for this operation.";
            if (state.equals("40001") || sql.getErrorCode() == 1205) return "The record is busy in another transaction. Refresh and retry.";
            return "The database operation failed (SQLState " + state.replaceAll("[^A-Z0-9]", "")
                + ", code " + sql.getErrorCode() + "). Refresh before retrying; check database permissions and schema.";
        }
        return "The operation could not be completed. Refresh and try again.";
    }
}
