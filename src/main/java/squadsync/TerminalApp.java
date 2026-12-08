package squadsync;

import java.io.InputStream;
import java.io.PrintStream;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Scanner;

/** Numbered menus for the JDBC project. */
public final class TerminalApp {
    private final SquadSyncService service;
    private final Scanner input;
    private final PrintStream out;
    private SquadSyncService.User user;

    public TerminalApp(SquadSyncService service, InputStream input, PrintStream out) {
        this.service = service;
        this.input = new Scanner(input);
        this.out = out;
    }

    public void run() {
        out.println("SquadSync - JDBC Terminal Application");
        out.println("Choose an existing user for the demonstration. This is not a login.");
        try {
            while (true) {
                out.println("\nCurrent user: " + (user == null ? "None selected" : user));
                out.println("1. List / change user\n2. Dashboard\n3. Events\n4. Teams");
                out.println("5. My applications\n6. Leader recruitment\n7. Recruitment reports\n8. JDBC demonstrations\n9. User roles & access\n0. Exit");
                try {
                    switch (number("Choice: ")) {
                        case 1: selectUser(); break;
                        case 2: show(service.dashboard()); break;
                        case 3: events(); break;
                        case 4: teams(); break;
                        case 5: if (requireUser()) applications(); break;
                        case 6: if (requireUser()) recruitment(); break;
                        case 7: show(service.reports()); break;
                        case 8: if (requireUser()) demonstrations(); break;
                        case 9: if (requireUser()) accessManagement(); break;
                        case 0: out.println("Goodbye."); return;
                        default: out.println("Choose a number from the menu.");
                    }
                } catch (SQLException | IllegalArgumentException e) {
                    out.println("Error: " + Errors.message(e));
                }
            }
        } catch (EndOfInput e) {
            out.println("\nInput closed. Goodbye.");
        }
    }

    private void selectUser() throws SQLException {
        List<SquadSyncService.User> users = service.users();
        if (users.isEmpty()) { out.println("No users found."); return; }
        for (SquadSyncService.User item : users) out.println(item);
        int id = number("User ID (0 to cancel): ");
        if (id == 0) return;
        for (SquadSyncService.User item : users) {
            if (item.id() == id) { user = item; return; }
        }
        out.println("User ID not found. Current user was kept.");
    }

