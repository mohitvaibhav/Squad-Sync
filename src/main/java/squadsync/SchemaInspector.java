package squadsync;

import java.sql.*;
import java.util.List;
import java.util.Map;

/** Read-only compatibility diagnostics. Never executes DDL or installs routines. */
public final class SchemaInspector {
    private SchemaInspector() {}
    private static final Map<String, List<String>> REQUIRED = Map.of(
        "Users", List.of("user_id", "full_name", "user_type", "department", "bio"),
        "Skills", List.of("skill_id", "skill_name"),
        "Events", List.of("event_id", "event_name", "description", "event_type", "start_date", "end_date", "registration_deadline", "max_team_size", "status", "created_by"),
        "Teams", List.of("team_id", "event_id", "leader_id", "team_name", "team_bio", "max_members", "recruitment_status"),
        "EventRegistrations", List.of("user_id", "event_id", "registered_at", "registration_status"),
        "UserSkills", List.of("user_id", "skill_id"),
        "Applications", List.of("application_id", "team_id", "applicant_id", "application_message", "status", "applied_at", "reviewed_at"),
        "TeamMemberships", List.of("membership_id", "team_id", "student_id", "joined_at", "left_at"),
        "Invitations", List.of("invitation_id", "team_id", "invitee_id", "status"),
        "RecruitmentPosts", List.of("post_id", "team_id", "title", "content", "is_active", "created_at"));

    public static String inspect(DatabaseConnection database) throws SQLException {
        try (Connection c = database.open()) {
            if (!"squad_sync".equalsIgnoreCase(c.getCatalog())) throw schema("Configure the existing squad_sync database.");
            for (var entry : REQUIRED.entrySet()) {
                DataTable columns = SquadSyncService.query(c, "SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=?", entry.getKey());
                List<String> actual = columns.rows().stream().map(r -> r.get(0).toString().toLowerCase()).toList();
                for (String column : entry.getValue()) if (!actual.contains(column)) throw schema("Missing column " + entry.getKey() + "." + column + ". The schema was not modified.");
            }
            if (SquadSyncService.count(c, "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME IN ('Users','Events','Teams','Applications','TeamMemberships','RecruitmentPosts','EventRegistrations') AND ENGINE='InnoDB'") != 7)
                throw schema("The application requires InnoDB transactions on its seven mutable tables, including Users for access changes.");
            requireRoutine(c, "AcceptTeamApplication", "PROCEDURE", 2);
            requireRoutine(c, "GetAvailableSlots", "FUNCTION", 1);
            DataTable trigger = SquadSyncService.query(c, "SELECT EVENT_MANIPULATION,ACTION_TIMING,EVENT_OBJECT_TABLE,ACTION_STATEMENT FROM information_schema.TRIGGERS WHERE TRIGGER_SCHEMA=DATABASE() AND TRIGGER_NAME=?", "CheckTeamMembership");
            if (trigger.rows().size() != 1) throw schema("CheckTeamMembership is missing or cannot be inspected. No trigger was installed or replaced.");
            List<Object> t = trigger.rows().get(0);
            if (!"INSERT".equals(t.get(0)) || !"BEFORE".equals(t.get(1)) || !"TeamMemberships".equalsIgnoreCase(t.get(2).toString()))
                throw schema("CheckTeamMembership has an incompatible target or timing. Inspect its definition.");
            return "Connected to squad_sync. Ten tables, required columns, InnoDB engines, procedure/function signatures and membership trigger verified.";
        }
    }

    private static void requireRoutine(Connection c, String name, String type, int inputs) throws SQLException {
        DataTable routine = SquadSyncService.query(c, "SELECT ROUTINE_DEFINITION FROM information_schema.ROUTINES WHERE ROUTINE_SCHEMA=DATABASE() AND ROUTINE_NAME=? AND ROUTINE_TYPE=?", name, type);
        if (routine.rows().size() != 1 || routine.rows().get(0).get(0) == null) throw schema(name + " is missing or its definition is not visible. Ask the database administrator to inspect it; no routine was replaced.");
        long parameters = SquadSyncService.count(c, "SELECT COUNT(*) FROM information_schema.PARAMETERS WHERE SPECIFIC_SCHEMA=DATABASE() AND SPECIFIC_NAME=? AND ORDINAL_POSITION>0 AND PARAMETER_MODE='IN' AND DATA_TYPE='int'", name);
        long total = SquadSyncService.count(c, "SELECT COUNT(*) FROM information_schema.PARAMETERS WHERE SPECIFIC_SCHEMA=DATABASE() AND SPECIFIC_NAME=? AND ORDINAL_POSITION>0", name);
        if (parameters != inputs || total != inputs) throw schema(name + " has an incompatible parameter signature.");
        if (type.equals("FUNCTION") && SquadSyncService.count(c, "SELECT COUNT(*) FROM information_schema.PARAMETERS WHERE SPECIFIC_SCHEMA=DATABASE() AND SPECIFIC_NAME=? AND ORDINAL_POSITION=0 AND DATA_TYPE='int'", name) != 1)
            throw schema(name + " must return an integer.");
    }

    private static SQLException schema(String message) { return new SQLException(message, "SCH01"); }
}