    private void accessManagement() throws SQLException {
        out.println("\nRoles control application actions. User selection remains a demonstration, not password authentication.");
        while (requireUser()) {
            out.println("\nUser roles & access - " + user);
            out.println("1. View my permissions\n2. View users and permissions (admin)\n3. Change a user's role (admin)\n4. Transfer team leadership (admin)\n0. Back");
            switch (number("Choice: ")) {
                case 1: show(service.permissions(user.id())); break;
                case 2:
                    SquadSyncService.User selected = accessTarget();
                    if (selected != null) show(service.permissions(selected.id()));
                    break;
                case 3: changeRole(); break;
                case 4: transferLeadership(); break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private SquadSyncService.User accessTarget() throws SQLException {
        show(service.accessUsers(user.id()));
        int id = number("User ID (0 to cancel): ");
        return id == 0 ? null : service.user(id);
    }

    private void changeRole() throws SQLException {
        SquadSyncService.User selected = accessTarget();
        if (selected == null) return;
        out.println("Current access: " + selected);
        out.println("1. STUDENT - event registration and team applications");
        out.println("2. ADMIN - create/manage own events, change roles and transfer leadership");
        out.println("Team-leader permissions follow the team's assigned leader. Records and ownership are kept.");
        int choice = number("New role (0 to cancel): ");
        if (choice == 0) return;
        if (choice != 1 && choice != 2) throw new IllegalArgumentException("Choose 1 for STUDENT or 2 for ADMIN.");
        String role = choice == 1 ? "STUDENT" : "ADMIN";
        if (role.equals(selected.type())) { out.println("This user already has that role. No change made."); return; }
        if (selected.id() == user.id()) out.println("You are changing your own role; becoming a student removes your admin access.");
        if (confirm("Change " + selected.name() + " (#" + selected.id() + ") from " + selected.type() + " to " + role + "?")) {
            SquadSyncService.User updated = service.changeUserRole(user.id(), selected.id(), selected.type(), role);
            if (updated.id() == user.id()) user = updated;
            out.println("Role saved: " + updated + ". New access applies to subsequent actions.");
        } else out.println("Cancelled. No access changed.");
    }

    private void transferLeadership() throws SQLException {
        DataTable teams = service.accessTeams(user.id());
        show(teams);
        int team = number("Team ID (0 to cancel): ");
        if (team == 0) return;
        List<Object> selected = teams.rows().stream().filter(r -> ((Number) r.get(0)).intValue() == team).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Choose a team ID from the list."));
        int oldLeader = ((Number) selected.get(3)).intValue();
        DataTable candidates = service.leadershipCandidates(user.id(), team);
        if (candidates.rows().isEmpty()) {
            out.println("No eligible replacement. The new leader must be a registered student, an active member of this team, and not lead another team in the same event.");
            return;
        }
        out.println("Eligible team members:"); show(candidates);
        int nextLeader = number("New leader's user ID (0 to cancel): ");
        if (nextLeader == 0) return;
        List<Object> candidate = candidates.rows().stream().filter(r -> ((Number) r.get(0)).intValue() == nextLeader).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Choose a user ID from the eligible members."));
        out.println("The old leader keeps their membership and loses leader actions for this team.");
        if (confirm("Transfer " + selected.get(1) + " (#" + team + ") from " + selected.get(4) + " (#" + oldLeader + ") to " + candidate.get(1) + " (#" + nextLeader + ")?")) {
            service.transferTeamLeadership(user.id(), team, oldLeader, nextLeader);
            out.println("Leadership saved. The new leader can review applicants and manage this team's demonstration posts.");
        } else out.println("Cancelled. No access changed.");
    }

    private void events() throws SQLException {
        while (true) {
            out.println("\nEvents\n1. List events\n2. View teams for an event\n3. Register for an event");
            out.println("4. Create event (admin)\n5. Edit event (creating admin)\n0. Back");
            switch (number("Choice: ")) {
                case 1: show(service.events()); break;
                case 2: show(service.teams("", false, positive("Event ID: "))); break;
                case 3:
                    if (requireUser() && confirm("Register the selected user?")) {
                        service.registerForEvent(positive("Event ID: "), user.id());
                        out.println("Registered successfully.");
                    }
                    break;
                case 4: if (requireUser()) saveEvent(null); break;
                case 5: if (requireUser()) saveEvent(positive("Event ID: ")); break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private void saveEvent(Integer id) throws SQLException {
        if (!"ADMIN".equals(user.type())) { out.println("Select an administrator first."); return; }
        out.println("Enter all event fields. Dates use YYYY-MM-DD.");
        var event = new SquadSyncService.EventInput(
                text("Name: "), text("Description: "), text("Type: "),
                date("Start date: "), date("End date: "), date("Registration deadline: "),
                number("Maximum team size (2-20): "),
                text("Status (UPCOMING/OPEN/CLOSED/COMPLETED): ").toUpperCase(java.util.Locale.ROOT));
        if (confirm("Save event?")) out.println("Saved event #" + service.saveEvent(id, user.id(), event));
    }

    private void teams() throws SQLException {
        while (true) {
            out.println("\nTeams\n1. List all teams\n2. Search / filter teams\n3. Apply to a team\n0. Back");
            switch (number("Choice: ")) {
                case 1: show(service.teams("", false, null)); break;
                case 2:
                    String search = text("Team or event name (blank for all): ");
                    boolean vacancies = confirm("Only teams with available slots?");
                    int event = number("Event ID (0 for all): ");
                    if (event < 0) throw new IllegalArgumentException("Event ID cannot be negative.");
                    show(service.teams(search, vacancies, event == 0 ? null : event));
                    break;
                case 3:
                    if (requireUser()) {
                        int team = positive("Team ID: ");
                        String message = text("Application message (optional): ");
                        if (confirm("Submit application?"))
                            out.println("Created application #" + service.submitApplication(team, user.id(), message));
                    }
                    break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private void applications() throws SQLException {
        while (true) {
            out.println("\nMy applications\n1. List applications\n2. Edit pending message\n0. Back");
            switch (number("Choice: ")) {
                case 1: show(service.applications(user.id())); break;
                case 2:
                    int id = positive("Application ID: ");
                    String message = text("New message: ");
                    if (confirm("Update message?")) {
                        service.updateApplication(id, user.id(), message);
                        out.println("Message updated.");
                    }
                    break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private void recruitment() throws SQLException {
        while (true) {
            out.println("\nLeader recruitment\n1. List my teams\n2. View applicants\n3. Accept application\n0. Back");
            switch (number("Choice: ")) {
                case 1: printLeaderTeams(); break;
                case 2: show(service.leaderApplications(user.id())); break;
                case 3:
                    int id = positive("Application ID: ");
                    if (confirm("Accept application and create membership?"))
                        out.println(service.acceptApplication(id, user.id()));
                    break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private void demonstrations() throws SQLException {
        while (true) {
            out.println("\nJDBC demonstrations\n1. List my teams\n2. List this session's demo posts");
            out.println("3. Create demo post (INSERT)\n4. Delete demo post (DELETE)\n5. COMMIT demo\n6. ROLLBACK demo\n0. Back");
            switch (number("Choice: ")) {
                case 1: printLeaderTeams(); break;
                case 2: show(service.demoPosts(user.id())); break;
                case 3:
                    int team = positive("Team ID: ");
                    if (confirm("Create inactive demo post?"))
                        out.println("Created post #" + service.createDemoPost(team, user.id()));
                    break;
                case 4:
                    int post = positive("Post ID: ");
                    if (confirm("Delete this session's demo post?")) {
                        service.deleteDemoPost(post, user.id());
                        out.println("Post deleted.");
                    }
                    break;
                case 5: transaction(false); break;
                case 6: transaction(true); break;
                case 0: return;
                default: out.println("Choose a number from the menu.");
            }
        }
    }

    private void transaction(boolean fail) throws SQLException {
        int team = positive("Team ID: ");
        if (confirm("Run transaction demonstration?"))
            out.println(service.demonstrateTransaction(team, user.id(), fail));
    }

    private void printLeaderTeams() throws SQLException {
        var teams = service.leaderTeams(user.id());
        if (teams.isEmpty()) out.println("No teams led by this user.");
        for (var team : teams) out.println(team);
    }

    private boolean requireUser() throws SQLException {
        if (user != null) {
            // A different running instance may have changed this user's role.
            user = service.user(user.id());
            return true;
        }
        out.println("Select a user from the main menu first.");
        return false;
    }

    private String text(String prompt) {
        out.print(prompt);
        out.flush();
        if (!input.hasNextLine()) throw new EndOfInput();
        return input.nextLine().strip();
    }

    private int number(String prompt) {
        while (true) {
            try { return Integer.parseInt(text(prompt)); }
            catch (NumberFormatException e) { out.println("Enter a whole number."); }
        }
    }

    private int positive(String prompt) {
        int value;
        do {
            value = number(prompt);
            if (value <= 0) out.println("Enter a positive ID.");
        } while (value <= 0);
        return value;
    }

    private LocalDate date(String prompt) {
        while (true) {
            try { return LocalDate.parse(text(prompt)); }
            catch (DateTimeParseException e) { out.println("Enter a valid date in YYYY-MM-DD format."); }
        }
    }

    private boolean confirm(String prompt) {
        String answer = text(prompt + " (y/N): ");
        return answer.equalsIgnoreCase("y") || answer.equalsIgnoreCase("yes");
    }

    private void show(DataTable table) { printTable(table, out); }

    static void printTable(DataTable table, PrintStream out) {
        if (table.rows().isEmpty()) { out.println("No records found."); return; }
        int count = 0;
        for (var row : table.rows()) {
            out.println("--- Record " + (++count) + " ---");
            for (int i = 0; i < table.columns().size(); i++)
                out.println(table.columns().get(i) + ": " + (row.get(i) == null ? "-" : row.get(i)));
        }
        out.println(count + " record(s).");
    }

    private static final class EndOfInput extends RuntimeException {}
}
